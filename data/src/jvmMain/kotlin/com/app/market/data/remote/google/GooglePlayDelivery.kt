package com.app.market.data.remote.google

import com.app.market.domain.model.download.GooglePlayDeviceSnapshot
import com.app.market.domain.repository.SourceProxyRepository
import com.aurora.gplayapi.NoopPlayLogger
import com.aurora.gplayapi.PlayClient
import com.aurora.gplayapi.model.App
import com.aurora.gplayapi.model.AppField
import com.aurora.gplayapi.model.AppFile
import com.aurora.gplayapi.model.Delivery
import com.aurora.gplayapi.model.ItemFields
import com.aurora.gplayapi.model.Restriction
import com.aurora.gplayapi.session.DefaultPlaySessions
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Android 和 Desktop 共用的 delivery 边界；不改变现有 Web 搜索。 */
interface GooglePlayDelivery {
    suspend fun queryVersion(packageName: String): GooglePlayVersion
    suspend fun resolve(packageName: String): GooglePlayRelease
    suspend fun resolveVersion(packageName: String, versionCode: Long): GooglePlayRelease =
        resolve(packageName).takeIf { it.versionCode == versionCode } ?: throw GooglePlayDeliveryException()
}

data class GooglePlayVersion(
    val packageName: String,
    val versionCode: Long,
    val versionName: String = "",
    val availableForUpdate: Boolean = true,
)

private val versionFields = ItemFields.of(AppField.VERSION, AppField.PRICE, AppField.RESTRICTION)

internal fun App.toGooglePlayVersion() = GooglePlayVersion(
    packageName, versionCode, versionName,
    // 匿名会话无法领取付费应用。缺少报价时 isFree 也为 false，不能据此断定收费。
    availableForUpdate = restriction == Restriction.AVAILABLE && (isFree || price.isBlank()),
)

data class GooglePlayRelease(
    val packageName: String,
    val versionCode: Long,
    val offerType: Int,
    val files: List<GooglePlayFile>,
    val deviceSnapshot: GooglePlayDeviceSnapshot? = null,
)

data class GooglePlayFile(
    val splitId: String,
    val size: Long?,
    val sha256: String?,
    val sha1: String?,
    val md5: String?,
)

/** 报错不携带上游消息、请求地址或原始异常，避免凭据进入日志。 */
class GooglePlayDeliveryException internal constructor() : Exception("Google Play delivery failed")

/** 内部凭据仅供下载组件短暂使用，禁止持久化和记录。 */
internal class GooglePlayFileCredentials(
    val url: String,
    val cookies: List<Pair<String, String>>,
) {
    override fun toString(): String = "GooglePlayFileCredentials(redacted)"
}

/** 每次创建一个独立匿名身份；请在进程内复用实例。 */
internal class GooglePlayDeliveryClient(
    private val snapshot: GooglePlayDeviceSnapshot,
    proxy: SourceProxyRepository,
) : GooglePlayDelivery {
    private val engine = GooglePlayTransport(proxy)
    private val sessions = DefaultPlaySessions(
        engine = engine,
        device = snapshot.toDeviceProfile(),
        locale = Locale.forLanguageTag(snapshot.locale),
        authenticated = null,
        logger = NoopPlayLogger,
    )
    private val client = PlayClient(engine, sessions, NoopPlayLogger)

    override suspend fun queryVersion(packageName: String): GooglePlayVersion = guarded {
        details(packageName).toGooglePlayVersion()
    }

    private suspend fun details(packageName: String) = client.apps.details(
        packageName.also { require(it.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) },
        versionFields,
        null,
    ).also { require(it.packageName == packageName && it.versionCode > 0) }

    override suspend fun resolve(packageName: String): GooglePlayRelease = guarded {
        val app = details(packageName)
        resolveRelease(app.packageName, app.versionCode, app.offerType)
    }

    override suspend fun resolveVersion(packageName: String, versionCode: Long): GooglePlayRelease = guarded {
        val app = details(packageName)
        resolveRelease(app.packageName, versionCode, app.offerType)
    }

    private suspend fun resolveRelease(packageName: String, versionCode: Long, offerType: Int): GooglePlayRelease {
        require(versionCode > 0 && offerType > 0)
        val delivery = client.delivery.resolveDelivery(packageName, versionCode, offerType, patchFormats = emptyList())
        return delivery.toGooglePlayRelease(packageName, versionCode, offerType, snapshot)
    }

    /** 重新获取短期凭据，恢复时仅使用已持久化的文件身份。 */
    internal suspend fun credentials(
        packageName: String,
        versionCode: Long,
        offerType: Int,
        splitId: String,
        expectedSize: Long,
        checksum: String,
    ): GooglePlayFileCredentials = guarded {
        require(packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")))
        require(versionCode > 0 && offerType > 0 && expectedSize > 0)
        requireSupportedGooglePlayChecksum(checksum)
        val delivery = client.delivery.resolveDelivery(packageName, versionCode, offerType, patchFormats = emptyList())
        require(delivery.encryption == null)
        val files = delivery.files.map(::metadata)
        val index = verifiedGooglePlayFileIndex(files, versionCode, delivery.versionCode, splitId, expectedSize, checksum)
        val file = delivery.files[index]
        val url = requireNotNull(file.url.toHttpUrlOrNull())
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty())
        val cookies = delivery.downloadAuthCookies.map {
            require(it.name.isNotEmpty() && it.name.all { c -> c.code in 33..126 && c !in "()<>@,;:\\\"/[]?={} " })
            require(it.value.all { c -> c.code in 33..126 && c != ';' && c != ',' && c != '\\' && c != '"' })
            it.name to it.value
        }
        GooglePlayFileCredentials(file.url, cookies)
    }

    internal suspend fun credentials(release: GooglePlayRelease, splitId: String): GooglePlayFileCredentials {
        val expected = guarded { release.files.single { it.splitId == splitId } }
        val checksum = expected.sha256 ?: expected.sha1 ?: expected.md5 ?: throw GooglePlayDeliveryException()
        val size = expected.size ?: throw GooglePlayDeliveryException()
        return credentials(release.packageName, release.versionCode, release.offerType, splitId, size, checksum)
    }

    private suspend fun <T> guarded(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw GooglePlayDeliveryException()
    }
}

internal fun Delivery.toGooglePlayRelease(
    packageName: String,
    requestedVersion: Long,
    offerType: Int,
    snapshot: GooglePlayDeviceSnapshot,
): GooglePlayRelease {
    requireDeliveryVersion(requestedVersion, versionCode)
    require(encryption == null)
    val metadata = files.map(::metadata)
    require(metadata.count { it.splitId == "base" } == 1)
    require(metadata.map { it.splitId }.toSet().size == metadata.size)
    return GooglePlayRelease(packageName, requestedVersion, offerType, metadata, snapshot)
}

private fun metadata(file: AppFile): GooglePlayFile {
    val id = when (file.type) {
        AppFile.Type.BASE -> "base"
        AppFile.Type.SPLIT -> "split:" + file.name.removeSuffix(".apk")
        AppFile.Type.OBB -> "obb:" + file.name
        AppFile.Type.PATCH -> "obb-patch:" + file.name
    }
    require(id.length <= 255 && id.matches(Regex("[A-Za-z0-9_.:-]+")))
    require(file.type != AppFile.Type.SPLIT || (file.name.endsWith(".apk") && id.length > 6))
    require(file.size >= 0)
    fun digest(value: String, length: Int): String? = value.takeIf { it.isNotEmpty() }?.also {
        require(it.length == length && it.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' })
    }?.lowercase(Locale.ROOT)
    return GooglePlayFile(id, file.size.takeIf { it > 0 }, digest(file.sha256, 64), digest(file.sha1, 40), digest(file.md5, 32))
}

/** 校验持久化摘要的格式，按十六进制长度区分算法。 */
internal fun requireSupportedGooglePlayChecksum(checksum: String) {
    require(checksum.length in setOf(32, 40, 64))
    require(checksum.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
}

/** 请求已指定 vc，gplayapi 在响应省略 servedVersionCode 时返回 0。显式返回的版本必须匹配。 */
private fun requireDeliveryVersion(requested: Long, served: Long) {
    require(requested > 0 && (served == 0L || served == requested))
}

/** 从重新获取的元数据中找到唯一且与持久化身份完全匹配的文件。 */
internal fun verifiedGooglePlayFileIndex(
    files: List<GooglePlayFile>,
    expectedVersion: Long,
    actualVersion: Long,
    splitId: String,
    expectedSize: Long,
    checksum: String,
): Int {
    requireDeliveryVersion(expectedVersion, actualVersion)
    require(expectedSize > 0)
    requireSupportedGooglePlayChecksum(checksum)
    require(files.map { it.splitId }.toSet().size == files.size)
    // 下载任务使用空字符串表示基础包；协议层使用稳定标识 base。
    val requestedId = splitId.ifEmpty { "base" }
    val index = files.indexOfFirst { it.splitId == requestedId }
    require(index >= 0)
    val file = files[index]
    require(file.size == expectedSize)
    val actual = when (checksum.length) {
        32 -> file.md5
        40 -> file.sha1
        64 -> file.sha256
        else -> null
    }
    require(actual != null && actual.equals(checksum, ignoreCase = true))
    return index
}
