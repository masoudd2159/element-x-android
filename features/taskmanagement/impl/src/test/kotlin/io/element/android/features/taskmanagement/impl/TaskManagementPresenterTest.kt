/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.taskmanagement.api.TaskManagementMode
import io.element.android.features.taskmanagement.api.canAccessTaskManagement
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.MessageEventType
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.room.powerlevels.FakeRoomPermissions
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import poopak.android.brandconfig.BrandFeatureConfig
import poopak.android.brandconfig.BrandHosts

class TaskManagementPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val hosts = BrandHosts("matrix.example.test", "web.example.test", "services.example.test")
    private val config = requireNotNull(TaskManagementConfig.from(hosts))
    private val client = FakeMatrixClient()
    private val session = aSessionData(sessionId = client.sessionId.value, isTokenValid = true)
        .copy(homeserverUrl = "https://matrix.example.test", deviceId = client.deviceId.value)
    private val flags = mockk<BrandFeatureConfig> { every { hasTaskManagement } returns true }
    private val repository = mockk<TaskManagementRepository>()

    @Test
    fun `revoking room permission cancels an exchange in flight`() = runTest {
        val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(
            sessionId = client.sessionId,
            roomPermissions = FakeRoomPermissions(canSendMessage = { true }),
            getUpdatedMemberResult = { Result.success(aRoomMember(userId = it)) },
        ))
        val presenter = TaskManagementPresenter(client, InMemorySessionStore(listOf(session)), repository, hosts, flags)
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        coEvery { repository.authenticate(any(), session.accessToken) } coAnswers {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        Presenter { presenter.present(TaskManagementMode.Room(room)) }.test {
            started.await()
            room.baseRoom.givenRoomPermissions(FakeRoomPermissions())
            cancelled.await()
            var state = awaitItem()
            while (state.context !is AsyncData.Failure) state = awaitItem()
            assertThat(state.authentication).isNotInstanceOf(AuthenticationState.Authenticated::class.java)
            coVerify(exactly = 1) { repository.authenticate(any(), session.accessToken) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `disabled task management cannot start dashboard or restored room authentication`() = runTest {
        every { flags.hasTaskManagement } returns false
        val presenter = TaskManagementPresenter(client, InMemorySessionStore(listOf(session)), repository, hosts, flags)
        for (mode in listOf(TaskManagementMode.Dashboard, TaskManagementMode.Room(FakeJoinedRoom()))) {
            Presenter { presenter.present(mode) }.test {
                assertThat(awaitItem().context).isInstanceOf(AsyncData.Failure::class.java)
            }
        }
        coVerify(exactly = 0) { repository.authenticate(any(), any()) }
    }

    @Test
    fun `dashboard rejects a replacement device for the same user`() = runTest {
        val store = InMemorySessionStore(listOf(session.copy(deviceId = "replacement")))
        TaskManagementPresenter(client, store, repository, hosts, flags).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Error)
            coVerify(exactly = 0) { repository.authenticate(any(), any()) }
        }
    }

    @Test
    fun `room mode resolves and updates the current member before dropping the context when the room is left`() = runTest {
        val currentSession = session
        val store = InMemorySessionStore(listOf(currentSession))
        val auth = TaskManagementAuth(config, "fake-jwt", null)
        coEvery { repository.authenticate(any(), currentSession.accessToken) } returns auth
        var powerLevel = 37L
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                sessionId = client.sessionId,
                initialRoomInfo = aRoomInfo(name = "Project board"),
                roomPermissions = FakeRoomPermissions(canSendMessage = { true }),
                getUpdatedMemberResult = { userId ->
                    assertThat(userId).isEqualTo(client.sessionId)
                    Result.success(aRoomMember(userId = userId, powerLevel = powerLevel))
                },
            )
        )
        val presenter = TaskManagementPresenter(client, store, repository, hosts, flags)
        Presenter { presenter.present(TaskManagementMode.Room(room)) }.test {
            var state = awaitItem()
            while (state.context !is AsyncData.Success || state.authentication !is AuthenticationState.Authenticated) {
                state = awaitItem()
            }
            assertThat(state.context).isEqualTo(AsyncData.Success(TaskManagementContext.Room(room.roomId, "Project board", 37L)))

            powerLevel = 12L
            room.baseRoom.givenRoomPermissions(FakeRoomPermissions(canSendMessage = { true }))
            val updatedContext = AsyncData.Success(TaskManagementContext.Room(room.roomId, "Project board", 12L))
            var updated = awaitItem().context
            while (updated != updatedContext) updated = awaitItem().context

            room.givenRoomInfo(room.info().copy(currentUserMembership = CurrentUserMembership.LEFT))
            var context = awaitItem().context
            while (context !is AsyncData.Failure) context = awaitItem().context
            assertThat(context.dataOrNull()).isNull()
        }
    }

    @Test
    fun `navigation permission gate checks the current message event type and power levels`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isEncrypted = false),
                roomPermissions = FakeRoomPermissions(canSendMessage = { it == MessageEventType.RoomEncrypted }),
            )
        )
        assertThat(room.canAccessTaskManagement()).isFalse()

        room.givenRoomInfo(room.info().copy(isEncrypted = true))
        assertThat(room.canAccessTaskManagement()).isTrue()

        room.baseRoom.givenRoomPermissions(FakeRoomPermissions())
        assertThat(room.canAccessTaskManagement()).isFalse()

        room.baseRoom.givenRoomPermissions(FakeRoomPermissions(canSendMessage = { true }))
        room.givenRoomInfo(room.info().copy(isEncrypted = null))
        assertThat(room.canAccessTaskManagement()).isFalse()
    }

    @Test
    fun `room mode denies a restored read-only destination before loading member context`() = runTest {
        val currentSession = session
        val store = InMemorySessionStore(listOf(currentSession))
        coEvery { repository.authenticate(any(), currentSession.accessToken) } returns TaskManagementAuth(config, "fake-jwt", null)
        var memberLookups = 0
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                sessionId = client.sessionId,
                roomPermissions = FakeRoomPermissions(),
                getUpdatedMemberResult = {
                    memberLookups++
                    Result.success(aRoomMember(userId = it))
                },
            )
        )
        val presenter = TaskManagementPresenter(client, store, repository, hosts, flags)
        Presenter { presenter.present(TaskManagementMode.Room(room)) }.test {
            var context = awaitItem().context
            while (context !is AsyncData.Failure) context = awaitItem().context
            assertThat(context.dataOrNull()).isNull()
            assertThat(memberLookups).isEqualTo(0)
            coVerify(exactly = 0) { repository.authenticate(any(), any()) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an active room loses its document context when message permission is revoked`() = runTest {
        val currentSession = session
        val store = InMemorySessionStore(listOf(currentSession))
        coEvery { repository.authenticate(any(), currentSession.accessToken) } returns TaskManagementAuth(config, "fake-jwt", null)
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                sessionId = client.sessionId,
                initialRoomInfo = aRoomInfo(isEncrypted = false),
                roomPermissions = FakeRoomPermissions(canSendMessage = { it == MessageEventType.RoomMessage }),
                getUpdatedMemberResult = { Result.success(aRoomMember(userId = it, powerLevel = 37L)) },
            )
        )
        val presenter = TaskManagementPresenter(client, store, repository, hosts, flags)
        Presenter { presenter.present(TaskManagementMode.Room(room)) }.test {
            var state = awaitItem()
            while (state.context !is AsyncData.Success || state.authentication !is AuthenticationState.Authenticated) state = awaitItem()

            // A message event power-level change may leave RoomInfo unchanged.
            room.baseRoom.givenRoomPermissions(FakeRoomPermissions())
            do {
                state = awaitItem()
            } while (state.context !is AsyncData.Failure)
            assertThat(state.authentication).isNotInstanceOf(AuthenticationState.Authenticated::class.java)

            room.baseRoom.givenRoomPermissions(FakeRoomPermissions(canSendMessage = { it == MessageEventType.RoomMessage }))
            var context = awaitItem().context
            while (context !is AsyncData.Success) context = awaitItem().context

            // Encryption changes which event type the homeserver authorizes.
            room.givenRoomInfo(room.info().copy(isEncrypted = true))
            context = awaitItem().context
            while (context !is AsyncData.Failure) context = awaitItem().context
            assertThat(context.dataOrNull()).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `room mode fails closed when the current member cannot be resolved`() = runTest {
        val currentSession = session
        val store = InMemorySessionStore(listOf(currentSession))
        coEvery { repository.authenticate(any(), currentSession.accessToken) } returns TaskManagementAuth(config, "fake-jwt", null)
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                sessionId = client.sessionId,
                roomPermissions = FakeRoomPermissions(canSendMessage = { true }),
                getUpdatedMemberResult = { Result.failure(IllegalStateException("Member unavailable")) },
            )
        )
        val presenter = TaskManagementPresenter(client, store, repository, hosts, flags)
        Presenter { presenter.present(TaskManagementMode.Room(room)) }.test {
            var context = awaitItem().context
            while (context !is AsyncData.Failure) context = awaitItem().context
            assertThat(context.dataOrNull()).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a room from another session cannot request a JWT`() = runTest {
        val store = InMemorySessionStore(listOf(session))
        val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(sessionId = SessionId("@other:matrix.example.test")))
        val presenter = TaskManagementPresenter(client, store, repository, hosts, flags)
        Presenter { presenter.present(TaskManagementMode.Room(room)) }.test {
            var state = awaitItem()
            while (state.authentication != AuthenticationState.Error) state = awaitItem()
            assertThat(state.context).isInstanceOf(AsyncData.Failure::class.java)
            coVerify(exactly = 0) { repository.authenticate(any(), any()) }
        }
    }

    @Test
    fun `a room cannot authenticate with another device session of the same account`() = runTest {
        val store = InMemorySessionStore(listOf(session.copy(deviceId = "another-device")))
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                sessionId = client.sessionId,
                roomPermissions = FakeRoomPermissions(canSendMessage = { true }),
                getUpdatedMemberResult = { Result.success(aRoomMember(userId = it)) },
            )
        )
        val presenter = TaskManagementPresenter(client, store, repository, hosts, flags)
        Presenter { presenter.present(TaskManagementMode.Room(room)) }.test {
            var state = awaitItem()
            while (state.authentication != AuthenticationState.Error) state = awaitItem()
            coVerify(exactly = 0) { repository.authenticate(any(), any()) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `logout removes the active authentication context`() = runTest {
        val store = InMemorySessionStore(listOf(session))
        val auth = TaskManagementAuth(config, "fake-jwt", null)
        coEvery { repository.authenticate(any(), session.accessToken) } returns auth
        TaskManagementPresenter(client, store, repository, hosts, flags).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            assertThat((awaitItem().authentication as AuthenticationState.Authenticated).auth).isSameInstanceAs(auth)
            store.removeSession(session.userId)
            val next = awaitItem().authentication
            assertThat(if (next is AuthenticationState.Loading) awaitItem().authentication else next).isEqualTo(AuthenticationState.Error)
            coVerify(exactly = 1) { repository.authenticate(any(), any()) }
        }
    }

    @Test
    fun `access token change replaces the previous JWT context`() = runTest {
        val store = InMemorySessionStore(listOf(session))
        val first = TaskManagementAuth(config, "fake-first-jwt", null)
        val second = TaskManagementAuth(config, "fake-second-jwt", null)
        coEvery { repository.authenticate(any(), session.accessToken) } returns first
        coEvery { repository.authenticate(any(), "changed-token") } returns second
        TaskManagementPresenter(client, store, repository, hosts, flags).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            assertThat((awaitItem().authentication as AuthenticationState.Authenticated).auth).isSameInstanceAs(first)
            store.updateData(session.copy(accessToken = "changed-token"))
            val next = awaitItem().authentication
            val authenticated = if (next is AuthenticationState.Loading) awaitItem().authentication else next
            assertThat((authenticated as AuthenticationState.Authenticated).auth).isSameInstanceAs(second)
            coVerify(exactly = 1) { repository.authenticate(any(), "changed-token") }
        }
    }

    @Test
    fun `replaced Matrix token cancels the obsolete JWT request`() = runTest {
        val store = InMemorySessionStore(listOf(session))
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val replacement = TaskManagementAuth(config, "fake-replacement-jwt", null)
        coEvery { repository.authenticate(any(), session.accessToken) } coAnswers {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        coEvery { repository.authenticate(any(), "changed-token") } returns replacement
        TaskManagementPresenter(client, store, repository, hosts, flags).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            started.await()
            store.updateData(session.copy(accessToken = "changed-token"))
            cancelled.await()
            val authenticated = awaitItem().authentication as AuthenticationState.Authenticated
            assertThat(authenticated.auth).isSameInstanceAs(replacement)
        }
    }

    @Test
    fun `JWT expiring before handoff triggers renewal`() = runTest {
        val store = InMemorySessionStore(listOf(session))
        val expiring = TaskManagementAuth(config, "fake-expiring-jwt", System.currentTimeMillis())
        val renewed = TaskManagementAuth(config, "fake-renewed-jwt", null)
        coEvery { repository.authenticate(any(), session.accessToken) } returnsMany listOf(expiring, renewed)
        TaskManagementPresenter(client, store, repository, hosts, flags).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            var authentication = awaitItem().authentication
            while (authentication !is AuthenticationState.Authenticated || authentication.auth !== renewed) {
                authentication = awaitItem().authentication
            }
            coVerify(exactly = 2) { repository.authenticate(any(), session.accessToken) }
        }
    }

    @Test
    fun `switching active accounts invalidates the previous dashboard and uses the new access token`() = runTest {
        val other = session.copy(userId = "@other:matrix.example.test", accessToken = "other-token")
        val sessions = MutableStateFlow(listOf(session, other))
        val store = mockk<SessionStore> {
            every { sessionsFlow() } returns sessions
            coEvery { getLatestSession() } coAnswers { sessions.value.firstOrNull() }
        }
        val original = TaskManagementAuth(config, "fake-original-jwt", null)
        val replacement = TaskManagementAuth(config, "fake-other-jwt", null)
        coEvery { repository.authenticate(any(), session.accessToken) } returns original
        coEvery { repository.authenticate(any(), other.accessToken) } returns replacement
        TaskManagementPresenter(client, store, repository, hosts, flags).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            assertThat((awaitItem().authentication as AuthenticationState.Authenticated).auth).isSameInstanceAs(original)
            sessions.value = listOf(other, session)
            val next = awaitItem().authentication
            assertThat(if (next is AuthenticationState.Loading) awaitItem().authentication else next).isEqualTo(AuthenticationState.Error)
        }
        val otherClient = FakeMatrixClient(sessionId = SessionId(other.userId))
        TaskManagementPresenter(otherClient, store, repository, hosts, flags).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            assertThat((awaitItem().authentication as AuthenticationState.Authenticated).auth).isSameInstanceAs(replacement)
        }
        coVerify(exactly = 1) { repository.authenticate(any(), session.accessToken) }
        coVerify(exactly = 1) { repository.authenticate(any(), other.accessToken) }
    }

    @Test
    fun `another active account cannot request a JWT through the previous client`() = runTest {
        val other = session.copy(userId = "@other:matrix.example.test")
        val store = InMemorySessionStore(listOf(other, session))
        TaskManagementPresenter(client, store, repository, hosts, flags).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Error)
            coVerify(exactly = 0) { repository.authenticate(any(), any()) }
        }
    }

    @Test
    fun `a session on a different homeserver is rejected before authentication`() = runTest {
        val store = InMemorySessionStore(listOf(session.copy(homeserverUrl = "https://other.example.test")))
        TaskManagementPresenter(client, store, repository, hosts, flags).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Error)
            coVerify(exactly = 0) { repository.authenticate(any(), any()) }
        }
    }
}
