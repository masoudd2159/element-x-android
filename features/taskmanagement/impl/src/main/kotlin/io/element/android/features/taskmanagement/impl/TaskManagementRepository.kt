/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.taskmanagement.impl

import dev.zacsweers.metro.Inject
import poopak.android.auth.PoopakJwtRepository

@Inject
class TaskManagementRepository(private val repository: PoopakJwtRepository) {
    internal suspend fun authenticate(config: TaskManagementConfig, matrixToken: String): TaskManagementAuth {
        val jwt = repository.authenticate(config.backend, matrixToken)
        return TaskManagementAuth(config, jwt.jwt, jwt.expiresAtMillis)
    }
}

// Identity is significant: a renewed JWT must always create a new document and browsing context.
class TaskManagementAuth internal constructor(
    internal val config: TaskManagementConfig,
    internal val jwt: String,
    internal val expiresAtMillis: Long?,
)
