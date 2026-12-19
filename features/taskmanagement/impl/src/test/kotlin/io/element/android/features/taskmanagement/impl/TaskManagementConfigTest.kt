/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.impl

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import poopak.android.brandconfig.BrandHosts

class TaskManagementConfigTest {
    private val hosts = BrandHosts("matrix.example.test", "web.example.test", "services.example.test")
    private val config = requireNotNull(TaskManagementConfig.from(hosts))

    @Test
    fun `brand roles and secure document scope are preserved`() {
        assertThat(config.backend.toString()).isEqualTo("https://matrix.example.test/")
        assertThat(config.apiAddress).isEqualTo("https://services.example.test/tms")
        assertThat(config.documentUrl()).startsWith("https://web.example.test/tmsui/index.html?cachebuster=")
        assertThat(config.isDocument(config.documentUrl())).isTrue()
        assertThat(config.isDocument("https://web.example.test/other")).isFalse()
        assertThat(config.isDocument("https://services.example.test/tmsui/index.html")).isFalse()
        assertThat(config.isDocument("https://web.example.test.evil.test/tmsui/index.html")).isFalse()
    }

    @Test
    fun `credentials and resources require trusted HTTPS origins`() {
        assertThat(config.ownsHomeserver("https://matrix.example.test")).isTrue()
        assertThat(config.ownsHomeserver("http://matrix.example.test")).isFalse()
        assertThat(config.ownsHomeserver("https://matrix.example.test.evil.test")).isFalse()
        assertThat(config.ownsHomeserver("https://user@matrix.example.test")).isFalse()
        assertThat(config.isResource("https://web.example.test/tmsui/assets/main.js")).isTrue()
        assertThat(config.isResource("https://services.example.test/tms/api/Tasks/Summary")).isTrue()
        assertThat(config.isResource("http://services.example.test/tms/api/Tasks/Summary")).isFalse()
        assertThat(config.isResource("https://services.example.test:8443/tms")).isFalse()
        assertThat(config.isResource("https://matrix.example.test/tms")).isFalse()
    }

    @Test
    fun `startup recovery only matches observed dashboard data on the configured service origin`() {
        assertThat(config.isDashboardDataRequest("https://services.example.test/tms/api/Tasks/Summary?assigned=1")).isTrue()
        assertThat(config.isDashboardDataRequest("https://services.example.test/tms/api/Tasks/GetAllMyTasks")).isTrue()
        assertThat(config.isDashboardDataRequest("https://services.example.test/tms/api/Board/MyAttendedBoards")).isTrue()
        assertThat(config.isDashboardDataRequest("https://services.example.test/tms/api/Account/PoopakLogin")).isFalse()
        assertThat(config.isDashboardDataRequest("https://web.example.test/tms/api/Tasks/Summary")).isFalse()
    }

    @Test
    fun `invalid brand host values fail closed`() {
        assertThat(TaskManagementConfig.from(hosts.copy(backendHost = "user@matrix.example.test"))).isNull()
        assertThat(TaskManagementConfig.from(hosts.copy(webHost = "web.example.test/other"))).isNull()
        assertThat(TaskManagementConfig.from(hosts.copy(servicesHost = "services.example.test:8443"))).isNull()
    }
}
