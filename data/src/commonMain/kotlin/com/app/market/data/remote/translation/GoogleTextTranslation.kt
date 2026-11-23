package com.app.market.data.remote.translation

import com.app.market.domain.exception.MarketException
import com.app.market.domain.repository.TranslationRepository
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

internal class GoogleTextTranslation(http: HttpClient) : TranslationRepository {
    // 独立客户端避免把应用源的请求头、Cookie 或日志配置带到翻译服务。
    private val client = HttpClient(http.engine) {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) { requestTimeoutMillis = 12_000 }
    }
    private val slots = Semaphore(2)

    fun close() = client.close()

    override suspend fun translate(text: String, targetLanguage: String): String {
        if (text.isBlank()) return text
        if (text.length > MAX_DOCUMENT_LENGTH || !LanguageCode.matches(targetLanguage)) {
            throw MarketException("Unsupported translation input")
        }
        return slots.withPermit {
            val document = TranslationDocument(text)
            val translated = StringBuilder(text.length)
            for (chunk in document.chunks(MAX_CHUNK_LENGTH)) {
                if (!document.hasProse(chunk)) {
                    translated.append(chunk)
                    continue
                }
                val prose = chunk.trim()
                val result = request(prose, targetLanguage).trim()
                document.verifyMarkers(prose, result)
                val start = chunk.indexOf(prose)
                translated.append(chunk, 0, start)
                translated.append(result)
                translated.append(chunk, start + prose.length, chunk.length)
            }
            document.restore(translated.toString())
        }
    }

    private suspend fun request(text: String, targetLanguage: String): String =
        client.prepareGet("https://translate.googleapis.com/translate_a/single") {
            parameter("client", "dict-chrome-ex")
            parameter("sl", "auto")
            parameter("tl", targetLanguage)
            parameter("dt", "t")
            parameter("q", text)
        }.execute { response ->
            if (!response.status.isSuccess()) {
                throw MarketException("Translation request failed: HTTP ${response.status.value}")
            }
            if ((response.contentLength() ?: 0) > MAX_RESPONSE_BYTES) throw invalidResponse()
            val channel = response.bodyAsChannel()
            val bytes = ByteArray(MAX_RESPONSE_BYTES + 1)
            var size = 0
            while (size < bytes.size) {
                val count = channel.readAvailable(bytes, size, bytes.size - size)
                if (count < 0) break
                size += count
            }
            if (size > MAX_RESPONSE_BYTES) throw invalidResponse()
            val sentences = try {
                (Json.parseToJsonElement(bytes.decodeToString(endIndex = size)) as? JsonArray)
                    ?.firstOrNull() as? JsonArray
            } catch (_: SerializationException) {
                throw invalidResponse()
            } ?: throw invalidResponse()
            sentences.joinToString("") { row ->
                val value = (row as? JsonArray)?.firstOrNull() as? JsonPrimitive
                value?.takeIf { it.isString }?.content ?: throw invalidResponse()
            }.takeIf { it.isNotBlank() } ?: throw invalidResponse()
        }

    private companion object {
        const val MAX_DOCUMENT_LENGTH = 24_000
        const val MAX_CHUNK_LENGTH = 900
        const val MAX_RESPONSE_BYTES = 256 * 1024
        val LanguageCode = Regex("[a-z]{2,3}(?:-[A-Z]{2})?")
    }
}

private fun invalidResponse() = MarketException("Invalid translation response")

/** 只发送正文，将 Markdown 结构和链接作为可验证的占位符保留。 */
private class TranslationDocument(text: String) {
    private val originals = mutableListOf<String>()
    private val prefix = generateSequence("ZXQTROVE") { it + "Q" }.first { !text.contains(it, ignoreCase = true) }
    private val marker = Regex("${prefix}[0-9]+QXZ")
    private val encoded = MarkdownStructure.replace(text) { match ->
        val id = originals.size
        originals += match.value
        "$prefix${id}QXZ"
    }

    fun chunks(limit: Int): Sequence<String> = sequence {
        var start = 0
        val markers = marker.findAll(encoded).iterator()
        var nextMarker = if (markers.hasNext()) markers.next() else null
        while (start < encoded.length) {
            var end = (start + limit).coerceAtMost(encoded.length)
            if (end < encoded.length) {
                val space = encoded.lastIndexOf(' ', end - 1)
                if (space > start + limit / 2) end = space + 1
                while (nextMarker != null && nextMarker.range.last < end) {
                    nextMarker = if (markers.hasNext()) markers.next() else null
                }
                if (nextMarker != null && end > nextMarker.range.first && end <= nextMarker.range.last) {
                    end = nextMarker.range.first.takeIf { it > start } ?: (nextMarker.range.last + 1)
                }
                if (encoded[end - 1].isHighSurrogate()) end -= 1
            }
            yield(encoded.substring(start, end))
            start = end
        }
    }

    fun hasProse(text: String): Boolean = marker.replace(text, "").any(Char::isLetter)

    fun verifyMarkers(original: String, translated: String) {
        if (marker.findAll(original).map { it.value }.toList() != marker.findAll(translated).map { it.value }.toList()) {
            throw invalidResponse()
        }
    }

    fun restore(text: String): String = marker.replace(text) { match ->
        originals[match.value.substring(prefix.length, match.value.length - 3).toInt()]
    }

    private companion object {
        val MarkdownStructure = Regex(
            """(?m)^ {0,3}(`{3,}|~{3,})[^\r\n]*(?:\r?\n|\z)[\s\S]*?(?:^ {0,3}\1[`~]*[ \t]*(?=\r?$)|\z)""" +
                """|(?m)^(?: {4}|\t)[^\r\n]*|^ {0,3}\[[^\]\r\n]+]:[^\r\n]*""" +
                """|(`+)[^\r\n]*?\2(?!`)|!?\[(?:[^\[\]\r\n]|\[[^\]\r\n]*])*\](?:\((?:[^()\r\n]|\([^()\r\n]*\))*\)|\[[^\]\r\n]*\])""" +
                """|<!--(?s:.*?)-->|<[^<>\r\n]+>|https?://[^\s<>()\[\]]+""" +
                """|(?m)^[ \t]{0,3}(?:#{1,6}|[-+*]|[0-9]+[.)]|>)[ \t]+|[\r\n]+|[ \t]+(?=[\r\n])|[*_~|]+""",
        )
    }
}
