/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.calendar.api.CalendarRenderer
import io.element.android.libraries.androidutils.system.DateTimeObserver
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import poopak.android.brandconfig.BrandFeatureConfig
import retrofit2.HttpException
import java.io.IOException
import java.time.LocalDate
import kotlin.time.Clock

internal sealed interface CalendarDashboardEvent {
    data class Select(val date: LocalDate) : CalendarDashboardEvent
    data class Toggle(val event: Meeting) : CalendarDashboardEvent
    data object Today : CalendarDashboardEvent
    data object Refresh : CalendarDashboardEvent
}

internal data class CalendarDashboardState(
    val date: LocalDate,
    val today: LocalDate,
    val dashboard: Dashboard? = null,
    val loading: Boolean = true,
    val error: Int? = null,
    val reason: String? = null,
    val pending: Set<String> = emptySet(),
    val failed: Set<String> = emptySet(),
    val eventSink: (CalendarDashboardEvent) -> Unit = {},
)

internal class CalendarSelection {
    var date by mutableStateOf<LocalDate?>(null)
}

internal class CalendarDashboardPresenter(
    private val repository: CalendarRepository?,
    private val clock: Clock,
    private val observer: DateTimeObserver,
    private val selection: CalendarSelection = CalendarSelection(),
) : Presenter<CalendarDashboardState> {
    // Null follows today's civil date. An explicit selection survives midnight and tab changes.
    private var resume by mutableIntStateOf(0)

    fun resumed() {
        val date = selection.date ?: clock.today()
        if (repository?.isFresh(date.week()) == false) resume++
    }

    @Composable
    override fun present(): CalendarDashboardState {
        var today by remember { mutableStateOf(clock.today()) }
        LaunchedEffect(Unit) { observer.changes.collect { today = clock.today() } }
        val date = selection.date ?: today
        val range = date.week()
        var refresh by remember(range) { mutableIntStateOf(0) }
        val scope = rememberCoroutineScope()
        var pending by remember { mutableStateOf(emptySet<String>()) }
        var failed by remember { mutableStateOf(emptySet<String>()) }
        val holder = remember(range) { mutableStateOf(CalendarDashboardState(date, today, repository?.cached(range))) }
        var state by holder
        val latest by rememberUpdatedState(holder)
        LaunchedEffect(range, refresh, resume) {
            state = state.copy(loading = true, error = null, reason = null)
            try {
                val data = repository?.load(range, refresh > 0) ?: throw AuthenticationFailure()
                state = state.copy(dashboard = repository.cached(range) ?: data, loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = when (e) {
                    is AuthenticationFailure -> R.string.error_calendar_auth
                    is IOException -> R.string.error_calendar_network
                    is BusinessFailure -> R.string.error_calendar_business
                    is HttpException -> when (e.code()) {
                        401 -> R.string.error_calendar_auth
                        403 -> R.string.error_calendar_forbidden
                        else -> R.string.error_calendar_server
                    }
                    else -> R.string.error_calendar_server
                }
                val clear = message == R.string.error_calendar_auth || message == R.string.error_calendar_forbidden
                state = state.copy(
                    dashboard = state.dashboard.takeUnless { clear },
                    loading = false,
                    error = message,
                    reason = (e as? BusinessFailure)?.reason?.take(240),
                )
            }
        }
        fun toggle(meeting: Meeting) {
            val id = meeting.eventId
            if (repository == null || !meeting.canToggle || id in pending) return
            pending += id
            failed -= id
            scope.launch {
                try {
                    if (!repository.toggle(meeting)) return@launch
                    val current = latest.value
                    latest.value = current.copy(dashboard = current.dashboard?.withCompletion(id, !meeting.completed))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is AuthenticationFailure || (e is HttpException && e.code() == 401)) {
                        latest.value = latest.value.copy(dashboard = null, loading = false, error = R.string.error_calendar_auth, reason = null)
                    } else {
                        failed += id
                    }
                } finally {
                    pending -= id
                }
            }
        }
        return state.copy(date = date, today = today, pending = pending, failed = failed) { event ->
            when (event) {
                is CalendarDashboardEvent.Select -> selection.date = event.date.takeUnless { it == today }
                is CalendarDashboardEvent.Toggle -> toggle(event.event)
                CalendarDashboardEvent.Today -> selection.date = null
                CalendarDashboardEvent.Refresh -> {
                    failed = emptySet()
                    refresh++
                }
            }
        }
    }
}

@Inject
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultCalendarRenderer internal constructor(
    private val features: BrandFeatureConfig,
    sessions: CalendarSessions,
    clock: Clock,
    observer: DateTimeObserver,
    @SessionCoroutineScope scope: CoroutineScope,
) : CalendarRenderer {
    private val presenters by lazy {
        sessions.active.map { CalendarDashboardPresenter(it.repository, clock, observer, it.selection) }
            .stateIn(scope, SharingStarted.Eagerly, null)
    }

    @Composable
    override fun Render(modifier: Modifier) {
        if (!features.hasCalendar) return
        val presenter by presenters.collectAsState()
        presenter?.let {
            key(it) {
                var paused by remember { mutableStateOf(false) }
                LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { paused = true }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    if (paused) it.resumed()
                    paused = false
                }
                CalendarDashboardView(it.present(), modifier)
            }
        }
    }
}
