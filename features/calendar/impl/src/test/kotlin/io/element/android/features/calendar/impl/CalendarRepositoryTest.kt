/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.calendar.test.SAMPLE_WEEK
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

internal class FakeApi : CalendarApi {
    val logins = AtomicInteger()
    val calls = AtomicInteger()
    val metadata = AtomicInteger()
    var respond: suspend (String, String, String) -> Envelope = { _, _, _ -> Envelope(true, JsonArray(emptyList())) }

    override suspend fun login(credentials: Login) = Ticket("test-${logins.incrementAndGet()}")

    override suspend fun dashboard(bearer: String, from: String, to: String): Envelope {
        calls.incrementAndGet()
        return respond(bearer, from, to)
    }

    override suspend fun complete(bearer: String, eventId: String) = Envelope(isSuccess = true)
    override suspend fun incomplete(bearer: String, eventId: String) = Envelope(isSuccess = true)

    override suspend fun types(bearer: String): Envelope {
        metadata.incrementAndGet()
        return Envelope(true, Json.decodeFromString<JsonArray>("""[{"number":3,"title":"Test","color":"#0000ff"}]"""))
    }

    fun repository(verify: suspend () -> Unit = {}) = CalendarRepository("@a:example.org", this, verify) { "fixture" }
}

internal fun httpFailure(code: Int): Nothing = throw HttpException(Response.error<Unit>(code, "".toResponseBody()))

class CalendarRepositoryTest {
    private val date = LocalDate.parse("2025-03-21")
    private val week = date.week()
    private val api = FakeApi()
    private val repository = api.repository()

    @Test
    fun mapping() = runBlocking {
        api.respond = { _, from, to ->
            assertThat(from).isEqualTo("2025-03-15")
            assertThat(to).isEqualTo("2025-03-21")
            Json.decodeFromString(SAMPLE_WEEK)
        }
        val data = repository.load(week, false)
        val day = data.getValue(date)
        assertThat(day.occasions).containsExactly("A", "B")
        assertThat(day.holiday).isTrue()
        assertThat(day.events.map { it.title }).containsExactly("Span", "First", "Second").inOrder()
        assertThat(day.events.map { it.role }).containsExactly(null, Role.Organizer, Role.Invitee).inOrder()
        assertThat(day.events.first().allDay).isTrue()
        assertThat(day.events.first().canceled).isTrue()
        assertThat(day.events.first().color).isNull()
        assertThat(day.events[1].type).isEqualTo("Test")
        assertThat(day.events[1].color).isEqualTo(0xff0000ff.toInt())
        assertThat(day.events.last().recurring).isTrue()
        assertThat(day.events.last().completed).isTrue()
        assertThat(data.getValue(date.minusDays(1)).events).hasSize(1)
        assertThat(data.getValue(date.minusDays(2)).events).isEmpty()
        assertThat(api.metadata.get()).isEqualTo(1)
    }

    @Test
    fun businessFailureIsNotCached() = runBlocking {
        api.respond = { _, _, _ -> Envelope(false, message = "Denied") }
        val error = runCatching { repository.load(week, false) }.exceptionOrNull()
        assertThat((error as BusinessFailure).reason).isEqualTo("Denied")
        assertThat(repository.cached(week)).isNull()
    }

    @Test
    fun singleRetryOnly() = runBlocking {
        api.respond = { _, _, _ -> httpFailure(401) }
        assertThat(runCatching { repository.load(week, false) }.exceptionOrNull()).isInstanceOf(HttpException::class.java)
        assertThat(api.logins.get()).isEqualTo(2)
        assertThat(api.calls.get()).isEqualTo(2)
    }

    @Test
    fun forbiddenDoesNotRefresh() = runBlocking {
        api.respond = { _, _, _ -> httpFailure(403) }
        assertThat(runCatching { repository.load(week, false) }.exceptionOrNull()).isInstanceOf(HttpException::class.java)
        assertThat(api.logins.get()).isEqualTo(1)
    }

    @Test
    fun concurrent401sRenewOnce() = runBlocking {
        val both = CompletableDeferred<Unit>()
        api.respond = { bearer, _, _ ->
            if (bearer == "Bearer test-1") {
                if (api.calls.get() == 2) both.complete(Unit)
                both.await()
                httpFailure(401)
            }
            Envelope(true, JsonArray(emptyList()))
        }
        withTimeout(5000) { (0L..1L).map { async { repository.load(date.plusWeeks(it).week(), false) } }.awaitAll() }
        assertThat(api.calls.get()).isEqualTo(4)
        assertThat(api.logins.get()).isEqualTo(2)
    }

    @Test
    fun cacheRefreshEvictionAndIsolation() = runBlocking {
        assertThat(repository.load(week, false)).isEmpty()
        repository.load(week, false)
        assertThat(api.calls.get()).isEqualTo(1)
        repository.load(week, true)
        api.repository().load(week, false)
        assertThat(api.calls.get()).isEqualTo(3)
        assertThat(api.logins.get()).isEqualTo(2)
        assertThat(api.metadata.get()).isEqualTo(0)
        repeat(8) { repository.load(date.plusWeeks(it + 1L).week(), false) }
        assertThat(repository.cached(week)).isNull()
    }

    @Test
    fun revocationInvalidatesEveryCachedWeek() = runBlocking {
        repository.load(week, false)
        api.respond = { _, _, _ -> httpFailure(403) }
        assertThat(runCatching { repository.load(date.plusWeeks(1).week(), false) }.exceptionOrNull()).isInstanceOf(HttpException::class.java)
        assertThat(repository.cached(week)).isNull()
    }

    @Test
    fun concurrentRangeIsShared() = runBlocking {
        val release = CompletableDeferred<Unit>()
        api.respond = { _, _, _ ->
            release.await()
            Envelope(true, JsonArray(emptyList()))
        }
        val requests = List(5) { async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { repository.load(week, true) } }
        release.complete(Unit)
        requests.awaitAll()
        assertThat(api.calls.get()).isEqualTo(1)
    }

    @Test
    fun missingCredentials() = runBlocking {
        val missing = api.repository { throw AuthenticationFailure() }
        assertThat(runCatching { missing.load(week, false) }.exceptionOrNull()).isInstanceOf(AuthenticationFailure::class.java)
        assertThat(api.logins.get()).isEqualTo(0)
    }

    @Test
    fun logoutOrAccountChangeRejectsLateData() = runBlocking {
        for (next in listOf(null, "other")) {
            var active: String? = "original"
            val scoped = api.repository { if (active != "original") throw AuthenticationFailure() }
            api.respond = { _, _, _ ->
                active = next
                Json.decodeFromString(SAMPLE_WEEK)
            }
            assertThat(runCatching { scoped.load(week, false) }.exceptionOrNull()).isInstanceOf(AuthenticationFailure::class.java)
            assertThat(scoped.cached(week)).isNull()
        }
    }
}
