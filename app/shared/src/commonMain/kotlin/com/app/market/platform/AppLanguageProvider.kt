// Compose 1.12.0 尚未公开覆盖资源环境的 API，版本依赖集中在此文件。
@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")
@file:OptIn(org.jetbrains.compose.resources.InternalResourceApi::class)

package com.app.market.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.text.intl.Locale
import com.app.market.domain.model.preference.AppLanguage
import com.app.market.domain.repository.AppLanguageRepository
import org.jetbrains.compose.resources.ComposeEnvironment
import org.jetbrains.compose.resources.LanguageQualifier
import org.jetbrains.compose.resources.LocalComposeEnvironment
import org.jetbrains.compose.resources.RegionQualifier
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.ScriptQualifier
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.getSystemResourceEnvironment

@Composable
fun AppLanguageProvider(language: AppLanguage, content: @Composable () -> Unit) {
    val parent = LocalComposeEnvironment.current
    val environment = remember(parent, language) { AppComposeEnvironment(parent, language) }
    CompositionLocalProvider(LocalComposeEnvironment provides environment, content = content)
}

private class AppComposeEnvironment(
    private val parent: ComposeEnvironment,
    private val language: AppLanguage,
) : ComposeEnvironment {
    @Composable
    override fun rememberEnvironment(): ResourceEnvironment {
        val base = parent.rememberEnvironment()
        val systemLocale = currentSystemResourceLocale()
        return remember(base, language, systemLocale) { base.withAppLanguage(language, systemLocale) }
    }
}

@Composable
internal expect fun currentSystemResourceLocale(): Locale

class AppStrings(private val preferences: AppLanguageRepository? = null) {
    suspend fun getString(resource: StringResource, vararg args: Any): String {
        val environment = getSystemResourceEnvironment().withAppLanguage(preferences?.language?.value ?: AppLanguage.SYSTEM)
        return if (args.isEmpty()) getString(environment, resource) else getString(environment, resource, *args)
    }
}

private fun ResourceEnvironment.withAppLanguage(language: AppLanguage, systemLocale: Locale? = null): ResourceEnvironment {
    val locale = language.languageTag?.let(::Locale) ?: systemLocale
    val languageCode = locale?.language ?: this.language.language
    val scriptCode = locale?.script ?: script.script
    val regionCode = locale?.region ?: region.region
    return ResourceEnvironment(
        LanguageQualifier(languageCode),
        ScriptQualifier(scriptCode),
        RegionQualifier(regionCode),
        theme,
        density,
    )
}
