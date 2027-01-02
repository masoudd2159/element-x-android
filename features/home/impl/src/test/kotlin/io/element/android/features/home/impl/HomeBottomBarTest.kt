/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.home.impl

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.ensureCalledOnce
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.Config

class HomeBottomBarTest : RobolectricTest() {
    @Test
    fun calendarCreationIsIndependentOfChat() {
        val chat = { error("Unexpected chat") }
        val create: () -> Unit = {}
        val state = aHomeState(currentHomeNavigationBarItem = HomeNavigationBarItem.Calendar).copy(showStartChat = false)
        assertThat(state.fabAction(chat, create)).isSameInstanceAs(create)
        assertThat(state.copy(enabledNavigationItems = persistentListOf()).fabAction(chat, create)).isNull()
        for (tab in HomeNavigationBarItem.entries.filterNot { it == HomeNavigationBarItem.Calendar }) {
            val other = state.copy(currentHomeNavigationBarItem = tab)
            assertThat(other.fabAction(chat, create)).isNull()
            assertThat(other.copy(showStartChat = true).fabAction(chat, create)).isSameInstanceAs(chat)
        }
    }

    @Config(qualifiers = "en-w320dp-h640dp-notnight-mdpi")
    @Test
    fun `four tabs fit in English with an unread badge and a separate Start Chat button`() = runAndroidComposeUiTest {
        val events = EventsRecorder<HomeNavigationBarItem>()
        ensureCalledOnce { startChat ->
            setSafeContent {
                ElementPreview {
                    HomeBottomBar(
                        enabledItems = HomeNavigationBarItem.enabledItems(defaultHomeBrandFeatures),
                        currentHomeNavigationBarItem = HomeNavigationBarItem.Chats,
                        totalUnreadCount = 5L,
                        onItemClick = events,
                        onStartChatClick = startChat,
                    )
                }
            }

            val messages = onNodeWithContentDescription("Messages").assertIsSelected()
            val services = onNodeWithContentDescription("Services").assertIsNotSelected()
            val calendar = onNodeWithContentDescription("Calendar").assertIsNotSelected()
            val tasks = onNodeWithContentDescription("Task Management").assertIsNotSelected()
            val fab = onNodeWithContentDescription("Start Chat").assertIsDisplayed()
            val bounds = listOf(messages, services, calendar, tasks, fab).map { it.getUnclippedBoundsInRoot() }
            assertThat(bounds.map { it.left.value }).isInOrder()
            assertThat(bounds.last().right).isAtMost(320.dp)
            onNodeWithContentDescription("Spaces").assertDoesNotExist()
            onNodeWithText("5").assertIsDisplayed()

            services.performClick()
            fab.performClick()
            events.assertSingle(HomeNavigationBarItem.Services)
        }
    }

    @Config(qualifiers = "fa-ldrtl-w320dp-h640dp-night-mdpi")
    @Test
    fun `five tabs fit in Persian RTL with touch targets and no overlap`() = runAndroidComposeUiTest {
        setSafeContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                ElementPreview {
                    HomeBottomBar(
                        enabledItems = HomeNavigationBarItem.enabledItems(defaultHomeBrandFeatures.copy(hasSpaces = true)),
                        currentHomeNavigationBarItem = HomeNavigationBarItem.Spaces,
                        totalUnreadCount = 0L,
                        onItemClick = {},
                        onStartChatClick = {},
                    )
                }
            }
        }

        onNodeWithContentDescription("فضاها").assertIsSelected()
        val bounds = listOf("پیام‌ها", "خدمات", "تقویم", "مدیریت وظایف", "فضاها", "شروع چت").map {
            onNodeWithContentDescription(it).assertIsDisplayed().fetchSemanticsNode().touchBoundsInRoot
        }
        for (target in bounds) {
            assertThat(target.width).isAtLeast(48f)
            assertThat(target.height).isAtLeast(48f)
            assertThat(target.left).isAtLeast(0f)
            assertThat(target.right).isAtMost(320f)
        }
        bounds.zipWithNext().forEach { (start, end) ->
            assertThat(start.left).isAtLeast(end.right)
        }
    }

    @Test
    fun `there is no toolbar or Start Chat button when all features are off`() = runAndroidComposeUiTest {
        setSafeContent {
            ElementPreview {
                HomeBottomBar(
                    enabledItems = persistentListOf(),
                    currentHomeNavigationBarItem = null,
                    totalUnreadCount = 5L,
                    onItemClick = {},
                    onStartChatClick = null,
                )
            }
        }
        (HomeNavigationBarItem.entries.map { it.labelRes } + R.string.screen_home_start_chat).forEach {
            onNodeWithContentDescription(activity!!.getString(it)).assertDoesNotExist()
        }
        onNodeWithText("5").assertDoesNotExist()
    }

    @Test
    fun `tabs use supplied selected and unselected vectors and Compound Spaces icons`() = runAndroidComposeUiTest {
        setSafeContent {
            val actual = HomeNavigationBarItem.entries.map { item -> item.icon(false) to item.icon(true) }
            val expected = listOf(
                ImageVector.vectorResource(R.drawable.ic_home_messages_outline) to ImageVector.vectorResource(R.drawable.ic_home_messages_filled),
                CompoundIcons.Space() to CompoundIcons.SpaceSolid(),
                ImageVector.vectorResource(R.drawable.ic_home_services_outline) to ImageVector.vectorResource(R.drawable.ic_home_services_filled),
                ImageVector.vectorResource(R.drawable.ic_home_calendar_outline) to ImageVector.vectorResource(R.drawable.ic_home_calendar_filled),
                ImageVector.vectorResource(R.drawable.ic_home_tasks_outline) to ImageVector.vectorResource(R.drawable.ic_home_tasks_filled),
            )
            SideEffect { assertThat(actual).containsExactlyElementsIn(expected).inOrder() }
        }
    }

    @Test
    fun calendarTextSizeChangesLiveWithoutReplacingAccessibilityScale() = runAndroidComposeUiTest {
        val store = io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore()
        var actual = 0f
        setSafeContent {
            ElementPreview {
                val density = androidx.compose.ui.platform.LocalDensity
                CompositionLocalProvider(density provides androidx.compose.ui.unit.Density(2f, 1.25f)) {
                    CalendarTextScale(calendarMessageSize(store)) {
                        val scale = density.current.fontScale
                        SideEffect { actual = scale }
                        androidx.compose.material3.Text("تقویم")
                    }
                }
            }
        }
        for (value in listOf(12, 16, 22)) {
            store.setMessageTextSize(value)
            waitUntil(timeoutMillis = 5000) { actual == 1.25f * value / 16f }
            onNodeWithText("تقویم").assertIsDisplayed()
            runOnIdle { assertThat(actual).isEqualTo(1.25f * value / 16f) }
        }
    }
}
