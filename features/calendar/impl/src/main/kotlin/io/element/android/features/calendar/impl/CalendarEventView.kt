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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.generated.compoundColorsLight
import io.element.android.libraries.designsystem.components.SimpleModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text

@Composable
internal fun EventHost(dashboard: CalendarDashboardState) {
    val presenter = dashboard.manager
    val state = presenter.state
    val locale = LocalConfiguration.current.locales[0]
    val dates = remember(locale) { CalendarDates(locale) }
    val scope = rememberCoroutineScope()
    val host = remember { androidx.compose.material3.SnackbarHostState() }
    state.notices.firstOrNull()?.let { notice ->
        val message = stringResource(notice.label)
        LaunchedEffect(notice) {
            host.showSnackbar(message)
            state.notices.remove(notice)
        }
    }
    if (!state.visible) {
        Feedback(host)
        return
    }
    val pending = state.selected?.target in state.pending
    LaunchedEffect(state.selected, pending) {
        if (!pending && state.selected != null && state.details == null) presenter.load()
    }
    LaunchedEffect(state.draft != null) {
        if (state.draft != null) presenter.catalogue()
    }
    val context = remember(dashboard.today, dashboard.dashboard, state.panel) {
        PickerContext(dashboard.today, presenter.holidays() + dashboard.dashboard.orEmpty().filterValues { it.holiday }.keys)
    }
    Dialog(
        onDismissRequest = state::back,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        Box(Modifier.fillMaxSize().background(ElementTheme.colors.bgCanvasDefault).windowInsetsPadding(WindowInsets.safeDrawing)) {
            val draft = state.draft
            val editorScroll = rememberScrollState()
            val nested = state.panel == Panel.Custom || state.panel == Panel.Until || state.panel == Panel.Guests
            if (draft != null && !nested) {
                EventEditor(presenter, draft, dates, editorScroll)
            } else if (draft == null) {
                state.selected?.let { selected ->
                    EventDetailsView(presenter, selected, dates) {
                        val event = state.details?.meeting ?: selected
                        val day = state.displayDate ?: event.occurrence
                        val time = if (event.allDay) {
                            null
                        } else if (day == event.occurrence) {
                            event.start
                        } else {
                            java.time.LocalTime.MIDNIGHT
                        }
                        state.close()
                        dashboard.eventSink(CalendarDashboardEvent.OpenDay(day, time))
                        if (dashboard.tab != CalendarTab.Calendar) dashboard.eventSink(CalendarDashboardEvent.Tab(CalendarTab.Calendar))
                    }
                }
            }
            when (state.panel) {
                Panel.Custom, Panel.Until -> state.custom?.let { rule ->
                    CustomRule(state, rule, dates, draft ?: return@Box, context)
                }
                Panel.Guests -> ParticipantPicker(presenter)
                Panel.Types -> SimpleModalBottomSheet(stringResource(R.string.screen_calendar_type), state::back) {
                    state.types.forEach { type ->
                        Choice(type.title.displayType(), draft?.type == type.number, type.color ?: type.background) {
                            state.change(draft?.copy(type = type.number) ?: return@Choice)
                            state.back()
                        }
                    }
                }
                Panel.Reminder -> SimpleModalBottomSheet(stringResource(R.string.screen_calendar_reminder), state::back) {
                    ReminderOptions((draft ?: state.details?.draft)?.reminder, dates) { minutes ->
                        state.back()
                        if (draft != null) {
                            val next = minutes ?: if (state.selected != null) 0 else null
                            state.change(draft.copy(reminder = next))
                        } else {
                            presenter.remind(scope, minutes)
                        }
                    }
                }
                Panel.Repeat -> if (draft != null) RepeatOptions(state, draft, dates)
                Panel.StartDate, Panel.EndDate, Panel.StartTime, Panel.EndTime -> if (draft != null) DateTimePicker(state, draft, dates, context)
                Panel.Retry, Panel.Delete, Panel.Save, Panel.Discard, Panel.Actions -> EventActions(presenter, dates, scope)
                null -> Unit
            }
            Feedback(host)
        }
    }
}

@Composable
private fun Feedback(host: androidx.compose.material3.SnackbarHostState) {
    if (host.currentSnackbarData == null) return
    Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.BottomCenter) {
        androidx.compose.material3.SnackbarHost(host)
    }
}

@Composable
internal fun EventPage(
    title: String,
    close: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    body: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(ElementTheme.colors.bgCanvasDefault)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            EventIcon(CompoundIcons.Close(), R.string.action_calendar_close, close)
            Text(title, Modifier.weight(1f), style = ElementTheme.typography.fontBodyLgMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            actions()
        }
        HorizontalDivider()
        body()
    }
}

@Composable
internal fun EventIcon(icon: ImageVector, label: Int, click: () -> Unit) {
    Icon(stringResource(label), Modifier.size(48.dp).calendarClick(onClick = click).padding(13.dp), imageVector = icon)
}

@Composable
internal fun Commit(label: String, enabled: Boolean, busy: Boolean = false, destructive: Boolean = false, click: () -> Unit) {
    val colors = ElementTheme.colors
    val bg = if (destructive) colors.textCriticalPrimary else colors.bgAccentRest
    val action = if (enabled && !busy) Modifier.calendarClick(onClick = click) else Modifier.semantics(mergeDescendants = true) { disabled() }
    Box(
        action.heightIn(min = 48.dp).padding(5.dp).background(if (enabled || busy) bg else colors.textPrimary.copy(alpha = 0.1f), CircleShape)
        .padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), color = compoundColorsLight.textOnSolidPrimary, strokeWidth = 2.dp)
        } else {
            Text(label, color = if (enabled) compoundColorsLight.textOnSolidPrimary else colors.textSecondary, style = ElementTheme.typography.fontBodyMdMedium)
        }
    }
}

@Composable
internal fun Line(icon: ImageVector? = null, click: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    val action = if (click == null) Modifier else Modifier.calendarClick(onClick = click)
    Row(
        Modifier.fillMaxWidth().then(action).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (icon == null) {
            Spacer(Modifier.size(22.dp))
        } else {
            Icon(null, Modifier.size(22.dp), ElementTheme.colors.iconSecondary, imageVector = icon)
        }
        content()
    }
}

@Composable
internal fun Dot(color: Int?) {
    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
        Spacer(Modifier.size(13.dp).background(color?.let { Color(it) } ?: ElementTheme.colors.bgAccentRest, CircleShape))
    }
}

@Composable
internal fun Choice(label: String, active: Boolean, color: Int? = null, choose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().calendarSelect(active, onClick = choose).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (color != null) Dot(color)
        Text(label, Modifier.weight(1f))
        if (active) Icon(null, Modifier.size(22.dp), ElementTheme.colors.iconAccentPrimary, imageVector = CompoundIcons.Check())
    }
}

@Composable
internal fun Input(
    value: String,
    hint: String,
    modifier: Modifier = Modifier,
    style: TextStyle = ElementTheme.typography.fontBodyMdRegular,
    number: Boolean = false,
    single: Boolean = number,
    enabled: Boolean = true,
    change: (String) -> Unit,
) {
    val colors = ElementTheme.colors
    BasicTextField(
        value,
        change,
        modifier.heightIn(min = 48.dp).semantics { contentDescription = hint },
        enabled = enabled,
        singleLine = single,
        textStyle = style.copy(color = colors.textPrimary, textDirection = TextDirection.Content),
        cursorBrush = SolidColor(colors.bgAccentRest),
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text),
        decorationBox = { field ->
            Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, style = style, color = colors.textSecondary)
                field()
            }
        },
    )
}

@Composable
internal fun Problem(id: Int, retry: (() -> Unit)? = null) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(id), Modifier.weight(1f), color = ElementTheme.colors.textCriticalPrimary, style = ElementTheme.typography.fontBodySmRegular)
        if (retry != null) CalendarAction(stringResource(R.string.action_calendar_retry), retry)
    }
}

@Composable
internal fun String.displayType() = when (this) {
    stringResource(R.string.screen_calendar_mission_raw) -> stringResource(R.string.screen_calendar_mission)
    stringResource(R.string.screen_calendar_task_raw) -> stringResource(R.string.screen_calendar_task)
    else -> this
}
