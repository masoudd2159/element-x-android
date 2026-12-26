/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.services.impl

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.api.permalink.PermalinkParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import poopak.android.auth.PoopakJwt
import poopak.android.auth.PoopakSessionCredentials
import poopak.android.auth.httpsRoot
import poopak.android.auth.sameOrigin
import poopak.android.brandconfig.BrandHosts
import java.net.URI

internal sealed interface Destination {
    data object Home : Destination
    data object Back : Destination
    class Matrix(val data: PermalinkData) : Destination
    class External(val intent: Intent) : Destination
    class Web(val url: String, val embedded: Boolean, val expires: Long?, val policy: ServicePolicy, private val authenticated: Boolean) : Destination {
        fun shouldRenew(mainFrame: Boolean, status: Int) = authenticated && mainFrame && status == 401
    }
}

internal class SupportLink(val item: Support) : ServiceLink {
    val type = item.type.trim().lowercase()
    override val url = item.value
    override val title = item.name
    override val inAppLink = if (type == "message") 1 else 0
    override val openInPoopak = 0
    override val needPoopakToken = 0
}

internal suspend fun ServicesRepository.prepare(session: PoopakSessionCredentials, parser: PermalinkParser, link: ServiceLink): Destination {
    verify(session)
    return prepareService(hosts, parser, link) { exchange(session) }
}

internal suspend fun prepareService(
    hosts: BrandHosts,
    parser: PermalinkParser,
    link: ServiceLink,
    exchange: suspend () -> PoopakJwt,
): Destination {
    val raw = requireNotNull(link.url).trim()
    require(raw.isNotEmpty())
    if (link is SupportLink) {
        when (link.type) {
            "call" -> return Destination.External(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", raw, null)))
            "email" -> return Destination.External(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", raw, null)))
            "message", "url" -> Unit
            else -> error("Unknown support type")
        }
    } else {
        if (raw == "back") return Destination.Back
        if (raw.startsWith("activity")) return Destination.Home
    }
    if (link.inAppLink == 1) {
        val permalink = when {
            raw.startsWith("https://matrix.to/") -> raw
            raw.startsWith("element:///user/") -> "https://matrix.to/#/" + raw.removePrefix("element:///user/")
            raw.startsWith("element:///room/") -> "https://matrix.to/#/" + raw.removePrefix("element:///room/")
            else -> error("Invalid permalink")
        }
        val data = parser.parse(permalink)
        require(data is PermalinkData.RoomLink || data is PermalinkData.UserLink)
        return Destination.Matrix(data)
    }
    require(link.inAppLink == 0 && link.needPoopakToken in 0..1 && link.openInPoopak in 0..1)
    val uri = URI(raw).parseServerAuthority()
    require(uri.rawUserInfo == null && !uri.host.isNullOrBlank())
    val target = raw.toHttpUrl()
    val embedded = link.openInPoopak == 1
    require(target.isHttps || (!embedded && link.needPoopakToken == 0 && uri.scheme.equals("http", true)))
    if (link is SupportLink) return Destination.External(Intent(Intent.ACTION_VIEW, Uri.parse(raw)))
    val policy = ServicePolicy(target, hosts)
    if (link.needPoopakToken == 0) return Destination.Web(raw, embedded, null, policy, authenticated = false)

    // The catalogue uses a literal path suffix. Never put a bearer into a query, fragment or arbitrary host.
    val allowed = hosts.serviceSsoHosts + hosts.servicesHost + hosts.webHost
    require(allowed.any { host -> httpsRoot("https://$host")?.let { target.sameOrigin(it) } == true })
    require(uri.rawQuery == null && uri.rawFragment == null)
    val auth = exchange()
    return Destination.Web("$raw/${auth.jwt}", embedded, auth.expiresAtMillis, policy, authenticated = true)
}

internal fun Context.openBrowser(url: String) {
    // Resolve a general web browser before supplying the real URL, bypassing service-specific App Links.
    val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid/")).addCategory(Intent.CATEGORY_BROWSABLE)
    val manager = packageManager
    val default = manager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    val browsers = manager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }
    val browser = browsers.firstOrNull { it == default } ?: browsers.single()
    val tab = CustomTabsIntent.Builder().build()
    tab.intent.setPackage(browser)
    tab.launchUrl(this, Uri.parse(url))
}
