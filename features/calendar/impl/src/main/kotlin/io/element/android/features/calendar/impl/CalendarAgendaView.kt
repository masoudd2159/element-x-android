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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import java.time.LocalDate

@Composable
internal fun CalendarAgendaView(state: CalendarDashboardState, dates: CalendarDates, presenter: CalendarAgendaPresenter) {
    val selection = presenter.selection
    val window = presenter.window
    val typing = selection.text.trim().ifEmpty { null } != selection.query.term
    var month by remember { mutableStateOf(dates.monthTitle(state.today)) }
    AgendaToolbar(month, presenter)
    HorizontalDivider()
    val initialLoad = window == null || (window.restoring && window.content.days.isEmpty())
    if (typing || (selection.search && initialLoad)) {
        androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth(), color = ElementTheme.colors.bgAccentRest)
        return
    }
    if (window == null) {
        AgendaLoading(R.string.screen_calendar_loading)
        return
    }
    val content = window.content
    val waiting = window.past.loading || window.future.loading
    LaunchedEffect(window.query, state.today, content.days.isEmpty()) {
        if (content.days.isEmpty()) month = dates.monthTitle(state.today)
    }
    if (content.days.isEmpty()) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (waiting) AgendaLoading(R.string.screen_calendar_loading)
            AgendaErrors(window, presenter)
            if (!waiting && window.past.error == null && window.future.error == null) {
                Text(
                    stringResource(if (window.query.active) R.string.screen_calendar_no_matches else R.string.screen_calendar_empty_agenda),
                    Modifier.padding(20.dp),
                    color = ElementTheme.colors.textSecondary,
                )
                if (!window.query.active) CalendarAction(stringResource(R.string.a11y_calendar_refresh), presenter::retry)
            }
        }
        return
    }
    if (window.restoring || (window.showInlineStatus && waiting)) {
        androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth(), color = ElementTheme.colors.bgAccentRest)
    }
    if (window.showInlineStatus) AgendaErrors(window, presenter)
    if (window.partial) AgendaError(R.string.error_calendar_agenda_partial, presenter::retry)
    key(window.query, presenter.focus) {
        val anchor = selection.anchor
        // Index zero is reserved for the earlier-page indicator. Compose maintains the
        // visible item by stable key and pixel offset across normal inserts and evictions.
        val list = remember {
            val index = anchor?.let { content.indices[it.key] }
            LazyListState(1 + (index ?: content.near(anchor?.date ?: state.today)), if (index == null) 0 else anchor.offset)
        }
        val visibleDate by remember(content) {
            derivedStateOf { content.dates.getOrNull((list.firstVisibleItemIndex - 1).coerceAtLeast(0)) ?: state.today }
        }
        LaunchedEffect(visibleDate, dates) { month = dates.monthTitle(visibleDate) }
        if (!window.restoring) TrackAgenda(list, window, selection)
        AgendaList(state, dates, window, list)
    }
}

@Composable
private fun TrackAgenda(list: LazyListState, window: AgendaWindow, selection: AgendaSelection) {
    val content = window.content
    // When an older page inserts rows *inside* the first group, LazyColumn would
    // otherwise anchor its unchanged sticky header instead of the event below it.
    SideEffect {
        val visible = list.layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull { it.index == list.firstVisibleItemIndex }
        val event = visible.firstOrNull { it.key in content.pages }
        if (first != null && event != null && first.key != event.key && event.index == first.index + 1) {
            val headerIndex = content.indices[first.key]
            val eventIndex = content.indices[event.key]
            if (headerIndex != null && eventIndex != null && eventIndex > headerIndex + 1 &&
                content.dates[headerIndex] == content.dates[eventIndex]
            ) {
                list.requestScrollToItem(eventIndex + 1, -event.offset)
            }
        }
    }
    LaunchedEffect(list, content, window) {
        snapshotFlow { Triple(list.layoutInfo.visibleItemsInfo, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) }
            .collect { (visible, first, offset) ->
                if (selection.query != window.query || visible.isEmpty()) return@collect
                val item = visible.firstOrNull { it.index == first }
                val key = item?.key as? String
                val date = content.dates.getOrNull(first - 1)
                if (key != null && date != null && content.indices[key] == first - 1) {
                    val page = content.pages[key] ?: visible.firstNotNullOfOrNull { content.pages[it.key] } ?: 0
                    selection.anchor = AgendaAnchor(key, date, offset, page)
                }
                // Ignore the previous layout while the new keys are being measured.
                if (visible.any { it.key in content.pages && content.indices[it.key] != it.index - 1 }) return@collect
                val start = visible.firstOrNull { it.key in content.pages }?.index ?: first
                val end = visible.lastOrNull { it.key in content.pages }?.index ?: visible.last().index
                if (content.approaching(Edge.Past, start - 1)) window.request(Edge.Past)
                if (content.approaching(Edge.Future, end - 1)) window.request(Edge.Future)
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgendaList(state: CalendarDashboardState, dates: CalendarDates, window: AgendaWindow, list: LazyListState) {
    var selected by remember { mutableStateOf<AgendaRow?>(null) }
    val width = dashboardTimeWidth(dates)
    val content = window.content
    LazyColumn(Modifier.fillMaxSize(), state = list) {
        item("past", "boundary") { AgendaBoundary(window, Edge.Past) }
        content.days.forEach { day ->
            stickyHeader(key = day.key, contentType = "date") { AgendaHeader(day, dates, state.today) }
            if (day.events.isEmpty()) {
                item("empty/${day.date}", "empty") {
                    Text(stringResource(R.string.screen_calendar_empty_today), Modifier.padding(16.dp), color = ElementTheme.colors.textSecondary)
                }
            }
            items(day.events, key = { it.key }, contentType = { "meeting" }) { row ->
                val event = row.meeting
                CalendarEventRow(
                    event,
                    row.date,
                    dates,
                    width,
                    event.eventId in state.pending,
                    event.eventId in state.failed,
                    open = { selected = row },
                    toggle = { state.eventSink(CalendarDashboardEvent.Toggle(event)) },
                )
            }
        }
        item("future", "boundary") { AgendaBoundary(window, Edge.Future) }
    }
    selected?.let { row ->
        val current = remember(content, row) { content.days.find { it.date == row.date }?.events?.find { it.key == row.key } }
        if (current == null) {
            LaunchedEffect(row) { selected = null }
        } else {
            ModalBottomSheet(onDismissRequest = { selected = null }, scrollable = false, containerColor = ElementTheme.colors.bgCanvasDefault) {
                EventSummary(current.meeting, dates) {
                    selected = null
                    state.eventSink(CalendarDashboardEvent.OpenDay(row.date))
                    state.eventSink(CalendarDashboardEvent.Tab(CalendarTab.Calendar))
                }
            }
        }
    }
}

@Composable
private fun AgendaHeader(day: AgendaDay, dates: CalendarDates, today: LocalDate) {
    val colors = ElementTheme.colors
    val current = day.date == today
    val color = if (current) colors.textActionAccent else colors.textSecondary
    val prefix = when (day.date) {
        today -> stringResource(R.string.screen_calendar_today)
        today.plusDays(1) -> stringResource(R.string.screen_calendar_tomorrow)
        else -> null
    }
    val label = remember(dates, day.date, today) {
        if (dates.year(day.date) == dates.year(today)) dates.shortHeader(day.date) else dates.header(day.date)
    }
    Row(
        Modifier.fillMaxWidth().background(colors.bgCanvasDefault).background(color.copy(alpha = 0.06f))
            .padding(horizontal = 16.dp, vertical = 7.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(listOfNotNull(prefix, label).joinToString(" · "), Modifier.weight(1f), style = ElementTheme.typography.fontBodySmMedium, color = color)
        if (!day.incomplete && day.events.isNotEmpty()) {
            val count = if (day.events.size == 1) {
                stringResource(R.string.screen_calendar_one_event)
            } else {
                stringResource(R.string.screen_calendar_event_total, dates.digits(day.events.size))
            }
            Text(count, color = color, style = ElementTheme.typography.fontBodyXsRegular)
        }
    }
}

@Composable
internal fun AgendaError(error: Int?, retry: () -> Unit) {
    if (error == null) return
    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(error), Modifier.weight(1f), color = ElementTheme.colors.textCriticalPrimary, style = ElementTheme.typography.fontBodySmRegular)
        CalendarAction(stringResource(R.string.action_calendar_retry), retry)
    }
}

private val AgendaWindow.showInlineStatus: Boolean
    get() = fallback.isNotEmpty() || seekingToday

@Composable
private fun AgendaErrors(window: AgendaWindow, presenter: CalendarAgendaPresenter) {
    val failures = Edge.entries.filter { window[it].error != null }.groupBy { window[it].error }
    failures.forEach { (error, edges) ->
        AgendaError(error) {
            when (error) {
                R.string.error_calendar_auth, R.string.error_calendar_forbidden -> presenter.retry()
                else -> edges.forEach { window.request(it, retry = true) }
            }
        }
    }
}

@Composable
private fun AgendaBoundary(window: AgendaWindow, edge: Edge) {
    if (window.showInlineStatus) return
    val boundary = window[edge]
    if (!window.restoring && boundary.loading) AgendaLoading(if (edge == Edge.Past) R.string.screen_calendar_earlier else R.string.screen_calendar_later)
    AgendaError(boundary.error) { window.request(edge, retry = true) }
}

@Composable
private fun AgendaLoading(id: Int) {
    val label = stringResource(id)
    Box(Modifier.fillMaxWidth().padding(8.dp), Alignment.Center) {
        CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = label }, strokeWidth = 2.dp)
    }
}
