package com.app.market.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.domain.repository.TranslationProvider
import com.app.market.domain.repository.TranslationRepository
import com.app.market.domain.repository.isValidTranslationEndpoint
import com.app.market.platform.UiPlatform
import com.app.market.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.RadioButtonLocation
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun TranslationSettingsDialog(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val repository = koinInject<TranslationRepository>()
    val platform = koinInject<UiPlatform>()
    val settings by repository.settings.collectAsStateWithLifecycle(null)
    val saved = settings ?: return
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf(saved.provider) }
    var region by remember { mutableStateOf(saved.region) }
    var endpoint by remember { mutableStateOf(saved.endpoint) }
    var model by remember { mutableStateOf(saved.model) }
    // 不在界面恢复已保存的密钥，也不跨服务或地址复用输入中的密钥。
    var apiKey by remember(provider, endpoint) { mutableStateOf("") }
    var forget by remember(provider) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val microsoft = provider == TranslationProvider.MICROSOFT
    val ai = provider == TranslationProvider.AI
    val hasKey = (microsoft && saved.hasMicrosoftKey) || (ai && saved.hasAiKey)
    val canReuse = hasKey && (!ai || endpoint.trim() == saved.endpoint)
    val validEndpoint = !ai || isValidTranslationEndpoint(endpoint.trim())
    val ready = provider == TranslationProvider.GOOGLE || forget ||
        ((canReuse || apiKey.isNotBlank()) && validEndpoint && (!ai || model.isNotBlank()))
    val success = stringResource(Res.string.translation_saved)
    val field = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
    WindowDialog(
        show = true,
        title = stringResource(Res.string.translation_settings),
        onDismissRequest = { if (!busy) onDismiss() },
    ) {
        Column(modifier) {
            Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).scrollEndHaptic().overScrollVertical()
                .verticalScroll(rememberScrollState())) {
                TranslationProvider.entries.forEach { option ->
                    RadioButtonPreference(
                        title = translationProviderName(option),
                        selected = provider == option,
                        radioButtonLocation = RadioButtonLocation.End,
                        onClick = { if (!busy) { provider = option; error = false } },
                    )
                }
                Text(
                    text = stringResource(when {
                        forget -> Res.string.translation_forget_hint
                        microsoft -> Res.string.translation_microsoft_hint
                        ai -> Res.string.translation_ai_hint
                        else -> Res.string.translation_google_hint
                    }),
                    modifier = field,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                if (microsoft && !forget) {
                    TextField(region, { region = it }, field, singleLine = true, enabled = !busy,
                        label = stringResource(Res.string.translation_region))
                }
                if (ai && !forget) {
                    TextField(endpoint, { endpoint = it }, field, singleLine = true, enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        label = stringResource(Res.string.translation_endpoint))
                    if (endpoint.isNotBlank() && !validEndpoint) {
                        Text(stringResource(Res.string.translation_endpoint_invalid), field,
                            color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.footnote1)
                    }
                    TextField(model, { model = it }, field, singleLine = true, enabled = !busy,
                        label = stringResource(Res.string.translation_model))
                }
                if ((microsoft || ai) && !forget) {
                    TextField(
                        value = apiKey,
                        onValueChange = { apiKey = it.trim() },
                        modifier = field,
                        label = stringResource(if (canReuse) Res.string.translation_key_saved else Res.string.translation_key),
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = remember { PasswordVisualTransformation() },
                    )
                    Text(stringResource(Res.string.translation_key_hint), field,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary, style = MiuixTheme.textStyles.footnote1)
                    if (hasKey) {
                        AppTextButton(stringResource(Res.string.translation_forget), { forget = true },
                            Modifier.fillMaxWidth(), enabled = !busy)
                    }
                }
            }
            if (error) Text(stringResource(Res.string.translation_save_failed), field, color = MiuixTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth()) {
                AppTextButton(stringResource(Res.string.cancel), { if (forget) forget = false else onDismiss() },
                    Modifier.weight(1f), enabled = !busy)
                AppTextButton(
                    text = stringResource(if (forget) Res.string.delete else Res.string.save),
                    modifier = Modifier.weight(1f),
                    enabled = !busy && ready,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = {
                        busy = true
                        error = false
                        scope.launch {
                            try {
                                if (forget) repository.forget(provider)
                                else repository.configure(provider, apiKey, region, endpoint, model)
                                platform.showToast(success)
                                onDismiss()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                error = true
                            } finally {
                                busy = false
                            }
                        }
                    },
                )
            }
        }
    }
}
