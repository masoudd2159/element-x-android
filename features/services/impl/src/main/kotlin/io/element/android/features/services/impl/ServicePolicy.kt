/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.services.impl

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import poopak.android.auth.httpsRoot
import poopak.android.auth.sameOrigin
import poopak.android.brandconfig.BrandHosts

internal class ServicePolicy(private val document: HttpUrl, hosts: BrandHosts) {
    // API dependencies are scoped to a deployment and never confer navigation or JWT launch trust.
    private val api = if (hosts.servicesHost == "serv.mypoopak.ir" && httpsRoot("https://${hosts.servicesHost}")?.let(document::sameOrigin) == true) {
        when (document.encodedPathSegments.first()) {
            "Welfare" -> httpsRoot("https://welfareapi.mypoopak.ir")
            "Forms" -> httpsRoot("https://formsapi.mypoopak.ir")
            else -> null
        }
    } else {
        null
    }

    fun isDocument(url: String) = url.toHttpUrlOrNull()?.sameOrigin(document) == true

    fun isResource(url: String, destination: String?): Boolean {
        val target = url.toHttpUrlOrNull() ?: return false
        if (target.sameOrigin(document)) return true
        // WebView may omit Fetch Metadata, particularly on CORS preflights.
        return (destination == null || destination == "empty") && api != null && target.sameOrigin(api)
    }
}
