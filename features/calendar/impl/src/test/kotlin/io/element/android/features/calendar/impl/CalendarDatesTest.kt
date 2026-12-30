/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.calendar.test.CalendarClock
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.time.Instant

@Config(sdk = [33])
class CalendarDatesTest : RobolectricTest() {
    @Test
    fun saturdayThroughFriday() {
        val week = LocalDate.parse("2025-01-01").week()
        assertThat(week.start.toString()).isEqualTo("2024-12-28")
        assertThat(week.endInclusive.toString()).isEqualTo("2025-01-03")
        assertThat(week.start.week()).isEqualTo(week.endInclusive.week())
    }

    @Test
    fun timeZoneAndMidnight() {
        val clock = CalendarClock(Instant.parse("2025-03-20T20:29:59Z"))
        val tehran = ZoneId.of("Asia/Tehran")
        assertThat(clock.today(tehran).dayOfMonth).isEqualTo(20)
        clock.instant = Instant.parse("2025-03-20T20:30:00Z")
        assertThat(clock.today(tehran).dayOfMonth).isEqualTo(21)
        assertThat(clock.today(ZoneId.of("UTC")).dayOfMonth).isEqualTo(20)
    }

    @Test
    fun nowruzAndLeapYear() {
        val dates = CalendarDates(Locale.UK)
        val nowruz = LocalDate.parse("2025-03-21")
        assertThat(dates.fromPersian(1403, 12, 30)).isEqualTo(nowruz.minusDays(1))
        assertThat(dates.fromPersian(1404, 1, 1)).isEqualTo(nowruz)
        assertThat(dates.header(nowruz)).contains("1 Farvardin 1404")
        assertThat(dates.header(dates.fromPersian(1402, 12, 29).plusDays(1))).contains("1 Farvardin 1403")
        assertThat(dates.day(dates.fromPersian(1404, 6, 31).plusDays(1))).isEqualTo("1")
    }

    @Test
    fun civilHijriAndPersianDigits() {
        val date = LocalDate.parse("2025-06-27")
        val dates = CalendarDates(Locale.UK)
        assertThat(dates.secondary(date)).contains("1447")
        assertThat(dates.secondary(date.minusDays(1))).contains("1446")
        val fa = CalendarDates(Locale.forLanguageTag("fa"))
        assertThat(fa.digits("12:30")).isEqualTo("۱۲:۳۰")
        assertThat(fa.header(date)).contains("۱۴۰۴")
        val start = date.week().start
        assertThat((0L..6L).joinToString("") { fa.weekday(start.plusDays(it)) }).isEqualTo("شیدسچپج")
    }

    @Test
    fun gridsAndPreferredDay() {
        val dates = CalendarDates(Locale.UK)
        assertThat(dates.month(1402, 12).length).isEqualTo(29)
        assertThat(dates.month(1403, 12).length).isEqualTo(30)
        val grid = dates.month(1404, 1).grid
        assertThat(grid.start).isEqualTo(dates.fromPersian(1403, 12, 25))
        assertThat(grid.endInclusive).isEqualTo(dates.fromPersian(1404, 2, 5))
        assertThat(grid.days()).hasSize(42)
        val anchor = dates.fromPersian(1404, 6, 31)
        val selection = CalendarSelection().apply { tab = CalendarTab.Calendar }
        selection.page(1, anchor)
        assertThat(selection.date).isEqualTo(dates.fromPersian(1404, 7, 30))
        selection.page(-1, anchor)
        assertThat(selection.date).isEqualTo(anchor)
        selection.mode = CalendarMode.Year
        val leap = dates.fromPersian(1403, 12, 30)
        selection.select(leap)
        selection.page(1, anchor)
        assertThat(selection.date).isEqualTo(dates.fromPersian(1404, 12, 29))
        selection.page(-1, anchor)
        assertThat(selection.date).isEqualTo(leap)
    }

    @Test
    fun sharedSelectionAndVisibleRanges() {
        val nowruz = LocalDate.parse("2025-03-21")
        val selection = CalendarSelection()
        selection.select(nowruz)
        selection.tab = CalendarTab.Calendar
        assertThat(selection.mode).isEqualTo(CalendarMode.Month)
        assertThat(selection.range(nowruz)?.days()).hasSize(42)
        selection.mode = CalendarMode.Year
        assertThat(selection.range(nowruz)).isNull()
        selection.mode = CalendarMode.Three
        assertThat(selection.range(nowruz)).isEqualTo(nowruz.minusDays(1)..nowruz.plusDays(1))
        selection.tab = CalendarTab.DailyDashboard
        assertThat(selection.range(nowruz)).isEqualTo(nowruz.minusDays(6)..nowruz)
        selection.tab = CalendarTab.Calendar
        assertThat(selection.mode).isEqualTo(CalendarMode.Three)
        assertThat(selection.date).isEqualTo(nowruz)
        selection.page(-1, nowruz)
        assertThat(selection.date).isEqualTo(nowruz.minusDays(3))
    }

    @Test
    fun persianRangeTitlesAcrossMonthsAndYears() {
        val dates = CalendarDates(Locale.forLanguageTag("fa"))
        val day = dates.fromPersian(1405, 10, 8)
        fun title(anchor: LocalDate): String {
            val range = anchor.minusDays(1)..anchor.plusDays(1)
            return dates.titles(anchor, CalendarMode.Three, range, "%1\$s تا %2\$s").first()
        }
        assertThat(title(day)).isEqualTo("۷ تا ۹ دی ۱۴۰۵")
        assertThat(title(dates.fromPersian(1405, 10, 1))).isEqualTo("۳۰ آذر تا ۲ دی ۱۴۰۵")
        assertThat(title(dates.fromPersian(1404, 1, 1))).isEqualTo("۳۰ اسفند ۱۴۰۳ تا ۲ فروردین ۱۴۰۴")
    }
}
