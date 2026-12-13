package com.app.market.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.domain.repository.AppLanguageRepository
import com.app.market.domain.repository.TranslationProvider
import com.app.market.domain.repository.TranslationRepository
import com.app.market.platform.currentSystemResourceLocale
import com.app.market.resources.Res
import com.app.market.resources.content_show_original
import com.app.market.resources.content_show_translation
import com.app.market.resources.content_translate
import com.app.market.resources.content_translation_failed
import com.app.market.resources.content_translating
import com.app.market.resources.loading
import com.app.market.resources.translation_ai
import com.app.market.resources.translation_google
import com.app.market.resources.translation_microsoft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ContentTranslation(
    original: String,
    modifier: Modifier = Modifier,
    content: @Composable (String) -> Unit,
) {
    val preferences = koinInject<AppLanguageRepository>()
    val translation = koinInject<TranslationRepository>()
    val settings by translation.settings.collectAsStateWithLifecycle(null)
    val language by preferences.language.collectAsStateWithLifecycle()
    val locale = currentSystemResourceLocale()
    val target = when (language?.languageTag) {
        "zh-Hans-CN" -> "zh-CN"
        "zh-Hant-TW", "zh-Hant-HK" -> "zh-TW"
        "en" -> "en"
        else -> if (locale.language == "zh") {
            if (locale.script == "Hant" || locale.region in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
        } else {
            locale.language.takeIf { it.length in 2..3 && it != "und" } ?: "en"
        }
    }
    val active = settings
    key(original, target, active) {
        val state = remember { TranslationState() }
        val scope = rememberCoroutineScope()
        Column(modifier) {
            AppTextButton(
                text = when {
                    active == null -> stringResource(Res.string.loading)
                    state.loading -> stringResource(Res.string.content_translating)
                    state.showTranslation -> stringResource(Res.string.content_show_original)
                    state.translated != null -> stringResource(Res.string.content_show_translation)
                    else -> stringResource(Res.string.content_translate, translationProviderName(active.provider))
                },
                enabled = active != null && !state.loading,
                onClick = {
                    if (active == null) return@AppTextButton
                    if (state.translated != null) {
                        state.showTranslation = !state.showTranslation
                    } else if (!state.loading) {
                        state.loading = true
                        state.failed = false
                        scope.launch {
                            try {
                                state.translated = translation.translate(original, target, active)
                                state.showTranslation = true
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                state.failed = true
                            } finally {
                                state.loading = false
                            }
                        }
                    }
                },
            )
            if (state.failed) {
                Text(
                    text = stringResource(Res.string.content_translation_failed),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.error,
                )
            }
            content(if (state.showTranslation) state.translated ?: original else original)
        }
    }
}

@Composable
internal fun translationProviderName(provider: TranslationProvider) = stringResource(
    when (provider) {
        TranslationProvider.GOOGLE -> Res.string.translation_google
        TranslationProvider.MICROSOFT -> Res.string.translation_microsoft
        TranslationProvider.AI -> Res.string.translation_ai
    },
)

private class TranslationState {
    var translated by mutableStateOf<String?>(null)
    var showTranslation by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)
}
