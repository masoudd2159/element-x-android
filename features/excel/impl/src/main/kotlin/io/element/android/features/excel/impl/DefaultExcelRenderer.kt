/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.excel.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.element.android.features.excel.api.ExcelRenderer
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.room.JoinedRoom

@Inject
@ContributesBinding(SessionScope::class)
class DefaultExcelRenderer(private val presenter: ExcelPresenter) : ExcelRenderer {
    @Composable
    override fun Render(room: JoinedRoom, onClose: () -> Unit, modifier: Modifier) {
        key(room) {
            ExcelView(presenter.present(room), onClose, modifier)
        }
    }
}
