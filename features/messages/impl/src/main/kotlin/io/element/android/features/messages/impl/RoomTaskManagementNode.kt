/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.taskmanagement.api.TaskManagementMode
import io.element.android.features.taskmanagement.api.TaskManagementRenderer
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.room.JoinedRoom
import poopak.android.brandconfig.BrandFeatureConfig

@ContributesNode(RoomScope::class)
@AssistedInject
class RoomTaskManagementNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val room: JoinedRoom,
    private val brandFeatureConfig: BrandFeatureConfig,
    private val renderer: Lazy<TaskManagementRenderer>,
) : Node(buildContext, plugins = plugins) {
    fun interface Callback : Plugin {
        fun closeTaskManagement()
    }

    private val callback: Callback = callback()

    @Composable
    override fun View(modifier: Modifier) {
        BackHandler(onBack = callback::closeTaskManagement)
        if (brandFeatureConfig.hasTaskManagement) {
            renderer.value.Render(
                mode = TaskManagementMode.Room(room),
                onClose = callback::closeTaskManagement,
                modifier = modifier,
            )
        } else {
            // A restored destination may belong to a brand where this feature is disabled.
            LaunchedEffect(Unit) { callback.closeTaskManagement() }
        }
    }
}
