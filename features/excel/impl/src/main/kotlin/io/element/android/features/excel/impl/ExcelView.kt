/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.excel.impl

import android.view.View
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

@Composable
internal fun ExcelView(state: ExcelState, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier.fillMaxSize().imePadding(),
        topBar = {
            TopAppBar(
                titleStr = stringResource(R.string.screen_excel_title),
                navigationIcon = { BackButton(onClick = onClose) },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), contentAlignment = Alignment.Center) {
            val onExport = key(state.exportSession) { rememberSpreadsheetExport() }
            when (val status = state.status) {
                is ExcelStatus.Document -> key(status) { ExcelDocument(status, state.retry, onExport) }
                else -> ExcelStatusView(status, state.retry)
            }
        }
    }
}

@Composable
private fun rememberSpreadsheetExport(): (ByteArray) -> Unit {
    var export by remember { mutableStateOf<ByteArray?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val transferError = { Toast.makeText(context, R.string.screen_excel_transfer_error, Toast.LENGTH_SHORT).show() }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(XLSX_MIME)) { uri ->
        val data = export
        export = null
        if (uri != null && (uri.scheme != "content" || data == null)) {
            transferError()
        } else if (uri != null && data != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        checkNotNull(context.contentResolver.openOutputStream(uri)).use { output ->
                            for (offset in data.indices step (64 * 1024)) {
                                ensureActive()
                                output.write(data, offset, (data.size - offset).coerceAtMost(64 * 1024))
                            }
                        }
                    }
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    transferError()
                }
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose { export = null }
    }

    return { data ->
        if (export == null) {
            export = data
            runCatching { saver.launch("spreadsheet.xlsx") }.onFailure {
                export = null
                transferError()
            }
        }
    }
}

@Composable
private fun ExcelDocument(document: ExcelStatus.Document, onRetry: () -> Unit, onExport: (ByteArray) -> Unit) {
    val supported = remember { runCatching { ExcelWebView.isSupported() }.getOrDefault(false) }
    var failure by remember { mutableStateOf<ExcelStatus?>(if (supported) null else ExcelStatus.Unsupported) }
    var ready by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<ExcelWebView?>(null) }
    val context = LocalContext.current
    val transferError = { Toast.makeText(context, R.string.screen_excel_transfer_error, Toast.LENGTH_SHORT).show() }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        webView?.deliverFile(uri)
    }
    val error = failure
    if (error != null) {
        ExcelStatusView(error, onRetry)
        return
    }
    LaunchedEffect(ready) {
        if (!ready) {
            delay(60_000L)
            failure = ExcelStatus.NetworkError
        }
    }
    val background = ElementTheme.colors.bgCanvasDefault.toArgb()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { androidContext ->
            var view: ExcelWebView? = null
            try {
                ExcelWebView(androidContext).also {
                    view = it
                    webView = it
                    it.start(
                        document = document,
                        background = background,
                        lifecycle = lifecycle,
                        onLoading = { ready = false },
                        onReady = { ready = true },
                        onError = { failure = it },
                        onSelectFile = {
                            runCatching { chooser.launch(arrayOf(XLSX_MIME)) }
                                .onFailure {
                                    webView?.deliverFile(null)
                                    transferError()
                                }
                        },
                        onExport = onExport,
                        onTransferError = transferError,
                    )
                }
            } catch (_: Exception) {
                failure = ExcelStatus.NetworkError
                view ?: View(androidContext)
            }
        },
        update = { it.visibility = if (ready) View.VISIBLE else View.INVISIBLE },
        onRelease = {
            (it as? ExcelWebView)?.release()
            webView = null
        },
    )
    if (!ready) CircularProgressIndicator()
}

@Composable
private fun ExcelStatusView(status: ExcelStatus, onRetry: () -> Unit) {
    val error = when (status) {
        ExcelStatus.Loading -> {
            CircularProgressIndicator()
            return
        }
        ExcelStatus.AccessError -> R.string.screen_excel_access_error
        ExcelStatus.AuthenticationError -> R.string.screen_excel_authentication_error
        ExcelStatus.NetworkError -> R.string.screen_excel_network_error
        ExcelStatus.Unsupported -> R.string.screen_excel_unsupported
        is ExcelStatus.Document -> return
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

internal class ExcelStatusPreviewParam : PreviewParameterProvider<ExcelStatus> {
    override val values = sequenceOf(
        ExcelStatus.Loading,
        ExcelStatus.AccessError,
        ExcelStatus.AuthenticationError,
        ExcelStatus.NetworkError,
        ExcelStatus.Unsupported,
    )
}

@PreviewsDayNight
@Composable
internal fun ExcelViewPreview(@PreviewParameter(ExcelStatusPreviewParam::class) status: ExcelStatus) = ElementPreview {
    ExcelView(ExcelState(status) {}, onClose = {})
}
