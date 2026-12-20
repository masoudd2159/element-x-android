/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.excel.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Test
import poopak.android.brandconfig.BrandHosts

class ExcelConfigTest {
    private val hosts = BrandHosts("matrix.example.test", "web.example.test", "sheet.example.test")
    private val room = RoomId("!room/+?%:matrix.example.test")
    private val config = requireNotNull(ExcelConfig.from(hosts, room))

    @Test
    fun `the exact room and JWT are encoded as independent URL components`() {
        val jwt = "header.payload+/?&=.signature"
        val url = config.documentUrl(jwt).toHttpUrl()
        assertThat(url.scheme).isEqualTo("https")
        assertThat(url.host).isEqualTo(hosts.servicesHost)
        assertThat(url.pathSegments).containsExactly("sheet", room.value).inOrder()
        assertThat(url.queryParameter("t")).isEqualTo(jwt)
        assertThat(url.queryParameterNames).containsExactly("t")
        assertThat(config.isAuthenticatedDocument(url.toString(), jwt)).isTrue()
        assertThat(config.isAuthenticatedDocument(url.newBuilder().query(null).build().toString(), jwt)).isTrue()
        assertThat(config.isAuthenticatedDocument(url.toString(), "different")).isFalse()
    }

    @Test
    fun `the document and resources cannot target untrusted hosts or another room`() {
        assertThat(config.isDocument("https://sheet.example.test/sheet/!other:matrix.example.test")).isFalse()
        assertThat(config.isResource("https://sheet.example.test/sheet/assets/index.js")).isTrue()
        assertThat(config.isResource("https://sheet.example.test/sheet/../outside")).isFalse()
        assertThat(config.isResource("https://sheet.example.test.attacker.test/sheet/asset")).isFalse()
        assertThat(config.isResource("https://evil@sheet.example.test/sheet/asset")).isFalse()
        assertThat(config.isResource("http://sheet.example.test/sheet/asset")).isFalse()
        assertThat(config.isResource("https://web.example.test/sheet/asset")).isFalse()
        assertThat(config.isDownload("https://sheet.example.test/sheet/export.xlsx")).isTrue()
        assertThat(config.isDownload("https://sheet.example.test/sheet/export.xlsx?t=secret")).isFalse()
        assertThat(config.isDownload(config.documentUrl("token"))).isFalse()
    }

    @Test
    fun `invalid brand origins and malformed room IDs fail closed`() {
        for (host in listOf("https://example.test", "example.test:123", "example.test/extra", "evil@example.test", "example.test?t=1", "")) {
            assertThat(ExcelConfig.from(hosts.copy(servicesHost = host), room)).isNull()
            assertThat(ExcelConfig.from(hosts.copy(backendHost = host), room)).isNull()
        }
        assertThat(runCatching { ExcelConfig.from(hosts, RoomId("not-a-room")) }.getOrNull()).isNull()
    }

    @Test
    fun `export bytes must have a bounded ZIP file signature`() {
        assertThat(isSpreadsheet(byteArrayOf(0x50, 0x4B, 0x03, 0x04))).isTrue()
        assertThat(isSpreadsheet("not a workbook".toByteArray())).isFalse()
        assertThat(isSpreadsheet(ByteArray(MAX_EXPORT_BYTES + 1))).isFalse()
    }
}
