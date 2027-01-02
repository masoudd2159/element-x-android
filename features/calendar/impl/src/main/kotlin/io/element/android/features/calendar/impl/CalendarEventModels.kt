/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

internal enum class Frequency(val code: Int) { Daily(1), Weekly(2), Monthly(3), Yearly(4) }
internal enum class EventScope(val code: Int) { Single(0), Following(1), All(2) }

internal fun String.asciiDigits() = map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")

internal data class Rule(
    val frequency: Frequency,
    val interval: String = "1",
    val days: Set<DayOfWeek>,
    val count: String = "2",
    val until: LocalDate? = null,
    val followsStart: Boolean = false,
) {
    fun canonical() = copy(
        days = if (frequency == Frequency.Weekly) days else emptySet(),
        count = if (until == null) count.asciiDigits() else "",
        interval = interval.asciiDigits(),
        followsStart = false,
    )

    // Match the legacy input bounds. TMS does not publish tighter limits.
    fun error(start: LocalDate): Int? = when {
        interval.toIntOrNull() !in 1..99 -> R.string.error_calendar_interval
        frequency == Frequency.Weekly && days.isEmpty() -> R.string.error_calendar_weekdays
        until == null && count.toIntOrNull() !in 1..999 -> R.string.error_calendar_count
        until != null && until < start -> R.string.error_calendar_until
        else -> null
    }
}

internal data class Guest(val name: String, val display: String = name, val avatar: String? = null)

internal fun localName(value: String?, session: String): String? {
    val raw = value?.takeIf { it.isNotBlank() && it.none(Char::isWhitespace) } ?: return null
    val name = if (raw.startsWith('@')) {
        if (raw.substringAfter(':', "") != session.substringAfter(':') || ':' !in raw) return null
        raw.drop(1).substringBefore(':')
    } else {
        raw
    }
    return name.takeIf { it.isNotEmpty() && ':' !in it && '@' !in it }
}

internal data class EventDraft(
    val start: LocalDateTime,
    val end: LocalDateTime,
    val title: String = "",
    val description: String? = null,
    val type: Int? = null,
    val guests: Map<String, Guest> = emptyMap(),
    val reminder: Int? = null,
    val rule: Rule? = null,
    val allDay: Boolean = false,
    val manualEnd: Boolean = false,
) {
    val from get() = if (allDay) start.toLocalDate().atStartOfDay() else start
    val to get() = if (allDay) end.toLocalDate().atTime(23, 59) else end
    val valid get() = title.isNotBlank() && type in 0..8 && to > from && rule?.error(from.toLocalDate()) == null

    fun move(value: LocalDateTime): EventDraft {
        val keep = manualEnd && (if (allDay) value.toLocalDate() <= end.toLocalDate() else value < end)
        val adjusted = when {
            keep -> end
            allDay -> end.plusDays(value.toLocalDate().toEpochDay() - start.toLocalDate().toEpochDay())
            end > start -> value.plus(Duration.between(start, end))
            else -> value.plusHours(1)
        }
        val moved = if (rule?.followsStart == true) rule.copy(days = setOf(value.dayOfWeek)) else rule
        return copy(start = value, end = adjusted, rule = moved)
    }

    private fun comparable() = copy(manualEnd = false, guests = emptyMap(), rule = rule?.canonical())

    fun changed(original: EventDraft) = comparable() != original.comparable() ||
        guests.keys != original.guests.keys

    companion object {
        fun create(day: LocalDate, slot: LocalTime?, now: LocalDateTime, keepDay: Boolean = false): EventDraft {
            val start = when {
                slot != null -> day.atTime(slot)
                day != now.toLocalDate() -> day.atTime(9, 0)
                keepDay && now.toLocalTime() >= LocalTime.of(23, 30) -> day.atTime(23, 30)
                else -> now.withSecond(0).withNano(0).plusMinutes(30L - now.minute % 30)
            }
            return EventDraft(start, start.plusHours(1))
        }
    }
}

internal data class EventDetails(
    val meeting: Meeting,
    val draft: EventDraft,
    val creator: Guest?,
    val sourceId: String?,
    val manageable: Boolean,
    val personal: Boolean,
    val deleteScope: EventScope?,
    val complete: Boolean,
    val reminderKnown: Boolean = true,
    val completionAuthorized: Boolean = personal,
) {
    val allowedDeleteScopes get() = when {
        !manageable || !complete || deleteScope == null || meeting.recurring != (draft.rule != null) -> emptyList()
        meeting.recurring -> EventScope.entries
        deleteScope == EventScope.Single -> listOf(EventScope.Single)
        else -> emptyList()
    }

    fun readOnly() = copy(manageable = false, personal = false, deleteScope = null, completionAuthorized = false)
}
