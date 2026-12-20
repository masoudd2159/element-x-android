/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.impl

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.ServiceWorkerClient
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.webkit.ProfileStore
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import timber.log.Timber
import java.util.UUID

internal class TaskManagementWebView(context: Context) : WebView(context) {
    // Never reuse a browsing profile, even for the same account after a retry or tab change.
    private val profileName = PROFILE_PREFIX + UUID.randomUUID()
    private var script: ScriptHandler? = null
    private var messageListenerAdded = false
    private var profileAssigned = false
    private var active = true
    private var lifecycle: Lifecycle? = null
    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onResume(owner: LifecycleOwner) {
            if (active) this@TaskManagementWebView.onResume()
        }

        override fun onPause(owner: LifecycleOwner) {
            if (active) this@TaskManagementWebView.onPause()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    fun start(
        auth: TaskManagementAuth,
        taskContext: TaskManagementContext,
        dark: Boolean,
        background: Int,
        lifecycle: Lifecycle,
        onStarted: () -> Unit,
        onDocumentLoaded: () -> Unit,
        onParametersRequested: () -> Unit,
        onLayoutReady: () -> Unit,
        onError: () -> Unit,
        onClose: () -> Unit,
    ) {
        val store = ProfileStore.getInstance()
        // Reap profiles left after an interrupted process. A live profile cannot be deleted.
        store.getAllProfileNames().filter { it.startsWith(PROFILE_PREFIX) }.forEach { name ->
            runCatching { store.deleteProfile(name) }
        }
        WebViewCompat.setProfile(this, profileName)
        profileAssigned = true
        // Chromium uses the native layout params to determine its CSS viewport. AndroidView's
        // default wrap-content height can collapse percentage and vh heights to zero.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        WebView.setWebContentsDebuggingEnabled(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        setBackgroundColor(background)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            setGeolocationEnabled(false)
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            safeBrowsingEnabled = true
            mediaPlaybackRequiresUserGesture = true
        }
        val config = auth.config
        val profile = WebViewCompat.getProfile(this)
        profile.cookieManager.setAcceptThirdPartyCookies(this, false)
        profile.serviceWorkerController.apply {
            serviceWorkerWebSettings.apply {
                allowFileAccess = false
                allowContentAccess = false
            }
            setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                    if (config.isResource(request.url.toString())) return null
                    Timber.w("TaskManagement: service-worker resource blocked")
                    return blockedResource()
                }
            })
        }
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                if (consoleMessage.messageLevel() in listOf(ConsoleMessage.MessageLevel.ERROR, ConsoleMessage.MessageLevel.WARNING)) {
                    // Console text, source URLs and exception messages can contain credentials or user data.
                    Timber.w(
                        "TaskManagement: JavaScript %s (%s), line=%d",
                        consoleMessage.messageLevel(),
                        consoleCategory(consoleMessage.message()),
                        consoleMessage.lineNumber(),
                    )
                }
                return true
            }
        }

        // A fresh isolated profile has no TMS service token. The deployed dashboard can issue
        // its initial read requests before its JavaScript login completes, leaving those queries failed.
        val isDashboard = taskContext == TaskManagementContext.Dashboard
        var initialDataUnauthorized = false
        var initialDocumentRecovered = false
        var initialDashboardReady = false

        fun fail() {
            if (!active) return
            active = false
            onError()
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (active && request.isForMainFrame && config.isDocument(request.url.toString())) return false
                Timber.d("TaskManagement: navigation blocked")
                if (request.isForMainFrame && request.isRedirect) fail()
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                val isFrame = request.requestHeaders.any { (name, value) ->
                    name.equals("Sec-Fetch-Dest", ignoreCase = true) && value in listOf("frame", "iframe")
                }
                val allowed = if (request.isForMainFrame) config.isDocument(url) else !isFrame && config.isResource(url)
                if (allowed) return null
                Timber.w("TaskManagement: resource blocked (main-frame=%s, frame=%s)", request.isForMainFrame, isFrame)
                return blockedResource()
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!active) return
                if (url == null || !config.isDocument(url)) {
                    Timber.w("TaskManagement: blocked main document")
                    view.stopLoading()
                    fail()
                } else {
                    Timber.d("TaskManagement: main document loading")
                    onStarted()
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (active && url != null && config.isDocument(url) && view.url?.let(config::isDocument) == true) {
                    Timber.d("TaskManagement: main document loaded")
                    onDocumentLoaded()
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                Timber.w("TaskManagement: resource error %d (main-frame=%s)", error.errorCode, request.isForMainFrame)
                if (request.isForMainFrame) fail()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                Timber.w("TaskManagement: resource HTTP %d (main-frame=%s)", errorResponse.statusCode, request.isForMainFrame)
                if (request.isForMainFrame) {
                    fail()
                } else if (isDashboard && !initialDashboardReady && request.method == "GET" && errorResponse.statusCode == 401 &&
                    config.isDashboardDataRequest(request.url.toString())
                ) {
                    initialDataUnauthorized = true
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                Timber.w("TaskManagement: TLS error")
                fail()
            }

            override fun onSafeBrowsingHit(view: WebView, request: WebResourceRequest, threatType: Int, callback: SafeBrowsingResponse) {
                callback.backToSafety(false)
                Timber.w("TaskManagement: unsafe resource blocked")
                fail()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Timber.w("TaskManagement: renderer terminated")
                fail()
                return true
            }
        }

        val origins = setOf(config.webOrigin)
        WebViewCompat.addWebMessageListener(this, MESSAGE_BRIDGE, origins) { view, message, origin, mainFrame, _ ->
            if (active && mainFrame && config.isWebOrigin(origin.toString()) && message.type == WebMessageCompat.TYPE_STRING) {
                when (message.data) {
                    "parameters" -> onParametersRequested()
                    "layout-ready" -> {
                        if (isDashboard && initialDataUnauthorized && !initialDocumentRecovered) {
                            initialDocumentRecovered = true
                            Timber.d("TaskManagement: retrying startup data after frontend authentication")
                            view.reload()
                        } else {
                            initialDashboardReady = true
                            onLayoutReady()
                        }
                    }
                    "close" -> if (view.url?.let(config::isDocument) == true) onClose()
                }
            }
        }
        messageListenerAdded = true
        script = WebViewCompat.addDocumentStartJavaScript(this, bridgeScript(auth, taskContext, dark), origins)
        this.lifecycle = lifecycle
        lifecycle.addObserver(lifecycleObserver)
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) onPause()
        Timber.d("TaskManagement: WebView initialized")
        loadUrl(config.documentUrl())
    }

    fun release() {
        active = false
        lifecycle?.removeObserver(lifecycleObserver)
        lifecycle = null
        runCatching { script?.remove() }
        script = null
        if (messageListenerAdded) runCatching { WebViewCompat.removeWebMessageListener(this, MESSAGE_BRIDGE) }
        runCatching {
            stopLoading()
            webChromeClient = null
            webViewClient = WebViewClient()
        }
        runCatching { destroy() }.onFailure { Timber.w("TaskManagement: WebView destruction failed") }
        if (profileAssigned) {
            val store = ProfileStore.getInstance()
            runCatching { store.deleteProfile(profileName) }.onFailure {
                // Some providers retain a loaded profile until process exit. Clear its data now where possible
                // and leave the random profile name for deletion on a subsequent process start.
                Timber.w("TaskManagement: profile deletion deferred")
                runCatching {
                    store.getProfile(profileName)?.let { profile ->
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
                            WebStorageCompat.deleteBrowsingData(profile.webStorage) {}
                        } else {
                            profile.webStorage.deleteAllData()
                            profile.cookieManager.removeAllCookies(null)
                        }
                    }
                }
            }
        }
        Timber.d("TaskManagement: WebView released")
    }

    companion object {
        private const val PROFILE_PREFIX = "task-management-"
        private const val MESSAGE_BRIDGE = "TmsNative"

        private fun consoleCategory(message: String): String {
            return when {
                message.contains("content security policy", ignoreCase = true) -> "CSP"
                message.contains("CORS", ignoreCase = true) || message.contains("Access-Control-Allow-Origin", ignoreCase = true) -> "CORS"
                message.contains("mixed content", ignoreCase = true) -> "mixed content"
                message.contains("TypeError") -> "TypeError"
                message.contains("ReferenceError") -> "ReferenceError"
                message.contains("SyntaxError") -> "SyntaxError"
                message.contains("net::ERR_") || message.contains("Failed to fetch", ignoreCase = true) -> "network error"
                else -> "message omitted"
            }
        }

        private fun blockedResource() = WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArray(0).inputStream())

        fun isSupported(): Boolean = listOf(
            WebViewFeature.DOCUMENT_START_SCRIPT,
            WebViewFeature.WEB_MESSAGE_LISTENER,
            WebViewFeature.MULTI_PROFILE,
        ).all(WebViewFeature::isFeatureSupported)

        // The synchronous contract is implemented entirely in the trusted main document. No Java object
        // containing a secret is exposed to frames. The asynchronous native channel carries only signals.
        private fun bridgeScript(auth: TaskManagementAuth, taskContext: TaskManagementContext, dark: Boolean): String {
            val parameters = taskManagementParameters(auth, taskContext, dark)
            val isDashboard = taskContext == TaskManagementContext.Dashboard
            return """
                (() => {
                    if (window !== window.top || location.origin !== ${JSONObject.quote(auth.config.webOrigin)} ||
                        location.pathname !== ${JSONObject.quote(TaskManagementConfig.DOCUMENT_PATH)}) return;
                    const parameters = ${JSONObject.quote(parameters)};
                    const expires = ${auth.expiresAtMillis ?: "null"};
                    let layoutTimer = null;
                    const waitForLayout = () => {
                        if (layoutTimer !== null) return;
                        layoutTimer = setInterval(() => {
                            const dashboard = ${isDashboard};
                            const root = document.getElementById("root") || (!dashboard ? document.body : null);
                            const content = root?.firstElementChild;
                            const layoutReady = root?.getBoundingClientRect().height > 0 &&
                                content?.getBoundingClientRect().height > 0;
                            // Room boards can have a different layout and authentication sequence.
                            // Leave the verified service-token and control checks specific to the dashboard.
                            const dashboardReady = !dashboard ||
                                (Boolean(localStorage.getItem("poopakBoardToken")) &&
                                 root?.querySelector("button, table, [role=button]")?.getBoundingClientRect().height > 0);
                            if (layoutReady && dashboardReady) {
                                clearInterval(layoutTimer);
                                $MESSAGE_BRIDGE.postMessage("layout-ready");
                            }
                        }, 100);
                    };
                    Object.defineProperty(window, "Android", { value: Object.freeze({
                        taskManagementParameters() {
                            if (expires !== null && Date.now() >= expires) return "{}";
                            $MESSAGE_BRIDGE.postMessage("parameters");
                            waitForLayout();
                            return parameters;
                        },
                        close() { $MESSAGE_BRIDGE.postMessage("close"); }
                    }) });
                })();
            """.trimIndent()
        }
    }
}

/** Shared synchronous bridge payload. Room power levels retain the SDK's numeric value. */
internal fun taskManagementParameters(auth: TaskManagementAuth, taskContext: TaskManagementContext, dark: Boolean): String {
    val room = taskContext as? TaskManagementContext.Room
    return JSONObject()
        .put("ApiAddress", auth.config.apiAddress)
        .put("roomId", room?.id?.value.orEmpty())
        .put("roomName", room?.name.orEmpty())
        .put("powerLevel", room?.powerLevel ?: -1L)
        .put("dark", dark)
        .put("dashboard", taskContext == TaskManagementContext.Dashboard)
        .put("poopakJwtToken", auth.jwt)
        .toString()
}
