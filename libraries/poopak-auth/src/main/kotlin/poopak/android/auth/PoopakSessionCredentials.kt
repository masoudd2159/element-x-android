/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package poopak.android.auth

import io.element.android.libraries.sessionstorage.api.SessionData
import okhttp3.HttpUrl

data class PoopakSessionCredentials(val deviceId: String, val accessToken: String, val loginTimestamp: Long?) {
    override fun toString() = "PoopakSessionCredentials"
}

fun SessionData?.poopakCredentials(backend: HttpUrl, userId: String, deviceId: String?): PoopakSessionCredentials? =
    this?.takeIf {
        it.userId == userId && (deviceId == null || it.deviceId == deviceId) &&
            it.isTokenValid && it.accessToken.isNotBlank() && httpsRoot(it.homeserverUrl) == backend
    }?.let { PoopakSessionCredentials(it.deviceId, it.accessToken, it.loginTimestamp?.time) }
