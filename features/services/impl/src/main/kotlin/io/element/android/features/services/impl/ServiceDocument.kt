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
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import poopak.android.auth.sameOrigin
import java.util.UUID

@Composable
internal fun ServiceDocument(page: Destination.Web, title: String, close: () -> Unit, renew: () -> Unit) {
    var web by remember(page) { mutableStateOf<ServiceBrowser?>(null) }
    var loading by remember(page) { mutableStateOf(true) }
    var failed by remember(page) { mutableStateOf(false) }
    fun back() {
        val view = web
        if (!failed && view != null && view.canGoBack()) view.goBack() else close()
    }
    LaunchedEffect(page, loading) {
        if (loading) {
            delay(60_000)
            failed = true
        }
    }
    LaunchedEffect(page) {
        page.expires?.let { expiry ->
            while (expiry > System.currentTimeMillis()) delay((expiry - System.currentTimeMillis()).coerceIn(1, 60_000))
            renew()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { web?.onPause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (page.expires?.let { it <= System.currentTimeMillis() } == true) renew() else web?.onResume()
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = { TopAppBar(titleStr = title, navigationIcon = { BackButton(onClick = ::back) }) },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (failed) {
                    ServiceError(R.string.error_services_open, renew)
                } else {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context ->
                            try {
                                ServiceBrowser(context).also { view ->
                                    web = view
                                    view.open(page, { loading = false }, { failed = true })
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
                    if (loading) CircularProgressIndicator()
                }
            }
        }
    }
}

private const val PREFIX = "services-"

private class ServiceBrowser(context: Context) : WebView(context) {
    private val profileName = PREFIX + UUID.randomUUID()
    private var released = false

    @SuppressLint("SetJavaScriptEnabled")
    fun open(page: Destination.Web, ready: () -> Unit, fail: () -> Unit) {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
        val store = ProfileStore.getInstance()
        store.getAllProfileNames().filter { it.startsWith(PREFIX) }.forEach { runCatching { store.deleteProfile(it) } }
        WebViewCompat.setProfile(this, profileName)
        val profile = WebViewCompat.getProfile(this)
        profile.cookieManager.setAcceptThirdPartyCookies(this, false)
        profile.serviceWorkerController.serviceWorkerWebSettings.blockNetworkLoads = true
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
        val origin = page.url.toHttpUrl()
        fun allowed(url: String) = url.toHttpUrlOrNull()?.sameOrigin(origin) == true
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage) = true
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (allowed(request.url.toString())) return false
                if (request.isForMainFrame && request.isRedirect) fail()
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (allowed(request.url.toString())) null else WebResourceResponse("text/plain", "utf-8", null)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (!allowed(url)) {
                    view.stopLoading()
                    fail()
                }
            }

            override fun onPageFinished(view: WebView, url: String) = ready()

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) fail()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                fail()
                return true
            }
        }
        loadUrl(page.url)
    }

    fun release() {
        if (released) return
        released = true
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
