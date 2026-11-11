package com.app.market.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.app.market.domain.repository.isValidGithubReleaseMirror
import com.app.market.resources.*
import org.jetbrains.compose.resources.stringResource
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayDialog

@Composable
fun GithubMirrorDialog(value: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(value) }
    val valid = isValidGithubReleaseMirror(text.trim().trimEnd('/'))
    OverlayDialog(show = true, title = stringResource(Res.string.github_release_mirror),
        summary = stringResource(Res.string.github_release_mirror_summary), onDismissRequest = onDismiss) {
        TextField(value = text, onValueChange = { text = it }, maxLines = 1, modifier = Modifier.padding(bottom = 16.dp))
        if (!valid) Text(stringResource(Res.string.github_release_mirror_invalid), modifier = Modifier.padding(bottom = 12.dp))
        Row(horizontalArrangement = Arrangement.SpaceBetween) {
            AppTextButton(text = stringResource(Res.string.cancel), onClick = onDismiss, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(20.dp))
            AppTextButton(text = stringResource(Res.string.confirm), enabled = valid,
                colors = ButtonDefaults.textButtonColorsPrimary(), modifier = Modifier.weight(1f),
                onClick = { onSave(text.trim().trimEnd('/')); onDismiss() })
        }
    }
}
