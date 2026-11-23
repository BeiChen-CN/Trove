package com.app.market.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.intl.Locale

@Composable
internal actual fun currentSystemResourceLocale(): Locale =
    Locale(LocalConfiguration.current.locales[0].toLanguageTag())
