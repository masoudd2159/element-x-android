/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.json.JSONObject
import org.junit.Test
import poopak.android.brandconfig.BrandHosts

class TaskManagementParametersTest : RobolectricTest() {
    private val config = requireNotNull(TaskManagementConfig.from(BrandHosts("matrix.example.test", "web.example.test", "services.example.test")))
    private val auth = TaskManagementAuth(config, "fake-jwt", null)

    @Test
    fun `dashboard retains the existing parameter contract`() {
        val parameters = JSONObject(taskManagementParameters(auth, TaskManagementContext.Dashboard, dark = false))
        assertThat(parameters.keys().asSequence().toSet())
            .containsExactly("ApiAddress", "roomId", "roomName", "powerLevel", "dark", "dashboard", "poopakJwtToken")
        assertThat(parameters.getString("ApiAddress")).isEqualTo("https://services.example.test/tms")
        assertThat(parameters.getString("roomId")).isEmpty()
        assertThat(parameters.getString("roomName")).isEmpty()
        assertThat(parameters.getInt("powerLevel")).isEqualTo(-1)
        assertThat(parameters.getBoolean("dashboard")).isTrue()
        assertThat(parameters.getBoolean("dark")).isFalse()
        assertThat(parameters.getString("poopakJwtToken")).isEqualTo("fake-jwt")
    }

    @Test
    fun `room parameters preserve identity display name and numeric power level`() {
        val room = TaskManagementContext.Room(RoomId("!board:example.test"), "گروه \"پروژه\"", 37L)
        val parameters = JSONObject(taskManagementParameters(auth, room, dark = true))
        assertThat(parameters.getString("ApiAddress")).isEqualTo("https://services.example.test/tms")
        assertThat(parameters.getString("roomId")).isEqualTo(room.id.value)
        assertThat(parameters.getString("roomName")).isEqualTo(room.name)
        assertThat(parameters.get("powerLevel")).isInstanceOf(Number::class.java)
        assertThat(parameters.getLong("powerLevel")).isEqualTo(37L)
        assertThat(parameters.getBoolean("dashboard")).isFalse()
        assertThat(parameters.getBoolean("dark")).isTrue()
        assertThat(parameters.getString("poopakJwtToken")).isEqualTo("fake-jwt")
    }
}
