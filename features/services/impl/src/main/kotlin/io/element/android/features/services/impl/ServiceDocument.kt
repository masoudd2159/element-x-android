/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.services.impl

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.UUID
import kotlin.coroutines.resume

@Composable
internal fun ServiceDocument(page: Destination.Web, title: String, close: () -> Unit, retry: () -> Unit, renew: () -> Unit) {
    var web by remember(page) { mutableStateOf<ServiceBrowser?>(null) }
    var load by remember(page) { mutableStateOf(ServiceLoad()) }
    var failed by remember(page) { mutableStateOf(false) }
    fun back() {
        val view = web
        if (!failed && view != null && view.canGoBack()) view.goBack() else close()
    }
    LaunchedEffect(load, failed) {
        val current = load
        if (!failed && current.timedOut { web?.hasContent() == true } && current === load) {
            Timber.w("Services document timed out (finished=%s)", current.finished)
            failed = true
        }
    }
    LaunchedEffect(page, failed) {
        if (failed) return@LaunchedEffect
        page.expires?.let { expiry ->
            while (expiry > System.currentTimeMillis()) delay((expiry - System.currentTimeMillis()).coerceIn(1, 60_000))
            renew()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { web?.onPause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!failed && page.expires?.let { it <= System.currentTimeMillis() } == true) renew() else web?.onResume()
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = { TopAppBar(titleStr = title, navigationIcon = { BackButton(onClick = ::back) }) },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (failed) {
                    ServiceError(R.string.error_services_open, retry)
                } else {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context ->
                            try {
                                ServiceBrowser(context).also { view ->
                                    web = view
                                    view.open(
                                        page,
                                        started = { if (load.finished) load = ServiceLoad() },
                                        finished = { load.finished = true },
                                        fail = { failed = true },
                                        renew = renew,
                                    )
                                }
                            } catch (_: Exception) {
                                web?.release()
                                web = null
                                failed = true
                                View(context)
                            }
                        },
                        onRelease = {
                            web = null
                            (it as? ServiceBrowser)?.release()
                        },
                    )
                    if (!load.finished) CircularProgressIndicator()
                }
            }
        }
    }
}

internal class ServiceLoad {
    var finished by mutableStateOf(false)

    // Check at the deadline: an SPA can briefly render a spinner and then become blank.
    suspend fun timedOut(hasContent: suspend () -> Boolean): Boolean {
        delay(60_000)
        return !finished || withTimeoutOrNull(2_000) { hasContent() } != true
    }
}

internal class ServiceRenewal {
    private var lastAttempt: Long? = null

    fun allow(now: Long = android.os.SystemClock.elapsedRealtime()): Boolean {
        if (lastAttempt?.let { now - it < 60_000 } == true) return false
        lastAttempt = now
        return true
    }
}

// A worker can outlive its WebView. Keep the profile callback independent of the Activity.
internal class ServiceLifetime {
    @Volatile
    var closed = false
        private set

    fun close(): Boolean {
        if (closed) return false
        closed = true
        return true
    }
}

private const val PREFIX = "services-"

private class ServiceBrowser(context: Context) : WebView(context) {
    private val profileName = PREFIX + UUID.randomUUID()
    private val lifetime = ServiceLifetime()
    private val released get() = lifetime.closed

    // A completed SPA shell can still be blank after a failed login. Only return a boolean to native code.
    suspend fun hasContent(): Boolean = suspendCancellableCoroutine { continuation ->
        evaluateJavascript(
            """
            (() => {
                if (!document.body) return false;
                const visual = document.querySelectorAll("canvas,video,iframe,img,svg,input,button");
                return !!document.body.innerText.trim() || Array.from(visual).some(el =>
                    !el.closest('[role="progressbar"],[aria-busy="true"]') && el.getClientRects().length > 0
                );
            })()
            """.trimIndent(),
        ) { continuation.resume(it == "true") }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun open(page: Destination.Web, started: () -> Unit, finished: () -> Unit, fail: () -> Unit, renew: () -> Unit) {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
        val store = ProfileStore.getInstance()
        store.getAllProfileNames().filter { it.startsWith(PREFIX) }.forEach { runCatching { store.deleteProfile(it) } }
        WebViewCompat.setProfile(this, profileName)
        val profile = WebViewCompat.getProfile(this)
        profile.cookieManager.setAcceptThirdPartyCookies(this, false)
        val policy = page.policy
        val scope = lifetime
        fun intercept(request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            val destination = request.requestHeaders.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest", true) }?.value
            val allowed = if (request.isForMainFrame) policy.isDocument(url) else policy.isResource(url, destination)
            if (!scope.closed && allowed) return null
            Timber.w("Services resource blocked (main=%s)", request.isForMainFrame)
            return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArray(0).inputStream())
        }
        profile.serviceWorkerController.apply {
            serviceWorkerWebSettings.apply {
                allowFileAccess = false
                allowContentAccess = false
            }
            setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest) = intercept(request)
            })
        }
        isSaveEnabled = false
        isSaveFromParentEnabled = false
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.apply {
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(false)
            cacheMode = WebSettings.LOAD_NO_CACHE
            // Embedded catalogue applications are interactive web apps. No native bridge is installed.
            javaScriptEnabled = true
            domStorageEnabled = true
        }
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                val level = consoleMessage.messageLevel()
                if (level == ConsoleMessage.MessageLevel.ERROR || level == ConsoleMessage.MessageLevel.WARNING) {
                    val message = consoleMessage.message()
                    val category = when {
                        message.contains("CORS", true) -> "CORS"
                        message.contains("content security policy", true) -> "CSP"
                        message.contains("net::ERR_") -> "network"
                        else -> "script"
                    }
                    Timber.w("Services console %s (%s)", level, category)
                }
                return true
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!released && policy.isDocument(request.url.toString())) return false
                if (request.isForMainFrame && request.isRedirect) fail()
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = intercept(request)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (released) return
                if (policy.isDocument(url)) {
                    started()
                } else {
                    view.stopLoading()
                    fail()
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!released && policy.isDocument(url) && view.url?.let(policy::isDocument) == true) finished()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                Timber.w("Services resource error %d (main=%s)", error.errorCode, request.isForMainFrame)
                if (!released && request.isForMainFrame) fail()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (released) return
                Timber.w("Services HTTP %d (main=%s)", response.statusCode, request.isForMainFrame)
                // Forms can receive a data 401 before its concurrent login succeeds. Let the SPA retry it.
                if (page.shouldRenew(request.isForMainFrame, response.statusCode)) {
                    renew()
                } else if (request.isForMainFrame) {
                    fail()
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                fail()
                return true
            }
        }
        loadUrl(page.url)
    }

    fun release() {
        if (!lifetime.close()) return
        runCatching { stopLoading() }
        runCatching { destroy() }
        runCatching {
            val store = ProfileStore.getInstance()
            runCatching { store.deleteProfile(profileName) }.onFailure {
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
}
