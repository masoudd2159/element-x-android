import extension.setupDependencyInjection
import extension.testCommonDependencies

/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

plugins {
    id("io.element.android-compose-library")
    alias(libs.plugins.kotlin.serialization)
}

android {
    buildFeatures.buildConfig = true
    testOptions.unitTests.isIncludeAndroidResources = true
    namespace = "io.element.android.features.calendar.impl"
}

setupDependencyInjection(generateNodeFactories = false)

dependencies {
    api(projects.features.calendar.api)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.usersearch.api)
    implementation(projects.libraries.network)
    implementation(projects.libraries.poopakBrandconfig)
    implementation(projects.libraries.poopakAuth)
    implementation(projects.libraries.sessionStorage.api)
    implementation(libs.serialization.json)
    implementation(platform(libs.network.okhttp.bom))
    implementation(libs.network.okhttp)
    implementation(platform(libs.network.retrofit.bom))
    implementation(libs.network.retrofit)

    testCommonDependencies(libs, true)
    testImplementation(libs.network.mockwebserver)
    testImplementation(projects.features.calendar.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.sessionStorage.test)
}
