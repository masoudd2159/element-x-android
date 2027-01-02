/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.usersearch.api.UserRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import poopak.android.brandconfig.BrandFeatureConfig
import retrofit2.HttpException
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.time.Clock

internal sealed interface CalendarDashboardEvent {
    data class Select(val date: LocalDate) : CalendarDashboardEvent
    data class Toggle(val event: Meeting) : CalendarDashboardEvent
    data class Tab(val tab: CalendarTab) : CalendarDashboardEvent
    data class Mode(val mode: CalendarMode) : CalendarDashboardEvent
    data class Page(val delta: Int) : CalendarDashboardEvent
    data class Month(val month: PersianMonth) : CalendarDashboardEvent
    data class CreateOnDate(val date: LocalDate) : CalendarDashboardEvent
    data class OpenDay(val date: LocalDate, val time: LocalTime? = null) : CalendarDashboardEvent
    data class Slot(val date: LocalDate, val time: LocalTime) : CalendarDashboardEvent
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
    val pending: Set<CompletionTarget> = emptySet(),
    val failed: Set<CompletionTarget> = emptySet(),
    val mode: CalendarMode? = null,
    val range: ClosedRange<LocalDate>? = date.week(),
    val minute: Float = 0f,
    val focus: Int = 0,
    val scroll: TimelinePosition = TimelinePosition(),
    val holidays: Set<LocalDate> = emptySet(),
    val tab: CalendarTab = if (mode == null) CalendarTab.DailyDashboard else CalendarTab.Calendar,
    val agenda: CalendarAgendaPresenter? = null,
    val manager: CalendarEventPresenter = CalendarEventPresenter(),
    val eventSink: (CalendarDashboardEvent) -> Unit = {},
)

internal class CalendarDashboardPresenter(
    private val repository: CalendarRepository?,
    private val clock: Clock,
    private val observer: DateTimeObserver,
    private val selection: CalendarSelection = CalendarSelection(),
    users: UserRepository? = null,
    session: String = "",
    writes: CoroutineScope? = null,
) : Presenter<CalendarDashboardState> {
    private val agenda = CalendarAgendaPresenter(repository, selection.agenda)
    private var resume by mutableIntStateOf(0)

    private var reload by mutableIntStateOf(0)
    private val observers = mutableSetOf<(EventChange) -> Unit>()
    private val manager = CalendarEventPresenter(selection.events, repository, users, session, writes, agenda::ambiguous) {
        // Session writes publish on Main. Fold every acknowledgement before recomposition.
        observers.forEach { apply -> apply(it) }
        if (it.completion != null && it.previous != null) {
            agenda.completed(it.previous.target, it.completion)
            agenda.expire()
        } else {
            reload++
            agenda.afterMutation(it)
        }
    }

    fun create(slot: CalendarDashboardEvent.Slot? = null, pressed: LocalDate? = null) {
        if (selection.events.visible || repository == null) return
        val now = java.time.Instant.ofEpochMilli(clock.now().toEpochMilliseconds()).atZone(ZoneId.systemDefault()).toLocalDateTime()
        val date = if (selection.tab == CalendarTab.Events) {
            selection.agenda.anchor?.date?.takeIf {
                selection.agenda.query.term == selection.agenda.text.trim().ifEmpty { null } && agenda.window?.content?.dates?.contains(it) == true
            }
        } else {
            selection.date
        }
        selection.events.edit(EventDraft.create(pressed ?: slot?.date ?: date ?: now.toLocalDate(), slot?.time, now, pressed != null))
    }

    private var observedDate = clock.today()
    private var clockChange by mutableIntStateOf(0)

    fun resumed() {
        val date = selection.date ?: clock.today()
        if (observedDate != clock.today() || (selection.tab == CalendarTab.Calendar && selection.mode.days > 0)) clockChange++
        if (selection.tab == CalendarTab.Events) resume++
        val range = selection.range(date) ?: return
        if (repository?.isFresh(range) == false) resume++
    }

    @Composable
    override fun present(): CalendarDashboardState {
        val mode = selection.mode.takeIf { selection.tab == CalendarTab.Calendar }
        val events = selection.tab == CalendarTab.Events
        val timeline = (mode != null && mode.days > 0) || events
        var tick by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
            observer.changes.collect {
                agenda.expire()
                tick++
            }
        }
        LaunchedEffect(timeline, clockChange) {
            while (timeline) {
                delay(60_000L - clock.now().toEpochMilliseconds() % 60_000L)
                tick++
            }
        }
        val now = remember(tick, clockChange, timeline) {
            java.time.Instant.ofEpochMilli(clock.now().toEpochMilliseconds()).atZone(ZoneId.systemDefault())
        }
        val today = now.toLocalDate()
        observedDate = today
        val date = selection.date ?: today
        if (events) agenda.AgendaEffects(today, tick, resume)
        val range = remember(selection.tab, mode, date) { selection.range(date) }
        val holidays = remember(mode, date) { if (mode == CalendarMode.Year) repository?.cachedHolidays().orEmpty() else emptySet() }
        var refresh by remember(range) { mutableIntStateOf(0) }
        val scope = rememberCoroutineScope()
        val eventsState = manager.state
        var failed by remember { mutableStateOf(emptySet<CompletionTarget>()) }
        val holder = remember(range) {
            mutableStateOf(CalendarDashboardState(date, today, range?.let { repository?.cached(it) }, loading = range != null, scroll = selection.scroll))
        }
        var state by holder
        val latest by rememberUpdatedState(holder)
        DisposableEffect(holder) {
            val apply: (EventChange) -> Unit = { change ->
                change.previous?.let { failed -= it.target }
                state = state.copy(dashboard = state.dashboard?.retained(change))
            }
            observers.add(apply)
            onDispose { observers.remove(apply) }
        }
        LaunchedEffect(range, refresh, resume, reload) {
            if (range == null) return@LaunchedEffect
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
                if (clear) agenda.invalidate()
                state = state.copy(
                    dashboard = state.dashboard.takeUnless { clear },
                    loading = false,
                    error = message,
                    reason = (e as? BusinessFailure)?.reason?.take(240),
                )
            }
        }
        fun toggle(meeting: Meeting) {
            val id = meeting.target
            if (repository == null || !meeting.canToggle || id in eventsState.pending) return
            failed -= id
            manager.toggle(scope, meeting) { e ->
                if (e is AuthenticationFailure || (e is HttpException && e.code() == 401)) {
                    agenda.invalidate()
                    latest.value = latest.value.copy(dashboard = null, loading = false, error = R.string.error_calendar_auth, reason = null)
                } else {
                    failed += id
                }
            }
        }
        return state.copy(
            tab = selection.tab,
            agenda = agenda,
            manager = manager,
            date = date,
            today = today,
            pending = eventsState.pending,
            failed = failed,
            mode = mode,
            range = range,
            minute = if (timeline) now.toLocalTime().minutes() else 0f,
            focus = if (timeline || mode == CalendarMode.Year) selection.focus else 0,
            holidays = holidays,
        ) { event ->
            when (event) {
                is CalendarDashboardEvent.Select -> selection.select(event.date.takeUnless { it == today })
                is CalendarDashboardEvent.Tab -> selection.tab = event.tab
                is CalendarDashboardEvent.Mode -> selection.mode = event.mode
                is CalendarDashboardEvent.Page -> selection.page(event.delta, today)
                is CalendarDashboardEvent.Month -> selection.openMonth(event.month, today)
                is CalendarDashboardEvent.CreateOnDate -> if (selection.tab == CalendarTab.DailyDashboard) create(pressed = event.date)
                is CalendarDashboardEvent.OpenDay -> {
                    event.time?.let {
                        selection.scroll.request(event.date, it.minutes())
                        selection.focus++
                    }
                    if (event.date != date) selection.select(event.date.takeUnless { it == today })
                    selection.mode = CalendarMode.Day
                }
                is CalendarDashboardEvent.Slot -> create(event)
                is CalendarDashboardEvent.Toggle -> toggle(event.event)
                CalendarDashboardEvent.Today -> {
                    if (clock.today() != today) clockChange++
                    selection.select(null)
                    selection.scroll.clear()
                    selection.focus++
                }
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
    users: UserRepository,
    client: MatrixClient,
    clock: Clock,
    observer: DateTimeObserver,
    @SessionCoroutineScope scope: CoroutineScope,
) : CalendarRenderer {
    private val presenters by lazy {
        val writes = CoroutineScope(scope.coroutineContext + kotlinx.coroutines.Dispatchers.Main.immediate)
        sessions.active.map { CalendarDashboardPresenter(it.repository, clock, observer, it.selection, users, client.sessionId.value, writes) }
            .stateIn(scope, SharingStarted.Eagerly, null)
    }

    override fun createEvent() {
        if (features.hasCalendar) presenters.value?.create()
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
