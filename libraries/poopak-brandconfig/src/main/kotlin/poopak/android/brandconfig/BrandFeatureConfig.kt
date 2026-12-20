/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package poopak.android.brandconfig

data class BrandFeatureConfig(
    val hasMessages: Boolean,
    val hasServices: Boolean,
    val hasCalendar: Boolean,
    val hasTaskManagement: Boolean,
    val hasExcel: Boolean,
    val hasSpaces: Boolean,
    val hasStartChat: Boolean,
)
