/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64

// A display hint scoped to a successful TMS login. Never used to authorise requests.
internal class CalendarIdentity(
    private val mxid: String,
    private val tmsId: String? = null,
    private val username: String? = null,
) {
    private fun matches(person: JsonObject): Boolean {
        val name = person.string("userName")
        val id = person.string("id")
        if (name?.startsWith("@") == true && name != mxid) return false
        if (tmsId != null && id != null) return tmsId.equals(id, ignoreCase = true)
        return name == mxid || (username != null && name == username)
    }

    fun role(creator: JsonObject?, attendees: List<JsonObject>): Role? = when {
        creator != null && matches(creator) -> Role.Organizer
        attendees.any(::matches) -> Role.Invitee
        else -> null
    }

    companion object {
        private const val NAME_ID = "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/nameidentifier"
        private val uuid = Regex("[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")

        private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)

        fun validId(id: String) = uuid.matches(id) && id != "00000000-0000-0000-0000-000000000000"

        fun participantCount(creator: JsonObject?, attendants: JsonElement?): Int? {
            if (attendants !is JsonArray) return null
            fun JsonObject.id() = string("id")?.takeIf(::validId)?.lowercase()
            val ids = mutableSetOf(creator?.id() ?: return null)
            for (entry in attendants) {
                val user = (entry as? JsonObject)?.get("user") as? JsonObject ?: return null
                ids += user.id() ?: return null
            }
            return ids.size
        }

        fun fromLogin(mxid: String, token: String): CalendarIdentity {
            val payload = token.split('.', limit = 4).takeIf { it.size == 3 }?.get(1) ?: return CalendarIdentity(mxid)
            val claims = try {
                Json.parseToJsonElement(Base64.getUrlDecoder().decode(payload).decodeToString()) as? JsonObject
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            val id = claims?.string(NAME_ID)?.takeIf(uuid::matches)
            val username = claims?.string("user_id")?.takeIf { id != null && it == mxid.removePrefix("@").substringBefore(':') }
            return CalendarIdentity(mxid, id, username)
        }
    }
}
