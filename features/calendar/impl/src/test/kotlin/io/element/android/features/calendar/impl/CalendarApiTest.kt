/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.androidutils.json.DefaultJsonProvider
import io.element.android.libraries.network.RetrofitFactory
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Test
import java.time.LocalDate

class CalendarApiTest {
    @Test
    fun wireContractAndEmbeddedMetadata() = runBlocking {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request.url.encodedPath)
            val payload = when (request.url.encodedPath) {
                "/tms/api/Account/PoopakLogin" -> {
                    assertThat(request.method).isEqualTo("POST")
                    assertThat(request.header("Authorization")).isNull()
                    val buffer = Buffer()
                    request.body!!.writeTo(buffer)
                    assertThat(buffer.readUtf8()).isEqualTo("""{"token":"fixture"}""")
                    """{"access_token":"test-only"}"""
                }
                "/tms/Calendar/api/Events/Dashboard" -> {
                    assertThat(request.method).isEqualTo("GET")
                    assertThat(request.header("Authorization")).isEqualTo("Bearer test-only")
                    assertThat(request.url.query).isEqualTo("from=2025-03-15&to=2025-03-21")
                    """{"isSuccess":true,"data":[{"date":"2025-03-21","events":[
                         {"id":"a","subject":"Event","type":1,"typeDetail":{"title":"Meeting","color":"#101010"}}
                       ]}],"log":null}"""
                }
                else -> error("Unexpected endpoint")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(payload.toResponseBody()).build()
        }.build()
        val api = RetrofitFactory({ client }, { DefaultJsonProvider() }).create("https://calendar.example.test/").create(CalendarApi::class.java)
        val repo = CalendarRepository("@a:example.test", api, {}) { "fixture" }
        val day = LocalDate.parse("2025-03-21")
        assertThat(repo.load(day.week(), false)[day]?.events?.single()?.type).isEqualTo("Meeting")
        assertThat(requests).hasSize(2)
    }
}
