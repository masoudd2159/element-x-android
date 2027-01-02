/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FabPosition
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.home.impl.components.HomeTopBar
import io.element.android.features.home.impl.components.MultiAccountAnnouncementBottomSheet
import io.element.android.features.home.impl.components.RoomListContentView
import io.element.android.features.home.impl.components.RoomListMenuAction
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.roomlist.RoomListContextMenu
import io.element.android.features.home.impl.roomlist.RoomListDeclineInviteMenu
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.home.impl.search.GlobalSearchEvent
import io.element.android.features.home.impl.search.GlobalSearchView
import io.element.android.features.home.impl.search.RoomListSearchView
import io.element.android.features.home.impl.spacefilters.SpaceFiltersEvent
import io.element.android.features.home.impl.spacefilters.SpaceFiltersState
import io.element.android.features.home.impl.spacefilters.SpaceFiltersView
import io.element.android.features.home.impl.spaces.HomeSpacesView
import io.element.android.libraries.androidutils.throttler.FirstThrottler
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.utils.lazyColumnContentPadding
import io.element.android.libraries.designsystem.utils.scaffoldScrollableContentInsets
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.MessageTextSize
import kotlinx.coroutines.launch

@Composable
fun HomeView(
    homeState: HomeState,
    onRoomClick: (RoomId, EventId?) -> Unit,
    onSettingsClick: () -> Unit,
    onAddAccountClick: () -> Unit,
    onSwitchToAccount: (SessionId) -> Unit,
    onSetUpRecoveryClick: () -> Unit,
    onConfirmRecoveryKeyClick: () -> Unit,
    onStartChatClick: () -> Unit,
    onCreateSpaceClick: () -> Unit,
    onRoomSettingsClick: (roomId: RoomId) -> Unit,
    onMenuActionClick: (RoomListMenuAction) -> Unit,
    onReportRoomClick: (roomId: RoomId) -> Unit,
    onDeclineInviteAndBlockUser: (roomSummary: RoomListRoomSummary) -> Unit,
    acceptDeclineInviteView: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onCreateEvent: () -> Unit = {},
    calendarTextSize: Int? = null,
    calendarContent: @Composable (Modifier) -> Unit = {},
    servicesContent: @Composable (Modifier, () -> Unit) -> Unit = { _, _ -> },
    taskManagementContent: @Composable (Modifier, () -> Unit) -> Unit = { _, _ -> },
    leaveRoomView: @Composable () -> Unit,
) {
    val state = homeState.roomListState.takeIf { homeState.isMessagesSelected }
    val coroutineScope = rememberCoroutineScope()
    val firstThrottler = remember { FirstThrottler(300, coroutineScope) }
    Box(modifier) {
        if (state?.contextMenu is RoomListState.ContextMenu.Shown) {
            RoomListContextMenu(
                contextMenu = state.contextMenu,
                canReportRoom = state.canReportRoom,
                eventSink = state.eventSink,
                onRoomSettingsClick = onRoomSettingsClick,
                onReportRoomClick = onReportRoomClick,
            )
        }
        if (state?.declineInviteMenu is RoomListState.DeclineInviteMenu.Shown) {
            RoomListDeclineInviteMenu(
                menu = state.declineInviteMenu,
                canReportRoom = state.canReportRoom,
                eventSink = state.eventSink,
                onDeclineAndBlockClick = onDeclineInviteAndBlockUser,
            )
        }

        if (homeState.showMultiAccountAnnouncement) {
            MultiAccountAnnouncementBottomSheet(
                onDismiss = { homeState.eventSink(HomeEvent.DismissMultiAccountAnnouncement) },
                onAddAccountClick = { if (firstThrottler.canHandle()) onAddAccountClick() },
            )
        }

        leaveRoomView()

        HomeScaffold(
            state = homeState,
            onSetUpRecoveryClick = onSetUpRecoveryClick,
            onConfirmRecoveryKeyClick = onConfirmRecoveryKeyClick,
            onRoomClick = { roomId -> if (firstThrottler.canHandle()) onRoomClick(roomId, null) },
            onOpenSettings = { if (firstThrottler.canHandle()) onSettingsClick() },
            onStartChatClick = { if (firstThrottler.canHandle()) onStartChatClick() },
            onCreateSpaceClick = { if (firstThrottler.canHandle()) onCreateSpaceClick() },
            onMenuActionClick = onMenuActionClick,
            onSwitchToAccount = onSwitchToAccount,
            onCreateEvent = onCreateEvent,
            calendarTextSize = calendarTextSize,
            calendarContent = calendarContent,
            servicesContent = servicesContent,
            taskManagementContent = taskManagementContent,
        )

        if (state?.globalSearchState?.isEnabled == true) {
            GlobalSearchView(
                state = state.globalSearchState,
                onSelectSearchResult = { roomId, eventId -> if (firstThrottler.canHandle()) onRoomClick(roomId, eventId) },
                modifier = Modifier
                    .fillMaxSize()
                    .background(ElementTheme.colors.bgCanvasDefault),
            )
        } else if (state != null) {
            // This overlaid view will only be visible when state.displaySearchResults is true
            RoomListSearchView(
                state = state.searchState,
                eventSink = state.eventSink,
                hideInvitesAvatars = state.hideInvitesAvatars,
                onRoomClick = { roomId -> if (firstThrottler.canHandle()) onRoomClick(roomId, null) },
                modifier = Modifier
                    .fillMaxSize()
                    .background(ElementTheme.colors.bgCanvasDefault)
            )
        }

        acceptDeclineInviteView()
    }
}

@Composable
private fun HomeScaffold(
    state: HomeState,
    onSetUpRecoveryClick: () -> Unit,
    onConfirmRecoveryKeyClick: () -> Unit,
    onRoomClick: (RoomId) -> Unit,
    onOpenSettings: () -> Unit,
    onStartChatClick: () -> Unit,
    onCreateSpaceClick: () -> Unit,
    onMenuActionClick: (RoomListMenuAction) -> Unit,
    onSwitchToAccount: (SessionId) -> Unit,
    onCreateEvent: () -> Unit,
    calendarTextSize: Int?,
    calendarContent: @Composable (Modifier) -> Unit,
    servicesContent: @Composable (Modifier, () -> Unit) -> Unit,
    taskManagementContent: @Composable (Modifier, () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    fun onRoomClick(room: RoomListRoomSummary) {
        onRoomClick(room.roomId)
    }

    val appBarState = rememberTopAppBarState()
    val scrollBehavior = if (state.currentHomeNavigationBarItem == HomeNavigationBarItem.Calendar) {
        TopAppBarDefaults.pinnedScrollBehavior()
    } else {
        TopAppBarDefaults.enterAlwaysScrollBehavior(appBarState)
    }
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = state.snackbarMessage)
    val roomListState = state.roomListState
    val startChatAction = state.fabAction(onStartChatClick, onCreateEvent)

    BackHandler(enabled = state.isBackHandlerEnabled) {
        if (state.canNavigateBackToMessages) {
            state.eventSink(HomeEvent.SelectHomeNavigationBarItem(HomeNavigationBarItem.Chats))
        } else {
            val spaceFiltersState = roomListState?.spaceFiltersState
            if (spaceFiltersState is SpaceFiltersState.Selected) {
                spaceFiltersState.eventSink(SpaceFiltersEvent.Selected.ClearSelection)
            }
        }
    }

    val roomsLazyListState = rememberLazyListState()
    val spacesLazyListState = rememberLazyListState()
    var bottomBarHeight by remember { mutableIntStateOf(0) }

    Scaffold(
        modifier = modifier,
        topBar = {
            CalendarTextScale(calendarTextSize) {
                HomeTopBar(
                    selectedNavigationItem = state.currentHomeNavigationBarItem,
                    currentUserAndNeighbors = state.currentUserAndNeighbors,
                    showAvatarIndicator = state.showAvatarIndicator,
                    areSearchResultsDisplayed = state.isMessagesSelected && when {
                        roomListState == null -> false
                        roomListState.globalSearchState.isEnabled -> roomListState.globalSearchState.isSearchActive
                        else -> roomListState.searchState.isSearchActive
                    },
                    onToggleSearch = {
                        if (roomListState?.globalSearchState?.isEnabled == true) {
                            roomListState.globalSearchState.eventSink(GlobalSearchEvent.ToggleSearchVisibility)
                        } else {
                            roomListState?.eventSink?.invoke(RoomListEvent.ToggleSearchResults)
                        }
                    },
                    onMenuActionClick = onMenuActionClick,
                    onOpenSettings = onOpenSettings,
                    onAccountSwitch = { sessionId ->
                        // The user has switched account by swiping their avatar, so they know the gesture.
                        state.eventSink(HomeEvent.DismissSwipeAvatarAnnouncement)
                        onSwitchToAccount(sessionId)
                    },
                    scrollBehavior = scrollBehavior,
                    displayFilters = state.displayRoomListFilters,
                    filtersState = roomListState?.filtersState,
                    spaceFiltersState = roomListState?.spaceFiltersState ?: SpaceFiltersState.Disabled,
                    canReportBug = state.canReportBug,
                    // Empty Spaces already has a Create Space button.
                    onCreateSpaceClick = onCreateSpaceClick.takeIf { state.homeSpacesState?.spaceRooms?.isNotEmpty() == true },
                )
            }
        },
        floatingActionButton = {
            val coroutineScope = rememberCoroutineScope()
            HomeBottomBar(
                // The Scaffold uses top-only insets so the scrollable content can go edge-to-edge behind the
                // navigation bar, so the floating toolbar has to apply the bottom inset itself to avoid overlapping it.
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .onSizeChanged { bottomBarHeight = it.height },
                enabledItems = state.enabledNavigationItems,
                currentHomeNavigationBarItem = state.currentHomeNavigationBarItem,
                onItemClick = { item ->
                    // scroll to top if selecting the same item
                    if (item == state.currentHomeNavigationBarItem) {
                        val lazyListStateTarget = when (item) {
                            HomeNavigationBarItem.Chats -> roomsLazyListState
                            HomeNavigationBarItem.Spaces -> spacesLazyListState
                            else -> null
                        } ?: return@HomeBottomBar
                        coroutineScope.launch {
                            if (lazyListStateTarget.firstVisibleItemIndex > 10) {
                                lazyListStateTarget.scrollToItem(10)
                            }
                            // Also reset the scrollBehavior height offset as it's not triggered by programmatic scrolls
                            scrollBehavior.state.heightOffset = 0f
                            lazyListStateTarget.animateScrollToItem(0)
                        }
                    } else {
                        state.eventSink(HomeEvent.SelectHomeNavigationBarItem(item))
                    }
                },
                onStartChatClick = startChatAction,
                totalUnreadCount = state.totalUnreadCount,
            )
        },
        floatingActionButtonPosition = FabPosition.Center,
        contentWindowInsets = scaffoldScrollableContentInsets,
        content = { padding ->
            val outerPadding = PaddingValues(
                start = padding.calculateStartPadding(LocalLayoutDirection.current),
                end = padding.calculateEndPadding(LocalLayoutDirection.current),
                // Remove these two lines once https://issuetracker.google.com/issues/436432313 has been fixed
                bottom = padding.calculateBottomPadding(),
                top = padding.calculateTopPadding()
            )
            val contentPadding = PaddingValues(
                bottom = if (state.enabledNavigationItems.isEmpty() && !state.showStartChat) {
                    0.dp
                } else {
                    maxOf(96.dp, with(LocalDensity.current) { bottomBarHeight.toDp() } + 16.dp)
                },
            )
            // The nested scroll connection is set on the content and not on the Scaffold, else the top bar would
            // consume the scroll events of its own content.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
            ) {
                when (state.currentHomeNavigationBarItem) {
                    HomeNavigationBarItem.Chats -> roomListState?.let {
                        RoomListContentView(
                            contentState = roomListState.contentState,
                            filtersState = roomListState.filtersState,
                            spaceFiltersState = roomListState.spaceFiltersState,
                            lazyListState = roomsLazyListState,
                            hideInvitesAvatars = roomListState.hideInvitesAvatars,
                            eventSink = roomListState.eventSink,
                            onSetUpRecoveryClick = onSetUpRecoveryClick,
                            onConfirmRecoveryKeyClick = onConfirmRecoveryKeyClick,
                            onRoomClick = ::onRoomClick,
                            onCreateRoomClick = startChatAction,
                            contentPadding = lazyColumnContentPadding + contentPadding,
                            modifier = Modifier
                                .padding(outerPadding)
                                .consumeWindowInsets(outerPadding)
                        )
                        SpaceFiltersView(roomListState.spaceFiltersState)
                    }
                    HomeNavigationBarItem.Spaces -> {
                        state.homeSpacesState?.let { spacesState ->
                            HomeSpacesView(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(outerPadding)
                                    .consumeWindowInsets(outerPadding),
                                contentPadding = lazyColumnContentPadding + contentPadding,
                                state = spacesState,
                                lazyListState = spacesLazyListState,
                                onSpaceClick = { spaceId ->
                                    onRoomClick(spaceId)
                                },
                                onCreateSpaceClick = onCreateSpaceClick,
                                // TODO use actual callbacks for this
                                onExploreClick = {},
                            )
                        }
                    }
                    HomeNavigationBarItem.TaskManagement -> {
                        if (HomeNavigationBarItem.TaskManagement in state.enabledNavigationItems) {
                            taskManagementContent(
                                Modifier
                                    .fillMaxSize()
                                    .padding(outerPadding)
                                    .consumeWindowInsets(outerPadding)
                                    .padding(lazyColumnContentPadding)
                                    .consumeWindowInsets(lazyColumnContentPadding)
                                    .padding(contentPadding),
                            ) {
                                val destination = state.enabledNavigationItems.firstOrNull { it != HomeNavigationBarItem.TaskManagement }
                                destination?.let { state.eventSink(HomeEvent.SelectHomeNavigationBarItem(it)) }
                            }
                        }
                    }
                    HomeNavigationBarItem.Services -> {
                        if (HomeNavigationBarItem.Services in state.enabledNavigationItems) {
                            servicesContent(
                                Modifier.fillMaxSize().padding(outerPadding).consumeWindowInsets(outerPadding)
                                    .padding(lazyColumnContentPadding).consumeWindowInsets(lazyColumnContentPadding)
                                    .padding(contentPadding),
                            ) {
                                state.enabledNavigationItems.firstOrNull()?.let { state.eventSink(HomeEvent.SelectHomeNavigationBarItem(it)) }
                            }
                        }
                    }
                    HomeNavigationBarItem.Calendar -> if (HomeNavigationBarItem.Calendar in state.enabledNavigationItems) {
                        CalendarTextScale(calendarTextSize) {
                            calendarContent(
                                Modifier.fillMaxSize().padding(outerPadding).consumeWindowInsets(outerPadding)
                                    .padding(lazyColumnContentPadding).consumeWindowInsets(lazyColumnContentPadding)
                                    .padding(contentPadding).consumeWindowInsets(contentPadding),
                            )
                        }
                    }
                    null -> Unit
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    )
}

internal fun RoomListRoomSummary.contentType() = displayType.ordinal

@PreviewsDayNight
@Composable
internal fun HomeViewPreview(@PreviewParameter(HomeStatePreviewParam::class) state: HomeState) = ElementPreview {
    HomeView(
        homeState = state,
        onRoomClick = { _, _ -> },
        onSettingsClick = {},
        onAddAccountClick = {},
        onSwitchToAccount = {},
        onSetUpRecoveryClick = {},
        onConfirmRecoveryKeyClick = {},
        onStartChatClick = {},
        onCreateSpaceClick = {},
        onRoomSettingsClick = {},
        onReportRoomClick = {},
        onMenuActionClick = {},
        onDeclineInviteAndBlockUser = {},
        acceptDeclineInviteView = {},
        leaveRoomView = {}
    )
}

@Preview(name = "English, four tabs", locale = "en", widthDp = 320, heightDp = 640)
@Composable
internal fun HomeViewCompactEnglishPreview() = HomeViewPreview(aHomeState(totalUnreadCount = 5L))

@Preview(name = "Persian, five tabs", locale = "fa", widthDp = 320, heightDp = 640, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun HomeViewCompactPersianPreview() = HomeViewPreview(
    aHomeState(
        brandFeatures = defaultHomeBrandFeatures.copy(hasSpaces = true),
        currentHomeNavigationBarItem = HomeNavigationBarItem.TaskManagement,
        totalUnreadCount = 5L,
    ),
)

@Preview
@Composable
internal fun HomeViewA11yPreview() = ElementPreview {
    HomeView(
        homeState = aHomeState(),
        onRoomClick = { _, _ -> },
        onSettingsClick = {},
        onAddAccountClick = {},
        onSwitchToAccount = {},
        onSetUpRecoveryClick = {},
        onConfirmRecoveryKeyClick = {},
        onStartChatClick = {},
        onCreateSpaceClick = {},
        onRoomSettingsClick = {},
        onReportRoomClick = {},
        onMenuActionClick = {},
        onDeclineInviteAndBlockUser = {},
        acceptDeclineInviteView = {},
        leaveRoomView = {}
    )
}

@Composable
internal fun calendarMessageSize(preferences: io.element.android.libraries.preferences.api.store.AppPreferencesStore): Int =
    remember(preferences) { preferences.getMessageTextSizeFlow() }.collectAsState(initial = MessageTextSize.DEFAULT).value

@Composable
internal fun CalendarTextScale(size: Int?, content: @Composable () -> Unit) {
    val parent = LocalDensity.current
    val density = remember(parent, size) {
        if (size == null || size == MessageTextSize.DEFAULT) parent else Density(parent.density, parent.fontScale * MessageTextSize.scaleOf(size))
    }
    CompositionLocalProvider(LocalDensity provides density, content = content)
}
