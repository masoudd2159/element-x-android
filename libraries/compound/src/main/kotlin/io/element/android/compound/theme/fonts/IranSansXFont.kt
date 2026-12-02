/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.compound.theme.fonts

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.element.android.compound.R

internal object IranSansXFont {
    val faces = listOf(
        AppFontFace(R.font.iran_sans_x_regular, FontWeight.W400),
        AppFontFace(R.font.iran_sans_x_bold, FontWeight.W700),
    )
    val family = FontFamily(faces.map { Font(it.resourceId, it.weight) })
}
