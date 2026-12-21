/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.excel.impl

import poopak.android.auth.PoopakJwt

internal sealed interface ExcelStatus {
    data object Loading : ExcelStatus
    data object AccessError : ExcelStatus
    data object AuthenticationError : ExcelStatus
    data object NetworkError : ExcelStatus
    data object Unsupported : ExcelStatus
    class Document(val config: ExcelConfig, val token: PoopakJwt) : ExcelStatus
}

internal data class ExcelState(val status: ExcelStatus, val exportSession: Any? = null, val retry: () -> Unit)
