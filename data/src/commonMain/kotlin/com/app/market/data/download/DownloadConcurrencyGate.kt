package com.app.market.data.download

import com.app.market.data.platform.debugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 将并发上限与占用名额放在同一个原子状态中，调低上限时现有任务自然结束。 */
internal class DownloadConcurrencyGate(limits: Flow<Int>, scope: CoroutineScope) {
    private data class State(val limit: Int? = null, val active: Int = 0)
    private val state = MutableStateFlow(State())

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                limits.collect { limit -> state.update { it.copy(limit = limit.coerceIn(1, 8)) } }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                debugLog("DownloadConcurrencyGate") { "Unable to observe download concurrency: $error" }
            }
            // 设置读取失败或流提前结束时保留最近值；尚无值则使用默认上限。
            state.update { if (it.limit == null) it.copy(limit = 3) else it }
        }
    }

    suspend fun acquire() {
        while (true) {
            val snapshot = state.first { it.limit != null && it.active < it.limit }
            if (state.compareAndSet(snapshot, snapshot.copy(active = snapshot.active + 1))) return
        }
    }

    fun release() {
        state.update { current ->
            check(current.active > 0)
            current.copy(active = current.active - 1)
        }
    }
}
