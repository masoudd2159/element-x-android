/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.utils

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PersianDigitsTest {
    @Test
    fun counterAndTimeStringsPreservePunctuationAndExistingDigits() {
        assertThat("99+".toPersianDigits()).isEqualTo("۹۹+")
        assertThat("۰۸:20".toPersianDigits()).isEqualTo("۰۸:۲۰")
        assertThat("0123456789".toPersianDigits()).isEqualTo("۰۱۲۳۴۵۶۷۸۹")
    }
}
