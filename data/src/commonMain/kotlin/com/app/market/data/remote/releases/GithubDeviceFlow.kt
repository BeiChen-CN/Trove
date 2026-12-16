package com.app.market.data.remote.releases

import com.app.market.data.remote.fdroid.fdjLong
import com.app.market.data.remote.fdroid.fdjString
import com.app.market.domain.exception.MarketException
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import io.ktor.http.ParametersBuilder
import io.ktor.http.isSuccess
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
            append("scope", "read:user")
        }
        val body = parse(response, "申请设备码")
        val userCode = body.fdjString("user_code")
        val deviceCode = body.fdjString("device_code")
        val expiresIn = body.fdjLong("expires_in", DEFAULT_EXPIRES_IN.toLong()).toInt()
        if (userCode.isBlank() || deviceCode.isBlank() || expiresIn <= 0) {
            throw MarketException("GitHub did not return a valid device code")
        }
        return DeviceCodeStart(
            userCode = userCode,
            deviceCode = deviceCode,
            verifyUrl = VERIFY_URL,
            intervalSeconds = body.fdjLong("interval", DEFAULT_INTERVAL.toLong()).toInt().coerceAtLeast(1),
            expiresIn = expiresIn,
        )
    }

    /**
     * 第二步：轮询换令牌。
     *
     * @return (access_token, 登录名)；过期或被拒绝时抛 [MarketException]。
     */
    suspend fun awaitToken(start: DeviceCodeStart, onWaiting: (seconds: Int) -> Unit = {}): Pair<String, String> {
        var interval = start.intervalSeconds
        var waited = 0
        while (waited < start.expiresIn) {
            // slow_down 只延长后续轮询间隔，已等待的时间不能按新间隔重新计算。
            repeat(minOf(interval, start.expiresIn - waited)) {
                delay(1000L)
                onWaiting(++waited)
            }
            if (waited >= start.expiresIn) break
            val response = postForm("$GITHUB_WEB/login/oauth/access_token") {
                append("device_code", start.deviceCode)
                append("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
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

    // GitHub 默认可返回表单编码，显式要求 JSON，避免把成功响应当成解析错误。
    private suspend fun postForm(url: String, configure: ParametersBuilder.() -> Unit): HttpResponse =
        client.submitForm(url, Parameters.build {
            append("client_id", CLIENT_ID)
            configure()
        }) {
            header(HttpHeaders.UserAgent, "Trove")
            header(HttpHeaders.Accept, "application/json")
        }

    private suspend fun parse(response: HttpResponse, step: String): JsonObject {
        if (!response.status.isSuccess()) throw MarketException("GitHub HTTP ${response.status.value}")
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
