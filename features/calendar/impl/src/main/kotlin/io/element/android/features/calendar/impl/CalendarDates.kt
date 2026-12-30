/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import android.icu.text.SimpleDateFormat
import android.icu.util.Calendar
import android.icu.util.ULocale
import io.element.android.libraries.designsystem.utils.toPersianDigits
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.time.Clock

internal fun Clock.today(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    java.time.Instant.ofEpochMilli(now().toEpochMilliseconds()).atZone(zone).toLocalDate()

internal fun LocalDate.week(): ClosedRange<LocalDate> {
    val saturday = with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY))
    return saturday..saturday.plusDays(6)
}

// Confined to a single composition. ICU uses Julian days to transfer civil dates without a time-zone conversion.
internal class CalendarDates(locale: Locale) {
    private val persian = locale.language == "fa"
    private val base = ULocale.forLocale(locale)
    private val formats = mutableMapOf<Pair<String, String>, SimpleDateFormat>()
    private val jalali = Calendar.getInstance(base.setKeywordValue("calendar", "persian"))
    private val epoch = 2440588

    fun digits(value: Any) = if (persian) value.toString().toPersianDigits() else value.toString()

    fun fromPersian(year: Int, month: Int, day: Int): LocalDate {
        jalali.clear()
        jalali.isLenient = false
        jalali.set(year, month - 1, day, 12, 0)
        return LocalDate.ofEpochDay((jalali[Calendar.JULIAN_DAY] - epoch).toLong())
    }

    fun month(date: LocalDate): PersianMonth {
        jalali.clear()
        jalali[Calendar.JULIAN_DAY] = epoch + date.toEpochDay().toInt()
        val year = jalali[Calendar.YEAR]
        val number = jalali[Calendar.MONTH] + 1
        return month(year, number)
    }

    fun month(year: Int, number: Int): PersianMonth {
        val first = fromPersian(year, number, 1)
        val next = if (number == 12) fromPersian(year + 1, 1, 1) else fromPersian(year, number + 1, 1)
        return PersianMonth(year, number, first, next.minusDays(1))
    }

    fun shift(date: LocalDate, months: Int, preferred: Int): LocalDate {
        val current = month(date)
        val offset = current.number - 1 + months
        return month(current.year + Math.floorDiv(offset, 12), Math.floorMod(offset, 12) + 1).at(preferred)
    }

    fun monthTitle(date: LocalDate) = format(date, "MMMM y")
    fun monthName(date: LocalDate) = format(date, "MMMM")
    fun year(date: LocalDate) = format(date, "y")
    fun full(date: LocalDate) = format(date, "d MMMM y")

    fun titles(date: LocalDate, mode: CalendarMode, range: ClosedRange<LocalDate>?, rangeFormat: String): List<String> {
        return when (mode) {
            CalendarMode.Year -> listOf(year(date))
            CalendarMode.Month -> listOf(monthTitle(date), format(date, "M/y"))
            CalendarMode.Day -> listOf(full(date), format(date, "d/M/y"), short(date))
            else -> {
                val first = checkNotNull(range).start
                val last = range.endInclusive
                val crossYear = year(first) != year(last)
                val sameMonth = monthTitle(first) == monthTitle(last)
                val start = when {
                    crossYear -> full(first)
                    sameMonth -> day(first)
                    else -> short(first)
                }
                val pattern = if (crossYear) "d/M/yy" else "d/M"
                listOf(
                    rangeFormat.format(start, full(last)),
                    if (crossYear) "${short(first)}–${short(last)}" else rangeFormat.format(start, short(last)),
                    if (sameMonth) "${day(first)}–${short(last)}" else "${format(first, pattern)}–${format(last, pattern)}",
                    "${format(first, "d/M")}–${format(last, "d/M")}",
                    "${day(first)}–${day(last)}",
                )
            }
        }
    }

    private fun format(date: LocalDate, pattern: String, system: String = "persian"): String {
        val format = formats.getOrPut(system to pattern) { SimpleDateFormat(pattern, base.setKeywordValue("calendar", system)) }
        val calendar = format.calendar
        calendar.clear()
        calendar[Calendar.JULIAN_DAY] = epoch + date.toEpochDay().toInt()
        calendar[Calendar.HOUR_OF_DAY] = 12
        return digits(format.format(calendar.time))
    }

    fun shortHeader(date: LocalDate) = format(date, if (persian) "EEEE، d MMMM" else "EEEE, d MMMM")
    fun header(date: LocalDate) = format(date, if (persian) "EEEE، d MMMM y" else "EEEE, d MMMM y")
    fun hijri(date: LocalDate) = format(date, "d MMMM y", "islamic-civil")
    fun gregorian(date: LocalDate) = format(date, "d MMMM y", "gregorian")
    fun secondary(date: LocalDate) = gregorian(date) + "   /   " + hijri(date)
    fun day(date: LocalDate) = format(date, "d")
    fun short(date: LocalDate) = format(date, "d MMM")
    fun weekdayName(date: LocalDate) = format(date, "EEEE")
    fun weekday(date: LocalDate) = weekdayName(date).take(if (persian) 1 else 2)
}

internal data class PersianMonth(val year: Int, val number: Int, val first: LocalDate, val last: LocalDate) {
    val grid = first.week().start..last.week().endInclusive
    val length = (last.toEpochDay() - first.toEpochDay()).toInt() + 1
    fun at(day: Int): LocalDate = first.plusDays(day.coerceIn(1, length) - 1L)
    fun numberOf(date: LocalDate) = (date.toEpochDay() - first.toEpochDay()).toInt() + 1
}

internal fun ClosedRange<LocalDate>.days() = (start.toEpochDay()..endInclusive.toEpochDay()).map(LocalDate::ofEpochDay)
