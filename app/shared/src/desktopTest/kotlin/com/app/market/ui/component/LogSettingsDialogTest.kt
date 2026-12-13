package com.app.market.ui.component

import com.app.market.domain.model.preference.AppLanguage
import com.app.market.domain.repository.AppLanguageRepository
import com.app.market.platform.AppStrings
import com.app.market.resources.Res
import com.app.market.resources.diagnostic_logs_retention
import com.app.market.resources.diagnostic_logs_usage
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

class LogSettingsDialogTest {
    @Test
    fun storageAndRetentionPreserveUnitsAndArgumentOrderAcrossLocales() = runBlocking {
        val settings = object : AppLanguageRepository {
            override val language = MutableStateFlow<AppLanguage?>(AppLanguage.SYSTEM)
            override fun setLanguage(language: AppLanguage) { this.language.value = language }
        }
        val strings = AppStrings(settings)
        for ((language, bytes) in mapOf(
            AppLanguage.ENGLISH to "43 B",
            AppLanguage.SIMPLIFIED_CHINESE to "43 字节",
            AppLanguage.TRADITIONAL_CHINESE_TAIWAN to "43 位元組",
            AppLanguage.TRADITIONAL_CHINESE_HONG_KONG to "43 位元組",
        )) {
            settings.setLanguage(language)
            val usage = strings.getString(Res.string.diagnostic_logs_usage, 43L, 2)
            assertContains(usage, bytes)
            assertTrue(usage.indexOf("2 MiB") > usage.indexOf(bytes))
            val policy = strings.getString(Res.string.diagnostic_logs_retention, 256, 9)
            assertContains(policy, "256 KiB")
            assertContains(policy, if (language == AppLanguage.ENGLISH) "9 days" else "9 天")
        }
    }
}
