package com.app.market.data.store

import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.local.StringPreferenceKey
import com.app.market.data.platform.debugLog
import com.app.market.domain.model.preference.AppLanguage
import com.app.market.domain.repository.AppLanguageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class AppLanguageRepositoryImpl(
    private val preferences: PreferencesDataSource,
    private val scope: CoroutineScope,
) : AppLanguageRepository {
    private val storedLanguage = MutableStateFlow<AppLanguage?>(null)
    override val language = storedLanguage.asStateFlow()
    private val writes = Mutex()

    init {
        scope.launch {
            preferences.observe(LanguageKey)
                .catch { error ->
                    debugLog("AppLanguageRepository") { "Could not read app language: $error" }
                    emit(null)
                }
                .collect { storedLanguage.value = AppLanguage.fromLanguageTag(it) }
        }
    }

    override fun setLanguage(language: AppLanguage) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            writes.withLock {
                val tag = language.languageTag
                if (tag == null) preferences.remove(LanguageKey) else preferences.put(LanguageKey, tag)
            }
        }
    }
}

private val LanguageKey = StringPreferenceKey("app_appearance", "app_language")
