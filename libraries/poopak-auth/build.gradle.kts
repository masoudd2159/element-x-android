/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

import extension.setupDependencyInjection
import extension.testCommonDependencies

plugins {
    id("io.element.android-library")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "poopak.android.auth"
}

setupDependencyInjection(generateNodeFactories = false)

dependencies {
    implementation(projects.libraries.network)
    api(projects.libraries.sessionStorage.api)
    api(platform(libs.network.okhttp.bom))
    api(libs.network.okhttp)
    implementation(platform(libs.network.retrofit.bom))
    implementation(libs.network.retrofit)
    implementation(libs.serialization.json)
    testCommonDependencies(libs)
}
