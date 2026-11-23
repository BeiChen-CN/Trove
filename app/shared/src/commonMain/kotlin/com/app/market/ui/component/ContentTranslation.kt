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
import com.app.market.domain.repository.TranslationRepository
import com.app.market.platform.currentSystemResourceLocale
import com.app.market.resources.Res
import com.app.market.resources.content_show_original
import com.app.market.resources.content_show_translation
import com.app.market.resources.content_translate
import com.app.market.resources.content_translation_failed
import com.app.market.resources.content_translating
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
    key(original, target) {
        val state = remember { TranslationState() }
        val scope = rememberCoroutineScope()
        Column(modifier) {
            AppTextButton(
                text = stringResource(
                    when {
                        state.loading -> Res.string.content_translating
                        state.showTranslation -> Res.string.content_show_original
                        state.translated != null -> Res.string.content_show_translation
                        else -> Res.string.content_translate
                    },
                ),
                enabled = !state.loading,
                onClick = {
                    if (state.translated != null) {
                        state.showTranslation = !state.showTranslation
                    } else if (!state.loading) {
                        state.loading = true
                        state.failed = false
                        scope.launch {
                            try {
                                state.translated = translation.translate(original, target)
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

private class TranslationState {
    var translated by mutableStateOf<String?>(null)
    var showTranslation by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)
}
