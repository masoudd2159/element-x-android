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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class CalendarEventTest {
    private val date = LocalDate.parse("2025-03-20")
    private val session = "@a:example.org"
    private val row = Json.parseToJsonElement(
        """{"id":"11111111-1111-1111-1111-111111111111","creator":{"userName":"@a:example.org"},
            "attendant":[{"user":{"userName":"b"},"reminderBeforeStartMin":60},{"user":{"userName":"c"}}],
            "description":null,"sourceId":"source","type":1,"isDeletable":true,"isCanceled":false,"scope":0,
            "date":"2025-03-20T00:00:00","end":"2025-03-21","startTime":"23:30","endTime":"02:00",
            "subject":"Test","recurrence":null,"reminderBeforeStartMin":null}"""
    ).jsonObject
    private val identity = CalendarIdentity(session)
    private val meeting = requireNotNull(row.agendaMeeting(identity, emptyMap()))
    private val original = requireNotNull(row.details(meeting, identity, session))
    private val weekly = Rule(Frequency.Weekly, "۲", setOf(DayOfWeek.SATURDAY, DayOfWeek.WEDNESDAY), "٨")

    @Test
    fun createAndUpdateRemainDistinct() {
        val draft = original.draft
        assertThat(original.manageable).isTrue()
        assertThat(draft.reminder).isNull()
        val create = Json.encodeToJsonElement(draft.copy(rule = weekly).createBody()).jsonObject
        assertThat(create["dates"].toString()).isEqualTo("""["2025-03-20"]""")
        assertThat(create).doesNotContainKey("date")
        assertThat(create["recurrence"]).isEqualTo(Json.parseToJsonElement("""{"type":2,"interval":2,"daysOfWeek":"3,6","count":8}"""))
        val reordered = draft.copy(guests = draft.guests.toList().reversed().toMap())
        assertThat(reordered.changed(draft)).isFalse()
        val update = Json.encodeToJsonElement(reordered.updateBody(original, EventScope.Single)).jsonObject
        assertThat(update["date"]).isEqualTo(JsonPrimitive("2025-03-20"))
        assertThat(update).doesNotContainKey("dates")
        assertThat(update["sourceId"]).isEqualTo(JsonPrimitive("source"))
        assertThat(update["attendantChanged"]).isEqualTo(JsonPrimitive(false))
        assertThat(draft.copy(guests = emptyMap()).updateBody(original, EventScope.Single).attendantChanged).isTrue()
        assertThat(EventScope.entries.map { it.code }).containsExactly(0, 1, 2).inOrder()
        assertThat(reminderChoices).containsExactly(null, 5, 10, 15, 60, 1440).inOrder()
    }

    @Test
    fun untilExcludesCountAndInvalidRulesCannotBeSubmitted() {
        for (unit in Frequency.entries) {
            val rule = weekly.copy(frequency = unit, until = date.plusDays(12))
            val dto = requireNotNull(original.draft.copy(rule = rule).createBody().recurrence)
            assertThat(dto.count).isNull()
            assertThat(dto.type).isEqualTo(unit.ordinal + 1)
            assertThat(dto.until).isEqualTo("2025-04-01")
            if (unit != Frequency.Weekly) assertThat(dto.daysOfWeek).isNull()
        }
        for (rule in listOf(
                weekly.copy(count = "0"),
                weekly.copy(days = emptySet()),
                weekly.copy(until = date.minusDays(1)),
            weekly.copy(interval = "2147483648"),
                weekly.copy(interval = "-1")
            )) {
            assertThat(original.draft.copy(rule = rule).valid).isFalse()
        }
    }

    @Test
    fun incompleteOrAmbiguousDetailsFailClosed() {
        assertThat(localName("@b:example.org", session)).isEqualTo("b")
        assertThat(localName("@b:remote.org", session)).isNull()
        for (key in listOf("sourceId", "attendant", "isDeletable", "isCanceled", "creator", "recurrence", "description", "reminderBeforeStartMin")) {
            val details = JsonObject(row - key).details(meeting, identity, session)
            assertThat(details?.manageable).isNotEqualTo(true)
            assertThat(details?.deleteScope).isNull()
        }
        assertThat(row.details(meeting.copy(occurrence = date.plusDays(1)), identity, session)).isNull()
        assertThat(row.details(meeting.copy(canceled = true), identity, session)?.personal).isFalse()
    }

    @Test
    fun midnightAndAllDayPreserveCivilDates() {
        val now = date.atTime(23, 57)
        val next = EventDraft.create(date, null, now)
        assertThat(next.start).isEqualTo(date.plusDays(1).atStartOfDay())
        val slot = EventDraft.create(date, LocalTime.of(23, 30), now)
        assertThat(slot.end).isEqualTo(date.plusDays(1).atTime(0, 30))
        val all = original.draft.copy(allDay = true)
        assertThat(all.createBody().startTime).isEqualTo("00:00")
        assertThat(all.createBody().endTime).isEqualTo("23:59")
        assertThat(all.createBody().end).isEqualTo("2025-03-21")
        assertThat(all.copy(allDay = false)).isEqualTo(original.draft)
        assertThat(slot.move(date.atTime(10, 0)).end).isEqualTo(date.atTime(11, 0))
    }

    @Test
    fun duplicateSaveIsIgnoredAndFailureKeepsDraft() = runBlocking {
        val api = FakeApi()
        val presenter = CalendarEventPresenter(repository = api.repository())
        presenter.state.edit(original.draft)
        var calls = 0
        api.createResponse = {
            calls++
            Envelope(false)
        }
        presenter.save(this)
        presenter.save(this)
        yield()
        assertThat(calls).isEqualTo(1)
        assertThat(presenter.state.draft).isEqualTo(original.draft)
        assertThat(presenter.state.error).isNotNull()
        assertThat(presenter.state.busy).isFalse()
    }

    @Test
    fun staleReadIsReissuedWithoutRetiringLogin() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val api = FakeApi()
        val repo = api.repository()
        api.respond = { _, _, _ ->
            entered.complete(Unit)
            release.await()
            Envelope(true, Json.parseToJsonElement("[]"))
        }
        api.createResponse = { Envelope(true, Json.parseToJsonElement("""[{"eventId":"one","date":"2025-03-20"},{"eventId":"two","date":"2025-03-21"}]""")) }
        val read = async { repo.load(date.week(), false) }
        entered.await()
        repo.save(original.draft, null, EventScope.Single)
        release.complete(Unit)
        read.await()
        assertThat(api.calls.get()).isEqualTo(2)
        assertThat(api.logins.get()).isEqualTo(1)
    }

    @Test
    fun authenticatedEventRoutesAndExplicitScope() = runBlocking {
        val calls = mutableListOf<String>()
        val id = meeting.eventId
        var fallback = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath.removePrefix("/tms/Calendar/api/Events/")
            var code = 200
            val payload = if (path == "/tms/api/Account/PoopakLogin") {
                """{"access_token":"fixture"}"""
            } else {
                assertThat(request.header("Authorization")).isEqualTo("Bearer fixture")
                calls.add(request.method + " " + path)
                when (path) {
                    "Get/$id" -> {
                        if (fallback) code = 404
                        """{"isSuccess":true,"data":$row}"""
                    }
                    "Dashboard" -> {
                        assertThat(request.url.query).isEqualTo("from=$date&to=$date")
                        """{"isSuccess":true,"data":[{"date":"$date","events":[$row]}]}"""
                    }
                    "CreateForMyself", "Update/$id" -> {
                        val body = requireNotNull(request.body)
                        val buffer = Buffer()
                        body.writeTo(buffer)
                        val json = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
                        if (path == "CreateForMyself") {
                            assertThat(body.isOneShot()).isTrue()
                            assertThat(json).containsKey("dates")
                        } else {
                            assertThat(json).containsKey("date")
                            assertThat(json["scope"]).isEqualTo(JsonPrimitive(0))
                        }
                        if (path == "CreateForMyself") """{"isSuccess":true,"data":[{"eventId":"$id","date":"$date"}]}""" else """{"isSuccess":true}"""
                    }
                    "Delete/$id" -> {
                        assertThat(request.url.query).isEqualTo("scope=1")
                        """{"isSuccess":true}"""
                    }
                    "SetReminder/$id" -> {
                        assertThat(request.url.query).isEqualTo("reminderBeforeStartMin=0")
                        """{"isSuccess":true}"""
                    }
                    else -> error("Unexpected route")
                }
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Fixture").body(payload.toResponseBody()).build()
        }.build()
        val api = RetrofitFactory({ client }, { DefaultJsonProvider() }).create("https://example.test/").create(CalendarApi::class.java)
        val repo = CalendarRepository(session, api, {}) { "fixture" }
        val detail = repo.details(meeting)
        assertThat(detail.manageable).isTrue()
        fallback = true
        assertThat(repo.details(meeting)).isEqualTo(detail)
        repo.save(detail.draft, null, EventScope.Single)
        repo.save(detail.draft.copy(title = "Updated"), detail, EventScope.Single)
        repo.remind(detail, null)
        repo.delete(detail.copy(meeting = meeting.copy(recurring = true), draft = detail.draft.copy(rule = weekly)), EventScope.Following)
        assertThat(calls).containsExactly(
            "GET Get/$id",
            "GET Get/$id",
            "GET Dashboard",
            "POST CreateForMyself",
            "PUT Update/$id",
            "PUT SetReminder/$id",
            "DELETE Delete/$id",
        ).inOrder()
    }

    @Test
    fun missingScopeOnlyAllowsAuthorisedSingleDeletion() {
        val normal = JsonObject(row - "scope")
        assertThat(normal.details(meeting, identity, session)?.allowedDeleteScopes).containsExactly(EventScope.Single)
        assertThat(normal.details(meeting.copy(role = Role.Invitee), identity, session)?.allowedDeleteScopes).isEmpty()
        for (value in listOf(JsonPrimitive(1), JsonPrimitive(2), JsonPrimitive("bad"))) {
            assertThat(JsonObject(row + ("scope" to value)).details(meeting, identity, session)?.allowedDeleteScopes).isEmpty()
        }
        val zero = JsonObject(row + ("reminderBeforeStartMin" to JsonPrimitive(0)))
        val detail = requireNotNull(zero.details(meeting, identity, session))
        assertThat(detail.draft.updateBody(detail, EventScope.Single).reminderBeforeStartMin).isEqualTo(0)
    }

    @Test
    fun weeklySuggestionTracksOnlyImplicitDaysAndLongPressKeepsDate() {
        val draft = EventDraft.create(date, null, date.atTime(23, 58), keepDay = true)
        assertThat(draft.from.toLocalDate()).isEqualTo(date)
        assertThat(draft.to).isGreaterThan(draft.from)
        val move = date.plusDays(2).atTime(10, 0)
        val suggested = Rule(Frequency.Weekly, days = setOf(date.dayOfWeek), followsStart = true)
        assertThat(draft.copy(rule = suggested).move(move).rule?.days).containsExactly(move.dayOfWeek)
        assertThat(draft.copy(rule = weekly).move(move).rule).isEqualTo(weekly)
        assertThat(weekly.copy(interval = "100").error(date)).isNotNull()
        assertThat(weekly.copy(count = "۱۰۰۰").error(date)).isNotNull()
    }

    @Test
    fun ambiguousCreateRequiresExplicitConfirmationAndSupportsReadOnlyReview() = runBlocking {
        val api = FakeApi()
        var calls = 0
        api.createResponse = {
            calls++
            if (calls == 1) throw java.net.SocketTimeoutException()
            Envelope(true, Json.parseToJsonElement("[]"))
        }
        val presenter = CalendarEventPresenter(repository = api.repository())
        presenter.state.edit(original.draft)
        presenter.save(this)
        yield()
        assertThat(presenter.state.uncertain).isEqualTo(original.draft)
        presenter.save(this)
        yield()
        assertThat(calls).isEqualTo(1)
        assertThat(presenter.state.panel).isEqualTo(Panel.Retry)
        presenter.review()
        assertThat(api.calls.get()).isEqualTo(1)
        presenter.save(this, confirmed = true)
        yield()
        assertThat(calls).isEqualTo(2)
        assertThat(presenter.state.draft).isEqualTo(original.draft)
        assertThat(presenter.state.uncertain).isEqualTo(original.draft)
    }

    @Test
    fun authorisedNormalDeleteIsSingleAndRenewalOnlyFollows401() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = RetrofitFactory({ OkHttpClient() }, { DefaultJsonProvider() }).create(server.url("/").toString()).create(CalendarApi::class.java)
            val repo = CalendarRepository(session, api, {}) { "fixture" }
            val detail = requireNotNull(JsonObject(row - "scope").details(meeting, identity, session))
            assertThat(runCatching { repo.delete(detail, EventScope.All) }.isFailure).isTrue()
            assertThat(runCatching { repo.delete(detail.readOnly(), EventScope.Single) }.isFailure).isTrue()
            assertThat(server.requestCount).isEqualTo(0)
            server.enqueue(MockResponse().setBody("""{"access_token":"first"}"""))
            server.enqueue(MockResponse().setBody("""{"isSuccess":true}"""))
            repo.delete(detail, EventScope.Single)
            server.takeRequest()
            assertThat(server.takeRequest().path).endsWith("Delete/${meeting.eventId}?scope=0")
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setBody("""{"access_token":"renewed"}"""))
            server.enqueue(MockResponse().setBody("""{"isSuccess":true,"data":[{"eventId":"${meeting.eventId}","date":"$date"}]}"""))
            repo.save(detail.draft, null, EventScope.Single)
            assertThat(server.takeRequest().getHeader("Authorization")).isEqualTo("Bearer first")
            assertThat(server.takeRequest().path).endsWith("PoopakLogin")
            assertThat(server.takeRequest().getHeader("Authorization")).isEqualTo("Bearer renewed")
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
            assertThat(runCatching { repo.save(detail.draft, null, EventScope.Single) }.isFailure).isTrue()
            assertThat(server.requestCount).isEqualTo(6)
        }
    }

    @Test
    fun editorDeleteKeepsChangesOnCancellationAndFailureAndUsesOriginalIdOnce() = runBlocking {
        val api = FakeApi()
        val presenter = CalendarEventPresenter(repository = api.repository())
        val edited = original.draft.copy(title = "Draft", start = original.draft.start.minusDays(1))
        val state = presenter.state
        state.open(meeting, date.plusDays(1))
        assertThat(state.displayDate).isEqualTo(date.plusDays(1))
        state.details = original
        state.edit(original.draft)
        state.change(edited)
        state.panel = Panel.Delete
        state.back()
        assertThat(state.draft).isEqualTo(edited)
        var calls = 0
        api.deleteResponse = { id, scope ->
            calls++
            assertThat(id).isEqualTo(meeting.eventId)
            assertThat(scope).isEqualTo(0)
            Envelope(calls == 2)
        }
        presenter.delete(this, EventScope.Single)
        presenter.delete(this, EventScope.Single)
        yield()
        assertThat(calls).isEqualTo(1)
        assertThat(state.draft).isEqualTo(edited)
        presenter.delete(this, EventScope.Single)
        yield()
        assertThat(state.visible).isFalse()
        assertThat(state.notices.single().label).isEqualTo(R.string.screen_calendar_deleted)
    }

    @Test
    fun acknowledgementWithOrWithoutPayloadClosesDraftOnlyOnExplicitSuccess() = runBlocking {
        for (body in listOf(
            """{"isSuccess":true}""",
            """{"isSuccess":true,"data":null}""",
            """{"isSuccess":true,"data":[{"eventId":"${meeting.eventId}","date":"$date"}]}""",
        )) {
            val api = FakeApi()
            api.createResponse = {
                assertThat(it.isOneShot()).isTrue()
                Json.decodeFromString<Envelope>(body)
            }
            val presenter = CalendarEventPresenter(repository = api.repository())
            presenter.state.edit(original.draft)
            presenter.save(this)
            yield()
            assertThat(presenter.state.visible).isFalse()
            assertThat(presenter.state.uncertain).isNull()
            assertThat(presenter.state.notices.single().label).isEqualTo(R.string.screen_calendar_created)
        }
        for (body in listOf("{}", """{"isSuccess":true,"data":{}}""", """{"isSuccess":true,"data":[{}]}""")) {
            val api = FakeApi()
            api.createResponse = { Json.decodeFromString<Envelope>(body) }
            val presenter = CalendarEventPresenter(repository = api.repository())
            presenter.state.edit(original.draft)
            presenter.save(this)
            yield()
            assertThat(presenter.state.uncertain).isEqualTo(original.draft)
            assertThat(presenter.state.draft).isEqualTo(original.draft)
            assertThat(presenter.state.notices).isEmpty()
        }
    }

    @Test
    fun seriesMutationKeepsUnrelatedEventsOnFailedRefreshAndUncertainDeleteKeepsAll() = runBlocking {
        val records = (1..3).map {
            val id = meeting.eventId.dropLast(1) + it
            JsonObject(row + mapOf("id" to JsonPrimitive(id), "recurrence" to Json.parseToJsonElement("""{"type":1,"interval":1,"count":3}""")))
        }
        val events = records.map { requireNotNull(it.agendaMeeting(identity, emptyMap())) }
        val detail = requireNotNull(records.first().details(events.first(), identity, session))
        val data = Json.parseToJsonElement("""[{"date":"$date","events":$records}]""")
        for (target in listOf(EventScope.All, EventScope.Following)) {
            for (acknowledged in listOf(true, false)) {
                val api = FakeApi()
                api.respond = { _, _, _ -> Envelope(true, data) }
                val repository = api.repository()
                repository.load(date..date, false)
                val query = AgendaQuery(type = 1)
                val window = AgendaWindow(query, date)
                window.accept(Edge.Past, -1, AgendaPage(emptyList(), 0))
                window.accept(Edge.Future, 0, AgendaPage(events, events.size))
                val selection = AgendaSelection().apply { this.query = query }
                val agenda = CalendarAgendaPresenter(repository, selection, window)
                val presenter = CalendarEventPresenter(repository = repository, invalidate = agenda::afterMutation)
                presenter.state.open(detail.meeting)
                presenter.state.details = detail
                api.deleteResponse = { _, _ ->
                    if (!acknowledged) throw java.net.SocketTimeoutException()
                    Envelope(true)
                }
                presenter.delete(this, target)
                yield()
                api.respond = { _, _, _ -> throw java.io.IOException() }
                assertThat(repository.isFresh(date..date)).isFalse()
                assertThat(runCatching { repository.load(date..date, false) }.isFailure).isTrue()
                val expected = (if (acknowledged) events.drop(1) else events).map { it.eventId }
                assertThat(repository.cached(date..date)?.get(date)?.events?.map { it.eventId }).containsExactlyElementsIn(expected)
                val current = requireNotNull(agenda.window)
                current.fail(Edge.Past, R.string.error_calendar_network)
                current.fail(Edge.Future, R.string.error_calendar_network)
                assertThat(current.content.days.first().events.map { it.meeting.eventId }).containsExactlyElementsIn(expected)
                assertThat(selection.query).isEqualTo(query)
            }
        }
    }

    @Test
    fun rejectedConcurrentToggleNeverPublishesCompletionWhenFirstWriteFails() = runBlocking {
        val api = FakeApi()
        val repository = api.repository()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        api.completionResponse = {
            calls++
            entered.complete(Unit)
            release.await()
            Envelope(false)
        }
        val changes = mutableListOf<EventChange>()
        val presenter = CalendarEventPresenter(repository = repository, invalidate = { changes.add(it) })
        val event = meeting.copy(completionKnown = true, completionReported = true)
        presenter.state.open(event)
        presenter.state.details = original.copy(meeting = event)
        val first = async { runCatching { repository.toggle(event) } }
        entered.await()
        presenter.toggle(this)
        assertThat(presenter.state.pending).contains(event.target)
        yield()
        assertThat(presenter.state.pending).isEmpty()
        assertThat(changes).isEmpty()
        release.complete(Unit)
        assertThat(first.await().isFailure).isTrue()
        assertThat(calls).isEqualTo(1)
        assertThat(presenter.state.details?.meeting?.completed).isFalse()
        api.completionResponse = { Envelope(true) }
        presenter.toggle(this)
        yield()
        assertThat(changes.single().completion).isTrue()
        assertThat(presenter.state.details?.meeting?.completed).isTrue()
    }

    @Test
    fun explicitReminderResetDistinguishesMissingNullZeroAndKnownMinutes() = runBlocking {
        val api = FakeApi()
        val requests = mutableListOf<Int>()
        api.reminderResponse = {
            requests.add(it)
            Envelope(true)
        }
        val presenter = CalendarEventPresenter(repository = api.repository())
        presenter.state.open(meeting)
        for (value in listOf(null, kotlinx.serialization.json.JsonNull, JsonPrimitive(0), JsonPrimitive(15))) {
            requests.clear()
            val key = "reminderBeforeStartMin"
            val source = if (value == null) JsonObject(row - key) else JsonObject(row + (key to value))
            val detail = requireNotNull(source.details(meeting, identity, session))
            presenter.state.details = detail
            if (value == JsonPrimitive(15)) presenter.remind(this, 15)
            presenter.remind(this, null)
            yield()
            presenter.remind(this, null)
            yield()
            assertThat(requests).isEqualTo(if (value == JsonPrimitive(0)) emptyList<Int>() else listOf(0))
            assertThat(presenter.state.details?.draft?.reminder).isEqualTo(0)
        }
    }

    @Test
    fun completionPendingIsReleasedEvenIfScopeIsCancelledBeforeDispatch() = runBlocking {
        val api = FakeApi()
        val presenter = CalendarEventPresenter(repository = api.repository())
        val event = meeting.copy(completionKnown = true, completionReported = true)
        presenter.state.open(event)
        presenter.state.details = original.copy(meeting = event)
        val job = kotlinx.coroutines.Job()
        val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + job)
        api.completionResponse = { kotlinx.coroutines.awaitCancellation() }
        presenter.toggle(scope)
        job.cancel()
        job.join()
        assertThat(presenter.state.pending).isEmpty()
        assertThat(presenter.state.busy).isFalse()
        api.completionResponse = { Envelope(true) }
        presenter.toggle(this)
        yield()
        assertThat(presenter.state.details?.meeting?.completed).isTrue()
    }

    @Test
    fun completionRoundTripChecksPutRoutesFailureAndForcedRefresh() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = RetrofitFactory({ OkHttpClient() }, { DefaultJsonProvider() }).create(server.url("/").toString()).create(CalendarApi::class.java)
            val repo = CalendarRepository(session, api, {}) { "fixture" }
            fun snapshot(done: Boolean) {
                val event = JsonObject(row + ("isCompleted" to JsonPrimitive(done)) - "type")
                server.enqueue(MockResponse().setBody("""{"isSuccess":true,"data":[{"date":"$date","events":[$event]}]}"""))
            }
            fun cached() = requireNotNull(repo.cached(date..date)?.get(date)?.events?.single())
            server.enqueue(MockResponse().setBody("""{"access_token":"fixture"}"""))
            snapshot(false)
            repo.load(date..date, true)
            server.takeRequest()
            server.takeRequest()
            for ((path, success) in listOf("Complete" to true, "InComplete" to false, "InComplete" to true)) {
                val before = cached()
                server.enqueue(MockResponse().setBody("""{"isSuccess":$success,"data":null}"""))
                val result = runCatching { repo.toggle(before) }
                val request = server.takeRequest()
                assertThat(request.method).isEqualTo("PUT")
                assertThat(request.path).isEqualTo("/tms/Calendar/api/Events/$path/${meeting.eventId}")
                assertThat(request.getHeader("Authorization")).isEqualTo("Bearer fixture")
                if (success) assertThat(result.getOrThrow()).isTrue() else assertThat(result.exceptionOrNull()).isInstanceOf(BusinessFailure::class.java)
                assertThat(cached().completed).isEqualTo(if (success) !before.completed else before.completed)
            }
            assertThat(repo.isFresh(date..date)).isFalse()
            snapshot(true)
            repo.load(date..date, false)
            assertThat(cached().completed).isTrue()
            snapshot(false)
            repo.load(date..date, true)
            assertThat(cached().completed).isFalse()
        }
    }

    @Test
    fun completionWeeklyEligibilityAndIndependentMultiDayOccurrences() = runBlocking {
        val record = JsonObject(row + mapOf(
            "recurrence" to Json.parseToJsonElement("""{"type":2,"interval":1,"daysOfWeek":"4","count":8}"""),
            "isCompleted" to JsonPrimitive(false),
        ))
        val weekly = requireNotNull(record.agendaMeeting(identity, emptyMap()))
        assertThat(weekly.canToggle).isTrue()
        assertThat(record.details(weekly, identity, session)?.completionAuthorized).isTrue()
        for ((key, value) in listOf("isDeletable" to false, "isCanceled" to true)) {
            val denied = JsonObject(record + (key to JsonPrimitive(value)))
            assertThat(denied.agendaMeeting(identity, emptyMap())?.canToggle).isFalse()
        }
        assertThat(JsonObject(record - "isDeletable").agendaMeeting(identity, emptyMap())?.canToggle).isFalse()
        // Role metadata can be absent even with an explicit server grant.
        val sparse = JsonObject(record - "creator" - "attendant")
        val missingRole = requireNotNull(sparse.agendaMeeting(identity, emptyMap()))
        assertThat(missingRole.role).isNull()
        assertThat(missingRole.canToggle).isTrue()
        val detail = requireNotNull(sparse.details(missingRole, identity, session))
        assertThat(detail.completionAuthorized).isTrue()
        assertThat(detail.manageable).isFalse()
        assertThat(detail.personal).isFalse()
        val next = weekly.copy(occurrence = date.plusWeeks(1), key = "next")
        fun day(event: Meeting) = Day(false, emptyList(), listOf(event))
        val days = mapOf(date to day(weekly), date.plusDays(1) to day(weekly), next.occurrence to day(next))
        val changed = days.withCompletion(weekly.target, true)
        assertThat(changed.values.map { it.events.single().completed }).containsExactly(true, true, false).inOrder()
        val page = AgendaPage(listOf(weekly, next), 2)
        val window = AgendaWindow(AgendaQuery(completed = false), date)
        window.pages = mapOf(0 to page)
        window.fallback = mapOf(-1 to page)
        val agenda = CalendarAgendaPresenter(FakeApi().repository(), AgendaSelection(), window)
        assertThat(agenda.ambiguous(weekly)).isTrue()
        window.completed(weekly.target, true)
        for (saved in window.pages.values + window.fallback.values) {
            assertThat(saved.meetings).containsExactly(next)
        }
        val api = FakeApi()
        val later =
            JsonObject(record + mapOf("date" to JsonPrimitive(next.occurrence.toString()), "end" to JsonPrimitive(next.occurrence.plusDays(1).toString())))
        val range = date..next.occurrence
        fun snapshot(includeNext: Boolean): Envelope {
            val rows = range.days().joinToString(",") { day ->
                val events = when {
                    day == date -> record.toString()
                    day == next.occurrence && includeNext -> later.toString()
                    else -> ""
                }
                """{"date":"$day","events":[$events]}"""
            }
            return Envelope(true, Json.parseToJsonElement("[$rows]"))
        }
        api.respond = { _, _, _ -> snapshot(true) }
        val time = TestTimeSource()
        val repo = CalendarRepository(session, api, {}, time) { "fixture" }
        val loaded = repo.load(range, false)
        assertThat(loaded.getValue(next.occurrence).events.single().target).isEqualTo(next.target)
        assertThat(repo.toggle(weekly)).isFalse()

        // An open screen can outlive the five-minute freshness window.
        val selected = requireNotNull(record.details(weekly, identity, session))
        assertThat(selected.allowedDeleteScopes).contains(EventScope.Single)
        assertThat(repo.isFresh(range)).isTrue()
        time += 5.minutes
        assertThat(repo.isFresh(range)).isFalse()
        assertThat(repo.cached(range)).isEqualTo(loaded)
        assertThat(repo.ambiguous(weekly)).isTrue()
        assertThat(repo.toggle(weekly)).isFalse()
        assertThat(runCatching { repo.save(selected.draft, selected, EventScope.Single) }.exceptionOrNull())
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(runCatching { repo.delete(selected, EventScope.Single) }.exceptionOrNull())
            .isInstanceOf(IllegalArgumentException::class.java)

        api.respond = { _, _, _ -> snapshot(false) }
        repo.load(range, true)
        assertThat(repo.ambiguous(weekly)).isFalse()
        assertThat(repo.toggle(weekly)).isTrue()
    }

    @Test
    fun completionRenewalForbiddenAndTimeoutPreserveSnapshot() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = RetrofitFactory({ OkHttpClient() }, { DefaultJsonProvider() }).create(server.url("/").toString()).create(CalendarApi::class.java)
            val repo = CalendarRepository(session, api, {}) { "fixture" }
            val record = JsonObject(row + ("isCompleted" to JsonPrimitive(false)) - "type")
            fun ticket(value: String) = server.enqueue(MockResponse().setBody("""{"access_token":"$value"}"""))
            ticket("first")
            server.enqueue(MockResponse().setBody("""{"isSuccess":true,"data":[{"date":"$date","events":[$record]}]}"""))
            val event = repo.load(date..date, false).getValue(date).events.single()
            server.enqueue(MockResponse().setResponseCode(403))
            assertThat(runCatching { repo.toggle(event) }.isFailure).isTrue()
            assertThat(repo.cached(date..date)?.get(date)?.events?.single()?.completed).isFalse()
            server.enqueue(MockResponse().setResponseCode(401))
            ticket("renewed")
            server.enqueue(MockResponse().setBody("""{"isSuccess":true}"""))
            assertThat(repo.toggle(event)).isTrue()
            assertThat(repo.cached(date..date)?.get(date)?.events?.single()?.completed).isTrue()
            assertThat(server.requestCount).isEqualTo(6)
            val requests = List(6) { server.takeRequest() }
            assertThat(requests.map { it.method }).containsExactly("POST", "GET", "PUT", "PUT", "POST", "PUT").inOrder()
            assertThat(requests[3].getHeader("Authorization")).isEqualTo("Bearer first")
            assertThat(requests[5].getHeader("Authorization")).isEqualTo("Bearer renewed")
            assertThat(requests[5].path).isEqualTo(requests[3].path)
        }
        val api = FakeApi().apply { completionResponse = { throw java.net.SocketTimeoutException() } }
        val presenter = CalendarEventPresenter(repository = api.repository())
        val item = meeting.copy(completionKnown = true, completionReported = true)
        presenter.state.open(item)
        presenter.state.details = original.copy(meeting = item)
        presenter.toggle(this)
        yield()
        assertThat(presenter.state.pending).isEmpty()
        assertThat(presenter.state.busy).isFalse()
        assertThat(presenter.state.details?.meeting?.completed).isFalse()
        assertThat(presenter.state.error).isEqualTo(R.string.error_calendar_completion)
    }

    @Test
    fun completionRequiresExplicitWebPermissionForBothRoles() {
        val base = JsonObject(row + ("isCompleted" to JsonPrimitive(false)))
        val invited = JsonObject(base + mapOf(
            "creator" to Json.parseToJsonElement("""{"userName":"@b:example.org"}"""),
            "attendant" to Json.parseToJsonElement("""[{"user":{"userName":"@a:example.org"}}]"""),
        ))
        for ((record, role) in listOf(base to Role.Organizer, invited to Role.Invitee)) {
            val allowed = requireNotNull(record.agendaMeeting(identity, emptyMap()))
            assertThat(allowed.role).isEqualTo(role)
            assertThat(allowed.canToggle).isTrue()
            assertThat(record.details(allowed, identity, session)?.completionAuthorized).isTrue()
            for (denied in listOf(JsonObject(record - "isDeletable"), JsonObject(record + ("isDeletable" to JsonPrimitive(false))))) {
                val mapped = requireNotNull(denied.agendaMeeting(identity, emptyMap()))
                assertThat(mapped.canToggle).isFalse()
                assertThat(denied.details(mapped, identity, session)?.completionAuthorized).isFalse()
            }
        }
    }

    @Test
    fun detailReadIsFencedOnlyByWritesToItsOwnEvent() = runBlocking {
        MockWebServer().use { server ->
            val otherId = "22222222-2222-2222-2222-222222222222"
            val entered = java.util.concurrent.CountDownLatch(2)
            val release = java.util.concurrent.CountDownLatch(1)
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    if (request.method == "POST") return MockResponse().setBody("""{"access_token":"fixture"}""")
                    if (request.method == "PUT") return MockResponse().setBody("""{"isSuccess":true}""")
                    val id = requireNotNull(request.path).substringAfterLast('/')
                    val record = JsonObject(row + mapOf("id" to JsonPrimitive(id), "isCompleted" to JsonPrimitive(false)))
                    entered.countDown()
                    check(release.await(8, java.util.concurrent.TimeUnit.SECONDS))
                    return MockResponse().setBody("""{"isSuccess":true,"data":$record}""")
                }
            }
            server.start()
            val api = RetrofitFactory({ OkHttpClient() }, { DefaultJsonProvider() }).create(server.url("/").toString()).create(CalendarApi::class.java)
            val repo = CalendarRepository(session, api, {}) { "fixture" }
            val a = meeting.copy(completionReported = true, completionKnown = true)
            val b = a.copy(eventId = otherId)
            val first = async(kotlinx.coroutines.Dispatchers.IO) { runCatching { repo.details(a) } }
            val second = async(kotlinx.coroutines.Dispatchers.IO) { repo.details(b) }
            try {
                assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue()
                assertThat(repo.toggle(a)).isTrue()
            } finally {
                release.countDown()
            }
            assertThat(second.await().meeting.target).isEqualTo(b.target)
            assertThat(first.await().exceptionOrNull()).isInstanceOf(MalformedDashboard::class.java)
            assertThat(server.requestCount).isEqualTo(4)
        }
    }

    @Test
    fun movedSingleOverridesOldRangeAndFallbackButDuplicateRowsStayProtected() = runBlocking {
        val old = JsonObject(row + ("isCompleted" to JsonPrimitive(false)))
        val later = date.plusDays(8)
        val moved = JsonObject(old + mapOf(
            "date" to JsonPrimitive(later.toString()),
            "end" to JsonPrimitive(later.toString()),
            "startTime" to JsonPrimitive("17:00"),
            "endTime" to JsonPrimitive("18:00"),
        ))
        val first = requireNotNull(old.agendaMeeting(identity, emptyMap()))
        val current = requireNotNull(moved.agendaMeeting(identity, emptyMap()))
        val api = FakeApi()
        val repo = api.repository()
        api.respond = { _, _, _ -> Envelope(true, Json.parseToJsonElement("""[{"date":"$date","events":[$old]}]""")) }
        repo.load(date..date, true)
        api.respond = { _, _, _ -> Envelope(true, Json.parseToJsonElement("""[{"date":"$later","events":[$moved]}]""")) }
        repo.load(later..later, true)
        assertThat(repo.cached(date..date)?.get(date)?.events).isEmpty()
        api.detailResponse = { Envelope(true, moved) }
        val detail = repo.details(current)
        assertThat(detail.manageable).isTrue()
        assertThat(detail.allowedDeleteScopes).containsExactly(EventScope.Single)
        assertThat(repo.toggle(current)).isTrue()
        assertThat(repo.toggle(current.copy(completed = true))).isTrue()
        val window = AgendaWindow(AgendaQuery(), later)
        window.fallback = mapOf(-1 to AgendaPage(listOf(first), 1))
        window.accept(Edge.Future, 0, AgendaPage(listOf(current), 1))
        window.fail(Edge.Past, R.string.error_calendar_network)
        assertThat(window.fallback.values.flatMap { it.meetings }).isEmpty()
        assertThat(window.ambiguous(current)).isFalse()
        val duplicate = current.copy(start = current.start?.plusMinutes(15))
        window.pages = mapOf(0 to AgendaPage(listOf(current, duplicate), 2))
        assertThat(window.ambiguous(current)).isTrue()
        window.pages = emptyMap()
        assertThat(window.ambiguous(current)).isFalse()
    }

    @Test
    fun missingPermissionCanBeResolvedByOpeningDetailsWithoutListRequests() = runBlocking {
        val complete = JsonObject(row + ("isCompleted" to JsonPrimitive(false)) - "creator" - "attendant")
        val missing = requireNotNull(JsonObject(complete - "isDeletable").agendaMeeting(identity, emptyMap()))
        val unspecified = JsonObject(complete + ("isDeletable" to kotlinx.serialization.json.JsonNull))
        assertThat(missing.completionPermission).isEqualTo(CompletionPermission.Missing)
        assertThat(unspecified.agendaMeeting(identity, emptyMap())?.completionPermission).isEqualTo(CompletionPermission.Unspecified)
        assertThat(missing.canToggle).isFalse()
        val api = FakeApi()
        var calls = 0
        api.detailResponse = {
            calls++
            Envelope(true, complete)
        }
        val presenter = CalendarEventPresenter(repository = api.repository())
        presenter.state.open(missing)
        assertThat(calls).isEqualTo(0)
        presenter.load()
        assertThat(calls).isEqualTo(1)
        presenter.toggle(this)
        yield()
        assertThat(presenter.state.details?.meeting?.completed).isTrue()
    }

    @Test
    fun cancelDuringCompletionReleasesWriteAndPending() = runBlocking {
        val api = FakeApi()
        val entered = CompletableDeferred<Unit>()
        api.completionResponse = {
            entered.complete(Unit)
            kotlinx.coroutines.awaitCancellation()
        }
        val presenter = CalendarEventPresenter(repository = api.repository())
        val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + kotlinx.coroutines.Job())
        val event = meeting.copy(completionReported = true, completionKnown = true)
        presenter.toggle(scope, event)
        entered.await()
        val job = requireNotNull(scope.coroutineContext[kotlinx.coroutines.Job])
        job.cancel()
        job.join()
        assertThat(presenter.state.pending).isEmpty()
        api.completionResponse = { Envelope(true) }
        presenter.state.open(event)
        presenter.state.details = original.copy(meeting = event)
        presenter.toggle(this)
        yield()
        assertThat(presenter.state.details?.meeting?.completed).isTrue()
    }
}
