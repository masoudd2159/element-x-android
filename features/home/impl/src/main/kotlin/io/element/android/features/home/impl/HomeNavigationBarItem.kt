/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import io.element.android.compound.tokens.generated.CompoundIcons
import kotlinx.collections.immutable.persistentListOf
import poopak.android.brandconfig.BrandFeatureConfig

enum class HomeNavigationBarItem(
    internal val savedId: String,
    @StringRes
    val labelRes: Int,
) {
    Chats("chats", R.string.screen_home_tab_messages),
    Spaces("spaces", R.string.screen_home_tab_spaces),
    Services("services", R.string.screen_home_tab_services),
    Calendar("calendar", R.string.screen_home_tab_calendar),
    TaskManagement("task_management", R.string.screen_home_tab_task_management);

    @Composable
    fun icon(
        isSelected: Boolean,
    ): ImageVector {
        val resource = when (this) {
            Chats -> if (isSelected) R.drawable.ic_home_messages_filled else R.drawable.ic_home_messages_outline
            Services -> if (isSelected) R.drawable.ic_home_services_filled else R.drawable.ic_home_services_outline
            Calendar -> if (isSelected) R.drawable.ic_home_calendar_filled else R.drawable.ic_home_calendar_outline
            TaskManagement -> if (isSelected) R.drawable.ic_home_tasks_filled else R.drawable.ic_home_tasks_outline
            Spaces -> return if (isSelected) CompoundIcons.SpaceSolid() else CompoundIcons.Space()
        }
        return ImageVector.vectorResource(resource)
    }

    companion object {
        internal fun enabledItems(config: BrandFeatureConfig) = persistentListOf<HomeNavigationBarItem>().builder().apply {
            if (config.hasMessages) add(Chats)
            if (config.hasServices) add(Services)
            if (config.hasCalendar) add(Calendar)
            if (config.hasTaskManagement) add(TaskManagement)
            if (config.hasSpaces) add(Spaces)
        }.build()

        internal fun restore(savedId: String?, enabledItems: List<HomeNavigationBarItem>): HomeNavigationBarItem? {
            return enabledItems.firstOrNull { it.savedId == savedId } ?: enabledItems.firstOrNull()
        }
    }
}
