/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.services.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.bumble.appyx.core.node.Node
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.element.android.features.services.api.ServicesRenderer
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.architecture.appyx.launchMolecule
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.permalink.PermalinkParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import poopak.android.auth.PoopakSessionCredentials

internal data class Catalogue(val categories: List<Category>, val banners: List<Banner>, val iconEndpoint: String)

internal sealed interface ServicesEvent {
    data object Refresh : ServicesEvent
    data class Toggle(val id: Int) : ServicesEvent
}

internal data class ServicesState(
    val catalogue: Catalogue? = null,
    val loading: Boolean = true,
    val pendingId: Int? = null,
    val error: Int? = null,
    val identity: Any = Any(),
    val prepare: suspend (ServiceLink) -> Destination = { error("Unavailable") },
    val eventSink: (ServicesEvent) -> Unit = {},
)

@Inject
internal class ServicesPresenter(private val repository: ServicesRepository, private val parser: PermalinkParser) : Presenter<ServicesState> {
    @Composable
    override fun present(): ServicesState {
        var attempt by remember { mutableIntStateOf(0) }
        var state by remember { mutableStateOf(ServicesState()) }
        LaunchedEffect(attempt) {
            val unavailable = ServicesState(loading = false, error = R.string.error_services_load, eventSink = { attempt++ })
            try {
                repository.sessions().collectLatest { session ->
                    if (session == null) {
                        state = unavailable
                    } else {
                        observe(session) { state = it }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state = unavailable
            }
        }
        return state
    }

    private suspend fun observe(session: PoopakSessionCredentials, publish: (ServicesState) -> Unit): Unit = coroutineScope {
        var current = ServicesState(loading = false, prepare = { repository.prepare(session, parser, it) })
        fun update(next: ServicesState) {
            current = next
            publish(next)
        }
        fun dispatch(event: ServicesEvent) {
            if (!isActive || current.loading || current.pendingId != null) return
            when (event) {
                ServicesEvent.Refresh -> {
                    update(current.copy(loading = true, error = null))
                    launch {
                        try {
                            val catalogue = repository.load(session)
                            update(current.copy(catalogue = catalogue, loading = false))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            update(current.copy(loading = false, error = R.string.error_services_load))
                        }
                    }
                }
                is ServicesEvent.Toggle -> {
                    val id = event.id
                    if (current.error == R.string.error_services_load) return
                    val app = current.catalogue?.categories?.firstNotNullOfOrNull { it.apps?.find { app -> app.id == id } } ?: return
                    update(current.copy(pendingId = id, error = null))
                    launch {
                        try {
                            repository.setPinned(session, id, !app.pinned)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            update(current.copy(pendingId = null, error = R.string.error_services_pin))
                            return@launch
                        }
                        // The server owns pinned membership, ordering and the theme for each occurrence.
                        // Retry a failed read independently so we never replay a successful mutation.
                        try {
                            val categories = repository.categories(session)
                            update(current.copy(catalogue = current.catalogue?.copy(categories = categories), pendingId = null))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            update(current.copy(pendingId = null, error = R.string.error_services_load))
                        }
                    }
                }
            }
        }
        current = current.copy(eventSink = ::dispatch)
        dispatch(ServicesEvent.Refresh)
        kotlinx.coroutines.awaitCancellation()
    }
}

@Inject
@ContributesBinding(SessionScope::class)
class DefaultServicesFactory internal constructor(private val createPresenter: () -> ServicesPresenter) : ServicesRenderer.Factory {
    override fun create(parent: Node): ServicesRenderer {
        val presenter = createPresenter()
        val states = parent.launchMolecule { presenter.present() }
        return ServicesRenderer { modifier, onMatrixLink, onHome ->
            val state by states.collectAsState()
            key(state.identity) {
                ServicesView(state, modifier, onMatrixLink, onHome)
            }
        }
    }
}
