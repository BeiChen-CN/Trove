package com.app.market.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.domain.repository.DiagnosticLogFileKiB
import com.app.market.domain.repository.DiagnosticLogRepository
import com.app.market.domain.repository.DiagnosticLogRetentionDays
import com.app.market.domain.repository.DiagnosticLogTotalMiB
import com.app.market.platform.UiPlatform
import com.app.market.resources.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun LogSettingsDialog(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val repository = koinInject<DiagnosticLogRepository>()
    val platform = koinInject<UiPlatform>()
    val state by repository.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val cleared = stringResource(Res.string.diagnostic_logs_cleared)
    val error = stringResource(Res.string.diagnostic_logs_error)
    fun runAction(action: suspend () -> Unit) {
        busy = true
        scope.launch {
            try {
                action()
            } finally {
                busy = false
            }
        }
    }
    WindowDialog(
        show = true,
        title = stringResource(Res.string.diagnostic_logs),
        onDismissRequest = { if (!busy) onDismiss() },
    ) {
        Column(modifier) {
            Column(Modifier.weight(1f, fill = false).heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                SwitchPreference(
                    title = stringResource(Res.string.diagnostic_logs_record),
                    summary = stringResource(Res.string.diagnostic_logs_privacy),
                    checked = state.enabled,
                    enabled = state.ready && !busy,
                    onCheckedChange = { enabled ->
                        runAction { if (!repository.setEnabled(enabled)) platform.showToast(error) }
                    },
                )
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    if (state.storageError) {
                        Text(error)
                    } else if (state.ready) {
                        Text(stringResource(Res.string.diagnostic_logs_usage, state.sizeBytes, DiagnosticLogTotalMiB))
                    }
                    Text(
                        stringResource(Res.string.diagnostic_logs_retention, DiagnosticLogFileKiB, DiagnosticLogRetentionDays),
                        modifier = Modifier.padding(top = 8.dp),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                    )
                }
            }
            Row(Modifier.fillMaxWidth()) {
                AppTextButton(
                    stringResource(Res.string.diagnostic_logs_clear),
                    onClick = { runAction { platform.showToast(if (repository.clear()) cleared else error) } },
                    modifier = Modifier.weight(1f),
                    enabled = !busy && (state.sizeBytes > 0 || state.storageError),
                )
                AppTextButton(stringResource(Res.string.confirm), onDismiss, Modifier.weight(1f), enabled = !busy)
            }
        }
    }
}
