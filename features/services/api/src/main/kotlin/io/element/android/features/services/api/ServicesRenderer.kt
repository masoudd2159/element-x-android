/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.services.api

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.node.Node
import io.element.android.libraries.matrix.api.permalink.PermalinkData

fun interface ServicesRenderer {
    @Composable
    fun Render(modifier: Modifier, onMatrixLink: (PermalinkData) -> Unit, onHome: () -> Unit)

    fun interface Factory {
        fun create(parent: Node): ServicesRenderer
    }
}
