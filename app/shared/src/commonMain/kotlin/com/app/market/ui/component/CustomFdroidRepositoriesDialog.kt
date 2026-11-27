package com.app.market.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.domain.repository.CustomFdroidRepositories
import com.app.market.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun CustomFdroidRepositoriesDialog(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val repository = koinInject<CustomFdroidRepositories>()
    val entries by repository.repositories.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var fingerprint by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var syncedCount by remember { mutableStateOf<Int?>(null) }
    fun perform(block: suspend () -> Unit) {
        busy = true
        failed = false
        syncedCount = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    WindowDialog(show = true, title = stringResource(Res.string.source_fdroid_custom), onDismissRequest = { if (!busy) onDismiss() }) {
        Column(modifier) {
            if (adding) {
                TextField(value = url, onValueChange = { url = it }, label = stringResource(Res.string.fdroid_repository_url),
                    maxLines = 1, modifier = Modifier.fillMaxWidth().padding(8.dp))
                TextField(value = fingerprint, onValueChange = { fingerprint = it }, label = stringResource(Res.string.fdroid_repository_fingerprint),
                    maxLines = 1, modifier = Modifier.fillMaxWidth().padding(8.dp))
            } else if (entries.isEmpty()) {
                Text(stringResource(Res.string.fdroid_repository_summary), Modifier.padding(16.dp))
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).scrollEndHaptic().overScrollVertical()) {
                    items(entries, key = { it.url }) { entry ->
                        SwitchPreference(title = entry.url, summary = entry.fingerprint, checked = entry.enabled,
                            enabled = !busy, onCheckedChange = { checked -> perform { repository.setEnabled(entry.url, checked) } })
                        Row(Modifier.fillMaxWidth()) {
                            AppTextButton(stringResource(Res.string.fdroid_repository_sync), {
                                perform { syncedCount = repository.sync(entry.url) }
                            }, Modifier.weight(1f), enabled = !busy)
                            AppTextButton(stringResource(Res.string.fdroid_repository_remove), {
                                perform { repository.remove(entry.url) }
                            }, Modifier.weight(1f), enabled = !busy)
                        }
                    }
                }
            }
            if (busy) LoadingBox(Modifier.fillMaxWidth().heightIn(max = 64.dp))
            if (failed) Text(stringResource(Res.string.fdroid_repository_failed), Modifier.padding(16.dp))
            syncedCount?.let { Text(stringResource(Res.string.fdroid_repository_synced, it), Modifier.padding(16.dp)) }
            Row(Modifier.fillMaxWidth()) {
                AppTextButton(stringResource(Res.string.cancel), {
                    if (adding) { adding = false; failed = false } else onDismiss()
                }, Modifier.weight(1f), enabled = !busy)
                AppTextButton(
                    stringResource(if (adding) Res.string.confirm else Res.string.fdroid_repository_add),
                    onClick = {
                        if (adding) perform {
                            repository.add(url, fingerprint)
                            url = ""
                            fingerprint = ""
                            adding = false
                        } else adding = true
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !busy && (!adding || url.isNotBlank()),
                )
            }
        }
    }
}
