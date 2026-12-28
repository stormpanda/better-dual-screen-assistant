package com.stormpanda.betterdualscreenassistant.system

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import com.stormpanda.betterdualscreenassistant.R
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class LocaleHelperTest {

    @Test
    fun `matchLocaleTag distinguishes regional variants like zh-TW and zh-CN without prefix collisions`() {
        val bilingualChinese = listOf("en", "zh-TW", "zh-CN")

        assertEquals("en", AppLanguage.matchLocaleTag(Locale.forLanguageTag("en"), bilingualChinese))
        assertEquals("en", AppLanguage.matchLocaleTag(Locale.forLanguageTag("en-US"), bilingualChinese))
        assertEquals("zh-TW", AppLanguage.matchLocaleTag(Locale.forLanguageTag("zh-TW"), bilingualChinese))
        assertEquals("zh-TW", AppLanguage.matchLocaleTag(Locale.forLanguageTag("zh-Hant-TW"), bilingualChinese))
        assertEquals("zh-TW", AppLanguage.matchLocaleTag(Locale.forLanguageTag("zh-Hant"), bilingualChinese))
        assertEquals("zh-CN", AppLanguage.matchLocaleTag(Locale.forLanguageTag("zh-CN"), bilingualChinese))
        assertEquals("zh-CN", AppLanguage.matchLocaleTag(Locale.forLanguageTag("zh-Hans-CN"), bilingualChinese))
        assertEquals("zh-CN", AppLanguage.matchLocaleTag(Locale.forLanguageTag("zh-Hans"), bilingualChinese))

        // zh-CN must NOT spuriously match zh-TW when only zh-TW is bundled
        val onlyTraditionalChinese = listOf("en", "zh-TW")
        assertNull(AppLanguage.matchLocaleTag(Locale.forLanguageTag("zh-CN"), onlyTraditionalChinese))
        assertNull(AppLanguage.matchLocaleTag(Locale.forLanguageTag("zh-Hans"), onlyTraditionalChinese))
        assertEquals("zh-TW", AppLanguage.matchLocaleTag(Locale.forLanguageTag("zh-TW"), onlyTraditionalChinese))
        assertNull(AppLanguage.matchLocaleTag(Locale.forLanguageTag("de-DE"), onlyTraditionalChinese))
    }

    @Test
    fun `matchLocaleTag normalizes legacy Android ISO-639 codes like iw and in to modern BCP-47 tags`() {
        val candidates = listOf("en", "he", "id", "yi")
        @Suppress("DEPRECATION")
        val legacyHebrew = Locale("iw", "IL")
        @Suppress("DEPRECATION")
        val legacyIndonesian = Locale("in", "ID")
        @Suppress("DEPRECATION")
        val legacyYiddish = Locale("ji")

        assertEquals("he", AppLanguage.matchLocaleTag(legacyHebrew, candidates))
        assertEquals("id", AppLanguage.matchLocaleTag(legacyIndonesian, candidates))
        assertEquals("yi", AppLanguage.matchLocaleTag(legacyYiddish, candidates))
    }

    @Test
    fun `fromLocaleList resolves empty null English and unsupported tags cleanly`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLocaleList(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLocaleList(LocaleList.getEmptyLocaleList()))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("en")))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("en-US")))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("ja-JP")))
    }

    @Test
    fun `fromLocaleList distinguishes Traditional and Simplified Chinese by region and script`() {
        assertEquals(AppLanguage.TRADITIONAL_CHINESE, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh-TW")))
        assertEquals(AppLanguage.TRADITIONAL_CHINESE, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh-Hant-TW")))
        assertEquals(AppLanguage.TRADITIONAL_CHINESE, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh-Hant")))
        assertEquals(AppLanguage.SIMPLIFIED_CHINESE, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh-CN")))
        assertEquals(AppLanguage.SIMPLIFIED_CHINESE, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh-Hans-CN")))
        assertEquals(AppLanguage.SIMPLIFIED_CHINESE, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh-Hans")))
    }

    @Test
    fun `Chinese locale overrides resolve the corresponding Android resources`() {
        val app = RuntimeEnvironment.getApplication()
        fun languageLabel(tag: String): String {
            val config = Configuration(app.resources.configuration).apply {
                setLocales(LocaleList.forLanguageTags(tag))
            }
            return app.createConfigurationContext(config).getString(R.string.settings_language)
        }

        assertEquals("语言", languageLabel("zh-CN"))
        assertEquals("语言", languageLabel("zh-Hans-CN"))
        assertEquals("語言", languageLabel("zh-TW"))
        assertEquals("語言", languageLabel("zh-Hant-TW"))
    }

    @Test
    fun `hasSelectableTranslations is true when multiple languages are bundled`() {
        assertTrue(AppLanguage.hasSelectableTranslations)
    }

    @Test
    fun `fromLocaleList resolves Russian tags to RUSSIAN`() {
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("ru")))
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("ru-RU")))
    }

    @Test
    fun `fromLocaleList resolves Korean tags to KOREAN`() {
        assertEquals(AppLanguage.KOREAN, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("ko")))
        assertEquals(AppLanguage.KOREAN, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("ko-KR")))
    }

    @Test
    fun `LocaleHelper delegates currentLanguage and applyLanguage to Android 13 LocaleManager`() {
        val mockLocaleManager = mockk<LocaleManager>(relaxed = true)
        val mockContext = mockk<Context>()
        every { mockContext.getSystemService(LocaleManager::class.java) } returns mockLocaleManager
        every { mockLocaleManager.applicationLocales } returnsMany listOf(
            LocaleList.forLanguageTags("zh-TW"),
            LocaleList.forLanguageTags("zh-CN"),
            LocaleList.forLanguageTags("ru"),
            LocaleList.forLanguageTags("ko")
        )

        assertEquals(AppLanguage.TRADITIONAL_CHINESE, LocaleHelper.currentLanguage(mockContext))
        assertEquals(AppLanguage.SIMPLIFIED_CHINESE, LocaleHelper.currentLanguage(mockContext))
        assertEquals(AppLanguage.RUSSIAN, LocaleHelper.currentLanguage(mockContext))
        assertEquals(AppLanguage.KOREAN, LocaleHelper.currentLanguage(mockContext))

        LocaleHelper.applyLanguage(mockContext, AppLanguage.SYSTEM)
        verify(exactly = 1) {
            mockLocaleManager.applicationLocales = LocaleList.getEmptyLocaleList()
        }

        LocaleHelper.applyLanguage(mockContext, AppLanguage.ENGLISH)
        verify(exactly = 1) {
            mockLocaleManager.applicationLocales = LocaleList.forLanguageTags("en")
        }

        LocaleHelper.applyLanguage(mockContext, AppLanguage.TRADITIONAL_CHINESE)
        verify(exactly = 1) {
            mockLocaleManager.applicationLocales = LocaleList.forLanguageTags("zh-TW")
        }

        LocaleHelper.applyLanguage(mockContext, AppLanguage.SIMPLIFIED_CHINESE)
        verify(exactly = 1) {
            mockLocaleManager.applicationLocales = LocaleList.forLanguageTags("zh-CN")
        }

        LocaleHelper.applyLanguage(mockContext, AppLanguage.RUSSIAN)
        verify(exactly = 1) {
            mockLocaleManager.applicationLocales = LocaleList.forLanguageTags("ru")
        }

        LocaleHelper.applyLanguage(mockContext, AppLanguage.KOREAN)
        verify(exactly = 1) {
            mockLocaleManager.applicationLocales = LocaleList.forLanguageTags("ko")
        }
    }
}
