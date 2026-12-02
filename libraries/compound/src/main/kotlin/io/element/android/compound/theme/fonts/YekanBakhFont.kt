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

internal object YekanBakhFont {
    val faces = listOf(
        AppFontFace(R.font.yekan_bakh_regular, FontWeight.W400),
        AppFontFace(R.font.yekan_bakh_medium, FontWeight.W500),
        AppFontFace(R.font.yekan_bakh_semi_bold, FontWeight.W600),
        AppFontFace(R.font.yekan_bakh_bold, FontWeight.W700),
    )
    val family = FontFamily(faces.map { Font(it.resourceId, it.weight) })
}
