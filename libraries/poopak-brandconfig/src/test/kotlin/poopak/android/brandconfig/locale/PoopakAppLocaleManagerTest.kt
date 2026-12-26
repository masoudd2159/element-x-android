/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package poopak.android.brandconfig.locale

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import android.view.View
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@Config(sdk = [28, 32, 33, 36], qualifiers = "en-rGB")
class PoopakAppLocaleManagerTest : RobolectricTest() {
    @Test
    fun `fresh launch localizes an English context before rendering`() {
        val base = contextWithLocale("en-GB")
        PoopakAppLocaleManager.localizedApplicationContext(base)
        DefaultLocaleInitializer().create(base)
        val localized = PoopakAppLocaleManager.localizedContext(base)

        assertThat(localized.resources.configuration.locales[0].language).isEqualTo("fa")
        assertThat(localized.resources.configuration.layoutDirection).isEqualTo(View.LAYOUT_DIRECTION_RTL)
        assertThat(PoopakAppLocaleManager.currentApplicationLocale(base)).isEqualTo(PoopakApplicationLocale.Language("fa"))

        // The activity can still receive an English base context after application initialization.
        val activityContext = PoopakAppLocaleManager.localizedContext(contextWithLocale("en-GB"))
        assertThat(activityContext.resources.configuration.locales[0].language).isEqualTo("fa")
        assertThat(activityContext.resources.configuration.layoutDirection).isEqualTo(View.LAYOUT_DIRECTION_RTL)
    }

    @Test
    fun `explicit English survives repeated initialization`() {
        val base = contextWithLocale("en-GB")
        PoopakAppLocaleManager.localizedContext(base)
        PoopakAppLocaleManager.setApplicationLanguage(base, "en")

        val localized = PoopakAppLocaleManager.localizedContext(contextWithLocale("fa"))

        assertThat(localized.resources.configuration.locales[0].language).isEqualTo("en")
        assertThat(localized.resources.configuration.layoutDirection).isEqualTo(View.LAYOUT_DIRECTION_LTR)
        assertThat(PoopakAppLocaleManager.currentApplicationLocale(base)).isEqualTo(PoopakApplicationLocale.Language("en"))
    }

    @Test
    fun `System default survives repeated initialization`() {
        val base = contextWithLocale("en-GB")
        PoopakAppLocaleManager.localizedContext(base)
        PoopakAppLocaleManager.useSystemLanguage(base)

        assertThat(PoopakAppLocaleManager.localizedContext(base)).isSameInstanceAs(base)
        assertThat(PoopakAppLocaleManager.currentApplicationLocale(base)).isEqualTo(PoopakApplicationLocale.SystemDefault)
    }

    @Config(sdk = [33, 36])
    @Test
    fun `native language and System default changes remain authoritative`() {
        val base = contextWithLocale("en-GB")
        PoopakAppLocaleManager.localizedContext(base)
        val localeManager = base.getSystemService(LocaleManager::class.java)
        assertThat(localeManager.applicationLocales.toLanguageTags()).isEqualTo("fa")

        localeManager.applicationLocales = LocaleList.forLanguageTags("en")
        assertThat(PoopakAppLocaleManager.currentApplicationLocale(base)).isEqualTo(PoopakApplicationLocale.Language("en"))
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        assertThat(PoopakAppLocaleManager.currentApplicationLocale(base)).isEqualTo(PoopakApplicationLocale.SystemDefault)
        assertThat(localeManager.applicationLocales.isEmpty).isTrue()
    }

    @Config(sdk = [33, 36])
    @Test
    fun `native context already in Persian is reused`() {
        val base = contextWithLocale("fa")

        assertThat(PoopakAppLocaleManager.localizedContext(base)).isSameInstanceAs(base)
    }

    @Config(sdk = [33, 36])
    @Test
    fun `native context fallback keeps app and device locale order`() {
        val base = contextWithLocale("en-GB")
        val localeManager = base.getSystemService(LocaleManager::class.java)
        localeManager.applicationLocales = LocaleList.forLanguageTags("fa,de")

        val localized = PoopakAppLocaleManager.localizedContext(base)

        val locales = localized.resources.configuration.locales
        assertThat(locales[0].language).isEqualTo("fa")
        assertThat(locales[1].language).isEqualTo("de")
        assertThat(locales[2]).isEqualTo(localeManager.systemLocales[0])
    }

    @Config(sdk = [33, 36])
    @Test
    fun `native application context stays platform managed while activity context is localized`() {
        val base = contextWithLocale("en-GB")

        assertThat(PoopakAppLocaleManager.localizedApplicationContext(base)).isSameInstanceAs(base)
        assertThat(PoopakAppLocaleManager.localizedContext(base).resources.configuration.locales[0].language).isEqualTo("fa")
        assertThat(base.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags()).isEqualTo("fa")
    }

    private fun contextWithLocale(languageTag: String): Context {
        return RuntimeEnvironment.getApplication().createConfigurationContext(
            Configuration().apply { setLocale(Locale.forLanguageTag(languageTag)) },
        )
    }
}
