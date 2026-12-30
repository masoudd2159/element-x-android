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
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.SheetValue
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.generated.compoundColorsLight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import java.time.LocalDate
import java.time.LocalTime

@Composable
internal fun CalendarDashboardView(state: CalendarDashboardState, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalRippleConfiguration provides null) {
        CalendarContent(state, modifier)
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
        val short = maxHeight < 280.dp * scale.coerceIn(1f, 1.8f)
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
    val overview = state.mode == null
    val maxParticipants = if (overview) 0 else remember(events) { events.maxOfOrNull { it.participantCount ?: 0 } ?: 0 }
    val timeWidth = if (overview) dashboardTimeWidth(dates) else 0.dp
    var summaryKey by remember(state.date, overview) { mutableStateOf<String?>(null) }
    val colors = ElementTheme.colors
    val fonts = ElementTheme.typography
    val refresh = { state.eventSink(CalendarDashboardEvent.Refresh) }
    if (state.mode == null && state.dashboard != null) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = if (compact) 4.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.screen_calendar_daily),
                Modifier.weight(1f),
                style = if (compact) fonts.fontBodySmMedium else fonts.fontHeadingSmMedium,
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
                    val pending = event.eventId in state.pending
                    val failed = event.eventId in state.failed
                    val toggle = { state.eventSink(CalendarDashboardEvent.Toggle(event)) }
                    if (overview) {
                        CalendarEventRow(event, state.date, dates, timeWidth, pending, failed, open = { summaryKey = event.key }, toggle = toggle)
                    } else {
                        MeetingRow(event, state.date, dates, maxParticipants, pending, failed, open, toggle)
                    }
                }
            }
        }
    }
    if (summaryKey != null) {
        val selected by rememberUpdatedState(events.firstOrNull { it.key == summaryKey })
        if (selected == null) {
            LaunchedEffect(summaryKey) { summaryKey = null }
        } else {
            ModalBottomSheet(
                onDismissRequest = { summaryKey = null },
                scrollable = false,
                sheetState = rememberBottomSheetState(
                    initialValue = SheetValue.Hidden,
                    enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
                ),
                containerColor = colors.bgCanvasDefault,
            ) {
                selected?.let { meeting ->
                    EventSummary(meeting, dates) {
                        summaryKey = null
                        state.eventSink(CalendarDashboardEvent.OpenDay(state.date))
                        state.eventSink(CalendarDashboardEvent.Tab(CalendarTab.Calendar))
                    }
                }
            }
        }
    }
}

@Composable
internal fun dashboardTimeWidth(dates: CalendarDates): Dp {
    val measurer = rememberTextMeasurer()
    val style = ElementTheme.typography.fontBodySmMedium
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
                    Text(dates.digits(start), style = fonts.fontBodySmMedium)
                    Text(dates.digits(finish), style = fonts.fontBodyXsRegular, color = colors.textSecondary)
                }
            }
            Spacer(Modifier.size(4.dp, 44.dp).background(event.color?.let { Color(it) } ?: colors.bgAccentRest, CircleShape))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    event.title,
                    style = fonts.fontBodyMdMedium,
                    color = if (event.canceled) colors.textCriticalPrimary else colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                event.type?.let {
                    Text(it, style = fonts.fontBodySmRegular, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (failed) {
                    Text(stringResource(R.string.error_calendar_completion), style = fonts.fontBodySmRegular, color = colors.textCriticalPrimary)
                }
            }
        }
        CompletionControl(event, pending, toggle)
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
                Text(dates.header(state.date), style = if (compact) fonts.fontBodySmMedium else fonts.fontHeadingSmMedium)
                Text(dates.secondary(state.date), style = fonts.fontBodyXsRegular, color = colors.textSecondary)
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
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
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
                    Modifier.weight(1f).semantics { contentDescription = label }.calendarSelect(
                        selected = selected,
                        onClick = { state.eventSink(CalendarDashboardEvent.Select(date)) },
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 2.dp),
                ) {
                    Text(dates.weekday(date), color = color, style = ElementTheme.typography.fontBodySmRegular, maxLines = 1)
                    Box(
                        Modifier.size(38.dp).background(background, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            dates.day(date),
                            color = if (selected) compoundColorsLight.textOnSolidPrimary else color,
                            style = if (LocalDensity.current.fontScale > 1.4f) {
                                ElementTheme.typography.fontBodyXsRegular
                            } else {
                                ElementTheme.typography.fontBodyMdMedium
                            },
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
internal fun MeetingRow(
    event: Meeting,
    day: LocalDate,
    dates: CalendarDates,
    maxParticipants: Int,
    pending: Boolean,
    failed: Boolean,
    open: ((Meeting) -> Unit)?,
    toggle: () -> Unit,
) {
    val colors = ElementTheme.colors
    val fonts = ElementTheme.typography
    val segment = event.segment(day)
    val details = listOfNotNull(
        event.type,
        when (event.role) {
            Role.Organizer -> stringResource(R.string.screen_calendar_organizer)
            Role.Invitee -> stringResource(R.string.screen_calendar_invitee)
            null -> null
        },
        if (event.canceled) stringResource(R.string.screen_calendar_cancelled) else null,
        if (event.occurrence != event.through) dates.short(event.occurrence) + " – " + dates.short(event.through) else null,
        if (event.finish == LocalTime.MIDNIGHT && event.visibleEnd == day && day < event.through) stringResource(R.string.screen_calendar_midnight) else null,
    )
    val row = if (open == null) Modifier else Modifier.calendarClick { open(event) }
    Row(row.padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.65f)
        val countWidth = maxParticipants.takeIf { it > 1 }?.let {
            minOf(22.dp, 7.dp * it.toString().length * scale) + 2.dp
        } ?: 0.dp
        val indicatorWidth = 20.dp + countWidth
        val timeWidth = if (LocalConfiguration.current.locales[0].language == "fa") 32.dp else 40.dp
        Column(Modifier.width(timeWidth * scale), horizontalAlignment = Alignment.Start) {
            val label = when (segment) {
                Segment.Single -> null
                Segment.Starts -> R.string.screen_calendar_starts
                Segment.Continues -> R.string.screen_calendar_continues
                Segment.Ends -> R.string.screen_calendar_ends
            }
            if (label != null) Text(stringResource(label), style = fonts.fontBodyXsRegular, color = colors.textSecondary)
            val time = if (segment == Segment.Ends) event.finish else event.start
            if (event.allDay) {
                Text(stringResource(R.string.screen_calendar_all_day), style = fonts.fontBodySmMedium)
            } else if (time != null && segment != Segment.Continues) {
                Text(dates.digits(time.toString().take(5)), style = fonts.fontBodySmMedium)
                if (segment == Segment.Single && event.finish != null) {
                    Text(dates.digits(event.finish.toString().take(5)), color = colors.textSecondary, style = fonts.fontBodyXsRegular)
                }
            }
        }
        val dividerWidth = 4.dp
        val dividerStart = indicatorWidth + 6.dp
        val textStart = dividerStart + dividerWidth + 8.dp
        val density = LocalDensity.current
        Box(Modifier.weight(1f).padding(start = 8.dp, end = 8.dp)) {
            Spacer(
                Modifier.align(Alignment.CenterStart).padding(start = dividerStart).width(dividerWidth).height(44.dp)
                    .background(event.color?.let { Color(it) } ?: colors.bgAccentRest, CircleShape),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row {
                    val titleHeight = with(density) { fonts.fontBodyMdMedium.lineHeight.toDp() }
                    Box(Modifier.size(indicatorWidth, maxOf(20.dp, titleHeight)), Alignment.CenterEnd) {
                        if (event.recurring) {
                            Icon(
                                stringResource(R.string.screen_calendar_repeat),
                                Modifier.size(20.dp),
                                colors.iconSecondary,
                                resourceId = R.drawable.calendar_repeat,
                            )
                        }
                    }
                    Text(
                        event.title,
                        Modifier.padding(start = textStart - indicatorWidth),
                        style = fonts.fontBodyMdMedium,
                        color = if (event.canceled) colors.textCriticalPrimary else colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row {
                    val detailHeight = with(density) { fonts.fontBodySmRegular.lineHeight.toDp() }
                    Box(Modifier.size(indicatorWidth, maxOf(20.dp, detailHeight)), Alignment.CenterEnd) {
                        Participants(event.participantCount, dates)
                    }
                    if (details.isNotEmpty()) {
                        Text(
                            details.joinToString(" · "),
                            Modifier.padding(start = textStart - indicatorWidth),
                            style = fonts.fontBodySmRegular,
                            color = colors.textSecondary,
                        )
                    }
                }
                if (failed) {
                    Text(
                        stringResource(R.string.error_calendar_completion),
                        Modifier.padding(start = textStart),
                        style = fonts.fontBodySmRegular,
                        color = colors.textCriticalPrimary,
                    )
                }
            }
        }
        CompletionControl(event, pending, toggle)
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun Participants(count: Int?, dates: CalendarDates) {
    val label = when (count) {
        null -> stringResource(R.string.a11y_calendar_unknown)
        1 -> stringResource(R.string.a11y_calendar_one)
        else -> stringResource(R.string.a11y_calendar_group, dates.digits(count))
    }
    val icon = when (count) {
        null -> CompoundIcons.Help()
        1 -> CompoundIcons.User()
        else -> CompoundIcons.Group()
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (count != null && count > 1) {
            val style = ElementTheme.typography.fontBodyXsRegular
            BasicText(
                dates.digits(count),
                Modifier.weight(1f),
                style = style.copy(color = ElementTheme.colors.textSecondary, textAlign = TextAlign.End),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = style.fontSize),
            )
        }
        Icon(label, Modifier.padding(horizontal = 1.dp).size(18.dp), ElementTheme.colors.iconSecondary, imageVector = icon)
    }
}

@Composable
private fun CompletionControl(event: Meeting, pending: Boolean, toggle: () -> Unit) {
    val colors = ElementTheme.colors
    val label = stringResource(R.string.a11y_calendar_completion, event.title)
    Box(
        Modifier.size(48.dp).semantics { contentDescription = label }.calendarFocus().triStateToggleable(
            state = if (event.completionReported) ToggleableState(event.completed) else ToggleableState.Indeterminate,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            enabled = event.canToggle && !pending,
            role = androidx.compose.ui.semantics.Role.Checkbox,
            onClick = toggle,
        ),
        contentAlignment = Alignment.Center,
    ) {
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
}
