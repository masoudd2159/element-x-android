/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.taskmanagement.api.TaskManagementMode
import io.element.android.features.taskmanagement.api.canAccessTaskManagement
import io.element.android.features.taskmanagement.api.isEligibleForTaskManagement
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import poopak.android.brandconfig.BrandHosts
import retrofit2.HttpException
import timber.log.Timber

sealed interface AuthenticationState {
    data object Loading : AuthenticationState
    data object Error : AuthenticationState
    class Authenticated(val auth: TaskManagementAuth) : AuthenticationState
}

sealed interface TaskManagementContext {
    data object Dashboard : TaskManagementContext
    data class Room(val id: RoomId, val name: String, val powerLevel: Long) : TaskManagementContext
}

data class TaskManagementState(
    val authentication: AuthenticationState,
    val context: AsyncData<TaskManagementContext>,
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
    override fun present(): TaskManagementState = present(TaskManagementMode.Dashboard)

    @Composable
    fun present(mode: TaskManagementMode): TaskManagementState {
        var attempt by remember(mode) { mutableIntStateOf(0) }
        val context = when (mode) {
            TaskManagementMode.Dashboard -> AsyncData.Success(TaskManagementContext.Dashboard)
            is TaskManagementMode.Room -> presentRoomContext(mode.joinedRoom, attempt)
        }
        var authentication by remember(mode, attempt) { mutableStateOf<AuthenticationState>(AuthenticationState.Loading) }
        LaunchedEffect(mode, attempt) {
            if (mode is TaskManagementMode.Room && mode.joinedRoom.sessionId != client.sessionId) {
                authentication = AuthenticationState.Error
                return@LaunchedEffect
            }
            val config = TaskManagementConfig.from(brandHosts)
            if (config == null) {
                Timber.w("TaskManagement: invalid brand configuration")
                authentication = AuthenticationState.Error
                return@LaunchedEffect
            }
            try {
                sessionStore.sessionsFlow()
                    .map { it.firstOrNull().credentials(config, mode) }
                    .distinctUntilChanged()
                    .collectLatest { credentials ->
                        authentication = AuthenticationState.Loading
                        if (credentials == null) {
                            Timber.w("TaskManagement: session unavailable or invalidated")
                            authentication = AuthenticationState.Error
                            return@collectLatest
                        }
                        while (sessionStore.getLatestSession().credentials(config, mode) == credentials) {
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
                            if (sessionStore.getLatestSession().credentials(config, mode) != credentials) return@collectLatest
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
        return TaskManagementState(authentication, context) {
            Timber.d("TaskManagement: retry requested")
            attempt++
        }
    }

    @Composable
    private fun presentRoomContext(room: JoinedRoom, attempt: Int): AsyncData<TaskManagementContext> {
        val info by room.roomInfoFlow.collectAsState()
        var roomActive by remember(room) { mutableStateOf(room.roomCoroutineScope.isActive) }
        LaunchedEffect(room) {
            val roomJob = room.roomCoroutineScope.coroutineContext[Job] ?: return@LaunchedEffect
            roomJob.join()
            roomActive = false
        }
        val eligible = roomActive && room.sessionId == client.sessionId && room.isEligibleForTaskManagement(info)
        val roomName = info.name.orEmpty()
        val powerLevels = info.roomPowerLevels
        val isEncrypted = info.isEncrypted
        val isPrivilegedCreator = info.privilegedCreatorRole && room.sessionId in info.creators
        var context by remember(room, attempt, eligible, roomName, powerLevels, isEncrypted, isPrivilegedCreator) {
            mutableStateOf<AsyncData<TaskManagementContext>>(AsyncData.Loading())
        }
        if (!eligible) return AsyncData.Failure(IllegalStateException("Room is unavailable"))

        LaunchedEffect(room, attempt, roomName, powerLevels, isEncrypted, isPrivilegedCreator) {
            try {
                room.powerLevelsUpdates.onStart { emit(Unit) }.collectLatest {
                    // Discard the old document while verifying the room permissions and effective level again.
                    context = AsyncData.Loading()
                    val roomContext = try {
                        withTimeoutOrNull(30_000L) {
                            if (!room.canAccessTaskManagement()) return@withTimeoutOrNull null
                            val member = room.getUpdatedMember(room.sessionId).getOrThrow()
                            if (member.userId == room.sessionId && member.membership == RoomMembershipState.JOIN &&
                                room.canAccessTaskManagement()
                            ) {
                                TaskManagementContext.Room(room.roomId, room.info().name.orEmpty(), member.powerLevel)
                            } else {
                                null
                            }
                        }
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        Timber.w("TaskManagement: room context lookup failed (%s)", exception.javaClass.simpleName)
                        null
                    }
                    context = if (roomContext != null) {
                        AsyncData.Success(roomContext)
                    } else {
                        AsyncData.Failure(IllegalStateException("Room membership, message permission or power level unavailable"))
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Timber.w("TaskManagement: room observation failed (%s)", exception.javaClass.simpleName)
                context = AsyncData.Failure(IllegalStateException("Room information unavailable"))
            }
        }
        return context
    }

    private fun SessionData?.credentials(config: TaskManagementConfig, mode: TaskManagementMode): SessionCredentials? {
        return this?.takeIf {
            it.userId == client.sessionId.value &&
                (mode !is TaskManagementMode.Room || it.deviceId == client.deviceId.value) &&
                it.isTokenValid && it.accessToken.isNotBlank() && config.ownsHomeserver(it.homeserverUrl)
        }?.let { SessionCredentials(it.deviceId, it.accessToken, it.loginTimestamp?.time) }
    }
}

private data class SessionCredentials(val deviceId: String, val accessToken: String, val loginTimestamp: Long?) {
    override fun toString() = "SessionCredentials"
}
