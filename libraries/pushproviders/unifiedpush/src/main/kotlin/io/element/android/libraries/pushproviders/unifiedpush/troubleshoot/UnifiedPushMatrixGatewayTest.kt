/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.pushproviders.unifiedpush.troubleshoot

import dev.zacsweers.metro.ContributesIntoSet
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.log.logger.LoggerTag
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.pushproviders.unifiedpush.R
import io.element.android.libraries.pushproviders.unifiedpush.UnifiedPushApiFactory
import io.element.android.libraries.pushproviders.unifiedpush.UnifiedPushConfig
import io.element.android.libraries.pushproviders.unifiedpush.UnifiedPushSessionPushConfigProvider
import io.element.android.libraries.troubleshoot.api.test.NotificationTroubleshootTest
import io.element.android.libraries.troubleshoot.api.test.NotificationTroubleshootTestDelegate
import io.element.android.libraries.troubleshoot.api.test.NotificationTroubleshootTestState
import io.element.android.libraries.troubleshoot.api.test.TestFilterData
import io.element.android.services.toolbox.api.strings.StringProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

private val loggerTag = LoggerTag("UnifiedPushMatrixGatewayTest", LoggerTag.PushLoggerTag)

@ContributesIntoSet(SessionScope::class)
class UnifiedPushMatrixGatewayTest(
    private val sessionId: SessionId,
    private val unifiedPushApiFactory: UnifiedPushApiFactory,
    private val coroutineDispatchers: CoroutineDispatchers,
    private val unifiedPushSessionPushConfigProvider: UnifiedPushSessionPushConfigProvider,
    private val stringProvider: StringProvider,
) : NotificationTroubleshootTest {
    override val order = 450
    private val delegate = NotificationTroubleshootTestDelegate(
        defaultName = stringProvider.getString(R.string.troubleshoot_notifications_test_unified_push_gateway_title),
        defaultDescription = stringProvider.getString(R.string.troubleshoot_notifications_test_unified_push_gateway_description),
        visibleWhenIdle = false,
        fakeDelay = NotificationTroubleshootTestDelegate.SHORT_DELAY,
    )
    override val state: StateFlow<NotificationTroubleshootTestState> = delegate.state

    override fun isRelevant(data: TestFilterData): Boolean {
        return data.currentPushProviderName == UnifiedPushConfig.NAME
    }

    override suspend fun run(coroutineScope: CoroutineScope) {
        delegate.start()
        val config = unifiedPushSessionPushConfigProvider.provide(sessionId)
        if (config == null) {
            Timber.tag(loggerTag.value).w("No UnifiedPush config for $sessionId")
            delegate.updateState(
                description = stringProvider.getString(R.string.troubleshoot_notifications_test_unified_push_gateway_no_provider),
                status = NotificationTroubleshootTestState.Status.Failure()
            )
        } else {
            val gatewayBaseUrl = config.url.removeSuffix("/_matrix/push/v1/notify")
            // Checking if the gateway is a Matrix gateway
            coroutineScope.launch(coroutineDispatchers.io) {
                val api = unifiedPushApiFactory.create(gatewayBaseUrl)
                try {
                    val discoveryResponse = api.discover()
                    if (discoveryResponse.unifiedpush.gateway == "matrix") {
                        delegate.updateState(
                            description = stringProvider.getString(R.string.troubleshoot_notifications_test_unified_push_gateway_success, config.url),
                            status = NotificationTroubleshootTestState.Status.Success
                        )
                    } else {
                        Timber.tag(loggerTag.value).w("The push gateway is not a Matrix gateway: ${discoveryResponse.unifiedpush.gateway}")
                        delegate.updateState(
                            description = stringProvider.getString(R.string.troubleshoot_notifications_test_unified_push_gateway_invalid, config.url),
                            status = NotificationTroubleshootTestState.Status.Failure()
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (throwable: Throwable) {
                    Timber.tag(loggerTag.value).e(throwable, "Failed to check the push gateway")
                    delegate.updateState(
                        description = stringProvider.getString(
                            R.string.troubleshoot_notifications_test_unified_push_gateway_error,
                            config.url,
                            throwable.localizedMessage,
                        ),
                        status = NotificationTroubleshootTestState.Status.Failure()
                    )
                }
            }
        }
    }

    override suspend fun reset() = delegate.reset()
}
