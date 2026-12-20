/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.x.di

import android.content.Context
import com.google.common.truth.Truth.assertThat
import io.element.android.x.R
import io.mockk.every
import io.mockk.mockk
import org.junit.Test

class BrandFeatureConfigTest {
    @Test
    fun `each generated resource independently controls its feature`() {
        val flags = listOf(
            R.bool.brand_has_messages,
            R.bool.brand_has_services,
            R.bool.brand_has_calendar,
            R.bool.brand_has_task_management,
            R.bool.brand_has_excel,
            R.bool.brand_has_spaces,
            R.bool.brand_has_start_chat,
        )
        val defaults = listOf(true, true, true, true, true, false, true)
        for (flippedFlag in flags.indices) {
            val expected = defaults.mapIndexed { index, enabled -> if (index == flippedFlag) !enabled else enabled }
            val context = mockk<Context> {
                every { resources } returns mockk {
                    flags.zip(expected).forEach { (resource, enabled) ->
                        every { getBoolean(resource) } returns enabled
                    }
                }
            }
            val config = AppBindingContainer.providesBrandFeatureConfig(context)
            assertThat(
                listOf(
                    config.hasMessages,
                    config.hasServices,
                    config.hasCalendar,
                    config.hasTaskManagement,
                    config.hasExcel,
                    config.hasSpaces,
                    config.hasStartChat,
                )
            ).containsExactlyElementsIn(expected).inOrder()
        }
    }
}
