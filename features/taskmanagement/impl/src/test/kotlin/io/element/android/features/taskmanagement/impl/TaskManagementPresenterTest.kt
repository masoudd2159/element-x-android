/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.FakeMatrixClient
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
import poopak.android.brandconfig.BrandHosts

class TaskManagementPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val hosts = BrandHosts("matrix.example.test", "web.example.test", "services.example.test")
    private val config = requireNotNull(TaskManagementConfig.from(hosts))
    private val client = FakeMatrixClient()
    private val session = aSessionData(sessionId = client.sessionId.value, isTokenValid = true)
        .copy(homeserverUrl = "https://matrix.example.test")
    private val repository = mockk<TaskManagementRepository>()

    @Test
    fun `logout removes the active authentication context`() = runTest {
        val store = InMemorySessionStore(listOf(session))
        val auth = TaskManagementAuth(config, "fake-jwt", null)
        coEvery { repository.authenticate(any(), session.accessToken) } returns auth
        TaskManagementPresenter(client, store, repository, hosts).test {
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
        TaskManagementPresenter(client, store, repository, hosts).test {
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
        TaskManagementPresenter(client, store, repository, hosts).test {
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
        TaskManagementPresenter(client, store, repository, hosts).test {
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
        TaskManagementPresenter(client, store, repository, hosts).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            assertThat((awaitItem().authentication as AuthenticationState.Authenticated).auth).isSameInstanceAs(original)
            sessions.value = listOf(other, session)
            val next = awaitItem().authentication
            assertThat(if (next is AuthenticationState.Loading) awaitItem().authentication else next).isEqualTo(AuthenticationState.Error)
        }
        val otherClient = FakeMatrixClient(sessionId = SessionId(other.userId))
        TaskManagementPresenter(otherClient, store, repository, hosts).test {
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
        TaskManagementPresenter(client, store, repository, hosts).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Error)
            coVerify(exactly = 0) { repository.authenticate(any(), any()) }
        }
    }

    @Test
    fun `a session on a different homeserver is rejected before authentication`() = runTest {
        val store = InMemorySessionStore(listOf(session.copy(homeserverUrl = "https://other.example.test")))
        TaskManagementPresenter(client, store, repository, hosts).test {
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Loading)
            assertThat(awaitItem().authentication).isEqualTo(AuthenticationState.Error)
            coVerify(exactly = 0) { repository.authenticate(any(), any()) }
        }
    }
}
