/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import poopak.android.brandconfig.BrandHosts
import retrofit2.HttpException
import timber.log.Timber

sealed interface AuthenticationState {
    data object Loading : AuthenticationState
    data object Error : AuthenticationState
    class Authenticated(val auth: TaskManagementAuth) : AuthenticationState
}

data class TaskManagementState(
    val authentication: AuthenticationState,
    val retry: () -> Unit,
)

@Inject
class TaskManagementPresenter(
    private val client: MatrixClient,
    private val sessionStore: SessionStore,
    private val repository: TaskManagementRepository,
    private val brandHosts: BrandHosts,
) : Presenter<TaskManagementState> {
    @Composable
    override fun present(): TaskManagementState {
        var attempt by remember { mutableIntStateOf(0) }
        var authentication by remember(attempt) { mutableStateOf<AuthenticationState>(AuthenticationState.Loading) }
        LaunchedEffect(attempt) {
            val config = TaskManagementConfig.from(brandHosts)
            if (config == null) {
                Timber.w("TaskManagement: invalid brand configuration")
                authentication = AuthenticationState.Error
                return@LaunchedEffect
            }
            try {
                sessionStore.sessionsFlow()
                    .map { it.firstOrNull().credentials(config) }
                    .distinctUntilChanged()
                    .collectLatest { credentials ->
                        authentication = AuthenticationState.Loading
                        if (credentials == null) {
                            Timber.w("TaskManagement: session unavailable or invalidated")
                            authentication = AuthenticationState.Error
                            return@collectLatest
                        }
                        while (sessionStore.getLatestSession().credentials(config) == credentials) {
                            Timber.d("TaskManagement: authentication started")
                            val auth = try {
                                withTimeoutOrNull(30_000L) {
                                    repository.authenticate(config, credentials.accessToken)
                                }
                            } catch (exception: CancellationException) {
                                throw exception
                            } catch (exception: Exception) {
                                // Keep observing session changes after a failed exchange.
                                Timber.w(
                                    "TaskManagement: JWT request failed (%s, HTTP %s)",
                                    exception.javaClass.simpleName,
                                    (exception as? HttpException)?.code(),
                                )
                                authentication = AuthenticationState.Error
                                return@collectLatest
                            }
                            if (sessionStore.getLatestSession().credentials(config) != credentials) return@collectLatest
                            if (auth == null) {
                                Timber.w("TaskManagement: JWT request timed out")
                                authentication = AuthenticationState.Error
                                return@collectLatest
                            }
                            Timber.d("TaskManagement: JWT received for active session")
                            authentication = AuthenticationState.Authenticated(auth)
                            val expiry = auth.expiresAtMillis ?: return@collectLatest
                            while (expiry > System.currentTimeMillis()) {
                                delay((expiry - System.currentTimeMillis()).coerceIn(1L, 60_000L))
                            }
                            // Remove the expired document before obtaining another JWT using the current session.
                            authentication = AuthenticationState.Loading
                        }
                    }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                // Exception messages and response bodies may contain credentials.
                Timber.w("TaskManagement: session observation failed (%s)", exception.javaClass.simpleName)
                authentication = AuthenticationState.Error
            }
        }
        return TaskManagementState(authentication) {
            Timber.d("TaskManagement: retry requested")
            attempt++
        }
    }

    private fun SessionData?.credentials(config: TaskManagementConfig): SessionCredentials? {
        return this?.takeIf {
            it.userId == client.sessionId.value && it.isTokenValid && it.accessToken.isNotBlank() && config.ownsHomeserver(it.homeserverUrl)
        }?.let { SessionCredentials(it.deviceId, it.accessToken, it.loginTimestamp?.time) }
    }
}

private data class SessionCredentials(val deviceId: String, val accessToken: String, val loginTimestamp: Long?) {
    override fun toString() = "SessionCredentials"
}
