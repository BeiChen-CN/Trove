package com.app.market.data.local.cache

import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.preference.FdroidMirror
import com.app.market.domain.model.profile.MarketProfile
import com.app.market.domain.model.profile.OppoRequestContext
import com.app.market.domain.model.profile.OppoStoreRegion
import com.app.market.domain.repository.ProfileRepository
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

internal class AppDetailCache(
    private val store: PageContentStore,
    private val profiles: ProfileRepository,
    private val fdroidMirror: suspend () -> FdroidMirror,
    private val isXiaomiAnonymous: Boolean,
) {
    suspend fun read(source: AppSource, appId: Long, packageName: String, externalQuery: String?): AppDetail? {
        val scope = bestEffortPageCache { scope(source) } ?: return null
        val key = scope.key(appId, packageName, externalQuery)
        return store.readPage<AppDetailSnapshot>(key)?.restore()?.takeIf { it.matches(source, appId, packageName) }
    }

    suspend fun fetch(
        source: AppSource,
        appId: Long,
        packageName: String,
        externalQuery: String?,
        request: suspend () -> AppDetail,
    ): AppDetail {
        val scope = bestEffortPageCache { scope(source) } ?: return request()
        val detail = withContext(scope) { request() }
        if (detail.matches(source, appId, packageName)) {
            store.writePage(scope.key(appId, packageName, externalQuery), AppDetailSnapshot(detail))
        }
        return detail
    }

    private suspend fun scope(source: AppSource): AppDetailRequestScope? = when (source) {
        // Release 详情可能来自认证仓库。Google 版本查询和三星 ODC 的路由独立于该详情上下文。
        AppSource.GITHUB, AppSource.GITLAB, AppSource.GOOGLE, AppSource.SAMSUNG, AppSource.FDROID_CUSTOM -> null
        AppSource.XIAOMI -> if (isXiaomiAnonymous) AppDetailRequestScope(source, profile = profiles.load(source)) else null
        AppSource.VIVO, AppSource.HONOR, AppSource.HUAWEI -> AppDetailRequestScope(source, profile = profiles.load(source))
        AppSource.OPPO -> {
            val profile = profiles.load(source)
            val region = profiles.currentOppoStoreRegion()
            AppDetailRequestScope(source, profile = profile, oppoRegion = region, oppoContext = profiles.oppoRequestContext(region))
        }
        AppSource.FDROID -> AppDetailRequestScope(source, mirror = fdroidMirror())
        AppSource.WANDOUJIA, AppSource.TAPTAP, AppSource.KUAIBAO, AppSource.APPCHINA, AppSource.BOX7723, AppSource.GAME4399,
        AppSource.COOLAPK, AppSource.TENCENT, AppSource.IZZYONDROID, AppSource.FDROID_TUNA, AppSource.LSPOSED,
        AppSource.X360, AppSource.SHOUDJI, AppSource.HAIS, AppSource.APTOIDE, AppSource.APKPURE, AppSource.HULUXIA, AppSource.CCPLAY, AppSource.GHZS, AppSource.LENOVO, AppSource.NUBIA -> AppDetailRequestScope(source)
    }

    private fun AppDetail.matches(source: AppSource, appId: Long, packageName: String): Boolean {
        if (app.source != source) return false
        // 游戏盒搜索以站内 ID 生成临时包名，详情再解析实际包名。
        if (source == AppSource.GAME4399 && packageName == "com.game4399.app$appId") return appId > 0 && app.appId == appId
        if (source == AppSource.BOX7723 && packageName == "com.box7723.app$appId") return appId > 0 && app.appId == appId
        if (packageName.isBlank()) return appId > 0 && app.appId == appId
        return app.packageName.equals(packageName, ignoreCase = true)
    }
}

/** 详情请求及其缓存键使用同一份配置。常规请求继续实时读取设置。 */
internal class AppDetailRequestScope(
    val source: AppSource,
    val profile: MarketProfile? = null,
    val oppoRegion: OppoStoreRegion? = null,
    val oppoContext: OppoRequestContext? = null,
    val mirror: FdroidMirror? = null,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AppDetailRequestScope>

    fun key(appId: Long, packageName: String, externalQuery: String?): String = pageContentKey(
        "app-detail", source.token, appId.toString(), packageName, externalQuery, mirror?.token, oppoRegion?.name,
        oppoContext?.userRegion, oppoContext?.systemLocale, oppoContext?.supportedLocales, oppoContext?.locale,
        *profile?.cacheIdentity().orEmpty().toTypedArray(),
    )
}

internal class AppDetailProfileRepository(private val delegate: ProfileRepository) : ProfileRepository by delegate {
    override suspend fun load(appSource: AppSource): MarketProfile =
        currentCoroutineContext()[AppDetailRequestScope]?.takeIf { it.source == appSource }?.profile
            ?: delegate.load(appSource)

    override suspend fun currentOppoStoreRegion(): OppoStoreRegion =
        currentCoroutineContext()[AppDetailRequestScope]?.oppoRegion ?: delegate.currentOppoStoreRegion()

    override suspend fun oppoRequestContext(region: OppoStoreRegion): OppoRequestContext =
        currentCoroutineContext()[AppDetailRequestScope]?.takeIf { it.oppoRegion == region }?.oppoContext
            ?: delegate.oppoRequestContext(region)
}

// 逐项编码，避免字段值中的分隔符让不同请求得到相同的缓存键。
private fun MarketProfile.cacheIdentity(): List<String> = listOf(
    co, la, lo, cpuArchitecture, device, model, os, osV2, androidVersion, sdk, resolution,
    densityDpi, densityScaleFactor, miuiBigVersionCode, miuiBigVersionName, osBigVersionCode,
    osBigVersionName, marketVersion, pageConfigVersion, webResVersion, hybridFrameworkVersion, buildId,
    instanceId, hasGMSCore, supportedIslandVersion, hman, htype, spreadModelName, deliveryCountry,
    roamingCountry, osVer, magicVersion, androidApiVersion, apkVer, apkVerName, language, dpi, cpu,
    supportGms, terminalType, honorAndroidId, honorUdid, honorOaid, honorMagicSysVersion,
    honorUserType, honorDeviceMode, honorIsParallelSpace,
)
