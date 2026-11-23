package com.app.market.data.remote.google

import com.app.market.domain.exception.MarketException
import com.aurora.gplayapi.net.HttpEngine
import com.aurora.gplayapi.net.HttpResponse as PlayHttpResponse
import com.aurora.gplayapi.net.PlayRequest
import com.aurora.gplayapi.net.RequestBody
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.Parameters
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable

internal class GooglePlayBrowsingEngine(http: HttpClient) : HttpEngine {
    private val client = HttpClient(http.engine) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) { requestTimeoutMillis = 15_000 }
    }

    fun close() = client.close()

    override suspend fun execute(request: PlayRequest): PlayHttpResponse {
        require(request.url == ENDPOINT)
        return client.prepareRequest(ENDPOINT) {
            method = HttpMethod.parse(request.method.name)
            request.query.forEach { (name, value) -> parameter(name, value) }
            header("Origin", "https://play.google.com")
            header(HttpHeaders.UserAgent, GOOGLE_PLAY_USER_AGENT)
            when (val body = request.body) {
                is RequestBody.Bytes -> setBody(ByteArrayContent(body.bytes, ContentType.parse(body.contentType)))
                is RequestBody.Form -> setBody(FormDataContent(Parameters.build {
                    body.fields.forEach { (name, value) -> append(name, value) }
                }))
                null -> Unit
            }
        }.execute { response ->
            if (!response.status.isSuccess()) {
                throw MarketException("Google Play browsing request failed: HTTP ${response.status.value}")
            }
            if ((response.contentLength() ?: 0) > MAX_BYTES) {
                throw MarketException("Google Play browsing response is too large")
            }
            val channel = response.bodyAsChannel()
            val bytes = ByteArray(MAX_BYTES + 1)
            var size = 0
            while (size < bytes.size) {
                val count = channel.readAvailable(bytes, size, bytes.size - size)
                if (count < 0) break
                size += count
            }
            if (size > MAX_BYTES) throw MarketException("Google Play browsing response is too large")
            PlayHttpResponse(response.status.value, bytes.copyOf(size), emptyMap(), response.status.description)
        }
    }

    private companion object {
        const val ENDPOINT = "https://play.google.com/_/PlayStoreUi/data/batchexecute"
        const val MAX_BYTES = 2 * 1024 * 1024
    }
}
