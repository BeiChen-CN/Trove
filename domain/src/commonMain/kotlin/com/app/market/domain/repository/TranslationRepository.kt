package com.app.market.domain.repository

import kotlinx.coroutines.flow.Flow

enum class TranslationProvider { GOOGLE, MICROSOFT, AI }

/** 界面只读取配置摘要。更新密钥也要使旧译文失效。 */
data class TranslationSettings(
    val provider: TranslationProvider = TranslationProvider.GOOGLE,
    val region: String = "",
    val endpoint: String = "",
    val model: String = "",
    val hasMicrosoftKey: Boolean = false,
    val hasAiKey: Boolean = false,
    val revision: Long = 0,
)

interface TranslationRepository {
    val settings: Flow<TranslationSettings>

    /** 空密钥沿用同一服务的已存密钥，更换 AI 地址必须重新输入。 */
    suspend fun configure(
        provider: TranslationProvider,
        apiKey: String = "",
        region: String = "",
        endpoint: String = "",
        model: String = "",
    )

    suspend fun forget(provider: TranslationProvider)

    /** 绑定用户点击时看到的服务，配置已变更时不发送请求。 */
    suspend fun translate(text: String, targetLanguage: String, settings: TranslationSettings): String
}

private val Endpoint = Regex("""https://([A-Za-z0-9.-]+)(?::([0-9]{1,5}))?(/[A-Za-z0-9._~/\-]*)?""")

fun isValidTranslationEndpoint(value: String): Boolean {
    val match = Endpoint.matchEntire(value) ?: return false
    val (host, port, path) = match.destructured
    if (host.split('.').any { it.isEmpty() || it.startsWith('-') || it.endsWith('-') }) return false
    if (port.isNotEmpty() && port.toInt() !in 1..65535) return false
    return path.split('/').none { it == "." || it == ".." }
}
