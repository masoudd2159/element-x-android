/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.impl

import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import timber.log.Timber

@Composable
internal fun TaskManagementView(state: TaskManagementState, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        val authentication = state.authentication
        val context = state.context
        when {
            authentication == AuthenticationState.Error ->
                TaskManagementStatusView(TaskManagementStatus.AuthenticationError, state.retry)
            context is AsyncData.Failure ->
                TaskManagementStatusView(TaskManagementStatus.RoomError, state.retry)
            context !is AsyncData.Success ->
                TaskManagementStatusView(TaskManagementStatus.RoomLoading, state.retry)
            authentication is AuthenticationState.Authenticated -> {
                val dark = !ElementTheme.isLightTheme
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    if (authentication.auth.expiresAtMillis?.let { it <= System.currentTimeMillis() } == true) state.retry()
                }
                key(authentication.auth, context.data, dark) {
                    TaskManagementDocument(authentication.auth, context.data, dark, state.retry, onClose)
                }
            }
            else -> TaskManagementStatusView(TaskManagementStatus.AuthenticationLoading, state.retry)
        }
    }
}

@Composable
internal fun RoomTaskManagementView(state: TaskManagementState, onClose: () -> Unit, modifier: Modifier = Modifier) {
    RoomTaskManagementScaffold(onClose = onClose, modifier = modifier) {
        TaskManagementView(state = state, onClose = onClose, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun RoomTaskManagementScaffold(onClose: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Scaffold(
        modifier = modifier.fillMaxSize().imePadding(),
        topBar = {
            TopAppBar(
                titleStr = stringResource(R.string.screen_task_management_room_title),
                navigationIcon = { BackButton(onClick = onClose) },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun TaskManagementDocument(
    auth: TaskManagementAuth,
    context: TaskManagementContext,
    dark: Boolean,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    val supported = remember { runCatching { TaskManagementWebView.isSupported() }.getOrDefault(false) }
    var failed by remember { mutableStateOf(false) }
    var documentStarted by remember { mutableStateOf(false) }
    var documentLoaded by remember { mutableStateOf(false) }
    var parametersRequested by remember { mutableStateOf(false) }
    var layoutReady by remember { mutableStateOf(false) }
    val ready = documentLoaded && parametersRequested && layoutReady
    val currentOnClose by rememberUpdatedState(onClose)
    val status = when {
        !supported -> TaskManagementStatus.Unsupported
        failed -> TaskManagementStatus.WebError
        ready -> TaskManagementStatus.Content
        else -> TaskManagementStatus.WebLoading
    }
    if (status == TaskManagementStatus.Content || status == TaskManagementStatus.WebLoading) {
        LaunchedEffect(ready) {
            if (!ready) {
                delay(60_000L)
                Timber.w("TaskManagement: document loading timed out (document=%s, bridge=%s, layout=%s)", documentLoaded, parametersRequested, layoutReady)
                failed = true
            }
        }
        val background = ElementTheme.colors.bgCanvasDefault.toArgb()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { androidContext ->
                var webView: TaskManagementWebView? = null
                try {
                    TaskManagementWebView(androidContext).also { view ->
                        webView = view
                        view.start(
                            auth = auth,
                            taskContext = context,
                            dark = dark,
                            background = background,
                            lifecycle = lifecycle,
                            onStarted = {
                                if (documentStarted) {
                                    documentLoaded = false
                                    parametersRequested = false
                                    layoutReady = false
                                }
                                documentStarted = true
                            },
                            onDocumentLoaded = { documentLoaded = true },
                            onParametersRequested = {
                                if (!parametersRequested) Timber.d("TaskManagement: JavaScript parameters requested")
                                parametersRequested = true
                            },
                            onLayoutReady = {
                                if (!layoutReady) Timber.d("TaskManagement: layout ready")
                                layoutReady = true
                            },
                            onError = { failed = true },
                            onClose = { currentOnClose() },
                        )
                    }
                } catch (exception: Exception) {
                    Timber.w("TaskManagement: WebView initialization failed (%s)", exception.javaClass.simpleName)
                    failed = true
                    webView ?: View(androidContext)
                }
            },
            update = { view -> view.visibility = if (ready) View.VISIBLE else View.INVISIBLE },
            onRelease = { view -> (view as? TaskManagementWebView)?.release() },
        )
    }
    TaskManagementStatusView(status, onRetry)
}

internal enum class TaskManagementStatus {
    AuthenticationLoading, WebLoading, Content, AuthenticationError, WebError, Unsupported, RoomLoading, RoomError,
}

@Composable
private fun TaskManagementStatusView(status: TaskManagementStatus, onRetry: () -> Unit) {
    val error = when (status) {
        TaskManagementStatus.AuthenticationError -> R.string.screen_task_management_authentication_error
        TaskManagementStatus.WebError -> R.string.screen_task_management_web_error
        TaskManagementStatus.Unsupported -> R.string.screen_task_management_webview_unsupported
        TaskManagementStatus.RoomError -> R.string.screen_task_management_room_error
        TaskManagementStatus.AuthenticationLoading, TaskManagementStatus.WebLoading, TaskManagementStatus.RoomLoading -> {
            CircularProgressIndicator()
            return
        }
        TaskManagementStatus.Content -> return
    }
    Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(error),
            textAlign = TextAlign.Center,
            style = ElementTheme.typography.fontBodyLgRegular,
        )
        Button(text = stringResource(CommonStrings.action_retry), onClick = onRetry)
    }
}

internal class TaskManagementStatusPreviewParam : PreviewParameterProvider<TaskManagementStatus> {
    override val values = TaskManagementStatus.entries.asSequence()
}

@PreviewsDayNight
@Composable
internal fun TaskManagementViewPreview(@PreviewParameter(TaskManagementStatusPreviewParam::class) status: TaskManagementStatus) = ElementPreview {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        TaskManagementStatusView(status, onRetry = {})
    }
}

@PreviewsDayNight
@Composable
internal fun RoomTaskManagementViewPreview(@PreviewParameter(TaskManagementStatusPreviewParam::class) status: TaskManagementStatus) = ElementPreview {
    RoomTaskManagementScaffold(onClose = {}) {
        TaskManagementStatusView(status, onRetry = {})
    }
}
