/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package poopak.android.auth

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.network.RetrofitFactory
import io.element.android.libraries.network.interceptors.DynamicHttpLoggingInterceptor
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Test
import retrofit2.Retrofit
import java.util.Base64

class PoopakJwtRepositoryTest : RobolectricTest() {
    private val backend = "https://matrix.example.test/".toHttpUrl()
    private val api = mockk<PoopakJwtApi>()
    private val callFactory = slot<Call.Factory>()
    private val retrofit = mockk<Retrofit> {
        every { create(PoopakJwtApi::class.java) } returns api
    }
    private val factory = mockk<RetrofitFactory> {
        every { create(backend.toString(), capture(callFactory)) } returns retrofit
    }
    private val repository = PoopakJwtRepository(
        factory,
        OkHttpClient.Builder().addInterceptor(mockk<DynamicHttpLoggingInterceptor>()).build(),
    )

    @Test
    fun `exchange uses configured bearer and removes redirects logging and cache`() = runTest {
        val token = jwt(System.currentTimeMillis() / 1000 + 300)
        coEvery { api.jwt("Bearer matrix-token") } returns JwtResponse(token)
        val response = repository.authenticate(backend, "matrix-token")
        assertThat(response.jwt).isEqualTo(token)
        assertThat(response.expiresAtMillis).isNotNull()
        val client = callFactory.captured as OkHttpClient
        assertThat(client.followRedirects).isFalse()
        assertThat(client.followSslRedirects).isFalse()
        assertThat(client.cache).isNull()
        assertThat(client.interceptors.filterIsInstance<DynamicHttpLoggingInterceptor>()).isEmpty()
        coVerify(exactly = 1) { api.jwt("Bearer matrix-token") }
    }

    @Test
    fun `missing invalid and expired tokens are rejected`() = runTest {
        for (token in listOf(null, "", "not-a-jwt", jwt(1))) {
            coEvery { api.jwt(any()) } returns JwtResponse(token)
            assertThat(runCatching { repository.authenticate(backend, "matrix-token") }.isFailure).isTrue()
        }
    }

    @Test
    fun `insecure backend cannot receive Matrix credentials`() = runTest {
        assertThat(runCatching { repository.authenticate("http://matrix.example.test/".toHttpUrl(), "matrix-token") }.isFailure).isTrue()
        coVerify(exactly = 0) { api.jwt(any()) }
    }

    private fun jwt(expiry: Long): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString("""{"alg":"HS256"}""".toByteArray())
        val payload = encoder.encodeToString("""{"exp":$expiry}""".toByteArray())
        return "$header.$payload.c2ln"
    }
}
