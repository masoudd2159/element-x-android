/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.services.impl

import dev.zacsweers.metro.Inject
import io.element.android.libraries.androidutils.json.JsonProvider
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.decodeFromJsonElement
import poopak.android.auth.PoopakJwtRepository
import poopak.android.auth.PoopakSessionCredentials
import poopak.android.auth.httpsRoot
import poopak.android.auth.poopakCredentials
import poopak.android.brandconfig.BrandFeatureConfig
import poopak.android.brandconfig.BrandHosts
import retrofit2.HttpException

@Inject
internal class ServicesRepository(
    private val client: MatrixClient,
    private val json: JsonProvider,
    private val store: SessionStore,
    private val auth: PoopakJwtRepository,
    private val features: BrandFeatureConfig,
    val hosts: BrandHosts,
) {
    private val backend = httpsRoot("https://${hosts.backendHost}")
    private val api by lazy { auth.createApi(checkNotNull(backend), ServicesApi::class.java) }

    private fun SessionData?.credentials() = backend?.takeIf { features.hasServices }?.let {
        poopakCredentials(it, client.sessionId.value, client.deviceId.value)
    }

    fun sessions() = store.sessionsFlow().map { it.firstOrNull().credentials() }.distinctUntilChanged()

    suspend fun verify(session: PoopakSessionCredentials) {
        check(store.getLatestSession().credentials() == session)
    }

    suspend fun exchange(session: PoopakSessionCredentials) = withTimeoutOrNull(30_000L) {
        verify(session)
        auth.authenticate(checkNotNull(backend), session.accessToken).also { verify(session) }
    } ?: error("Exchange timed out")

    private suspend fun <T : Any> request(session: PoopakSessionCredentials, call: suspend (String) -> T): T {
        repeat(2) { attempt ->
            val token = exchange(session)
            try {
                val result = withTimeoutOrNull(30_000L) { call("Bearer ${token.jwt}") } ?: error("Request timed out")
                verify(session)
                return result
            } catch (e: HttpException) {
                if (attempt != 0 || e.code() != 401) throw e
            }
        }
        error("Unauthorised")
    }

    suspend fun load(session: PoopakSessionCredentials) = request(session) { bearer ->
        coroutineScope {
            val banners = async {
                try {
                    withTimeoutOrNull(10_000L) {
                        api.banners(bearer).mapNotNull { item ->
                            try {
                                json().decodeFromJsonElement<Banner>(item).takeUnless { it.icon.isNullOrBlank() }
                            } catch (_: SerializationException) {
                                null
                            }
                        }
                    }.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is HttpException && e.code() == 401) throw e
                    emptyList()
                }
            }
            Catalogue(api.categories(bearer), banners.await(), "${backend}${SERVICE_PATH}get_poopak_app_icon")
        }
    }

    suspend fun categories(session: PoopakSessionCredentials) = request(session, api::categories)

    suspend fun setPinned(session: PoopakSessionCredentials, id: Int, pinned: Boolean) = request(session) {
        if (pinned) api.pin(it, id) else api.unpin(it, id)
    }
}
