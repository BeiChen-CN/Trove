package com.app.market.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.app.market.domain.repository.SettingsBackupMaxBytes
import com.app.market.resources.Res
import com.app.market.resources.settings_backup_export
import com.app.market.resources.settings_backup_import
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.awt.EventQueue
import java.awt.Dialog
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.io.File

@Composable
internal actual fun rememberSettingsBackupFiles(
    onRead: (Result<String>?) -> Unit,
    onWrite: (Result<Unit>?) -> Unit,
): SettingsBackupFiles {
    val scope = rememberCoroutineScope()
    val importTitle = stringResource(Res.string.settings_backup_import)
    val exportTitle = stringResource(Res.string.settings_backup_export)
    return SettingsBackupFiles(
        open = {
            // 原生模态框会运行嵌套 AWT 事件循环，先退出 Compose 的点击事件分发。
            EventQueue.invokeLater {
                val selected = runCatching { chooseFile(importTitle, FileDialog.LOAD) }
                scope.launch {
                    onRead(selected.fold(onSuccess = { file ->
                        file?.let { withContext(Dispatchers.IO) {
                            runCatching {
                                val bytes = file.inputStream().use { it.readNBytes(SettingsBackupMaxBytes + 1) }
                                require(bytes.size <= SettingsBackupMaxBytes)
                                bytes.decodeToString(throwOnInvalidSequence = true)
                            }
                        } }
                    }, onFailure = { Result.failure(it) }))
                }
            }
        },
        save = { text ->
            EventQueue.invokeLater {
                val selected = runCatching { chooseFile(exportTitle, FileDialog.SAVE) }
                scope.launch {
                    onWrite(selected.fold(onSuccess = { file ->
                        file?.let { withContext(Dispatchers.IO) { runCatching { file.writeText(text) } } }
                    }, onFailure = { Result.failure(it) }))
                }
            }
        },
    )
}

private fun chooseFile(title: String, mode: Int): File? {
    val window = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
    val dialog = if (window is Dialog) FileDialog(window, title, mode) else FileDialog(window as? Frame, title, mode)
    return try {
        if (mode == FileDialog.SAVE) dialog.file = "trove-settings.json"
        dialog.isVisible = true
        dialog.files.firstOrNull()
    } finally {
        dialog.dispose()
    }
}
