/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import java.time.DayOfWeek
import java.time.LocalDate

@Serializable
internal data class RecurrenceDto(
    val type: Int,
    val interval: Int,
    val count: Int? = null,
    val until: String? = null,
    val daysOfWeek: String? = null,
)

@Serializable
internal data class CreateEventDto(
    val dates: List<String>,
    val end: String,
    val startTime: String,
    val endTime: String,
    val subject: String,
    val type: Int,
    val attendant: List<String>,
    val description: String? = null,
    val reminderBeforeStartMin: Int? = null,
    val recurrence: RecurrenceDto? = null,
)

@Serializable
internal data class UpdateEventDto(
    val date: String,
    val end: String,
    val startTime: String,
    val endTime: String,
    val subject: String,
    val type: Int,
    val attendant: List<String>,
    val attendantChanged: Boolean,
    val scope: Int,
    val sourceId: String? = null,
    val description: String? = null,
    val reminderBeforeStartMin: Int? = null,
    val recurrence: RecurrenceDto? = null,
)

internal fun EventDraft.createBody(): CreateEventDto {
    require(valid)
    val recurrence = rule?.run {
        RecurrenceDto(
            frequency.code,
            interval.toInt(),
            count.toIntOrNull().takeIf { until == null },
            until?.toString(),
            days.takeIf { frequency == Frequency.Weekly }?.map { it.value % 7 }?.sorted()?.joinToString(","),
        )
    }
    return CreateEventDto(
        listOf(from.toLocalDate().toString()),
        to.toLocalDate().toString(),
        from.toLocalTime().toString(),
        to.toLocalTime().toString(),
        title,
        requireNotNull(type),
        guests.keys.toList(),
        description,
        reminder,
        recurrence,
    )
}

internal fun EventDraft.updateBody(original: EventDetails, scope: EventScope): UpdateEventDto {
    require(original.manageable && original.complete && original.meeting.recurring == (rule != null) && (rule == null) == (original.draft.rule == null))
    require(if (rule == null) scope == EventScope.Single else scope != EventScope.Single || rule.canonical() == original.draft.rule?.canonical())
    return createBody().run {
        UpdateEventDto(
            dates.single(),
            end,
            startTime,
            endTime,
            subject,
            type,
            attendant,
            guests.keys != original.draft.guests.keys,
            scope.code,
            original.sourceId,
            description,
            reminderBeforeStartMin,
            recurrence,
        )
    }
}

private fun JsonObject.rule(start: LocalDate): Rule? {
    val frequency = Frequency.entries.find { it.code == number("type") } ?: return null
    val days = if (frequency == Frequency.Weekly) {
        text("daysOfWeek")?.split(',')?.map {
            val day = it.trim().toIntOrNull()?.takeIf { n -> n in 0..6 } ?: return null
            DayOfWeek.of(if (day == 0) 7 else day)
        }?.toSet() ?: return null
    } else {
        setOf(start.dayOfWeek)
    }
    val until = date("until")
    val count = number("count")
    if ((until == null) == (count == null)) return null
    if (until == null && containsKey("until") && get("until") != JsonNull) return null
    if (count == null && containsKey("count") && get("count") != JsonNull) return null
    return Rule(frequency, number("interval").toString(), days, count?.toString() ?: "2", until).takeIf { it.error(start) == null }
}

private fun JsonObject.guest(session: String): Guest? {
    val name = localName(text("userName"), session) ?: return null
    return Guest(name, text("displayName") ?: name, text("avatarUrl")?.takeIf { it.startsWith("mxc://") })
}

internal fun JsonObject.details(selected: Meeting, identity: CalendarIdentity, session: String): EventDetails? {
    val event = agendaMeeting(identity, emptyMap()) ?: return null
    if (!CalendarIdentity.validId(selected.eventId)) return null
    if (event.target != selected.target || event.recurring != selected.recurring) return null
    val record = agendaRecord() ?: return null
    val start = event.start ?: return null
    val end = event.finish ?: return null
    if (record.end == null) return null
    val creator = (get("creator") as? JsonObject)?.guest(session)
    val rows = get("attendant") as? JsonArray
    val guests = rows.orEmpty().mapNotNull { ((it as? JsonObject)?.get("user") as? JsonObject)?.guest(session) }.associateBy { it.name }
    val mine = rows.orEmpty().filterIsInstance<JsonObject>().filter { identity.matches(it["user"] as? JsonObject ?: return@filter false) }
    val own = mine.singleOrNull() ?: this
    val reminder = own.number("reminderBeforeStartMin")
    val recurrence = get("recurrence") as? JsonObject
    val rule = recurrence?.rule(event.first)
    val inactive = recurrence?.number("type") == 0 && listOf("count", "until", "daysOfWeek").all {
        recurrence[it] == null || recurrence[it] == JsonNull
    }
    val knownRule = get("recurrence") == JsonNull || inactive || rule != null
    val knownReminder = reminder == 0 || reminder != null && reminder in reminderChoices || own["reminderBeforeStartMin"] == JsonNull
    val participant = record.isCanceled == false && !selected.canceled && event.role != null && mine.size <= 1
    val personal = participant && knownRule
    val authorised =
        personal && selected.role != Role.Invitee && record.isDeletable == true && event.role == Role.Organizer && creator?.name == localName(session, session)
    val complete = rows?.size == guests.size && record.type in 0..8 && "description" in this && "sourceId" in this &&
        knownReminder && knownRule
    val draft = EventDraft(
        event.first.atTime(start),
        event.last.atTime(end),
        record.subject ?: return null,
        record.description,
        record.type,
        guests,
        reminder,
        rule,
        event.allDay,
    )
    return EventDetails(
        event.copy(type = event.type ?: selected.type, color = event.color ?: selected.color),
        draft,
        creator,
        record.sourceId,
        authorised && complete,
        personal,
        // Scope is optional on Get. The legacy list deletes standalone events with Single.
        EventScope.Single.takeIf {
            authorised && complete && (event.recurring || get("scope") == null || get("scope") == JsonNull || number("scope") == 0)
        },
        complete,
        knownReminder,
        completionAuthorized = !selected.canceled && !event.canceled && event.completionAllowed,
    )
}

// Create is not idempotent. Prevent transparent OkHttp replays after the body was sent.
// A definitive 401 is handled separately by CalendarRepository with a fresh body.
internal fun CreateEventDto.oneShot(): RequestBody = object : RequestBody() {
    private val bytes = Json.encodeToString(this@oneShot).encodeToByteArray()
    override fun contentType() = "application/json".toMediaType()
    override fun contentLength() = bytes.size.toLong()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) {
        sink.write(bytes)
    }
}

internal fun Envelope.checkCreatedEvents() {
    // The legacy client accepts an explicit acknowledgement without a result list.
    if (isSuccess != true) throw MalformedDashboard()
    if (data == null || data == JsonNull) return
    if (data !is JsonArray || data.isEmpty() || data.any {
            it !is JsonObject || it.text("eventId") == null || it.bucketDate() == null
        }) {
            throw MalformedDashboard()
        }
}
