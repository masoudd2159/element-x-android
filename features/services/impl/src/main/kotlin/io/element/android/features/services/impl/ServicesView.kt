/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.services.impl

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.graphics.toColorInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.SubcomposeAsyncImage
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServicesView(state: ServicesState, modifier: Modifier, onMatrixLink: (PermalinkData) -> Unit, onHome: () -> Unit) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf<ServiceLink?>(null) }
    var page by remember { mutableStateOf<Destination.Web?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var preparationFailed by remember { mutableStateOf(false) }
    val renewal = remember(selected) { ServiceRenewal() }
    LaunchedEffect(selected, attempt) {
        val link = selected ?: return@LaunchedEffect
        try {
            when (val target = withTimeoutOrNull(30_000L) { state.prepare(link) } ?: error("Service timed out")) {
                Destination.Back -> Unit
                Destination.Home -> onHome()
                is Destination.Matrix -> onMatrixLink(target.data)
                is Destination.External -> context.startActivity(target.intent)
                is Destination.Web -> if (target.embedded) page = target else context.openBrowser(target.url)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (link.openInPoopak == 1 && link.inAppLink == 0) {
                preparationFailed = true
                return@LaunchedEffect
            }
            Toast.makeText(context, R.string.error_services_open, Toast.LENGTH_SHORT).show()
        }
        if (page == null) selected = null
    }
    fun close() {
        preparationFailed = false
        page = null
        selected = null
    }
    fun retry() {
        preparationFailed = false
        page = null
        attempt++
    }
    if (preparationFailed) {
        Dialog(onDismissRequest = ::close) {
            Box(Modifier.background(ElementTheme.colors.bgCanvasDefault).padding(24.dp)) {
                ServiceError(R.string.error_services_open, ::retry)
            }
        }
    }
    page?.let { current ->
        ServiceDocument(current, selected?.title.orEmpty(), close = ::close, retry = ::retry, renew = {
            if (page === current) {
                if (renewal.allow()) {
                    retry()
                } else {
                    page = null
                    preparationFailed = true
                }
            }
        })
    }
    val refresh = { state.eventSink(ServicesEvent.Refresh) }
    val catalogue = state.catalogue
    Box(
        modifier = modifier.background(ElementTheme.colors.bgCanvasDefault),
        contentAlignment = Alignment.Center,
    ) {
        if (catalogue == null) {
            if (state.loading) CircularProgressIndicator() else ServiceError(R.string.error_services_load, refresh)
        } else {
            PullToRefreshBox(isRefreshing = state.loading, onRefresh = refresh) {
                CatalogueGrid(catalogue, state, refresh) { if (selected == null) selected = it }
            }
            if (selected != null && page == null && !preparationFailed) CircularProgressIndicator()
        }
    }
}

@Composable
internal fun ServiceError(message: Int, retry: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(message), textAlign = TextAlign.Center)
        Button(text = stringResource(CommonStrings.action_retry), onClick = retry)
    }
}

@Composable
private fun CatalogueGrid(catalogue: Catalogue, state: ServicesState, refresh: () -> Unit, open: (ServiceLink) -> Unit) {
    val context = LocalContext.current
    val search = remember { TextFieldState() }
    val query = search.text.toString()
    val groups = remember(catalogue.categories, query) {
        catalogue.categories.mapNotNull { category ->
            val apps = category.apps.orEmpty().filter { query.isBlank() || it.title.orEmpty().contains(query.trim(), ignoreCase = true) }
            if (apps.isEmpty()) null else category to apps
        }
    }
    LaunchedEffect(state.error) {
        if (state.error == R.string.error_services_pin) {
            Toast.makeText(context, R.string.error_services_pin, Toast.LENGTH_SHORT).show()
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(106.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.error == R.string.error_services_load) {
            item(span = { GridItemSpan(maxLineSpan) }) { ServiceError(R.string.error_services_load, refresh) }
        }
        if (catalogue.categories.any { !it.apps.isNullOrEmpty() }) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "search") {
                ServiceSearch(search)
            }
        }
        if (catalogue.banners.isNotEmpty() && query.isBlank()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "banners") { Banners(catalogue, open) }
        }
        if (groups.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(stringResource(R.string.screen_services_empty), Modifier.padding(24.dp), textAlign = TextAlign.Center)
            }
        }
        groups.forEach { (category, apps) ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp, start = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(category.title, style = ElementTheme.typography.fontHeadingSmMedium.copy(fontWeight = FontWeight.Bold))
                    HorizontalDivider(Modifier.weight(1f), color = ElementTheme.colors.iconSecondary)
                }
            }
            items(apps) { app ->
                AppTile(app, app.theme ?: category.theme, catalogue, state, open)
            }
        }
    }
}

@Composable
private fun ServiceSearch(search: TextFieldState) {
    val label = stringResource(CommonStrings.action_search)
    BasicTextField(
        state = search,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = ElementTheme.typography.fontBodyMdRegular.copy(color = ElementTheme.colors.textPrimary),
        cursorBrush = SolidColor(ElementTheme.colors.iconAccentPrimary),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).shadow(1.dp, RoundedCornerShape(16.dp))
            .background(ElementTheme.colors.bgCanvasDefault).semantics { contentDescription = label },
        decorator = { input ->
            Row(Modifier.heightIn(min = 48.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(CompoundIcons.Search(), null, tint = ElementTheme.colors.iconSecondary)
                Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    if (search.text.isEmpty()) Text(label, color = ElementTheme.colors.textSecondary)
                    input()
                }
                if (search.text.isNotEmpty()) {
                    IconButton(onClick = { search.clearText() }) { Icon(CompoundIcons.Close(), stringResource(CommonStrings.action_clear)) }
                }
            }
        },
    )
}

@Composable
private fun Banners(catalogue: Catalogue, open: (ServiceLink) -> Unit) {
    val banners = catalogue.banners
    val pager = rememberPagerState { banners.size }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(pager, banners, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (pager.pageCount > 1) {
                delay(8_000)
                if (!pager.isScrollInProgress) pager.animateScrollToPage((pager.currentPage + 1) % pager.pageCount)
            }
        }
    }
    Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp).shadow(4.dp, RoundedCornerShape(16.dp))) {
        HorizontalPager(state = pager, pageSpacing = 8.dp) { index ->
            val banner = banners[index]
            val label = banner.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.screen_services_banner, index + 1, banners.size)
            ServiceImage(
                catalogue = catalogue,
                icon = banner.icon,
                name = label,
                modifier = Modifier.fillMaxWidth().aspectRatio(2.69f).clickable { open(banner) },
                scale = ContentScale.Crop,
            )
        }
        if (banners.size > 1) {
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)
                    .background(Color.Black.copy(alpha = 0.35f), CircleShape).padding(horizontal = 5.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                repeat(banners.size) { index ->
                    val active = pager.currentPage == index
                    val colour = if (active) ElementTheme.colors.iconAccentPrimary else Color.White
                    Box(Modifier.size(if (active) 18.dp else 6.dp, 6.dp).background(colour, CircleShape))
                }
            }
        }
    }
}

@Composable
private fun ServiceImage(
    catalogue: Catalogue,
    icon: String?,
    name: String?,
    modifier: Modifier,
    scale: ContentScale = ContentScale.Fit,
    tint: Color? = null,
) {
    val url = icon?.takeIf(String::isNotBlank)?.let { Uri.parse(catalogue.iconEndpoint).buildUpon().appendQueryParameter("name", it).build().toString() }
    SubcomposeAsyncImage(
        model = url,
        contentDescription = name,
        modifier = modifier,
        contentScale = scale,
        colorFilter = tint?.let { ColorFilter.tint(it) },
        error = { Icon(CompoundIcons.Image(), contentDescription = name) },
    )
}

private fun String?.asColour(): Color? = this?.trim()?.takeIf(String::isNotEmpty)?.let {
    val value = if (it.startsWith("#") && it.length == 4) "#${it[1]}${it[1]}${it[2]}${it[2]}${it[3]}${it[3]}" else it
    runCatching { Color(value.toColorInt()) }.getOrNull()
}

@Composable
private fun AppTile(app: ServiceApp, theme: ServiceTheme?, catalogue: Catalogue, state: ServicesState, open: (ServiceLink) -> Unit) {
    var menu by remember(app.id) { mutableStateOf(false) }
    var help by remember(app.id) { mutableStateOf(false) }
    val pin = stringResource(if (app.pinned) CommonStrings.action_unpin else CommonStrings.action_pin)
    val surface = ElementTheme.colors.bgCanvasDefault
    val tileSurface = ElementTheme.colors.bgSubtlePrimary.copy(alpha = 0.25f).compositeOver(surface)
    val background = theme?.background.asColour()?.takeUnless { it == Color.White }?.compositeOver(tileSurface) ?: tileSurface
    val tint = theme?.tint.asColour()
    val frame = RoundedCornerShape(30)
    val interactions = remember(app.id) { MutableInteractionSource() }
    Box {
        Column(
            modifier = Modifier.fillMaxWidth().combinedClickable(
                interactionSource = interactions,
                indication = null,
                onClick = { open(app) },
                onLongClick = { menu = true },
                onLongClickLabel = pin,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.widthIn(max = 110.dp).fillMaxWidth().height(92.dp), contentAlignment = Alignment.TopCenter) {
                Box(
                    Modifier.padding(top = 6.dp).size(84.dp).shadow(2.dp, frame, clip = true)
                        .background(background)
                        .border(1.dp, theme?.border.asColour() ?: Color.Transparent, frame)
                        .indication(interactions, LocalIndication.current),
                    contentAlignment = Alignment.Center,
                ) {
                    ServiceImage(catalogue, app.icon, null, Modifier.size(56.dp), tint = tint)
                }
                if (app.pinned) {
                    Icon(
                        CompoundIcons.Pin(),
                        pin,
                        Modifier.align(Alignment.TopEnd).size(24.dp).shadow(2.dp, RoundedCornerShape(9.dp)).background(surface).padding(4.dp),
                        tint = tint ?: ElementTheme.colors.iconAccentPrimary,
                    )
                }
                app.badge?.trim()?.takeIf(String::isNotEmpty)?.let { badge ->
                    val fill = theme?.badge.asColour() ?: ElementTheme.colors.bgCriticalPrimary
                    Text(
                        badge,
                        Modifier.align(Alignment.TopStart).shadow(2.dp, RoundedCornerShape(8.dp)).background(fill)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        color = if (fill.luminance() > 0.4f) Color.Black else Color.White,
                        style = ElementTheme.typography.fontBodySmMedium,
                    )
                }
                if (state.pendingId == app.id) CircularProgressIndicator(Modifier.align(Alignment.Center).size(24.dp))
            }
            Text(app.title.orEmpty(), Modifier.padding(horizontal = 3.dp), style = ElementTheme.typography.fontBodySmMedium, textAlign = TextAlign.Center)
        }
        if (menu) {
            ServiceMenu(
                app = app,
                pin = pin,
                enabled = !state.loading && state.pendingId == null && state.error != R.string.error_services_load,
                dismiss = { menu = false },
                toggle = { state.eventSink(ServicesEvent.Toggle(app.id)) },
                showHelp = { help = true },
                open = open,
            )
        }
    }
    if (help) ServiceHelp(app) { help = false }
}

@Composable
private fun ServiceMenu(
    app: ServiceApp,
    pin: String,
    enabled: Boolean,
    dismiss: () -> Unit,
    toggle: () -> Unit,
    showHelp: () -> Unit,
    open: (ServiceLink) -> Unit,
) {
    var support by remember { mutableStateOf(false) }
    val supportLabel = stringResource(R.string.screen_services_support)
    DropdownMenu(expanded = true, onDismissRequest = dismiss, shape = RoundedCornerShape(16.dp), containerColor = ElementTheme.colors.bgCanvasDefault) {
        if (support) {
            DropdownMenuItem(
                text = { Text(supportLabel, color = ElementTheme.colors.textSecondary) },
                leadingIcon = { Icon(CompoundIcons.ChevronLeft(), stringResource(CommonStrings.action_back)) },
                onClick = { support = false },
            )
            app.support.orEmpty().forEach { item ->
                val link = SupportLink(item)
                val icon = when (link.type) {
                    "call" -> CompoundIcons.VoiceCall()
                    "message" -> CompoundIcons.Chat()
                    "email" -> CompoundIcons.Email()
                    else -> CompoundIcons.Link()
                }
                DropdownMenuItem(
                    text = { Text(item.name) },
                    leadingIcon = { Icon(icon, null) },
                    onClick = {
                        dismiss()
                        open(link)
                    },
                )
            }
        } else {
            DropdownMenuItem(text = { Text(app.title.orEmpty(), color = ElementTheme.colors.textSecondary) }, enabled = false, onClick = {})
            DropdownMenuItem(
                text = { Text(pin) },
                leadingIcon = { Icon(CompoundIcons.Pin(), null) },
                enabled = enabled,
                onClick = {
                    dismiss()
                    toggle()
                },
            )
            if (!app.support.isNullOrEmpty()) {
                DropdownMenuItem(
                    text = { Text(supportLabel) },
                    leadingIcon = { Icon(CompoundIcons.Help(), null) },
                    trailingIcon = { Icon(CompoundIcons.ChevronRight(), null) },
                    onClick = { support = true },
                )
            }
            if (!app.help.isNullOrBlank()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.screen_services_help)) },
                    leadingIcon = { Icon(CompoundIcons.Info(), null) },
                    onClick = {
                        dismiss()
                        showHelp()
                    },
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ServiceHelp(app: ServiceApp, dismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, scrollable = true) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(CompoundIcons.InfoSolid(), null, Modifier.size(38.dp), tint = ElementTheme.colors.iconAccentPrimary)
                Text(stringResource(R.string.screen_services_help_title, app.title.orEmpty()), style = ElementTheme.typography.fontHeadingMdBold)
            }
            Text(app.help.orEmpty(), style = ElementTheme.typography.fontBodyMdRegular)
            Button(text = stringResource(CommonStrings.action_close), onClick = dismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}

internal class ServicesStatePreviewParam : PreviewParameterProvider<ServicesState> {
    override val values = sequence {
        yield(ServicesState())
        yield(ServicesState(loading = false, error = R.string.error_services_load))
        val empty = Catalogue(emptyList(), emptyList(), "")
        yield(ServicesState(empty, loading = false))
        val app = ServiceApp(1, "Expenses", inAppLink = 0, openInPoopak = 1, needPoopakToken = 1, pinned = true)
        val category = Category(1, "Finance", apps = listOf(app, app.copy(id = 2, title = "Travel", pinned = false)))
        yield(ServicesState(empty.copy(categories = listOf(category)), loading = false))
        val themed = category.copy(theme = ServiceTheme(tint = "#008899"), apps = listOf(app.copy(badge = "New")))
        val banner = Banner(1, "News", inAppLink = 0, openInPoopak = 0, needPoopakToken = 0)
        yield(ServicesState(empty.copy(categories = listOf(themed), banners = listOf(banner)), loading = false))
    }
}

@PreviewsDayNight
@Composable
internal fun ServicesPreview(@PreviewParameter(ServicesStatePreviewParam::class) state: ServicesState) = ElementPreview {
    ServicesView(state, Modifier.fillMaxSize(), {}, {})
}
