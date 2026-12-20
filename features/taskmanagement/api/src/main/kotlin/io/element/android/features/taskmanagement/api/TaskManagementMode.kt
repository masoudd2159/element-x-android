/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.api

import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.powerlevels.canAccessRoomDocument
import io.element.android.libraries.matrix.api.room.powerlevels.isEligibleForRoomDocument

sealed interface TaskManagementMode {
    data object Dashboard : TaskManagementMode
    data class Room(val joinedRoom: JoinedRoom) : TaskManagementMode
}

fun JoinedRoom.isEligibleForTaskManagement(info: RoomInfo = info()): Boolean = isEligibleForRoomDocument(info)

suspend fun JoinedRoom.canAccessTaskManagement(): Boolean = canAccessRoomDocument()
