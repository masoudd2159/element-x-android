/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import java.time.DayOfWeek
import java.time.LocalDate

internal enum class EventExample {
    Empty,
    Filled,
    Editing,
    Details,
    Series,
    Weekly,
    Participants,
    Reminders,
    Delete,
    Dates,
    Months,
    Years,
    EditScope,
    ChangedScope
}

internal class EventPreviewParam : PreviewParameterProvider<EventExample> {
    override val values = EventExample.entries.asSequence()
}

@PreviewsDayNight
@Preview(locale = "fa", widthDp = 360, heightDp = 720)
@Preview(locale = "fa", widthDp = 320, heightDp = 800, fontScale = 2.0625f)
@Preview(locale = "en", widthDp = 412, heightDp = 840, fontScale = 1.375f)
@Composable
internal fun CalendarEventPreview(@PreviewParameter(EventPreviewParam::class) example: EventExample) = ElementPreview {
    val dates = CalendarDates(LocalConfiguration.current.locales[0])
    val date = LocalDate.of(2026, 12, 30)
    val guest = Guest("sara", "سارا رضایی")
    val rule = Rule(Frequency.Weekly, "2", setOf(DayOfWeek.SATURDAY, DayOfWeek.WEDNESDAY), "8")
    val type = AgendaType(1, "جلسه داخل شرکت", 0xff198456.toInt(), null)
    val recurring = example != EventExample.Details
    val draft = EventDraft(
        date.atTime(10, 0),
        date.atTime(11, 0),
        "برنامه‌ریزی هفته",
        "مرور برنامهٔ تیم و تقسیم کار",
        type.number,
        mapOf(guest.name to guest),
        15,
        rule.takeIf { recurring },
    )
    val meeting = Meeting(
        "preview",
        draft.title,
        draft.start.toLocalTime(),
        draft.end.toLocalTime(),
        date,
        date,
        type.title,
        type.color,
        Role.Organizer,
        completed = false,
        canceled = false,
        recurring = recurring,
    )
    val details = EventDetails(meeting, draft, Guest("ali", "علی"), null, true, true, EventScope.Single, true)
    val presenter = remember(example) {
        CalendarEventPresenter().apply {
            state.types = listOf(type)
            state.guests = draft.guests
            if (example != EventExample.Empty && example != EventExample.Filled) {
                state.open(meeting)
                state.details = details
            }
            state.edit(if (example == EventExample.Empty) EventDraft(draft.start, draft.end, type = type.number) else draft)
        }
    }
    when (example) {
        EventExample.Empty, EventExample.Filled, EventExample.Editing -> EventEditor(presenter, checkNotNull(presenter.state.draft), dates)
        EventExample.Details, EventExample.Series -> EventDetailsView(presenter, meeting, dates) {}
        EventExample.Weekly -> CustomRule(presenter.state, rule, dates, draft, PickerContext(date))
        EventExample.Participants -> ParticipantPicker(presenter)
        EventExample.Reminders -> Column { ReminderOptions(15, dates) {} }
        EventExample.Dates, EventExample.Months, EventExample.Years -> Column {
            val level = when (example) {
                EventExample.Months -> PickerLevel.Months
                EventExample.Years -> PickerLevel.Years
                else -> PickerLevel.Days
            }
            DateGrid(date, dates, PickerContext(date), level, {}, {})
        }
        EventExample.Delete, EventExample.EditScope, EventExample.ChangedScope -> {
            ScopeContent(details, example == EventExample.Delete, dates, example == EventExample.ChangedScope, {}) {}
        }
    }
}
