/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.androidutils.json.DefaultJsonProvider
import io.element.android.libraries.network.RetrofitFactory
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class CalendarAgendaTest {
    private val today = LocalDate.parse("2025-03-21")
    private val identity = CalendarIdentity("@alice:test")
    private val query = AgendaQuery()
    private val empty = AgendaPage(emptyList(), 0)

    private fun event(id: String, date: LocalDate = today) = Meeting(
        id,
        id,
        LocalTime.NOON,
        LocalTime.of(13, 0),
        date,
        date,
        null,
        null,
        Role.Organizer,
        completed = false,
        canceled = false,
        recurring = false,
        eventId = id,
    )

    @Test
    fun retrofitSerialisesBothDirectionsAndOmitsNullFilters() = runBlocking {
        val urls = mutableListOf<okhttp3.HttpUrl>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            urls.add(request.url)
            val login = request.url.encodedPath.endsWith("/PoopakLogin")
            if (!login) {
                assertThat(request.method).isEqualTo("GET")
                assertThat(request.url.encodedPath).isEqualTo("/tms/Calendar/api/Events/GetMyEvents")
                assertThat(request.header("Authorization")).isEqualTo("Bearer fixture")
            }
            val body = if (login) """{"access_token":"fixture"}""" else """{"data":[],"isSuccess":true,"log":{},"errors":null}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val api = RetrofitFactory({ client }, { DefaultJsonProvider() }).create("https://calendar.example.test/").create(CalendarApi::class.java)
        val repo = CalendarRepository("@alice:test", api, {}) { "fixture" }
        assertThat(repo.agenda(query, 0)).isEqualTo(empty)
        assertThat(repo.agenda(query, -1)).isEqualTo(empty)
        repo.agenda(AgendaQuery("جلسه + &", 37, false), -2)
        repo.agenda(AgendaQuery(completed = true), 2)
        assertThat(urls[1].query).isEqualTo("order=0&offset=0&limit=25")
        assertThat(urls[2].query).isEqualTo("order=1&offset=0&limit=25")
        assertThat(urls[3].queryParameter("term")).isEqualTo("جلسه + &")
        assertThat(urls[3].queryParameter("type")).isEqualTo("37")
        assertThat(urls[3].queryParameter("offset")).isEqualTo("25")
        assertThat(urls[3].queryParameter("isCompleted")).isEqualTo("false")
        assertThat(urls[4].query).isEqualTo("order=0&isCompleted=true&offset=50&limit=25")
    }

    @Test
    fun nullableWireDataAndInvalidRowsRetainValidInvitationsAndRawCount() {
        val valid = """{"id":"series","date":"$today","subject":"Invite","startTime":"9:15","endTime":"10:30",
            "creator":null,"attendant":[null,{"attendantId":"a","reminderBeforeStartMin":5,"user":{"personNo":5000000000,"userName":"@alice:test"}}],
            "typeDetail":{"color":"bad","backgroundColor":"#102030","number":37,"type":"anything","title":"Type"},
            "sourceId":"original","recurrence":{"type":2,"count":3,"interval":1,"daysOfWeek":"2"},"description":"Details"}"""
        val record = Json.decodeFromString<JsonObject>(valid).agendaRecord()
        assertThat(record?.attendant?.last()?.user?.personNo).isEqualTo(5_000_000_000L)
        assertThat(record?.recurrence?.daysOfWeek).isEqualTo("2")
        assertThat(record?.sourceId).isEqualTo("original")
        val invalid = listOf("null", "false", valid.replace(today.toString(), "invalid"), valid.replace("9:15", "25:00"))
        val raw = Json.decodeFromString<JsonArray>((List(21) { valid } + invalid).joinToString(prefix = "[", postfix = "]"))
        val page = raw.toPage(identity, emptyList())
        assertThat(page.last).isFalse()
        assertThat(page.partial).isTrue()
        val one = page.meetings.single()
        assertThat(one.role).isEqualTo(Role.Invitee)
        assertThat(one.completionReported).isFalse()
        assertThat(one.canToggle).isFalse()
        assertThat(one.color).isEqualTo(0xff102030.toInt())
        assertThat(one.start).isEqualTo(LocalTime.of(9, 15))
        assertThat(one.recurring).isTrue()
    }

    @Test
    fun businessFailureInvalidEnvelopeAndHttp404AreNotEmpty() = runBlocking {
        val api = FakeApi()
        val repo = api.repository()
        for (invalid in listOf(Envelope(false, message = "not found"), Envelope(true), Envelope(true, Json.decodeFromString<JsonArray>("[null]")))) {
            api.agendaResponse = { _, _, _ -> invalid }
            assertThat(runCatching { repo.agenda(query, 0) }.isFailure).isTrue()
        }
        api.agendaResponse = { _, _, _ -> httpFailure(404) }
        assertThat(runCatching { repo.agenda(query, -1) }.exceptionOrNull()).isInstanceOf(retrofit2.HttpException::class.java)
    }

    @Test
    fun mergesPagesAndSeriesWithoutDuplicatingHeadersOrMidnightSegments() {
        val first = event("instance1").copy(eventId = "series", recurring = true)
        val second = first.copy(key = "instance2", start = LocalTime.of(11, 0))
        val all = event("all").copy(start = null, finish = null)
        val span = event("span").copy(last = today.plusDays(2), finish = LocalTime.MIDNIGHT)
        val data = groupAgenda(
            mapOf(-1 to AgendaPage(listOf(first, span), 2), 0 to AgendaPage(listOf(first, second), 25), 1 to AgendaPage(listOf(all), 1)),
            query,
            today,
        )
        assertThat(data.days.map { it.date }).containsExactly(today, today.plusDays(1)).inOrder()
        assertThat(data.days.first().events.map { it.meeting.key }).containsExactly("all", "instance2", "instance1", "span").inOrder()
        assertThat(data.days.last().events.single().meeting.segment(today.plusDays(1))).isEqualTo(Segment.Continues)
        assertThat(data.indices).hasSize(7)
        assertThat(data.days.first().incomplete).isFalse()
    }

    @Test
    fun emptyTodayIsOnlyInsertedForUnfilteredNonEmptyAgendas() {
        val pages = mapOf(-1 to empty, 0 to AgendaPage(listOf(event("later", today.plusDays(4))), 1))
        assertThat(groupAgenda(pages, query, today).days.first().events).isEmpty()
        assertThat(groupAgenda(pages, AgendaQuery(completed = false), today).days).hasSize(1)
        assertThat(groupAgenda(mapOf(-1 to empty, 0 to empty), query, today).days).isEmpty()
    }

    @Test
    fun independentFailuresRetriesRepeatedPagesAndBoundedEviction() = runBlocking {
        val window = AgendaWindow(query, today)
        window.fail(Edge.Past, R.string.error_calendar_network)
        val initial = AgendaPage(listOf(event("first")), 25)
        window.accept(Edge.Future, 0, initial)
        assertThat(window.content.days.single().incomplete).isTrue()
        window.request(Edge.Past)
        assertThat(window.past.loading).isFalse()
        window.request(Edge.Past, retry = true)
        assertThat(window.past.page).isEqualTo(-1)
        window.accept(Edge.Past, -1, empty)
        assertThat(window.past.end).isTrue()
        window.request(Edge.Future)
        window.accept(Edge.Future, 1, initial)
        assertThat(window.future.error).isNotNull()
        assertThat(window.future.page).isEqualTo(1)
        for (i in 1..28) {
            window.request(Edge.Future, retry = true)
            window.accept(Edge.Future, i, AgendaPage(listOf(event("day$i", today.plusDays(i.toLong()))), 25))
        }
        assertThat(window.pages).hasSize(24)
        assertThat(window.past.page).isEqualTo(4)
        assertThat(window.past.end).isFalse()
        window.request(Edge.Past)
        window.accept(Edge.Past, 4, AgendaPage(listOf(event("day4", today.plusDays(4))), 25))
        assertThat(window.future.page).isEqualTo(28)
        assertThat(window.content.days.first().date).isEqualTo(today.plusDays(4))
    }

    @Test
    fun completionKeepsOrderOrInvalidatesShiftedOffsets() = runBlocking {
        for (status in listOf(null, false, true)) {
            val window = AgendaWindow(AgendaQuery(completed = status), today)
            window.accept(Edge.Past, -1, empty)
            window.accept(Edge.Future, 0, AgendaPage(listOf(event("one"), event("two")).map { it.copy(completed = status == true) }, 2))
            window.completed(event("one").target, status != true)
            val rows = window.content.days.single().events
            if (status == null) {
                assertThat(rows.map { it.meeting.key }).containsExactly("one", "two").inOrder()
                assertThat(rows.first().meeting.completed).isTrue()
                assertThat(window.loaded).isNotNull()
            } else {
                assertThat(rows.single().meeting.key).isEqualTo("two")
                assertThat(window.loaded).isNull()
            }
        }
    }

    @Test
    fun sharedMetadataKeepsNumberAndColoursAndDoesNotMaskUnknownIdentity() = runBlocking {
        val api = FakeApi()
        val repo = api.repository()
        api.agendaResponse = { _, _, _ ->
            Json.decodeFromString("""{"isSuccess":true,"data":[{"id":"a","subject":"Unknown","date":"$today","type":3,"isCompleted":false}]}""")
        }
        val meeting = repo.agenda(query, 0).meetings.single()
        assertThat(meeting.canToggle).isFalse()
        assertThat(meeting.type).isEqualTo("Test")
        assertThat(repo.eventTypes().single().number).isEqualTo(3)
        assertThat(api.metadata.get()).isEqualTo(1)
        val type = Json.decodeFromString<JsonObject>("""{"title":"Office","number":47,"backgroundColor":"#abcdef","color":"bad"}""").eventType()
        assertThat(type).isEqualTo(AgendaType(47, "Office", null, 0xffabcdef.toInt()))
    }

    @Test
    fun failedRefreshRetainsKnownDataUntilRetrySucceeds() = runBlocking {
        val window = AgendaWindow(query, today)
        window.fallback = mapOf(-1 to AgendaPage(listOf(event("old", today.minusDays(1))), 1))
        window.accept(Edge.Future, 0, AgendaPage(listOf(event("new")), 1))
        window.fail(Edge.Past, R.string.error_calendar_network)
        assertThat(window.content.days.flatMap { it.events }.map { it.meeting.title }).containsExactly("old", "new")
        window.request(Edge.Past, retry = true)
        window.accept(Edge.Past, -1, empty)
        assertThat(window.content.days.single().events.single().meeting.title).isEqualTo("new")
    }

    @Test
    fun recurrenceMastersAreNotExpandedAndPathologicalIntervalsAreBounded() {
        val long = event("long").copy(last = today.plusYears(500))
        val series = event("series").copy(recurring = true)
        val content = groupAgenda(mapOf(0 to AgendaPage(listOf(long, series), 2)), query, today)
        assertThat(content.days.single().events).hasSize(2)
    }

    @Test
    fun repeatedPageDuringDeepRestorePublishesTheValidSideAndKeepsRetryOffset() = runBlocking {
        val window = AgendaWindow(query, today, centre = 3)
        val page = AgendaPage(listOf(event("known")), PAGE_SIZE)
        window.accept(Edge.Past, 2, page)
        window.accept(Edge.Future, 3, page)
        assertThat(window.restoring).isFalse()
        assertThat(window.content.days.single().events.single().meeting.title).isEqualTo("known")
        assertThat(window.future.error).isNotNull()
        window.request(Edge.Future, retry = true)
        assertThat(window.future.page).isEqualTo(3)
        window.accept(Edge.Future, 3, AgendaPage(listOf(event("next")), 1))
        assertThat(window.content.days.single().events).hasSize(2)
        assertThat(window.future.end).isTrue()
    }

    @Test
    fun stalePageCannotReplaceAnAlreadyAdvancedOffset() = runBlocking {
        val window = AgendaWindow(query, today)
        window.accept(Edge.Past, -1, empty)
        window.accept(Edge.Future, 0, AgendaPage(listOf(event("new")), PAGE_SIZE))
        window.request(Edge.Future)
        window.accept(Edge.Future, 0, AgendaPage(listOf(event("stale")), 1))
        assertThat(window.future.page).isEqualTo(1)
        assertThat(window.future.loading).isTrue()
        assertThat(window.content.days.single().events.single().meeting.title).isEqualTo("new")
    }

    @Test
    fun futureBoundaryUsesOccurrencesBeforeContinuationRows() {
        for (duration in listOf(30L, 90L)) {
            val meetings = List(24) { event("row$it") } + event("mission").copy(last = today.plusDays(duration - 1))
            val first = mapOf(-1 to empty, 0 to AgendaPage(meetings, 25))
            val content = groupAgenda(first, query, today)
            assertThat(content.days).hasSize(duration.toInt())
            assertThat(content.occurrenceIndices).hasSize(25)
            assertThat(content.approaching(Edge.Future, 21)).isFalse()
            assertThat(content.approaching(Edge.Future, 22)).isTrue()
            assertThat(content.days.all { it.incomplete }).isTrue()
            val next = listOf(event("tomorrow", today.plusDays(1)), event("overlap", today.plusDays(3)).copy(last = today.plusDays(14)))
            val full = groupAgenda(first + (1 to AgendaPage(next, 2)), query, today)
            assertThat(full.days[1].events).hasSize(2)
            assertThat(full.days[14].events).hasSize(2)
            assertThat(full.days.none { it.incomplete }).isTrue()
            assertThat(full.days.map { it.key }).containsNoDuplicates()
        }
    }

    @Test
    fun pastAndFutureAreIndependentOfOverlappingSegments() {
        val meetings = List(25) { event("span$it", today.minusDays(it.toLong())).copy(last = today.plusDays(90)) }
        val content = groupAgenda(mapOf(-1 to AgendaPage(meetings, 25), 0 to empty), query, today)
        assertThat(content.occurrenceIndices).hasSize(25)
        assertThat(content.approaching(Edge.Past, content.occurrenceIndices[3])).isTrue()
        assertThat(content.approaching(Edge.Past, content.occurrenceIndices[4])).isFalse()
        assertThat(content.days.first().incomplete).isTrue()
        assertThat(content.days.last().incomplete).isFalse()
    }

    @Test
    fun offlineTodayUsesFallbackAndIndependentRetriesRespectServerDeletion() = runBlocking {
        for (filter in listOf(query, AgendaQuery("term", 3, true))) {
            val window = AgendaWindow(filter, today)
            window.fallback = mapOf(-1 to AgendaPage(listOf(event("before", today.minusDays(1))), 1), 0 to AgendaPage(listOf(event("today")), 1))
            window.fail(Edge.Future, R.string.error_calendar_network)
            window.fail(Edge.Past, R.string.error_calendar_network)
            val selection = AgendaSelection().apply {
                query = filter
                text = filter.term.orEmpty()
            }
            val presenter = CalendarAgendaPresenter(null, selection, window)
            presenter.today()
            assertThat(presenter.window).isSameInstanceAs(window)
            assertThat(selection.query).isEqualTo(filter)
            assertThat(window.loaded).isNull()
            assertThat(window.content.days).hasSize(2)
            assertThat(window.future.loading || window.past.loading).isFalse()
            window.request(Edge.Past, retry = true)
            window.request(Edge.Future, retry = true)
            window.accept(Edge.Past, -1, empty)
            assertThat(window.content.days.single().events.single().meeting.title).isEqualTo("today")
            assertThat(window.loaded).isNull()
            window.accept(Edge.Future, 0, AgendaPage(listOf(event("new")), 1))
            assertThat(window.content.days.single().events.single().meeting.title).isEqualTo("new")
            assertThat(window.fallback).isEmpty()
            assertThat(window.loaded).isNotNull()
        }
    }

    @Test
    fun emptyAgendaRequiresSuccessOrAnEventSpecificNoMatchResponse() = runBlocking {
        val api = FakeApi()
        val repo = api.repository()
        assertThat(repo.agenda(query, 0)).isEqualTo(empty)
        for (code in listOf(404, 500, 403, 401)) {
            api.agendaResponse = { _, _, _ -> httpFailure(code) }
            assertThat(runCatching { repo.agenda(query, -1) }.isFailure).isTrue()
        }
        api.agendaResponse = { _, _, _ -> Envelope(false, message = "هیچ رویدادی پیدا نشد") }
        assertThat(repo.agenda(AgendaQuery("abc"), 0)).isEqualTo(empty)
        assertThat(repo.agenda(query, 0)).isEqualTo(empty)
        api.agendaResponse = { _, _, _ ->
            val body = """{"isSuccess":false,"errors":["هیچ رویدادی پیدا نشد."]}"""
            throw retrofit2.HttpException(retrofit2.Response.error<Unit>(404, body.toResponseBody()))
        }
        assertThat(repo.agenda(AgendaQuery(type = 3), -1)).isEqualTo(empty)
        assertThat(repo.agenda(query, -1)).isEqualTo(empty)
        for (code in listOf(401, 403, 500)) {
            api.agendaResponse = { _, _, _ ->
                val body = """{"isSuccess":false,"message":"No events found"}"""
                throw retrofit2.HttpException(retrofit2.Response.error<Unit>(code, body.toResponseBody()))
            }
            assertThat(runCatching { repo.agenda(query, 0) }.isFailure).isTrue()
        }
        for (message in listOf("no event", "account not found", "not found")) {
            api.agendaResponse = { _, _, _ -> Envelope(false, message = message) }
            assertThat(runCatching { repo.agenda(AgendaQuery("abc"), 0) }.exceptionOrNull()).isInstanceOf(BusinessFailure::class.java)
        }
        api.agendaResponse = { _, _, _ -> throw java.io.IOException() }
        assertThat(runCatching { repo.agenda(query, 0) }.exceptionOrNull()).isInstanceOf(java.io.IOException::class.java)
    }

    @Test
    fun successfulPageWinsAgainstFallbackEvenWhenItCrossesTheServerPivot() = runBlocking {
        val window = AgendaWindow(query, today)
        val old = event("old")
        window.fallback = mapOf(0 to AgendaPage(listOf(old), 1))
        window.fail(Edge.Future, R.string.error_calendar_network)
        window.accept(Edge.Past, -1, AgendaPage(listOf(old.copy(title = "updated")), 1))
        assertThat(window.content.days.single().events.single().meeting.title).isEqualTo("updated")
        window.request(Edge.Future, retry = true)
        window.fail(Edge.Future, R.string.error_calendar_network, page = 1)
        assertThat(window.future.loading).isTrue()
        window.accept(Edge.Future, 0, empty)
        assertThat(window.content.days.single().events.single().meeting.title).isEqualTo("updated")
    }

    @Test
    fun unfilteredEmptyEdgesSettleIndependentlyAndStayClosed() = runBlocking {
        for (populated in listOf(null, Edge.Past, Edge.Future)) {
            val window = AgendaWindow(query, today)
            for (edge in Edge.entries) {
                val page = if (edge == populated) AgendaPage(listOf(event("only")), 1) else empty
                window.accept(edge, window[edge].page, page)
                assertThat(window.restoring).isEqualTo(edge == Edge.Past)
                window.request(edge)
                assertThat(window[edge].loading).isFalse()
                assertThat(window[edge].end).isTrue()
                assertThat(window[edge].error).isNull()
            }
            assertThat(window.content.days.isEmpty()).isEqualTo(populated == null)
        }
    }

    @Test
    fun mutationKeepsFilteredSearchAndMovesDeletedAnchorToNeighbour() = runBlocking {
        val filter = AgendaQuery("test", 2, false)
        val window = AgendaWindow(filter, today)
        val first = event("first")
        window.accept(Edge.Past, -1, empty)
        window.accept(Edge.Future, 0, AgendaPage(listOf(first, event("second")), 2))
        val selection = AgendaSelection().apply {
            search = true
            text = "test"
            query = filter
            anchor = AgendaAnchor(window.content.days.single().events.first().key, today, 17, 0)
        }
        val presenter = CalendarAgendaPresenter(null, selection, window)
        presenter.afterMutation(EventChange(first, EventScope.Single))
        val retained = requireNotNull(presenter.window).content.days.single().events.single()
        assertThat(retained.meeting.eventId).isEqualTo("second")
        assertThat(selection.anchor).isEqualTo(AgendaAnchor(retained.key, today, 17, 0))
        assertThat(selection.query).isEqualTo(filter)
        assertThat(selection.text).isEqualTo("test")
        assertThat(selection.search).isTrue()
        assertThat(window).isNotSameInstanceAs(presenter.window)
    }
}
