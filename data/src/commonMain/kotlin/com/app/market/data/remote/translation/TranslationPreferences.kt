package com.app.market.data.remote.translation

import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.local.StringPreferenceKey
import com.app.market.domain.repository.TranslationProvider
import com.app.market.domain.repository.TranslationSettings
import com.app.market.domain.repository.isValidTranslationEndpoint
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

// 单独命名空间不参与设置备份。服务、地址和密钥原子切换，避免读取到不同版本的配置。
private val Configuration = StringPreferenceKey("translation", "configuration")

internal class TranslationPreferences(private val preferences: PreferencesDataSource) {
    private val lock = Mutex()
    val settings = preferences.observe(Configuration).map { decode(it).summary() }

    suspend fun read(): TranslationConfiguration = decode(preferences.read(Configuration))

    suspend fun update(change: (TranslationConfiguration) -> TranslationConfiguration) = lock.withLock {
        val current = read()
        val next = change(current)
        require(next.valid()) { "Invalid translation settings" }
        if (current != next) {
            preferences.put(Configuration, Json.encodeToString(next.copy(revision = current.revision + 1)))
        }
    }

    private fun decode(value: String?): TranslationConfiguration {
        if (value == null) return TranslationConfiguration()
        return try {
            Json.decodeFromString<TranslationConfiguration>(value)
        } catch (_: SerializationException) {
            TranslationConfiguration()
        }
    }
}

@Serializable
internal data class TranslationConfiguration(
    val provider: TranslationProvider = TranslationProvider.GOOGLE,
    val microsoftKey: String = "",
    val region: String = "",
    val endpoint: String = "",
    val model: String = "",
    val aiKey: String = "",
    val revision: Long = 0,
) {
    override fun toString(): String = "TranslationConfiguration(provider=$provider)"

    fun summary() = TranslationSettings(provider, region, endpoint, model, microsoftKey.isNotEmpty(), aiKey.isNotEmpty(), revision)

    fun valid(): Boolean = when (provider) {
        TranslationProvider.GOOGLE -> true
        TranslationProvider.MICROSOFT -> microsoftKey.isKey() && region.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
        TranslationProvider.AI -> isValidTranslationEndpoint(endpoint) && aiKey.isKey() &&
            model.isNotBlank() && model.none(Char::isISOControl)
    }

    private fun String.isKey() = isNotEmpty() && all { it in '!'..'~' }
}
