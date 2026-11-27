package com.app.market.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.app.market.domain.repository.SettingsBackupPreview
import com.app.market.domain.repository.SettingsBackupRepository
import com.app.market.platform.UiPlatform
import com.app.market.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.window.WindowDialog

internal class SettingsBackupFiles(val open: () -> Unit, val save: (String) -> Unit)

@Composable
internal expect fun rememberSettingsBackupFiles(
    onRead: (Result<String>?) -> Unit,
    onWrite: (Result<Unit>?) -> Unit,
): SettingsBackupFiles

@Composable
internal fun SettingsBackupDialog(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val repository = koinInject<SettingsBackupRepository>()
    val platform = koinInject<UiPlatform>()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<String, SettingsBackupPreview>?>(null) }
    var replaceConflicts by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val saved = stringResource(Res.string.settings_backup_saved)
    val restored = stringResource(Res.string.settings_backup_restored)
    val files = rememberSettingsBackupFiles(
        onRead = { result ->
            scope.launch {
                try {
                    if (result != null) {
                        val text = result.getOrThrow()
                        pending = text to repository.preview(text)
                        replaceConflicts = false
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    error = true
                } finally {
                    busy = false
                }
            }
        },
        onWrite = { result ->
            busy = false
            result?.fold(onSuccess = { platform.showToast(saved) }, onFailure = { error = true })
        },
    )
    val choice = pending
    WindowDialog(show = true, title = stringResource(Res.string.settings_backup), onDismissRequest = { if (!busy) onDismiss() }) {
        Column(modifier) {
            Text(
                text = if (choice == null) stringResource(Res.string.settings_backup_summary) else stringResource(
                    Res.string.settings_backup_preview, choice.second.additions, choice.second.conflicts,
                ),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (error) Text(stringResource(Res.string.settings_backup_failed), Modifier.padding(16.dp))
            if (choice != null && choice.second.conflicts > 0) {
                SwitchPreference(
                    title = stringResource(Res.string.settings_backup_replace),
                    checked = replaceConflicts,
                    onCheckedChange = { replaceConflicts = it },
                    enabled = !busy,
                )
            }
            if (choice == null) {
                Row(Modifier.fillMaxWidth()) {
                    AppTextButton(stringResource(Res.string.settings_backup_import), {
                        error = false
                        busy = true
                        files.open()
                    }, Modifier.weight(1f), enabled = !busy)
                    AppTextButton(stringResource(Res.string.settings_backup_export), {
                        error = false
                        busy = true
                        scope.launch {
                            try {
                                files.save(repository.export())
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                error = true
                                busy = false
                            }
                        }
                    }, Modifier.weight(1f), enabled = !busy)
                }
            } else {
                AppTextButton(
                    stringResource(Res.string.settings_backup_import),
                    onClick = {
                        error = false
                        busy = true
                        scope.launch {
                            try {
                                repository.restore(choice.first, replaceConflicts)
                                platform.showToast(restored)
                                pending = null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                error = true
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy && (choice.second.additions > 0 || replaceConflicts),
                )
            }
            AppTextButton(stringResource(Res.string.cancel), { if (choice == null) onDismiss() else pending = null },
                Modifier.fillMaxWidth(), enabled = !busy)
        }
    }
}
