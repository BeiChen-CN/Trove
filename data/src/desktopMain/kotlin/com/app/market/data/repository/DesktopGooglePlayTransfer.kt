package com.app.market.data.repository

import com.app.market.data.remote.google.GooglePlayDeliveryClient
import com.app.market.data.remote.google.GooglePlayFileCredentials
import com.app.market.data.remote.google.requireSupportedGooglePlayChecksum
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext

internal data class DesktopGooglePlayPart(
    val packageName: String,
    val versionCode: Long,
    val offerType: Int,
    val splitId: String,
    val size: Long,
    val checksum: String,
    val deviceSnapshot: com.app.market.domain.model.download.GooglePlayDeviceSnapshot? = null,
)

private fun googlePlayCredentialsProvider(): suspend (DesktopGooglePlayPart) -> GooglePlayFileCredentials {
    val clients = java.util.concurrent.ConcurrentHashMap<com.app.market.domain.model.download.GooglePlayDeviceSnapshot, GooglePlayDeliveryClient>()
    return { part ->
        val snapshot = part.deviceSnapshot ?: com.app.market.data.remote.google.legacyGooglePlaySnapshot()
        val delivery = clients.computeIfAbsent(snapshot) { GooglePlayDeliveryClient(it) }
        delivery.credentials(part.packageName, part.versionCode, part.offerType, part.splitId, part.size, part.checksum)
    }
}

/** 不持久化下载凭据；未完成的文件始终从头重取。 */
internal class DesktopGooglePlayTransfer(
    private val credentials: suspend (DesktopGooglePlayPart) -> GooglePlayFileCredentials = googlePlayCredentialsProvider(),
    http: HttpClient = HttpClient(CIO) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            connectTimeoutMillis = 20_000L
            socketTimeoutMillis = 60_000L
        }
    },
) {
    private val http = http.config {
        followRedirects = false
        expectSuccess = false
    }

    suspend fun stage(part: DesktopGooglePlayPart, target: Path, onBytes: (Long) -> Unit) {
        var complete = false
        try {
            Files.createDirectories(target.parent)
            Files.deleteIfExists(target.resolveSibling(target.fileName.toString() + ".identity"))
            Files.deleteIfExists(target)
            require(part.size > 0)
            requireSupportedGooglePlayChecksum(part.checksum)
            val checksum = part.checksum.lowercase(Locale.ROOT)
            val algorithm = when (checksum.length) {
                32 -> "MD5"
                40 -> "SHA-1"
                else -> "SHA-256"
            }
            for (attempt in 0..1) {
                coroutineContext.ensureActive()
                onBytes(0L)
                val token = credentials(part)
                val url = requireNotNull(token.url.toHttpUrlOrNull())
                require(url.isHttps && url.username.isEmpty() && url.password.isEmpty())
                val cookie = token.cookies.joinToString("; ") { (name, value) ->
                    require(name.isNotEmpty() && name.all { it.code in 33..126 && it !in "()<>@,;:\\\"/[]?={} " })
                    require(value.all { it.code in 33..126 && it != ';' && it != ',' && it != '\\' && it != '"' })
                    "$name=$value"
                }
                val digest = MessageDigest.getInstance(algorithm)
                var currentUrl = url
                var redirects = 0
                var expired: Boolean
                while (true) {
                    coroutineContext.ensureActive()
                    val result = http.prepareGet(currentUrl.toString()) {
                        header(HttpHeaders.AcceptEncoding, "identity")
                        if (cookie.isNotEmpty() && currentUrl.scheme == url.scheme &&
                            currentUrl.host == url.host && currentUrl.port == url.port
                        ) header(HttpHeaders.Cookie, cookie)
                    }.execute { response ->
                        when (response.status.value) {
                            301, 302, 303, 307, 308 -> {
                                check(redirects < MAX_REDIRECTS)
                                val location = response.headers[HttpHeaders.Location] ?: error("Missing redirect location")
                                val next = currentUrl.resolve(location) ?: error("Invalid redirect location")
                                require(next.isHttps && next.username.isEmpty() && next.password.isEmpty())
                                false to next
                            }
                            401, 403, 410 -> true to null
                            200 -> {
                                var total = 0L
                                var first = -1
                                var second = -1
                                Files.newOutputStream(target, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).buffered(BUFFER_SIZE).use { output ->
                                    val channel = response.bodyAsChannel()
                                    val buffer = ByteArray(BUFFER_SIZE)
                                    while (true) {
                                        coroutineContext.ensureActive()
                                        val count = channel.readAvailable(buffer, 0, buffer.size)
                                        if (count < 0) break
                                        if (count == 0) continue
                                        if (first < 0) first = buffer[0].toInt() and 0xff
                                        if (second < 0) {
                                            if (total == 0L && count > 1) second = buffer[1].toInt() and 0xff
                                            else if (total == 1L) second = buffer[0].toInt() and 0xff
                                        }
                                        total += count
                                        check(total <= part.size)
                                        output.write(buffer, 0, count)
                                        digest.update(buffer, 0, count)
                                        onBytes(total)
                                    }
                                }
                                check(total == part.size && first == 'P'.code && second == 'K'.code)
                                check(digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) } == checksum)
                                false to null
                            }
                            else -> error("Unexpected package response")
                        }
                    }
                    val nextUrl = result.second
                    if (nextUrl == null) {
                        expired = result.first
                        break
                    }
                    currentUrl = nextUrl
                    redirects++
                }
                if (!expired) {
                    complete = true
                    return
                }
                Files.deleteIfExists(target)
                check(attempt == 0)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // 异常可能包含短期 URL 或 cookie，不向调用者传播。
            throw IllegalStateException("Google Play package download failed")
        } finally {
            if (!complete) runCatching { Files.deleteIfExists(target) }
        }
    }

    private companion object {
        const val BUFFER_SIZE = 128 * 1024
        const val MAX_REDIRECTS = 5
    }
}
