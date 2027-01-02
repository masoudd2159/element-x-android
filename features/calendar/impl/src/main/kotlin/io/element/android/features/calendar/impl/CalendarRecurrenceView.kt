/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.compoundColorsLight
import io.element.android.libraries.designsystem.components.SimpleModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Text
import java.time.LocalDate

@Composable
private fun Frequency.preset() = when (this) {
    Frequency.Daily -> stringResource(R.string.screen_calendar_every_day)
    Frequency.Weekly -> stringResource(R.string.screen_calendar_weekly)
    Frequency.Monthly -> stringResource(R.string.screen_calendar_monthly)
    Frequency.Yearly -> stringResource(R.string.screen_calendar_yearly)
}

@Composable
internal fun Rule.pattern(dates: CalendarDates, start: LocalDate): String {
    val unit = when (frequency) {
        Frequency.Daily -> R.string.screen_calendar_days
        Frequency.Weekly -> R.string.screen_calendar_weeks
        Frequency.Monthly -> R.string.screen_calendar_months
        Frequency.Yearly -> R.string.screen_calendar_years
    }
    var label = if (interval.toIntOrNull() == 1) frequency.preset() else stringResource(unit, dates.digits(interval))
    if (frequency == Frequency.Daily && interval.toIntOrNull() == 2) return stringResource(R.string.screen_calendar_alternate)
    if (frequency == Frequency.Weekly) {
        val selected = start.week().days().filter { it.dayOfWeek in days }
        var names = ""
        for ((i, date) in selected.withIndex()) {
            val name = stringResource(R.string.screen_calendar_weekday_repeat, dates.weekdayName(date))
            names = when (i) {
                0 -> name
                selected.lastIndex -> stringResource(R.string.screen_calendar_and, names, name)
                else -> stringResource(R.string.screen_calendar_join, names, name)
            }
        }
        label = stringResource(R.string.screen_calendar_join, label, names)
    }
    return label
}

@Composable
internal fun Rule.ending(dates: CalendarDates): String {
    return if (until == null) {
        stringResource(R.string.screen_calendar_occurrences, dates.digits(count))
    } else {
        stringResource(R.string.screen_calendar_until, dates.full(until))
    }
}

@Composable
internal fun Rule.summary(dates: CalendarDates, start: LocalDate): String {
    return stringResource(R.string.screen_calendar_join, pattern(dates, start), ending(dates))
}

@Composable
internal fun RepeatOptions(state: EventSession, draft: EventDraft, dates: CalendarDates) {
    val start = draft.start.toLocalDate()
    val current = draft.rule
    fun configure(rule: Rule) {
        state.custom = rule
        state.panel = Panel.Custom
    }
    SimpleModalBottomSheet(stringResource(R.string.screen_calendar_repeat), state::back) {
        if (state.selected == null) {
            Choice(stringResource(R.string.screen_calendar_none), current == null) {
                state.change(draft.copy(rule = null))
                state.back()
            }
        }
        val custom = current != null && (current.interval != "1" || current.frequency == Frequency.Weekly && current.days != setOf(start.dayOfWeek))
        for (frequency in Frequency.entries) {
            val label = if (frequency == Frequency.Weekly) {
                stringResource(R.string.screen_calendar_join, frequency.preset(), dates.weekdayName(start))
            } else {
                frequency.preset()
            }
            Choice(label, !custom && current?.frequency == frequency) {
                configure(Rule(frequency, days = setOf(start.dayOfWeek), count = current?.count ?: "2", until = current?.until, followsStart = true))
            }
        }
        Choice(
            stringResource(R.string.screen_calendar_custom),
            custom
        ) { configure(current ?: Rule(Frequency.Daily, days = setOf(start.dayOfWeek), followsStart = true)) }
    }
}

@Composable
internal fun CustomRule(state: EventSession, rule: Rule, dates: CalendarDates, draft: EventDraft, context: PickerContext) {
    val start = draft.start.toLocalDate()
    val error = rule.error(start)
    val colors = ElementTheme.colors
    EventPage(stringResource(R.string.screen_calendar_custom), state::back, {
        Commit(stringResource(R.string.screen_calendar_confirm), error == null) {
            state.change(draft.copy(rule = rule))
            state.back()
        }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.screen_calendar_every), Modifier.weight(1f))
                Input(dates.digits(rule.interval), stringResource(R.string.screen_calendar_every), Modifier.width(90.dp), number = true) {
                    state.custom = rule.copy(interval = it.asciiDigits())
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (frequency in Frequency.entries) {
                    val selected = rule.frequency == frequency
                    Box(
                        Modifier.calendarSelect(selected) { state.custom = rule.copy(frequency = frequency) }
                        .heightIn(min = 48.dp).padding(vertical = 5.dp)
                        .background(if (selected) colors.bgAccentRest else colors.textPrimary.copy(alpha = 0.06f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val unit = when (frequency) {
                            Frequency.Daily -> R.string.screen_calendar_day
                            Frequency.Weekly -> R.string.screen_calendar_week
                            Frequency.Monthly -> R.string.screen_calendar_month
                            Frequency.Yearly -> R.string.screen_calendar_year
                        }
                        Text(stringResource(unit), color = if (selected) compoundColorsLight.textOnSolidPrimary else colors.textPrimary)
                    }
                }
            }
            if (rule.frequency == Frequency.Weekly) {
                Text(stringResource(R.string.screen_calendar_weekdays))
                FlowRow {
                    for (date in start.week().days()) {
                        val day = date.dayOfWeek
                        val selected = day in rule.days
                        Box(
                            Modifier.size(48.dp).semantics { contentDescription = dates.weekdayName(date) }
                            .calendarSelect(selected) {
                                state.custom = rule.copy(followsStart = false, days = if (selected) rule.days - day else rule.days + day)
                            }.padding(5.dp).background(if (selected) colors.bgAccentRest else colors.textPrimary.copy(alpha = 0.06f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(dates.weekday(date), color = if (selected) compoundColorsLight.textOnSolidPrimary else colors.textPrimary)
                        }
                    }
                }
            }
            HorizontalDivider()
            Text(stringResource(R.string.screen_calendar_end_rule), style = ElementTheme.typography.fontBodyLgMedium)
            Choice(stringResource(R.string.screen_calendar_after), rule.until == null) { state.custom = rule.copy(until = null) }
            if (rule.until == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Input(dates.digits(rule.count), stringResource(R.string.screen_calendar_times), Modifier.width(100.dp), number = true) {
                        state.custom = rule.copy(count = it.asciiDigits())
                    }
                    Text(stringResource(R.string.screen_calendar_times))
                }
            }
            Choice(rule.until?.let { dates.header(it) } ?: stringResource(R.string.screen_calendar_on), rule.until != null) { state.panel = Panel.Until }
            if (error == null) {
                Text(rule.summary(dates, start), Modifier.fillMaxWidth().background(
                    colors.bgAccentRest.copy(alpha = 0.1f),
                    RoundedCornerShape(12.dp)
                ).padding(14.dp))
            } else {
                Problem(error)
            }
        }
    }
    if (state.panel == Panel.Until) {
        PersianPicker(rule.until ?: start, dates, context, state::back) {
            state.custom = rule.copy(until = it)
            state.back()
        }
    }
}
