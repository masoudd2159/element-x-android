/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import java.time.DayOfWeek
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Timeline(state: CalendarDashboardState, dates: CalendarDates, mode: CalendarMode, show: (CalendarSheet) -> Unit) {
    val refresh = { if (!state.loading) state.eventSink(CalendarDashboardEvent.Refresh) }
    PullToRefreshBox(
        isRefreshing = state.loading && state.dashboard != null,
        onRefresh = refresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        TimelineContent(state, dates, mode, show)
    }
}

// Forward drags from the pinned headers to pull-to-refresh even when the grid is scrolled to midday.
@Composable
private fun Modifier.pullFromHeader() = scrollable(rememberScrollableState { 0f }, Orientation.Vertical)

@Composable
private fun TimelineContent(state: CalendarDashboardState, dates: CalendarDates, mode: CalendarMode, show: (CalendarSheet) -> Unit) {
    val range = checkNotNull(state.range)
    val refreshLabel = stringResource(R.string.a11y_calendar_refresh)
    val days = remember(range) { range.days() }
    val blocks = remember(range, state.dashboard) {
        days.associateWith { date -> layoutDay(date, state.dashboard?.get(date)?.events.orEmpty()) }
    }
    val colors = ElementTheme.colors
    val density = LocalDensity.current
    val scale = remember(density) { TimeScale(with(density) { (76.dp * fontScale.coerceAtLeast(1f)).toPx() }) }
    val gutter = 46.dp * density.fontScale.coerceAtLeast(1f)
    val partial = state.dashboard?.values?.any { it.incomplete } == true
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tiny = maxHeight < 210.dp * density.fontScale
        val outer = if (tiny) Modifier.verticalScroll(rememberScrollState()) else Modifier
        val minimum = gutter + 32.dp * days.size * density.fontScale
        val track = if (maxWidth < minimum) Modifier.horizontalScroll(rememberScrollState()).width(minimum) else Modifier.fillMaxWidth()
        Column(track.fillMaxHeight().then(outer)) {
            if (state.loading && state.dashboard == null) {
                val loadingLabel = stringResource(R.string.screen_calendar_loading)
                androidx.compose.material3.LinearProgressIndicator(
                    Modifier.fillMaxWidth().height(2.dp).semantics { contentDescription = loadingLabel },
                    color = colors.bgAccentRest,
                )
            }
            if (state.error != null || partial) {
                Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.reason ?: stringResource(state.error ?: R.string.error_calendar_period),
                        Modifier.weight(1f),
                        color = colors.textCriticalPrimary,
                        style = ElementTheme.typography.fontBodyXsRegular,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    CalendarAction(stringResource(R.string.action_calendar_retry), { state.eventSink(CalendarDashboardEvent.Refresh) })
                }
            }
            if (mode == CalendarMode.Day) {
                DailyTimelineHeader(state, dates, show)
            } else {
                Row(Modifier.pullFromHeader(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(gutter), Alignment.Center) {
                        if (mode == CalendarMode.Week) {
                            Icon(
                                stringResource(R.string.screen_calendar_day),
                                Modifier.size(42.dp).calendarClick { state.eventSink(CalendarDashboardEvent.OpenDay(state.date)) }.padding(10.dp),
                                colors.textActionAccent,
                                imageVector = CompoundIcons.Time(),
                            )
                        }
                    }
                    days.forEach { date ->
                        val label = dateLabel(date, state, dates)
                        Column(
                            Modifier.weight(1f).semantics {
                                contentDescription = label
                                if (date == state.date && !state.loading) {
                                    customActions = listOf(CustomAccessibilityAction(refreshLabel) {
                                        state.eventSink(CalendarDashboardEvent.Refresh)
                                        true
                                    })
                                }
                            }.calendarSelect(date == state.date) {
                                when {
                                    mode == CalendarMode.Week && date == state.date -> state.eventSink(CalendarDashboardEvent.OpenDay(date))
                                    else -> state.eventSink(CalendarDashboardEvent.Select(date))
                                }
                            }.padding(vertical = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                dates.weekday(date),
                                style = ElementTheme.typography.fontBodyXsRegular,
                                maxLines = 1,
                                color = if (date.dayOfWeek == DayOfWeek.FRIDAY) colors.textCriticalPrimary else colors.textSecondary,
                            )
                            DayNumber(date, state, dates)
                        }
                    }
                }
                HorizontalDivider()
                Row(Modifier.pullFromHeader(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        stringResource(R.string.screen_calendar_daily),
                        Modifier.width(gutter).height(36.dp).calendarClick { show(CalendarSheet.Agenda(state.date)) }.padding(9.dp),
                        colors.iconSecondary,
                        imageVector = CompoundIcons.ListView(),
                    )
                    days.forEach { date ->
                        PinnedDay(Modifier.weight(1f), date, state, dates, show)
                    }
                }
            }
            HorizontalDivider()
            key(mode, range, state.focus) {
                val scroll = remember { ScrollState(0) }
                val ready = state.dashboard != null || !state.loading || state.today == state.date
                val anchor = if (mode == CalendarMode.Week) range.start else state.date
                val memory = state.scroll
                val restored = remember { memory.read(mode, anchor) }
                var positioned by remember { mutableStateOf(false) }
                LaunchedEffect(ready, scale) {
                    if (positioned || (!ready && restored == null)) return@LaunchedEffect
                    val lead = scale.minute(scroll.viewportSize / 3)
                    val requested = if (mode == CalendarMode.Day) memory.consume(anchor) else null
                    val target = when {
                        requested != null -> requested - minOf(60f, lead)
                        restored != null -> restored
                        state.date == state.today -> state.minute - minOf(90f, lead)
                        else -> (blocks.getValue(state.date).firstOrNull()?.start ?: 540f) - minOf(60f, lead)
                    }
                    if (scroll.value == 0) scroll.scrollTo(scale.y(target.coerceAtLeast(0f)))
                    positioned = true
                }
                DisposableEffect(scroll, scale) {
                    onDispose { if (positioned) memory.save(mode, anchor, scale.minute(scroll.value)) }
                }
                val viewport = if (tiny) Modifier.height(280.dp) else Modifier.weight(1f)
                Column(viewport.fillMaxWidth().verticalScroll(scroll)) {
                    Row(Modifier.fillMaxWidth().height(with(density) { scale.y(1440f).toDp() })) {
                        HourLabels(gutter, dates, scale)
                        days.forEach { date ->
                            key(date) {
                                DayTrack(
                                    Modifier.weight(1f).fillMaxHeight(),
                                    date,
                                    state,
                                    dates,
                                    blocks.getValue(date),
                                    scale,
                                    show,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(84.dp))
                }
            }
        }
    }
}

@Composable
private fun DailyTimelineHeader(state: CalendarDashboardState, dates: CalendarDates, show: (CalendarSheet) -> Unit) {
    val date = state.date
    val day = state.dashboard?.get(date)
    val events = day?.events.orEmpty()
    val holiday = date.dayOfWeek == DayOfWeek.FRIDAY || day?.holiday == true
    val colors = ElementTheme.colors
    val hijri = dates.hijri(date)
    val gregorian = dates.gregorian(date)
    val label = listOf(dateLabel(date, state, dates), hijri, gregorian).joinToString()
    val refreshLabel = stringResource(R.string.a11y_calendar_refresh)
    val agendaLabel = stringResource(R.string.a11y_calendar_agenda, dates.header(date))
    Row(
        Modifier.fillMaxWidth().pullFromHeader().semantics {
            contentDescription = label
            if (!state.loading) {
                customActions = listOf(CustomAccessibilityAction(refreshLabel) {
                    state.eventSink(CalendarDashboardEvent.Refresh)
                    true
                })
            }
        }.calendarClick(onClickLabel = agendaLabel) { show(CalendarSheet.Agenda(date)) }
            .heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            dates.weekdayName(date),
            style = ElementTheme.typography.fontBodySmMedium,
            color = if (holiday) colors.textCriticalPrimary else colors.textPrimary,
        )
        Text(
            "$hijri  ·  $gregorian",
            Modifier.weight(1f),
            textAlign = TextAlign.Center,
            style = ElementTheme.typography.fontBodyXsRegular,
            color = colors.textSecondary,
        )
        if (events.isNotEmpty()) {
            Text(dates.digits(events.size), style = ElementTheme.typography.fontBodySmMedium, color = colors.textActionAccent)
        }
        Icon(null, Modifier.size(18.dp), colors.iconSecondary, imageVector = CompoundIcons.ListView())
    }
    if (day?.holiday == true || !day?.occasions.isNullOrEmpty() || events.any { it.allDay }) {
        PinnedDay(Modifier.fillMaxWidth(), date, state, dates, show)
    }
}

@Composable
private fun PinnedDay(modifier: Modifier, date: LocalDate, state: CalendarDashboardState, dates: CalendarDates, show: (CalendarSheet) -> Unit) {
    val day = state.dashboard?.get(date)
    val events = day?.events.orEmpty()
    val pinned = events.filter { it.allDay }
    val occasion = day?.occasions?.firstOrNull() ?: if (day?.holiday == true) stringResource(R.string.screen_calendar_holiday) else null
    val first = pinned.firstOrNull()
    val colors = ElementTheme.colors
    val style = ElementTheme.typography.fontBodyXsRegular
    val tint = when {
        occasion != null -> colors.iconWarningPrimary
        first != null -> first.color?.let { Color(it) } ?: colors.bgAccentRest
        else -> Color.Transparent
    }
    val extra = (day?.occasions?.size ?: 0).coerceAtLeast(if (occasion == null) 0 else 1) + pinned.size - 1
    val target = if (first != null && extra == 0 && events.size == 1) CalendarSheet.Summary(date, first.key) else CalendarSheet.Agenda(date)
    val label = if (target is CalendarSheet.Summary) dates.header(date) else stringResource(R.string.a11y_calendar_agenda, dates.header(date))
    Row(
        modifier.padding(1.dp).background(tint.copy(alpha = if (tint == Color.Transparent) 0f else 0.16f), RoundedCornerShape(5.dp))
            .semantics { contentDescription = label }.calendarClick { show(target) }
            .heightIn(min = 32.dp).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val title = occasion ?: first?.title
        if (title != null) {
            Text(title, Modifier.weight(1f, fill = false), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (extra > 0) Text(stringResource(R.string.screen_calendar_more, dates.digits(extra)), style = style, maxLines = 1)
        } else if (events.isNotEmpty()) {
            Text(dates.digits(events.size), style = style, color = colors.textActionAccent, maxLines = 1)
        }
    }
}

@Composable
private fun HourLabels(width: Dp, dates: CalendarDates, scale: TimeScale) {
    val style = ElementTheme.typography.fontBodyXsRegular
    val halfLine = with(LocalDensity.current) { style.lineHeight.roundToPx() / 2 }
    Box(Modifier.width(width).fillMaxHeight()) {
        repeat(24) { hour ->
            Text(
                dates.digits(hour.toString().padStart(2, '0') + ":00"),
                Modifier.fillMaxWidth().offset { IntOffset(0, (scale.y(hour * 60f) - halfLine).coerceAtLeast(0)) },
                style = ElementTheme.typography.fontBodyXsRegular,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DayTrack(
    modifier: Modifier,
    date: LocalDate,
    state: CalendarDashboardState,
    dates: CalendarDates,
    blocks: List<TimeBlock>,
    scale: TimeScale,
    show: (CalendarSheet) -> Unit,
) {
    val colors = ElementTheme.colors
    val border = colors.borderInteractiveSecondary
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dispatch by androidx.compose.runtime.rememberUpdatedState(state.eventSink)
    Box(
        modifier.clip(RoundedCornerShape(0.dp)).pointerInput(date, scale) {
            detectTapGestures { position ->
                val minute = scale.minute(position.y.toInt()).toInt().coerceIn(0, 1439)
                dispatch(CalendarDashboardEvent.Slot(date, java.time.LocalTime.ofSecondOfDay(minute / 30 * 1800L)))
            }
        }.drawBehind {
            if (date == state.date) drawRect(colors.bgAccentRest.copy(alpha = 0.045f))
            val x = if (rtl) size.width - 1f else 0f
            drawLine(border, Offset(x, 0f), Offset(x, size.height))
            repeat(48) { half ->
                val y = scale.y(half * 30f).toFloat()
                drawLine(
                    if (half % 2 == 0) border else border.copy(alpha = 0.3f),
                    Offset(0f, y),
                    Offset(size.width, y),
                )
            }
        },
    ) {
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                blocks.forEach { block ->
                    key(block.event.key) {
                        EventBlock(block.event, dates, date, show)
                    }
                }
            },
        ) { children, constraints ->
            val width = constraints.maxWidth
            val placements = children.mapIndexed { index, child ->
                val block = blocks[index]
                val x = scale.edge(width, block.lane, block.lanes)
                val y = scale.y(block.start)
                val w = scale.edge(width, block.lane + 1, block.lanes) - x
                val h = scale.y(block.end) - y
                val placeable = child.measure(Constraints.fixed(w, h))
                Triple(placeable, x, y)
            }
            layout(width, constraints.maxHeight) {
                placements.forEach { (item, x, y) -> item.placeRelative(x, y) }
            }
        }
        if (date == state.today) {
            Spacer(
                Modifier.fillMaxWidth().offset { IntOffset(0, scale.y(state.minute)) }.height(2.dp).background(colors.textCriticalPrimary),
            )
        }
    }
}

@Composable
private fun EventBlock(event: Meeting, dates: CalendarDates, date: LocalDate, show: (CalendarSheet) -> Unit) {
    val colors = ElementTheme.colors
    val color = event.color?.let { Color(it) } ?: colors.bgAccentRest
    val time = dates.digits("${event.start.toString().take(5)} – ${event.finish.toString().take(5)}")
    val segment = when (event.segment(date)) {
        Segment.Single -> time
        Segment.Starts -> stringResource(R.string.screen_calendar_starts) + " " + dates.digits(event.start.toString().take(5))
        Segment.Continues -> stringResource(R.string.screen_calendar_continues)
        Segment.Ends -> stringResource(R.string.screen_calendar_ends) + " " + dates.digits(event.finish.toString().take(5))
    }
    val description = "${event.title}, $segment"
    val style = ElementTheme.typography.fontBodyXsRegular
    val density = LocalDensity.current
    val lineHeight = with(density) { style.lineHeight.toDp() }
    val configuration = LocalViewConfiguration.current
    BoxWithConstraints {
        val target = configuration.minimumTouchTargetSize
        val compact = maxHeight < target.height || maxWidth < 32.dp
        val tiny = maxHeight < 4.dp
        val readable = maxWidth >= 32.dp * density.fontScale && maxHeight >= lineHeight
        val detail = maxHeight >= lineHeight * 2 && maxWidth >= 82.dp * density.fontScale
        val shape = RoundedCornerShape(if (tiny) 0.dp else 4.dp)
        val edge = minOf(3.dp, maxWidth / 4)
        val action = if (compact) stringResource(R.string.a11y_calendar_agenda, dates.header(date)) else null
        // Expand vertically only. Adjacent small targets all open the same chooser for this date.
        val touchWidth = minOf(maxWidth, target.width)
        val bounded = remember(configuration, touchWidth) {
            object : ViewConfiguration by configuration {
                override val minimumTouchTargetSize = DpSize(touchWidth, target.height)
            }
        }
        CompositionLocalProvider(LocalViewConfiguration provides bounded) {
            Box(
                Modifier.fillMaxSize().calendarClick(action) {
                    show(if (compact) CalendarSheet.Agenda(date) else CalendarSheet.Summary(date, event.key))
                }.clearAndSetSemantics { contentDescription = description }
                    .clip(shape).background(color.copy(
                        alpha = when {
                        tiny -> 0.75f
                        event.canceled -> 0.09f
                        else -> 0.17f
                    }
                    )).then(if (tiny) Modifier else Modifier.border(0.5.dp, colors.bgCanvasDefault, shape)),
            ) {
                Spacer(Modifier.fillMaxHeight().width(edge).background(color))
                if (readable) {
                    Column(Modifier.padding(start = 5.dp, end = 1.dp)) {
                        Text(event.title, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (detail) Text(segment, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
