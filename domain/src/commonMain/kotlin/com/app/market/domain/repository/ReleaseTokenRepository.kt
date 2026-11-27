package com.app.market.domain.repository

import com.app.market.domain.exception.MarketException
import kotlinx.coroutines.flow.StateFlow

/** GitHub 访问令牌状态。 */
data class ReleaseTokenState(
    /** 已保存的令牌；空字符串表示未登录。 */
    val token: String = "",
    /** 登录名（GitHub login），未登录时为空。 */
    val login: String = "",
    /** 首次读取是否完成；就绪前 UI 不要当成「未登录」。 */
    val initialized: Boolean = false,
) {
    val loggedIn: Boolean get() = token.isNotBlank()
}

/** GitHub 设备码登录第一步的结果（RFC 8628）。 */
data class DeviceLoginStart(
    /** 用户需要输入到 GitHub 的 8 位码，如 AB12-CD34。 */
    val userCode: String,
    /** 客户端轮询时使用的设备码，不展示给用户。 */
    val deviceCode: String,
    /** 用户输入 user_code 的页面地址。 */
    val verifyUrl: String,
    /** 轮询间隔（秒），GitHub 要求不快于该值。 */
    val intervalSeconds: Int,
    /** 设备码有效期（秒），超时需要重新申请。 */
    val expiresIn: Int,
)

/**
 * GitHub 访问令牌的存取。
 *
 * 匿名调用 api.github.com 只有 60 次/小时的额度，搜索几次就会触发限流（搜索接口更低，仅 10 次/分钟），
 * 带上令牌后提升到 5000 次/小时，因此设置页提供登录入口。
 * 令牌只用于读写 GitHub API，不参与 APK 下载请求，避免跨域重定向时把凭据带到其它主机。
 */
interface ReleaseTokenRepository {
    val state: StateFlow<ReleaseTokenState>

    /**
     * 校验并保存令牌，返回对应的 GitHub 登录名。
     *
     * @throws MarketException 令牌无效、网络不通或 GitHub 返回异常状态时抛出。
     */
    suspend fun login(value: String): String

    /** 清除已保存的令牌，回到匿名访问。 */
    suspend fun logout()

    /**
     * GitHub OAuth 设备码登录的第一步：申请设备码。
     *
     * 返回的 user_code 需要用户在 [start.verifyUrl]（https://github.com/login/device）输入；
     * 随后调用 [awaitDeviceApproval] 轮询直到授权完成或过期。
     *
     * @throws MarketException 网络不通或 GitHub 返回异常状态时抛出。
     */
    suspend fun startDeviceLogin(): DeviceLoginStart

    /**
     * 设备码登录的第二步：轮询等待用户授权，成功后校验并保存令牌。
     *
     * 每次轮询前回调 [onWaiting]，参数为已等待的秒数，UI 可用于进度展示。
     *
     * @return 授权完成后的 GitHub 登录名。
     * @throws MarketException 设备码过期、授权被拒绝或网络异常时抛出。
     */
    suspend fun awaitDeviceApproval(start: DeviceLoginStart, onWaiting: (secondsWaited: Int) -> Unit = {}): String

    /**
     * 查询当前令牌的 GitHub API 额度，返回（剩余, 上限）。
     *
     * 未登录时返回匿名额度；查询失败返回 null（额度只是展示信息，失败不影响功能）。
     */
    suspend fun quota(): Pair<Int, Int>?
}
