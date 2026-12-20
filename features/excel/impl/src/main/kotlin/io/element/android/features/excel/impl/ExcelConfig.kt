/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.excel.impl

import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.RoomId
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import poopak.android.auth.httpsRoot
import poopak.android.auth.sameOrigin
import poopak.android.brandconfig.BrandHosts

internal class ExcelConfig private constructor(
    val backend: HttpUrl,
    private val services: HttpUrl,
    roomId: RoomId,
) {
    private val document = services.newBuilder().addPathSegment("sheet").addPathSegment(roomId.value).build()
    val origin = services.toString().removeSuffix("/")

    fun documentUrl(jwt: String): String = document.newBuilder().addQueryParameter("t", jwt).build().toString()

    fun isDocument(url: String): Boolean = url.toHttpUrlOrNull()?.let {
        it.sameOrigin(services) && it.pathSegments == document.pathSegments
    } == true

    fun isAuthenticatedDocument(url: String, jwt: String): Boolean = isDocument(url) &&
        url.toHttpUrlOrNull()?.let {
            it.querySize == 0 || (it.querySize == 1 && it.queryParameter("t") == jwt)
        } == true

    fun isOrigin(url: String): Boolean = url.toHttpUrlOrNull()?.sameOrigin(services) == true

    fun isResource(url: String): Boolean = url.toHttpUrlOrNull()?.let {
        it.sameOrigin(services) && it.pathSegments.firstOrNull() == "sheet"
    } == true

    fun isDownload(url: String): Boolean = isResource(url) &&
        url.toHttpUrlOrNull()?.let { it.encodedQuery == null && it.fragment == null } == true &&
        !isDocument(url)

    companion object {
        fun from(hosts: BrandHosts, roomId: RoomId): ExcelConfig? {
            if (!MatrixPatterns.isRoomId(roomId.value)) return null
            return ExcelConfig(
                backend = httpsRoot("https://${hosts.backendHost}") ?: return null,
                services = httpsRoot("https://${hosts.servicesHost}") ?: return null,
                roomId = roomId,
            )
        }
    }
}
