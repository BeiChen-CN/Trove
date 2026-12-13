package com.app.market.data.download

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 首次回调可能是断点处的已有字节，降级重下也要重新取基线。 */
internal class TransferMeter {
    private var previous = -1L
    private var bytes = 0L

    @Synchronized
    fun observe(completed: Long) {
        if (previous >= 0 && completed > previous) bytes += completed - previous
        previous = completed
    }

    @Synchronized
    fun sample(elapsedNanos: Long): Long {
        val rate = (bytes * 1e9 / elapsedNanos.coerceAtLeast(1L)).toLong()
        bytes = 0
        return rate
    }
}

/** 独立于百分比采样，断流时也能把速度归零，任务退出即停止。 */
internal suspend fun <T> measureTransfer(
    publish: suspend (Long) -> Unit,
    transfer: suspend (TransferMeter) -> T,
): T = coroutineScope {
    val meter = TransferMeter()
    val ticker = launch {
        var previous = System.nanoTime()
        while (true) {
            delay(1_000)
            val now = System.nanoTime()
            publish(meter.sample(now - previous))
            previous = now
        }
    }
    try { transfer(meter) } finally { ticker.cancel() }
}
