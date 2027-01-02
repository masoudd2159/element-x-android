/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.impl

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import kotlinx.coroutines.CancellationException

@Composable
internal fun GuestAvatar(guest: Guest) {
    Avatar(AvatarData(guest.name, guest.display, guest.avatar, AvatarSize.UserListItem), AvatarType.User)
}

@Composable
internal fun GuestChips(people: List<Guest>, locked: String? = null, remove: ((Guest) -> Unit)? = null) {
    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (guest in people) {
            Row(Modifier.padding(vertical = 3.dp).background(ElementTheme.colors.textPrimary.copy(alpha = 0.06f), CircleShape)
                .padding(start = 4.dp, end = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                GuestAvatar(guest)
                Text(guest.display, Modifier.weight(1f, fill = false).padding(horizontal = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (remove != null && guest.name != locked) {
                    Icon(
                        stringResource(R.string.screen_calendar_remove, guest.display),
                        Modifier.size(48.dp).calendarClick { remove(guest) }.padding(14.dp),
                        imageVector = CompoundIcons.Close()
                    )
                }
            }
        }
    }
}

@Composable
internal fun ParticipantPicker(presenter: CalendarEventPresenter) {
    val state = presenter.state
    val query = state.query.trim()
    val locked = state.details?.creator?.name
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val dates = remember(locale) { CalendarDates(locale) }
    var result by remember(query) { mutableStateOf<List<Guest>?>(null) }
    var failed by remember(query) { mutableStateOf(false) }
    var retry by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(query, retry) {
        if (query.length >= 3) {
            failed = false
            try {
                result = presenter.search(query)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
    }
    EventPage(stringResource(R.string.screen_calendar_pick), state::back, {
        Commit(stringResource(R.string.screen_calendar_confirm), true) {
            state.draft?.let { state.change(it.copy(guests = state.guests)) }
            state.back()
        }
    }) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Spacer(Modifier.matchParentSize().padding(vertical = 4.dp).background(ElementTheme.colors.textPrimary.copy(alpha = 0.055f), CircleShape))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(null, Modifier.padding(horizontal = 12.dp).size(20.dp), imageVector = CompoundIcons.Search())
                Input(state.query, stringResource(R.string.screen_calendar_find), Modifier.weight(1f), single = true) { state.query = it }
                if (state.query.isNotEmpty()) EventIcon(CompoundIcons.Close(), R.string.action_calendar_clear) { state.query = "" }
            }
        }
        LazyColumn {
            item {
                Text(stringResource(R.string.screen_calendar_guests) + " (" + dates.digits(state.guests.size) + ")", Modifier.padding(16.dp))
                GuestChips(state.guests.values.toList(), locked) { state.guests = state.guests - it.name }
                HorizontalDivider()
                when {
                    query.length < 3 -> Text(stringResource(R.string.screen_calendar_hint), Modifier.padding(16.dp))
                    failed -> Problem(R.string.error_calendar_network) { retry++ }
                    result == null -> CircularProgressIndicator(Modifier.padding(16.dp).size(24.dp))
                    result.isNullOrEmpty() -> Text(stringResource(R.string.screen_calendar_no_users), Modifier.padding(16.dp))
                }
            }
            items(result.orEmpty(), key = { it.name }) { guest ->
                val selected = guest.name in state.guests
                Row(Modifier.fillMaxWidth().calendarSelect(selected, enabled = guest.name != locked) {
                    state.guests = if (selected) state.guests - guest.name else state.guests + (guest.name to guest)
                }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GuestAvatar(guest)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(guest.display)
                        Text("@" + guest.name + ":" + presenter.session.substringAfter(':'), color = ElementTheme.colors.textSecondary)
                    }
                    androidx.compose.material3.Checkbox(selected, onCheckedChange = null)
                }
            }
        }
    }
}
