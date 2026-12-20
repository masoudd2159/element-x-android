/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.api

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

fun interface TaskManagementRenderer {
    @Composable
    fun Render(mode: TaskManagementMode, onClose: () -> Unit, modifier: Modifier)
}
