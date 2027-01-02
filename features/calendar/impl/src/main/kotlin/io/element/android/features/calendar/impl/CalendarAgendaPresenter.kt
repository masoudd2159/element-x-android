/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.IOException
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val MAX_PAGES = 24

internal data class AgendaAnchor(val key: String, val date: LocalDate, val offset: Int, val page: Int)

// Only navigation survives a credential renewal. A new login gets a new CalendarSelection.
internal class AgendaSelection {
    var search by mutableStateOf(false)
    var text by mutableStateOf("")
    var query by mutableStateOf(AgendaQuery())
    var normal: AgendaAnchor? = null
    var results: AgendaAnchor? = null

    var anchor: AgendaAnchor?
        get() = if (query.term == null) normal else results
        set(value) {
            if (query.term == null) normal = value else results = value
        }
}

internal enum class Edge { Past, Future }

internal data class Boundary(val page: Int, val loading: Boolean = true, val error: Int? = null, val end: Boolean = false)

internal class AgendaWindow(val query: AgendaQuery, val date: LocalDate, centre: Int = 0) {
    val centrePage = centre
    var past by mutableStateOf(Boundary(centre - 1))
    var future by mutableStateOf(Boundary(centre))
    var content by mutableStateOf(AgendaContent())
    var loaded: TimeMark? = null
    private var firstResponse: TimeMark? = null
    var pages by mutableStateOf(emptyMap<Int, AgendaPage>())
    var partial by mutableStateOf(false)
    var restoring by mutableStateOf(true)
    var fallback by mutableStateOf(emptyMap<Int, AgendaPage>())
    var seekingToday by mutableStateOf(false)

    private val occurrences by derivedStateOf {
        val current = pages.values.asSequence().flatMap { it.meetings }
        val retainedSeries = fallback.values.asSequence().flatMap { it.meetings }.filter { it.recurring }
        OccurrenceIndex(current + retainedSeries)
    }

    fun ambiguous(item: Meeting) = occurrences.ambiguous(item)

    fun coversToday(): Boolean {
        val available = fallback.keys + pages.keys
        return (-1 in available && 0 in available) || content.days.any { it.date == date }
    }
    private val merging = Mutex()

    operator fun get(edge: Edge) = if (edge == Edge.Past) past else future

    operator fun set(edge: Edge, value: Boundary) {
        if (edge == Edge.Past) past = value else future = value
    }

    fun request(edge: Edge, retry: Boolean = false) {
        val boundary = get(edge)
        if (!boundary.loading && !boundary.end && (retry || boundary.error == null)) {
            set(edge, boundary.copy(loading = true, error = null))
        }
    }

    suspend fun fail(edge: Edge, error: Int, page: Int = get(edge).page) = merging.withLock {
        if (get(edge).page == page && get(edge).loading) failLocked(edge, error)
    }

    private suspend fun failLocked(edge: Edge, error: Int) {
        val boundary = get(edge)
        val opposite = if (edge == Edge.Past) Edge.Future else Edge.Past
        if (restoring && !get(opposite).loading) {
            publish(pages)
        }
        set(edge, boundary.copy(loading = false, error = error))
    }

    private suspend fun publish(next: Map<Int, AgendaPage>) {
        // An in-flight retry clears its error before it supplies replacement data.
        // Keep each side until its first page (including an empty one) actually succeeds.
        val confirmed = next.values.flatMap { it.meetings }.mapTo(hashSetOf()) { it.key }
        val singles = next.values.asSequence().flatMap { it.meetings }.filterNot { it.recurring }.map { it.target.id }.toSet()
        val retained = fallback.filterKeys { page ->
            if (page < centrePage) centrePage - 1 !in next else centrePage !in next
        }.mapValues { (_, old) ->
            // An occurrence can cross the pivot between refreshes.
            old.copy(meetings = old.meetings.filterNot { it.key in confirmed || (!it.recurring && it.target.id in singles) })
        }
        val visible = retained + next
        val grouped = withContext(Dispatchers.Default) { groupAgenda(visible, query, date) }
        content = grouped
        partial = visible.values.any { it.partial }
        restoring = false
        fallback = retained
    }

    suspend fun completed(target: CompletionTarget, completed: Boolean) = merging.withLock {
        fun update(source: Map<Int, AgendaPage>) = source.mapValues { (_, page) ->
            page.copy(meetings = page.meetings.mapNotNull { event ->
                when {
                    event.target != target -> event
                    query.completed != null && query.completed != completed -> null
                    else -> event.copy(completed = completed)
                }
            })
        }
        val next = update(pages)
        val saved = update(fallback)
        val grouped = withContext(Dispatchers.Default) { groupAgenda(saved + next, query, date) }
        pages = next
        fallback = saved
        content = grouped
        // Membership changes shift offsets. Rebase only after the server acknowledges the write.
        if (query.completed != null) loaded = null
    }

    suspend fun accept(edge: Edge, page: Int, data: AgendaPage) = merging.withLock {
        // An opposite-edge eviction can change the requested offset while this call waits.
        if (get(edge).page != page || !get(edge).loading) return@withLock
        val next = pages.toMutableMap()
        val keys = data.meetings.mapTo(mutableSetOf()) { it.key }
        val repeated = keys.isNotEmpty() && next.any { (index, other) ->
            (index < 0) == (page < 0) && index != page && other.meetings.size == keys.size && other.meetings.all { it.key in keys }
        }
        if (repeated) {
            failLocked(edge, R.string.error_calendar_period)
            return@withLock
        }
        next[page] = data
        val pastEdge = edge == Edge.Past
        // Eviction is reversible: re-enter the neighbouring page by its original API offset.
        val evicted = if (next.size > MAX_PAGES) {
            val index = if (pastEdge) next.keys.max() else next.keys.min()
            next.remove(index)
            index
        } else {
            null
        }
        val opposite = if (pastEdge) Edge.Future else Edge.Past
        if (!restoring || !get(opposite).loading) {
            publish(next)
        }
        pages = next
        if (firstResponse == null) firstResponse = TimeSource.Monotonic.markNow()
        if (centrePage in next && centrePage - 1 in next && (page == centrePage || page == centrePage - 1)) loaded = firstResponse
        if (evicted != null) {
            set(opposite, Boundary(evicted, loading = false))
        }
        val end = (page < 0) == pastEdge && data.last
        set(edge, Boundary(page + if (pastEdge) -1 else 1, loading = false, end = end))
    }
}

internal class CalendarAgendaPresenter(
    private val repository: CalendarRepository?,
    val selection: AgendaSelection,
    initial: AgendaWindow? = null,
) {
    var window by mutableStateOf(initial)
        private set
    private var normal: AgendaWindow? = null
    private var revision by mutableIntStateOf(0)
    private var refresh by mutableIntStateOf(0)
    var focus by mutableIntStateOf(0)
        private set
    var types by mutableStateOf<List<AgendaType>?>(null)
        private set
    var typeError by mutableStateOf<Int?>(null)
        private set
    private var typeAttempt by mutableIntStateOf(0)

    fun search(value: String) {
        selection.text = value
    }

    fun apply(query: AgendaQuery) {
        if (query == selection.query) return
        if (query.copy(term = null) != selection.query.copy(term = null)) {
            selection.normal = null
            normal = null
        }
        selection.results = null
        selection.query = query
        window = if (query.term == null) normal else null
    }

    fun closeSearch() {
        selection.search = false
        search("")
        apply(selection.query.copy(term = null))
    }

    fun submit(value: String) {
        search(value)
        apply(selection.query.copy(term = value.trim().ifEmpty { null }))
    }

    fun today() {
        val current = window
        if (current == null || current.coversToday()) {
            selection.anchor = null
            focus++
        } else if (current.centrePage == 0 && (current.past.page == -1 || current.future.page == 0)) {
            current.seekingToday = true
            for (edge in Edge.entries) {
                val pivot = if (edge == Edge.Past) -1 else 0
                if (current[edge].page == pivot) retryEdge(current, edge)
            }
        } else {
            current.seekingToday = true
            retry()
        }
    }

    private fun retryEdge(current: AgendaWindow, edge: Edge) {
        when (current[edge].error) {
            R.string.error_calendar_auth, R.string.error_calendar_forbidden -> retry()
            else -> current.request(edge, retry = true)
        }
    }

    fun retry() {
        window?.loaded = null
        refresh++
    }

    fun retryTypes() {
        typeError = null
        typeAttempt++
    }

    fun ambiguous(item: Meeting): Boolean =
        window?.ambiguous(item) == true || (item.recurring && normal !== window && normal?.ambiguous(item) == true)

    fun expire() {
        normal?.loaded = null
        window?.loaded = null
    }

    fun afterMutation(change: EventChange) {
        revision++
        fun snapshot(old: AgendaWindow, anchor: AgendaAnchor?): AgendaWindow {
            val result = AgendaWindow(old.query, old.date, old.centrePage)
            result.fallback = (old.fallback + old.pages).mapValues { (_, page) ->
                page.copy(meetings = page.meetings.mapNotNull(change::retained).filter {
                    old.query.completed == null || it.completed == old.query.completed
                })
            }
            result.content = groupAgenda(result.fallback, old.query, old.date)
            if (anchor != null && anchor.key !in result.content.indices) {
                val index = old.content.indices[anchor.key] ?: 0
                val row = result.content.days.flatMap { it.events }.minByOrNull {
                    kotlin.math.abs((old.content.indices[it.key] ?: 0) - index)
                }
                val next = row?.let { AgendaAnchor(it.key, it.date, anchor.offset, it.page) }
                if (old.query.term == null) selection.normal = next else selection.results = next
                if (old === window) focus++
            }
            return result
        }
        val current = window
        normal = normal?.let { snapshot(it, selection.normal) }
        window = current?.let { if (it.query.term == null && normal != null) normal else snapshot(it, selection.anchor) }
        refresh++
    }

    fun invalidate() {
        normal = null
        window = null
        types = null
        refresh++
        revision++
    }

    suspend fun completed(target: CompletionTarget, completed: Boolean) {
        revision++
        for (cache in listOfNotNull(window, normal).distinct()) {
            cache.completed(target, completed)
        }
        if (selection.query.completed != null) refresh++
    }

    @Composable
    fun AgendaEffects(today: LocalDate, clockChange: Int, resume: Int) {
        val term = selection.text.trim().ifEmpty { null }
        LaunchedEffect(term) {
            if (term != selection.query.term) {
                if (term != null) delay(500)
                apply(selection.query.copy(term = term))
            }
        }
        val query = selection.query
        if (term != query.term) return
        LaunchedEffect(query, today, clockChange, resume, refresh) {
            val old = window
            val stale = old == null || old.date != today || old.loaded?.elapsedNow()?.let { it >= 5.minutes } != false
            if (stale || old.query != query) {
                val anchor = selection.anchor
                val centre = if (old?.seekingToday == true) 0 else anchor?.page?.takeUnless { it == -1 } ?: 0
                val fresh = AgendaWindow(query, today, centre)
                if (old?.query == query) {
                    fresh.seekingToday = old.seekingToday
                    fresh.content = old.content
                    fresh.fallback = (old.fallback + old.pages).entries
                        .sortedBy { kotlin.math.abs(it.key - centre) }
                        .take(MAX_PAGES)
                        .associate { it.toPair() }
                }
                window = fresh
                if (term == null) normal = fresh
            }
        }
        LaunchedEffect(resume) {
            val current = window ?: return@LaunchedEffect
            for (edge in Edge.entries) {
                if (current[edge].error == R.string.error_calendar_network) current.request(edge, retry = true)
            }
        }
        val current = window ?: return
        if (current.seekingToday && !current.restoring && current.coversToday()) {
            LaunchedEffect(current) {
                if (window === current) {
                    current.seekingToday = false
                    selection.anchor = null
                    focus++
                }
            }
        }
        // A filtered mutation or server-side deletion can empty a previously distant window.
        if (!current.restoring && current.content.days.isEmpty() && current.centrePage != 0 &&
            current.past.error == null && current.future.error == null
        ) {
            LaunchedEffect(current) {
                if (current === window) this@CalendarAgendaPresenter.today()
            }
        }
        val version = revision
        for (edge in Edge.entries) {
            val boundary = current[edge]
            if (!boundary.loading) continue
            // Do not evict the other pivot while Today is restoring its neighbour.
            if (current.seekingToday && boundary.page !in -1..0 && current.past.error == null && current.future.error == null) continue
            androidx.compose.runtime.key(edge) {
                LaunchedEffect(current, boundary.page, version) {
                    try {
                        val page = repository?.agenda(query, boundary.page) ?: throw AuthenticationFailure()
                        if (current === window && version == revision) current.accept(edge, boundary.page, page)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (current !== window || version != revision) return@LaunchedEffect
                        val error = e.agendaError()
                        if (error == R.string.error_calendar_auth || error == R.string.error_calendar_forbidden) {
                            normal = null
                            types = null
                            revision++
                            // Detach the entire window, including any in-flight merge.
                            window = AgendaWindow(query, today).apply {
                                restoring = false
                                past = Boundary(-1, loading = false, end = true)
                                future = Boundary(0, loading = false, error = error)
                            }
                        } else {
                            current.fail(edge, error, boundary.page)
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun TypeEffects() {
        LaunchedEffect(typeAttempt) {
            try {
                types = repository?.eventTypes() ?: throw AuthenticationFailure()
                typeError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                typeError = e.agendaError()
                if (typeError == R.string.error_calendar_auth) invalidate()
            }
        }
    }
}

private fun Exception.agendaError() = when (this) {
    is AuthenticationFailure -> R.string.error_calendar_auth
    is IOException -> R.string.error_calendar_network
    is BusinessFailure -> R.string.error_calendar_business
    is MalformedDashboard -> R.string.error_calendar_period
    is HttpException -> when (code()) {
        401 -> R.string.error_calendar_auth
        403 -> R.string.error_calendar_forbidden
        else -> R.string.error_calendar_server
    }
    else -> R.string.error_calendar_server
}
