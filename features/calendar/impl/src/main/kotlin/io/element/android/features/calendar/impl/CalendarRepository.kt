/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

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
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import poopak.android.auth.PoopakJwtRepository
import poopak.android.auth.httpsRoot
import poopak.android.auth.poopakCredentials
import poopak.android.brandconfig.BrandHosts
import retrofit2.HttpException
import retrofit2.http.Body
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
    @POST("tms/api/Account/PoopakLogin")
    suspend fun login(@Body credentials: Login): Ticket

    @GET("tms/Calendar/api/Events/Dashboard")
    suspend fun dashboard(@Header("Authorization") bearer: String, @Query("from") from: String, @Query("to") to: String): Envelope

    @PUT("tms/Calendar/api/Events/Complete/{eventId}")
    suspend fun complete(@Header("Authorization") bearer: String, @Path("eventId") eventId: String): Envelope

    @PUT("tms/Calendar/api/Events/InComplete/{eventId}")
    suspend fun incomplete(@Header("Authorization") bearer: String, @Path("eventId") eventId: String): Envelope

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
    private class Cached(val dashboard: Dashboard, val loaded: TimeMark)
    private val cache = LinkedHashMap<ClosedRange<LocalDate>, Cached>(8, 0.75f, true)
    private var generation: Generation? = Generation()

    private inner class Generation {
        val pending = mutableMapOf<ClosedRange<LocalDate>, Deferred<Dashboard>>()
        val writes = mutableMapOf<String, Job>()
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

        private suspend fun metadata() = typesLock.withLock {
            types ?: try {
                request(api::types).second.also { types = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                if (e.code() == 401 || e.code() == 403) throw e
                emptyList()
            } catch (e: AuthenticationFailure) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }

        suspend fun fetch(range: ClosedRange<LocalDate>): Dashboard {
            while (true) {
                val before = synchronized(cache) { revision }
                val (login, rows) = request { api.dashboard(it, range.start.toString(), range.endInclusive.toString()) }
                val identity = CalendarIdentity.fromLogin(user, login.accessToken.orEmpty())
                val result = rows.dashboard(range, identity, if (rows.needsTypes()) metadata() else emptyList())
                checkActive()
                val context = currentCoroutineContext()
                synchronized(cache) {
                    context.ensureActive()
                    if (generation !== this) throw AuthenticationFailure()
                    // Discard reads started before a successful PUT, including weeks not cached yet.
                    if (before != revision) return@synchronized
                    cache[range] = Cached(result, time.markNow())
                    if (cache.size > 8) cache.remove(cache.keys.first())
                    return result
                }
            }
        }
    }

    private fun retire(expected: Generation? = null, close: Boolean = false, except: Job? = null) {
        val obsolete = synchronized(cache) {
            val current = generation ?: return
            if (expected != null && expected !== current) return
            generation = if (close) null else Generation()
            cache.clear()
            current.pending.values + current.writes.values
        }
        obsolete.forEach { if (it !== except) it.cancel() }
    }

    fun close() = retire(close = true)

    fun invalidate() = retire()

    fun cached(range: ClosedRange<LocalDate>) = synchronized(cache) { cache[range]?.dashboard }

    fun isFresh(range: ClosedRange<LocalDate>) = synchronized(cache) {
        cache[range]?.loaded?.elapsedNow()?.let { it < freshness } == true
    }

    suspend fun toggle(event: Meeting) = coroutineScope {
        require(event.canToggle)
        val id = event.eventId
        val job = coroutineContext.job
        val owner = synchronized(cache) {
            val current = generation ?: throw AuthenticationFailure()
            if (id in current.writes) return@coroutineScope false
            current.writes[id] = job
            current
        }
        try {
            val response = owner.authenticated { bearer ->
                if (event.completed) api.incomplete(bearer, id) else api.complete(bearer, id)
            }.second
            if (response.isSuccess != true) throw BusinessFailure(null)
            synchronized(cache) {
                if (generation !== owner) throw AuthenticationFailure()
                owner.revision++
                cache.entries.forEach { entry ->
                    val old = entry.value
                    entry.setValue(Cached(old.dashboard.withCompletion(id, !event.completed), old.loaded))
                }
            }
            true
        } catch (e: AuthenticationFailure) {
            retire(owner, except = job)
            throw e
        } catch (e: HttpException) {
            // A forbidden write does not imply that dashboard read access has been revoked.
            if (e.code() == 401) retire(owner, except = job)
            throw e
        } catch (e: CancellationException) {
            synchronized(cache) {
                if (generation === owner) {
                    owner.revision++
                    cache.values.removeAll { it.dashboard.values.any { day -> day.events.any { meeting -> meeting.eventId == id } } }
                }
            }
            throw e
        } finally {
            synchronized(cache) { owner.writes.remove(id, job) }
        }
    }

    suspend fun load(range: ClosedRange<LocalDate>, refresh: Boolean): Dashboard {
        val owner = synchronized(cache) { generation } ?: throw AuthenticationFailure()
        try {
            owner.checkActive()
            return supervisorScope {
                val task = async(Dispatchers.Default, start = CoroutineStart.LAZY) { owner.fetch(range) }
                val shared = synchronized(cache) {
                    if (generation !== owner) throw AuthenticationFailure()
                    if (!refresh && isFresh(range)) {
                        task.cancel()
                        return@supervisorScope checkNotNull(cache[range]).dashboard
                    }
                    owner.pending[range]?.takeUnless { it.isCancelled } ?: task.also { owner.pending[range] = it }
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
                    synchronized(cache) { owner.pending.remove(range, task) }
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
