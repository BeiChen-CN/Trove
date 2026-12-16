package com.app.market.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.domain.repository.DeviceLoginStart
import com.app.market.domain.repository.ReleaseTokenRepository
import com.app.market.resources.*
import com.app.market.viewmodel.runCatchingCancellable
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun GitHubLoginDialog(
    repository: ReleaseTokenRepository,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by repository.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var quota by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var deviceStart by remember { mutableStateOf<DeviceLoginStart?>(null) }
    var waitedSeconds by remember { mutableStateOf(0) }

    LaunchedEffect(state.initialized, state.login) {
        if (state.initialized) quota = repository.quota()
    }
    // 设备码显示后只启动一次轮询。切换到浏览器不打断等待，关闭弹窗时自动取消。
    val device = deviceStart
    LaunchedEffect(device) {
        if (device == null) return@LaunchedEffect
        waitedSeconds = 0
        runCatchingCancellable { repository.awaitDeviceApproval(device) { waitedSeconds = it } }
            .onSuccess { onDismissRequest() }
            .onFailure {
                deviceStart = null
                error = Res.string.github_device_failed
            }
    }

    fun submit(failure: StringResource, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            runCatchingCancellable { action() }.onFailure { error = failure }
            busy = false
        }
    }

    WindowDialog(show = true, title = stringResource(Res.string.github_login), onDismissRequest = onDismissRequest) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 360.dp).weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (device != null) {
                    Text(stringResource(Res.string.github_device_step_input, device.verifyUrl))
                    SelectionContainer {
                        Text(device.userCode, style = MiuixTheme.textStyles.headline1, fontWeight = FontWeight.Bold,
                            color = MiuixTheme.colorScheme.primary)
                    }
                    Text(stringResource(Res.string.github_device_step_waiting, waitedSeconds),
                        style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                } else {
                    if (state.loggedIn) {
                        Text(stringResource(Res.string.github_login_signed_in, state.login), color = MiuixTheme.colorScheme.primary)
                    }
                    quota?.let { (remaining, limit) ->
                        Text(stringResource(Res.string.github_token_remaining, remaining, limit),
                            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                    AppTextButton(
                        text = stringResource(Res.string.github_device_login),
                        modifier = Modifier.fillMaxWidth(), enabled = !busy,
                        onClick = {
                            submit(Res.string.github_device_failed) {
                                deviceStart = repository.startDeviceLogin()
                                text = ""
                            }
                        },
                    )
                    Text(stringResource(Res.string.github_token_hint), style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    TextField(
                        value = text, onValueChange = { text = it.trim(); error = null },
                        modifier = Modifier.fillMaxWidth(), label = stringResource(Res.string.github_token_placeholder),
                        singleLine = true, enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = remember { PasswordVisualTransformation() },
                    )
                    if (state.loggedIn) {
                        AppTextButton(
                            text = stringResource(Res.string.github_logout), modifier = Modifier.fillMaxWidth(), enabled = !busy,
                            onClick = {
                                submit(Res.string.github_logout_failed) {
                                    repository.logout()
                                    onDismissRequest()
                                }
                            },
                        )
                    }
                }
            }
            if (busy) Text(stringResource(Res.string.loading), style = MiuixTheme.textStyles.footnote1)
            error?.let { Text(stringResource(it), color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.footnote1) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppTextButton(stringResource(Res.string.cancel), onDismissRequest, Modifier.weight(1f))
                if (device != null) {
                    AppTextButton(
                        text = stringResource(Res.string.github_open_browser), modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        onClick = {
                            error = null
                            runCatchingCancellable { uriHandler.openUri(device.verifyUrl) }
                                .onFailure { error = Res.string.open_link_failed }
                        },
                    )
                } else {
                    AppTextButton(
                        text = stringResource(Res.string.confirm), modifier = Modifier.weight(1f),
                        enabled = !busy && text.isNotBlank(), colors = ButtonDefaults.textButtonColorsPrimary(),
                        onClick = {
                            submit(Res.string.github_token_failed) {
                                repository.login(text)
                                onDismissRequest()
                            }
                        },
                    )
                }
            }
        }
    }
}
