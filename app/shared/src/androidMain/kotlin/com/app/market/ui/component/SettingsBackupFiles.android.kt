package com.app.market.ui.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.app.market.domain.repository.SettingsBackupMaxBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberSettingsBackupFiles(
    onRead: (Result<String>?) -> Unit,
    onWrite: (Result<Unit>?) -> Unit,
): SettingsBackupFiles {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<String?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        scope.launch {
            onRead(uri?.let {
                withContext(Dispatchers.IO) {
                    runCatching {
                        requireNotNull(resolver.openInputStream(uri)).use { input ->
                            val bytes = ByteArray(SettingsBackupMaxBytes + 1)
                            var count = 0
                            while (count < bytes.size) {
                                val read = input.read(bytes, count, bytes.size - count)
                                if (read < 0) break
                                count += read
                            }
                            require(count <= SettingsBackupMaxBytes)
                            bytes.decodeToString(endIndex = count, throwOnInvalidSequence = true)
                        }
                    }
                }
            })
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pending
        pending = null
        scope.launch {
            onWrite(if (uri == null || text == null) null else withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(text.encodeToByteArray()) }
                }
            })
        }
    }
    return SettingsBackupFiles(
        open = { runCatching { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }.onFailure { onRead(Result.failure(it)) } },
        save = { text ->
            pending = text
            runCatching { save.launch("trove-settings.json") }.onFailure {
                pending = null
                onWrite(Result.failure(it))
            }
        },
    )
}
