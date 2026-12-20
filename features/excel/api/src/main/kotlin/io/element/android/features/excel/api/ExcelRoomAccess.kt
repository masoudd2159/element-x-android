/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.excel.api

import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.powerlevels.canAccessRoomDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Revalidate current membership and message permissions at both authenticated entry points. */
suspend fun JoinedRoom.canAccessExcel(): Boolean {
    if (info().isEncrypted == null || !canAccessRoomDocument()) return false
    return try {
        withTimeoutOrNull(30_000L) {
            val member = getUpdatedMember(sessionId).getOrThrow()
            member.userId == sessionId && member.membership == RoomMembershipState.JOIN &&
                info().isEncrypted != null && canAccessRoomDocument()
        } == true
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        false
    }
}
