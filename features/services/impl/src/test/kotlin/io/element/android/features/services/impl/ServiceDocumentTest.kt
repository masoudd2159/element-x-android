/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.services.impl

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Test
import poopak.android.brandconfig.BrandHosts

class ServiceDocumentTest {
    private val hosts = BrandHosts("api.mypoopak.ir", "mypoopak.ir", "serv.mypoopak.ir")
    private val root = "https://serv.mypoopak.ir"
    private val welfare = ServicePolicy("$root/Welfare/foodAutomation".toHttpUrl(), hosts)
    private val forms = ServicePolicy("$root/Forms/start".toHttpUrl(), hosts)
    private val api = "https://welfareapi.mypoopak.ir"
    private val formsApi = "https://formsapi.mypoopak.ir/api/data"

    @Test
    fun `same origin redirects and resources are permitted but APIs cannot become documents`() {
        assertThat(welfare.isDocument("$root/Welfare/foodAutomation/dashboard")).isTrue()
        assertThat(welfare.isResource("$root/assets/js", "script")).isTrue()
        assertThat(welfare.isDocument(api)).isFalse()
        assertThat(forms.isDocument(formsApi)).isFalse()
        assertThat(welfare.isDocument("https://serv.mypoopak.ir.evil.example")).isFalse()
    }

    @Test
    fun `preflights and data requests are scoped to the deployed service`() {
        assertThat(welfare.isResource(api, null)).isTrue()
        assertThat(welfare.isResource(api, "empty")).isTrue()
        assertThat(forms.isResource(formsApi, "empty")).isTrue()
        assertThat(forms.isResource(api, "empty")).isFalse()
        assertThat(welfare.isResource(formsApi, null)).isFalse()
        val other = ServicePolicy("$root/Welfare/".toHttpUrl(), hosts.copy(servicesHost = "another.example"))
        assertThat(other.isResource(api, null)).isFalse()
        assertThat(ServicePolicy("https://example.org/Welfare".toHttpUrl(), hosts).isResource(api, null)).isFalse()
        assertThat(ServicePolicy("$root/WelfareOther".toHttpUrl(), hosts).isResource(api, null)).isFalse()
    }

    @Test
    fun `reject cross origin frames scripts insecure ports credentials and host lookalikes`() {
        for (destination in listOf("iframe", "frame", "document", "script")) {
            assertThat(welfare.isResource(api, destination)).isFalse()
        }
        for (url in listOf("http://welfareapi.mypoopak.ir", "$api:8443", "$api.evil.example", "https://user@serv.mypoopak.ir", "file:///data")) {
            assertThat(welfare.isDocument(url)).isFalse()
            assertThat(welfare.isResource(url, null)).isFalse()
        }
    }

    @Test
    fun `unfinished blank and unresponsive documents time out while a fresh retry can succeed`() = runTest {
        assertThat(ServiceLoad().timedOut { error("Unfinished") }).isTrue()
        val blank = ServiceLoad().apply { finished = true }
        assertThat(blank.timedOut { false }).isTrue()
        assertThat(blank.timedOut { awaitCancellation() }).isTrue()
        val retry = ServiceLoad().apply { finished = true }
        assertThat(retry.timedOut { true }).isFalse()
    }

    @Test
    fun `duplicate expiry or authentication failures do not cause immediate reload loops`() {
        val renewal = ServiceRenewal()
        assertThat(renewal.allow(100)).isTrue()
        assertThat(renewal.allow(100)).isFalse()
        assertThat(renewal.allow(300)).isFalse()
        assertThat(renewal.allow(60_100)).isTrue()
    }

    @Test
    fun `release marks worker lifetime closed once without affecting retry`() {
        val first = ServiceLifetime()
        assertThat(first.close()).isTrue()
        assertThat(first.closed).isTrue()
        assertThat(first.close()).isFalse()
        assertThat(ServiceLifetime().closed).isFalse()
    }
}
