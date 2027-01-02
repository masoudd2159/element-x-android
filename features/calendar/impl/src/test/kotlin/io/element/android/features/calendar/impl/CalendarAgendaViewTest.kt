/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.calendar.test.CalendarClock
import io.element.android.libraries.androidutils.json.DefaultJsonProvider
import io.element.android.libraries.androidutils.system.DateTimeObserver
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.network.RetrofitFactory
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList

class CalendarAgendaViewTest : RobolectricTest() {
    private val date = LocalDate.parse("2025-03-21")
    private val api = FakeApi()
    private val selection = AgendaSelection()
    private val presenter = CalendarAgendaPresenter(api.repository(), selection)
    private val id = "11111111-1111-1111-1111-111111111111"

    private fun event(title: String, day: LocalDate = date, key: String = id) =
        """{"id":"$key","subject":"$title","date":"$day","startTime":"09:00","endTime":"10:00","creator":{"userName":"@a:example.org"},"isDeletable":true,"isCompleted":false}"""

    private fun result(rows: String = "") = Json.decodeFromString<Envelope>("""{"isSuccess":true,"data":[$rows]}""")

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun tabCompletionAndSummaryShareTheDashboardCache() = runAndroidComposeUiTest {
        val clock = CalendarClock()
        val today = clock.today()
        val observer = object : DateTimeObserver {
            override val changes = emptyFlow<DateTimeObserver.Event>()
        }
        val repo = api.repository()
        val calendar = CalendarDashboardPresenter(repo, clock, observer)
        val row = event("Review", today)
        api.respond = { _, _, _ -> result("""{"date":"$today","events":[$row]}""") }
        api.agendaResponse = { order, _, _ -> if (order == 0) result(row) else result() }
        setSafeContent { ElementPreview { CalendarDashboardView(calendar.present()) } }
        waitUntil(timeoutMillis = 5000) { repo.cached(today.week()) != null }
        onNodeWithText("Events").performClick().assertIsSelected()
        waitUntil(timeoutMillis = 5000) { onAllNodes(androidx.compose.ui.test.hasText("Review")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Completion of Review").performClick()
        waitUntil(timeoutMillis = 5000) { repo.cached(today.week())?.get(today)?.events?.single()?.completed == true }
        // The repository acknowledges the write before the off-main agenda regroup finishes.
        waitUntil(timeoutMillis = 5000) {
            onAllNodes(hasContentDescription("Completion of Review") and isEnabled()).fetchSemanticsNodes().size == 1
        }
        onNodeWithContentDescription("Completion of Review").assertIsOn()
        onNodeWithText("Review").performClick()
        onNodeWithText("Completed", substring = true).assertIsDisplayed()
        onNodeWithContentDescription("Show in calendar").performClick()
        onNodeWithText("Calendar").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun debouncedSearchRestoresOriginalWindowAndRejectsObsoleteResponses() = runAndroidComposeUiTest {
        val calls = CopyOnWriteArrayList<AgendaQuery>()
        val release = CompletableDeferred<Unit>()
        api.agendaResponse = { order, _, query ->
            calls.add(query)
            if (query.term == "old") withContext(NonCancellable) { release.await() }
            if (order == 0) result(event(query.term ?: "Regular")) else result()
        }
        setSafeContent { presenter.AgendaEffects(date, 0, 0) }
        waitUntil(timeoutMillis = 5000) { presenter.window?.restoring == false }
        val normal = presenter.window
        runOnIdle { presenter.search("o") }
        mainClock.advanceTimeBy(250)
        runOnIdle { presenter.search("old") }
        mainClock.advanceTimeBy(550)
        waitUntil(timeoutMillis = 5000) { calls.count { it.term == "old" } == 2 }
        runOnIdle { presenter.search("new") }
        waitForIdle()
        mainClock.advanceTimeBy(550)
        assertThat(selection.query.term).isEqualTo("new")
        waitUntil(timeoutMillis = 5000) { calls.count { it.term == "new" } == 2 }
        waitUntil(timeoutMillis = 5000) { presenter.window?.query?.term == "new" && presenter.window?.restoring == false }
        release.complete(Unit)
        waitForIdle()
        assertThat(calls.none { it.term == "o" }).isTrue()
        assertThat(presenter.window?.content?.days?.single()?.events?.single()?.meeting?.title).isEqualTo("new")
        runOnIdle { presenter.closeSearch() }
        waitForIdle()
        assertThat(presenter.window).isSameInstanceAs(normal)
        assertThat(calls.count { it.term == null }).isEqualTo(2)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun previousPageKeepsEventAndPixelPositionAndTodayRestoresMonth() = runAndroidComposeUiTest {
        val previous = CompletableDeferred<Unit>()
        val calls = CopyOnWriteArrayList<Pair<Int, Int>>()
        var active by mutableStateOf(true)
        api.agendaResponse = { order, offset, _ ->
            calls.add(order to offset)
            if (offset > 0) previous.await()
            val sign = if (order == 0) 1 else -1
            val start = if (order == 0) 0 else 1
            result((start until start + 25).joinToString { index ->
                val n = (index + offset) * sign
                event("Event$n", date.plusDays(n.toLong()), "key$n")
            })
        }
        setSafeContent {
            ElementPreview {
                if (active) {
                    presenter.AgendaEffects(date, 0, 0)
                    CalendarDashboardView(CalendarDashboardState(date, date, tab = CalendarTab.Events, agenda = presenter))
                }
            }
        }
        waitUntil(timeoutMillis = 5000) { presenter.window?.restoring == false }
        onNodeWithText("Event0").assertIsDisplayed()
        onNodeWithText("Farvardin 1404").assertIsDisplayed()
        onNode(hasScrollAction()).performScrollToIndex(5)
        waitUntil(timeoutMillis = 5000) { (1 to 25) in calls }
        val before = onNodeWithText("Event-23").fetchSemanticsNode().boundsInRoot.top
        previous.complete(Unit)
        waitUntil(timeoutMillis = 5000) { presenter.window?.past?.loading == false }
        waitForIdle()
        assertThat(onNodeWithText("Event-23").fetchSemanticsNode().boundsInRoot.top).isWithin(1f).of(before)
        onNodeWithText("Esfand 1403").assertIsDisplayed()
        runOnIdle { active = false }
        waitForIdle()
        runOnIdle { active = true }
        waitForIdle()
        onNodeWithText("Event-23").assertIsDisplayed()
        onNodeWithText("Today").performClick()
        onNodeWithText("Event0").assertIsDisplayed()
        assertThat(calls.count { it == (1 to 25) }).isEqualTo(1)
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w320dp-h640dp-night-mdpi")
    fun persianFilterAppliesBothFieldsOnlyOnConfirmation() = runAndroidComposeUiTest {
        val calls = CopyOnWriteArrayList<AgendaQuery>()
        api.agendaResponse = { _, _, query ->
            calls.add(query)
            result()
        }
        setSafeContent {
            ElementPreview {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    presenter.AgendaEffects(date, 0, 0)
                    CalendarDashboardView(CalendarDashboardState(date, date, tab = CalendarTab.Events, agenda = presenter))
                }
            }
        }
        waitUntil(timeoutMillis = 5000) { presenter.window?.restoring == false }
        onNodeWithContentDescription("فیلتر رویدادها").performClick()
        waitUntil(timeoutMillis = 5000) { presenter.types != null }
        onNodeWithText("انجام نشده").performClick()
        onNodeWithText("Test").performClick()
        assertThat(calls).hasSize(2)
        onNodeWithText("اعمال فیلتر").performClick()
        waitUntil(timeoutMillis = 5000) { calls.size == 4 && presenter.window?.restoring == false }
        assertThat(calls.takeLast(2).distinct()).containsExactly(AgendaQuery(type = 3, completed = false))
        onNodeWithText("رویدادی با این مشخصات پیدا نشد.").assertIsDisplayed()
        onNodeWithContentDescription("فیلتر رویدادها").performClick()
        onNodeWithText("پاک کردن").performClick()
        onNodeWithText("اعمال فیلتر").performClick()
        waitUntil(timeoutMillis = 5000) { calls.size == 6 }
        assertThat(calls.last()).isEqualTo(AgendaQuery())
        assertThat(api.metadata.get()).isEqualTo(1)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h640dp-notnight-mdpi")
    fun prependingInsideStickyDayPreservesTheFirstVisibleEvent() = runAndroidComposeUiTest {
        val release = CompletableDeferred<Unit>()
        api.agendaResponse = { order, offset, _ ->
            when {
                order == 0 -> result()
                offset == 0 -> result((30..54).joinToString { event("Item$it", key = "row$it") })
                else -> {
                    release.await()
                    result((10..29).joinToString { event("Item$it", key = "row$it") })
                }
            }
        }
        setSafeContent {
            ElementPreview {
                presenter.AgendaEffects(date, 0, 0)
                CalendarDashboardView(CalendarDashboardState(date, date, tab = CalendarTab.Events, agenda = presenter))
            }
        }
        waitUntil(timeoutMillis = 5000) { presenter.window?.restoring == false }
        val top = onNodeWithText("Item30").fetchSemanticsNode().boundsInRoot.top
        release.complete(Unit)
        waitUntil(timeoutMillis = 5000) { presenter.window?.past?.end == true }
        waitForIdle()
        onNodeWithText("45 events").assertIsDisplayed()
        assertThat(onNodeWithText("Item30").fetchSemanticsNode().boundsInRoot.top).isWithin(1f).of(top)
    }

    @Test
    @Config(qualifiers = "en-w320dp-h640dp-notnight-mdpi")
    fun imeSearchAndTodayPreserveBothFiltersAndCloseRestoresTheList() = runAndroidComposeUiTest {
        val calls = CopyOnWriteArrayList<AgendaQuery>()
        val filters = AgendaQuery(type = 3, completed = false)
        presenter.apply(filters)
        api.agendaResponse = { order, _, query ->
            calls.add(query)
            if (order == 0) result(event(query.term?.let { "Match" } ?: "Original")) else result()
        }
        setSafeContent {
            ElementPreview {
                presenter.AgendaEffects(date, 0, 0)
                CalendarDashboardView(CalendarDashboardState(date, date, tab = CalendarTab.Events, agenda = presenter))
            }
        }
        waitUntil(timeoutMillis = 5000) { presenter.window?.restoring == false }
        onNodeWithText("Original").assertIsDisplayed()
        onNodeWithContentDescription("Search events…").performClick()
        onNode(hasSetTextAction()).performTextInput("جلسه")
        onNode(hasSetTextAction()).performImeAction()
        waitForIdle()
        mainClock.advanceTimeBy(600)
        waitUntil(timeoutMillis = 5000) { presenter.window?.query?.term == "جلسه" && presenter.window?.restoring == false }
        onNodeWithText("Match").assertIsDisplayed()
        onNodeWithContentDescription("Today").performClick()
        onNodeWithText("Match").assertIsDisplayed()
        onNodeWithContentDescription("Close").performClick()
        onNodeWithText("Original").assertIsDisplayed()
        assertThat(calls).containsExactly(filters, filters, filters.copy(term = "جلسه"), filters.copy(term = "جلسه")).inOrder()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun retryAfterAuthenticationFailureRestartsBothDirections() = runAndroidComposeUiTest {
        val orders = CopyOnWriteArrayList<Int>()
        var rejected by mutableStateOf(true)
        api.agendaResponse = { order, _, _ ->
            if (rejected) httpFailure(401)
            orders.add(order)
            result(event("Order$order", key = "key$order"))
        }
        setSafeContent {
            ElementPreview {
                presenter.AgendaEffects(date, 0, 0)
                CalendarDashboardView(CalendarDashboardState(date, date, tab = CalendarTab.Events, agenda = presenter))
            }
        }
        waitUntil(timeoutMillis = 5000) { presenter.window?.future?.error == R.string.error_calendar_auth }
        runOnIdle { rejected = false }
        onNodeWithText("Retry").performClick()
        waitUntil(timeoutMillis = 5000) { presenter.window?.restoring == false && orders.size >= 2 }
        onNodeWithText("Order0").assertIsDisplayed()
        onNodeWithText("Order1").assertIsDisplayed()
        assertThat(orders).containsExactly(0, 1)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun missionDoesNotDelayTomorrowsPageUntilItsLastSegment() = runAndroidComposeUiTest {
        val calls = CopyOnWriteArrayList<Pair<Int, Int>>()
        val more = CompletableDeferred<Unit>()
        api.agendaResponse = { order, offset, _ ->
            calls.add(order to offset)
            when {
                order == 1 -> result()
                offset == 0 -> {
                    val mission = event("Mission", key = "mission").dropLast(1) + ""","end":"${date.plusDays(29)}"}"""
                    result((List(24) { event("Row$it", key = "item$it") } + mission).joinToString())
                }
                else -> {
                    more.await()
                    result(event("Tomorrow", date.plusDays(1), "next") + "," + event("Later", date.plusDays(15), "later"))
                }
            }
        }
        setSafeContent {
            ElementPreview {
                presenter.AgendaEffects(date, 0, 0)
                CalendarDashboardView(CalendarDashboardState(date, date, tab = CalendarTab.Events, agenda = presenter))
            }
        }
        waitUntil(timeoutMillis = 5000) { presenter.window?.restoring == false }
        waitForIdle()
        assertThat(calls).containsExactly(0 to 0, 1 to 0)
        onNode(hasScrollAction()).performScrollToIndex(18)
        waitUntil(timeoutMillis = 5000) { (0 to 25) in calls }
        val window = checkNotNull(presenter.window)
        assertThat(window.content.days[1].incomplete).isTrue()
        val before = onNodeWithText("Row23").fetchSemanticsNode().boundsInRoot.top
        more.complete(Unit)
        waitUntil(timeoutMillis = 5000) { window.future.end }
        waitForIdle()
        assertThat(onNodeWithText("Row23").fetchSemanticsNode().boundsInRoot.top).isWithin(1f).of(before)
        assertThat(window.content.days[1].events.map { it.meeting.title }).containsExactly("Tomorrow", "Mission")
        assertThat(window.content.days[15].events).hasSize(2)
        assertThat(calls).containsExactly(0 to 0, 1 to 0, 0 to 25)
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w320dp-h480dp-night-mdpi")
    fun fixedRtlActionsClearBothNavigationInsetsWithLargeText() = runAndroidComposeUiTest {
        var bottom by mutableStateOf(48)
        var applied: AgendaQuery? = null
        setSafeContent {
            ElementPreview {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.35f), LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.size(320.dp, 330.dp).testTag("sheet")) {
                        AgendaFilterContent(
                            AgendaQuery(),
                            List(40) { AgendaType(it, "Item$it", null, null) },
                            null,
                            {},
                            WindowInsets(bottom = bottom),
                        ) { applied = it }
                    }
                }
            }
        }
        for (size in listOf(48, 16)) {
            runOnIdle { bottom = size }
            waitForIdle()
            val sheet = onNodeWithTag("sheet").fetchSemanticsNode().boundsInRoot
            val apply = onNodeWithText("اعمال فیلتر").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val clear = onNodeWithText("پاک کردن").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertThat(apply.left).isGreaterThan(clear.right)
            assertThat(apply.height).isAtLeast(48f)
            assertThat(clear.height).isEqualTo(apply.height)
            assertThat(apply.bottom).isAtMost(sheet.bottom - size - 8f)
            onNodeWithText("Item39").performScrollTo().assertIsDisplayed().performClick()
            assertThat(onNodeWithText("اعمال فیلتر").fetchSemanticsNode().boundsInRoot).isEqualTo(apply)
        }
        onNodeWithText("اعمال فیلتر").performClick()
        assertThat(applied?.type).isEqualTo(39)
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w320dp-h640dp-night-mdpi")
    fun clearKeepsSearchAndFiltersAfterEditingLongMixedQuery() = runAndroidComposeUiTest {
        val filters = AgendaQuery(type = 3, completed = true)
        presenter.apply(filters)
        setSafeContent {
            ElementPreview {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    presenter.AgendaEffects(date, 0, 0)
                    CalendarDashboardView(CalendarDashboardState(date, date, tab = CalendarTab.Events, agenda = presenter))
                }
            }
        }
        waitUntil(timeoutMillis = 5000) { presenter.window?.restoring == false }
        onNodeWithContentDescription("جست‌وجوی رویداد…").performClick()
        val long = "جلسه Project ".repeat(10)
        onNode(hasSetTextAction()).assertIsFocused().performTextInput(long)
        onNode(hasSetTextAction()).assertTextContains(long)
        onNodeWithContentDescription("فیلتر رویدادها").performClick()
        onNodeWithText("اعمال فیلتر").assertIsDisplayed().performClick()
        onNode(hasSetTextAction()).assertTextContains(long)
        onNodeWithContentDescription("پاک کردن").performClick()
        onNode(hasSetTextAction()).assertIsFocused()
        assertThat(selection.search).isTrue()
        assertThat(selection.query).isEqualTo(filters)
        assertThat(selection.text).isEmpty()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun offlineTodayPreservesFilteredAndRegularWindowsUntilRetry() = runAndroidComposeUiTest {
        val calls = CopyOnWriteArrayList<AgendaQuery>()
        var offline by mutableStateOf(false)
        var title = "Cached"
        api.agendaResponse = { order, _, query ->
            calls.add(query)
            if (offline) throw java.io.IOException()
            if (order == 0) result(event(title)) else result()
        }
        setSafeContent {
            ElementPreview {
                presenter.AgendaEffects(date, 0, 0)
                CalendarDashboardView(CalendarDashboardState(date, date, tab = CalendarTab.Events, agenda = presenter))
            }
        }
        for (filter in listOf(AgendaQuery(), AgendaQuery("term", 3, true))) {
            runOnIdle {
                selection.text = filter.term.orEmpty()
                presenter.apply(filter)
            }
            waitForIdle()
            waitUntil(timeoutMillis = 5000) { presenter.window?.query == filter && presenter.window?.restoring == false }
            val old = presenter.window
            runOnIdle {
                offline = true
                presenter.retry()
            }
            waitForIdle()
            assertThat(old?.loaded).isNull()
            assertThat(presenter.window).isNotSameInstanceAs(old)
            waitUntil(timeoutMillis = 5000) { presenter.window !== old && presenter.window?.restoring == false }
            val cached = checkNotNull(presenter.window)
            val count = calls.size
            runOnIdle { presenter.today() }
            waitForIdle()
            onNodeWithText(title).assertIsDisplayed()
            assertThat(presenter.window).isSameInstanceAs(cached)
            assertThat(calls).hasSize(count)
            assertThat(cached.loaded).isNull()
            runOnIdle {
                title += "New"
                offline = false
            }
            onNodeWithText("Could not connect. Check your network.").assertIsDisplayed()
            onNodeWithText("Retry").assertIsDisplayed().performClick()
            waitForIdle()
            waitUntil(timeoutMillis = 5000) { cached.future.end && cached.past.end }
            assertThat(calls).hasSize(count + 2)
            onNodeWithText("Retry").assertDoesNotExist()
            onNodeWithText(title).assertIsDisplayed()
            assertThat(cached.fallback).isEmpty()
            assertThat(selection.query).isEqualTo(filter)
        }
    }

    @Test
    fun unavailableTodayKeepsDeepAnchorOnFailureThenReturnsToPivot() = runAndroidComposeUiTest {
        val later = date.plusDays(100)
        val anchor = AgendaAnchor("day/$later", later, 9, 4)
        selection.anchor = anchor
        var offline by mutableStateOf(false)
        api.agendaResponse = { _, offset, _ ->
            if (offline) throw java.io.IOException()
            if (offset > 0) result(event("Deep", later)) else result(event("Pivot"))
        }
        setSafeContent {
            ElementPreview { presenter.AgendaEffects(date, 0, 0) }
        }
        waitUntil(timeoutMillis = 5000) { presenter.window?.restoring == false }
        val old = checkNotNull(presenter.window)
        assertThat(old.content.days.single().date).isEqualTo(later)
        runOnIdle {
            offline = true
            presenter.today()
        }
        waitForIdle()
        waitUntil(timeoutMillis = 5000) { presenter.window !== old && presenter.window?.restoring == false }
        val current = checkNotNull(presenter.window)
        assertThat(current.content.days.single().date).isEqualTo(later)
        assertThat(selection.anchor).isEqualTo(anchor)
        assertThat(current.loaded).isNull()
        assertThat(current.past.error).isEqualTo(R.string.error_calendar_network)
        assertThat(current.future.error).isEqualTo(R.string.error_calendar_network)
        runOnIdle {
            offline = false
            presenter.today()
        }
        waitForIdle()
        waitUntil(timeoutMillis = 5000) { current.past.end && current.future.end && !current.seekingToday }
        assertThat(current.content.days.single().date).isEqualTo(date)
        assertThat(selection.anchor).isNull()
    }

    @Test
    @Config(qualifiers = "en-w320dp-h480dp-notnight-mdpi")
    fun dismissingFilterContentDiscardsDraftWithoutChangingSearch() = runAndroidComposeUiTest {
        var showing by mutableStateOf(true)
        val original = AgendaQuery("meeting", 3, true)
        var applied = original
        setSafeContent {
            ElementPreview {
                if (showing) {
                    AgendaFilterContent(original, listOf(AgendaType(3, "Type A", null, null)), null, {}) { applied = it }
                }
            }
        }
        val apply = onNodeWithText("Apply filters").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val clear = onNodeWithText("Clear").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertThat(apply.right).isLessThan(clear.left)
        onNodeWithText("Clear").performClick()
        runOnIdle { showing = false }
        waitForIdle()
        assertThat(applied).isSameInstanceAs(original)
        runOnIdle { showing = true }
        waitForIdle()
        onNodeWithText("Type A").assertIsSelected()
        onNodeWithText("Clear").performClick()
        onNodeWithText("Apply filters").performClick()
        assertThat(applied).isEqualTo(AgendaQuery("meeting"))
    }

    @Test
    fun todayRestoresIdlePastPivotAfterFutureEviction() = restoreEvictedPivot(Edge.Future)

    @Test
    fun todayRestoresIdleFuturePivotAfterPastEviction() = restoreEvictedPivot(Edge.Past)

    private fun restoreEvictedPivot(direction: Edge) = runAndroidComposeUiTest {
        val query = AgendaQuery("term", 3, false)
        selection.query = query
        selection.text = "term"
        val window = AgendaWindow(query, date)
        val forward = direction == Edge.Future
        val missing = if (forward) Edge.Past else Edge.Future
        val pivot = if (forward) -1 else 0
        val sign = if (forward) 1 else -1
        val anchor = AgendaAnchor("deep", date.plusDays(20L * sign), 12, 20 * sign)
        selection.anchor = anchor
        suspend fun load(edge: Edge) {
            window.request(edge)
            val page = window[edge].page
            val day = date.plusDays(if (page < 0) page.toLong() else page + 1L)
            val rows = List(25) { event("Row$page-$it", day, "item$page-$it") }
            val data = result(rows.joinToString()).agendaRows().toPage(CalendarIdentity("@a:example.org"), emptyList())
            window.accept(edge, page, data)
        }
        load(Edge.Past)
        load(Edge.Future)
        repeat(23) { load(direction) }
        assertThat(window.pages.keys).containsExactlyElementsIn(if (forward) (0..23).toList() else (-24..-1).toList())
        assertThat(window[missing]).isEqualTo(Boundary(pivot, loading = false))
        assertThat(window.coversToday()).isFalse()
        val original = window.content
        val release = CompletableDeferred<Unit>()
        val calls = CopyOnWriteArrayList<Triple<Int, Int, AgendaQuery>>()
        api.agendaResponse = { order, offset, filter ->
            calls.add(Triple(order, offset, filter))
            release.await()
            result()
        }
        val agenda = CalendarAgendaPresenter(api.repository(), selection, window)
        setSafeContent { ElementPreview { agenda.AgendaEffects(date, 0, 0) } }
        runOnIdle { agenda.today() }
        waitForIdle()
        waitUntil(timeoutMillis = 5000) { calls.isNotEmpty() }
        runOnIdle { agenda.today() }
        waitForIdle()
        assertThat(window.content).isSameInstanceAs(original)
        assertThat(selection.anchor).isEqualTo(anchor)
        assertThat(window[missing].loading).isTrue()
        release.complete(Unit)
        waitUntil(timeoutMillis = 5000) { !window.seekingToday && agenda.focus == 1 }
        assertThat(calls).containsExactly(Triple(if (forward) 1 else 0, 0, query))
        assertThat(agenda.window).isSameInstanceAs(window)
        assertThat(window.pages).hasSize(24)
        assertThat(window.coversToday()).isTrue()
        assertThat(window.content.days.none { it.date == date }).isTrue()
        assertThat(selection.anchor).isNull()
        assertThat(selection.query).isEqualTo(query)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun completionBothDirectionsAcrossDashboardAgendaAndDetails() = runAndroidComposeUiTest {
        val clock = CalendarClock()
        val today = clock.today()
        val observer = object : DateTimeObserver {
            override val changes = emptyFlow<DateTimeObserver.Event>()
        }
        val repository = api.repository()
        val calendar = CalendarDashboardPresenter(repository, clock, observer)
        val completed = java.util.concurrent.atomic.AtomicBoolean(false)
        val calls = CopyOnWriteArrayList<Boolean>()
        fun row() = event("Review", today).dropLast(1).replace("false", completed.get().toString()) +
            ""","end":"$today","type":1,"isCanceled":false,"attendant":[],"description":null,"sourceId":null,"reminderBeforeStartMin":null,"recurrence":null}"""
        api.respond = { _, _, _ -> result("""{"date":"$today","events":[${row()}]}""") }
        api.agendaResponse = { order, _, _ -> if (order == 0) result(row()) else result() }
        api.detailResponse = { Envelope(true, Json.parseToJsonElement(row())) }
        api.completionResponse = {
            calls.add(true)
            completed.set(true)
            Envelope(true)
        }
        api.incompleteResponse = {
            calls.add(false)
            if (calls.size == 2) {
                Envelope(false)
            } else {
                completed.set(false)
                Envelope(true)
            }
        }
        setSafeContent { ElementPreview { CalendarDashboardView(calendar.present()) } }
        val label = "Completion of Review"
        fun ready() {
            waitUntil(timeoutMillis = 5000) {
                onAllNodes(hasContentDescription(label) and isEnabled()).fetchSemanticsNodes().size == 1
            }
        }
        ready()
        onNodeWithContentDescription(label).assertIsOff().performClick()
        ready()
        onNodeWithContentDescription(label).assertIsOn()
        onNodeWithText("Events").performClick()
        ready()
        onNodeWithContentDescription(label).assertIsOn().performClick()
        ready()
        onNodeWithContentDescription(label).assertIsOn().performClick()
        ready()
        onNodeWithContentDescription(label).assertIsOff()
        onNodeWithText("Review").performClick()
        onNodeWithText("Event details").assertIsDisplayed()
        val detailControl = hasContentDescription(label) and hasAnyAncestor(isDialog()) and isEnabled()
        waitUntil(timeoutMillis = 5000) { onAllNodes(detailControl).fetchSemanticsNodes().size == 1 }
        onNodeWithText("Not completed").assertIsDisplayed()
        onNode(detailControl).assertIsOff()
        onNodeWithText("Not completed").performTouchInput { click() }
        waitUntil(timeoutMillis = 5000) { calls.size == 4 }
        onNodeWithContentDescription("Close").performClick()
        ready()
        onNodeWithContentDescription(label).assertIsOn()
        onNodeWithText("Daily overview").performClick()
        ready()
        onNodeWithContentDescription(label).assertIsOn().performClick()
        ready()
        onNodeWithContentDescription(label).assertIsOff()
        assertThat(calls).containsExactly(true, false, false, true, false).inOrder()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h720dp-notnight-mdpi")
    fun completionWeeklyThroughHttpAndTouch() = runAndroidComposeUiTest {
        MockWebServer().use { server ->
            server.start()
            val service = RetrofitFactory({ OkHttpClient() }, { DefaultJsonProvider() }).create(server.url("/").toString()).create(CalendarApi::class.java)
            val repo = CalendarRepository("@a:example.org", service, {}) { "fixture" }
            val clock = CalendarClock()
            val day = clock.today()
            val observer = object : DateTimeObserver {
                override val changes = emptyFlow<DateTimeObserver.Event>()
            }
            val calendar = CalendarDashboardPresenter(repo, clock, observer)
            fun weekly(key: String, date: LocalDate, done: Boolean) = event("Training", date, key).dropLast(1).replace("false", done.toString()) +
                ""","isCanceled":false,"end":"$date","sourceId":"33333333-3333-3333-3333-333333333333","attendant":[],
                "recurrence":{"type":2,"interval":1,"daysOfWeek":"1,4","count":8}}"""
            val other = day.week().start.let { if (it == day) it.plusDays(3) else it }
            val first = weekly(id, day, false)
            val second = weekly("22222222-2222-2222-2222-222222222222", other, true)
            server.enqueue(MockResponse().setBody("""{"access_token":"fixture"}"""))
            server.enqueue(MockResponse().setBody("""{"isSuccess":true,"data":[{"date":"$day","events":[$first]},{"date":"$other","events":[$second]}]}"""))
            setSafeContent { ElementPreview { CalendarDashboardView(calendar.present()) } }
            val control = hasContentDescription("Completion of Training")
            waitUntil(timeoutMillis = 5000) { repo.cached(day.week()) != null }
            server.takeRequest()
            server.takeRequest()
            for (path in listOf("Complete", "InComplete")) {
                server.enqueue(MockResponse().setBody("""{"isSuccess":true,"data":null}"""))
                onNode(control).assertIsEnabled().performTouchInput { click() }
                val done = path == "Complete"
                waitUntil(timeoutMillis = 5000) { repo.cached(day.week())?.get(day)?.events?.single()?.completed == done }
                val request = server.takeRequest()
                assertThat(request.method).isEqualTo("PUT")
                assertThat(request.path).isEqualTo("/tms/Calendar/api/Events/$path/$id")
                assertThat(request.bodySize).isEqualTo(0L)
                assertThat(repo.cached(day.week())?.get(other)?.events?.single()?.completed).isTrue()
                if (done) onNode(control).assertIsOn() else onNode(control).assertIsOff()
            }
            server.enqueue(MockResponse().setBody("""{"isSuccess":true,"data":$first}"""))
            onNodeWithText("Training").performTouchInput { click() }
            val detail = control and hasAnyAncestor(isDialog())
            waitUntil(timeoutMillis = 5000) { onAllNodes(detail and isEnabled()).fetchSemanticsNodes().size == 1 }
            assertThat(server.takeRequest().method).isEqualTo("GET")
            server.enqueue(MockResponse().setBody("""{"isSuccess":true}""").setBodyDelay(200, java.util.concurrent.TimeUnit.MILLISECONDS))
            onNode(detail).performTouchInput {
                click()
                click()
            }
            waitUntil(timeoutMillis = 5000) { repo.cached(day.week())?.get(day)?.events?.single()?.completed == true }
            onNode(detail).assertIsOn()
            assertThat(server.takeRequest().path).isEqualTo("/tms/Calendar/api/Events/Complete/$id")
            assertThat(server.requestCount).isEqualTo(6)
            onNodeWithContentDescription("Close").performClick()
            onNode(control).assertIsOn()
        }
    }

    @Test
    @Config(qualifiers = "en-w412dp-h840dp-notnight-mdpi")
    fun completionTwoIndependentWritesFinishInReverseOrder() = runAndroidComposeUiTest {
        MockWebServer().use { server ->
            val clock = CalendarClock()
            val day = clock.today()
            val first = event("One", day)
            val second = event("Two", day, "22222222-2222-2222-2222-222222222222")
            val release = java.util.concurrent.CountDownLatch(1)
            val started = java.util.concurrent.CountDownLatch(1)
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    if (request.method == "POST") return MockResponse().setBody("""{"access_token":"fixture"}""")
                    if (request.method == "GET") {
                        return MockResponse().setBody("""{"isSuccess":true,"data":[{"date":"$day","events":[$first,$second]}]}""")
                    }
                    if (request.path?.endsWith(id) == true) {
                        started.countDown()
                        check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                    }
                    return MockResponse().setBody("""{"isSuccess":true}""")
                }
            }
            server.start()
            val service = RetrofitFactory({ OkHttpClient() }, { DefaultJsonProvider() }).create(server.url("/").toString()).create(CalendarApi::class.java)
            val repo = CalendarRepository("@a:example.org", service, {}) { "fixture" }
            val observer = object : DateTimeObserver {
                override val changes = emptyFlow<DateTimeObserver.Event>()
            }
            val calendar = CalendarDashboardPresenter(repo, clock, observer)
            setSafeContent { ElementPreview { CalendarDashboardView(calendar.present()) } }
            fun rows() = repo.cached(day.week())?.get(day)?.events.orEmpty()
            waitUntil(timeoutMillis = 5000) { rows().size == 2 }
            val a = onNodeWithContentDescription("Completion of One")
            val b = onNodeWithContentDescription("Completion of Two")
            try {
                a.performTouchInput { click() }
                waitUntil(timeoutMillis = 5000) { started.count == 0L }
                b.performTouchInput { click() }
                waitUntil(timeoutMillis = 5000) { rows().singleOrNull { it.completed }?.title == "Two" }
                b.assertIsOn()
            } finally {
                release.countDown()
            }
            waitUntil(timeoutMillis = 5000) { rows().count { it.completed } == 2 }
            a.assertIsOn().assertIsEnabled()
            b.assertIsOn().assertIsEnabled()
            assertThat(server.requestCount).isEqualTo(4)
        }
    }
}
