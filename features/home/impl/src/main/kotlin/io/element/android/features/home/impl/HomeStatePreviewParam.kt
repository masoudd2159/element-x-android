/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.home.impl.roomlist.RoomListStatePreviewParam
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.roomlist.aRoomsContentState
import io.element.android.features.home.impl.roomlist.anEmptyContentState
import io.element.android.features.home.impl.roomlist.generateRoomListRoomSummaryList
import io.element.android.features.home.impl.spaces.HomeSpacesState
import io.element.android.features.home.impl.spaces.aHomeSpacesState
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.toImmutableList
import poopak.android.brandconfig.BrandFeatureConfig

internal val defaultHomeBrandFeatures = BrandFeatureConfig(
    hasMessages = true,
    hasServices = true,
    hasCalendar = true,
    hasTaskManagement = true,
    hasExcel = true,
    hasSpaces = false,
    hasStartChat = true,
)

open class HomeStatePreviewParam : PreviewParameterProvider<HomeState> {
    override val values: Sequence<HomeState>
        get() = sequenceOf(
            aHomeState(),
            aHomeState(hasNetworkConnection = false),
            aHomeState(snackbarMessage = SnackbarMessage(CommonStrings.common_verification_complete)),
            aHomeState(
                roomListState = aRoomListState(
                    // Add more rooms to see the blur effect under the NavigationBar
                    contentState = aRoomsContentState(
                        summaries = generateRoomListRoomSummaryList(),
                    )
                ),
            ),
            aHomeState(
                currentHomeNavigationBarItem = HomeNavigationBarItem.Spaces,
            ),
        ) + RoomListStatePreviewParam().values.map {
            aHomeState(roomListState = it)
        } + aHomeState(
            currentHomeNavigationBarItem = HomeNavigationBarItem.Spaces,
            homeSpacesState = aHomeSpacesState(
                spaceRooms = emptyList(),
            ),
        ) + aHomeState(
            showMultiAccountAnnouncement = true,
        ) + sequenceOf(
            aHomeState(totalUnreadCount = 5L, currentHomeNavigationBarItem = HomeNavigationBarItem.Services),
            aHomeState(currentHomeNavigationBarItem = HomeNavigationBarItem.Calendar),
            aHomeState(currentHomeNavigationBarItem = HomeNavigationBarItem.TaskManagement),
            aHomeState(
                brandFeatures = defaultHomeBrandFeatures.copy(hasServices = false, hasStartChat = false),
                roomListState = aRoomListState(contentState = anEmptyContentState()),
            ),
        )
}

internal fun aHomeState(
    matrixUser: MatrixUser = MatrixUser(userId = UserId("@id:domain"), displayName = "User#1"),
    currentUserAndNeighbors: List<MatrixUser> = listOf(matrixUser),
    showAvatarIndicator: Boolean = false,
    hasNetworkConnection: Boolean = true,
    snackbarMessage: SnackbarMessage? = null,
    currentHomeNavigationBarItem: HomeNavigationBarItem? = HomeNavigationBarItem.Chats,
    roomListState: RoomListState = aRoomListState(),
    homeSpacesState: HomeSpacesState = aHomeSpacesState(),
    canReportBug: Boolean = true,
    showMultiAccountAnnouncement: Boolean = false,
    totalUnreadCount: Long = 0L,
    brandFeatures: BrandFeatureConfig = defaultHomeBrandFeatures.copy(hasSpaces = currentHomeNavigationBarItem == HomeNavigationBarItem.Spaces),
    eventSink: (HomeEvent) -> Unit = {}
) = HomeState(
    currentUserAndNeighbors = currentUserAndNeighbors.toImmutableList(),
    showAvatarIndicator = showAvatarIndicator,
    hasNetworkConnection = hasNetworkConnection,
    snackbarMessage = snackbarMessage,
    canReportBug = canReportBug,
    showMultiAccountAnnouncement = showMultiAccountAnnouncement,
    currentHomeNavigationBarItem = currentHomeNavigationBarItem,
    enabledNavigationItems = HomeNavigationBarItem.enabledItems(brandFeatures),
    showStartChat = brandFeatures.hasStartChat,
    roomListState = roomListState.takeIf { brandFeatures.hasMessages },
    homeSpacesState = homeSpacesState.takeIf { brandFeatures.hasSpaces },
    totalUnreadCount = totalUnreadCount,
    eventSink = eventSink,
)
