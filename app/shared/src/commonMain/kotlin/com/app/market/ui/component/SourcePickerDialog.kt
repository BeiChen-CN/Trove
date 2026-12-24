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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.app.market.domain.model.market.AppSource
import com.app.market.resources.Res
import com.app.market.resources.cancel
import com.app.market.resources.follow_app_source
import com.app.market.resources.no_matching_sources
import com.app.market.resources.search_sources
import com.app.market.resources.search_sources_apply
import com.app.market.resources.search_sources_filter_hint
import com.app.market.resources.search_sources_reset
import com.app.market.ui.util.appSourceLabel
import org.jetbrains.compose.resources.stringResource
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.RadioButtonLocation
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
fun SourcePickerDialog(
    show: Boolean,
    title: String,
    options: List<AppSource?>,
    selected: AppSource?,
    onSelect: (AppSource?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    nullLabel: String = stringResource(Res.string.follow_app_source),
) {
    var query by remember(show) { mutableStateOf("") }
    val labeledOptions = options.map { it to (it?.let { source -> appSourceLabel(source) } ?: nullLabel) }
    val trimmed = query.trim()
    val filtered = if (trimmed.isEmpty()) {
        labeledOptions
    } else {
        labeledOptions.filter { (source, label) ->
            label.contains(trimmed, ignoreCase = true) ||
                source?.token?.contains(trimmed, ignoreCase = true) == true
        }
    }
    WindowDialog(show = show, title = title, onDismissRequest = onDismiss) {
        Column(modifier) {
            if (options.size > 6) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    label = stringResource(Res.string.search_sources_filter_hint),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).scrollEndHaptic().overScrollVertical()) {
                if (filtered.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            text = stringResource(Res.string.no_matching_sources),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            style = MiuixTheme.textStyles.body2,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                        )
                    }
                } else {
                    items(filtered, key = { it.first?.token ?: "default" }) { (source, label) ->
                        RadioButtonPreference(
                            title = label,
                            selected = selected == source,
                            radioButtonLocation = RadioButtonLocation.End,
                            onClick = { onSelect(source); onDismiss() },
                        )
                    }
                }
            }
            AppTextButton(text = stringResource(Res.string.cancel), onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun SearchSourcesDialog(
    selected: Set<AppSource>,
    onConfirm: (Set<AppSource>) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by remember(selected) { mutableStateOf(selected) }
    var query by remember { mutableStateOf("") }
    val allSources = remember { AppSource.entries.filterNot { it == AppSource.FDROID_TUNA } }
    val labeledSources = allSources.map { it to appSourceLabel(it) }
    val trimmed = query.trim()
    val filtered = if (trimmed.isEmpty()) {
        labeledSources
    } else {
        labeledSources.filter { (source, label) ->
            label.contains(trimmed, ignoreCase = true) ||
                source.token.contains(trimmed, ignoreCase = true)
        }
    }
    WindowDialog(show = true, title = stringResource(Res.string.search_sources), onDismissRequest = onDismiss) {
        Column(modifier) {
            TextField(
                value = query,
                onValueChange = { query = it },
                label = stringResource(Res.string.search_sources_filter_hint),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).scrollEndHaptic().overScrollVertical()) {
                if (filtered.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            text = stringResource(Res.string.no_matching_sources),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            style = MiuixTheme.textStyles.body2,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                        )
                    }
                } else {
                    items(filtered, key = { it.first.token }) { (source, label) ->
                        val checked = source in draft
                        SwitchPreference(
                            title = label,
                            checked = checked,
                            enabled = !checked || draft.size > 1,
                            onCheckedChange = { enabled -> draft = if (enabled) draft + source else draft - source },
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                AppTextButton(
                    text = stringResource(Res.string.search_sources_reset),
                    onClick = { draft = AppSource.Default },
                    modifier = Modifier.weight(1f),
                    enabled = draft != AppSource.Default,
                )
                AppTextButton(stringResource(Res.string.cancel), onDismiss, Modifier.weight(1f))
                AppTextButton(
                    stringResource(Res.string.search_sources_apply),
                    onClick = { onConfirm(draft); onDismiss() },
                    modifier = Modifier.weight(1f),
                    enabled = draft != selected,
                )
            }
        }
    }
}
