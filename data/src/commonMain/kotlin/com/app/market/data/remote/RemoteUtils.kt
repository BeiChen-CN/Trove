package com.app.market.data.remote

import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateResult
import com.app.market.domain.model.update.ManualUpdateStatus
import com.app.market.domain.repository.InstalledPackagesRepository
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.random.Random

/** 表单体 / 查询参数统一编码，供各来源协议复用。 */
internal fun urlEncodeParameters(values: Map<String, String>): String =
    values.entries.joinToString("&") { (key, value) ->
        "${key.encodeURLParameter()}=${value.encodeURLParameter()}"
    }

internal fun Long.kibToBytes(): Long = if (this > 0L) this * 1024L else 0L

internal fun Long.secondsToMillis(): Long = if (this > 0L) this * 1000L else 0L

internal fun randomHex(bytes: Int): String = Random.nextBytes(bytes).joinToString("") { byte ->
    (byte.toInt() and 0xff).toString(16).padStart(2, '0')
}

/**
 * 无批量更新协议的来源共用：逐包查询最新版本并与已安装版本比对。
 * 并发上限 4；未收录（[latestFor] 返回 null）跳过，单包失败不拖垮整批，
 * 全部失败时抛第一个错误，避免把网络故障误报为无更新。
 */
internal suspend fun checkUpdatesByPackage(
    installedPackages: InstalledPackagesRepository,
    latestFor: suspend (String) -> MarketAppInfo?,
): List<MarketAppInfo> {
    val installed = installedPackages.installed()
        .filter { it.packageName.isNotBlank() && it.versionCode > 0L }
    if (installed.isEmpty()) return emptyList()
    val semaphore = Semaphore(4)
    val results = coroutineScope {
        installed.map { local ->
            async {
                semaphore.withPermit {
                    try {
                        val found = latestFor(local.packageName)
                        Result.success(
                            found?.takeIf { it.versionCode > local.versionCode }?.copy(
                                installedVersionCode = local.versionCode,
                                installedVersionName = local.versionName,
                                installedSplits = local.splits,
                                installedBaseApkPath = local.baseApkPath,
                                isSystemApp = local.isSystemApp,
                            ),
                        )
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                }
            }
        }.awaitAll()
    }
    if (results.isNotEmpty() && results.none { it.isSuccess }) results.first().getOrThrow()
    return results.mapNotNull { it.getOrNull() }
}

internal suspend fun checkManualUpdateByPackage(
    request: ManualUpdateRequest,
    latestFor: suspend (String) -> MarketAppInfo?,
): ManualUpdateResult {
    val found = latestFor(request.packageName)
        ?: return ManualUpdateResult(ManualUpdateStatus.NOT_FOUND)
    if (found.versionCode <= request.versionCode) {
        return ManualUpdateResult(ManualUpdateStatus.RECOGNIZED_NO_UPDATE)
    }
    return ManualUpdateResult(
        ManualUpdateStatus.UPDATE_AVAILABLE,
        found.copy(
            installedVersionCode = request.versionCode,
            installedVersionName = request.versionName,
            installedSplits = request.splits,
            isSystemApp = request.isSystemApp,
        ),
    )
}
