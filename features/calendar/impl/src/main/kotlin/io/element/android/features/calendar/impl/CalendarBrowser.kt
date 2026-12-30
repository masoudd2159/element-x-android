/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import java.time.LocalDate

@Composable
internal fun CalendarTabs(state: CalendarDashboardState, compact: Boolean) {
    val colors = ElementTheme.colors
    Row {
        listOf(R.string.screen_calendar_overview, R.string.screen_calendar_calendar, R.string.screen_calendar_events).forEachIndexed { index, id ->
            val tab = CalendarTab.entries[index]
            val active = state.tab == tab
            Column(
                Modifier.weight(1f).calendarSelect(
                    selected = active,
                    role = androidx.compose.ui.semantics.Role.Tab,
                ) { state.eventSink(CalendarDashboardEvent.Tab(tab)) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(id),
                    Modifier.padding(vertical = if (compact) 4.dp else 12.dp),
                    color = if (active) colors.textActionAccent else colors.textSecondary,
                    textAlign = TextAlign.Center,
                    style = ElementTheme.typography.fontBodySmMedium,
                )
                if (active) Spacer(Modifier.size(68.dp, 3.dp).background(colors.bgAccentRest, CircleShape))
            }
        }
    }
    HorizontalDivider()
}

internal sealed interface CalendarSheet {
    data object Modes : CalendarSheet
    data class Agenda(val date: LocalDate) : CalendarSheet
    data class Summary(val date: LocalDate, val key: String) : CalendarSheet
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarBrowser(state: CalendarDashboardState, dates: CalendarDates) {
    val mode = checkNotNull(state.mode)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var sheet by remember(mode, state.date) { mutableStateOf<CalendarSheet?>(null) }
    val sink by rememberUpdatedState(state.eventSink)
    Column(
        Modifier.fillMaxSize().pointerInput(rtl, mode) {
            var drag = 0f
            detectHorizontalDragGestures(
                onDragStart = { drag = 0f },
                onDragEnd = {
                    if (kotlin.math.abs(drag) >= minOf(72.dp.toPx(), size.width * 0.2f)) {
                        sink(CalendarDashboardEvent.Page(if ((drag > 0) == rtl) 1 else -1))
                    }
                },
            ) { change, amount ->
                change.consume()
                drag += amount
            }
        },
    ) {
        CalendarToolbar(state, dates, mode) { sheet = CalendarSheet.Modes }
        when (mode) {
            CalendarMode.Month -> MonthView(state, dates) { sheet = it }
            CalendarMode.Year -> YearView(state, dates)
            else -> Timeline(state, dates, mode) { sheet = it }
        }
    }
    if (sheet == null) return
    val live by rememberUpdatedState(state)
    ModalBottomSheet(
        onDismissRequest = { sheet = null },
        scrollable = false,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        containerColor = ElementTheme.colors.bgCanvasDefault,
    ) {
        when (val current = sheet) {
            null -> Unit
            CalendarSheet.Modes -> ModePicker(mode) {
                sheet = null
                sink(CalendarDashboardEvent.Mode(it))
            }
            is CalendarSheet.Agenda -> AgendaSheet(live, dates, current.date) { sheet = it }
            is CalendarSheet.Summary -> {
                val event = live.dashboard?.get(current.date)?.events?.find { it.key == current.key }
                if (event == null) {
                    LaunchedEffect(current) { sheet = null }
                } else {
                    EventSummary(event, dates) {
                        sheet = null
                        sink(CalendarDashboardEvent.OpenDay(current.date))
                    }
                }
            }
        }
    }
}

@Composable
internal fun CalendarToolbar(state: CalendarDashboardState, dates: CalendarDates, mode: CalendarMode, choose: () -> Unit) {
    val colors = ElementTheme.colors
    val style = ElementTheme.typography.fontBodySmMedium
    val density = LocalDensity.current
    val measure = rememberTextMeasurer()
    val today = stringResource(R.string.screen_calendar_today)
    val label = stringResource(mode.label)
    val rangeFormat = stringResource(R.string.screen_calendar_range)
    val titles = remember(state.date, mode, dates, rangeFormat) {
        dates.titles(state.date, mode, state.range, rangeFormat)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        fun width(text: String) = with(density) { measure.measure(text, style, maxLines = 1, softWrap = false).size.width.toDp() }
        val action = minOf(40.dp, maxWidth / 8)
        val available = maxWidth - action * 2
        val selectorText = width(label) + 32.dp
        val iconMode = selectorText > available - action - 84.dp
        val selector = if (iconMode) 52.dp else selectorText
        val todayText = maxOf(48.dp, width(today) + 16.dp)
        val iconToday = available - selector - todayText < minOf(width(titles.first()), 124.dp)
        val remaining = available - selector - (if (iconToday) action else todayText)
        val title = titles.firstOrNull { width(it) <= remaining } ?: titles.last()
        @Composable
        fun Arrow(delta: Int) {
            Icon(
                stringResource(if (delta < 0) R.string.a11y_calendar_previous else R.string.a11y_calendar_next),
                Modifier.width(action).height(48.dp).calendarClick { state.eventSink(CalendarDashboardEvent.Page(delta)) }.padding(9.dp),
                colors.iconPrimary,
                imageVector = if (delta < 0) CompoundIcons.ChevronLeft() else CompoundIcons.ChevronRight(),
            )
        }
        Row(
            Modifier.fillMaxWidth().height(maxOf(48.dp, with(density) { style.lineHeight.toDp() } + 16.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Arrow(-1)
            Text(
                title,
                Modifier.weight(1f).semantics { contentDescription = titles.first() },
                textAlign = TextAlign.Center,
                style = style,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Arrow(1)
            Box(
                Modifier.width(if (iconToday) action else todayText).height(48.dp).calendarClick { state.eventSink(CalendarDashboardEvent.Today) },
                Alignment.Center,
            ) {
                if (iconToday) {
                    Icon(today, Modifier.size(20.dp), colors.textActionAccent, imageVector = CompoundIcons.Calendar())
                } else {
                    Text(today, color = colors.textActionAccent, style = style, maxLines = 1)
                }
            }
            Row(
                Modifier.width(selector).background(colors.bgAccentRest.copy(alpha = 0.1f), RoundedCornerShape(12.dp))
                    .calendarClick(onClick = choose).padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (iconMode) {
                    Icon(label, Modifier.size(20.dp), colors.textActionAccent, imageVector = mode.icon())
                } else {
                    Text(label, color = colors.textActionAccent, style = style, maxLines = 1)
                }
                Icon(null, Modifier.size(16.dp), colors.iconSecondary, imageVector = CompoundIcons.ChevronDown())
            }
        }
    }
    HorizontalDivider()
}

@Composable
private fun CalendarMode.icon() = when (this) {
    CalendarMode.Day -> CompoundIcons.Time()
    CalendarMode.Three -> CompoundIcons.ListView()
    CalendarMode.Week -> CompoundIcons.DragGrid()
    CalendarMode.Month -> CompoundIcons.Calendar()
    CalendarMode.Year -> CompoundIcons.Grid()
}

@Composable
private fun ModePicker(active: CalendarMode, choose: (CalendarMode) -> Unit) {
    val colors = ElementTheme.colors
    val fonts = ElementTheme.typography
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.screen_calendar_mode), Modifier.padding(12.dp), style = fonts.fontHeadingSmMedium)
        CalendarMode.entries.forEach { mode ->
            val selected = active == mode
            val icon = mode.icon()
            Row(
                Modifier.fillMaxWidth().background(if (selected) colors.bgAccentRest.copy(alpha = 0.1f) else Color.Transparent, RoundedCornerShape(14.dp))
                    .calendarSelect(selected) { choose(mode) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(null, Modifier.size(22.dp), colors.iconSecondary, imageVector = icon)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(mode.label), style = fonts.fontBodyMdMedium)
                    Text(stringResource(mode.description), color = colors.textSecondary, style = fonts.fontBodySmRegular)
                }
                if (selected) Icon(null, Modifier.size(22.dp), colors.textActionAccent, imageVector = CompoundIcons.Check())
            }
        }
    }
}

@Composable
private fun AgendaSheet(state: CalendarDashboardState, dates: CalendarDates, date: LocalDate, show: (CalendarSheet?) -> Unit) {
    val day = state.dashboard?.get(date)
    val events = day?.events.orEmpty()
    val maxParticipants = events.maxOfOrNull { it.participantCount ?: 0 } ?: 0
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(dates.header(date), style = ElementTheme.typography.fontHeadingSmMedium)
                CalendarAction(stringResource(R.string.screen_calendar_day), {
                    show(null)
                    state.eventSink(CalendarDashboardEvent.OpenDay(date))
                })
                if (day != null) OccasionDetails(day)
                if (day?.incomplete == true) Text(stringResource(R.string.error_calendar_partial))
                if (state.dashboard != null && events.isEmpty() && day?.incomplete != true) Text(stringResource(R.string.screen_calendar_empty))
                if (state.dashboard == null) Text(stringResource(state.error ?: R.string.screen_calendar_loading))
            }
        }
        items(events, key = { it.key }) { event ->
            MeetingRow(event, date, dates, maxParticipants, event.eventId in state.pending, event.eventId in state.failed, {
                show(CalendarSheet.Summary(date, it.key))
            }) { state.eventSink(CalendarDashboardEvent.Toggle(event)) }
        }
    }
}

@Composable
internal fun EventSummary(event: Meeting, dates: CalendarDates, open: () -> Unit) {
    val fonts = ElementTheme.typography
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Spacer(Modifier.size(44.dp, 4.dp).background(event.color?.let { Color(it) } ?: ElementTheme.colors.bgAccentRest, CircleShape))
        Text(event.title, style = fonts.fontHeadingSmMedium)
        val first = dates.full(event.occurrence)
        val last = dates.full(event.through)
        if (event.allDay) {
            Text(if (first == last) first else "$first – $last")
            Text(stringResource(R.string.screen_calendar_all_day))
        } else {
            val start = dates.digits(event.start.toString().take(5))
            val end = dates.digits(event.finish.toString().take(5))
            Text("$first   $start – ${if (first == last) "" else last} $end")
        }
        val details = listOfNotNull(
            event.type,
            when (event.role) {
                Role.Invitee -> stringResource(R.string.screen_calendar_invitee)
                Role.Organizer -> stringResource(R.string.screen_calendar_organizer)
                null -> null
            },
            event.participantCount?.let {
                if (it == 1) stringResource(R.string.a11y_calendar_one) else stringResource(R.string.a11y_calendar_group, dates.digits(it))
            },
            if (event.recurring) stringResource(R.string.screen_calendar_repeat) else null,
            if (event.canceled) stringResource(R.string.screen_calendar_cancelled) else null,
            if (event.completed) {
                stringResource(R.string.screen_calendar_completed)
            } else if (event.completionKnown) {
                stringResource(R.string.screen_calendar_pending)
            } else {
                null
            },
        )
        if (details.isNotEmpty()) Text(details.joinToString(" · "), color = ElementTheme.colors.textSecondary)
        CalendarAction(stringResource(R.string.screen_calendar_day), open)
    }
}
