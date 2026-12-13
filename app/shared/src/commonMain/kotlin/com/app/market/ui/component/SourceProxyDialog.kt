package com.app.market.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.repository.ProxyProtocol
import com.app.market.domain.repository.SourceProxyRepository
import com.app.market.domain.repository.SourceProxySettings
import com.app.market.resources.*
import com.app.market.ui.util.appSourceLabel
import com.app.market.viewmodel.runCatchingCancellable
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun SourceProxyDialog(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val repository = koinInject<SourceProxyRepository>()
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(SourceProxySettings()) }
    var port by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(repository) {
        runCatchingCancellable { repository.current() }.onSuccess { draft = it }.onFailure { failed = true }
        port = draft.port.toString()
        busy = false
    }
    val settings = draft.copy(port = port.toIntOrNull() ?: 0)
    WindowDialog(show = true, title = stringResource(Res.string.source_proxy), onDismissRequest = { if (!busy) onDismiss() }) {
        Column(modifier) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp).weight(1f, fill = false).scrollEndHaptic().overScrollVertical()) {
                item {
                    SwitchPreference(title = stringResource(Res.string.source_proxy_enable), checked = draft.enabled,
                        enabled = !busy, onCheckedChange = { draft = draft.copy(enabled = it) })
                    WindowDropdownPreference(title = stringResource(Res.string.source_proxy_type),
                        items = ProxyProtocol.entries.map { it.name }, selectedIndex = draft.protocol.ordinal,
                        onSelectedIndexChange = { draft = draft.copy(protocol = ProxyProtocol.entries[it]) })
                    TextField(value = draft.host, onValueChange = { draft = draft.copy(host = it.trim()) },
                        label = stringResource(Res.string.source_proxy_host), singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                    TextField(value = port, onValueChange = { if (it.length <= 5 && it.all(Char::isDigit)) port = it },
                        label = stringResource(Res.string.source_proxy_port), singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (!busy && !settings.valid) Text(stringResource(Res.string.source_proxy_invalid), Modifier.padding(8.dp))
                }
                items(AppSource.entries.filterNot { it == AppSource.FDROID_TUNA }, key = { it.token }) { source ->
                    SwitchPreference(title = appSourceLabel(source), checked = source in draft.sources, enabled = !busy,
                        onCheckedChange = { checked -> draft = draft.copy(sources = if (checked) draft.sources + source else draft.sources - source) })
                }
            }
            if (failed) Text(stringResource(Res.string.source_proxy_failure), Modifier.padding(8.dp))
            Row(Modifier.fillMaxWidth()) {
                AppTextButton(stringResource(Res.string.cancel), onDismiss, Modifier.weight(1f), enabled = !busy)
                AppTextButton(stringResource(Res.string.save), onClick = {
                    busy = true
                    scope.launch {
                        runCatchingCancellable { repository.save(settings) }.onSuccess { onDismiss() }.onFailure { failed = true }
                        busy = false
                    }
                }, modifier = Modifier.weight(1f), enabled = !busy && settings.valid)
            }
        }
    }
}
