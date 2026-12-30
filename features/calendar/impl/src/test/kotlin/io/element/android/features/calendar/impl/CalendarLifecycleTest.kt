/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import org.junit.Test
import poopak.android.auth.PoopakJwt
import poopak.android.auth.PoopakJwtRepository
import poopak.android.brandconfig.BrandHosts
import java.io.IOException
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class CalendarLifecycleTest {
    private val date = LocalDate.parse("2025-03-21")
    private val week = date.week()
    private val api = FakeApi()
    private val client = FakeMatrixClient()
    private val session = aSessionData(client.sessionId.value, client.deviceId.value, isTokenValid = true)
        .copy(homeserverUrl = "https://matrix.example.test")
    private val store = InMemorySessionStore(listOf(session))
    private val auth = mockk<PoopakJwtRepository> {
        every { createApi(any(), CalendarApi::class.java) } returns api
        coEvery { authenticate(any(), any()) } returns PoopakJwt("fixture", null)
    }
    private val sessions = CalendarSessions(client, BrandHosts("matrix.example.test", "web.example.test", "services.example.test"), store, auth)

    @Test
    fun renewalPreservesSelectionButSwitchAndLogoutRetireTheRepository() = runBlocking {
        sessions.active.test {
            val original = awaitItem()
            original.selection.date = date
            original.selection.tab = CalendarTab.Calendar
            original.selection.mode = CalendarMode.Three
            val repo = checkNotNull(original.repository)
            repo.load(week, false)
            store.updateData(session.copy(accessToken = "renewed"))
            val renewed = awaitItem()
            assertThat(renewed.selection.date).isEqualTo(date)
            assertThat(renewed.selection.tab).isEqualTo(CalendarTab.Calendar)
            assertThat(renewed.selection.mode).isEqualTo(CalendarMode.Three)
            assertThat(repo.cached(week)).isNull()
            assertThat(runCatching { repo.load(week, false) }.exceptionOrNull()).isInstanceOf(AuthenticationFailure::class.java)
            checkNotNull(renewed.repository).load(week, false)
            assertThat(api.logins.get()).isEqualTo(2)
            store.updateData(session.copy(userId = session.userId, deviceId = "changed"))
            assertThat(awaitItem().repository).isNull()
            store.updateData(session)
            val restored = awaitItem()
            assertThat(restored.selection.date).isNull()
            assertThat(restored.selection.tab).isEqualTo(CalendarTab.DailyDashboard)
            assertThat(restored.selection.mode).isEqualTo(CalendarMode.Month)
            assertThat(restored.repository?.cached(week)).isNull()
            store.removeSession(session.userId)
            assertThat(awaitItem().repository).isNull()
        }
    }

    @Test
    fun switchDuringLoadAndReturnCannotReviveOldRequest() = runBlocking {
        val other = session.copy(userId = "@other:example.test")
        store.addSession(other)
        val entered = CompletableDeferred<Unit>()
        api.respond = { _, _, _ ->
            entered.complete(Unit)
            awaitCancellation()
        }
        sessions.active.test {
            val original = checkNotNull(awaitItem().repository)
            val result = async { runCatching { original.load(week, false) }.exceptionOrNull() }
            withTimeout(5000) { entered.await() }
            store.removeSession(session.userId)
            assertThat(awaitItem().repository).isNull()
            store.addSession(session)
            store.removeSession(other.userId)
            val restored = checkNotNull(awaitItem().repository)
            assertThat(restored).isNotSameInstanceAs(original)
            assertThat(withTimeout(5000) { result.await() }).isInstanceOf(AuthenticationFailure::class.java)
            assertThat(restored.cached(week)).isNull()
        }
    }

    @Test
    fun logoutDuringLoginNeverSendsDashboard() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        coEvery { auth.authenticate(any(), any()) } coAnswers {
            entered.complete(Unit)
            awaitCancellation()
        }
        sessions.active.test {
            val original = checkNotNull(awaitItem().repository)
            val result = async { runCatching { original.load(week, false) }.exceptionOrNull() }
            withTimeout(5000) { entered.await() }
            store.removeSession(session.userId)
            assertThat(awaitItem().repository).isNull()
            assertThat(withTimeout(5000) { result.await() }).isInstanceOf(AuthenticationFailure::class.java)
            assertThat(api.calls.get()).isEqualTo(0)
        }
    }

    @Test
    fun expirationAndTransientFailureKeepTheLastSnapshot() = runBlocking {
        val time = TestTimeSource()
        val repo = CalendarRepository(session.userId, api, {}, time, 2.minutes) { "fixture" }
        repo.load(week, false)
        time += 1.minutes
        repo.load(week, false)
        assertThat(api.calls.get()).isEqualTo(1)
        time += 1.minutes
        assertThat(repo.isFresh(week)).isFalse()
        api.respond = { _, _, _ -> throw IOException() }
        assertThat(runCatching { repo.load(week, false) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(repo.cached(week)).isEmpty()
        assertThat(api.calls.get()).isEqualTo(2)
    }

    @Test
    fun cancellationOfOwnerLetsWaiterComplete() = runBlocking {
        val repo = api.repository()
        val entered = CompletableDeferred<Unit>()
        api.respond = { _, _, _ ->
            if (api.calls.get() == 1) {
                entered.complete(Unit)
                awaitCancellation()
            }
            Envelope(true, JsonArray(emptyList()))
        }
        val original = async { repo.load(week, false) }
        withTimeout(5000) { entered.await() }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { repo.load(week, true) }
        original.cancelAndJoin()
        assertThat(withTimeout(5000) { waiter.await() }).isEmpty()
        assertThat(api.calls.get()).isEqualTo(2)
    }

    @Test
    fun lateResponseCannotRepopulateAnInvalidatedRange() = runBlocking {
        val repo = api.repository()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        api.respond = { _, _, _ ->
            entered.complete(Unit)
            withContext(NonCancellable) { release.await() }
            Envelope(true, JsonArray(emptyList()))
        }
        val original = async { runCatching { repo.load(week, true) }.exceptionOrNull() }
        withTimeout(5000) { entered.await() }
        repo.invalidate()
        release.complete(Unit)
        assertThat(withTimeout(5000) { original.await() }).isInstanceOf(AuthenticationFailure::class.java)
        assertThat(repo.cached(week)).isNull()
        repo.load(week, false)
        assertThat(api.logins.get()).isEqualTo(2)
    }
}
