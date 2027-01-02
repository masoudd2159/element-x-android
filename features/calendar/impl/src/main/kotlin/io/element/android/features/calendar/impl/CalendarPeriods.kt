/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate
import java.util.Locale

internal enum class CalendarTab { DailyDashboard, Calendar, Events }

internal enum class CalendarMode(val label: Int, val description: Int, val days: Int) {
    Day(R.string.screen_calendar_day, R.string.screen_calendar_day_hint, 1),
    Three(R.string.screen_calendar_three, R.string.screen_calendar_three_hint, 3),
    Week(R.string.screen_calendar_week, R.string.screen_calendar_week_hint, 7),
    Month(R.string.screen_calendar_month, R.string.screen_calendar_month_hint, 0),
    Year(R.string.screen_calendar_year, R.string.screen_calendar_year_hint, 0),
}

internal class CalendarSelection {
    private val dates by lazy { CalendarDates(Locale.UK) }
    var date by mutableStateOf<LocalDate?>(null)
    var tab by mutableStateOf(CalendarTab.DailyDashboard)
    val agenda = AgendaSelection()
    val events = EventSession()
    var mode by mutableStateOf(CalendarMode.Month)
    var focus by mutableIntStateOf(0)
    val scroll = TimelinePosition()
    private var preferred: Int? = null

    fun range(anchor: LocalDate): ClosedRange<LocalDate>? = when (tab) {
        CalendarTab.Events -> null
        CalendarTab.DailyDashboard -> anchor.week()
        CalendarTab.Calendar -> calendarRange(anchor)
    }

    private fun calendarRange(anchor: LocalDate): ClosedRange<LocalDate>? = when (mode) {
        CalendarMode.Day -> anchor..anchor
        CalendarMode.Three -> anchor.minusDays(1)..anchor.plusDays(1)
        CalendarMode.Week -> anchor.week()
        CalendarMode.Month -> dates.month(anchor).grid
        CalendarMode.Year -> null
    }

    fun select(value: LocalDate?) {
        date = value
        preferred = null
    }

    fun page(delta: Int, today: LocalDate) {
        val anchor = date ?: today
        if (mode.days > 0) {
            select(anchor.plusDays(delta * mode.days.toLong()))
        } else {
            val day = preferred ?: dates.month(anchor).numberOf(anchor)
            preferred = day
            date = dates.shift(anchor, if (mode == CalendarMode.Year) 12 * delta else delta, day)
        }
    }

    fun openMonth(target: PersianMonth, today: LocalDate) {
        val anchor = date ?: today
        val day = dates.month(anchor).numberOf(anchor)
        select(target.at(day).takeUnless { date == null && it == today })
        mode = CalendarMode.Month
    }
}

// Retain only the last viewport per scale in this session, in civil minutes rather than pixels.
internal class TimelinePosition {
    private var requested: Pair<LocalDate, Float>? = null

    fun request(date: LocalDate, minute: Float) {
        requested = date to minute
    }

    fun consume(date: LocalDate): Float? {
        val target = requested
        requested = null
        return target?.takeIf { it.first == date }?.second
    }

    private val positions = mutableMapOf<CalendarMode, Pair<LocalDate, Float>>()
    fun save(mode: CalendarMode, date: LocalDate, minute: Float) {
        positions[mode] = date to minute
    }

    fun read(mode: CalendarMode, date: LocalDate) = positions[mode]?.takeIf { it.first == date }?.second
    fun clear() = positions.clear()
}
