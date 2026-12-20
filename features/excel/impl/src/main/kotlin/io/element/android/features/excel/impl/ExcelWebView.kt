/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.excel.impl

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.ServiceWorkerClient
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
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
import java.util.UUID

internal class ExcelWebView(context: Context) : WebView(context) {
    private val profileName = PROFILE_PREFIX + UUID.randomUUID()
    private var script: ScriptHandler? = null
    private var profileAssigned = false
    private var messageListenerAdded = false
    private var lifecycle: Lifecycle? = null
    private var upload: ValueCallback<Array<Uri>>? = null
    @Volatile
    private var active = true
    private var released = false
    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onResume(owner: LifecycleOwner) {
            if (active) this@ExcelWebView.onResume()
        }

        override fun onPause(owner: LifecycleOwner) {
            if (active) this@ExcelWebView.onPause()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    fun start(
        document: ExcelStatus.Document,
        background: Int,
        lifecycle: Lifecycle,
        onLoading: () -> Unit,
        onReady: () -> Unit,
        onError: (ExcelStatus) -> Unit,
        onSelectFile: () -> Unit,
        onExport: (ByteArray) -> Unit,
        onTransferError: () -> Unit,
    ) {
        val config = document.config
        val jwt = document.token.jwt
        val store = ProfileStore.getInstance()
        store.getAllProfileNames().filter { it.startsWith(PROFILE_PREFIX) }.forEach { name ->
            runCatching { store.deleteProfile(name) }
        }
        WebViewCompat.setProfile(this, profileName)
        profileAssigned = true
        isSaveEnabled = false
        isSaveFromParentEnabled = false
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        WebView.setWebContentsDebuggingEnabled(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        setBackgroundColor(background)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_NO_CACHE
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
        val profile = WebViewCompat.getProfile(this)
        profile.cookieManager.setAcceptThirdPartyCookies(this, false)
        profile.serviceWorkerController.apply {
            serviceWorkerWebSettings.apply {
                allowFileAccess = false
                allowContentAccess = false
            }
            setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? =
                    if (active && config.isResource(request.url.toString())) null else blockedResource()
            })
        }

        fun trustedPage() = active && url?.let { config.isAuthenticatedDocument(it, jwt) } == true
        fun fail(status: ExcelStatus = ExcelStatus.NetworkError) {
            if (!active) return
            active = false
            visibility = GONE
            onError(status)
        }
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
            override fun onConsoleMessage(consoleMessage: ConsoleMessage) = true

            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                if (!trustedPage() || params.mode != FileChooserParams.MODE_OPEN || upload != null) {
                    callback.onReceiveValue(null)
                } else {
                    upload = callback
                    onSelectFile()
                }
                return true
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val target = request.url.toString()
                if (active && request.isForMainFrame && config.isAuthenticatedDocument(target, jwt)) return false
                if (trustedPage() && request.isForMainFrame && request.hasGesture() && config.isDownload(target) &&
                    request.url.lastPathSegment?.endsWith(".xlsx", ignoreCase = true) == true
                ) {
                    evaluateJavascript("window.ExcelDownload(${JSONObject.quote(target)})", null)
                } else if (request.isForMainFrame && request.isRedirect) {
                    fail()
                }
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                val isFrame = request.requestHeaders.any { (name, value) ->
                    name.equals("Sec-Fetch-Dest", ignoreCase = true) && value in listOf("frame", "iframe")
                }
                val allowed = if (request.isForMainFrame) config.isAuthenticatedDocument(url, jwt) else !isFrame && config.isResource(url)
                return if (active && allowed) null else blockedResource()
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (url == null || !config.isAuthenticatedDocument(url, jwt)) {
                    view.stopLoading()
                    fail()
                } else if (active) {
                    onLoading()
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) {
                    fail(
                        when (response.statusCode) {
                            401 -> ExcelStatus.AuthenticationError
                            403 -> ExcelStatus.AccessError
                            else -> ExcelStatus.NetworkError
                        }
                    )
                } else if (request.url.path == "/sheet/api/Account/PoopakLogin" && response.statusCode >= 400) {
                    fail(ExcelStatus.AuthenticationError)
                } else if (request.url.path == "/sheet/Workbooks/Get" && response.statusCode in listOf(401, 403)) {
                    fail(if (response.statusCode == 403) ExcelStatus.AccessError else ExcelStatus.AuthenticationError)
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                fail()
            }

            override fun onSafeBrowsingHit(view: WebView, request: WebResourceRequest, threatType: Int, callback: SafeBrowsingResponse) {
                callback.backToSafety(false)
                fail()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                fail()
                return true
            }
        }

        val origins = setOf(config.origin)
        WebViewCompat.addWebMessageListener(this, BRIDGE, origins) { _, message, origin, mainFrame, _ ->
            if (mainFrame && config.isOrigin(origin.toString()) && trustedPage()) {
                when (message.type) {
                    WebMessageCompat.TYPE_STRING -> when (message.data) {
                        "ready" -> onReady()
                        "transfer-error" -> onTransferError()
                        "authentication-error" -> fail(ExcelStatus.AuthenticationError)
                        "document-error" -> fail()
                    }
                    WebMessageCompat.TYPE_ARRAY_BUFFER -> {
                        val data = message.arrayBuffer
                        if (isSpreadsheet(data)) onExport(data) else onTransferError()
                    }
                }
            }
        }
        messageListenerAdded = true
        script = WebViewCompat.addDocumentStartJavaScript(this, excelDocumentScript(config), origins)
        setDownloadListener { url, _, _, _, _ ->
            if (trustedPage() && config.isDownload(url)) {
                evaluateJavascript("window.ExcelDownload(${JSONObject.quote(url)})", null)
            } else {
                onTransferError()
            }
        }
        this.lifecycle = lifecycle
        lifecycle.addObserver(lifecycleObserver)
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) onPause()
        loadUrl(config.documentUrl(document.token.jwt))
    }

    fun deliverFile(uri: Uri?) {
        val callback = upload
        upload = null
        callback?.onReceiveValue(uri?.takeIf { active && it.scheme == "content" }?.let { arrayOf(it) })
    }

    fun release() {
        if (released) return
        released = true
        active = false
        lifecycle?.removeObserver(lifecycleObserver)
        lifecycle = null
        runCatching { deliverFile(null) }
        runCatching { script?.remove() }
        if (messageListenerAdded) runCatching { WebViewCompat.removeWebMessageListener(this, BRIDGE) }
        runCatching {
            stopLoading()
            setDownloadListener(null)
            webChromeClient = null
            webViewClient = WebViewClient()
        }
        runCatching { destroy() }
        if (profileAssigned) {
            val store = ProfileStore.getInstance()
            runCatching { store.deleteProfile(profileName) }.onFailure {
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
    }

    companion object {
        private const val PROFILE_PREFIX = "excel-"
        private const val BRIDGE = "ExcelNative"

        fun isSupported(): Boolean = listOf(
            WebViewFeature.MULTI_PROFILE,
            WebViewFeature.DOCUMENT_START_SCRIPT,
            WebViewFeature.WEB_MESSAGE_LISTENER,
            WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER,
        ).all(WebViewFeature::isFeatureSupported)

        private fun blockedResource() = WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArray(0).inputStream())
    }
}
