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
import okhttp3.RequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

internal class FakeApi : CalendarApi {
    var detailResponse: suspend () -> Envelope = { error("Unexpected request") }
    override suspend fun details(bearer: String, id: String): Envelope = detailResponse()
    var createResponse: suspend (RequestBody) -> Envelope = { error("Unexpected request") }
    override suspend fun create(bearer: String, body: RequestBody): Envelope = createResponse(body)
    override suspend fun update(bearer: String, id: String, body: UpdateEventDto): Envelope = error("Unexpected request")
    var deleteResponse: suspend (String, Int) -> Envelope = { _, _ -> error("Unexpected request") }
    override suspend fun delete(bearer: String, id: String, scope: Int): Envelope = deleteResponse(id, scope)
    var reminderResponse: suspend (Int) -> Envelope = { error("Unexpected request") }
    override suspend fun remind(bearer: String, id: String, minutes: Int): Envelope = reminderResponse(minutes)

    val logins = AtomicInteger()
    val calls = AtomicInteger()
    val metadata = AtomicInteger()
    var respond: suspend (String, String, String) -> Envelope = { _, _, _ -> Envelope(true, JsonArray(emptyList())) }

    var agendaResponse: suspend (Int, Int, AgendaQuery) -> Envelope = { _, _, _ -> Envelope(true, JsonArray(emptyList())) }

    override suspend fun myEvents(bearer: String, order: Int, term: String?, type: Int?, isCompleted: Boolean?, offset: Int, limit: Int): Envelope {
        check(limit == PAGE_SIZE)
        return agendaResponse(order, offset, AgendaQuery(term, type, isCompleted))
    }

    override suspend fun login(credentials: Login) = Ticket("test-${logins.incrementAndGet()}")

    override suspend fun dashboard(bearer: String, from: String, to: String): Envelope {
        calls.incrementAndGet()
        return respond(bearer, from, to)
    }

    var completionResponse: suspend () -> Envelope = { Envelope(isSuccess = true) }
    override suspend fun complete(bearer: String, eventId: String) = retrofit2.Response.success(completionResponse())
    var incompleteResponse: suspend () -> Envelope = { Envelope(isSuccess = true) }
    override suspend fun incomplete(bearer: String, eventId: String) = retrofit2.Response.success(incompleteResponse())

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

    private fun response(range: ClosedRange<LocalDate>, on: LocalDate? = null, title: String = "Meeting"): Envelope {
        val rows = range.days().joinToString { day ->
            val event = if (day == on) """{"id":"series","subject":"$title","recurrence":{"type":2}}""" else ""
            """{"date":"$day","events":[$event]}"""
        }
        return Json.decodeFromString("""{"isSuccess":true,"data":[$rows]}""")
    }

    @Test
    fun partialWeekCannotRefreshOrReplaceGrid() = runBlocking {
        val grid = week.start..week.endInclusive.plusWeeks(5)
        api.respond = { _, _, _ -> Json.decodeFromString(SAMPLE_WEEK) }
        repository.load(week, false)
        assertThat(repository.isFresh(grid)).isFalse()
        assertThat(repository.cached(grid)).isNull()
        repository.load(grid, false)
        assertThat(repository.cachedHolidays()).contains(date)
        api.respond = { _, _, _ -> Envelope(true, JsonArray(emptyList())) }
        repository.load(week, true)
        assertThat(repository.isFresh(grid)).isFalse()
        assertThat(repository.cached(grid)).isNull()
        assertThat(repository.cachedHolidays()).doesNotContain(date)
        assertThat(repository.load(grid, false)).isEmpty()
        assertThat(api.calls.get()).isEqualTo(4)
    }

    @Test
    fun coveringRangeExpiresOnItsOwnClock() = runBlocking {
        val time = TestTimeSource()
        val repo = CalendarRepository("@a:example.test", api, {}, time) { "fixture" }
        val grid = week.start..date.plusWeeks(4)
        api.respond = { _, from, to -> response(LocalDate.parse(from)..LocalDate.parse(to), date) }
        repo.load(grid, false)
        assertThat(repo.load(date..date, false).keys).containsExactly(date)
        assertThat(repo.load(week, false).keys).containsExactlyElementsIn(week.days())
        assertThat(api.calls.get()).isEqualTo(1)
        time += 4.minutes
        repo.load(date..date, true)
        time += 1.minutes
        assertThat(repo.isFresh(grid)).isFalse()
        assertThat(repo.isFresh(date..date)).isTrue()
        assertThat(api.calls.get()).isEqualTo(2)
    }

    @Test
    fun removalInvalidatesWiderSnapshotAndMoveLoadsOnlyNewOccurrence() = runBlocking {
        var on = date
        api.respond = { _, from, to -> response(LocalDate.parse(from)..LocalDate.parse(to), on) }
        val original = repository.load(week, false).getValue(date).events.single()
        on = date.minusDays(1)
        assertThat(repository.load(date..date, true).getValue(date).events).isEmpty()
        assertThat(repository.cached(week)).isNull()
        val moved = repository.load(week, false).values.flatMap { it.events }.single()
        assertThat(moved.eventId).isEqualTo(original.eventId)
        assertThat(moved.key).isNotEqualTo(original.key)
        assertThat(moved.occurrence).isEqualTo(on)
    }

    @Test
    fun missingAndInvalidBucketsRetainKnownEventWithoutRenewingFreshness() = runBlocking {
        api.respond = { _, _, _ -> response(week, date) }
        val original = repository.load(week, false).getValue(date)
        api.respond = { _, _, _ -> response(week.start..date.minusDays(1)) }
        val partial = repository.load(week, true).getValue(date)
        assertThat(partial.events).isEqualTo(original.events)
        assertThat(partial.incomplete).isTrue()
        assertThat(repository.isFresh(week)).isFalse()
        api.respond = { _, _, _ ->
            Json.decodeFromString("""{"isSuccess":true,"data":[{"date":"$date","events":[{"id":"bad"}],"isHoliday":true}]}""")
        }
        val invalid = repository.load(date..date, true).getValue(date)
        assertThat(invalid.events).isEqualTo(original.events)
        assertThat(invalid.incomplete).isTrue()
    }

    private suspend fun refreshRows(rows: String, range: ClosedRange<LocalDate> = date..date): Dashboard {
        api.respond = { _, _, _ -> Json.decodeFromString("""{"isSuccess":true,"data":[$rows]}""") }
        return repository.load(range, true)
    }

    @Test
    fun mixedRefreshUpdatesAnEmptyCoveredDayWithoutKeepingTheGridFresh() = runBlocking {
        api.respond = { _, _, _ -> response(week) }
        repository.load(week, false)
        val mixed = """{"date":"$date","events":[{"id":"new","subject":"Added"},null],"isHoliday":true,"occasions":[{"occasion":"A"}]}"""
        val day = refreshRows(mixed).getValue(date)
        assertThat(day.events.single().title).isEqualTo("Added")
        assertThat(day.holiday).isTrue()
        assertThat(day.occasions).containsExactly("A")
        assertThat(day.incomplete).isTrue()
        assertThat(repository.cached(date..date)?.get(date)).isEqualTo(day)
        assertThat(repository.isFresh(date..date)).isFalse()
        assertThat(repository.isFresh(week)).isFalse()
        assertThat(repository.cached(week)).isNull()
        api.respond = { _, _, _ -> response(date..date) }
        assertThat(repository.load(date..date, false).getValue(date).events).isEmpty()
        assertThat(api.calls.get()).isEqualTo(3)
    }

    @Test
    fun mixedRefreshReplacesOnlyMatchingOccurrencesAndPreservesMetadata() = runBlocking {
        fun series(hour: Int, title: String) =
            """{"id":"s","recurrence":{"type":2},"subject":"$title","startTime":"$hour:00","endTime":"$hour:30"}"""
        val old = series(10, "Old")
        val other = series(12, "Other")
        refreshRows("""{"date":"$date","events":[$old,$other],"isHoliday":true,"occasions":[{"occasion":"A"}]}""")
        val updated = series(10, "Updated")
        val added = series(11, "Added")
        val mixed = """{"date":"$date","events":[$updated,$added,$added,{}],"occasions":[{"occasion":"B"}]}"""
        repeat(2) {
            val day = refreshRows(mixed).getValue(date)
            assertThat(day.events.map { it.title }).containsExactly("Updated", "Added", "Other").inOrder()
            assertThat(day.occasions).containsExactly("A", "B")
            assertThat(day.holiday).isTrue()
            assertThat(day.incomplete).isTrue()
        }
        val empty = refreshRows("""{"date":"$date","events":[]}""").getValue(date)
        assertThat(empty).isEqualTo(Day(false, emptyList(), emptyList()))
    }

    @Test
    fun rescheduledSingleDoesNotLeaveGhostSegmentsInMissingBuckets() = runBlocking {
        val first = date.minusDays(1)
        val span = """{"id":"one","subject":"Before","date":"$first","end":"$date","startTime":"22:00","endTime":"09:00"}"""
        val range = first..date
        refreshRows("""{"date":"$first","events":[$span]},{"date":"$date","events":[]}""", range)
        val moved = """{"id":"one","subject":"After","startTime":"10:00","endTime":"11:00"}"""
        val result = refreshRows("""{"date":"$date","events":[$moved,{}]}""", range)
        assertThat(result.getValue(first).events).isEmpty()
        assertThat(result.getValue(first).incomplete).isTrue()
        assertThat(result.getValue(date).events.single().title).isEqualTo("After")
        val later = moved.replace("10:00", "10:15")
        assertThat(refreshRows("""{"date":"$date","events":[$later,{}]}""").getValue(date).events.single().start.toString()).isEqualTo("10:15")
    }

    @Test
    fun unassignableRowCannotConfirmDeletionOrRefreshTheDay() = runBlocking {
        val old = refreshRows("""{"date":"$date","events":[{"id":"one","subject":"Known"}]}""").getValue(date)
        val rows = """{"date":"$date","events":[]},{"date":"invalid","events":[]}"""
        val result = refreshRows(rows).getValue(date)
        assertThat(result).isEqualTo(old.copy(incomplete = true))
        assertThat(repository.isFresh(date..date)).isFalse()
    }

    @Test
    fun lateDayCannotOverwriteNewerWeek() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        api.respond = { _, from, to ->
            if (from == to) {
                entered.complete(Unit)
                release.await()
                response(date..date, date, "Older")
            } else {
                response(week, date, "Newer")
            }
        }
        val late = async { repository.load(date..date, true) }
        withTimeout(5000) { entered.await() }
        repository.load(week, true)
        release.complete(Unit)
        assertThat(late.await().getValue(date).events.single().title).isEqualTo("Newer")
        assertThat(repository.cached(week)?.get(date)?.events?.single()?.title).isEqualTo("Newer")
        assertThat(api.calls.get()).isEqualTo(2)
    }

    @Test
    fun lateGridMustReloadAfterNewerDayRemovedMeeting() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        api.respond = { _, from, to ->
            if (api.calls.get() == 1) {
                entered.complete(Unit)
                release.await()
                response(week, date)
            } else {
                response(LocalDate.parse(from)..LocalDate.parse(to))
            }
        }
        val grid = async { repository.load(week, false) }
        withTimeout(5000) { entered.await() }
        repository.load(date..date, true)
        release.complete(Unit)
        assertThat(withTimeout(5000) { grid.await() }.getValue(date).events).isEmpty()
        assertThat(repository.cached(date..date)?.get(date)?.events).isEmpty()
        assertThat(api.calls.get()).isEqualTo(3)
    }
}
