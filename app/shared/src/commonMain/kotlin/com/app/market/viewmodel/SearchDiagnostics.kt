package com.app.market.viewmodel

import com.app.market.domain.exception.ReleaseAssetFilterException
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.TimeSource

/** 只保留固定结构的近期事件，绝不接收查询内容或异常文本。 */
internal data class SearchDiagnosticEvent(
    val source: AppSource,
    val page: Int,
    val elapsedMs: Long,
    val resultCount: Int?,
    val error: SearchDiagnosticError?,
)

internal enum class SearchDiagnosticError { FILTER, MARKET, INVALID_RESPONSE, OTHER }

internal class SearchDiagnosticBuffer(private val capacity: Int = 100) {
    init { require(capacity > 0) }
    private val mutableEvents = MutableStateFlow<List<SearchDiagnosticEvent>>(emptyList())
    val events: StateFlow<List<SearchDiagnosticEvent>> = mutableEvents.asStateFlow()

    fun record(event: SearchDiagnosticEvent) {
        mutableEvents.update { (it + event).takeLast(capacity) }
    }

    fun clear() { mutableEvents.value = emptyList() }
}

internal object SearchDiagnostics {
    val buffer = SearchDiagnosticBuffer()
}

internal suspend fun <T> diagnoseSearchPage(
    enabled: () -> Boolean,
    source: AppSource,
    page: Int,
    buffer: SearchDiagnosticBuffer = SearchDiagnostics.buffer,
    count: (T) -> Int,
    search: suspend () -> T,
): Result<T> {
    val recording = enabled()
    val started = TimeSource.Monotonic.markNow()
    // runCatchingCancellable 会继续传播取消，绝不把取消记为搜索失败。
    val result = runCatchingCancellable { search() }
    if (recording && enabled()) {
        val error = result.exceptionOrNull()?.let {
            when (it) {
                is ReleaseAssetFilterException -> SearchDiagnosticError.FILTER
                is MarketException -> SearchDiagnosticError.MARKET
                is IllegalArgumentException -> SearchDiagnosticError.INVALID_RESPONSE
                else -> SearchDiagnosticError.OTHER
            }
        }
        buffer.record(SearchDiagnosticEvent(source, page, started.elapsedNow().inWholeMilliseconds,
            result.getOrNull()?.let(count), error))
    }
    return result
}

internal fun formatSearchDiagnostics(events: List<SearchDiagnosticEvent>): String =
    events.joinToString("\n") { event ->
        "source=${event.source.name} page=${event.page} elapsed_ms=${event.elapsedMs} " +
            "results=${event.resultCount?.toString() ?: "-"} error=${event.error?.name ?: "NONE"}"
    }
