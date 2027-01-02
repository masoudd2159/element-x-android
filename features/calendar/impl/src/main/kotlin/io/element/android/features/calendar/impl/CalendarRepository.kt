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
import dev.zacsweers.metro.Inject
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.RequestBody
import poopak.android.auth.PoopakJwtRepository
import poopak.android.auth.httpsRoot
import poopak.android.auth.poopakCredentials
import poopak.android.brandconfig.BrandHosts
import retrofit2.HttpException
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import java.time.LocalDate
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

@Serializable
internal class Login(val token: String)

@Serializable
internal class Ticket(@SerialName("access_token") val accessToken: String? = null)

internal interface CalendarApi {
    @GET("tms/Calendar/api/Events/Get/{eventId}")
    suspend fun details(@Header("Authorization") bearer: String, @Path("eventId") id: String): Envelope

    @POST("tms/Calendar/api/Events/CreateForMyself")
    suspend fun create(@Header("Authorization") bearer: String, @Body body: RequestBody): Envelope

    @PUT("tms/Calendar/api/Events/Update/{eventId}")
    suspend fun update(@Header("Authorization") bearer: String, @Path("eventId") id: String, @Body body: UpdateEventDto): Envelope

    @DELETE("tms/Calendar/api/Events/Delete/{eventId}")
    suspend fun delete(@Header("Authorization") bearer: String, @Path("eventId") id: String, @Query("scope") scope: Int): Envelope

    @PUT("tms/Calendar/api/Events/SetReminder/{eventId}")
    suspend fun remind(
        @Header("Authorization") bearer: String,
        @Path("eventId") id: String,
        @Query("reminderBeforeStartMin") minutes: Int,
    ): Envelope

    @POST("tms/api/Account/PoopakLogin")
    suspend fun login(@Body credentials: Login): Ticket

    @GET("tms/Calendar/api/Events/GetMyEvents")
    suspend fun myEvents(
        @Header("Authorization") bearer: String,
        @Query("order") order: Int,
        @Query("term") term: String?,
        @Query("type") type: Int?,
        @Query("isCompleted") isCompleted: Boolean?,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
    ): Envelope

    @GET("tms/Calendar/api/Events/Dashboard")
    suspend fun dashboard(@Header("Authorization") bearer: String, @Query("from") from: String, @Query("to") to: String): Envelope

    @PUT("tms/Calendar/api/Events/Complete/{eventId}")
    suspend fun complete(@Header("Authorization") bearer: String, @Path("eventId") eventId: String): retrofit2.Response<Envelope>

    @PUT("tms/Calendar/api/Events/InComplete/{eventId}")
    suspend fun incomplete(@Header("Authorization") bearer: String, @Path("eventId") eventId: String): retrofit2.Response<Envelope>

    @GET("tms/Calendar/api/Events/GetEventTypes")
    suspend fun types(@Header("Authorization") bearer: String): Envelope
}

internal class AuthenticationFailure : Exception()

@Inject
internal class CalendarSessions(client: MatrixClient, hosts: BrandHosts, store: SessionStore, auth: PoopakJwtRepository) {
    private val backend = httpsRoot("https://${hosts.backendHost}")
    private val services = httpsRoot("https://${hosts.servicesHost}")
    private val user = client.sessionId.value
    private val device = client.deviceId.value
    private fun SessionData?.credentials() = backend?.let { poopakCredentials(it, user, device) }
    private val api by lazy { auth.createApi(checkNotNull(services), CalendarApi::class.java) }

    val active = flow {
        var current: CalendarRepository? = null
        var selection = CalendarSelection()
        var login: Long? = null
        try {
            store.sessionsFlow().map { it.firstOrNull().credentials() }.distinctUntilChanged().collect { session ->
                current?.close()
                if (session == null || current == null || session.loginTimestamp != login) selection = CalendarSelection()
                login = session?.loginTimestamp
                current = if (session == null || services == null) {
                    null
                } else {
                    CalendarRepository(user, api, verify = {
                        if (store.getLatestSession().credentials() != session) throw AuthenticationFailure()
                    }) {
                        auth.authenticate(checkNotNull(backend), session.accessToken).jwt
                    }
                }
                emit(ActiveCalendar(current, selection))
            }
        } finally {
            current?.close()
        }
    }
}

internal class ActiveCalendar(val repository: CalendarRepository?, val selection: CalendarSelection)

// Each generation owns its own credentials, catalogue and pending requests. Dropping the
// generation also isolates late, non-cooperative responses from the next generation.
internal class CalendarRepository(
    private val user: String,
    private val api: CalendarApi,
    private val verify: suspend () -> Unit,
    private val time: TimeSource = TimeSource.Monotonic,
    private val freshness: Duration = 5.minutes,
    private val jwt: suspend () -> String,
) {
    private data class Cached(val dashboard: Dashboard, val loaded: TimeMark, val stale: Boolean = false) {
        val occurrences = OccurrenceIndex(dashboard.values.asSequence().flatMap { it.events })
        val complete = dashboard.values.none { it.incomplete }
    }

    private class Read(val range: ClosedRange<LocalDate>) {
        var superseded = false
    }

    private val cache = LinkedHashMap<ClosedRange<LocalDate>, Cached>(8, 0.75f, true)
    private var snapshots by mutableStateOf(emptyList<Cached>())

    // Called with the cache lock held. Compose readers never acquire the lock.
    private fun publishSnapshots() {
        snapshots = cache.values.toList()
    }

    private class DetailRead(val id: String) {
        var superseded = false
    }

    private var generation: Generation? = Generation()

    private inner class Generation {
        val pending = mutableMapOf<ClosedRange<LocalDate>, Deferred<Dashboard>>()
        val reads = mutableListOf<Read>()
        val writes = mutableMapOf<String, Job>()
        val details = mutableSetOf<DetailRead>()

        fun beginWrite(id: String, job: Job) {
            writes[id] = job
            details.forEach { if (it.id == id) it.superseded = true }
        }

        var revision = 0L
        private val authLock = Mutex()
        private var ticket: Ticket? = null
        private val typesLock = Mutex()
        private var types: List<JsonObject>? = null

        suspend fun checkActive() {
            currentCoroutineContext().ensureActive()
            verify()
            synchronized(cache) { if (generation !== this) throw AuthenticationFailure() }
        }

        private suspend fun authenticate(rejected: Ticket?): Ticket = authLock.withLock {
            checkActive()
            ticket?.takeUnless { it === rejected } ?: try {
                ticket = null
                val login = Login(jwt())
                checkActive()
                api.login(login).also {
                    checkActive()
                    if (it.accessToken.isNullOrBlank() || it.accessToken.any { char -> char !in '!'..'~' }) throw AuthenticationFailure()
                    ticket = it
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: java.io.IOException) {
                throw e
            } catch (e: HttpException) {
                if (e.code() == 403 || e.code() >= 500) throw e
                throw AuthenticationFailure()
            } catch (_: Exception) {
                throw AuthenticationFailure()
            }
        }

        private suspend fun request(call: suspend (String) -> Envelope): Pair<Ticket, List<JsonObject>> {
            val (login, response) = authenticated(call)
            return login to response.items()
        }

        suspend fun authenticated(call: suspend (String) -> Envelope): Pair<Ticket, Envelope> {
            var current = authenticate(null)
            val result = try {
                call("Bearer ${current.accessToken}")
            } catch (e: HttpException) {
                if (e.code() != 401) throw e
                current = authenticate(current)
                call("Bearer ${current.accessToken}")
            }
            checkActive()
            return current to result
        }

        private var typesLoaded: TimeMark? = null

        suspend fun catalogue() = typesLock.withLock {
            val previous = typesLoaded
            if (previous != null && previous.elapsedNow() < freshness) return@withLock types.orEmpty()
            request(api::types).second.also {
                if (it.isNotEmpty() && it.none { row -> row.eventType() != null }) throw MalformedDashboard()
                types = it
                typesLoaded = time.markNow()
            }
        }

        suspend fun metadata(optional: Boolean = false): List<JsonObject> {
            return try {
                catalogue()
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                if (e.code() == 401 || (!optional && e.code() == 403)) throw e
                types.orEmpty()
            } catch (e: AuthenticationFailure) {
                throw e
            } catch (_: Exception) {
                types.orEmpty()
            }
        }

        suspend fun fetch(read: Read): Dashboard {
            val range = read.range
            repeat(3) {
                val before = synchronized(cache) { revision }
                val (login, envelope) = authenticated { api.dashboard(it, range.start.toString(), range.endInclusive.toString()) }
                val rows = envelope.items()
                val identity = CalendarIdentity.fromLogin(user, login.accessToken.orEmpty())
                val data = rows.dashboard(range, identity, if (rows.needsTypes()) metadata() else emptyList())
                // An unassignable row may belong to any bucket. Only an explicit array
                // in an identifiable bucket can confirm removals.
                val confirmed = mutableSetOf<LocalDate>()
                var malformed = rows.size != (envelope.data as JsonArray).size
                for (row in rows) {
                    val date = row.bucketDate()
                    if (date == null) {
                        malformed = true
                    } else if (row["events"] is JsonArray) {
                        confirmed.add(date)
                    }
                }
                checkActive()
                val context = currentCoroutineContext()
                synchronized(cache) {
                    context.ensureActive()
                    if (generation !== this) throw AuthenticationFailure()
                    // A newer overlapping read won. Never publish this response, even after LRU eviction.
                    if (read.superseded) {
                        fresh(range)?.let { return it }
                        reads.remove(read)
                        reads.add(read)
                        read.superseded = false
                        return@synchronized
                    }
                    if (before != revision) return@synchronized
                    val result = reconcile(range, data, confirmed, malformed)
                    reads.takeWhile { it !== read }.forEach { older ->
                        if (older.range.overlaps(range)) older.superseded = true
                    }
                    return result
                }
            }
            // Repeatedly superseded reads must yield to a user-initiated refresh.
            throw MalformedDashboard()
        }
    }

    private fun ClosedRange<LocalDate>.overlaps(other: ClosedRange<LocalDate>) = start <= other.endInclusive && other.start <= endInclusive

    // Called under the cache lock. An empty successful array is the existing TMS empty-period
    // response. In a non-empty response an omitted bucket is unknown, never proof of deletion.
    private fun reconcile(range: ClosedRange<LocalDate>, data: Dashboard, confirmed: Set<LocalDate>, malformed: Boolean): Dashboard {
        val authoritative = if (malformed) emptySet() else confirmed.filterTo(mutableSetOf()) { data[it]?.incomplete == false }
        // A reschedule changes the start-based key. Only a non-series ID identifies a
        // single event across dates. For a series, distinct occurrence keys must survive.
        val incoming = data.values.flatMap { it.events }
        val keys = incoming.mapTo(mutableSetOf()) { it.key }
        val singles = incoming.filterNot { it.recurring }.groupBy { it.target.id }
        val result = if (data.isEmpty()) {
            emptyMap()
        } else {
            range.days().associateWith { date ->
                if (date in authoritative) return@associateWith data.getValue(date)
                val day = data[date] ?: Day(false, emptyList(), emptyList())
                val previous = cache.entries.filter { date in it.key }
                    .minByOrNull { it.value.loaded.elapsedNow() }?.value?.dashboard?.get(date)
                    ?: return@associateWith day.copy(incomplete = true)
                val retained = previous.events.filterNot { old ->
                    old.key in keys || (!old.recurring && old.target.id in singles) ||
                        // A confirmed removal on another segment invalidates the old span.
                        authoritative.any { it in old.occurrence..old.visibleEnd }
                }
                Day(
                    holiday = day.holiday || previous.holiday,
                    occasions = (day.occasions + previous.occasions).distinct(),
                    events = (day.events + retained).sortedBy { if (it.allDay) null else it.start },
                    incomplete = true,
                )
            }
        }
        // Discard the whole conflicting snapshot. A removed occurrence may have moved to
        // another day, and a multiday edit may also change segments outside this range.
        cache.entries.removeAll { (other, cached) ->
            other.overlaps(range) && (maxOf(range.start, other.start)..minOf(range.endInclusive, other.endInclusive)).days().any { date ->
                cached.dashboard[date] != result[date]
            }
        }
        // A move can also supersede a day in a disjoint range. Keep other events
        // and multiday segments with the same target until their next refresh.
        if (!malformed && singles.isNotEmpty()) {
            val replacements = singles.mapValues { (_, rows) -> rows.map { it.target }.distinct().singleOrNull() }
            cache.entries.forEach { entry ->
                val old = entry.value
                var changed = false
                val days = old.dashboard.mapValues { (_, day) ->
                    val events = day.events.filterNot { item ->
                        !item.recurring && replacements[item.target.id]?.let { it != item.target } == true
                    }
                    if (events.size == day.events.size) return@mapValues day
                    changed = true
                    day.copy(events = events)
                }
                if (changed) entry.setValue(old.copy(dashboard = days, stale = true))
            }
        }
        cache[range] = Cached(result, time.markNow())
        if (cache.size > 8) cache.remove(cache.keys.first())
        publishSnapshots()
        return result
    }

    private fun retire(expected: Generation? = null, close: Boolean = false, except: Job? = null) {
        val obsolete = synchronized(cache) {
            val current = generation ?: return
            if (expected != null && expected !== current) return
            generation = if (close) null else Generation()
            cache.clear()
            publishSnapshots()
            current.pending.values + current.writes.values
        }
        obsolete.forEach { if (it !== except) it.cancel() }
    }

    fun close() = retire(close = true)

    fun invalidate() = retire()

    fun cachedHolidays(): Set<LocalDate> = synchronized(cache) {
        val holidays = mutableSetOf<LocalDate>()
        cache.entries.sortedByDescending { it.value.loaded.elapsedNow() }.forEach { (range, cached) ->
            holidays.removeAll { it in range }
            cached.dashboard.forEach { (date, day) -> if (day.holiday) holidays.add(date) }
        }
        holidays
    }

    private fun snapshot(range: ClosedRange<LocalDate>, freshOnly: Boolean = false): Dashboard? {
        val key = cache.entries.asSequence()
            .filter { (other, value) ->
                range.start in other && range.endInclusive in other &&
                    (value.complete || (!freshOnly && other == range)) &&
                    (!freshOnly || !value.stale && value.loaded.elapsedNow() < freshness)
            }
            .minByOrNull { it.value.loaded.elapsedNow() }?.key ?: return null
        val data = checkNotNull(cache[key]).dashboard
        return if (key == range) data else data.filterKeys { it in range }
    }

    private fun fresh(range: ClosedRange<LocalDate>) = snapshot(range, freshOnly = true)

    fun cached(range: ClosedRange<LocalDate>) = synchronized(cache) { snapshot(range) }

    fun isFresh(range: ClosedRange<LocalDate>) = synchronized(cache) { fresh(range) != null }

    private suspend fun <T> agendaRead(catalogueOnly: Boolean = false, block: suspend Generation.() -> T): T = withContext(Dispatchers.Default) {
        val owner = synchronized(cache) { generation } ?: throw AuthenticationFailure()
        try {
            owner.checkActive()
            val result = owner.block()
            owner.checkActive()
            result
        } catch (e: AuthenticationFailure) {
            retire(owner)
            throw e
        } catch (e: HttpException) {
            if (e.code() == 401 || (!catalogueOnly && e.code() == 403)) retire(owner)
            throw e
        }
    }

    suspend fun eventTypes() = agendaRead(catalogueOnly = true) {
        catalogue().mapNotNull { it.eventType() }.distinctBy { it.number }
    }

    suspend fun agenda(query: AgendaQuery, page: Int) = agendaRead {
        val (login, response) = authenticated { bearer ->
            try {
                api.myEvents(bearer, if (page < 0) 1 else 0, query.term, query.type, query.completed, pageOffset(page), PAGE_SIZE)
            } catch (e: HttpException) {
                if (!e.isEmptyAgendaResult()) throw e
                Envelope(true, JsonArray(emptyList()))
            }
        }
        if (response.isEmptyAgendaResult()) return@agendaRead AgendaPage(emptyList(), 0)
        val rows = response.agendaRows()
        val types = if (rows.any { it is JsonObject && it.needsType() }) metadata(optional = true) else emptyList()
        rows.toPage(CalendarIdentity.fromLogin(user, login.accessToken.orEmpty()), types)
    }

    suspend fun details(selected: Meeting) = agendaRead(catalogueOnly = true) {
        require(CalendarIdentity.validId(selected.eventId))
        val read = DetailRead(selected.target.id)
        synchronized(cache) {
            if (read.id in writes) throw MalformedDashboard()
            details.add(read)
        }
        try {
            val (login, row) = try {
                val (ticket, result) = authenticated { api.details(it, selected.eventId) }
                if (result.isSuccess != true) throw BusinessFailure(null)
                ticket to (result.data as? JsonObject)
            } catch (e: HttpException) {
                // Some deployments only expose the legacy dashboard. Require a unique, fresh record.
                if (e.code() != 404 && e.code() != 405) throw e
                val date = selected.occurrence.toString()
                val (ticket, result) = authenticated { api.dashboard(it, date, date) }
                val day = result.items().singleOrNull { it.bucketDate() == selected.occurrence }
                val events = day?.get("events") as? JsonArray
                ticket to events?.filterIsInstance<JsonObject>()?.singleOrNull { it.text("id") == selected.eventId }
            }
            val identity = CalendarIdentity.fromLogin(user, login.accessToken.orEmpty())
            val detail = row?.details(selected, identity, user) ?: throw MalformedDashboard()
            synchronized(cache) {
                if (generation !== this) throw AuthenticationFailure()
                if (read.superseded || read.id in writes) throw MalformedDashboard()
                if (ambiguous(selected)) detail.readOnly() else detail
            }
        } finally {
            synchronized(cache) { details.remove(read) }
        }
    }

    // Expiry requires a refresh, but cannot resolve a UUID conflict in a retained snapshot.
    internal fun ambiguous(selected: Meeting) = snapshots.any { it.occurrences.ambiguous(selected) }

    suspend fun save(draft: EventDraft, original: EventDetails?, scope: EventScope) {
        mutate(original, draft, scope) { bearer ->
            if (original == null) {
                api.create(bearer, draft.createBody().oneShot())
            } else {
                api.update(bearer, original.meeting.eventId, draft.updateBody(original, scope))
            }
        }
    }

    suspend fun delete(original: EventDetails, scope: EventScope) {
        require(scope in original.allowedDeleteScopes)
        mutate(original, null, scope) { api.delete(it, original.meeting.eventId, scope.code) }
    }

    suspend fun remind(original: EventDetails, minutes: Int?) {
        require(original.personal && minutes in reminderChoices)
        mutate(original, null, null) { api.remind(it, original.meeting.eventId, minutes ?: 0) }
    }

    private suspend fun mutate(
        original: EventDetails?,
        draft: EventDraft?,
        scope: EventScope?,
        call: suspend (String) -> Envelope,
    ) = coroutineScope {
        val id = original?.meeting?.target?.id.orEmpty()
        require(original == null || CalendarIdentity.validId(id))
        val job = coroutineContext.job
        val owner = synchronized(cache) {
            val current = generation ?: throw AuthenticationFailure()
            require(original == null || !ambiguous(original.meeting))
            check(id !in current.writes)
            current.beginWrite(id, job)
            current
        }
        var invalidate = true
        var confirmed = false
        try {
            owner.checkActive()
            val result = owner.authenticated(call).second
            invalidate = result.isSuccess != false
            if (result.isSuccess == false) throw BusinessFailure(null)
            if (result.isSuccess != true) throw MalformedDashboard()
            if (original == null) result.checkCreatedEvents()
            confirmed = true
        } catch (e: AuthenticationFailure) {
            retire(owner, except = job)
            throw e
        } catch (e: HttpException) {
            if (e.code() == 401) retire(owner, except = job)
            throw e
        } finally {
            // Fence older reads even on timeout, but only remove a confirmed occurrence.
            synchronized(cache) {
                owner.writes.remove(id, job)
                if (generation === owner && invalidate) {
                    owner.revision++
                    if (scope != null) {
                        val change = EventChange(original?.meeting.takeIf { confirmed }, scope)
                        val spans = listOfNotNull(original?.draft, draft)
                        cache.entries.forEach { entry ->
                            if (spans.any { it.rule != null || entry.key.overlaps(it.from.toLocalDate()..it.to.toLocalDate()) }) {
                                val old = entry.value
                                entry.setValue(old.copy(dashboard = old.dashboard.retained(change), stale = true))
                            }
                        }
                    }
                    publishSnapshots()
                }
            }
        }
    }

    suspend fun toggle(event: Meeting) = coroutineScope {
        require(event.canToggle)
        // Serialise all writes for one wire UUID, even when its spelling differs across responses.
        val id = event.target.id
        val job = coroutineContext.job
        val owner = synchronized(cache) {
            val current = generation ?: throw AuthenticationFailure()
            if (id in current.writes || ambiguous(event)) return@coroutineScope false
            current.beginWrite(id, job)
            current
        }
        fun expireCompletion(confirmed: Boolean) {
            synchronized(cache) {
                if (generation !== owner) {
                    if (confirmed) throw AuthenticationFailure()
                    return
                }
                owner.revision++
                var affected = 0
                cache.entries.forEach { entry ->
                    val old = entry.value
                    if (old.dashboard.values.any { day -> day.events.any { it.target == event.target } }) {
                        // Keep the last confirmed value visible, but revalidate on the next load.
                        affected++
                        val snapshot = if (confirmed) old.dashboard.withCompletion(event.target, !event.completed) else old.dashboard
                        entry.setValue(old.copy(dashboard = snapshot, stale = true))
                    }
                }
                publishSnapshots()
                completionLog("cache confirmed=$confirmed affected=$affected")
            }
        }
        try {
            val response = owner.authenticated { bearer ->
                completionLog(if (event.completed) "request InComplete" else "request Complete")
                val result = if (event.completed) api.incomplete(bearer, event.eventId) else api.complete(bearer, event.eventId)
                completionLog("http=${result.code()} isSuccess=${result.body()?.isSuccess}")
                if (!result.isSuccessful) throw HttpException(result)
                result.body() ?: throw MalformedDashboard()
            }.second
            if (response.isSuccess != true) throw BusinessFailure(null)
            expireCompletion(confirmed = true)
            true
        } catch (e: AuthenticationFailure) {
            retire(owner, except = job)
            throw e
        } catch (e: HttpException) {
            // A forbidden write does not imply that dashboard read access has been revoked.
            if (e.code() == 401) retire(owner, except = job)
            throw e
        } catch (e: CancellationException) {
            expireCompletion(confirmed = false)
            throw e
        } catch (e: java.io.IOException) {
            expireCompletion(confirmed = false)
            throw e
        } finally {
            completionLog("write finished")
            synchronized(cache) { owner.writes.remove(id, job) }
        }
    }

    suspend fun load(range: ClosedRange<LocalDate>, refresh: Boolean): Dashboard {
        val owner = synchronized(cache) { generation } ?: throw AuthenticationFailure()
        try {
            owner.checkActive()
            return supervisorScope {
                val read = Read(range)
                val task = async(Dispatchers.Default, start = CoroutineStart.LAZY) { owner.fetch(read) }
                val shared = synchronized(cache) {
                    if (generation !== owner) throw AuthenticationFailure()
                    val hit = if (refresh) null else fresh(range)
                    if (hit != null) {
                        task.cancel()
                        return@supervisorScope hit
                    }
                    owner.pending[range]?.takeUnless { it.isCancelled } ?: task.also {
                        owner.reads.add(read)
                        owner.pending[range] = it
                    }
                }
                if (shared !== task) task.cancel()
                try {
                    shared.await().also { owner.checkActive() }
                } catch (e: CancellationException) {
                    owner.checkActive()
                    if (shared === task) throw e
                    // A departing originator cancelled its child. A live waiter can take over.
                    load(range, refresh)
                } finally {
                    synchronized(cache) {
                        owner.reads.remove(read)
                        owner.pending.remove(range, task)
                    }
                }
            }
        } catch (e: AuthenticationFailure) {
            retire(owner)
            throw e
        } catch (e: HttpException) {
            if (e.code() == 401 || e.code() == 403) retire(owner)
            throw e
        }
    }
}
