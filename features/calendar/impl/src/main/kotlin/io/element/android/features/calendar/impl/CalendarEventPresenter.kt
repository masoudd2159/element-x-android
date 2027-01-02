/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.element.android.libraries.usersearch.api.UserRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.io.IOException
import java.time.LocalDate

internal val reminderChoices = listOf(null, 5, 10, 15, 60, 1440)

internal enum class Panel { Retry, Types, Reminder, Repeat, Custom, Guests, Actions, Delete, Save, Discard, StartDate, EndDate, StartTime, EndTime, Until }

internal class EventNotice(val label: Int)

internal data class EventChange(val previous: Meeting?, val scope: EventScope, val completion: Boolean? = null) {
    // TMS has no documented series key. Only the selected occurrence is certain until refresh.
    fun retained(event: Meeting): Meeting? {
        if (previous == null || event.target != previous.target) return event
        return completion?.let { event.copy(completed = it) }
    }
}

internal fun Dashboard.retained(change: EventChange): Dashboard {
    if (change.previous == null) return this
    return mapValues { (_, day) -> day.copy(events = day.events.mapNotNull(change::retained)) }
}

internal class EventSession {
    var selected by mutableStateOf<Meeting?>(null)
    var details by mutableStateOf<EventDetails?>(null)
    var original by mutableStateOf<EventDraft?>(null)
    var draft by mutableStateOf<EventDraft?>(null)
    var panel by mutableStateOf<Panel?>(null)
    var pending by mutableStateOf(emptySet<CompletionTarget>())
    var busy by mutableStateOf(false)
    var error by mutableStateOf<Int?>(null)
    val notices = androidx.compose.runtime.mutableStateListOf<EventNotice>()
    var uncertain by mutableStateOf<EventDraft?>(null)
    var reviewed by mutableStateOf<Day?>(null)
    var displayDate: LocalDate? = null
        private set
    var types by mutableStateOf<List<AgendaType>>(emptyList())
    var typeFailure by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var custom by mutableStateOf<Rule?>(null)
    var guests by mutableStateOf<Map<String, Guest>>(emptyMap())
    var query by mutableStateOf("")
    val visible get() = selected != null || draft != null
    val changed get() = original?.let { draft?.changed(it) } == true

    fun open(event: Meeting, day: LocalDate = event.occurrence) {
        if (visible) return
        displayDate = day.takeIf { it in event.occurrence..event.visibleEnd } ?: event.occurrence
        selected = event
    }

    fun edit(value: EventDraft) {
        if (busy || draft != null) return
        original = value
        draft = value
        error = null
    }

    fun change(value: EventDraft) {
        if (!busy) draft = value
    }

    fun back() {
        if (busy) return
        when (panel) {
            Panel.Until -> panel = Panel.Custom
            Panel.Discard -> panel = null
            null -> when {
                changed -> panel = Panel.Discard
                draft != null -> discard()
                else -> close()
            }
            else -> panel = null
        }
    }

    fun discard() {
        panel = null
        draft = null
        original = null
        uncertain = null
        reviewed = null
        custom = null
        guests = emptyMap()
        query = ""
        error = null
    }

    fun close() {
        discard()
        displayDate = null
        selected = null
        details = null
    }
}

internal class CalendarEventPresenter(
    val state: EventSession = EventSession(),
    private val repository: CalendarRepository? = null,
    private val users: UserRepository? = null,
    val session: String = "",
    private val writes: CoroutineScope? = null,
    private val ambiguous: (Meeting) -> Boolean = { false },
    private val invalidate: suspend (EventChange) -> Unit = {},
) {
    suspend fun load() = with(state) {
        val item = selected ?: return@with
        if (loading || busy || item.target in pending) return@with
        loading = true
        error = null
        try {
            val result = repository?.details(item) ?: throw AuthenticationFailure()
            if (selected === item) {
                details = if (ambiguous(item)) result.readOnly() else result
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (selected === item) {
                details = details?.readOnly()?.copy(complete = false)
                error = e.messageId(R.string.error_calendar_details)
            }
        } finally {
            loading = false
        }
    }

    suspend fun catalogue() = with(state) {
        typeFailure = false
        try {
            val options = repository?.eventTypes().orEmpty().filter { it.number in 0..8 }
            if (options.isNotEmpty()) types = options
            typeFailure = options.isEmpty()
            if (selected == null && draft?.type == null && types.isNotEmpty()) {
                val default = types.firstOrNull { it.title == "شخصی" || it.title.equals("Personal", true) } ?: types.first()
                original = original?.copy(type = default.number)
                draft = draft?.copy(type = default.number)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            typeFailure = true
        }
    }

    suspend fun search(query: String): List<Guest> {
        var results = emptyList<Guest>()
        users?.search(query)?.collect { response ->
            if (!response.isSearching) {
                results = response.results.filterNot { it.isUnresolved }.mapNotNull {
                    val user = it.matrixUser
                    if (user.userId.value == session) return@mapNotNull null
                    val name = localName(user.userId.value, session) ?: return@mapNotNull null
                    Guest(name, user.displayName?.takeIf(String::isNotBlank) ?: name, user.avatarUrl)
                }.distinctBy { it.name }
            }
        }
        return results
    }

    fun holidays() = repository?.cachedHolidays().orEmpty()

    suspend fun review() {
        val date = state.uncertain?.from?.toLocalDate() ?: return
        if (state.busy || repository == null) return
        state.busy = true
        state.reviewed = null
        state.error = null
        try {
            state.reviewed = repository.load(date..date, true)[date] ?: Day(false, emptyList(), emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.error = e.messageId(R.string.error_calendar_server)
        } finally {
            state.busy = false
        }
    }

    fun save(scope: CoroutineScope, target: EventScope = EventScope.Single, confirmed: Boolean = false) {
        val draft = state.draft ?: return
        val detail = state.details
        if (!draft.valid || (state.selected != null && (detail?.manageable != true || !state.changed))) return
        if (state.busy || detail != null && !canTarget(detail)) return
        if (state.uncertain != null && !confirmed) {
            state.panel = Panel.Retry
            return
        }
        val success = if (detail == null) R.string.screen_calendar_created else R.string.screen_calendar_saved
        write(scope, success, EventChange(detail?.meeting, target)) {
            save(draft, detail, target)
            state.close()
        }
    }

    private fun canTarget(detail: EventDetails): Boolean {
        if (!ambiguousCompletion(detail.meeting)) return true
        state.details = detail.readOnly().copy(complete = false)
        state.panel = null
        state.error = R.string.error_calendar_details
        return false
    }

    fun delete(scope: CoroutineScope, target: EventScope) {
        val detail = state.details ?: return
        if (target !in detail.allowedDeleteScopes || !canTarget(detail)) return
        write(scope, R.string.screen_calendar_deleted, EventChange(detail.meeting, target)) {
            delete(detail, target)
            state.close()
        }
    }

    fun remind(scope: CoroutineScope, minutes: Int?) {
        val detail = state.details ?: return
        if (!detail.personal || !canTarget(detail)) return
        val requested = minutes ?: 0
        if (detail.reminderKnown && detail.draft.reminder == requested) return
        write(scope, R.string.screen_calendar_reminded) {
            remind(detail, minutes)
            state.details = detail.copy(draft = detail.draft.copy(reminder = requested), reminderKnown = true)
        }
    }

    fun ambiguousCompletion(event: Meeting) = ambiguous(event) || repository?.ambiguous(event) == true

    fun toggle(scope: CoroutineScope, item: Meeting? = null, onFailure: (Exception) -> Unit = {}) {
        val detail = if (item == null) state.details ?: return else null
        val event = item ?: requireNotNull(detail).meeting
        val target = event.target
        if (state.pending.any { it.id == target.id }) {
            completionLog("duplicate ignored")
            return
        }
        if (repository == null || !event.canToggle || ambiguousCompletion(event)) {
            completionLog("rejected unavailable or ambiguous")
            if (detail != null) state.error = R.string.error_calendar_details
            return
        }
        if (detail != null && (state.busy || state.loading || !detail.completionAuthorized || !canTarget(detail))) return
        if (detail != null) {
            state.busy = true
            state.error = null
        }
        state.pending += target
        (writes ?: scope).launch {
            try {
                if (!repository.toggle(event)) {
                    completionLog("write already active or target changed")
                    return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (detail != null) state.error = R.string.error_calendar_completion
                completionLog("failed cache unchanged")
                onFailure(e)
                return@launch
            }

            val done = !event.completed
            state.selected?.takeIf { it.target == event.target }?.let { state.selected = it.copy(completed = done) }
            state.details?.takeIf { it.meeting.target == event.target }?.let {
                state.details = it.copy(meeting = it.meeting.copy(completed = done))
            }
            invalidate(EventChange(event, EventScope.Single, done))
            completionLog("UI published completed=$done")
        }.invokeOnCompletion {
            // A cancelled dispatcher can skip the coroutine body entirely.
            state.pending -= target
            completionLog("pending released")
            if (detail != null) state.busy = false
        }
    }

    private fun write(scope: CoroutineScope, success: Int, change: EventChange? = null, action: suspend CalendarRepository.() -> Unit) {
        if (state.busy || state.loading || repository == null) return
        state.panel = null
        state.busy = true
        state.error = null
        fun unknown() {
            if (success == R.string.screen_calendar_created) {
                state.uncertain = state.draft
                state.reviewed = null
            } else {
                state.error = R.string.error_calendar_uncertain
            }
        }
        (writes ?: scope).launch {
            var refresh: EventChange? = null
            try {
                repository.action()
                refresh = change
                state.notices.add(EventNotice(success))
            } catch (e: CancellationException) {
                unknown()
                refresh = change?.copy(previous = null, completion = null)
                throw e
            } catch (e: Exception) {
                val message = e.messageId(R.string.error_calendar_uncertain)
                if (message == R.string.error_calendar_uncertain || e is HttpException && e.code() == 408) {
                    unknown()
                    refresh = change?.copy(previous = null, completion = null)
                } else {
                    state.error = message
                }
            } finally {
                state.busy = false
                refresh?.let { invalidate(it) }
            }
        }
    }

    private fun Exception.messageId(fallback: Int) = when {
        this is AuthenticationFailure || this is HttpException && code() == 401 -> R.string.error_calendar_auth
        this is HttpException && code() == 403 -> R.string.error_calendar_forbidden
        this is BusinessFailure || this is HttpException && code() in 400..499 -> R.string.error_calendar_business
        this is IOException && fallback == R.string.error_calendar_details -> R.string.error_calendar_network
        else -> fallback
    }
}
