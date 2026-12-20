/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.impl

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import poopak.android.auth.httpsRoot
import poopak.android.auth.sameOrigin
import poopak.android.brandconfig.BrandHosts

internal class TaskManagementConfig private constructor(
    val backend: HttpUrl,
    private val web: HttpUrl,
    private val services: HttpUrl,
) {
    val webOrigin = web.toString().removeSuffix("/")
    val apiAddress = services.newBuilder().addPathSegment("tms").build().toString()

    fun documentUrl() = web.newBuilder()
        .addPathSegments(DOCUMENT_PATH.removePrefix("/"))
        .addQueryParameter("cachebuster", System.currentTimeMillis().toString())
        .build().toString()

    fun ownsHomeserver(url: String): Boolean = httpsRoot(url) == backend

    fun isDocument(url: String): Boolean =
        url.toHttpUrlOrNull()?.let { it.sameOrigin(web) && it.encodedPath == DOCUMENT_PATH } == true

    fun isWebOrigin(url: String): Boolean = url.toHttpUrlOrNull()?.sameOrigin(web) == true

    fun isResource(url: String): Boolean =
        url.toHttpUrlOrNull()?.let { it.sameOrigin(web) || it.sameOrigin(services) } == true

    fun isDashboardDataRequest(url: String): Boolean = url.toHttpUrlOrNull()?.let {
        it.sameOrigin(services) && it.encodedPath in DASHBOARD_DATA_PATHS
    } == true

    companion object {
        private val DASHBOARD_DATA_PATHS = setOf(
            "/tms/api/Tasks/Summary",
            "/tms/api/Tasks/GetAllMyTasks",
            "/tms/api/Board/MyAttendedBoards",
        )
        const val DOCUMENT_PATH = "/tmsui/index.html"

        fun from(hosts: BrandHosts): TaskManagementConfig? {
            return TaskManagementConfig(
                backend = httpsRoot("https://${hosts.backendHost}") ?: return null,
                web = httpsRoot("https://${hosts.webHost}") ?: return null,
                services = httpsRoot("https://${hosts.servicesHost}") ?: return null,
            )
        }
    }
}
