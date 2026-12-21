/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.excel.impl

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.Config

class ExcelViewTest : RobolectricTest() {
    @Test
    fun `loading screen has a native title and back button`() = runAndroidComposeUiTest {
        val close = lambdaRecorder<Unit> {}
        setSafeContent { ExcelView(ExcelState(ExcelStatus.Loading) {}, onClose = close) }
        val context = requireNotNull(activity)
        onNodeWithText(context.getString(R.string.screen_excel_title)).assertExists()
        onNodeWithText(context.getString(CommonStrings.action_retry)).assertDoesNotExist()
        onNodeWithContentDescription(context.getString(CommonStrings.action_back)).performClick()
        close.assertions().isCalledOnce()
    }

    @Test
    fun `authentication error can be retried`() = runAndroidComposeUiTest {
        val retry = lambdaRecorder<Unit> {}
        setSafeContent { ExcelView(ExcelState(ExcelStatus.AuthenticationError, retry = retry), onClose = {}) }
        val context = requireNotNull(activity)
        onNodeWithText(context.getString(R.string.screen_excel_authentication_error)).assertExists()
        onNodeWithText(context.getString(CommonStrings.action_retry)).performClick()
        retry.assertions().isCalledOnce()
    }

    @Test
    @Config(qualifiers = "fa-ldrtl-night")
    fun `permission error uses the localized Persian title and message`() = runAndroidComposeUiTest {
        setSafeContent { ExcelView(ExcelState(ExcelStatus.AccessError) {}, onClose = {}) }
        onNodeWithText("اکسل").assertExists()
        onNodeWithText("شما به اکسل در این گفتگو دسترسی ندارید.").assertExists()
    }
}
