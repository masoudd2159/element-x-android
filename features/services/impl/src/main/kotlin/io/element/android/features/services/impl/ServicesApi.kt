/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.services.impl

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path

internal const val SERVICE_PATH = "_matrix/client/r0/service/"

internal interface ServicesApi {
    @GET("${SERVICE_PATH}poopak_app_list_v2?device=android")
    suspend fun categories(@Header("Authorization") bearer: String): List<Category>

    @GET("${SERVICE_PATH}poopak_banner_list?device=android")
    suspend fun banners(@Header("Authorization") bearer: String): JsonArray

    @POST("${SERVICE_PATH}poopak_app_pin/{appId}")
    suspend fun pin(@Header("Authorization") bearer: String, @Path("appId") appId: Int)

    @DELETE("${SERVICE_PATH}poopak_app_pin/{appId}")
    suspend fun unpin(@Header("Authorization") bearer: String, @Path("appId") appId: Int)
}

@Serializable
internal data class Category(
    @SerialName("category_id") val id: Int,
    @SerialName("category_title") val title: String,
    @SerialName("category_priority") val priority: Int = 0,
    @SerialName("category_theme") val theme: ServiceTheme? = null,
    @SerialName("apps_list") val apps: List<ServiceApp>? = null,
)

@Serializable
internal class ServiceTheme(
    @SerialName("background_color") val background: String? = null,
    @SerialName("badge_background") val badge: String? = null,
    @SerialName("border_color") val border: String? = null,
    @SerialName("tint_color") val tint: String? = null,
)

@Serializable
internal class Support(val name: String, val type: String, val value: String, val description: String? = null)

internal interface ServiceLink {
    val url: String?
    val title: String?
    val inAppLink: Int
    val openInPoopak: Int
    val needPoopakToken: Int
}

@Serializable
internal data class ServiceApp(
    val id: Int,
    override val title: String? = null,
    override val url: String? = null,
    @SerialName("in_app_link") override val inAppLink: Int,
    @SerialName("open_in_poopak") override val openInPoopak: Int,
    @SerialName("need_poopak_token") override val needPoopakToken: Int,
    @SerialName("icon_v2") val icon: String? = null,
    @SerialName("is_pinned") val pinned: Boolean = false,
    @SerialName("pinned_time") val pinnedTime: Long = 0,
    @SerialName("app_theme") val theme: ServiceTheme? = null,
    @SerialName("badge_title") val badge: String? = null,
    val help: String? = null,
    val support: List<Support>? = null,
) : ServiceLink

@Serializable
internal class Banner(
    val id: Int,
    @SerialName("name") override val title: String? = null,
    override val url: String? = null,
    @SerialName("in_app_link") override val inAppLink: Int,
    @SerialName("open_in_poopak") override val openInPoopak: Int,
    @SerialName("need_poopak_token") override val needPoopakToken: Int,
    @SerialName("icon_v2") val icon: String? = null,
    val theme: BannerTheme? = null,
) : ServiceLink

@Serializable
internal class BannerTheme(
    @SerialName("background_color") val background: JsonElement? = null,
    @SerialName("badge_background") val badge: JsonElement? = null,
    @SerialName("badge_title") val badgeTitle: JsonElement? = null,
    @SerialName("border_color") val border: JsonElement? = null,
    @SerialName("tint_color") val tint: String? = null,
)
