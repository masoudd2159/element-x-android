/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.calendar.test.CalendarClock
import io.element.android.libraries.androidutils.system.DateTimeObserver
import io.element.android.tests.testutils.test
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import org.junit.Test
import java.io.IOException
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class CalendarDashboardPresenterTest {
    private val clock = CalendarClock()
    private val observer = object : DateTimeObserver {
        override val changes = MutableSharedFlow<DateTimeObserver.Event>()
    }
    private val api = FakeApi()
    private val presenter = CalendarDashboardPresenter(api.repository(), clock, observer)
    private val today = clock.today()

    private suspend fun TurbineTestContext<CalendarDashboardState>.loaded(): CalendarDashboardState {
        var state = awaitItem()
        while (state.loading) state = awaitItem()
        return state
    }

    @Test
    fun navigationAndReentry() = runBlocking {
        val chosen = today.week().start.plusDays(2)
        presenter.test {
            assertThat(awaitItem().loading).isTrue()
            val initial = loaded()
            assertThat(initial.date).isEqualTo(today)
            assertThat(initial.dashboard).isEmpty()
            initial.eventSink(CalendarDashboardEvent.Select(chosen))
            val selected = awaitItem()
            assertThat(selected.date).isEqualTo(chosen)
            assertThat(api.calls.get()).isEqualTo(1)
            selected.eventSink(CalendarDashboardEvent.Select(chosen.minusWeeks(1)))
            assertThat(loaded().date).isEqualTo(chosen.minusWeeks(1))
        }
        presenter.test {
            val restored = loaded()
            assertThat(restored.date).isEqualTo(chosen.minusWeeks(1))
            restored.eventSink(CalendarDashboardEvent.Select(chosen.plusWeeks(1)))
            val next = loaded()
            assertThat(next.date).isEqualTo(chosen.plusWeeks(1))
            next.eventSink(CalendarDashboardEvent.Today)
            assertThat(loaded().date).isEqualTo(today)
        }
    }

    @Test
    fun retryRefreshAndPreservation() = runBlocking {
        api.respond = { _, _, _ -> throw IOException() }
        presenter.test {
            val failed = loaded()
            assertThat(failed.error).isEqualTo(R.string.error_calendar_network)
            assertThat(failed.dashboard).isNull()
            api.respond = { _, _, _ -> Envelope(true, JsonArray(emptyList())) }
            failed.eventSink(CalendarDashboardEvent.Refresh)
            var retried = awaitItem()
            while (retried.dashboard == null) retried = awaitItem()
            api.respond = { _, _, _ -> httpFailure(403) }
            retried.eventSink(CalendarDashboardEvent.Refresh)
            var refreshing = awaitItem()
            while (!refreshing.loading) refreshing = awaitItem()
            assertThat(refreshing.dashboard).isEmpty()
            assertThat(loaded().error).isEqualTo(R.string.error_calendar_forbidden)
        }
    }

    @Test
    fun abandonedWeekDoesNotReplaceNewSelection() = runBlocking {
        presenter.test {
            val first = loaded()
            val abandoned = today.plusWeeks(1)
            api.respond = { _, from, _ ->
                if (from == abandoned.week().start.toString()) awaitCancellation()
                Envelope(true, JsonArray(emptyList()))
            }
            first.eventSink(CalendarDashboardEvent.Select(abandoned))
            awaitItem().eventSink(CalendarDashboardEvent.Select(today.plusWeeks(2)))
            assertThat(loaded().date).isEqualTo(today.plusWeeks(2))
        }
    }

    @Test
    fun midnightAndTimeZoneChanges() = runBlocking {
        presenter.test {
            loaded()
            clock.instant += 1.days
            observer.changes.emit(DateTimeObserver.Event.TimeZoneChanged)
            val state = loaded()
            assertThat(state.date).isEqualTo(clock.today())
            state.eventSink(CalendarDashboardEvent.Select(today))
            loaded()
            clock.instant += 1.days
            observer.changes.emit(DateTimeObserver.Event.TimeZoneChanged)
            val retained = loaded()
            assertThat(retained.today).isEqualTo(clock.today())
            assertThat(retained.date).isEqualTo(today)
        }
    }

    @Test
    fun foregroundRefreshesStaleDataAndRetainsItOnNetworkFailure() = runBlocking {
        val time = TestTimeSource()
        val repo = CalendarRepository("@a:example.test", api, {}, time) { "fixture" }
        val subject = CalendarDashboardPresenter(repo, clock, observer)
        subject.test {
            loaded()
            subject.resumed()
            expectNoEvents()
            time += 5.minutes
            api.respond = { _, _, _ -> throw IOException() }
            subject.resumed()
            var state = awaitItem()
            while (!state.loading) state = awaitItem()
            assertThat(state.dashboard).isEmpty()
            val error = loaded()
            assertThat(error.error).isEqualTo(R.string.error_calendar_network)
            assertThat(error.dashboard).isEmpty()
            assertThat(api.calls.get()).isEqualTo(2)
        }
    }
}
