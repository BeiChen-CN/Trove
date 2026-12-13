package com.app.market.data.platform

import kotlin.concurrent.Volatile

/** 控制台只由调试构建或启动参数开启，与用户选择的本地诊断日志独立。 */
object DebugLogging {
    @Volatile
    var enabled: Boolean = false

    @PublishedApi
    internal val diagnostics = DiagnosticEvents()
}

@PublishedApi
internal class DiagnosticEvents {
    @Volatile
    var listener: ((String, String) -> Unit)? = null

    inline fun dispatch(console: Boolean, tag: String, message: () -> String) {
        val sink = listener
        if (!console && sink == null) return
        val text = message()
        if (console) writeDebugLog(tag, text)
        sink?.invoke(tag, text)
    }
}

expect fun writeDebugLog(tag: String, message: String)

inline fun debugLog(tag: String, message: () -> String) {
    DebugLogging.diagnostics.dispatch(DebugLogging.enabled, tag, message)
}
