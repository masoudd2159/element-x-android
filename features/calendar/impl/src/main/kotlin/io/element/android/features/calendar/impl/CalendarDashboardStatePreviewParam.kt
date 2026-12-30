/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import java.time.LocalDate
import java.time.LocalTime

internal class CalendarDashboardStatePreviewParam : PreviewParameterProvider<CalendarDashboardState> {
    private val date = LocalDate.of(2027, 1, 4)
    private val state = CalendarDashboardState(date, date.plusDays(1))
    private val event = Meeting(
        "1",
        "هماهنگی تیم",
        LocalTime.of(9, 0),
        LocalTime.of(10, 0),
        date,
        date,
        "جلسه",
        0xff2466de.toInt(),
        Role.Invitee,
        completed = true,
        canceled = false,
        recurring = false,
        eventId = "11111111-1111-1111-1111-111111111111",
        participantCount = 1,
    )
    private val day = Day(
        false,
        listOf("روز پژوهش", "آغاز هفتهٔ آموزش و همکاری گروهی"),
        listOf(event, event.copy(
            key = "2",
            eventId = "2",
            title = "Planning and reviewing next quarter’s engineering goals",
            completed = false,
            recurring = true,
            participantCount = 4,
        )),
    )
    private fun loaded(value: Day) = state.copy(dashboard = mapOf(date to value), loading = false)

    override val values = sequenceOf(
        loaded(day),
        state,
        state.copy(error = R.string.error_calendar_network, loading = false),
        state.copy(dashboard = emptyMap(), loading = false),
        loaded(day.copy(events = emptyList(), holiday = true)),
        loaded(day.copy(occasions = emptyList())),
        loaded(day).copy(loading = true),
        loaded(day.copy(events = listOf(event.copy(last = date.plusDays(1), canceled = true)))),
        loaded(day.copy(events = listOf(event.copy(first = date.minusDays(1), occurrence = date.minusDays(1), last = date.plusDays(1))))),
        loaded(day.copy(events = listOf(event.copy(first = date.minusDays(1), occurrence = date.minusDays(1))))),
        loaded(day.copy(incomplete = true)),
        loaded(day).copy(pending = setOf(event.eventId)),
        loaded(day).copy(failed = setOf(event.eventId)),
    ) + CalendarMode.entries.asSequence().map { mode ->
        val selection = CalendarSelection().apply {
            tab = CalendarTab.Calendar
            this.mode = mode
        }
        loaded(day).copy(tab = CalendarTab.Calendar, mode = mode, range = selection.range(date), minute = 555f)
    } + sequenceOf(
        loaded(day.copy(events = listOf(
            event.copy(key = "all", eventId = "all", title = "همایش سالانه", start = null, finish = null, completed = false),
            event,
            event.copy(key = "repeat", eventId = "repeat", recurring = true, participantCount = 8, completed = false, type = null),
        ))),
        agendaPreview(day.events),
        agendaPreview(emptyList()),
    )

    private fun agendaPreview(events: List<Meeting>): CalendarDashboardState {
        val selection = AgendaSelection()
        val window = AgendaWindow(selection.query, date).apply {
            past = Boundary(-1, loading = false, end = true)
            future = Boundary(0, loading = false, end = true)
            restoring = false
            pages = mapOf(-1 to AgendaPage(emptyList(), 0), 0 to AgendaPage(events, events.size))
            content = groupAgenda(pages, query, date)
        }
        return state.copy(tab = CalendarTab.Events, agenda = CalendarAgendaPresenter(null, selection, window))
    }
}

@PreviewsDayNight
@Preview(locale = "fa", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(locale = "fa", uiMode = Configuration.UI_MODE_NIGHT_NO)
@Preview(locale = "en", fontScale = 1.6f)
@Composable
internal fun CalendarDashboardPreview(@PreviewParameter(CalendarDashboardStatePreviewParam::class) state: CalendarDashboardState) = ElementPreview {
    CalendarDashboardView(state)
}

internal class AgendaSearchPreviewParam : PreviewParameterProvider<String> {
    override val values = sequenceOf("", "جلسهٔ تیم", "Planning جلسه")
}

@PreviewsDayNight
@Preview(locale = "fa", widthDp = 320)
@Composable
internal fun AgendaSearchPreview(@PreviewParameter(AgendaSearchPreviewParam::class) text: String) = ElementPreview {
    val selection = androidx.compose.runtime.remember(text) {
        AgendaSelection().apply {
            search = true
            this.text = text
        }
    }
    AgendaToolbar("", CalendarAgendaPresenter(null, selection))
}

@PreviewsDayNight
@Preview(locale = "fa", widthDp = 320, heightDp = 340, fontScale = 1.3f)
@Preview(locale = "fa", widthDp = 390, heightDp = 500, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun AgendaFilterPreview() = ElementPreview {
    val titles = listOf("جلسه داخلی شرکت", "جلسه خارج شرکت", "جلسه آنلاین", "آموزش", "ماموریت اداری", "شخصی", "مرخصی", "پروژه", "وظیفه محوله")
    AgendaFilterContent(
        AgendaQuery(type = 2, completed = false),
        titles.mapIndexed { index, title -> AgendaType(index, title, eventPreviewColors[index % eventPreviewColors.size], null) },
        null,
        {},
        androidx.compose.foundation.layout.WindowInsets(bottom = 48.dp),
    ) {}
}

private val eventPreviewColors = listOf(0xffdb8200.toInt(), 0xff008a62.toInt(), 0xff2466de.toInt(), 0xffb64174.toInt())
