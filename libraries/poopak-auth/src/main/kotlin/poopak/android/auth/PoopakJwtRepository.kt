/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package poopak.android.auth

import android.util.Base64
import dev.zacsweers.metro.Inject
import io.element.android.libraries.network.RetrofitFactory
import io.element.android.libraries.network.interceptors.DynamicHttpLoggingInterceptor
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.json.JSONObject
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Headers

@Inject
class PoopakJwtRepository(
    private val retrofitFactory: RetrofitFactory,
    okHttpClient: OkHttpClient,
) {
    // Keep the shared TLS, user-agent and connection configuration. The JWT response and bearer header are sensitive.
    private val client = okHttpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .cache(null)
        .apply { interceptors().removeAll { it is DynamicHttpLoggingInterceptor } }
        .build()

    fun <T : Any> createApi(backend: HttpUrl, type: Class<T>): T {
        require(httpsRoot(backend.toString()) == backend)
        return retrofitFactory.create(backend.toString(), client).create(type)
    }

    suspend fun authenticate(backend: HttpUrl, matrixToken: String): PoopakJwt {
        require(httpsRoot(backend.toString()) == backend && matrixToken.isNotBlank())
        val api = createApi(backend, PoopakJwtApi::class.java)
        val token = api.jwt("Bearer $matrixToken").token?.takeIf(String::isNotBlank)
            ?: error("Missing JWT")
        val expiry = jwtExpiryMillis(token)
        require(expiry == null || expiry > System.currentTimeMillis())
        return PoopakJwt(token, expiry)
    }
}

internal interface PoopakJwtApi {
    @Headers("Cache-Control: no-store")
    @GET("_matrix/client/r0/account/get_jwt")
    suspend fun jwt(@Header("Authorization") authorization: String): JwtResponse
}

@Serializable
internal class JwtResponse(val token: String? = null)

// Identity is significant: a renewed JWT must always create a new document and browsing context.
class PoopakJwt(
    val jwt: String,
    val expiresAtMillis: Long?,
)

// The backend is the token issuer. The claim is used only for scheduling renewal, never to establish trust.
private fun jwtExpiryMillis(jwt: String): Long? {
    val parts = jwt.split('.')
    val segmentPattern = Regex("[A-Za-z0-9_-]+")
    require(parts.size == 3 && parts.all(segmentPattern::matches))
    val flags = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
    JSONObject(String(Base64.decode(parts[0], flags), Charsets.UTF_8))
    require(Base64.decode(parts[2], flags).isNotEmpty())
    val payload = JSONObject(String(Base64.decode(parts[1], flags), Charsets.UTF_8))
    if (!payload.has("exp")) return null
    val seconds = (payload.get("exp") as? Number)?.toDouble() ?: error("Invalid JWT expiry")
    require(seconds.isFinite() && seconds > 0 && seconds < Long.MAX_VALUE / 1000.0)
    return (seconds * 1000).toLong()
}
