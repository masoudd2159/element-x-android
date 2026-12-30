/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.math.abs

class CalendarRefinementsTest : RobolectricTest() {
    private val date = LocalDate.parse("2025-03-21")

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w411dp-h800dp-notnight-mdpi")
    fun persianToolbars() = toolbars(true)

    @Test
    @Config(qualifiers = "en-w411dp-h800dp-notnight-mdpi")
    fun englishToolbars() = toolbars(false)

    private fun toolbars(rtl: Boolean) = runAndroidComposeUiTest {
        val width = mutableIntStateOf(320)
        val scale = mutableStateOf(1f)
        setSafeContent {
            ElementPreview {
                val dates = remember { CalendarDates(if (rtl) Locale.forLanguageTag("fa") else Locale.UK) }
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, scale.value),
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    Column(Modifier.width(width.intValue.dp)) {
                        CalendarMode.entries.forEach { mode ->
                            val selection = remember(mode) {
                                CalendarSelection().apply {
                                    tab = CalendarTab.Calendar
                                    this.mode = mode
                                }
                            }
                            val state = CalendarDashboardState(date, date, mode = mode, range = selection.range(date))
                            CalendarToolbar(state, dates, mode) {}
                        }
                    }
                }
            }
        }
        for (size in listOf(320, 360, 390, 411)) {
            for (font in listOf(1f, 1.6f)) {
                runOnIdle {
                    width.intValue = size
                    scale.value = font
                }
                val actions = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }
                assertThat(actions).hasSize(20)
                var index = 0
                val centres = CalendarMode.entries.map {
                    val count = 4
                    val controls = actions.subList(index, index + count)
                    index += count
                    val centre = controls.first().center.y
                    assertThat(controls.all { it.width > 0 && abs(it.center.y - centre) <= 1f }).isTrue()
                    assertThat(controls.sortedBy { it.left }.zipWithNext().all { (a, b) -> a.right <= b.left }).isTrue()
                    assertThat(controls.first().center.x > controls.last().center.x).isEqualTo(rtl)
                    centre
                }
                assertThat(centres.zipWithNext { a, b -> b - a }.distinct()).hasSize(1)
            }
        }
    }

    @Test
    @Config(qualifiers = "en-w360dp-h640dp-notnight-mdpi")
    fun todayRestoresAlreadySelectedMonth() = runAndroidComposeUiTest {
        val focus = mutableIntStateOf(0)
        val width = mutableIntStateOf(360)
        val dates = CalendarDates(Locale.UK)
        val label = "Farvardin, ${dates.header(date)}, Today"
        setSafeContent {
            ElementPreview {
                Column(Modifier.width(width.intValue.dp).height(200.dp)) {
                    YearView(CalendarDashboardState(date, date, mode = CalendarMode.Year, focus = focus.intValue), dates)
                }
            }
        }
        for ((size, last) in listOf(360 to 3, 320 to 5, 210 to 11)) {
            runOnIdle { width.intValue = size }
            repeat(2) {
                onNode(hasScrollAction()).performScrollToIndex(last)
                onNodeWithContentDescription(label).assertDoesNotExist()
                runOnIdle { focus.intValue++ }
                waitForIdle()
                onNodeWithContentDescription(label).assertIsDisplayed()
            }
        }
    }

    @Test
    @Config(qualifiers = "en-w320dp-h640dp-notnight-mdpi")
    fun adjacentShortEventsOpenDayChooserThenSummary() = runAndroidComposeUiTest {
        val first = Meeting(
            "one",
            "Review",
            LocalTime.of(9, 0),
            LocalTime.of(9, 1),
            date,
            date,
            "Planning",
            null,
            Role.Invitee,
            completed = false,
            canceled = false,
            recurring = true,
        )
        val second = first.copy(key = "two", title = "Standup", start = first.finish, finish = LocalTime.of(9, 6), type = "Team")
        val day = Day(false, emptyList(), listOf(first, second))
        setSafeContent {
            ElementPreview {
                CalendarDashboardView(
                    CalendarDashboardState(date, date.minusDays(1), mapOf(date to day), loading = false, mode = CalendarMode.Day, range = date..date),
                )
            }
        }
        onNodeWithContentDescription("Standup, 09:01 – 09:06").assertIsDisplayed().performClick()
        onNodeWithText("Standup").assertIsDisplayed()
        onNodeWithText("Review").performClick()
        onNodeWithText("09:00 –", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun pullDownRefreshesTimelineOnlyAtTopOrFromPinnedHeader() = runAndroidComposeUiTest {
        val events = mutableListOf<CalendarDashboardEvent>()
        val minute = mutableIntStateOf(720)
        setSafeContent {
            ElementPreview {
                CalendarDashboardView(
                    CalendarDashboardState(
                        date,
                        date,
                        emptyMap(),
                        loading = false,
                        mode = CalendarMode.Three,
                        range = date.minusDays(1)..date.plusDays(1),
                        minute = minute.intValue.toFloat(),
                        focus = minute.intValue,
                    ) { events.add(it) },
                )
            }
        }
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performTouchInput { swipeDown() }
        runOnIdle { assertThat(events).isEmpty() }
        onNodeWithText("1").performTouchInput { swipeDown(startY = 2f, endY = 300f) }
        runOnIdle {
            assertThat(events).containsExactly(CalendarDashboardEvent.Refresh)
            minute.intValue = 0
        }
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performTouchInput { swipeDown() }
        runOnIdle { assertThat(events).containsExactly(CalendarDashboardEvent.Refresh, CalendarDashboardEvent.Refresh) }
    }
}
