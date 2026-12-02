/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.compound.theme.fonts

import androidx.annotation.FontRes
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.element.android.appconfig.AppFont
import io.element.android.appconfig.CustomAppConfig

internal fun resolveAppFont(appFont: AppFont = CustomAppConfig.Appearance.FONT): FontFamily = when (appFont) {
    AppFont.YEKAN_BAKH -> YekanBakhFont.family
    AppFont.IRAN_SANS_X -> IranSansXFont.family
}

data class AppFontFace(@FontRes val resourceId: Int, val weight: FontWeight)

/** The same font resources and weights used by Compound's Compose typography. */
fun AppFont.fontFaces(): List<AppFontFace> = when (this) {
    AppFont.YEKAN_BAKH -> YekanBakhFont.faces
    AppFont.IRAN_SANS_X -> IranSansXFont.faces
}
