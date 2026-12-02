/*
 * Copyright (c) 2026 Poopak
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.call.impl.ui

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.element.android.appconfig.AppFont
import io.element.android.compound.theme.fonts.fontFaces
import org.json.JSONObject
import java.net.URI

private const val APPEARANCE_PATH = "/_element_x_call_appearance/"
private const val FONT_STYLESHEET = "${APPEARANCE_PATH}fonts.css"
private val appearanceHeaders = mapOf(
    "Cache-Control" to "no-store",
    "Cross-Origin-Resource-Policy" to "same-origin",
    "X-Content-Type-Options" to "nosniff",
)

internal class ElementCallWebView(context: Context) : WebView(context) {
    private val fontResources = AppFont.entries.flatMap { it.fontFaces() }
        .associate { "$APPEARANCE_PATH${it.resourceId}.ttf" to it.resourceId }
    private var requestedUrl: String? = null
    private var appFont: AppFont? = null
    private var documentStartScript: ScriptHandler? = null

    // Interception runs off the UI thread. The origin comes only from the URL the host asked to load.
    @Volatile private var callOrigin: String? = null

    fun showCall(url: String, font: AppFont) {
        val newUrl = requestedUrl != url
        if (!newUrl && appFont == font) return

        requestedUrl = url
        val origin = httpsOrigin(url)
        callOrigin = origin
        appFont = font
        documentStartScript?.remove()
        documentStartScript = if (origin != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            // A provider may reject an otherwise usable URL as an origin rule. The page-finished fallback still applies.
            try {
                WebViewCompat.addDocumentStartJavaScript(this, appearanceScript(origin, font), setOf(origin))
            } catch (_: IllegalArgumentException) {
                null
            }
        } else {
            null
        }

        if (newUrl) {
            loadUrl(url)
        } else {
            applyCallAppearance()
        }
    }

    fun applyCallAppearance() {
        val origin = callOrigin ?: return
        val font = appFont ?: return
        // The script checks the origin again, since a navigation may race with evaluateJavascript.
        if (url?.let(::httpsOrigin) == origin) {
            evaluateJavascript(appearanceScript(origin, font), null)
        }
    }

    fun appearanceResource(request: WebResourceRequest): WebResourceResponse? {
        val origin = callOrigin ?: return null
        if (request.isForMainFrame || request.method != "GET" || httpsOrigin(request.url.toString()) != origin) return null
        if (request.url.encodedQuery != null) return null
        val path = request.url.encodedPath ?: return null
        if (!path.startsWith(APPEARANCE_PATH)) return null

        // Exact CSS and font paths on this call's HTTPS origin. No CORS or new JavaScript bridges.
        return if (path == FONT_STYLESHEET) {
            WebResourceResponse("text/css", "UTF-8", 200, "OK", appearanceHeaders, fontStylesheet.byteInputStream())
        } else {
            val resourceId = fontResources[path] ?: return null
            WebResourceResponse("font/ttf", null, 200, "OK", appearanceHeaders, resources.openRawResource(resourceId))
        }
    }
}

private fun httpsOrigin(url: String): String? {
    val uri = runCatching { URI(url).parseServerAuthority() }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null || uri.port !in -1..65535) return null
    return if (uri.port == -1 || uri.port == 443) "https://$host" else "https://$host:${uri.port}"
}

private fun AppFont.cssFamily() = "ElementX-${name.lowercase()}"

private fun appearanceScript(origin: String, font: AppFont) = """
    (() => {
        if (window !== window.top || location.origin !== ${JSONObject.quote(origin)}) return;
        const apply = () => {
            document.documentElement.dataset.elementXAppFont = ${JSONObject.quote(font.cssFamily())};
            if (!document.getElementById('element-x-call-fonts')) {
                const stylesheet = document.createElement('link');
                stylesheet.id = 'element-x-call-fonts';
                stylesheet.rel = 'stylesheet';
                stylesheet.href = ${JSONObject.quote("$origin$FONT_STYLESHEET")};
                document.head.appendChild(stylesheet);
            }
        };
        if (document.head && document.documentElement) apply();
        else document.addEventListener('DOMContentLoaded', apply, { once: true });
    })();
""".trimIndent()

private val fontStylesheet = buildString {
    for (font in AppFont.entries) {
        val family = font.cssFamily()
        for (face in font.fontFaces()) {
            appendLine("""@font-face {
                font-family: "$family";
                src: url("${APPEARANCE_PATH}${face.resourceId}.ttf") format("truetype");
                font-weight: ${face.weight.weight};
                font-style: normal;
                font-display: swap;
            }""".trimIndent())
        }
        appendLine(""":root[data-element-x-app-font="$family"] { --element-x-app-font: "$family"; }""")
    }
    appendLine("""
        :root[data-element-x-app-font],
        :root[data-element-x-app-font] [data-element-call-root],
        :root[data-element-x-app-font] [class*="cpd-theme-"] {
            --cpd-font-family-sans: var(--element-x-app-font), Inter, Roboto, sans-serif;
            --font-family: var(--cpd-font-family-sans) !important;
            font-family: var(--cpd-font-family-sans);
        }
        :root[data-element-x-app-font] body { font-family: var(--cpd-font-family-sans); }
        :root[data-element-x-app-font]:lang(fa) { direction: rtl; }
        :root[data-element-x-app-font]:lang(fa) code,
        :root[data-element-x-app-font]:lang(fa) pre { direction: ltr; unicode-bidi: isolate; }
    """.trimIndent())
}
