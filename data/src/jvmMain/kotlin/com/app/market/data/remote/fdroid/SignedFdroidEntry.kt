package com.app.market.data.remote.fdroid

import com.app.market.domain.exception.MarketException
import io.ktor.client.HttpClient
import io.ktor.client.plugins.retry
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.jar.JarFile

internal suspend fun signedFdroidEntry(
    client: HttpClient,
    base: String,
    fingerprint: String,
    mirrorFallback: Boolean = false,
): String = withContext(Dispatchers.IO) {
    val file = File.createTempFile("trove-fdroid-entry", ".jar")
    try {
        file.outputStream().use { output ->
            client.readFdroidFile("$base/entry.jar", output, 1024 * 1024L) {
                fdroidEntryRequest()
                if (mirrorFallback) retry { noRetry() }
            }
        }
        verifyFdroidEntry(file, fingerprint)
    } finally {
        file.delete()
    }
}

internal fun verifyFdroidEntry(file: File, fingerprint: String): String = JarFile(file, true).use { jar ->
    val entry = jar.getJarEntry("entry.json") ?: throw MarketException("F-Droid repository has no signed entry.json")
    val buffer = ByteArray(1024 * 1024 + 1)
    var size = 0
    jar.getInputStream(entry).use { input ->
        while (size < buffer.size) {
            val read = input.read(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
        }
    }
    if (size == buffer.size) throw MarketException("F-Droid repository entry exceeds the size limit")
    val signer = entry.codeSigners?.singleOrNull()?.signerCertPath?.certificates?.firstOrNull()
        ?: throw MarketException("F-Droid repository entry has no single verified signer")
    val actual = MessageDigest.getInstance("SHA-256").digest(signer.encoded).toHexString()
    if (!actual.equals(fingerprint, ignoreCase = true)) throw MarketException("F-Droid repository signing fingerprint does not match")
    buffer.decodeToString(endIndex = size, throwOnInvalidSequence = true)
}

/** 入口文件仅几 KB，尽早为不可达站点留出切换镜像或使用缓存的时间。 */
internal fun HttpRequestBuilder.fdroidEntryRequest() {
    header(HttpHeaders.UserAgent, FdroidApiUserAgent)
    timeout {
        connectTimeoutMillis = 5_000
        requestTimeoutMillis = 8_000
        socketTimeoutMillis = 8_000
    }
}

internal suspend fun HttpClient.readFdroidFile(
    url: String,
    output: OutputStream,
    limit: Long,
    configure: HttpRequestBuilder.() -> Unit,
) {
    prepareGet(url, configure).execute { response ->
        if (!response.status.isSuccess()) throw MarketException("F-Droid repository request failed: HTTP ${response.status.value}")
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = channel.readAvailable(buffer, 0, buffer.size)
            if (read < 0) break
            total += read
            if (total > limit) throw MarketException("F-Droid repository file exceeds the size limit")
            output.write(buffer, 0, read)
        }
    }
}
