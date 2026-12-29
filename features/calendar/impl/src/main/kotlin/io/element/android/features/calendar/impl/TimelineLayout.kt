/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

internal data class TimeBlock(val event: Meeting, val start: Float, val end: Float, val lane: Int = 0, val lanes: Int = 1)

internal fun LocalTime.minutes() = (toNanoOfDay() / 60_000_000_000.0).toFloat()

internal fun Meeting.clip(date: LocalDate): TimeBlock? {
    if (allDay || start == null || finish == null || date !in occurrence..visibleEnd) return null
    val from = if (date == occurrence) start.minutes() else 0f
    val to = if (date == through) finish.minutes() else 1440f
    return if (to > from) TimeBlock(this, from, to) else null
}

internal fun layoutDay(date: LocalDate, events: List<Meeting>): List<TimeBlock> {
    val sorted = events.mapNotNull { it.clip(date) }.sortedWith(compareBy({ it.start }, { it.end }, { it.event.key }))
    val result = mutableListOf<TimeBlock>()
    val ends = mutableListOf<Float>()
    var group = 0
    var until = 0f
    fun finishGroup() {
        for (index in group until result.size) result[index] = result[index].copy(lanes = ends.size)
        group = result.size
        ends.clear()
    }
    for (block in sorted) {
        if (block.start >= until) finishGroup()
        val lane = ends.indexOfFirst { it <= block.start }
        if (lane == -1) ends.add(block.end) else ends[lane] = block.end
        result.add(block.copy(lane = if (lane == -1) ends.lastIndex else lane))
        until = maxOf(until, block.end)
    }
    finishGroup()
    return result
}

internal class TimeScale(val hourPixels: Float) {
    fun y(minutes: Float) = (minutes * hourPixels / 60f).roundToInt()
    fun minute(pixels: Int) = pixels * 60f / hourPixels
    fun edge(width: Int, lane: Int, lanes: Int) = (width * lane.toFloat() / lanes).roundToInt()
}
