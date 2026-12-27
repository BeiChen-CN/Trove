package com.app.market.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

// 参考 c001apk-Revived Haptic.kt：跨平台单调时钟防抖，避免行点击与内嵌控件或连续点击触发双重震动。
const val DEFAULT_HAPTIC_DEBOUNCE_MS: Long = 80L

class HapticDebouncer(
    private val windowMs: Long = DEFAULT_HAPTIC_DEBOUNCE_MS,
) {
    private var lastTrigger: TimeMark? = null

    fun markTriggered() {
        lastTrigger = TimeSource.Monotonic.markNow()
    }

    fun tryAcquire(): Boolean {
        val previous = lastTrigger
        if (previous != null && previous.elapsedNow() < windowMs.milliseconds) {
            return false
        }
        markTriggered()
        return true
    }
}

class SwitchHapticController internal constructor(
    val hapticFeedback: HapticFeedback,
    private val debouncer: HapticDebouncer,
    private val fallbackType: HapticFeedbackType,
) {
    fun notifyHandledBySwitch() {
        debouncer.markTriggered()
    }

    fun triggerIfNotHandledBySwitch() {
        if (debouncer.tryAcquire()) {
            hapticFeedback.performHapticFeedback(fallbackType)
        }
    }
}

@Composable
fun rememberHapticDebouncer(windowMs: Long = DEFAULT_HAPTIC_DEBOUNCE_MS): HapticDebouncer =
    remember(windowMs) { HapticDebouncer(windowMs) }

@Composable
fun rememberSwitchHapticController(
    hapticFeedbackType: HapticFeedbackType = HapticFeedbackType.ToggleOn,
    windowMs: Long = DEFAULT_HAPTIC_DEBOUNCE_MS,
): SwitchHapticController {
    val platformHaptics = LocalHapticFeedback.current
    val debouncer = remember(windowMs) { HapticDebouncer(windowMs) }
    return remember(platformHaptics, debouncer, hapticFeedbackType) {
        SwitchHapticController(
            hapticFeedback = platformHaptics,
            debouncer = debouncer,
            fallbackType = hapticFeedbackType,
        )
    }
}
