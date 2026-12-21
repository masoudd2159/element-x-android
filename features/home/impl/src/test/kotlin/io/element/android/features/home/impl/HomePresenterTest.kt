/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.home.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.announcement.api.Announcement
import io.element.android.features.announcement.api.AnnouncementService
import io.element.android.features.announcement.test.FakeAnnouncementService
import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.spaces.HomeSpacesState
import io.element.android.features.home.impl.spaces.aHomeSpacesState
import io.element.android.features.rageshake.api.RageshakeFeatureAvailability
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.indicator.api.IndicatorService
import io.element.android.libraries.indicator.test.FakeIndicatorService
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.sync.SyncService
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.AN_AVATAR_URL
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.A_USER_NAME
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.sync.FakeSyncService
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import poopak.android.brandconfig.BrandFeatureConfig
import kotlin.time.Duration.Companion.milliseconds

class HomePresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `present - should start with no user and then load user with success`() = runTest {
        val matrixClient = FakeMatrixClient(
            userDisplayName = null,
            userAvatarUrl = null,
        )
        matrixClient.givenGetProfileResult(matrixClient.sessionId, Result.success(MatrixUser(matrixClient.sessionId, A_USER_NAME, AN_AVATAR_URL)))
        val presenter = createHomePresenter(
            client = matrixClient,
            rageshakeFeatureAvailability = { flowOf(false) },
            sessionStore = InMemorySessionStore(
                initialList = listOf(
                    aSessionData(
                        sessionId = matrixClient.sessionId.value,
                        userDisplayName = null,
                        userAvatarUrl = null,
                    )
                ),
            ),
        )
        presenter.test {
            val initialState = awaitItem()
            assertThat(initialState.currentUserAndNeighbors.first()).isEqualTo(
                MatrixUser(A_USER_ID, null, null)
            )
            assertThat(initialState.canReportBug).isFalse()
            skipItems(1)
            val withUserState = awaitItem()
            assertThat(withUserState.currentUserAndNeighbors.first()).isEqualTo(
                MatrixUser(A_USER_ID, A_USER_NAME, AN_AVATAR_URL)
            )
            assertThat(withUserState.showAvatarIndicator).isFalse()
        }
    }

    @Test
    fun `present - can report bug`() = runTest {
        val presenter = createHomePresenter(
            rageshakeFeatureAvailability = { flowOf(true) },
            sessionStore = InMemorySessionStore(
                updateUserProfileResult = { _, _, _, _ -> },
            ),
        )
        presenter.test {
            val initialState = awaitItem()
            assertThat(initialState.canReportBug).isFalse()
            val finalState = awaitItem()
            assertThat(finalState.canReportBug).isTrue()
        }
    }

    @Test
    fun `present - show avatar indicator`() = runTest {
        val indicatorService = FakeIndicatorService()
        val presenter = createHomePresenter(
            indicatorService = indicatorService,
            sessionStore = InMemorySessionStore(
                updateUserProfileResult = { _, _, _, _ -> },
            ),
        )
        presenter.test {
            val initialState = awaitItem()
            assertThat(initialState.showAvatarIndicator).isFalse()
            indicatorService.setShowRoomListTopBarIndicator(true)
            val finalState = awaitItem()
            assertThat(finalState.showAvatarIndicator).isTrue()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `present - total unread count is updated with the totalUnreadCountFlow`() = runTest {
        val syncService = FakeSyncService()
        val client = FakeMatrixClient(syncService = syncService)
        val presenter = createHomePresenter(
            client = client,
            syncService = syncService,
        )
        presenter.test {
            assertThat(awaitItem().totalUnreadCount).isEqualTo(0)
            client.givenTotalUnreadCount(5)
            advanceTimeBy(200.milliseconds)
            assertThat(awaitItem().totalUnreadCount).isEqualTo(5)
        }
    }

    @Test
    fun `present - should start with no user and then load user with error`() = runTest {
        val matrixClient = FakeMatrixClient(
            userDisplayName = null,
            userAvatarUrl = null,
        )
        matrixClient.givenGetProfileResult(matrixClient.sessionId, Result.failure(AN_EXCEPTION))
        val presenter = createHomePresenter(
            client = matrixClient,
            sessionStore = InMemorySessionStore(
                updateUserProfileResult = { _, _, _, _ -> },
            ),
        )
        presenter.test {
            val initialState = awaitItem()
            assertThat(initialState.currentUserAndNeighbors.first()).isEqualTo(MatrixUser(matrixClient.sessionId))
            // No new state is coming
        }
    }

    @Test
    fun `present - NavigationBar change`() = runTest {
        val presenter = createHomePresenter(
            brandFeatureConfig = defaultHomeBrandFeatures.copy(hasSpaces = true),
            sessionStore = InMemorySessionStore(
                updateUserProfileResult = { _, _, _, _ -> },
            ),
        )
        presenter.test {
            val initialState = awaitItem()
            assertThat(initialState.currentHomeNavigationBarItem).isEqualTo(HomeNavigationBarItem.Chats)
            assertThat(initialState.homeSpacesState).isNotNull()
            assertThat(initialState.enabledNavigationItems.last()).isEqualTo(HomeNavigationBarItem.Spaces)
            initialState.eventSink(HomeEvent.SelectHomeNavigationBarItem(HomeNavigationBarItem.Spaces))
            val finalState = awaitItem()
            assertThat(finalState.currentHomeNavigationBarItem).isEqualTo(HomeNavigationBarItem.Spaces)
        }
    }

    @Test
    fun `default Home selects Messages and does not present Spaces`() = runTest {
        createHomePresenter(homeSpacesPresenter = Presenter { error("Disabled Spaces was presented") }).test {
            val state = awaitItem()
            assertThat(state.enabledNavigationItems).containsExactly(
                HomeNavigationBarItem.Chats,
                HomeNavigationBarItem.Services,
                HomeNavigationBarItem.Calendar,
                HomeNavigationBarItem.TaskManagement,
            ).inOrder()
            assertThat(state.showStartChat).isTrue()
            assertThat(state.homeSpacesState).isNull()
            assertThat(state.currentHomeNavigationBarItem).isEqualTo(HomeNavigationBarItem.Chats)
            state.eventSink(HomeEvent.SelectHomeNavigationBarItem(HomeNavigationBarItem.Spaces))
            expectNoEvents()
            state.eventSink(HomeEvent.SelectHomeNavigationBarItem(HomeNavigationBarItem.Calendar))
            val calendar = awaitItem()
            assertThat(calendar.currentHomeNavigationBarItem).isEqualTo(HomeNavigationBarItem.Calendar)
            assertThat(calendar.canNavigateBackToMessages).isTrue()
        }
    }

    @Test
    fun `TMS Home entry and restoration are independent of Excel availability`() {
        for (hasTaskManagement in listOf(false, true)) {
            for (hasExcel in listOf(false, true)) {
                val items = HomeNavigationBarItem.enabledItems(defaultHomeBrandFeatures.copy(
                    hasTaskManagement = hasTaskManagement,
                    hasExcel = hasExcel,
                ))
                assertThat(HomeNavigationBarItem.TaskManagement in items).isEqualTo(hasTaskManagement)
                val expected = if (hasTaskManagement) HomeNavigationBarItem.TaskManagement else HomeNavigationBarItem.Chats
                assertThat(HomeNavigationBarItem.restore("task_management", items)).isEqualTo(expected)
            }
        }
    }

    @Test
    fun `restore keeps an enabled item and falls back when a saved item is unavailable`() {
        val defaultItems = HomeNavigationBarItem.enabledItems(defaultHomeBrandFeatures)
        val limitedItems = HomeNavigationBarItem.enabledItems(
            defaultHomeBrandFeatures.copy(hasMessages = false, hasServices = false, hasTaskManagement = false)
        )
        assertThat(HomeNavigationBarItem.restore("task_management", defaultItems)).isEqualTo(HomeNavigationBarItem.TaskManagement)
        assertThat(HomeNavigationBarItem.restore("spaces", defaultItems)).isEqualTo(HomeNavigationBarItem.Chats)
        assertThat(HomeNavigationBarItem.restore("missing", limitedItems)).isEqualTo(HomeNavigationBarItem.Calendar)
        assertThat(HomeNavigationBarItem.restore("calendar", emptyList())).isNull()
    }

    @Test
    fun `restored disabled tab falls back to the first enabled tab with no Messages back action`() = runTest {
        val presenter = createHomePresenter(
            brandFeatureConfig = defaultHomeBrandFeatures.copy(hasMessages = false, hasServices = false, hasStartChat = false),
            roomListPresenter = lazy { error("Disabled Messages initialized its presenter") },
        )
        Presenter { presenter.present(restoredItemId = "services") }.test {
            val state = awaitItem()
            assertThat(state.currentHomeNavigationBarItem).isEqualTo(HomeNavigationBarItem.Calendar)
            assertThat(state.roomListState).isNull()
            assertThat(state.isBackHandlerEnabled).isFalse()
            assertThat(state.showStartChat).isFalse()
        }
    }

    @Test
    fun `all tabs can be disabled`() = runTest {
        createHomePresenter(
            brandFeatureConfig = defaultHomeBrandFeatures.copy(
                hasMessages = false,
                hasServices = false,
                hasCalendar = false,
                hasTaskManagement = false,
            )
        ).test {
            val state = awaitItem()
            assertThat(state.enabledNavigationItems).isEmpty()
            assertThat(state.currentHomeNavigationBarItem).isNull()
            assertThat(state.isBackHandlerEnabled).isFalse()
            assertThat(state.showStartChat).isTrue()
        }
    }

    @Test
    fun `present - multi account announcement is shown when announced, feature enabled and a single account`() = runTest {
        val presenter = createHomePresenter(
            sessionStore = InMemorySessionStore(
                initialList = listOf(aSessionData()),
                updateUserProfileResult = { _, _, _, _ -> },
            ),
            announcementService = FakeAnnouncementService(
                initialAnnouncementsToShowFlowValue = listOf(Announcement.MultiAccount),
            ),
            featureFlagService = FakeFeatureFlagService(
                initialState = mapOf(FeatureFlags.MultiAccount.key to true),
            ),
        )
        presenter.test {
            assertThat(awaitItem().showMultiAccountAnnouncement).isFalse()
            assertThat(expectMostRecentItem().showMultiAccountAnnouncement).isTrue()
        }
    }

    @Test
    fun `present - multi account announcement is not shown when the feature is disabled`() = runTest {
        val presenter = createHomePresenter(
            sessionStore = InMemorySessionStore(
                initialList = listOf(aSessionData()),
                updateUserProfileResult = { _, _, _, _ -> },
            ),
            announcementService = FakeAnnouncementService(
                initialAnnouncementsToShowFlowValue = listOf(Announcement.MultiAccount),
            ),
            featureFlagService = FakeFeatureFlagService(
                initialState = mapOf(FeatureFlags.MultiAccount.key to false),
            ),
        )
        presenter.test {
            assertThat(expectMostRecentItem().showMultiAccountAnnouncement).isFalse()
        }
    }

    @Test
    fun `present - multi account announcement is not shown and is dismissed when there are several accounts`() = runTest {
        val onAnnouncementDismissedResult = lambdaRecorder<Announcement, Unit> { }
        val presenter = createHomePresenter(
            sessionStore = InMemorySessionStore(
                initialList = listOf(
                    aSessionData(sessionId = "@alice:server.org"),
                    aSessionData(sessionId = "@bob:server.org"),
                ),
                updateUserProfileResult = { _, _, _, _ -> },
            ),
            announcementService = FakeAnnouncementService(
                initialAnnouncementsToShowFlowValue = listOf(Announcement.MultiAccount),
                onAnnouncementDismissedResult = onAnnouncementDismissedResult,
            ),
            featureFlagService = FakeFeatureFlagService(
                initialState = mapOf(FeatureFlags.MultiAccount.key to true),
            ),
        )
        presenter.test {
            assertThat(expectMostRecentItem().showMultiAccountAnnouncement).isFalse()
            onAnnouncementDismissedResult.assertions().isCalledOnce()
                .with(value(Announcement.MultiAccount))
        }
    }

    @Test
    fun `present - dismiss multi account announcement`() = runTest {
        val onAnnouncementDismissedResult = lambdaRecorder<Announcement, Unit> { }
        val announcementService = FakeAnnouncementService(
            initialAnnouncementsToShowFlowValue = listOf(Announcement.MultiAccount),
            onAnnouncementDismissedResult = onAnnouncementDismissedResult,
        )
        val presenter = createHomePresenter(
            sessionStore = InMemorySessionStore(
                initialList = listOf(aSessionData()),
                updateUserProfileResult = { _, _, _, _ -> },
            ),
            announcementService = announcementService,
            featureFlagService = FakeFeatureFlagService(
                initialState = mapOf(FeatureFlags.MultiAccount.key to true),
            ),
        )
        presenter.test {
            val state = expectMostRecentItem()
            assertThat(state.showMultiAccountAnnouncement).isTrue()
            state.eventSink(HomeEvent.DismissMultiAccountAnnouncement)
            announcementService.emitAnnouncementsToShow(emptyList())
            assertThat(awaitItem().showMultiAccountAnnouncement).isFalse()
            onAnnouncementDismissedResult.assertions().isCalledOnce()
                .with(value(Announcement.MultiAccount))
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `present - dismissing the swipe avatar announcement`() = runTest {
        val onAnnouncementDismissedResult = lambdaRecorder<Announcement, Unit> { }
        val presenter = createHomePresenter(
            announcementService = FakeAnnouncementService(
                onAnnouncementDismissedResult = onAnnouncementDismissedResult,
            ),
            appCoroutineScope = this,
        )
        presenter.test {
            val state = expectMostRecentItem()
            state.eventSink(HomeEvent.DismissSwipeAvatarAnnouncement)
            runCurrent()
            onAnnouncementDismissedResult.assertions().isCalledOnce()
                .with(value(Announcement.SwipeAvatarToSwitchAccount))
        }
    }

    @Test
    fun `present - total unread count is loaded in the initial state`() = runTest {
        val client = FakeMatrixClient()
        val presenter = createHomePresenter(client = client)

        assertThat(client.totalUnreadCount()).isEqualTo(Result.success(0L))

        client.givenTotalUnreadCount(5)

        presenter.test {
            assertThat(awaitItem().totalUnreadCount).isEqualTo(5)
        }
    }
}

internal fun TestScope.createHomePresenter(
    client: MatrixClient = FakeMatrixClient(),
    syncService: SyncService = FakeSyncService(),
    snackbarDispatcher: SnackbarDispatcher = SnackbarDispatcher(),
    rageshakeFeatureAvailability: RageshakeFeatureAvailability = RageshakeFeatureAvailability { flowOf(false) },
    indicatorService: IndicatorService = FakeIndicatorService(),
    roomListPresenter: Lazy<Presenter<RoomListState>> = lazy { Presenter { aRoomListState() } },
    homeSpacesPresenter: Presenter<HomeSpacesState> = Presenter { aHomeSpacesState() },
    sessionStore: SessionStore = InMemorySessionStore(),
    announcementService: AnnouncementService = FakeAnnouncementService(),
    featureFlagService: FeatureFlagService = FakeFeatureFlagService(),
    brandFeatureConfig: BrandFeatureConfig = defaultHomeBrandFeatures,
    appCoroutineScope: CoroutineScope = backgroundScope,
) = HomePresenter(
    client = client,
    syncService = syncService,
    snackbarDispatcher = snackbarDispatcher,
    indicatorService = indicatorService,
    roomListPresenter = roomListPresenter,
    homeSpacesPresenter = homeSpacesPresenter,
    rageshakeFeatureAvailability = rageshakeFeatureAvailability,
    sessionStore = sessionStore,
    announcementService = announcementService,
    featureFlagService = featureFlagService,
    brandFeatureConfig = brandFeatureConfig,
    appCoroutineScope = appCoroutineScope,
)
