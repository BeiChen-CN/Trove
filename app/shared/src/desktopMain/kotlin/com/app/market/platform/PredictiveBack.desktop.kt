package com.app.market.platform

import androidx.compose.runtime.Composable
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported

actual fun isPredictiveBackSupported(): Boolean = false
actual fun isBlurSettingSupported(): Boolean = isRuntimeShaderSupported()

@Composable
actual fun ApplyPredictiveBackPreference(enabled: Boolean) = Unit
