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

    private fun format(date: LocalDate, pattern: String, system: String = "persian"): String {
        val format = formats.getOrPut(system to pattern) { SimpleDateFormat(pattern, base.setKeywordValue("calendar", system)) }
        val calendar = format.calendar
        calendar.clear()
        calendar[Calendar.JULIAN_DAY] = epoch + date.toEpochDay().toInt()
        calendar[Calendar.HOUR_OF_DAY] = 12
        return digits(format.format(calendar.time))
    }

    fun header(date: LocalDate) = format(date, if (persian) "EEEE، d MMMM y" else "EEEE, d MMMM y")
    fun secondary(date: LocalDate) = format(date, "d MMMM y", "gregorian") + "   /   " + format(date, "d MMMM y", "islamic-civil")
    fun day(date: LocalDate) = format(date, "d")
    fun short(date: LocalDate) = format(date, "d MMM")
    fun weekday(date: LocalDate) = format(date, "EEEE").take(if (persian) 1 else 2)
}
