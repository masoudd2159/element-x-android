/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.generated.compoundColorsLight
import io.element.android.libraries.designsystem.components.SimpleModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import java.time.LocalDate
import java.time.LocalDateTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateTimePicker(state: EventSession, draft: EventDraft, dates: CalendarDates, context: PickerContext) {
    val start = state.panel == Panel.StartDate || state.panel == Panel.StartTime
    val current = if (start) draft.start else draft.end
    fun apply(value: LocalDateTime) {
        state.change(if (start) draft.move(value) else draft.copy(end = value, manualEnd = true))
        state.back()
    }
    if (state.panel == Panel.StartDate || state.panel == Panel.EndDate) {
        PersianPicker(current.toLocalDate(), dates, context, state::back) { apply(it.atTime(current.toLocalTime())) }
    } else {
        val picker = rememberTimePickerState(current.hour, current.minute, is24Hour = true)
        var keyboard by remember { mutableStateOf(false) }
        SimpleModalBottomSheet(if (start) stringResource(R.string.screen_calendar_start) else stringResource(R.string.screen_calendar_end), state::back) {
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (keyboard || maxWidth < 320.dp) TimeInput(picker) else TimePicker(picker)
            }
            FlowRow {
                CalendarAction(if (keyboard) stringResource(R.string.screen_calendar_dial) else stringResource(R.string.screen_calendar_keyboard), {
                    keyboard = !keyboard
                })
                CalendarAction(stringResource(R.string.screen_calendar_cancel), state::back)
                Commit(stringResource(R.string.screen_calendar_confirm), true) { apply(current.toLocalDate().atTime(picker.hour, picker.minute)) }
            }
        }
    }
}

internal data class PickerContext(val today: LocalDate, val holidays: Set<LocalDate> = emptySet())

internal enum class PickerLevel { Days, Months, Years }

@Composable
internal fun PersianPicker(value: LocalDate, dates: CalendarDates, context: PickerContext, cancel: () -> Unit, choose: (LocalDate) -> Unit) {
    SimpleModalBottomSheet(stringResource(R.string.screen_calendar_pick_date), cancel) {
        DateGrid(value, dates, context, PickerLevel.Days, cancel, choose)
    }
}

@Composable
internal fun androidx.compose.foundation.layout.ColumnScope.DateGrid(
    value: LocalDate,
    dates: CalendarDates,
    context: PickerContext,
    initial: PickerLevel,
    cancel: () -> Unit,
    choose: (LocalDate) -> Unit,
) {
    var anchor by remember(value) { mutableStateOf(value) }
    var level by remember(value) { mutableStateOf(initial) }
    val month = dates.month(anchor)
    val colors = ElementTheme.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun move(step: Int) {
        val stride = when (level) {
            PickerLevel.Days -> 1
            PickerLevel.Months -> 12
            PickerLevel.Years -> 144
        }
        anchor = dates.shift(anchor, step * stride, 1)
    }
    Text(dates.header(value), Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = ElementTheme.typography.fontBodyLgMedium)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        EventIcon(CompoundIcons.ChevronLeft(), R.string.a11y_calendar_previous) { move(-1) }
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).calendarClick {
                level = if (level == PickerLevel.Months) PickerLevel.Years else PickerLevel.Months
            },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val label = when (level) {
                PickerLevel.Days -> dates.monthTitle(anchor)
                PickerLevel.Months -> dates.digits(month.year)
                PickerLevel.Years -> stringResource(R.string.screen_calendar_range, dates.digits(month.year - 5), dates.digits(month.year + 6))
            }
            Text(label, color = colors.textActionAccent)
            Icon(null, Modifier.size(18.dp), colors.iconAccentPrimary, imageVector = CompoundIcons.ChevronDown())
        }
        EventIcon(CompoundIcons.ChevronRight(), R.string.a11y_calendar_next) { move(1) }
    }
    if (level == PickerLevel.Days) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cell = 24.dp * LocalDensity.current.fontScale
            val width = maxOf(maxWidth, cell * 7)
            // One horizontal drag consumes the grid first. Only the excess at an edge
            // can turn the page, once, on release. Vertical movement belongs to the sheet.
            val scroll = rememberScrollState()
            val navigation = Modifier.fillMaxWidth()
                .horizontalScroll(scroll, enabled = false)
                .width(width)
                .pointerInput(rtl, anchor, width) {
                    var excess = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { excess = 0f },
                        onDragEnd = {
                            if (kotlin.math.abs(excess) >= minOf(72.dp.toPx(), size.width * 0.2f)) {
                                move(if (excess > 0) 1 else -1)
                            }
                        },
                    ) { change, amount ->
                        change.consume()
                        val forward = if (rtl) amount else -amount
                        val consumed = scroll.dispatchRawDelta(forward)
                        if (consumed != 0f || excess * forward < 0f) excess = 0f
                        excess += forward - consumed
                    }
                }
            Column(navigation) {
                Row {
                    month.first.week().days().forEach {
                        Text(
                            dates.weekday(it),
                            Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                            style = ElementTheme.typography.fontBodySmRegular,
                            color = if (it.dayOfWeek == java.time.DayOfWeek.FRIDAY) colors.textCriticalPrimary else colors.textSecondary
                        )
                    }
                }
                for (week in month.grid.days().chunked(7)) {
                    Row {
                        for (date in week) {
                            if (date !in month.first..month.last) {
                                Spacer(Modifier.weight(1f))
                                continue
                            }
                            val selected = value == date
                            val holiday = date.dayOfWeek == java.time.DayOfWeek.FRIDAY || date in context.holidays
                            val label = when {
                                selected -> compoundColorsLight.textOnSolidPrimary
                                holiday -> colors.textCriticalPrimary
                                else -> colors.textPrimary
                            }
                            Box(
                                Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = dates.header(date) }
                                    .calendarSelect(selected) { choose(date) },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    Modifier.widthIn(max = maxOf(40.dp, cell)).fillMaxWidth().aspectRatio(1f)
                                        .background(if (selected) colors.bgAccentRest else Color.Transparent, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(dates.day(date), color = label, style = ElementTheme.typography.fontBodySmRegular, maxLines = 1)
                                }
                                if (!selected && date == context.today) {
                                    Spacer(Modifier.align(Alignment.BottomCenter).size(5.dp).background(colors.bgAccentRest, CircleShape))
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = (maxWidth / (78.dp * LocalDensity.current.fontScale)).toInt().coerceIn(1, 4)
            Column {
                for (line in (1..12).chunked(columns)) {
                    Row {
                        for (index in line) {
                            val years = level == PickerLevel.Years
                            val year = if (years) month.year + index - 6 else month.year
                            val number = if (years) month.number else index
                            val first = dates.fromPersian(year, number, 1)
                            val active = first == month.first
                            Box(
                                Modifier.weight(1f).calendarSelect(active) {
                                    anchor = first
                                    level = if (years) PickerLevel.Months else PickerLevel.Days
                                }.heightIn(min = 48.dp).padding(2.dp)
                                    .background(if (active) colors.bgAccentRest else Color.Transparent, RoundedCornerShape(14.dp)).padding(4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    if (years) dates.digits(year) else dates.monthName(first),
                                    textAlign = TextAlign.Center,
                                    color = if (active) compoundColorsLight.textOnSolidPrimary else colors.textPrimary
                                )
                            }
                        }
                        repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        CalendarAction(stringResource(R.string.screen_calendar_today)) { choose(context.today) }
        CalendarAction(stringResource(R.string.screen_calendar_cancel), cancel)
    }
}
