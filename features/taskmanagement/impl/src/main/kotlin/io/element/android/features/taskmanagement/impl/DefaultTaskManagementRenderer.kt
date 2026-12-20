/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.element.android.features.taskmanagement.api.TaskManagementMode
import io.element.android.features.taskmanagement.api.TaskManagementRenderer
import io.element.android.libraries.di.SessionScope
import timber.log.Timber

@Inject
@ContributesBinding(SessionScope::class)
class DefaultTaskManagementRenderer(private val presenter: TaskManagementPresenter) : TaskManagementRenderer {
    @Composable
    override fun Render(mode: TaskManagementMode, onClose: () -> Unit, modifier: Modifier) {
        key(mode) {
            LaunchedEffect(Unit) {
                Timber.d(if (mode == TaskManagementMode.Dashboard) "TaskManagement: tab selected" else "TaskManagement: room board opened")
            }
            val state = presenter.present(mode)
            when (mode) {
                TaskManagementMode.Dashboard -> TaskManagementView(state, onClose, modifier)
                is TaskManagementMode.Room -> RoomTaskManagementView(state, onClose, modifier)
            }
        }
    }
}
