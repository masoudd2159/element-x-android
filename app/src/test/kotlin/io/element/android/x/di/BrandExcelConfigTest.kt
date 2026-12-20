/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.x.di

import android.app.Application
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.x.BuildConfig
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Config(application = Application::class)
class BrandExcelConfigTest : RobolectricTest() {
    @Test
    fun `generated Excel configuration preserves brand availability and service host`() {
        val config = AppBindingContainer.providesBrandFeatureConfig(RuntimeEnvironment.getApplication())
        assertThat(config.hasExcel).isEqualTo(BuildConfig.BRAND_ID !in listOf("apMsc", "apHoopoe"))
        assertThat(AppBindingContainer.providesBrandHosts().servicesHost).isEqualTo(BuildConfig.SERVICES_HOST)
    }
}
