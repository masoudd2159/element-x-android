/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

class CalendarDashboardViewTest : RobolectricTest() {
    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun dashboardActions() = runAndroidComposeUiTest {
        val date = LocalDate.parse("2025-03-21")
        val events = mutableListOf<CalendarDashboardEvent>()
        setSafeContent {
            ElementPreview {
                CalendarDashboardView(CalendarDashboardState(date, date, emptyMap(), loading = false, eventSink = { events.add(it) }))
            }
        }
        onNodeWithText("No events for this day.").assertIsDisplayed()
        onNodeWithText("30").performClick()
        onNodeWithText("Today").performClick()
        runOnIdle {
            assertThat(events).containsExactly(CalendarDashboardEvent.Select(date.minusDays(1)), CalendarDashboardEvent.Today).inOrder()
        }
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w320dp-h640dp-night-mdpi")
    fun persianErrorAndRetry() = runAndroidComposeUiTest {
        val date = LocalDate.parse("2025-03-21")
        var refresh = false
        setSafeContent {
            ElementPreview {
                CalendarDashboardView(
                    CalendarDashboardState(date, date, loading = false, error = R.string.error_calendar_network) {
                        refresh = it == CalendarDashboardEvent.Refresh
                    },
                )
            }
        }
        onNodeWithText("۱").assertIsDisplayed()
        onNodeWithText("تلاش دوباره").performClick()
        runOnIdle { assertThat(refresh).isTrue() }
    }

    @Test
    @Config(qualifiers = "en-w320dp-h640dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun largeTextAndMultiDayLabels() = runAndroidComposeUiTest {
        val date = LocalDate.parse("2025-03-21")
        val meeting = Meeting(
            key = "a",
            title = "عنوان طولانی رویداد برای نمایش در فهرست برنامه روز ".repeat(8),
            start = LocalTime.of(22, 0),
            finish = LocalTime.of(9, 0),
            first = date,
            last = date.plusDays(1),
            type = null,
            color = null,
            role = null,
            completed = true,
            canceled = true,
            recurring = false,
        )
        val day = Day(false, listOf("Occasion A", "Occasion B"), listOf(meeting))
        setSafeContent {
            ElementPreview {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.6f)) {
                    CalendarDashboardView(CalendarDashboardState(date, date.plusDays(1), mapOf(date to day), loading = false))
                }
            }
        }
        onNodeWithText("Daily overview").assertIsSelected()
        onNodeWithText("Calendar").assertIsEnabled()
        onNodeWithText("Events").assertIsEnabled()
        onNodeWithText("Occasions").assertIsDisplayed().performClick()
        onNodeWithText("Occasion B").performScrollTo().assertIsDisplayed()
        onNodeWithText("Close").performClick()
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(meeting.title, useUnmergedTree = true).performScrollTo().performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            assertThat(it(layouts)).isTrue()
        }
        // Large text gets three lines before truncating an exceptionally long title.
        assertThat(layouts.single().lineCount).isEqualTo(3)
        assertThat(layouts.single().isLineEllipsized(0)).isFalse()
        assertThat(layouts.single().isLineEllipsized(2)).isTrue()
        onNodeWithText("22:00").performScrollTo().assertIsDisplayed()
        onNodeWithText("24:00").assertIsDisplayed()
        onNodeWithText("09:00").assertDoesNotExist()
        onNodeWithText("Starts").assertDoesNotExist()
        onNodeWithText("Cancelled", substring = true).assertDoesNotExist()
        onNodeWithText(meeting.title).performClick()
        onNodeWithText("Cancelled", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun fiveViewsAndReturnToOverview() = runAndroidComposeUiTest {
        val date = LocalDate.parse("2025-03-21")
        setSafeContent {
            ElementPreview {
                val selection = remember { CalendarSelection() }
                val mode = selection.mode.takeIf { selection.tab == CalendarTab.Calendar }
                val anchor = selection.date ?: date
                CalendarDashboardView(
                    CalendarDashboardState(anchor, date, emptyMap(), loading = false, mode = mode, range = selection.range(anchor)) {
                        when (it) {
                            is CalendarDashboardEvent.Tab -> selection.tab = it.tab
                            is CalendarDashboardEvent.Mode -> selection.mode = it.mode
                            is CalendarDashboardEvent.Page -> selection.page(it.delta, date)
                            is CalendarDashboardEvent.Month -> selection.openMonth(it.month, date)
                            else -> error("Unexpected action")
                        }
                    },
                )
            }
        }
        onNodeWithText("Calendar").performClick()
        onNodeWithText("Farvardin 1404").assertIsDisplayed()
        onNodeWithContentDescription("Next period").performClick()
        onNodeWithText("Ordibehesht 1404").assertIsDisplayed()
        for ((from, to) in listOf("Month" to "Day", "Day" to "Three days", "Three days" to "Week", "Week" to "Year")) {
            onNodeWithText(from).performClick()
            onNodeWithText(to).performScrollTo().performClick()
            waitForIdle()
        }
        onNodeWithContentDescription("Farvardin, Today").performClick()
        onNodeWithText("Farvardin 1404").assertIsDisplayed()
        onNodeWithText("Calendar").assertIsSelected()
        onNodeWithText("Daily overview").performClick()
        onNodeWithText("Daily overview").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "en-w320dp-h640dp-night-mdpi")
    fun timedBlockOpensSummaryWithoutSelectingAnotherDate() = runAndroidComposeUiTest {
        val date = LocalDate.parse("2025-03-21")
        val meeting = Meeting(
            "occurrence",
            "Review",
            LocalTime.of(9, 0),
            LocalTime.of(10, 0),
            date,
            date,
            "Planning",
            null,
            Role.Invitee,
            completed = false,
            canceled = false,
            recurring = true,
        )
        val day = Day(false, emptyList(), listOf(meeting))
        val actions = mutableListOf<CalendarDashboardEvent>()
        setSafeContent {
            ElementPreview {
                CalendarDashboardView(
                    CalendarDashboardState(
                        date,
                        date.minusDays(4),
                        mapOf(date to day),
                        loading = false,
                        mode = CalendarMode.Three,
                        range = date.minusDays(1)..date.plusDays(1),
                    ) { actions.add(it) },
                )
            }
        }
        onNodeWithContentDescription("Review, 09:00 – 10:00").assertIsDisplayed().performClick()
        onNodeWithText("Planning", substring = true).assertIsDisplayed()
        onNodeWithContentDescription("Show in calendar").performClick()
        runOnIdle { assertThat(actions).containsExactly(CalendarDashboardEvent.OpenDay(date, LocalTime.of(9, 0))) }
    }

    private val anchor = LocalDate.parse("2025-03-21")
    private val timed = Meeting(
        "timed",
        "Planning",
        LocalTime.of(9, 15),
        LocalTime.of(10, 30),
        anchor,
        anchor,
        "Meeting",
        null,
        Role.Organizer,
        completed = true,
        canceled = false,
        recurring = false,
        participantCount = 1,
        eventId = "11111111-1111-1111-1111-111111111111",
    )

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun dashboardClipsEachDayAndPreservesOriginalDetails() = runAndroidComposeUiTest {
        val last = anchor.plusDays(2)
        val span = timed.copy(start = LocalTime.of(22, 0), finish = LocalTime.of(9, 0), last = last)
        val selected = mutableStateOf(anchor)
        val day = Day(false, emptyList(), listOf(span))
        setSafeContent {
            ElementPreview {
                CalendarDashboardView(CalendarDashboardState(selected.value, anchor, mapOf(selected.value to day), loading = false))
            }
        }
        onNodeWithText("22:00").assertIsDisplayed()
        onNodeWithText("24:00").assertIsDisplayed()
        runOnIdle { selected.value = anchor.plusDays(1) }
        onNodeWithText("All day").assertIsDisplayed()
        onNodeWithText("22:00").assertDoesNotExist()
        onNodeWithText("09:00").assertDoesNotExist()
        runOnIdle { selected.value = last }
        onNodeWithText("00:00").assertIsDisplayed()
        onNodeWithText("09:00").assertIsDisplayed()
        onNodeWithText("Planning").performClick()
        onNodeWithText("22:00", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w360dp-h720dp-notnight-mdpi")
    fun midnightBoundaryUsesPersianDigits() = runAndroidComposeUiTest {
        val meeting = timed.copy(last = anchor.plusDays(1), finish = LocalTime.MIDNIGHT)
        val day = Day(false, emptyList(), listOf(meeting))
        setSafeContent {
            ElementPreview {
                CalendarDashboardView(CalendarDashboardState(anchor, anchor, mapOf(anchor to day), loading = false))
            }
        }
        onNodeWithText("۰۹:۱۵").assertIsDisplayed()
        onNodeWithText("۲۴:۰۰").assertIsDisplayed()
        onNodeWithText("۰۰:۰۰").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun dashboardCompletionIsIndependentAndMetadataRemainsInDetails() = runAndroidComposeUiTest {
        val repeating = timed.copy(
            key = "another",
            title = "Review",
            eventId = "another",
            recurring = true,
            start = LocalTime.of(11, 0),
            finish = LocalTime.NOON,
            role = Role.Invitee,
            participantCount = 4,
            completed = false,
            type = "Workshop",
        )
        val day = Day(false, emptyList(), listOf(timed, repeating))
        val actions = mutableListOf<CalendarDashboardEvent>()
        setSafeContent {
            ElementPreview {
                CalendarDashboardView(CalendarDashboardState(anchor, anchor, mapOf(anchor to day), loading = false) { actions.add(it) })
            }
        }
        onNodeWithContentDescription("Recurring").assertDoesNotExist()
        onNodeWithContentDescription("One participant").assertDoesNotExist()
        onNodeWithContentDescription("4 participants").assertDoesNotExist()
        onNodeWithText("Organiser", substring = true).assertDoesNotExist()
        onNodeWithText("Invited", substring = true).assertDoesNotExist()
        val time = onNodeWithText("09:15", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val title = onNodeWithText("Planning", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val type = onNodeWithText("Meeting", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertThat(time.right).isLessThan(title.left)
        assertThat(title.left).isEqualTo(type.left)
        onNodeWithContentDescription("Completion of Planning").assertIsOn().assertIsEnabled().performClick()
        onNodeWithContentDescription("Completion of Review").assertIsNotEnabled()
        runOnIdle { assertThat(actions).containsExactly(CalendarDashboardEvent.Toggle(timed)) }
        onNodeWithText("Workshop").performClick()
        onNodeWithText("Invited", substring = true).assertIsDisplayed()
        onNodeWithText("4 participants", substring = true).assertIsDisplayed()
        onNodeWithText("Event recurrence").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w360dp-h720dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun persianDashboardAlignsAllDayWithTimedAndKeepsPendingDisabled() = runAndroidComposeUiTest {
        val allDay = timed.copy(key = "all", eventId = "all", title = "همایش", start = null, finish = null, type = null)
        val day = Day(false, emptyList(), listOf(allDay, timed))
        setSafeContent {
            ElementPreview {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    CalendarDashboardView(
                        CalendarDashboardState(anchor, anchor, mapOf(anchor to day), loading = false, pending = setOf(timed.target)),
                    )
                }
            }
        }
        val time = onNodeWithText("۰۹:۱۵", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val title = onNodeWithText("Planning", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val other = onNodeWithText("همایش", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertThat(time.left).isGreaterThan(title.right)
        assertThat(title.right).isEqualTo(other.right)
        onNodeWithText("تمام‌روز").assertIsDisplayed()
        onNodeWithText("۱۰:۳۰").assertIsDisplayed()
        onNodeWithContentDescription("وضعیت انجام Planning").assertIsNotEnabled()
        onNodeWithText("برگزارکننده", substring = true).assertDoesNotExist()
        onNodeWithText("Planning").performClick()
        onNodeWithText("برگزارکننده", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun monthlyCountOpensAgendaWithSegmentAndMetadata() = runAndroidComposeUiTest {
        val meeting = timed.copy(last = anchor.plusDays(1), canceled = true, recurring = true)
        val other = timed.copy(key = "second", title = "Other", start = LocalTime.NOON, finish = LocalTime.of(13, 0), role = null, participantCount = 3)
        val day = Day(false, emptyList(), listOf(meeting, other))
        val dates = CalendarDates(Locale.UK)
        val state = CalendarDashboardState(
            anchor,
            anchor,
            mapOf(anchor to day),
            loading = false,
            mode = CalendarMode.Month,
            range = dates.month(anchor).grid,
        ) { error("Preview should not select a date") }
        setSafeContent { ElementPreview { CalendarDashboardView(state) } }
        onNodeWithText("Daily overview").assertIsEnabled()
        onNodeWithText("Planning").assertDoesNotExist()
        onNodeWithContentDescription("Completion of Planning").assertDoesNotExist()
        onNode(hasText("2") and hasAnyAncestor(hasContentDescription(dates.header(anchor), substring = true))).performClick()
        onNodeWithText("Starts").assertDoesNotExist()
        onNodeWithText("09:15").assertIsDisplayed()
        onNodeWithText("24:00").assertIsDisplayed()
        onNodeWithText("10:30").assertDoesNotExist()
        onNodeWithText("Cancelled", substring = true).assertDoesNotExist()
        onNodeWithText("Organiser", substring = true).assertDoesNotExist()
        onNodeWithContentDescription("Recurring").assertDoesNotExist()
        onNodeWithContentDescription("One participant").assertDoesNotExist()
        onNodeWithText("Planning").performClick()
        onNodeWithText("Event details").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun monthlyGridFillsHeightAndSeparatesCellAndPreviewClicks() = runAndroidComposeUiTest {
        val dates = CalendarDates(Locale.UK)
        val range = dates.month(anchor).grid
        val actions = mutableListOf<CalendarDashboardEvent>()
        val sheets = mutableListOf<CalendarSheet>()
        val day = Day(false, emptyList(), listOf(timed))
        val state = CalendarDashboardState(
            anchor,
            anchor,
            mapOf(anchor to day),
            loading = false,
            mode = CalendarMode.Month,
            range = range,
        ) { actions.add(it) }
        setSafeContent {
            ElementPreview {
                Box(Modifier.size(350.dp, 500.dp)) { MonthView(state, dates) { sheets.add(it) } }
            }
        }
        fun cell(date: LocalDate) = onNodeWithContentDescription(dates.header(date), substring = true)
        val first = cell(range.start).fetchSemanticsNode().boundsInRoot
        val last = cell(range.endInclusive).fetchSemanticsNode().boundsInRoot
        assertThat(first.width).isEqualTo(50f)
        assertThat(first.height).isGreaterThan(70f)
        assertThat(last.height).isWithin(1f).of(first.height)
        assertThat(last.bottom).isEqualTo(500f)
        onNodeWithText("No events for this day.").assertDoesNotExist()
        onNodeWithText("Planning").assertIsDisplayed().performClick()
        runOnIdle {
            assertThat(actions).isEmpty()
            assertThat(sheets).containsExactly(CalendarSheet.Summary(anchor, timed.key))
        }
        val preview = onNodeWithText("Planning").fetchSemanticsNode().boundsInRoot
        val bounds = cell(anchor).fetchSemanticsNode().boundsInRoot
        val dateHeight = 26f
        val gap = 6f
        val topInset = preview.top - bounds.top - dateHeight - gap
        assertThat(bounds.bottom - preview.bottom).isWithin(2f).of(topInset)
        cell(anchor).performTouchInput { click(Offset(3f, height - 1f)) }
        cell(range.endInclusive).performTouchInput { click(Offset(width - 2f, height - 2f)) }
        runOnIdle {
            assertThat(actions).containsExactly(CalendarDashboardEvent.Select(anchor), CalendarDashboardEvent.Select(range.endInclusive)).inOrder()
            actions.clear()
        }
        cell(range.start).performTouchInput { longClick() }
        runOnIdle {
            assertThat(actions).containsExactly(CalendarDashboardEvent.Select(range.start), CalendarDashboardEvent.Tab(CalendarTab.DailyDashboard)).inOrder()
            assertThat(sheets).hasSize(1)
        }
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w320dp-h640dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun monthlyCompactRtlKeepsLastRowAndLocalisedCountReachable() = runAndroidComposeUiTest {
        val dates = CalendarDates(Locale.forLanguageTag("fa"))
        val date = dates.fromPersian(1404, 2, 1)
        val range = dates.month(date).grid
        val last = range.endInclusive
        val day = Day(true, listOf("مناسبت"), listOf(timed, timed.copy(key = "other")))
        val actions = mutableListOf<CalendarDashboardEvent>()
        val state = CalendarDashboardState(
            date,
            date,
            mapOf(last to day),
            loading = false,
            mode = CalendarMode.Month,
            range = range,
        ) { actions.add(it) }
        setSafeContent {
            ElementPreview {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, LocalDensity provides Density(1f, 1.6f)) {
                    Box(Modifier.size(320.dp, 230.dp)) { MonthView(state, dates) { error("Unexpected sheet") } }
                }
            }
        }
        val label = hasContentDescription(dates.header(last), substring = true)
        val cell = onNode(label).performScrollTo().assertIsDisplayed()
        assertThat(cell.fetchSemanticsNode().boundsInRoot.left).isEqualTo(0f)
        onNode(hasText("۲") and hasAnyAncestor(label)).assertIsDisplayed()
        cell.performTouchInput { click(Offset(4f, 5f)) }
        runOnIdle { assertThat(actions).containsExactly(CalendarDashboardEvent.Select(last)) }
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun longPressCreatesOnPressedDayWithoutShortClick() = runAndroidComposeUiTest {
        val date = LocalDate.parse("2025-03-21")
        val actions = mutableListOf<CalendarDashboardEvent>()
        setSafeContent {
            ElementPreview {
                CalendarDashboardView(CalendarDashboardState(date, date, emptyMap(), loading = false) { actions.add(it) })
            }
        }
        onNodeWithText("30").performTouchInput { longClick() }
        runOnIdle { assertThat(actions).containsExactly(CalendarDashboardEvent.CreateOnDate(date.minusDays(1))) }
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w360dp-h800dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun persianDashboardScalesTimeAndTitleWithoutOverlap() = runAndroidComposeUiTest {
        val scale = mutableStateOf(0.75f)
        val event = timed.copy(title = "آموزش", type = "جلسه")
        val day = Day(false, emptyList(), listOf(event))
        val state = CalendarDashboardState(anchor, anchor, mapOf(anchor to day), loading = false)
        setSafeContent {
            ElementPreview {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, LocalDensity provides Density(1f, scale.value)) {
                    CalendarDashboardView(state)
                }
            }
        }
        var previous = 0f
        for (factor in listOf(0.75f, 1f, 1.375f, 1.3f * 1.375f, 1.5f * 1.375f, 2f * 1.375f)) {
            runOnIdle { scale.value = factor }
            val title = onNodeWithText(event.title, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            val time = onNodeWithText("۰۹:۱۵", useUnmergedTree = true)
            val bounds = title.fetchSemanticsNode().boundsInRoot
            assertThat(bounds.height).isGreaterThan(previous)
            previous = bounds.height
            assertThat(time.fetchSemanticsNode().boundsInRoot.left).isGreaterThan(bounds.right)
            for (node in listOf(title, time)) {
                val result = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertThat(it(result)).isTrue() }
                assertThat(result.single().hasVisualOverflow).isFalse()
            }
        }
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w320dp-h800dp-night-mdpi")
    fun persianDashboardWeekSwipeAtLargeScale() = runAndroidComposeUiTest {
        val actions = mutableListOf<LocalDate>()
        setSafeContent {
            ElementPreview {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, LocalDensity provides Density(1f, 1.5f * 22 / 16)) {
                    CalendarDashboardView(CalendarDashboardState(anchor, anchor, emptyMap(), loading = false) {
                        if (it is CalendarDashboardEvent.Select) actions.add(it.date)
                    })
                }
            }
        }
        val dates = CalendarDates(Locale.forLanguageTag("fa-IR"))
        val middle = anchor.week().start.plusDays(3)
        val y = onNodeWithContentDescription(dates.header(middle), substring = true).fetchSemanticsNode().boundsInRoot.center.y
        onRoot().performTouchInput { swipe(Offset(12f, y), Offset(310f, y), 350) }
        runOnIdle { assertThat(actions).containsExactly(anchor.plusWeeks(1)) }
    }
}
