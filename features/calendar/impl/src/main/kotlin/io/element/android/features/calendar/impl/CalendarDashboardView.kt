/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.generated.compoundColorsLight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import java.time.LocalDate

private val LocalManager = androidx.compose.runtime.staticCompositionLocalOf<CalendarEventPresenter?> { null }

@Composable
internal fun CalendarDashboardView(state: CalendarDashboardState, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalRippleConfiguration provides null, LocalManager provides state.manager) {
        Box(modifier) {
            CalendarContent(state, Modifier.fillMaxSize())
            EventHost(state)
        }
    }
}

@Composable
private fun CalendarContent(state: CalendarDashboardState, modifier: Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val dates = remember(locale) { CalendarDates(locale) }
    val day = state.dashboard?.get(state.date)
    BoxWithConstraints(modifier) {
        val scale = LocalDensity.current.fontScale
        val compact = maxHeight < 480.dp || scale > 1.3f
        val short = maxHeight < 280.dp * scale.coerceAtLeast(1f)
        Column(Modifier.fillMaxSize()) {
            CalendarTabs(state, compact)
            if (state.tab == CalendarTab.Events && state.agenda != null) {
                CalendarAgendaView(state, dates, state.agenda)
            } else if (state.mode != null) {
                CalendarBrowser(state, dates)
            } else if (short && this@BoxWithConstraints.maxWidth >= 660.dp && this@BoxWithConstraints.maxHeight >= 240.dp * scale.coerceAtLeast(1f)) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f)) { FixedCalendar(state, dates, day, compact = true) }
                    Column(Modifier.weight(1f)) { EventList(state, dates, day, compact = true) }
                }
            } else {
                if (short) CondensedWeek(state, dates, day) else FixedCalendar(state, dates, day, compact)
                EventList(state, dates, day, compact)
            }
        }
    }
}

@Composable
private fun FixedCalendar(state: CalendarDashboardState, dates: CalendarDates, day: Day?, compact: Boolean) {
    CalendarHeader(state, dates, compact)
    key(state.date.week()) { WeekSelector(state, dates, compact) }
    if (day != null && (day.holiday || day.occasions.isNotEmpty())) Occasions(day, compact)
}

@Composable
private fun CondensedWeek(state: CalendarDashboardState, dates: CalendarDates, day: Day?) {
    val colors = ElementTheme.colors
    // In split screen or landscape keep the week usable and offer the full header on demand.
    var expanded by remember(state.date) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            key(state.date.week()) { WeekSelector(state, dates, true) }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CalendarAction(dates.short(state.date), { expanded = true })
            if (day?.holiday == true || !day?.occasions.isNullOrEmpty()) {
                val title = if (day.holiday) R.string.screen_calendar_holiday else R.string.screen_calendar_occasions
                Icon(stringResource(title), Modifier.size(18.dp), colors.iconWarningPrimary, imageVector = CompoundIcons.Calendar())
            }
        }
    }
    if (expanded) {
        HeaderDialog({ expanded = false }) {
            CalendarHeader(state, dates, true)
            if (day != null) OccasionDetails(day)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColumnScope.EventList(
    state: CalendarDashboardState,
    dates: CalendarDates,
    day: Day?,
    compact: Boolean,
    open: ((Meeting) -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
) {
    val events = day?.events.orEmpty()
    val timeWidth = dashboardTimeWidth(dates)
    val colors = ElementTheme.colors
    val fonts = ElementTheme.typography
    val refresh = { state.eventSink(CalendarDashboardEvent.Refresh) }
    if (state.mode == null && state.dashboard != null) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = if (compact) 4.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.screen_calendar_daily),
                Modifier.weight(1f),
                style = fonts.fontHeadingSmMedium,
            )
            Text(dates.digits(events.size), style = fonts.fontBodySmMedium, color = colors.textSecondary)
        }
    }
    PullToRefreshBox(state.loading && state.dashboard != null, refresh, Modifier.weight(1f).fillMaxWidth()) {
        key(state.date) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 80.dp)) {
                if (prefix != null) item { prefix() }
                state.error?.let { error ->
                    item {
                        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(state.reason ?: stringResource(error), color = colors.textCriticalPrimary)
                            CalendarAction(stringResource(R.string.action_calendar_retry), refresh)
                        }
                    }
                }
                when {
                    state.dashboard == null && state.loading -> item {
                        Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() }
                    }
                    day?.incomplete == true -> item {
                        Text(stringResource(R.string.error_calendar_partial), Modifier.padding(horizontal = 16.dp), color = colors.textWarningPrimary)
                    }
                    state.dashboard != null && events.isEmpty() -> item {
                        Text(
                            stringResource(R.string.screen_calendar_empty),
                            Modifier.fillMaxWidth().padding(20.dp),
                            textAlign = TextAlign.Center,
                            color = colors.textSecondary,
                        )
                    }
                }
                items(events, key = { it.key }) { event ->
                    val pending = event.target in state.pending
                    val failed = event.target in state.failed
                    val toggle = { state.eventSink(CalendarDashboardEvent.Toggle(event)) }
                    CalendarEventRow(event, state.date, dates, timeWidth, pending, failed, open = {
                        if (open != null) open(event) else state.manager.state.open(event, state.date)
                    }, toggle = toggle)
                }
            }
        }
    }
}

@Composable
internal fun dashboardTimeWidth(dates: CalendarDates): Dp {
    val measurer = rememberTextMeasurer()
    val style = ElementTheme.typography.fontBodyMdMedium
    val allDay = stringResource(R.string.screen_calendar_all_day)
    val density = LocalDensity.current
    return remember(dates, measurer, style, allDay, density) {
        // Keep the colour bars aligned, including for proportional Persian numerals.
        val times = (0..9).map { dates.digits("$it$it:$it$it") }
        val pixels = (times + allDay).maxOf { measurer.measure(it, style, softWrap = false).size.width }
        with(density) { pixels.toDp() }
    }
}

@Composable
internal fun CalendarEventRow(
    event: Meeting,
    date: LocalDate,
    dates: CalendarDates,
    timeWidth: Dp,
    pending: Boolean,
    failed: Boolean,
    open: () -> Unit,
    toggle: () -> Unit,
) {
    val colors = ElementTheme.colors
    val fonts = ElementTheme.typography
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).calendarClick(onClick = open).heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.width(timeWidth)) {
                val block = event.clip(date)
                if (event.allDay || (block?.start == 0f && block.end == 1440f)) {
                    Text(stringResource(R.string.screen_calendar_all_day), style = fonts.fontBodySmMedium)
                } else {
                    val start = if (block?.start == 0f) "00:00" else event.start.toString().take(5)
                    val finish = if (block?.end == 1440f) "24:00" else event.finish.toString().take(5)
                    Text(dates.digits(start), style = fonts.fontBodyMdMedium)
                    Text(dates.digits(finish), style = fonts.fontBodySmRegular, color = colors.textSecondary)
                }
            }
            Spacer(Modifier.size(4.dp, 44.dp).background(event.color?.let { Color(it) } ?: colors.bgAccentRest, CircleShape))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val lines = if (LocalDensity.current.fontScale > 1.3f) 3 else 1
                Text(
                    event.title,
                    style = fonts.fontBodyLgMedium,
                    color = if (event.canceled) colors.textCriticalPrimary else colors.textPrimary,
                    maxLines = lines,
                    overflow = TextOverflow.Ellipsis,
                )
                event.type?.let {
                    Text(it.displayType(), style = fonts.fontBodyMdRegular, color = colors.textSecondary, maxLines = lines, overflow = TextOverflow.Ellipsis)
                }
                if (failed) {
                    Text(stringResource(R.string.error_calendar_completion), style = fonts.fontBodySmRegular, color = colors.textCriticalPrimary)
                }
            }
        }
        CompletionControl(event, pending, toggle = toggle)
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun CalendarHeader(state: CalendarDashboardState, dates: CalendarDates, compact: Boolean) {
    val colors = ElementTheme.colors
    val fonts = ElementTheme.typography
    Column {
        Row(Modifier.padding(start = 16.dp, top = if (compact) 0.dp else 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(dates.header(state.date), style = fonts.fontHeadingSmMedium)
                Text(dates.secondary(state.date), style = fonts.fontBodySmRegular, color = colors.textSecondary)
            }
            CalendarAction(stringResource(R.string.screen_calendar_today), { state.eventSink(CalendarDashboardEvent.Today) })
        }
    }
}

@Composable
private fun HeaderDialog(close: () -> Unit, content: @Composable () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { content() } },
        confirmButton = { CalendarAction(stringResource(R.string.action_calendar_close), close) },
    )
}

@Composable
internal fun OccasionDetails(day: Day) {
    if (day.holiday) Text(stringResource(R.string.screen_calendar_holiday))
    day.occasions.forEach { Text(it, Modifier.padding(vertical = 4.dp)) }
}

@Composable
internal fun Occasions(day: Day, compact: Boolean) {
    var expanded by remember(day.occasions) { mutableStateOf(false) }
    val colors = ElementTheme.colors
    val title = if (day.holiday) R.string.screen_calendar_holiday else R.string.screen_calendar_occasions
    val action = stringResource(R.string.a11y_calendar_occasions)
    Row(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(colors.bgDecorative6, RoundedCornerShape(16.dp))
            .calendarClick(onClickLabel = action) { expanded = true }.padding(horizontal = 10.dp, vertical = if (compact) 6.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(null, Modifier.size(18.dp), colors.iconWarningPrimary, imageVector = CompoundIcons.Calendar())
        Text(stringResource(title), style = ElementTheme.typography.fontBodySmMedium, color = colors.textDecorative6)
        Text(
            day.occasions.joinToString(" · "),
            Modifier.weight(1f),
            style = ElementTheme.typography.fontBodySmRegular,
            color = colors.textDecorative6,
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(null, Modifier.size(18.dp), colors.textDecorative6, imageVector = CompoundIcons.ChevronDown())
    }
    if (expanded) HeaderDialog({ expanded = false }) { OccasionDetails(day) }
}

@Composable
private fun WeekSelector(state: CalendarDashboardState, dates: CalendarDates, compact: Boolean) {
    val pager = rememberPagerState(initialPage = 1) { 3 }
    LaunchedEffect(pager.settledPage) {
        val delta = pager.settledPage - 1L
        if (delta != 0L) state.eventSink(CalendarDashboardEvent.Select(state.date.plusWeeks(delta)))
    }
    val colors = ElementTheme.colors
    HorizontalPager(pager, Modifier.padding(vertical = if (compact) 2.dp else 12.dp)) { page ->
        val start = state.date.week().start.plusWeeks(page - 1L)
        val width = maxOf(with(LocalDensity.current) { pager.layoutInfo.pageSize.toDp() }, 24.dp * LocalDensity.current.fontScale * 7 + 8.dp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).width(width).padding(horizontal = 4.dp)) {
            repeat(7) { index ->
                val date = start.plusDays(index.toLong())
                val selected = state.date == date
                val today = state.today == date
                val holiday = state.dashboard?.get(date)?.holiday == true
                val color = if (index == 6 || holiday) colors.textCriticalPrimary else colors.textPrimary
                val background by animateColorAsState(if (selected) colors.bgAccentRest else Color.Transparent)
                val label = listOfNotNull(
                    dates.header(date),
                    stringResource(R.string.screen_calendar_today).takeIf { today },
                    stringResource(R.string.screen_calendar_holiday).takeIf { holiday },
                ).joinToString()
                Column(
                    Modifier.weight(1f).semantics {
                        contentDescription = label
                        this.selected = selected
                    }.calendarFocus().combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onLongClickLabel = stringResource(R.string.a11y_calendar_create_date, dates.header(date)),
                        onLongClick = { state.eventSink(CalendarDashboardEvent.CreateOnDate(date)) },
                        onClick = { state.eventSink(CalendarDashboardEvent.Select(date)) },
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 2.dp),
                ) {
                    Text(dates.weekday(date), color = color, style = ElementTheme.typography.fontBodySmRegular, maxLines = 1)
                    Box(
                        Modifier.size(maxOf(38.dp, 24.dp * LocalDensity.current.fontScale)).background(background, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            dates.day(date),
                            color = if (selected) compoundColorsLight.textOnSolidPrimary else color,
                            style = ElementTheme.typography.fontBodyMdMedium,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.size(5.dp).background(if (today && !selected) colors.bgAccentRest else Color.Transparent, CircleShape))
                }
            }
        }
    }
}

@Composable
internal fun CompletionControl(event: Meeting, pending: Boolean, status: String? = null, available: Boolean = true, toggle: () -> Unit) {
    val colors = ElementTheme.colors
    val label = stringResource(R.string.a11y_calendar_completion, event.title)
    val ambiguous = LocalManager.current?.ambiguousCompletion(event) == true
    val reason = when {
        pending || LocalManager.current?.state?.let { status != null && (it.busy || it.loading) } == true -> R.string.screen_calendar_loading
        event.canceled -> R.string.screen_calendar_cancelled
        !CalendarIdentity.validId(event.eventId) -> R.string.screen_calendar_completion_invalid
        ambiguous -> R.string.screen_calendar_completion_ambiguous
        event.completionPermission == CompletionPermission.Denied -> R.string.screen_calendar_completion_denied
        !event.completionAllowed -> R.string.screen_calendar_completion_permission
        !event.completionKnown || !event.completionReported -> R.string.screen_calendar_completion_unknown
        !available -> R.string.screen_calendar_completion_readonly
        else -> null
    }
    val enabled = reason == null
    val explanation = reason?.let { stringResource(it) }
    val trace = if (BuildConfig.DEBUG) {
        val diagnostic = "enabled=$enabled available=$available ambiguous=$ambiguous permission=${event.completionPermission} " +
            "cancelled=${event.canceled} recurring=${event.recurring} completionKnown=${event.completionKnown} " +
            "completionReported=${event.completionReported} pending=$pending role=${event.role} valid=${CalendarIdentity.validId(event.eventId)}"
        LaunchedEffect(diagnostic) { completionLog(diagnostic) }
        Modifier.pointerInput(diagnostic) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                completionLog("touch $diagnostic")
            }
        }
    } else {
        Modifier
    }
    Row(
        (if (status == null) Modifier else Modifier.fillMaxWidth()).then(trace)
            .alpha(if (enabled || pending) 1f else 0.38f)
            .semantics {
                contentDescription = label
                if (explanation != null) stateDescription = explanation
            }.calendarFocus().triStateToggleable(
                state = if (event.completionReported) ToggleableState(event.completed) else ToggleableState.Indeterminate,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Checkbox,
                onClick = toggle,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            when {
                pending -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                event.completed -> Icon(
                    null,
                    Modifier.size(23.dp).background(colors.iconSuccessPrimary, CircleShape).padding(3.dp),
                    compoundColorsLight.iconOnSolidPrimary,
                    imageVector = CompoundIcons.Check(),
                )
                else -> Spacer(Modifier.size(23.dp).border(1.dp, colors.borderInteractiveSecondary, CircleShape))
            }
        }
        if (status != null) {
            Column {
                Text(status)
                if (explanation != null && explanation != status && !pending && !event.canceled) {
                    Text(explanation, style = ElementTheme.typography.fontBodySmRegular)
                }
            }
        }
    }
}
