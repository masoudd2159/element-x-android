/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.excel.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.excel.api.canAccessExcel
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.powerlevels.canOwnUserSendRoomMessage
import io.element.android.libraries.matrix.api.room.powerlevels.isEligibleForRoomDocument
import io.element.android.libraries.matrix.api.room.powerlevels.permissionsFlow
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import poopak.android.auth.PoopakJwtRepository
import poopak.android.auth.httpsRoot
import poopak.android.auth.poopakCredentials
import poopak.android.brandconfig.BrandFeatureConfig
import poopak.android.brandconfig.BrandHosts

@Inject
class ExcelPresenter(
    private val client: MatrixClient,
    private val sessionStore: SessionStore,
    private val repository: PoopakJwtRepository,
    private val brandHosts: BrandHosts,
    private val brandFeatureConfig: BrandFeatureConfig,
) {
    @Composable
    internal fun present(room: JoinedRoom): ExcelState {
        var attempt by remember(room) { mutableIntStateOf(0) }
        val info by room.roomInfoFlow.collectAsState()
        var roomActive by remember(room) { mutableStateOf(room.roomCoroutineScope.isActive) }
        LaunchedEffect(room) {
            room.roomCoroutineScope.coroutineContext[Job]?.join()
            roomActive = false
        }
        val eligible = brandFeatureConfig.hasExcel && roomActive &&
            room.sessionId == client.sessionId && info.isEncrypted != null && room.isEligibleForRoomDocument(info)
        val permission = if (eligible) {
            key(room, attempt) {
                remember(room) {
                    room.permissionsFlow<Boolean?>(null, invalidateBeforeLookup = true) {
                        it.canOwnUserSendRoomMessage(room.info().isEncrypted == true)
                    }
                }.collectAsState(null).value
            }
        } else {
            false
        }
        // Discard the document whenever room eligibility or the observed permission changes.
        var status by remember(room, attempt, eligible, permission) { mutableStateOf<ExcelStatus>(ExcelStatus.Loading) }
        // Keep the save operation alive across JWT renewal only within this authorised Matrix session.
        var exportSession by remember(room, attempt, eligible, permission) { mutableStateOf<Any?>(null) }
        LaunchedEffect(room, attempt, eligible, permission) {
            if (!eligible || permission == false) {
                status = ExcelStatus.AccessError
                return@LaunchedEffect
            }
            if (permission == null) {
                // A failed or stalled initial lookup must not leave the screen loading indefinitely.
                delay(30_000L)
                status = ExcelStatus.AccessError
                return@LaunchedEffect
            }
            val config = ExcelConfig.from(brandHosts, room.roomId)
            if (config == null || httpsRoot(client.homeserverUrl) != config.backend) {
                status = ExcelStatus.AuthenticationError
                return@LaunchedEffect
            }
            try {
                val credentials = { session: SessionData? ->
                    session.poopakCredentials(config.backend, client.sessionId.value, client.deviceId.value)
                }
                sessionStore.sessionsFlow().map { credentials(it.firstOrNull()) }.distinctUntilChanged().collectLatest { current ->
                    exportSession = null
                    status = ExcelStatus.Loading
                    if (current == null) {
                        status = ExcelStatus.AuthenticationError
                        return@collectLatest
                    }
                    var expiredBeforeLoad = false
                    while (withTimeoutOrNull(30_000L) { credentials(sessionStore.getLatestSession()) } == current) {
                        if (!room.canAccessExcel()) {
                            status = ExcelStatus.AccessError
                            return@collectLatest
                        }
                        val token = try {
                            withTimeoutOrNull(30_000L) { repository.authenticate(config.backend, current.accessToken) }
                        } catch (exception: CancellationException) {
                            throw exception
                        } catch (_: Exception) {
                            status = ExcelStatus.AuthenticationError
                            return@collectLatest
                        }
                        if (token == null) {
                            status = ExcelStatus.AuthenticationError
                            return@collectLatest
                        }
                        // Recheck after the exchange, before publishing any authenticated document.
                        if (!room.canAccessExcel()) {
                            status = ExcelStatus.AccessError
                            return@collectLatest
                        }
                        if (withTimeoutOrNull(30_000L) { credentials(sessionStore.getLatestSession()) } != current) {
                            status = ExcelStatus.AuthenticationError
                            return@collectLatest
                        }
                        if (token.expiresAtMillis?.let { it <= System.currentTimeMillis() } == true) {
                            if (expiredBeforeLoad) {
                                status = ExcelStatus.AuthenticationError
                                return@collectLatest
                            }
                            expiredBeforeLoad = true
                            continue
                        }
                        expiredBeforeLoad = false
                        if (exportSession == null) exportSession = Any()
                        status = ExcelStatus.Document(config, token)
                        val expiry = token.expiresAtMillis ?: return@collectLatest
                        while (expiry > System.currentTimeMillis()) {
                            delay((expiry - System.currentTimeMillis()).coerceIn(1L, 60_000L))
                        }
                        status = ExcelStatus.Loading
                    }
                    status = ExcelStatus.AuthenticationError
                }
                status = ExcelStatus.AuthenticationError
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                status = ExcelStatus.AuthenticationError
            }
        }
        val visibleStatus = when {
            !eligible || permission == false -> ExcelStatus.AccessError
            permission == null && status != ExcelStatus.AccessError -> ExcelStatus.Loading
            else -> status
        }
        val canExport = visibleStatus is ExcelStatus.Document || visibleStatus == ExcelStatus.Loading
        return ExcelState(visibleStatus, exportSession.takeIf { canExport }) { attempt++ }
    }
}
