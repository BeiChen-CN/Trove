package com.app.market.ui.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

// 参考 KernelSU ScrollToTop：切换排序/源/搜索词后逐帧钉顶直至列表稳定，避免 key 位置恢复闪烁。
private const val LIST_QUIET_MILLIS = 250L
private const val LIST_SETTLE_TIMEOUT_MS = 3000L

private class ScrollKeysRef {
    var value: List<Any?>? = null
}

/**
 * 组合存活期间当 [keys] 变化时无闪烁滚动至顶部；首次进入或返回该页面不会触发。
 */
@Composable
fun ScrollToTopOnChange(
    listState: LazyListState,
    vararg keys: Any?,
    onScrolledToTop: () -> Unit = {},
    isBusy: () -> Boolean = { false },
    observedList: () -> Any?,
) {
    ScrollToTopOnChangeCore(
        keys = keys,
        requestTop = { listState.requestScrollToItem(0) },
        onScrolledToTop = onScrolledToTop,
        isBusy = isBusy,
        observedList = observedList,
    )
}

/**
 * [LazyGridState] 重载，适用于推荐页等网格列表。
 */
@Composable
fun ScrollToTopOnChange(
    gridState: LazyGridState,
    vararg keys: Any?,
    onScrolledToTop: () -> Unit = {},
    isBusy: () -> Boolean = { false },
    observedList: () -> Any?,
) {
    ScrollToTopOnChangeCore(
        keys = keys,
        requestTop = { gridState.requestScrollToItem(0) },
        onScrolledToTop = onScrolledToTop,
        isBusy = isBusy,
        observedList = observedList,
    )
}

@Composable
private fun ScrollToTopOnChangeCore(
    keys: Array<out Any?>,
    requestTop: () -> Unit,
    onScrolledToTop: () -> Unit,
    isBusy: () -> Boolean,
    observedList: () -> Any?,
) {
    val keysList = keys.asList()
    val sideRef = remember { ScrollKeysRef() }
    SideEffect {
        val prev = sideRef.value
        if (prev != null && prev != keysList) {
            requestTop()
        }
        sideRef.value = keysList
    }
    val effectRef = remember { ScrollKeysRef() }
    LaunchedEffect(*keys) {
        val prev = effectRef.value
        effectRef.value = keysList
        if (prev != null && prev != keysList) {
            scrollToTopAfterSettle(requestTop = requestTop, isBusy = isBusy, observedList = observedList)
            onScrolledToTop()
        }
    }
}

private suspend fun scrollToTopAfterSettle(
    requestTop: () -> Unit,
    isBusy: () -> Boolean = { false },
    observedList: () -> Any?,
): Unit = coroutineScope {
    var settled = false
    val watcher = launch {
        while (true) {
            val changed = withTimeoutOrNull(LIST_QUIET_MILLIS.milliseconds) {
                snapshotFlow(observedList).drop(1).first()
            }
            if (changed == null && !isBusy()) break
        }
        settled = true
    }
    withTimeoutOrNull(LIST_SETTLE_TIMEOUT_MS.milliseconds) {
        while (!settled) {
            requestTop()
            withFrameNanos { }
        }
    }
    watcher.cancel()
    requestTop()
}
