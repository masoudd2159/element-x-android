/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.Text
import androidx.compose.ui.semantics.Role as SemanticRole

@Composable
internal fun Modifier.calendarFocus(): Modifier {
    var focused by remember { mutableStateOf(false) }
    val ring = if (focused) Modifier.border(2.dp, ElementTheme.colors.borderFocused, RoundedCornerShape(6.dp)) else Modifier
    return onFocusChanged { focused = it.isFocused }.then(ring)
}

@Composable
internal fun Modifier.calendarClick(onClickLabel: String? = null, onClick: () -> Unit) = calendarFocus().clickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = null,
    role = SemanticRole.Button,
    onClickLabel = onClickLabel,
    onClick = onClick,
)

@Composable
internal fun Modifier.calendarSelect(
    selected: Boolean,
    enabled: Boolean = true,
    role: SemanticRole? = null,
    onClick: () -> Unit,
) = calendarFocus().selectable(
    selected = selected,
    enabled = enabled,
    role = role,
    interactionSource = remember { MutableInteractionSource() },
    indication = null,
    onClick = onClick,
)

@Composable
internal fun CalendarAction(text: String, onClick: () -> Unit) {
    Box(
        Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).calendarClick(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = ElementTheme.colors.textActionAccent, style = ElementTheme.typography.fontBodyLgMedium)
    }
}
