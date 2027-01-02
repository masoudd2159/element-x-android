/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text

@Composable
private fun AgendaIcon(icon: ImageVector, label: Int, active: Boolean = false, click: () -> Unit) {
    val colors = ElementTheme.colors
    Icon(
        stringResource(label),
        Modifier.size(48.dp).calendarClick(onClick = click).padding(13.dp),
        if (active) colors.iconAccentPrimary else colors.iconSecondary,
        imageVector = icon,
    )
}

@Composable
internal fun AgendaToolbar(month: String, presenter: CalendarAgendaPresenter) {
    val selection = presenter.selection
    var filters by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val manager = LocalFocusManager.current
    fun hideInput() {
        keyboard?.hide()
        manager.clearFocus()
    }
    val spacing = if (selection.search) Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp) else Modifier
    Row(Modifier.fillMaxWidth().then(spacing).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (selection.search) {
            fun close() {
                hideInput()
                presenter.closeSearch()
            }
            BackHandler(enabled = !filters) { close() }
            AgendaSearch(presenter, Modifier.weight(1f), ::close, ::hideInput)
            AgendaIcon(CompoundIcons.Calendar(), R.string.screen_calendar_today, click = presenter::today)
        } else {
            Text(
                month,
                Modifier.weight(1f).padding(start = 12.dp).semantics { contentDescription = month },
                style = ElementTheme.typography.fontBodyMdMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(R.string.screen_calendar_today),
                Modifier.calendarClick(onClick = presenter::today).padding(horizontal = 6.dp, vertical = 12.dp),
                style = ElementTheme.typography.fontBodySmMedium,
                color = ElementTheme.colors.textActionAccent,
                maxLines = 1,
            )
            AgendaIcon(CompoundIcons.Search(), R.string.screen_calendar_search) { selection.search = true }
        }
        AgendaIcon(CompoundIcons.Filter(), R.string.screen_calendar_filters, selection.query.filtered) {
            if (selection.search) hideInput()
            filters = true
        }
    }
    if (filters) AgendaFilters(presenter) { filters = false }
}

@Composable
private fun AgendaSearch(presenter: CalendarAgendaPresenter, modifier: Modifier, close: () -> Unit, hideInput: () -> Unit) {
    val input = remember { TextFieldState(presenter.selection.text) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = ElementTheme.colors
    val accent = colors.bgAccentRest
    val placeholder = stringResource(R.string.screen_calendar_search)
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    Box(modifier) {
        // Keep the icon touch targets at 48dp while drawing a more compact field.
        Box(
            Modifier.matchParentSize().padding(vertical = 4.dp)
                .background(colors.textPrimary.copy(alpha = 0.055f), shape)
                .then(if (focused) Modifier.border(1.dp, accent.copy(alpha = 0.28f), shape) else Modifier),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AgendaIcon(CompoundIcons.ArrowLeft(), R.string.action_calendar_close, click = close)
            val style = ElementTheme.typography.fontBodyMdRegular
            CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(accent, accent.copy(alpha = 0.24f))) {
                BasicTextField(
                    state = input,
                    modifier = Modifier.weight(1f).heightIn(min = 40.dp).focusRequester(focus).onFocusChanged { focused = it.isFocused }
                        .semantics { contentDescription = placeholder },
                    textStyle = style.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(accent),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = {
                        presenter.submit(input.text.toString())
                        hideInput()
                    },
                    decorator = { field ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (input.text.isEmpty()) {
                                Text(placeholder, color = colors.textSecondary, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            field()
                        }
                    },
                )
            }
            if (input.text.isNotEmpty()) {
                AgendaIcon(CompoundIcons.Close(), R.string.action_calendar_clear) {
                    input.clearText()
                    presenter.submit("")
                    focus.requestFocus()
                    keyboard?.show()
                }
            }
        }
    }
    LaunchedEffect(input) {
        focus.requestFocus()
        keyboard?.show()
        snapshotFlow { input.text.toString() }.collect(presenter::search)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgendaFilters(presenter: CalendarAgendaPresenter, close: () -> Unit) {
    presenter.TypeEffects()
    ModalBottomSheet(
        onDismissRequest = close,
        scrollable = false,
        sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = ElementTheme.colors.bgCanvasDefault,
        contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Top) },
    ) {
        AgendaFilterContent(presenter.selection.query, presenter.types, presenter.typeError, presenter::retryTypes) { draft ->
            presenter.apply(draft.copy(term = presenter.selection.text.trim().ifEmpty { null }))
            close()
        }
    }
}

@Composable
internal fun AgendaFilterContent(
    applied: AgendaQuery,
    types: List<AgendaType>?,
    error: Int?,
    retry: () -> Unit,
    insets: WindowInsets = WindowInsets.safeDrawing,
    apply: (AgendaQuery) -> Unit,
) {
    var draft by remember { mutableStateOf(applied) }
    val colors = ElementTheme.colors
    val fonts = ElementTheme.typography
    Column(Modifier.fillMaxWidth().windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
        Text(stringResource(R.string.screen_calendar_filters), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = fonts.fontHeadingSmMedium)
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.screen_calendar_status), style = fonts.fontBodyMdMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null, true, false).forEach { status ->
                    val label = when (status) {
                        null -> R.string.screen_calendar_all
                        true -> R.string.screen_calendar_status_done
                        false -> R.string.screen_calendar_pending
                    }
                    FilterChip(stringResource(label), draft.completed == status) { draft = draft.copy(completed = status) }
                }
            }
            Text(stringResource(R.string.screen_calendar_type), style = fonts.fontBodyMdMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(stringResource(R.string.screen_calendar_all), draft.type == null) { draft = draft.copy(type = null) }
                types.orEmpty().forEach { type ->
                    FilterChip(type.title.displayType(), type.number == draft.type, type) { draft = draft.copy(type = type.number) }
                }
                draft.type?.takeIf { number -> types != null && types.none { it.number == number } }?.let { number ->
                    val dates = CalendarDates(androidx.compose.ui.platform.LocalConfiguration.current.locales[0])
                    FilterChip(stringResource(R.string.screen_calendar_unavailable_type, dates.digits(number)), true) { draft = draft.copy(type = null) }
                }
            }
            if (error != null) {
                AgendaError(error, retry)
            } else if (types == null) {
                CircularProgressIndicator(Modifier.size(20.dp))
            }
        }
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val button = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
            FilterButton(R.string.action_calendar_apply, true, button) { apply(draft) }
            FilterButton(R.string.action_calendar_clear, false, button) { draft = draft.copy(type = null, completed = null) }
        }
    }
}

@Composable
private fun FilterButton(label: Int, primary: Boolean, modifier: Modifier, click: () -> Unit) {
    val colors = ElementTheme.colors
    val shape = RoundedCornerShape(14.dp)
    val surface = if (primary) Modifier.background(colors.bgAccentRest, shape) else Modifier.border(1.dp, colors.borderInteractiveSecondary, shape)
    Box(modifier.then(surface).calendarClick(onClick = click).padding(6.dp), contentAlignment = Alignment.Center) {
        Text(
            stringResource(label),
            color = if (primary) colors.textOnSolidPrimary else colors.textPrimary,
            style = ElementTheme.typography.fontBodyMdMedium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, type: AgendaType? = null, select: () -> Unit) {
    val colors = ElementTheme.colors
    val shape = RoundedCornerShape(16.dp)
    val accent = colors.bgAccentRest
    val tint = type?.background?.let { Color(it) } ?: type?.color?.let { Color(it) } ?: colors.textSecondary
    Box(Modifier.heightIn(min = 48.dp).calendarSelect(selected, onClick = select), contentAlignment = Alignment.Center) {
        Row(
            Modifier.background((if (selected) accent else tint).copy(alpha = 0.12f), shape)
                .then(if (selected) Modifier.border(1.dp, accent, shape) else Modifier)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            type?.color?.let { Box(Modifier.size(9.dp).background(Color(it), RoundedCornerShape(3.dp))) }
            Text(label, style = ElementTheme.typography.fontBodySmMedium, color = if (selected) colors.textActionAccent else colors.textPrimary)
        }
    }
}
