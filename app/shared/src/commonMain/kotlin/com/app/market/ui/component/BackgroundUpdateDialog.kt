package com.app.market.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.platform.BackgroundUpdateSettings
import com.app.market.platform.UiPlatform
import com.app.market.resources.*
import org.jetbrains.compose.resources.stringResource
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun BackgroundUpdateDialog(
    settings: BackgroundUpdateSettings,
    platform: UiPlatform,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val policy by settings.policy.collectAsStateWithLifecycle()
    val error = stringResource(Res.string.background_updates_schedule_failed)
    WindowDialog(show = true, title = stringResource(Res.string.background_updates), onDismissRequest = onDismiss) {
        Column(modifier) {
            SwitchPreference(
                title = stringResource(Res.string.background_updates),
                summary = stringResource(Res.string.background_updates_summary),
                checked = policy.enabled,
                onCheckedChange = { enabled ->
                    if (settings.save(policy.copy(enabled = enabled))) {
                        if (enabled) platform.requestPostNotificationsPermission {}
                    } else platform.showToast(error)
                },
            )
            SwitchPreference(
                title = stringResource(Res.string.background_updates_unmetered),
                checked = policy.unmeteredOnly,
                onCheckedChange = { enabled ->
                    if (!settings.save(policy.copy(unmeteredOnly = enabled))) platform.showToast(error)
                },
            )
            AppTextButton(stringResource(Res.string.confirm), onDismiss, Modifier.fillMaxWidth())
        }
    }
}
