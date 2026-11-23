package com.app.market.data.remote.google

import com.app.market.data.remote.fdroid.fdroidStableId
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.HistoricalVersion
import com.app.market.domain.model.market.HistoricalVersionPage
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.time.Instant

internal class GooglePlayHistory(http: HttpClient) {
    private val client = HttpClient(http.engine) {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) { requestTimeoutMillis = 15_000 }
    }

    fun close() = client.close()

    suspend fun versions(packageName: String, offset: Int): HistoricalVersionPage {
        require(packageName.length <= 255 && packageName.matches(PackageName))
        require(offset >= 0)
        return client.prepareGet("https://api.auroraoss.com/v1/exodus/$packageName/versions") {
            header(HttpHeaders.Accept, "application/json")
        }.execute { response ->
            if (response.status == HttpStatusCode.NotFound) return@execute HistoricalVersionPage(emptyList(), null)
            if (response.status != HttpStatusCode.OK) {
                throw MarketException("Google Play version history HTTP ${response.status.value}")
            }
            if ((response.contentLength() ?: 0L) > MaxResponseBytes) throw invalidHistory()
            val bytes = ByteArray(MaxResponseBytes + 1)
            val channel = response.bodyAsChannel()
            var size = 0
            while (size < bytes.size) {
                val read = channel.readAvailable(bytes, size, bytes.size - size)
                if (read < 0) break
                size += read
            }
            if (size > MaxResponseBytes) throw invalidHistory()
            parseGooglePlayHistory(bytes.decodeToString(endIndex = size), packageName, offset)
        }
    }
}

internal fun parseGooglePlayHistory(text: String, packageName: String, offset: Int): HistoricalVersionPage {
    val root = try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (_: SerializationException) {
        throw invalidHistory()
    }
    val versions = root?.get("versions") as? JsonArray ?: throw invalidHistory()
    val items = versions.mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        val code = (row["versionCode"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }
            ?: return@mapNotNull null
        val name = (row["version"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        val date = (row["date"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val timestamp = try {
            date?.let { Instant.parse(it).toEpochMilliseconds() } ?: 0L
        } catch (_: IllegalArgumentException) {
            0L
        }
        HistoricalVersion(
            appId = fdroidStableId("google:$packageName"), packageName = packageName,
            displayName = packageName, icon = "", versionId = code,
            versionName = name.ifBlank { code.toString() }, versionCode = code,
            minSdkVersion = 0, downloadUrl = "", size = 0L, createdAt = timestamp, updatedAt = timestamp,
        )
    }.sortedWith(compareByDescending<HistoricalVersion> { it.createdAt }.thenByDescending { it.versionCode })
        .distinctBy { it.versionCode }
    if (versions.isNotEmpty() && items.isEmpty()) throw invalidHistory()
    val page = items.drop(offset).take(PageSize)
    val next = (offset + page.size).takeIf { page.isNotEmpty() && it < items.size }
    return HistoricalVersionPage(page, next)
}

private val PackageName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
private const val MaxResponseBytes = 512 * 1024
private const val PageSize = 20
private fun invalidHistory() = MarketException("Invalid Google Play version history")
