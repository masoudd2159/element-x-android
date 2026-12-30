/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate

internal const val PAGE_SIZE = 25

// Consecutive signed pages around the server's pivot: ... -2, -1 | 0, 1 ...
internal fun pageOffset(page: Int) = Math.multiplyExact(if (page < 0) page.inv() else page, PAGE_SIZE)

internal data class AgendaQuery(val term: String? = null, val type: Int? = null, val completed: Boolean? = null) {
    val filtered get() = type != null || completed != null
    val active get() = filtered || term != null
}

internal data class AgendaType(val number: Int, val title: String, val color: Int?, val background: Int?)

internal fun JsonObject.eventType(): AgendaType? {
    val number = number("number") ?: return null
    val title = text("title") ?: return null
    return AgendaType(number, title, color("color"), color("backgroundColor"))
}

internal data class AgendaPage(val meetings: List<Meeting>, val rawSize: Int, val partial: Boolean = false) {
    val last get() = rawSize < PAGE_SIZE
}

// Keep the original JSON tree until each row is mapped. Unlike decoding a typed list
// in one pass this preserves nullable elements and unknown/unused nested fields and
// isolates mismatched types to one record. Never retain raw user profiles in the cache.
internal fun Envelope.agendaRows(): JsonArray {
    if (isSuccess == false) throw BusinessFailure(message)
    if (isSuccess != true) throw MalformedDashboard()
    return data as? JsonArray ?: throw MalformedDashboard()
}

internal fun JsonArray.toPage(identity: CalendarIdentity, types: List<JsonObject>): AgendaPage {
    val metadata = types.associateBy { it.number("number") }
    var partial = false
    val events = mapNotNull { element ->
        val row = element as? JsonObject
        val event = row?.agendaMeeting(identity, metadata)
        if (event == null || event.visibleEnd.toEpochDay() - event.occurrence.toEpochDay() > 366) partial = true
        event
    }
    if (isNotEmpty() && events.isEmpty()) throw MalformedDashboard()
    return AgendaPage(events.distinctBy { it.key }, size, partial)
}

internal data class AgendaRow(val date: LocalDate, val meeting: Meeting, val page: Int) {
    val key = "event/$date/${meeting.key}"
}

internal data class AgendaDay(val date: LocalDate, val events: List<AgendaRow>, val incomplete: Boolean) {
    val key = "day/$date"
}

internal data class AgendaContent(
    val days: List<AgendaDay> = emptyList(),
    val indices: Map<String, Int> = emptyMap(),
    val dates: List<LocalDate> = emptyList(),
    val occurrenceIndices: List<Int> = emptyList(),
    val pages: Map<String, Int> = emptyMap(),
) {
    // Indices here exclude the leading LazyColumn pagination indicator.
    fun approaching(edge: Edge, visibleIndex: Int): Boolean {
        val sources = occurrenceIndices
        if (sources.size <= 3) return true
        return when (edge) {
            Edge.Past -> visibleIndex <= sources[3]
            Edge.Future -> visibleIndex >= sources[sources.size - 4]
        }
    }

    fun near(date: LocalDate): Int {
        val day = days.minByOrNull { kotlin.math.abs(it.date.toEpochDay() - date.toEpochDay()) }
        return day?.let { indices[it.key] } ?: 0
    }
}

internal fun groupAgenda(pages: Map<Int, AgendaPage>, query: AgendaQuery, today: LocalDate): AgendaContent {
    val seen = hashSetOf<String>()
    val groups = sortedMapOf<LocalDate, MutableList<AgendaRow>>()
    for ((page, data) in pages.toSortedMap(compareBy { pageOffset(it) + if (it < 0) 1 else 0 })) {
        for (event in data.meetings) {
            if (!seen.add(event.key)) continue
            val length = event.visibleEnd.toEpochDay() - event.occurrence.toEpochDay()
            // Keep the original interval available in details even for an implausibly long span.
            for (n in 0L..(if (length > 366) 0L else length)) {
                val date = event.occurrence.plusDays(n)
                groups.getOrPut(date) { mutableListOf() }.add(AgendaRow(date, event, page))
            }
        }
    }
    val partial = pages.values.any { it.partial }
    if (!partial && !query.active && groups.isNotEmpty() && -1 in pages && 0 in pages && today !in groups) {
        groups[today] = mutableListOf()
    }
    // A continuation is display-only. It says nothing about the next source page.
    val occurrences = groups.filterValues { rows -> rows.any { it.date == it.meeting.occurrence } }.keys
    val earliest = occurrences.firstOrNull()
    val latest = occurrences.lastOrNull()
    val pastOpen = pages.keys.minOrNull()?.let { it >= 0 || !pages.getValue(it).last } == true
    val futureOpen = pages.keys.maxOrNull()?.let { it < 0 || !pages.getValue(it).last } == true
    val indices = mutableMapOf<String, Int>()
    val dates = mutableListOf<LocalDate>()
    val events = mutableListOf<Int>()
    val sources = mutableMapOf<String, Int>()
    val days = groups.map { (date, rows) ->
        rows.sortWith(compareBy(
            { !it.meeting.allDay && it.meeting.segment(date) != Segment.Continues },
            { if (date == it.meeting.occurrence) it.meeting.start else null },
            { it.key },
        ))
        val incomplete = partial || (pastOpen && earliest != null && date <= earliest) ||
            (futureOpen && latest != null && date >= latest)
        val day = AgendaDay(date, rows, incomplete)
        indices[day.key] = dates.size
        dates.add(date)
        if (rows.isEmpty()) dates.add(date)
        for (row in rows) {
            indices[row.key] = dates.size
            if (row.date == row.meeting.occurrence) events.add(dates.size)
            dates.add(date)
            sources[row.key] = row.page
        }
        day
    }
    return AgendaContent(days, indices, dates, events, sources)
}
