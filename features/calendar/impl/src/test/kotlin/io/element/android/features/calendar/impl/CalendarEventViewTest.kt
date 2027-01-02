/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.LocalDate

class CalendarEventViewTest : RobolectricTest() {
    private val date = LocalDate.of(2026, 12, 30)

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun createKeepsDraftThroughNestedScreensAndDiscardPrompt() = runAndroidComposeUiTest {
        val presenter = CalendarEventPresenter(repository = FakeApi().repository())
        val state = presenter.state
        state.edit(EventDraft(date.atTime(9, 0), date.atTime(10, 0)))
        val dashboard = CalendarDashboardState(date, date, manager = presenter)
        setSafeContent { ElementPreview { EventHost(dashboard) } }
        onNodeWithText("Save").assertIsNotEnabled()
        onNodeWithContentDescription("Event title").performTextInput("Review")
        onNodeWithText("Save").assertIsEnabled()
        onNodeWithText("Add participant").performScrollTo().performClick()
        onNodeWithText("Select participants").assertIsDisplayed()
        onNodeWithText("Confirm").performClick()
        onNodeWithText("Does not repeat").performScrollTo().performClick()
        onNodeWithText("Every week", substring = true).performClick()
        onNodeWithText("Custom recurrence").assertIsDisplayed()
        onNodeWithText("Confirm").performClick()
        runOnIdle {
            assertThat(state.draft?.title).isEqualTo("Review")
            assertThat(state.draft?.rule?.days).containsExactly(date.dayOfWeek)
        }
        onNodeWithContentDescription("Close").performClick()
        onNodeWithText("Keep editing").performClick()
        onNodeWithText("Review").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w320dp-h640dp-night-mdpi")
    fun allDayKeepsTimeAndDatesInPersian() = runAndroidComposeUiTest {
        val state = EventSession()
        state.edit(EventDraft(date.atTime(9, 0), date.atTime(10, 0)))
        val dashboard = CalendarDashboardState(date, date, manager = CalendarEventPresenter(state))
        setSafeContent { ElementPreview { EventHost(dashboard) } }
        onNodeWithText("۰۹:۰۰").assertIsDisplayed()
        onNodeWithText("تمام‌روز").performClick()
        onNodeWithText("۰۹:۰۰").assertDoesNotExist()
        onNodeWithText("تمام‌روز").performClick()
        onNodeWithText("۰۹:۰۰").assertIsDisplayed()
        onNodeWithText("ذخیره").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w360dp-h720dp-night-mdpi")
    fun directYearAndMonthDoNotCommitUntilDaySelection() = runAndroidComposeUiTest {
        val dates = CalendarDates(java.util.Locale.forLanguageTag("fa-IR"))
        val target = dates.fromPersian(1406, 2, 15)
        var picked: LocalDate? = null
        setSafeContent {
            ElementPreview {
                androidx.compose.foundation.layout.Column {
                    DateGrid(date, dates, PickerContext(date), PickerLevel.Days, {}, { picked = it })
                }
            }
        }
        onNodeWithText(dates.monthTitle(date)).performClick()
        onNodeWithText("۱۴۰۵").performClick()
        onNodeWithText("۱۴۰۶").performClick()
        onNodeWithText(dates.monthName(target)).performClick()
        runOnIdle { assertThat(picked).isNull() }
        onNodeWithContentDescription(dates.header(target)).performClick()
        runOnIdle { assertThat(picked).isEqualTo(target) }
        onNodeWithText("امروز").performClick()
        runOnIdle { assertThat(picked).isEqualTo(date) }
    }

    @Test
    fun exportUsesExclusiveUtcDayAndLocalTimedInstantsWithoutSeries() {
        val draft = EventDraft(date.atTime(23, 30), date.plusDays(2).atTime(1, 0), "Title", "Notes", rule = Rule(Frequency.Daily, days = emptySet()))
        val timed = draft.deviceIntent()
        assertThat(timed.action).isEqualTo(android.content.Intent.ACTION_INSERT)
        assertThat(timed.getStringExtra(android.provider.CalendarContract.Events.TITLE)).isEqualTo("Title")
        assertThat(timed.getStringExtra(android.provider.CalendarContract.Events.DESCRIPTION)).isEqualTo("Notes")
        assertThat(timed.hasExtra(android.provider.CalendarContract.Events.RRULE)).isFalse()
        assertThat(timed.getLongExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, 0))
            .isEqualTo(draft.end.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
        val all = draft.copy(allDay = true).deviceIntent()
        assertThat(all.getLongExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0)).isEqualTo(date.toEpochDay() * 86400000L)
        assertThat(all.getLongExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, 0)).isEqualTo(date.plusDays(3).toEpochDay() * 86400000L)
    }

    private fun series(): EventDetails {
        val rule = Rule(Frequency.Daily, days = emptySet())
        val draft = EventDraft(date.atTime(9, 0), date.atTime(10, 0), "Review", rule = rule)
        val meeting = Meeting(
            "key",
            draft.title,
            draft.start.toLocalTime(),
            draft.end.toLocalTime(),
            date,
            date,
            null,
            null,
            Role.Organizer,
            completed = false,
            canceled = false,
            recurring = true,
        )
        return EventDetails(meeting, draft, null, null, true, true, EventScope.Single, true)
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w360dp-h640dp-night-mdpi")
    fun scopeDeleteShowsWarningsAndEqualRtlActions() = runAndroidComposeUiTest {
        val dates = CalendarDates(java.util.Locale.forLanguageTag("fa-IR"))
        val detail = series()
        var confirmed: EventScope? = null
        setSafeContent {
            ElementPreview {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    ScopeContent(detail, true, dates, false, {}) { confirmed = it }
                }
            }
        }
        onNodeWithText("حذف رویداد تکرارشونده").assertIsDisplayed()
        val primary = onNodeWithText("حذف رویداد").assertIsNotEnabled()
        val cancel = onNodeWithText("انصراف").fetchSemanticsNode().boundsInRoot
        val bounds = primary.fetchSemanticsNode().boundsInRoot
        assertThat(bounds.left).isGreaterThan(cancel.right)
        assertThat(bounds.width).isEqualTo(cancel.width)
        onNodeWithText("این رویداد و رویدادهای بعدی").performClick().assertIsSelected()
        onNodeWithText("این رویداد و همهٔ رویدادهای بعدی حذف می‌شوند.").assertIsDisplayed()
        onNodeWithText("همهٔ رویدادهای این مجموعه").performClick().assertIsSelected()
        onNodeWithText("با این کار همهٔ رویدادهای این مجموعه حذف می‌شوند.").assertIsDisplayed()
        runOnIdle { assertThat(confirmed).isNull() }
        primary.assertIsEnabled().performClick()
        runOnIdle { assertThat(confirmed).isEqualTo(EventScope.All) }
    }

    @Test
    @Config(qualifiers = "en-w480dp-h240dp-notnight-mdpi")
    fun scopeEditKeepsActionsVisibleWhenOptionsScroll() = runAndroidComposeUiTest {
        val dates = CalendarDates(java.util.Locale.UK)
        val detail = series()
        var cancelled = false
        setSafeContent {
            ElementPreview { ScopeContent(detail, false, dates, true, { cancelled = true }) { error("Unexpected submission") } }
        }
        onNodeWithText("Edit recurring event").assertIsDisplayed()
        onNodeWithText("Only this event").assertDoesNotExist()
        onNodeWithText("All events in this series").performScrollTo().performClick().assertIsSelected()
        onNodeWithText("Confirm").assertIsDisplayed().assertIsEnabled()
        onNodeWithText("Cancel").assertIsDisplayed().performClick()
        runOnIdle { assertThat(cancelled).isTrue() }
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w320dp-h840dp-night-mdpi")
    fun largePickerSwipesRtl() = pickerSwipes(true)

    @Test
    @Config(qualifiers = "en-w320dp-h840dp-notnight-mdpi")
    fun largePickerSwipesLtr() = pickerSwipes(false)

    private fun pickerSwipes(rtl: Boolean) = runAndroidComposeUiTest {
        val dates = CalendarDates(java.util.Locale.forLanguageTag("fa-IR"))
        val next = dates.shift(date, 1, 1)
        var picked: LocalDate? = null
        setSafeContent {
            ElementPreview {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1f, 1.5f * 22 / 16),
                ) {
                    androidx.compose.foundation.layout.Column {
                        DateGrid(date, dates, PickerContext(date), PickerLevel.Days, {}, { picked = it })
                    }
                }
            }
        }
        val y = onNodeWithContentDescription(dates.header(date)).fetchSemanticsNode().boundsInRoot.center.y
        fun drag(right: Boolean) {
            onRoot().performTouchInput {
                swipe(Offset(if (right) 25f else 295f, y), Offset(if (right) 295f else 25f, y), 500)
            }
        }
        drag(rtl)
        onNodeWithText(dates.monthTitle(next)).assertIsDisplayed()
        drag(!rtl)
        onNodeWithText(dates.monthTitle(date)).assertIsDisplayed()
        runOnIdle { assertThat(picked).isNull() }
        onNodeWithContentDescription(dates.header(date)).performClick()
        runOnIdle { assertThat(picked).isEqualTo(date) }
    }
}
