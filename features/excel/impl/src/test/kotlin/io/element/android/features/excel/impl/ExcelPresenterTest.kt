/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.excel.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.excel.api.canAccessExcel
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.MessageEventType
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.tombstone.SuccessorRoom
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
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
import poopak.android.auth.PoopakJwt
import poopak.android.auth.PoopakJwtRepository
import poopak.android.brandconfig.BrandFeatureConfig
import poopak.android.brandconfig.BrandHosts

class ExcelPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val hosts = BrandHosts("matrix.example.test", "web.example.test", "sheet.example.test")
    private val client = FakeMatrixClient(homeserverUrl = "https://matrix.example.test")
    private val session = aSessionData(sessionId = client.sessionId.value, isTokenValid = true)
        .copy(deviceId = client.deviceId.value, homeserverUrl = client.homeserverUrl)
    private val repository = mockk<PoopakJwtRepository>()
    private val jwt = PoopakJwt("test-jwt", null)
    private val flags = BrandFeatureConfig(
        hasMessages = true,
        hasServices = false,
        hasCalendar = true,
        hasTaskManagement = false,
        hasExcel = true,
        hasSpaces = false,
        hasStartChat = true,
    )

    private fun room(sessionId: SessionId = client.sessionId) = FakeJoinedRoom(
        baseRoom = FakeBaseRoom(
            sessionId = sessionId,
            roomPermissions = FakeRoomPermissions(canSendMessage = { it == MessageEventType.RoomMessage }),
            getUpdatedMemberResult = { Result.success(aRoomMember(userId = it)) },
        )
    )

    @Test
    fun `revoking room permission cancels an exchange in flight`() = runTest {
        val room = room()
        val presenter = ExcelPresenter(client, InMemorySessionStore(listOf(session)), repository, hosts, flags)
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
        Presenter { presenter.present(room) }.test {
            started.await()
            room.baseRoom.givenRoomPermissions(FakeRoomPermissions())
            cancelled.await()
            var state = awaitItem()
            while (state.status != ExcelStatus.AccessError) state = awaitItem()
            assertThat(state.exportSession).isNull()
            coVerify(exactly = 1) { repository.authenticate(any(), session.accessToken) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the document disappears when permission is revoked and returns when restored`() = runTest {
        val room = room()
        val store = InMemorySessionStore(listOf(session))
        coEvery { repository.authenticate(any(), session.accessToken) } returns jwt
        val presenter = ExcelPresenter(client, store, repository, hosts, flags)
        Presenter { presenter.present(room) }.test {
            assertThat(awaitItem().status).isEqualTo(ExcelStatus.Loading)
            var state = awaitItem()
            while (state.status !is ExcelStatus.Document) state = awaitItem()
            assertThat(state.status.token).isSameInstanceAs(jwt)

            val exportSession = state.exportSession
            assertThat(exportSession).isNotNull()
            room.baseRoom.givenRoomPermissions(FakeRoomPermissions())
            do {
                state = awaitItem()
            } while (state.status != ExcelStatus.AccessError)
            assertThat(state.exportSession).isNull()
            room.baseRoom.givenRoomPermissions(FakeRoomPermissions(canSendMessage = { true }))
            do {
                state = awaitItem()
            } while (state.status !is ExcelStatus.Document)

            assertThat(state.exportSession).isNotSameInstanceAs(exportSession)
            room.givenRoomInfo(room.info().copy(currentUserMembership = CurrentUserMembership.LEFT))
            do {
                state = awaitItem()
            } while (state.status != ExcelStatus.AccessError)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `encrypted rooms must check the encrypted event type and invalid rooms are denied`() = runTest {
        val room = room()
        assertThat(room.canAccessExcel()).isTrue()
        room.givenRoomInfo(room.info().copy(isEncrypted = true))
        assertThat(room.canAccessExcel()).isFalse()
        room.baseRoom.givenRoomPermissions(FakeRoomPermissions(canSendMessage = { it == MessageEventType.RoomEncrypted }))
        assertThat(room.canAccessExcel()).isTrue()
        val joined = room.info()
        for (info in listOf(
            joined.copy(isSpace = true),
            joined.copy(currentUserMembership = CurrentUserMembership.LEFT),
            joined.copy(successorRoom = SuccessorRoom(RoomId("!replaced:example.test"), null)),
            joined.copy(id = RoomId("!different:example.test")),
            joined.copy(isEncrypted = null),
        )) {
            room.givenRoomInfo(info)
            assertThat(room.canAccessExcel()).isFalse()
        }

        val nonMember = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                roomPermissions = FakeRoomPermissions(canSendMessage = { true }),
                getUpdatedMemberResult = { Result.success(aRoomMember(userId = it, membership = RoomMembershipState.LEAVE)) },
            )
        )
        assertThat(nonMember.canAccessExcel()).isFalse()
    }

    @Test
    fun `disabled brand, denied permission and mismatched session never request a JWT`() = runTest {
        val store = InMemorySessionStore(listOf(session))
        val readOnly = room().apply { baseRoom.givenRoomPermissions(FakeRoomPermissions()) }
        for ((target, config) in listOf(
            room() to flags.copy(hasExcel = false),
            readOnly to flags,
            room(SessionId("@other:example.test")) to flags,
        )) {
            val presenter = ExcelPresenter(client, store, repository, hosts, config)
            Presenter { presenter.present(target) }.test {
                var state = awaitItem()
                while (state.status != ExcelStatus.AccessError) state = awaitItem()
                coVerify(exactly = 0) { repository.authenticate(any(), any()) }
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    @Test
    fun `retry after failure then replace document when the Matrix token changes and remove it on logout`() = runTest {
        val room = room()
        val store = InMemorySessionStore(listOf(session))
        val renewed = PoopakJwt("replacement", null)
        coEvery { repository.authenticate(any(), session.accessToken) } throws IllegalStateException()
        coEvery { repository.authenticate(any(), "new-matrix-token") } returns renewed
        val presenter = ExcelPresenter(client, store, repository, hosts, flags)
        Presenter { presenter.present(room) }.test {
            var state = awaitItem()
            while (state.status != ExcelStatus.AuthenticationError) state = awaitItem()
            coEvery { repository.authenticate(any(), session.accessToken) } returns jwt
            state.retry()
            do {
                state = awaitItem()
            } while (state.status !is ExcelStatus.Document)
            assertThat(state.status.token).isSameInstanceAs(jwt)
            store.updateData(session.copy(accessToken = "new-matrix-token"))
            do {
                state = awaitItem()
            } while (state.status !is ExcelStatus.Document)
            assertThat(state.status.token).isSameInstanceAs(renewed)
            store.removeSession(session.userId)
            do {
                state = awaitItem()
            } while (state.status != ExcelStatus.AuthenticationError)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a session change cancels an obsolete JWT request`() = runTest {
        val room = room()
        val sessions = MutableStateFlow(listOf(session))
        val store = mockk<SessionStore> {
            every { sessionsFlow() } returns sessions
            coEvery { getLatestSession() } coAnswers { sessions.value.firstOrNull() }
        }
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
        val presenter = ExcelPresenter(client, store, repository, hosts, flags)
        Presenter { presenter.present(room) }.test {
            assertThat(awaitItem().status).isEqualTo(ExcelStatus.Loading)
            started.await()
            sessions.value = listOf(session.copy(userId = "@other:example.test", accessToken = "other-token"), session)
            cancelled.await()
            var state = awaitItem()
            while (state.status != ExcelStatus.AuthenticationError) state = awaitItem()
            coVerify(exactly = 0) { repository.authenticate(any(), "other-token") }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `expired token at handoff is replaced before loading a document`() = runTest {
        val room = room()
        val store = InMemorySessionStore(listOf(session))
        coEvery { repository.authenticate(any(), session.accessToken) } returnsMany listOf(PoopakJwt("expired", 0), jwt)
        val presenter = ExcelPresenter(client, store, repository, hosts, flags)
        Presenter { presenter.present(room) }.test {
            var state = awaitItem()
            while (state.status !is ExcelStatus.Document) state = awaitItem()
            assertThat(state.status.token).isSameInstanceAs(jwt)
            coVerify(exactly = 2) { repository.authenticate(any(), session.accessToken) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `wrong homeserver or device is rejected before exchanging credentials`() = runTest {
        val room = room()
        for (invalid in listOf(session.copy(deviceId = "wrong"), session.copy(homeserverUrl = "https://other.example.test"))) {
            val presenter = ExcelPresenter(client, InMemorySessionStore(listOf(invalid)), repository, hosts, flags)
            Presenter { presenter.present(room) }.test {
                var state = awaitItem()
                while (state.status != ExcelStatus.AuthenticationError) state = awaitItem()
                coVerify(exactly = 0) { repository.authenticate(any(), any()) }
                cancelAndIgnoreRemainingEvents()
            }
        }
    }
}
