/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package poopak.android.auth

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

fun httpsRoot(value: String): HttpUrl? {
    val uri = runCatching { URI(value).parseServerAuthority() }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank() || uri.rawUserInfo != null ||
        uri.port !in listOf(-1, 443) || uri.rawPath !in listOf("", "/") || uri.rawQuery != null || uri.rawFragment != null
    ) {
        return null
    }
    return value.toHttpUrlOrNull()
}

fun HttpUrl.sameOrigin(other: HttpUrl): Boolean =
    scheme == "https" && host == other.host && port == other.port && username.isEmpty() && password.isEmpty()
