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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import kotlinx.coroutines.launch
import java.time.LocalDateTime

@Composable
internal fun EventEditor(
    presenter: CalendarEventPresenter,
    draft: EventDraft,
    dates: CalendarDates,
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
) {
    val state = presenter.state
    val scope = rememberCoroutineScope()
    val editing = state.selected != null
    val type = state.types.find { it.number == draft.type }
    val ready = draft.valid && (!editing || state.changed) && (type != null || draft.type == state.details?.draft?.type)
    val active = !state.busy
    fun show(panel: Panel) {
        if (active) state.panel = panel
    }
    EventPage(if (editing) stringResource(R.string.screen_calendar_edit) else stringResource(R.string.screen_calendar_new), state::back, {
        Commit(stringResource(R.string.screen_calendar_save), ready, state.busy) {
            if (state.details?.meeting?.recurring == true) show(Panel.Save) else presenter.save(scope)
        }
    }) {
        state.error?.let { Problem(it) }
        if (state.uncertain != null) {
            Problem(R.string.error_calendar_create_unknown)
            CalendarAction(stringResource(R.string.screen_calendar_review)) { show(Panel.Retry) }
        }
        Column(Modifier.verticalScroll(scroll).padding(bottom = 32.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Dot(type?.color ?: type?.background ?: state.details?.meeting?.color)
                Input(
                    draft.title,
                    stringResource(R.string.screen_calendar_title),
                    Modifier.weight(1f),
                    ElementTheme.typography.fontHeadingMdRegular,
                    enabled = active
                ) {
                    state.change(draft.copy(title = it))
                }
            }
            if (draft.title.isBlank() && state.changed) Problem(R.string.error_calendar_title)
            Line(click = { if (state.types.isNotEmpty()) show(Panel.Types) }) {
                Text(
                    (type?.title ?: state.details?.meeting?.type)?.displayType() ?: stringResource(R.string.screen_calendar_type),
                    Modifier.weight(1f, fill = false),
                    color = ElementTheme.colors.textSecondary
                )
                Icon(null, Modifier.size(18.dp), imageVector = CompoundIcons.ChevronDown())
            }
            if (state.typeFailure) Problem(R.string.error_calendar_type) { scope.launch { presenter.catalogue() } }
            HorizontalDivider()
            Line(CompoundIcons.Time(), { state.change(draft.copy(allDay = !draft.allDay)) }) {
                Text(stringResource(R.string.screen_calendar_all_day), Modifier.weight(1f))
                Switch(draft.allDay, onCheckedChange = null, modifier = Modifier.semantics { toggleableState = ToggleableState(draft.allDay) })
            }
            TimeLine(stringResource(R.string.screen_calendar_start), draft.start, dates, draft.allDay, { show(Panel.StartDate) }, { show(Panel.StartTime) })
            TimeLine(stringResource(R.string.screen_calendar_end), draft.end, dates, draft.allDay, { show(Panel.EndDate) }, { show(Panel.EndTime) })
            if (draft.to <= draft.from) Problem(R.string.error_calendar_end)
            HorizontalDivider()
            val locked = editing && state.original?.rule == null
            Row(Modifier.fillMaxWidth().then(if (locked) Modifier else Modifier.calendarClick { show(Panel.Repeat) })
                .heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(null, Modifier.size(22.dp), ElementTheme.colors.iconSecondary, resourceId = R.drawable.calendar_repeat)
                Text(
                    draft.rule?.summary(dates, draft.start.toLocalDate()) ?: stringResource(R.string.screen_calendar_none),
                    Modifier.padding(start = 12.dp),
                    color = if (locked) ElementTheme.colors.textSecondary else ElementTheme.colors.textPrimary
                )
            }
            if (locked) {
                Text(
                    stringResource(R.string.screen_calendar_locked),
                    Modifier.padding(start = 50.dp, end = 16.dp, bottom = 8.dp),
                    style = ElementTheme.typography.fontBodySmRegular
                )
            }
            draft.rule?.error(draft.start.toLocalDate())?.let { Problem(it) }
            HorizontalDivider()
            fun pick() {
                state.guests = draft.guests
                state.query = ""
                show(Panel.Guests)
            }
            Line(CompoundIcons.User(), ::pick) {
                Text(
                    if (draft.guests.isEmpty()) stringResource(R.string.screen_calendar_add) else stringResource(R.string.screen_calendar_guests),
                    Modifier.weight(1f)
                )
                Icon(
                    stringResource(R.string.screen_calendar_add),
                    Modifier.size(20.dp),
                    ElementTheme.colors.iconAccentPrimary,
                    imageVector = CompoundIcons.Plus()
                )
            }
            GuestChips(draft.guests.values.take(3), state.details?.creator?.name) {
                state.change(draft.copy(guests = draft.guests - it.name))
            }
            if (draft.guests.size > 3) Line(click = ::pick) { Text(stringResource(R.string.screen_calendar_more_guests, dates.digits(draft.guests.size - 3))) }
            HorizontalDivider()
            Line(CompoundIcons.Notifications(), { show(Panel.Reminder) }) { Text(reminderLabel(draft.reminder, dates)) }
            HorizontalDivider()
            Line(CompoundIcons.ListView()) {
                Input(draft.description.orEmpty(), stringResource(R.string.screen_calendar_description), Modifier.weight(1f), enabled = active) {
                    state.change(draft.copy(description = it.takeUnless { text -> text.isEmpty() && state.original?.description == null }))
                }
            }
            if (editing && !state.details?.allowedDeleteScopes.isNullOrEmpty()) {
                HorizontalDivider()
                Line(CompoundIcons.Delete(), { show(Panel.Delete) }) {
                    Text(stringResource(R.string.screen_calendar_delete), color = ElementTheme.colors.textCriticalPrimary)
                }
            }
        }
    }
}

@Composable
internal fun TimeLine(
    label: String,
    value: LocalDateTime,
    dates: CalendarDates,
    allDay: Boolean,
    dateClick: (() -> Unit)? = null,
    timeClick: (() -> Unit)? = null,
) {
    Line {
        Text(label, Modifier.width(48.dp), color = ElementTheme.colors.textSecondary, style = ElementTheme.typography.fontBodySmRegular)
        Box(
            Modifier.weight(1f).then(if (dateClick == null) Modifier else Modifier.calendarClick(onClick = dateClick))
            .heightIn(min = 48.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(dates.header(value.toLocalDate()))
        }
        if (!allDay) {
            Box(Modifier.then(if (timeClick == null) Modifier else Modifier.calendarClick(onClick = timeClick))
                .heightIn(min = 48.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                Text(dates.digits(value.toLocalTime().toString().take(5)))
            }
        }
    }
}

@Composable
internal fun reminderLabel(minutes: Int?, dates: CalendarDates) = when (minutes) {
    null, 0 -> stringResource(R.string.screen_calendar_default_reminder)
    60 -> stringResource(R.string.screen_calendar_hour_before)
    1440 -> stringResource(R.string.screen_calendar_day_before)
    else -> stringResource(R.string.screen_calendar_minutes, dates.digits(minutes))
}

@Composable
internal fun ReminderOptions(minutes: Int?, dates: CalendarDates, select: (Int?) -> Unit) {
    reminderChoices.forEach { option ->
        val label = if (option == null) stringResource(R.string.screen_calendar_reset_reminder) else reminderLabel(option, dates)
        Choice(label, (option ?: 0) == minutes) { select(option) }
    }
}
