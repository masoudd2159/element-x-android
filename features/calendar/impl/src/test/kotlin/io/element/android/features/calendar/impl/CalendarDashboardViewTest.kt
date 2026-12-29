/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime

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
    fun largeTextAndMultiDayLabels() = runAndroidComposeUiTest {
        val date = LocalDate.parse("2025-03-21")
        val meeting = Meeting(
            key = "a",
            title = "A long event title that wraps on a compact display",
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
        onNodeWithText("Calendar").assertIsNotEnabled()
        onNodeWithText("Events").assertIsNotEnabled()
        onNodeWithText("Occasions").assertIsDisplayed().performClick()
        onNodeWithText("Occasion B").performScrollTo().assertIsDisplayed()
        onNodeWithText("Close").performClick()
        onNodeWithText("Starts").performScrollTo().assertIsDisplayed()
        onNodeWithText("22:00").performScrollTo().assertIsDisplayed()
        onNodeWithText("09:00").assertDoesNotExist()
        onNodeWithText("Cancelled", substring = true).performScrollTo().assertIsDisplayed()
    }
}
