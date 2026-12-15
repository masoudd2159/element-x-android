/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package poopak.android.brandconfig

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import io.element.android.libraries.di.annotations.ApplicationContext

data class BrandFeatureConfig(
    val hasMessages: Boolean,
    val hasServices: Boolean,
    val hasCalendar: Boolean,
    val hasTaskManagement: Boolean,
    val hasSpaces: Boolean,
    val hasStartChat: Boolean,
)

@ContributesTo(AppScope::class)
interface BrandFeatureBindings {
    @Provides
    fun providesBrandFeatureConfig(@ApplicationContext context: Context): BrandFeatureConfig {
        val resources = context.resources
        return BrandFeatureConfig(
            hasMessages = resources.getBoolean(R.bool.brand_has_messages),
            hasServices = resources.getBoolean(R.bool.brand_has_services),
            hasCalendar = resources.getBoolean(R.bool.brand_has_calendar),
            hasTaskManagement = resources.getBoolean(R.bool.brand_has_task_management),
            hasSpaces = resources.getBoolean(R.bool.brand_has_spaces),
            hasStartChat = resources.getBoolean(R.bool.brand_has_start_chat),
        )
    }
}
