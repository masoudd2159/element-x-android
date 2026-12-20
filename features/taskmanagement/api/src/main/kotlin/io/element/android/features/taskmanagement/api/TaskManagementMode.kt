/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.api

import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.powerlevels.canOwnUserSendRoomMessage
import io.element.android.libraries.matrix.api.room.powerlevels.use
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

sealed interface TaskManagementMode {
    data object Dashboard : TaskManagementMode
    data class Room(val joinedRoom: JoinedRoom) : TaskManagementMode
}

/** Only a live, joined chat can open a room board. */
fun JoinedRoom.isEligibleForTaskManagement(info: RoomInfo = info()): Boolean =
    roomCoroutineScope.isActive &&
        MatrixPatterns.isRoomId(roomId.value) &&
        info.id == roomId &&
        info.currentUserMembership == CurrentUserMembership.JOINED &&
        !info.isSpace &&
        info.successorRoom == null

/** Validate the current Matrix permission before allowing access to a room board. */
suspend fun JoinedRoom.canAccessTaskManagement(): Boolean {
    if (!isEligibleForTaskManagement()) return false

    return try {
        val canSendMessage = withTimeoutOrNull(30_000L) {
            roomPermissions().use(false) { permissions ->
                permissions.canOwnUserSendRoomMessage(isEncrypted = info().isEncrypted == true)
            }
        } == true
        canSendMessage && isEligibleForTaskManagement()
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        // A failed permissions lookup must deny access.
        false
    }
}
