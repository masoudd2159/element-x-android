/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package poopak.android.brandconfig

data class BrandHosts(
    val backendHost: String,
    val webHost: String,
    val servicesHost: String,
    val serviceSsoHosts: Set<String> = emptySet(),
)
