/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.CalendarContract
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.generated.compoundColorsLight
import io.element.android.libraries.designsystem.components.SimpleModalBottomSheet
import io.element.android.libraries.designsystem.components.tooltip.PlainTooltip
import io.element.android.libraries.designsystem.components.tooltip.TooltipBox
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.RadioButton
import io.element.android.libraries.designsystem.theme.components.Text
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EventDetailsView(presenter: CalendarEventPresenter, selected: Meeting, dates: CalendarDates, day: () -> Unit) {
    val state = presenter.state
    val detail = state.details
    val event = detail?.meeting ?: selected
    val draft = detail?.draft
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    EventPage(stringResource(R.string.screen_calendar_details), state::back, {
        if (state.busy || state.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        if (!state.busy) {
            TooltipBox(
                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
                tooltip = { PlainTooltip { Text(stringResource(R.string.screen_calendar_show_calendar)) } },
                state = rememberTooltipState(),
            ) {
                EventIcon(CompoundIcons.Calendar(), R.string.screen_calendar_show_calendar, day)
            }
        }
        if (!state.loading && !state.busy && detail?.manageable == true) {
            EventIcon(CompoundIcons.Edit(), R.string.screen_calendar_edit) { state.edit(detail.draft) }
        }
        if (!state.loading && !state.busy && detail != null && !event.canceled) {
            EventIcon(CompoundIcons.OverflowVertical(), R.string.screen_calendar_actions) { state.panel = Panel.Actions }
        }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Dot(event.color)
                Column {
                    Text(event.title, style = ElementTheme.typography.fontHeadingMdRegular)
                    if (detail == null) {
                        val role = when (event.role) {
                            Role.Invitee -> stringResource(R.string.screen_calendar_invitee)
                            Role.Organizer -> stringResource(R.string.screen_calendar_organizer)
                            null -> null
                        }
                        val count = event.participantCount?.let {
                            if (it == 1) stringResource(R.string.a11y_calendar_one) else stringResource(R.string.a11y_calendar_group, dates.digits(it))
                        }
                        val text = listOfNotNull(role, count).joinToString(" · ")
                        if (text.isNotEmpty()) Text(text, color = ElementTheme.colors.textSecondary)
                    }
                    event.type?.let { Text(it.displayType(), color = ElementTheme.colors.textSecondary) }
                    if (event.canceled) Text(stringResource(R.string.screen_calendar_cancelled), color = ElementTheme.colors.textCriticalPrimary)
                }
            }
            if (event.completionReported || detail != null) {
                CompletionControl(
                    event = event,
                    pending = event.target in state.pending,
                    status = stringResource(
                        when {
                            !event.completionReported -> R.string.screen_calendar_completion_unknown
                            event.completed -> R.string.screen_calendar_completed
                            else -> R.string.screen_calendar_pending
                        }
                    ),
                    available = detail?.completionAuthorized == true && !state.busy && !state.loading,
                ) { presenter.toggle(scope) }
                if (detail?.complete == true && !state.loading && !state.busy && !event.canceled &&
                    (!event.completionReported || !event.completionKnown || event.completionPermission in
                        listOf(CompletionPermission.Missing, CompletionPermission.Unspecified, CompletionPermission.Invalid))
                ) {
                    CalendarAction(stringResource(R.string.action_calendar_retry), { scope.launch { presenter.load() } })
                }
            }
            HorizontalDivider()
            if (draft != null && event.through != event.occurrence) {
                if (event.allDay) Line(CompoundIcons.Time()) { Text(stringResource(R.string.screen_calendar_all_day)) }
                TimeLine(stringResource(R.string.screen_calendar_start), draft.from, dates, draft.allDay)
                TimeLine(stringResource(R.string.screen_calendar_end), draft.to, dates, draft.allDay)
            } else {
                Line(CompoundIcons.Time()) {
                    Column {
                        Text(dates.header(event.occurrence))
                        if (event.through != event.occurrence) Text(dates.header(event.through))
                        val hours = if (event.allDay) {
                            stringResource(R.string.screen_calendar_all_day)
                        } else {
                            stringResource(
                                R.string.screen_calendar_range,
                                dates.digits(event.start.toString().take(5)),
                                dates.digits(event.finish.toString().take(5)),
                            )
                        }
                        Text(hours)
                    }
                }
            }
            if (event.recurring) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(null, Modifier.size(22.dp), ElementTheme.colors.iconSecondary, resourceId = R.drawable.calendar_repeat)
                    Column {
                        Text(stringResource(R.string.screen_calendar_repetition), style = ElementTheme.typography.fontBodyMdMedium)
                        draft?.rule?.let {
                            Text(it.pattern(dates, event.occurrence))
                            Text(it.ending(dates), color = ElementTheme.colors.textSecondary)
                        }
                    }
                }
            }
            state.error?.let { problem ->
                Problem(problem, if (detail?.complete != true) ({ scope.launch { presenter.load() } }) else null)
            }
            if (detail != null) {
                if (!detail.complete && !event.canceled && state.error == null) {
                    Problem(R.string.error_calendar_details) { scope.launch { presenter.load() } }
                }
                detail.creator?.let {
                    HorizontalDivider()
                    Line(CompoundIcons.User()) {
                        GuestAvatar(it)
                        Column {
                            Text(it.display)
                            Text(
                                stringResource(R.string.screen_calendar_organizer),
                                color = ElementTheme.colors.textSecondary,
                                style = ElementTheme.typography.fontBodySmRegular
                            )
                        }
                    }
                }
                val people = detail.draft.guests.values.filterNot { it.name == detail.creator?.name }
                if (people.isNotEmpty()) {
                    Line(CompoundIcons.UserAdd(), { expanded = !expanded }) {
                        Text(stringResource(R.string.screen_calendar_guests) + " (" + dates.digits(people.size) + ")", Modifier.weight(1f))
                        if (people.size > 3) Icon(null, imageVector = if (expanded) CompoundIcons.ChevronUp() else CompoundIcons.ChevronDown())
                    }
                    GuestChips(if (expanded) people else people.take(3))
                }
                if (detail.personal) {
                    HorizontalDivider()
                    Line(CompoundIcons.Notifications(), { if (!state.busy) state.panel = Panel.Reminder }) {
                        Text(
                            if (detail.reminderKnown) reminderLabel(detail.draft.reminder, dates) else stringResource(R.string.screen_calendar_unknown_reminder)
                        )
                    }
                }
                detail.draft.description?.takeIf(String::isNotBlank)?.let {
                    HorizontalDivider()
                    Line(CompoundIcons.ListView()) { SelectionContainer { Text(it) } }
                }
            }
        }
    }
}

internal fun EventDraft.deviceIntent(): Intent {
    val zone = if (allDay) ZoneOffset.UTC else ZoneId.systemDefault()
    val exclusive = if (allDay) to.toLocalDate().plusDays(1).atStartOfDay() else to
    return Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE, title)
        .putExtra(CalendarContract.Events.DESCRIPTION, description)
        .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, from.atZone(zone).toInstant().toEpochMilli())
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, exclusive.atZone(zone).toInstant().toEpochMilli())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EventActions(presenter: CalendarEventPresenter, dates: CalendarDates, scope: kotlinx.coroutines.CoroutineScope) {
    val state = presenter.state
    val context = LocalContext.current
    if (state.panel == Panel.Retry) {
        val date = state.uncertain?.from?.toLocalDate() ?: return
        SimpleModalBottomSheet(dates.header(date), state::back) {
            Text(stringResource(R.string.error_calendar_create_unknown))
            CalendarAction(stringResource(R.string.screen_calendar_review)) { scope.launch { presenter.review() } }
            state.error?.let { Problem(it) }
            state.reviewed?.let { day ->
                if (day.incomplete) Problem(R.string.error_calendar_partial)
                if (!day.incomplete && day.events.isEmpty()) Text(stringResource(R.string.screen_calendar_empty))
                for (event in day.events) {
                    val time = if (event.allDay) stringResource(R.string.screen_calendar_all_day) else dates.digits(event.start.toString().take(5))
                    Text(stringResource(R.string.screen_calendar_join, time, event.title))
                }
            }
            Text(stringResource(R.string.screen_calendar_duplicate_warning))
            CalendarAction(stringResource(R.string.screen_calendar_cancel), state::back)
            Commit(stringResource(R.string.screen_calendar_resubmit), true, state.busy) { presenter.save(scope, confirmed = true) }
        }
        return
    }
    if (state.panel == Panel.Discard) {
        SimpleModalBottomSheet(stringResource(R.string.screen_calendar_discard), state::back) {
            Text(stringResource(R.string.screen_calendar_discard_text))
            CalendarAction(stringResource(R.string.screen_calendar_continue_edit), state::back)
            Commit(stringResource(R.string.screen_calendar_discard), true, destructive = true, click = state::discard)
        }
        return
    }
    val detail = state.details ?: return
    if (state.panel == Panel.Actions) {
        SimpleModalBottomSheet(stringResource(R.string.screen_calendar_actions), state::back) {
            Line(CompoundIcons.Calendar(), {
                state.back()
                try {
                    context.startActivity(detail.draft.deviceIntent())
                } catch (_: ActivityNotFoundException) {
                    state.error = R.string.error_calendar_export
                } catch (_: SecurityException) {
                    state.error = R.string.error_calendar_export
                }
            }) {
                Column {
                    Text(stringResource(R.string.screen_calendar_export))
                    if (detail.meeting.recurring) {
                        Text(
                            stringResource(R.string.screen_calendar_export_one),
                            color = ElementTheme.colors.textSecondary,
                            style = ElementTheme.typography.fontBodySmRegular
                        )
                    }
                }
            }
            if (detail.allowedDeleteScopes.isNotEmpty()) {
                Line(CompoundIcons.Delete(), { state.panel = Panel.Delete }) {
                    Text(stringResource(R.string.screen_calendar_delete), color = ElementTheme.colors.textCriticalPrimary)
                }
            }
        }
    } else if (!detail.meeting.recurring && state.panel == Panel.Delete) {
        SimpleModalBottomSheet(stringResource(R.string.screen_calendar_delete), state::back) {
            Text(stringResource(R.string.screen_calendar_delete_normal, detail.meeting.title))
            val target = detail.allowedDeleteScopes.singleOrNull()
            FlowRow {
                CalendarAction(stringResource(R.string.screen_calendar_cancel), state::back)
                Commit(stringResource(R.string.screen_calendar_delete), target != null, destructive = true) {
                    target?.let { presenter.delete(scope, it) }
                }
            }
        }
    } else {
        val deleting = state.panel == Panel.Delete
        ModalBottomSheet(
            onDismissRequest = state::back,
            scrollable = false,
            sheetState = rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            ),
        ) {
            val changedRule = !deleting && state.draft?.rule?.canonical() != detail.draft.rule?.canonical()
            ScopeContent(detail, deleting, dates, changedRule, state::back) {
                if (deleting) presenter.delete(scope, it) else presenter.save(scope, it)
            }
        }
    }
}

@Composable
internal fun ScopeContent(
    detail: EventDetails,
    deleting: Boolean,
    dates: CalendarDates,
    changedRule: Boolean,
    cancel: () -> Unit,
    confirm: (EventScope) -> Unit,
) {
    var target by remember(detail.meeting.key, deleting, changedRule) { mutableStateOf(detail.allowedDeleteScopes.singleOrNull()) }
    val colors = ElementTheme.colors
    val fonts = ElementTheme.typography
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        Text(
            stringResource(if (deleting) R.string.screen_calendar_delete_scope else R.string.screen_calendar_edit_scope),
            modifier = Modifier.semantics { heading() },
            style = fonts.fontBodyLgMedium,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                detail.meeting.title,
                modifier = Modifier.weight(1f, fill = false),
                style = fonts.fontBodySmRegular,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(dates.full(detail.meeting.occurrence), style = fonts.fontBodySmRegular, color = colors.textSecondary, maxLines = 1)
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).selectableGroup()) {
            if (changedRule) {
                Text(stringResource(R.string.screen_calendar_rule_change), style = fonts.fontBodySmRegular, color = colors.textSecondary)
            }
            for (option in EventScope.entries) {
                if (changedRule && option == EventScope.Single) continue
                val label = when (option) {
                    EventScope.Single -> R.string.screen_calendar_single
                    EventScope.Following -> R.string.screen_calendar_following
                    EventScope.All -> R.string.screen_calendar_series
                }
                val selected = target == option
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .background(if (selected) colors.bgAccentRest.copy(alpha = 0.09f) else Color.Transparent, RoundedCornerShape(12.dp))
                        .calendarSelect(selected, role = androidx.compose.ui.semantics.Role.RadioButton) { target = option }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected, onClick = null, modifier = Modifier.size(20.dp))
                    Text(stringResource(label), style = fonts.fontBodyMdRegular)
                }
            }
        }
        val warning = when {
            deleting && target == EventScope.All -> R.string.screen_calendar_delete_all
            deleting && target == EventScope.Following -> R.string.screen_calendar_delete_future
            else -> null
        }
        if (warning != null) {
            Text(stringResource(warning), Modifier.padding(top = 8.dp), color = colors.textCriticalPrimary, style = fonts.fontBodySmRegular)
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ScopeButton(
                label = if (deleting) R.string.screen_calendar_delete else R.string.screen_calendar_confirm,
                background = if (deleting) colors.bgCriticalPrimary else colors.bgAccentRest,
                foreground = compoundColorsLight.textOnSolidPrimary,
                modifier = Modifier.weight(1f),
                enabled = target != null,
            ) { target?.let(confirm) }
            ScopeButton(R.string.screen_calendar_cancel, colors.bgSubtleSecondary, colors.textPrimary, Modifier.weight(1f), click = cancel)
        }
    }
}

@Composable
private fun ScopeButton(label: Int, background: Color, foreground: Color, modifier: Modifier, enabled: Boolean = true, click: () -> Unit) {
    val action = if (enabled) Modifier.calendarClick(onClick = click) else Modifier.semantics(mergeDescendants = true) { disabled() }
    Box(
        modifier.heightIn(min = 48.dp)
            .background(if (enabled) background else background.copy(alpha = 0.38f), RoundedCornerShape(12.dp))
            .then(action).padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(label), color = foreground, style = ElementTheme.typography.fontBodyMdMedium, textAlign = TextAlign.Center)
    }
}
