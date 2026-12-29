/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.util.Base64

class DashboardTest {
    private val first = LocalDate.parse("2026-12-31")
    private val last = first.plusDays(3)
    private val identity = CalendarIdentity("@a:example.test")

    private fun dashboard(json: String, range: ClosedRange<LocalDate> = first..last): Dashboard =
        Json.decodeFromString<Envelope>("""{"isSuccess":true,"data":$json}""").items().dashboard(range, identity, emptyList())

    private fun bucket(date: LocalDate, events: String) = """{"date":"$date","events":[$events]}"""

    private fun event(fields: String) = """{"id":"one","subject":"Event",$fields}"""

    @Test
    fun repeatedSeriesMasterUsesOnlyObservedBuckets() {
        val series = event(""""date":"2024-01-01","end":"2024-01-01","recurrence":{"type":2},"startTime":"09:00:00.001","endTime":"10:00"""")
        val data = dashboard("[${bucket(first, "$series,$series")},${bucket(last, series)}]")
        assertThat(data.keys).containsExactly(first, last)
        val a = data.getValue(first).events.single()
        val b = data.getValue(last).events.single()
        assertThat(a.key).isNotEqualTo(b.key)
        assertThat(a.first.toString()).isEqualTo("2024-01-01")
        assertThat(a.occurrence).isEqualTo(first)
        assertThat(b.occurrence).isEqualTo(last)
        assertThat(a.start?.nano).isEqualTo(1000000)
    }

    @Test
    fun recurringMultiDaySpanRepeatedInBucketsIsNotReanchored() {
        val span = event(""""date":"$first","end":"$last","recurrence":{"type":3}""")
        val data = dashboard("[${bucket(first, span)},${bucket(last, span)}]")
        assertThat(data.values.map { it.events.single().key }.distinct()).hasSize(1)
        assertThat(data).hasSize(4)
    }

    @Test
    fun crossingWeekAndYearIsClippedWithoutLosingOriginalInterval() {
        val span = event(""""date":"${first}T00:00:00+03:30","end":"$last","startTime":"22:00","endTime":"09:00"""")
        val saturday = first.plusDays(2)
        val data = dashboard("[${bucket(saturday, span)},${bucket(last, span)}]", saturday.week())
        assertThat(data.keys).containsExactly(saturday, last)
        val meeting = data.getValue(saturday).events.single()
        assertThat(meeting.first).isEqualTo(first)
        assertThat(meeting.last).isEqualTo(last)
        assertThat(meeting.segment(first)).isEqualTo(Segment.Starts)
        assertThat(meeting.segment(saturday)).isEqualTo(Segment.Continues)
        assertThat(meeting.segment(last)).isEqualTo(Segment.Ends)
    }

    @Test
    fun overnightAndMidnight() {
        val next = first.plusDays(1)
        fun overnight(end: String): Dashboard {
            val value = event(""""date":"$first","end":"$next","startTime":"22:00","endTime":"$end"""")
            return dashboard("[${bucket(first, value)},${bucket(next, value)}]")
        }
        val span = overnight("09:00")
        assertThat(span.getValue(first).events.single().segment(first)).isEqualTo(Segment.Starts)
        assertThat(span.getValue(next).events.single().segment(next)).isEqualTo(Segment.Ends)
        val midnight = overnight("00:00:00")
        assertThat(midnight.getValue(next).events).isEmpty()
        assertThat(midnight.getValue(first).events.single().finish).isEqualTo(LocalTime.MIDNIGHT)
    }

    @Test
    fun allDayPreservesRawTimesAndSingleDayTimedIsSeparate() {
        val all = event(""""end":"$last","startTime":"00:00","endTime":"23:59:59"""")
        val timed = event(""""startTime":"10:00","endTime":"11:00"""")
        val events = dashboard("[${bucket(first, "$timed,$all")}]").getValue(first).events
        assertThat(events.first().allDay).isTrue()
        assertThat(events.first().start).isEqualTo(LocalTime.MIDNIGHT)
        assertThat(events.first().finish).isEqualTo(LocalTime.of(23, 59, 59))
        assertThat(events.last().segment(first)).isEqualTo(Segment.Single)
        assertThat(events.last().allDay).isFalse()
    }

    @Test
    fun malformedDataCannotMasqueradeAsEmpty() {
        for (invalid in listOf(
                "null",
                "{}",
                "[null,5]",
                "[{}]",
                """[{"date":"bad"}]""",
                """[{"date":"$first","events":{}}]""",
                "[${bucket(first, "null,{}")}]"
            )) {
            assertThat(runCatching { dashboard(invalid) }.exceptionOrNull()).isInstanceOf(MalformedDashboard::class.java)
        }
        assertThat(dashboard("[]")).isEmpty()
        assertThat(dashboard("""[{"date":"$first","events":null,"occasions":null}]""").getValue(first).incomplete).isFalse()
        assertThat(dashboard("[${bucket(first, "")}]").getValue(first).events).isEmpty()
    }

    @Test
    fun malformedRowsPreserveValidNeighbours() {
        val mixed = listOf(
            """{"id":true,"subject":"bad"}""",
            """{"id":"bad","subject":10}""",
            event(""""startTime":{},"endTime":true"""),
            event(""""date":"2025-02-29""""),
            event(""""end":"${first}Tinvalid""""),
            event(""""typeDetail":{"color":5,"title":false},"recurrence":{"type":[]}, "attendant":[{}]"""),
        )
        val data = dashboard("""[false,{"date":"invalid"},${bucket(first, mixed.joinToString())},${bucket(last, "")}]""")
        val day = data.getValue(first)
        assertThat(day.incomplete).isTrue()
        assertThat(day.events.single().type).isNull()
        assertThat(day.events.single().recurring).isFalse()
        assertThat(day.events.single().color).isNull()
        assertThat(data.getValue(last).incomplete).isFalse()
        assertThat(data.getValue(first.plusDays(1)).incomplete).isTrue()
    }

    @Test
    fun businessFailureTakesPrecedenceOverMalformedData() {
        val envelope = Json.decodeFromString<Envelope>("""{"isSuccess":false,"data":{},"errors":[{"message":"Rejected"}]}""")
        assertThat((runCatching { envelope.items() }.exceptionOrNull() as BusinessFailure).reason).isEqualTo("Rejected")
    }

    @Test
    fun identityRequiresTheAuthenticatedTenantAndOrganizerTakesPrecedence() {
        val id = "00000000-0000-4000-8000-000000000001"
        val claims = """{"http://schemas.xmlsoap.org/ws/2005/05/identity/claims/nameidentifier":"$id","user_id":"a"}"""
        val token = "fixture." + Base64.getUrlEncoder().withoutPadding().encodeToString(claims.toByteArray()) + ".fixture"
        val current = CalendarIdentity.fromLogin("@a:example.test", token)
        fun person(json: String) = Json.decodeFromString<JsonObject>(json)
        val self = person("""{"id":"$id","userName":"a"}""")
        val bare = person("""{"userName":"a"}""")
        val other = person("""{"id":"different","userName":"a","displayName":"@a:example.test"}""")
        assertThat(current.role(self, listOf(self))).isEqualTo(Role.Organizer)
        assertThat(current.role(other, listOf(other, self))).isEqualTo(Role.Invitee)
        assertThat(current.role(null, listOf(bare))).isEqualTo(Role.Invitee)
        assertThat(identity.role(null, listOf(bare))).isNull()
        assertThat(current.role(other, emptyList())).isNull()
        assertThat(current.role(person("""{"id":"$id","userName":"@a:foreign.test"}"""), emptyList())).isNull()
        assertThat(CalendarIdentity.fromLogin("@a:example.test", "invalid").role(bare, emptyList())).isNull()
    }
}
