/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.api.room.powerlevels

import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

/** Only a live, joined chat can open a room document. */
fun JoinedRoom.isEligibleForRoomDocument(info: RoomInfo = info()): Boolean =
    roomCoroutineScope.isActive &&
        MatrixPatterns.isRoomId(roomId.value) &&
        info.id == roomId &&
        info.isEncrypted != null &&
        info.currentUserMembership == CurrentUserMembership.JOINED &&
        !info.isSpace &&
        info.successorRoom == null

/** Validate the current Matrix permission before allowing access to a room document. */
suspend fun JoinedRoom.canAccessRoomDocument(): Boolean {
    val encrypted = info().isEncrypted ?: return false
    if (!isEligibleForRoomDocument()) return false

    return try {
        val canSendMessage = withTimeoutOrNull(30_000L) {
            roomPermissions().use(false) { permissions ->
                permissions.canOwnUserSendRoomMessage(isEncrypted = encrypted)
            }
        } == true
        canSendMessage && info().isEncrypted == encrypted && isEligibleForRoomDocument()
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        // A failed permissions lookup must deny access.
        false
    }
}
