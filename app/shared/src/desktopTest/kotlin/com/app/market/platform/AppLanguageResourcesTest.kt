package com.app.market.platform

import com.app.market.domain.model.preference.AppLanguage
import com.app.market.domain.repository.AppLanguageRepository
import com.app.market.resources.Res
import com.app.market.resources.github_repository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class AppLanguageResourcesTest {
    @Test
    fun resolvesTheSelectedLanguageWithoutChangingTheProcessLocale() = runBlocking {
        val preference = object : AppLanguageRepository {
            override val language = MutableStateFlow<AppLanguage?>(AppLanguage.SYSTEM)
            override fun setLanguage(language: AppLanguage) { this.language.value = language }
        }
        val processLocale = java.util.Locale.getDefault()
        val strings = AppStrings(preference)
        val expected = mapOf(
            AppLanguage.SIMPLIFIED_CHINESE to "GitHub 仓库",
            AppLanguage.TRADITIONAL_CHINESE_TAIWAN to "GitHub 倉庫",
            AppLanguage.TRADITIONAL_CHINESE_HONG_KONG to "GitHub 儲存庫",
            AppLanguage.ENGLISH to "GitHub repository",
        )
        for ((language, name) in expected) {
            preference.setLanguage(language)
            assertEquals(name, strings.getString(Res.string.github_repository))
        }
        assertEquals(processLocale, java.util.Locale.getDefault())
    }
}
