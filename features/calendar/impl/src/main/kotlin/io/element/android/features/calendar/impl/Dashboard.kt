/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

internal typealias Dashboard = Map<LocalDate, Day>

internal data class Day(val holiday: Boolean, val occasions: List<String>, val events: List<Meeting>, val incomplete: Boolean = false)
internal enum class Role { Organizer, Invitee }
internal enum class Segment { Single, Starts, Continues, Ends }

internal enum class CompletionPermission { Granted, Denied, Missing, Unspecified, Invalid }

// Built once per published snapshot. A move between snapshots is not a second occurrence.
internal class OccurrenceIndex(events: Sequence<Meeting>) {
    private val first = mutableMapOf<String, CompletionTarget>()
    private val repeated = mutableSetOf<String>()
    private val conflicts = mutableSetOf<String>()

    init {
        for (event in events) {
            val target = event.target
            if (event.recurring) repeated.add(target.id)
            if (first.getOrPut(target.id) { target } != target) conflicts.add(target.id)
        }
    }

    fun ambiguous(event: Meeting): Boolean {
        val target = event.target
        val other = first[target.id] ?: return false
        return target.id in conflicts || (other != target && (event.recurring || target.id in repeated))
    }
}

internal data class CompletionTarget(val id: String, val occurrence: LocalDate, val start: LocalTime?)

internal fun completionLog(message: String) {
    if (BuildConfig.DEBUG) timber.log.Timber.tag("CalendarCompletion").d(message)
}

internal data class Meeting(
    val key: String,
    val title: String,
    val start: LocalTime?,
    val finish: LocalTime?,
    val first: LocalDate,
    val last: LocalDate,
    val type: String?,
    val color: Int?,
    val role: Role?,
    val completed: Boolean,
    val canceled: Boolean,
    val recurring: Boolean,
    val occurrence: LocalDate = first,
    val eventId: String = "",
    val participantCount: Int? = null,
    val completionKnown: Boolean = true,
    val completionReported: Boolean = true,
    val completionPermission: CompletionPermission = CompletionPermission.Granted,
) {
    val completionAllowed: Boolean get() = completionPermission == CompletionPermission.Granted
    val target = CompletionTarget(eventId.lowercase(), occurrence, start)
    val canToggle = completionKnown && completionReported && completionAllowed && !canceled && CalendarIdentity.validId(eventId)
    val allDay = start == null || (start == LocalTime.MIDNIGHT && finish?.hour == 23 && finish.minute == 59)
    val through = if (occurrence == first) last else occurrence

    // Treat a timed interval ending at midnight as half-open. Keep the actual end for display.
    val visibleEnd = if (through > occurrence && finish == LocalTime.MIDNIGHT) through.minusDays(1) else through

    fun segment(day: LocalDate): Segment = when {
        occurrence == through -> Segment.Single
        day == occurrence -> Segment.Starts
        day == through -> Segment.Ends
        else -> Segment.Continues
    }
}

internal fun Dashboard.withCompletion(target: CompletionTarget, completed: Boolean): Dashboard = mapValues { (_, day) ->
    if (day.events.none { it.target == target }) {
        day
    } else {
        day.copy(events = day.events.map { if (it.target == target) it.copy(completed = completed) else it })
    }
}

internal class BusinessFailure(val reason: String?) : Exception()
internal class MalformedDashboard : Exception()

@Serializable
internal class Envelope(
    val isSuccess: Boolean? = null,
    val data: JsonElement? = null,
    val message: String? = null,
    val errors: JsonElement? = null,
    val log: JsonElement? = null,
) {
    fun items(): List<JsonObject> {
        if (isSuccess == false) {
            val error = (errors as? JsonArray)?.firstOrNull()
            throw BusinessFailure(message?.takeIf(String::isNotBlank) ?: error.string() ?: (error as? JsonObject)?.text("message"))
        }
        if (isSuccess != true || data !is JsonArray) throw MalformedDashboard()
        return data.filterIsInstance<JsonObject>().also { if (data.isNotEmpty() && it.isEmpty()) throw MalformedDashboard() }
    }
}

private fun JsonElement?.string() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf(String::isNotEmpty)
internal fun JsonObject.text(name: String) = get(name).string()
internal fun JsonObject.number(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
private fun JsonObject.flag(name: String) = get(name) == JsonPrimitive(true)
private fun JsonObject.rows(name: String) = (get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun JsonObject.hasValue(name: String) = get(name)?.let { it != JsonNull } == true

internal fun JsonObject.date(name: String): LocalDate? {
    val raw = text(name)?.takeIf { it.length in 10..40 && it[4] == '-' } ?: return null
    return try {
        if (raw.length == 10) LocalDate.parse(raw) else LocalDate.from(DateTimeFormatter.ISO_DATE_TIME.parse(raw.replace(' ', 'T')))
    } catch (_: DateTimeParseException) {
        null
    }
}

internal fun JsonObject.bucketDate() = date("date")

private val hex = Regex("[a-fA-F0-9]{6}")
internal fun JsonObject.color(name: String) = text(name)?.removePrefix("#")?.takeIf(hex::matches)?.toInt(16)?.or(0xff000000.toInt())
internal fun JsonObject.color() = color("color") ?: color("backgroundColor")

internal fun JsonObject.needsType(): Boolean {
    val detail = get("typeDetail") as? JsonObject
    return number("type") != null && (detail?.text("title") == null || detail.color() == null)
}

internal fun List<JsonObject>.needsTypes() = any { day -> day.rows("events").any { it.needsType() } }

internal fun List<JsonObject>.dashboard(range: ClosedRange<LocalDate>, identity: CalendarIdentity, types: List<JsonObject>): Dashboard {
    if (isEmpty()) return emptyMap()
    val metadata = types.associateBy { it.number("number") }
    val buckets = mutableMapOf<LocalDate, Day>()
    val events = mutableMapOf<LocalDate, MutableMap<String, Meeting>>()
    var unknownDate = false
    for (row in this) {
        val date = row.bucketDate()
        if (date == null) {
            unknownDate = true
            continue
        }
        if (date !in range) continue
        val previous = buckets[date]
        val occasions = row.rows("occassions") + row.rows("occasions")
        val titles = occasions.mapNotNull { it.text("occasion") }
        val raw = row.rows("events")
        var invalid = listOf("events", "occassions", "occasions").any { name ->
            val value = row[name]
            row.hasValue(name) && (value !is JsonArray || value.any { it !is JsonObject })
        } || titles.size != occasions.size
        for (item in raw) {
            val event = item.meeting(date, identity, item.number("type")?.let(metadata::get))
            if (event == null || date !in event.occurrence..event.through) {
                invalid = true
                continue
            }
            val first = maxOf(range.start, event.occurrence)
            val last = minOf(range.endInclusive, event.visibleEnd)
            for (epoch in first.toEpochDay()..last.toEpochDay()) {
                events.getOrPut(LocalDate.ofEpochDay(epoch)) { linkedMapOf() }.putIfAbsent(event.key, event)
            }
        }
        buckets[date] = Day(
            holiday = previous?.holiday == true || row.flag("isHoliday") || occasions.any { it.flag("isHoliday") },
            occasions = (previous?.occasions.orEmpty() + titles).distinct(),
            events = emptyList(),
            incomplete = invalid || previous?.incomplete == true,
        )
    }
    if (buckets.isEmpty() || (events.isEmpty() && buckets.values.all { it.incomplete && it.occasions.isEmpty() && !it.holiday })) {
        throw MalformedDashboard()
    }
    val dates = if (unknownDate) {
        (range.start.toEpochDay()..range.endInclusive.toEpochDay()).map(LocalDate::ofEpochDay)
    } else {
        buckets.keys + events.keys
    }
    return dates.associateWith { date ->
        val day = buckets[date] ?: Day(false, emptyList(), emptyList(), incomplete = unknownDate)
        day.copy(events = events[date]?.values.orEmpty().sortedBy { if (it.allDay) null else it.start })
    }
}

internal fun JsonObject.meeting(bucket: LocalDate, identity: CalendarIdentity, fallback: JsonObject?): Meeting? {
    val id = text("id") ?: return null
    val title = text("subject") ?: return null
    val first = if (hasValue("date")) date("date") ?: return null else bucket
    val last = if (hasValue("end")) date("end") ?: return null else first
    val start: LocalTime?
    val end: LocalTime?
    try {
        start = if (hasValue("startTime")) LocalTime.parse(text("startTime") ?: return null) else null
        end = if (hasValue("endTime")) LocalTime.parse(text("endTime") ?: return null) else null
    } catch (_: DateTimeParseException) {
        return null
    }
    if (last < first || (start == null) != (end == null) || (first == last && start != null && end != null && end < start)) return null
    val recurrenceType = (get("recurrence") as? JsonObject)?.number("type")
    val recurring = recurrenceType in 1..4
    val creator = get("creator") as? JsonObject
    val role = identity.role(creator, rows("attendant").mapNotNull { it["user"] as? JsonObject })
    // The server normally supplies occurrence dates. If a series instead carries its original
    // interval, retain only the observed bucket. Never extrapolate a recurrence pattern.
    val occurrence = if (recurring && bucket !in first..last) bucket else first
    val detail = get("typeDetail") as? JsonObject
    return Meeting(
        "$id/$occurrence/$start",
        title,
        start,
        end,
        first,
        last,
        detail?.text("title") ?: fallback?.text("title"),
        detail?.color() ?: fallback?.color(),
        role,
        flag("isCompleted"),
        flag("isCanceled"),
        recurring,
        occurrence,
        eventId = id,
        participantCount = CalendarIdentity.participantCount(creator, get("attendant")),
        completionReported = get("isCompleted") in listOf(JsonPrimitive(true), JsonPrimitive(false)),
        // Web gates both directions on an explicit grant. Identity alone is only a display hint.
        completionPermission = when (get("isDeletable")) {
            JsonPrimitive(true) -> CompletionPermission.Granted
            JsonPrimitive(false) -> CompletionPermission.Denied
            null -> CompletionPermission.Missing
            JsonNull -> CompletionPermission.Unspecified
            else -> CompletionPermission.Invalid
        },
        completionKnown = (!hasValue("recurrence") || recurrenceType in 0..4) &&
            get("isCompleted") in listOf(JsonPrimitive(true), JsonPrimitive(false)) &&
            (!hasValue("isCanceled") || get("isCanceled") == JsonPrimitive(false)),
    )
}
