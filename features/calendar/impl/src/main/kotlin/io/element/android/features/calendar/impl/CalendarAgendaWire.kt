/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import retrofit2.HttpException

// GetMyEvents uses the shared Envelope. Decode its data one record at a time so
// a malformed optional profile cannot prevent parsing the remaining meetings.
@Serializable
internal class AgendaRecord(
    val attendant: List<Attendant?>? = null,
    val cancelTime: String? = null,
    val creator: User? = null,
    val date: String? = null,
    val description: String? = null,
    val end: String? = null,
    val endTime: String? = null,
    val id: String? = null,
    val isCanceled: Boolean? = null,
    val isCompleted: Boolean? = null,
    val isDeletable: Boolean? = null,
    val recurrence: Recurrence? = null,
    val sourceId: String? = null,
    val startTime: String? = null,
    val subject: String? = null,
    val type: Int? = null,
    val typeDetail: TypeDetail? = null,
) {
    @Serializable
    internal class TypeDetail(
        val backgroundColor: String? = null,
        val color: String? = null,
        val number: Int? = null,
        val title: String? = null,
        val type: String? = null,
    )

    @Serializable
    internal class Attendant(val attendantId: String? = null, val reminderBeforeStartMin: Int? = null, val user: User? = null)

    @Serializable
    internal class User(
        val avatarUrl: String? = null,
        val costCenterDescription: String? = null,
        val displayName: String? = null,
        val firstName: String? = null,
        val id: String? = null,
        val isSystemUser: Boolean? = null,
        val lastName: String? = null,
        val mobile: String? = null,
        val nationalCode: String? = null,
        val personNo: Long? = null,
        val userName: String? = null,
    )

    @Serializable
    internal class Recurrence(
        val count: Int? = null,
        val dayOfMonth: Int? = null,
        val daysOfWeek: String? = null,
        val endDate: String? = null,
        val interval: Int? = null,
        val startDate: String? = null,
        val type: Int? = null,
        val until: String? = null,
    )
}

private val wireJson = Json { ignoreUnknownKeys = true }

// Legacy GetMyEvents can report an empty search in errors[] or message.
// A bare HTTP status or a generic "not found" must never hide a service failure.
private fun String.isNoEventsMessage(): Boolean {
    val value = trim().trimEnd('.', '!', '،', '…').trim().replace('ي', 'ی').replace('ك', 'ک').lowercase()
    return value in setOf(
        "هیچ رویدادی پیدا نشد",
        "هیچ رویدادی یافت نشد",
        "رویدادی یافت نشد",
        "رویدادی پیدا نشد",
        "رویدادی با این مشخصات پیدا نشد",
        "no event found",
        "no events found",
        "no events were found",
    )
}

internal fun Envelope.isEmptyAgendaResult(): Boolean {
    if (isSuccess != false || (data != null && data != JsonNull && (data !is JsonArray || data.isNotEmpty()))) return false
    if (errors != null && errors != JsonNull && errors !is JsonArray) return false
    val reasons = errors as? JsonArray
    if (!reasons.isNullOrEmpty()) {
        if (!message.isNullOrBlank() && !message.isNoEventsMessage()) return false
        return reasons.all { error ->
            val reason = when (error) {
                is JsonPrimitive -> error.content
                is JsonObject -> error.text("message")
                else -> null
            }
            reason?.isNoEventsMessage() == true
        }
    }
    return message?.isNoEventsMessage() == true
}

internal fun HttpException.isEmptyAgendaResult(): Boolean {
    if (code() !in setOf(400, 404, 422)) return false
    val body = response()?.errorBody()?.use { it.string() } ?: return false
    return try {
        wireJson.decodeFromString<Envelope>(body).isEmptyAgendaResult()
    } catch (_: SerializationException) {
        false
    }
}

internal fun JsonObject.agendaRecord(): AgendaRecord? = try {
    wireJson.decodeFromJsonElement<AgendaRecord>(this)
} catch (_: SerializationException) {
    null
}

// Legacy also accepts H:mm and H:mm:ss. Keep the shared strict date/time parser
// and normalise only this documented representation, never an invalid clock value.
internal fun JsonObject.agendaMeeting(identity: CalendarIdentity, metadata: Map<Int?, JsonObject>): Meeting? {
    val record = agendaRecord()
    val date = bucketDate() ?: return null
    val type = record?.type ?: number("type")
    val start = record?.startTime ?: text("startTime")
    val finish = record?.endTime ?: text("endTime")
    val row = if (start?.getOrNull(1) == ':' || finish?.getOrNull(1) == ':') {
        val fields = toMutableMap()
        if (start?.getOrNull(1) == ':') fields["startTime"] = JsonPrimitive("0$start")
        if (finish?.getOrNull(1) == ':') fields["endTime"] = JsonPrimitive("0$finish")
        JsonObject(fields)
    } else {
        this
    }
    return row.meeting(date, identity, type?.let(metadata::get))
}
