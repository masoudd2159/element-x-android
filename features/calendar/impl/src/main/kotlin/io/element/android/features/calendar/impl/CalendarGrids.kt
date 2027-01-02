/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.compoundColorsLight
import io.element.android.libraries.designsystem.theme.components.ElementDividerDefaults
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Text
import java.time.DayOfWeek
import java.time.LocalDate
import androidx.compose.ui.semantics.Role as SemanticRole

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MonthView(state: CalendarDashboardState, dates: CalendarDates, show: (CalendarSheet) -> Unit) {
    val month = remember(dates, state.range) { dates.month(state.date) }
    val weeks = remember(month) { month.grid.days().chunked(7) }
    val colors = ElementTheme.colors
    val refresh = { if (!state.loading) state.eventSink(CalendarDashboardEvent.Refresh) }
    val partial = state.dashboard?.values?.any { it.incomplete } == true
    PullToRefreshBox(state.loading && state.dashboard != null, refresh, Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val minimum = (26.dp * LocalDensity.current.fontScale + 4.dp) * 7
            Column(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).width(maxOf(maxWidth, minimum))) {
                if (state.loading && state.dashboard == null) {
                    val label = stringResource(R.string.screen_calendar_loading)
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth().height(2.dp).semantics { contentDescription = label },
                        color = colors.bgAccentRest,
                    )
                }
                if (state.error != null || partial) {
                    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            state.reason ?: stringResource(state.error ?: R.string.error_calendar_period),
                            Modifier.weight(1f),
                            color = if (state.error != null) colors.textCriticalPrimary else colors.textWarningPrimary,
                            style = ElementTheme.typography.fontBodyXsRegular,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        CalendarAction(stringResource(R.string.action_calendar_retry), refresh)
                    }
                }
                WeekLabels(weeks.first(), dates)
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val density = LocalDensity.current
                    val style = ElementTheme.typography.fontBodyXsRegular
                    val measurer = rememberTextMeasurer()
                    val line = with(density) { measurer.measure(dates.digits(28), style, maxLines = 1).size.height.toDp() }
                    val diameter = minOf(26.dp * density.fontScale.coerceAtLeast(1f), maxWidth / 7 - 4.dp)
                    val minimum = maxOf(48.dp, diameter + line + 6.dp)
                    val dividers = ElementDividerDefaults.thickness * (weeks.size - 1)
                    val height = maxOf(maxHeight, minimum * weeks.size + dividers)
                    val space = (height - dividers) / weeks.size - diameter - line
                    // Reserve the same preview line on empty days so all dates stay aligned.
                    val gap = (space / 3).coerceIn(2.dp, 12.dp)
                    val inset = (space - gap) / 2
                    // Keep touch bounds inside the painted rectangles, including the nested preview.
                    val configuration = LocalViewConfiguration.current
                    val bounded = remember(configuration) {
                        object : ViewConfiguration by configuration {
                            override val minimumTouchTargetSize = DpSize.Zero
                        }
                    }
                    key(month) {
                        CompositionLocalProvider(LocalViewConfiguration provides bounded) {
                            // The scroll range is zero unless the minimum legible rows exceed the viewport.
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).height(height)) {
                                weeks.forEachIndexed { index, week ->
                                    if (index > 0) HorizontalDivider()
                                    Row(Modifier.weight(1f).fillMaxWidth()) {
                                        week.forEach { date ->
                                            key(date) {
                                                MonthCell(
                                                    Modifier.weight(1f).fillMaxHeight(),
                                                    date,
                                                    date in month.first..month.last,
                                                    state,
                                                    dates,
                                                    diameter,
                                                    inset,
                                                    gap,
                                                    show,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekLabels(week: List<LocalDate>, dates: CalendarDates) {
    Row(Modifier.padding(vertical = 3.dp)) {
        week.forEach { date ->
            Text(
                dates.weekday(date),
                Modifier.weight(1f),
                textAlign = TextAlign.Center,
                color = if (date.dayOfWeek == DayOfWeek.FRIDAY) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textSecondary,
                style = ElementTheme.typography.fontBodyXsRegular,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun DayNumber(date: LocalDate, state: CalendarDashboardState, dates: CalendarDates, mini: Boolean = false, monthly: Boolean = false) {
    val selected = date == state.date
    val colors = ElementTheme.colors
    val critical = date.dayOfWeek == DayOfWeek.FRIDAY || date in state.holidays || state.dashboard?.get(date)?.holiday == true
    val diameter = (if (mini) 18.dp else 26.dp) * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Box(Modifier.height(diameter).fillMaxWidth(), Alignment.Center) {
        Box(Modifier.size(diameter).background(if (selected) colors.bgAccentRest else Color.Transparent, CircleShape), Alignment.Center) {
            val style = when {
                mini -> ElementTheme.typography.fontBodyXsRegular
                monthly -> ElementTheme.typography.fontBodyMdMedium
                else -> ElementTheme.typography.fontBodySmMedium
            }
            Text(
                dates.day(date),
                color = when {
                    selected -> compoundColorsLight.textOnSolidPrimary
                    critical -> colors.textCriticalPrimary
                    else -> colors.textPrimary
                },
                style = style,
                maxLines = 1,
            )
        }
        if (date == state.today && !selected) {
            Spacer(Modifier.align(Alignment.BottomCenter).size(if (mini) 3.dp else 4.dp).background(colors.bgAccentRest, CircleShape))
        }
    }
}

@Composable
internal fun dateLabel(date: LocalDate, state: CalendarDashboardState, dates: CalendarDates): String {
    val day = state.dashboard?.get(date)
    return listOfNotNull(
        dates.header(date),
        if (state.today == date) stringResource(R.string.screen_calendar_today) else null,
        if (day?.holiday == true) stringResource(R.string.screen_calendar_holiday) else null,
        day?.occasions?.joinToString(),
        if (day?.incomplete == true) stringResource(R.string.error_calendar_partial) else null,
        if (state.dashboard != null) stringResource(R.string.screen_calendar_count, dates.digits(day?.events.orEmpty().size)) else null,
    ).joinToString()
}

@Composable
private fun Modifier.monthTarget(
    openDashboard: () -> Unit,
    action: String? = null,
    onClick: () -> Unit,
) = calendarFocus().combinedClickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = null,
    role = if (action != null) SemanticRole.Button else null,
    onClickLabel = action,
    onLongClickLabel = stringResource(R.string.screen_calendar_overview),
    onLongClick = openDashboard,
    onClick = onClick,
)

@Composable
private fun MonthCell(
    modifier: Modifier,
    date: LocalDate,
    current: Boolean,
    state: CalendarDashboardState,
    dates: CalendarDates,
    diameter: Dp,
    inset: Dp,
    gap: Dp,
    show: (CalendarSheet) -> Unit,
) {
    val day = state.dashboard?.get(date)
    val events = day?.events.orEmpty()
    val colors = ElementTheme.colors
    val label = dateLabel(date, state, dates)
    val select = { state.eventSink(CalendarDashboardEvent.Select(date)) }
    val openDashboard = {
        select()
        state.eventSink(CalendarDashboardEvent.Tab(CalendarTab.DailyDashboard))
    }
    Column(
        modifier.clipToBounds().alpha(if (current) 1f else 0.55f)
            .semantics {
                contentDescription = label
                selected = date == state.date
            }
            .monthTarget(openDashboard, onClick = select)
            .padding(start = 2.dp, end = 2.dp, top = inset, bottom = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(diameter)) { DayNumber(date, state, dates, monthly = true) }
            if (!day?.occasions.isNullOrEmpty()) {
                Spacer(Modifier.align(Alignment.CenterEnd).size(5.dp).background(colors.iconWarningPrimary, RoundedCornerShape(1.dp)))
            }
        }
        val event = events.firstOrNull()
        val style = ElementTheme.typography.fontBodyXsRegular
        Spacer(Modifier.height(gap))
        if (event == null) {
            if (day?.incomplete == true) Text("!", color = colors.textWarningPrimary, style = style)
        } else {
            val color = event.color?.let { Color(it) } ?: colors.bgAccentRest
            val text = if (events.size == 1) event.title else dates.digits(events.size)
            val action = if (events.size == 1) event.title else stringResource(R.string.a11y_calendar_agenda, dates.header(date))
            Text(
                text,
                Modifier.fillMaxWidth().background(color.copy(alpha = 0.18f), RoundedCornerShape(4.dp))
                    .monthTarget(openDashboard, action) {
                        if (events.size == 1) show(CalendarSheet.Summary(date, event.key)) else show(CalendarSheet.Agenda(date))
                    }.padding(horizontal = 2.dp),
                style = style,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun YearView(state: CalendarDashboardState, dates: CalendarDates) {
    val selected = remember(dates, state.date) { dates.month(state.date) }
    val months = remember(dates, selected.year) { (1..12).map { dates.month(selected.year, it) } }
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val colors = ElementTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = (maxWidth / (18.dp * 7 * scale + 10.dp)).toInt().coerceIn(1, 3)
        val rows = months.chunked(columns)
        val initialFocus = remember { state.focus }
        key(selected.year, columns) {
            val target = (selected.number - 1) / columns
            val list = rememberLazyListState(initialFirstVisibleItemIndex = target)
            val selectedCell = remember { BringIntoViewRequester() }
            LaunchedEffect(state.focus) {
                if (state.focus != initialFocus) {
                    list.animateScrollToItem(target)
                    // The month can be taller than the viewport in landscape or at large font scales.
                    selectedCell.bringIntoView()
                }
            }
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(bottom = 80.dp),
            ) {
                items(rows, key = { it.first().number }) { row ->
                    Row {
                        row.forEach { month ->
                            val active = month == selected
                            val name = dates.monthName(month.first)
                            val label = listOfNotNull(
                                name,
                                if (active) dates.header(state.date) else null,
                                if (state.today in month.first..month.last) stringResource(R.string.screen_calendar_today) else null,
                            ).joinToString()
                            Column(
                                Modifier.weight(1f).padding(3.dp)
                                    .background(if (active) colors.bgAccentRest.copy(alpha = 0.09f) else Color.Transparent, RoundedCornerShape(12.dp))
                                    .calendarSelect(active) { state.eventSink(CalendarDashboardEvent.Month(month)) }
                                    .clearAndSetSemantics { contentDescription = label }.padding(vertical = 6.dp, horizontal = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                val color = if (active) colors.textActionAccent else colors.textPrimary
                                Text(name, color = color, style = ElementTheme.typography.fontBodySmMedium)
                                val weeks = remember(month) { month.grid.days().chunked(7) }
                                WeekLabels(weeks.first(), dates)
                                weeks.forEach { week ->
                                    Row {
                                        week.forEach { date ->
                                            val cell = if (date == state.date) Modifier.bringIntoViewRequester(selectedCell) else Modifier
                                            Box(Modifier.weight(1f).then(cell)) {
                                                if (date in month.first..month.last) DayNumber(date, state, dates, mini = true)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
