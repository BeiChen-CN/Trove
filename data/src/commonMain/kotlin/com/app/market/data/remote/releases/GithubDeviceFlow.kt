package com.app.market.data.remote.releases

import com.app.market.data.remote.fdroid.fdjLong
import com.app.market.data.remote.fdroid.fdjString
import com.app.market.domain.exception.MarketException
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * GitHub OAuth 设备码登录。
 *
 * 流程（RFC 8628 device authorization grant，GitHub 官方支持）：
 * 1. POST /login/device/code 拿到 user_code + device_code + 轮询间隔；
 * 2. 用户在 https://github.com/login/device 输入 user_code；
 * 3. 客户端按间隔 POST /login/oauth/access_token 轮询，直到返回 access_token 或
 *    authorization_pending / expired_token / slow_down / access_denied。
 *
 * 只用公开 client_id（复用 GitHub CLI 的公共客户端），无需 client_secret；
 * 换到的令牌交给调用方走 [ReleaseTokenRepositoryImpl] 的校验 + 落盘路径。
 */
internal class GithubDeviceFlow(private val client: HttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    /** 第一步：申请设备码。 */
    suspend fun start(): DeviceCodeStart {
        val response = postForm("$GITHUB_WEB/login/device/code") {
            setBody("client_id=$CLIENT_ID&scope=read%3Auser")
        }
        val body = parse(response, "申请设备码")
        return DeviceCodeStart(
            userCode = body.fdjString("user_code"),
            deviceCode = body.fdjString("device_code"),
            verifyUrl = body.fdjString("verification_uri").ifBlank { VERIFY_URL },
            intervalSeconds = body.fdjLong("interval", DEFAULT_INTERVAL.toLong()).toInt().coerceAtLeast(1),
            expiresIn = body.fdjLong("expires_in", DEFAULT_EXPIRES_IN.toLong()).toInt(),
        )
    }

    /**
     * 第二步：轮询换令牌。
     *
     * @return (access_token, 登录名)；过期或被拒绝时抛 [MarketException]。
     */
    suspend fun awaitToken(start: DeviceCodeStart, onPoll: (attempt: Int) -> Unit = {}): Pair<String, String> {
        var interval = start.intervalSeconds
        var attempt = 0
        val deadline = start.expiresIn.coerceAtLeast(1)
        while (attempt * interval < deadline) {
            onPoll(attempt)
            delay(interval * 1000L)
            attempt++
            val response = postForm("$GITHUB_WEB/login/oauth/access_token") {
                setBody(
                    "client_id=$CLIENT_ID&device_code=${start.deviceCode}" +
                        "&grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code",
                )
            }
            val body = parse(response, "换取令牌")
            val token = body.fdjString("access_token")
            if (token.isNotBlank()) return token to viewerLogin(token)
            when (body.fdjString("error")) {
                // slow_down 要求把轮询间隔加 5 秒（RFC 8628 §3.5）。
                "slow_down" -> interval += SLOW_DOWN_STEP
                "authorization_pending" -> Unit
                "expired_token" -> throw MarketException("设备码已过期，请重新发起登录")
                "access_denied" -> throw MarketException("登录请求已在 GitHub 侧被拒绝")
                else -> throw MarketException("GitHub 登录失败：${body.fdjString("error_description").ifBlank { "未知错误" }}")
            }
        }
        throw MarketException("设备码已过期，请重新发起登录")
    }

    private suspend fun viewerLogin(token: String): String {
        val response = client.get("$GITHUB_API/user") {
            header(HttpHeaders.UserAgent, "Trove")
            header(HttpHeaders.Accept, "application/vnd.github+json")
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        if (response.status.value != 200) throw MarketException("GitHub 登录失败：HTTP ${response.status.value}")
        val login = parse(response, "查询登录名").fdjString("login").trim()
        if (login.isEmpty()) throw MarketException("GitHub 未返回登录名")
        return login
    }

    private suspend fun postForm(url: String, configure: io.ktor.client.request.HttpRequestBuilder.() -> Unit): HttpResponse {
        val response = runCatching { client.post(url) { header(HttpHeaders.UserAgent, "Trove"); configure() } }
            .getOrElse { throw MarketException("GitHub 登录请求失败：${it.message}") }
        return response
    }

    private suspend fun parse(response: HttpResponse, step: String): JsonObject {
        val text = response.bodyAsText()
        val element = runCatching { json.parseToJsonElement(text) }
            .getOrElse { throw MarketException("$step 响应格式无效") }
        return element as? JsonObject ?: throw MarketException("$step 响应格式无效")
    }

    internal data class DeviceCodeStart(
        val userCode: String,
        val deviceCode: String,
        val verifyUrl: String,
        val intervalSeconds: Int,
        val expiresIn: Int,
    )

    private companion object {
        // 复用 GitHub CLI 的公共 client_id：设备码流程不需要 secret，scope 只申请 read:user。
        const val CLIENT_ID = "178c6fc778ccc68e1d6a"
        const val GITHUB_WEB = "https://github.com"
        const val GITHUB_API = "https://api.github.com"
        const val VERIFY_URL = "https://github.com/login/device"
        const val DEFAULT_INTERVAL = 5
        const val DEFAULT_EXPIRES_IN = 899
        const val SLOW_DOWN_STEP = 5
    }
}
