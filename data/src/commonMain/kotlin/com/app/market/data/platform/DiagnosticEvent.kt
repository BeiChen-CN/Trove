package com.app.market.data.platform

/** 只允许已知模块、固定事件名和 HTTP 状态码进入队列。原始消息可能包含凭据、网址或响应正文。 */
internal fun diagnosticEvent(tag: String, message: String): String? {
    if (tag !in diagnosticComponents) return null
    val event = when {
        message.startsWith("HTTP ") || message.startsWith("HEAD ") -> {
            val status = message.substring(5, minOf(8, message.length)).toIntOrNull()
            if (status != null && status in 100..599 && (message.length == 8 || message[8] == ' ')) {
                "HTTP $status"
            } else "HTTP request"
        }
        message.startsWith("Invalid ") || message.startsWith("unparsed ") -> "invalid response"
        message.startsWith("retry ") || message.startsWith("reduced ") -> "download retry"
        message.startsWith("updateinfo ") || message.startsWith("updates ") ||
            message.startsWith("silentUpdates ") -> "update check"
        message.startsWith("Uncaught exception") -> "uncaught exception"
        message.startsWith("No install result") -> "missing install result"
        message.startsWith("Abandoned orphaned") -> "session cleanup"
        message.startsWith("Replacing corrupted") -> "corrupt preferences"
        message.startsWith("POST ") || message.startsWith("request=") -> "request"
        message.startsWith("region resolved") -> "region resolved"
        message.contains("rejected") -> "request rejected"
        message.contains("failed", ignoreCase = true) || message.contains("failure", ignoreCase = true) -> "operation failed"
        message.contains("fallback") || message.contains("trying ") || tag == "DeltaPatch" -> "fallback"
        message.startsWith("download ") -> "download metadata"
        else -> "diagnostic"
    }
    return "$tag $event"
}

private val diagnosticComponents = setOf(
    "AppLanguageRepository", "AppchinaApi", "DataScope", "DeltaPatch", "DesktopDownload",
    "DownloadConcurrencyGate", "FdroidApi", "FeaturePreferences", "HonorApi", "HonorProtocol",
    "HonorRepository", "HuaweiProtocol", "InstallTask", "InstalledPackages", "Installer", "KuaibaoApi",
    "MarketLink", "OppoApi", "Preferences", "SamsungApi", "Shoudji", "ThemePreferencesRepository",
    "UpdateHistory", "UpdatePreferencesRepository", "VivoApi", "VivoDownload", "VivoUpdateApi",
    "SystemDownload", "WandoujiaApi", "X360", "XiaomiApi", "XiaomiHttp",
)
