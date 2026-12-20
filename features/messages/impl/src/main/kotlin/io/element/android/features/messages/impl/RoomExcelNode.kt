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
import io.element.android.features.excel.api.ExcelRenderer
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.room.JoinedRoom
import poopak.android.brandconfig.BrandFeatureConfig

@ContributesNode(RoomScope::class)
@AssistedInject
class RoomExcelNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val room: JoinedRoom,
    private val brandFeatureConfig: BrandFeatureConfig,
    private val renderer: Lazy<ExcelRenderer>,
) : Node(buildContext, plugins = plugins) {
    fun interface Callback : Plugin {
        fun closeExcel()
    }

    private val callback: Callback = callback()

    @Composable
    override fun View(modifier: Modifier) {
        BackHandler(onBack = callback::closeExcel)
        if (brandFeatureConfig.hasExcel) {
            renderer.value.Render(
                room = room,
                onClose = callback::closeExcel,
                modifier = modifier,
            )
        } else {
            // A restored destination may belong to a brand where this feature is disabled.
            LaunchedEffect(Unit) { callback.closeExcel() }
        }
    }
}
