/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class TimelineLayoutTest {
    private val date = LocalDate.parse("2025-03-20")
    private fun meeting(key: String, start: String, end: String) = Meeting(
        key,
        key,
        LocalTime.parse(start),
        LocalTime.parse(end),
        date,
        date,
        null,
        null,
        null,
        completed = false,
        canceled = false,
        recurring = true,
        eventId = "same-series",
    )

    @Test
    fun midnightAndShortIntervals() {
        val next = date.plusDays(1)
        val span = meeting("a", "22:30", "01:15").copy(last = next)
        assertThat(span.clip(date)).isEqualTo(TimeBlock(span, 1350f, 1440f))
        assertThat(span.clip(next)).isEqualTo(TimeBlock(span, 0f, 75f))
        assertThat(span.copy(finish = LocalTime.MIDNIGHT).clip(next)).isNull()
        assertThat(meeting("b", "00:00", "23:59").clip(date)).isNull()
        assertThat(meeting("c", "01:15", "01:15").clip(date)).isNull()
        val short = meeting("d", "01:15", "01:16")
        assertThat(short.clip(date)).isEqualTo(TimeBlock(short, 75f, 76f))
    }

    @Test
    fun chainedAndNestedOccurrencesUseGroupPeakAndStableOrder() {
        val entries = listOf(
            meeting("b", "09:00", "10:00"),
            meeting("a", "09:00", "10:00"),
            meeting("c", "09:15", "09:30"),
            meeting("d", "09:30", "10:15"),
            meeting("e", "10:00", "11:00"),
            meeting("f", "11:00", "12:00"),
        )
        val blocks = layoutDay(date, entries)
        assertThat(layoutDay(date, entries.reversed())).isEqualTo(blocks)
        assertThat(blocks.map { it.event.key }).containsExactly("a", "b", "c", "d", "e", "f").inOrder()
        assertThat(blocks.map { it.lane }).containsExactly(0, 1, 2, 2, 0, 0).inOrder()
        assertThat(blocks.map { it.lanes }).containsExactly(3, 3, 3, 3, 3, 1).inOrder()
    }

    @Test
    fun shortLanesRetainExactBoundariesThroughMidnight() {
        val events = listOf(
            meeting("one", "23:30", "23:31"),
            meeting("five", "23:31", "23:36"),
            meeting("ten", "23:35", "23:45"),
            meeting("quarter", "23:45", "00:00").copy(last = date.plusDays(1)),
        )
        val blocks = layoutDay(date, events)
        assertThat(blocks.map { it.end - it.start }).containsExactly(1f, 5f, 10f, 15f).inOrder()
        assertThat(blocks.map { it.lanes }).containsExactly(1, 2, 2, 1).inOrder()
        val scale = TimeScale(76f)
        assertThat(scale.y(blocks[0].end)).isEqualTo(scale.y(blocks[1].start))
        assertThat(blocks.all { scale.y(it.end) > scale.y(it.start) }).isTrue()
        assertThat(layoutDay(date.plusDays(1), events)).isEmpty()
    }
}
