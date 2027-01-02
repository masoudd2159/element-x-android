/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.FloatingActionButton
import io.element.android.libraries.designsystem.theme.components.HorizontalFloatingToolbar
import io.element.android.libraries.designsystem.theme.components.HorizontalFloatingToolbarItem
import io.element.android.libraries.designsystem.theme.components.HorizontalFloatingToolbarSeparator
import io.element.android.libraries.designsystem.theme.components.Icon
import kotlinx.collections.immutable.ImmutableList

@Composable
internal fun HomeBottomBar(
    enabledItems: ImmutableList<HomeNavigationBarItem>,
    currentHomeNavigationBarItem: HomeNavigationBarItem?,
    totalUnreadCount: Long,
    onItemClick: (HomeNavigationBarItem) -> Unit,
    onStartChatClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val startChatFab: (@Composable () -> Unit)? = onStartChatClick?.let { onClick ->
        @Composable {
            FloatingActionButton(onClick = onClick) {
                Icon(
                    imageVector = CompoundIcons.Plus(),
                    contentDescription = stringResource(
                        if (currentHomeNavigationBarItem == HomeNavigationBarItem.Calendar) {
                            R.string.screen_home_create_event
                        } else {
                            R.string.screen_home_start_chat
                        },
                    ),
                )
            }
        }
    }

    BoxWithConstraints(modifier.padding(horizontal = 4.dp).zIndex(1f)) {
        if (enabledItems.isEmpty()) {
            startChatFab?.invoke()
            return@BoxWithConstraints
        }
        // Material uses a 56dp expanded FAB with an 8dp gap.
        val fabWidthWithGap = if (startChatFab == null) 0.dp else 64.dp
        val regularToolbarWidth = 56.dp * enabledItems.size + 16.dp * (enabledItems.size - 1) + 24.dp
        val compactToolbarWidth = 48.dp * enabledItems.size + 8.dp
        val compact = maxWidth < regularToolbarWidth + fabWidthWithGap
        val stackFab = startChatFab != null && maxWidth < compactToolbarWidth + fabWidthWithGap
        val scrollTabs = maxWidth < compactToolbarWidth

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (stackFab) startChatFab?.invoke()
            HorizontalFloatingToolbar(
                floatingActionButton = startChatFab.takeUnless { stackFab },
                contentPadding = PaddingValues(vertical = 8.dp, horizontal = if (compact) 4.dp else 12.dp),
            ) {
                Row(modifier = if (scrollTabs) Modifier.horizontalScroll(rememberScrollState()) else Modifier) {
                    enabledItems.forEachIndexed { index, item ->
                        if (!compact && index > 0) HorizontalFloatingToolbarSeparator()
                        val isSelected = currentHomeNavigationBarItem == item
                        HorizontalFloatingToolbarItem(
                            icon = item.icon(isSelected),
                            tooltipLabel = stringResource(item.labelRes),
                            isSelected = isSelected,
                            onClick = { onItemClick(item) },
                            counter = totalUnreadCount
                                .takeIf { item == HomeNavigationBarItem.Chats && it > 0 }
                                ?.coerceAtMost(Int.MAX_VALUE.toLong())
                                ?.toInt(),
                            minimumItemWidth = if (compact) 48.dp else 56.dp,
                        )
                    }
                }
            }
        }
    }
}
