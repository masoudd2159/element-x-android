/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.services.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import kotlinx.coroutines.test.runTest
import org.junit.Test
import poopak.android.auth.PoopakJwt
import poopak.android.brandconfig.BrandHosts

class ServiceLaunchTest {
    private val hosts = BrandHosts("backend.example", "web.example", "serv.mypoopak.ir")
    private val app = ServiceApp(1, url = "https://serv.mypoopak.ir/app", inAppLink = 0, openInPoopak = 1, needPoopakToken = 1)
    private val parser = FakePermalinkParser()

    @Test
    fun `authenticated catalogue launch preserves literal suffix and expiry`() = runTest {
        val page = prepareService(hosts, parser, app) { PoopakJwt("a.b.c", 123L) } as Destination.Web
        assertThat(page.embedded).isTrue()
        assertThat(page.url).isEqualTo("https://serv.mypoopak.ir/app/a.b.c")
        assertThat(page.expires).isEqualTo(123L)
    }

    @Test
    fun `only an authenticated main frame 401 should renew the page`() = runTest {
        val page = prepareService(hosts, parser, app) { PoopakJwt("a.b.c", null) } as Destination.Web
        assertThat(page.shouldRenew(mainFrame = false, status = 401)).isFalse()
        assertThat(page.shouldRenew(mainFrame = true, status = 401)).isTrue()
        assertThat(page.shouldRenew(mainFrame = true, status = 403)).isFalse()
    }

    @Test
    fun `tokenless launches preserve browser selection without exchange`() = runTest {
        for (embedded in 0..1) {
            val link = app.copy(openInPoopak = embedded, needPoopakToken = 0, url = "https://example.org/path?q=1")
            val page = prepareService(hosts, parser, link) { error("Unexpected exchange") } as Destination.Web
            assertThat(page.embedded).isEqualTo(embedded == 1)
            assertThat(page.url).isEqualTo(link.url)
            assertThat(page.expires).isNull()
            assertThat(page.shouldRenew(mainFrame = true, status = 401)).isFalse()
        }
    }

    @Test
    fun `Matrix links take precedence over web flags`() = runTest {
        val user = PermalinkData.UserLink(UserId("@alice:example.org"))
        val result = prepareService(hosts, FakePermalinkParser {
            assertThat(it).isEqualTo("https://matrix.to/#/@alice:example.org")
            user
        }, app.copy(inAppLink = 1, url = "element:///user/@alice:example.org")) { error("Unexpected exchange") }
        assertThat((result as Destination.Matrix).data).isEqualTo(user)
    }

    @Test
    fun `resource approval never grants JWT trust`() = runTest {
        for (url in listOf("https://welfareapi.mypoopak.ir/", "http://serv.mypoopak.ir", "https://serv.mypoopak.ir/?q=1")) {
            val result = runCatching { prepareService(hosts, parser, app.copy(url = url)) { error("Unexpected exchange") } }
            assertThat(result.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun `failed exchange can be retried with a fresh document`() = runTest {
        val result = runCatching { prepareService(hosts, parser, app) { error("Unauthorised") } }
        assertThat(result.isFailure).isTrue()
        val first = prepareService(hosts, parser, app) { PoopakJwt("a.b.c", 123L) }
        val retry = prepareService(hosts, parser, app) { PoopakJwt("a.b.c", 123L) }
        assertThat(retry).isNotSameInstanceAs(first)
    }
}
