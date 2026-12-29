/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.utils

fun String.toPersianDigits() = buildString {
    for (char in this@toPersianDigits) {
        append(if (char in '0'..'9') '۰' + (char - '0') else char)
    }
}
