package com.app.market.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.app.market.domain.repository.isValidGithubReleaseMirror
import com.app.market.resources.*
import org.jetbrains.compose.resources.stringResource
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
fun GithubMirrorDialog(value: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(value) }
    val valid = isValidGithubReleaseMirror(text.trim().trimEnd('/'))
    WindowDialog(
        show = true,
        title = stringResource(Res.string.github_release_mirror),
        summary = stringResource(Res.string.github_release_mirror_summary),
        onDismissRequest = onDismiss,
    ) {
        TextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.padding(bottom = if (valid) 16.dp else 8.dp),
        )
        if (!valid) {
            Text(
                text = stringResource(Res.string.github_release_mirror_invalid),
                color = MiuixTheme.colorScheme.error,
                style = MiuixTheme.textStyles.body2,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AppTextButton(text = stringResource(Res.string.cancel), onClick = onDismiss, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(16.dp))
            AppTextButton(
                text = stringResource(Res.string.confirm),
                enabled = valid,
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier.weight(1f),
                onClick = { onSave(text.trim().trimEnd('/')); onDismiss() },
            )
        }
    }
}
