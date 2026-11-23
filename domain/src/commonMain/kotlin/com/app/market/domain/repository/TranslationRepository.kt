package com.app.market.domain.repository

interface TranslationRepository {
    suspend fun translate(text: String, targetLanguage: String): String
}
