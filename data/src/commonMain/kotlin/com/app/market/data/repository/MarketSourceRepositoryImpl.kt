package com.app.market.data.repository

import com.app.market.data.local.cache.AppDetailCache
import com.app.market.data.platform.ProxySource
import com.app.market.data.platform.withProxySource
import kotlinx.coroutines.flow.flowOn
import com.app.market.data.remote.apkpure.ApkPureApi
import com.app.market.data.remote.ccplay.CcplayApi
import com.app.market.data.remote.ghzs.GhzsApi
import com.app.market.data.remote.huluxia.HuluxiaApi
import com.app.market.data.remote.lenovo.LenovoApi
import com.app.market.data.remote.nubia.NubiaApi
import com.app.market.data.remote.game4399.Game4399Api
import com.app.market.data.remote.aptoide.AptoideApi
import com.app.market.data.remote.google.GooglePlayHistory
import com.app.market.data.remote.google.GooglePlayWebApi
import com.app.market.data.remote.releases.GithubRankingCatalog
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.repository.ReleaseRules
import com.app.market.domain.model.market.AppComments
import com.app.market.domain.model.market.AppCategory
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.AppSubCategory
import com.app.market.domain.model.market.CategoryOption
import com.app.market.domain.model.market.GameSubCategory
import com.app.market.domain.model.market.HistoricalVersion
import com.app.market.domain.model.market.HistoricalVersionPage
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.SearchPage
import com.app.market.domain.model.today.TodayArticle
import com.app.market.domain.model.today.TodayFeedPage
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateResult
import com.app.market.domain.model.update.ManualUpdateStatus
import com.app.market.domain.exception.MarketException
import com.app.market.domain.repository.GooglePlayAppVersion
import com.app.market.domain.repository.GooglePlayRepository
import com.app.market.domain.repository.FdroidRepository
import com.app.market.domain.repository.HaisRepository
import com.app.market.domain.repository.ShoudjiRepository
import com.app.market.domain.repository.TencentRepository
import com.app.market.domain.repository.X360Repository
import com.app.market.domain.repository.CoolapkRepository
import com.app.market.domain.repository.AppchinaRepository
import com.app.market.domain.repository.Box7723Repository
import com.app.market.domain.repository.HonorRepository
import com.app.market.domain.repository.HuaweiRepository
import com.app.market.domain.repository.KuaibaoRepository
import com.app.market.domain.repository.MarketRepository
import com.app.market.domain.repository.MarketSourceRepository
import com.app.market.domain.repository.OppoRepository
import com.app.market.domain.repository.SamsungRepository
import com.app.market.domain.repository.TodayRepository
import com.app.market.domain.repository.TapTapRepository
import com.app.market.domain.repository.TapTapRanking
import com.app.market.domain.repository.VivoRepository
import com.app.market.domain.repository.WandoujiaRepository
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Central source router. Capabilities are declared on [AppSource.capabilities]. */
internal class MarketSourceRepositoryImpl(
    private val market: MarketRepository,
    private val today: TodayRepository,
    private val vivo: VivoRepository,
    private val wandoujia: WandoujiaRepository,
    private val oppo: OppoRepository,
    private val samsung: SamsungRepository,
    private val honor: HonorRepository,
    private val huawei: HuaweiRepository,
    private val tapTap: TapTapRepository,
    private val kuaibao: KuaibaoRepository,
    private val appchina: AppchinaRepository,
    private val box7723: Box7723Repository,
    private val game4399: Game4399Api,
    private val fdroid: FdroidRepository,
    private val coolapk: CoolapkRepository,
    private val tencent: TencentRepository,
    private val izzy: FdroidRepository,
    private val releases: ReleaseSourceRepository,
    private val lsposed: LsposedRepository,
    private val tuna: FdroidRepository,
    private val x360: X360Repository,
    private val shoudji: ShoudjiRepository,
    private val hais: HaisRepository,
    private val google: GooglePlayWebApi,
    private val googleDelivery: GooglePlayRepository,
    private val googleHistory: GooglePlayHistory,
    private val aptoide: AptoideApi,
    private val apkPure: ApkPureApi,
    private val huluxia: HuluxiaApi,
    private val ccplay: CcplayApi,
    private val ghzs: GhzsApi,
    private val lenovo: LenovoApi,
    private val nubia: NubiaApi,
    private val detailCache: AppDetailCache,
    private val githubCatalog: GithubRankingCatalog,
    private val customFdroid: com.app.market.data.remote.fdroid.CustomFdroidSource,
) : MarketSourceRepository {
    private val commentTargets = CommentTargetCache()
    override suspend fun search(source: AppSource, keyword: String, page: Int): SearchPage =
        withProxySource(source) { searchPage(source, keyword, page) }

    private suspend fun searchPage(source: AppSource, keyword: String, page: Int): SearchPage = when (source) {
        AppSource.XIAOMI -> market.search(keyword, page)
        AppSource.VIVO -> vivo.search(keyword, page)
        AppSource.WANDOUJIA -> wandoujia.search(keyword, page)
        AppSource.OPPO -> oppo.search(keyword, page)
        AppSource.SAMSUNG -> samsung.search(keyword, page)
        AppSource.HONOR -> honor.search(keyword, page)
        AppSource.HUAWEI -> huawei.search(keyword, page)
        AppSource.TAPTAP -> tapTap.search(keyword, page)
        AppSource.KUAIBAO -> kuaibao.search(keyword, page)
        AppSource.APPCHINA -> appchina.search(keyword, page)
        AppSource.BOX7723 -> box7723.search(keyword, page)
        AppSource.GAME4399 -> game4399.search(keyword, page)
        AppSource.FDROID -> fdroid.search(keyword, page)
        AppSource.FDROID_CUSTOM -> customFdroid.search(keyword, page)
        AppSource.COOLAPK -> coolapk.search(keyword, page)
        AppSource.TENCENT -> tencent.search(keyword, page)
        AppSource.IZZYONDROID -> izzy.search(keyword, page)
        AppSource.FDROID_TUNA -> tuna.search(keyword, page)
        AppSource.GITHUB, AppSource.GITLAB -> releases.search(source, keyword, page)
        AppSource.LSPOSED -> lsposed.search(keyword, page)
        AppSource.X360 -> x360.search(keyword, page)
        AppSource.SHOUDJI -> shoudji.search(keyword, page)
        AppSource.HAIS -> hais.search(keyword, page)
        AppSource.GOOGLE -> google.search(keyword, page)
        AppSource.APTOIDE -> aptoide.search(keyword, page)
        AppSource.APKPURE -> apkPure.search(keyword, page)
        AppSource.HULUXIA -> huluxia.search(keyword, page)
        AppSource.CCPLAY -> ccplay.search(keyword, page)
        AppSource.GHZS -> ghzs.search(keyword, page)
        AppSource.LENOVO -> lenovo.search(keyword, page)
        AppSource.NUBIA -> nubia.search(keyword, page)
    }

    override suspend fun categoryApps(
        source: AppSource,
        category: AppCategory,
        subCategory: AppSubCategory,
        gameSubCategory: GameSubCategory,
        page: Int,
    ): SearchPage {
        // 当前统一使用小米公开网页分类接口；其余来源的分类 API 尚未接入。
        val categoryId = if (category == AppCategory.GAMES) gameSubCategory.xiaomiCategoryId else subCategory.xiaomiCategoryId
        return withProxySource(AppSource.XIAOMI) { market.categoryApps(categoryId, page) }
    }

    override suspend fun categoryOptions(source: AppSource, category: AppCategory): List<CategoryOption> =
        withProxySource(source) { loadCategoryOptions(source, category) }

    private suspend fun loadCategoryOptions(source: AppSource, category: AppCategory): List<CategoryOption> = when {
        source == AppSource.OPPO -> oppo.categories(category)
        source == AppSource.GOOGLE -> googleDelivery.categoryOptions(category)
        source == AppSource.TAPTAP && category == AppCategory.GAMES ->
            listOf(CategoryOption("hot", "hot"), CategoryOption("new", "new"), CategoryOption("sell", "sell"))
        else -> emptyList()
    }

    override suspend fun browseCategory(source: AppSource, category: AppCategory, optionId: String?, page: Int): SearchPage = withProxySource(source) {
        when {
            source == AppSource.HUAWEI -> if (category == AppCategory.GAMES) huawei.gameRankings(page) else huawei.appRankings(page)
            source == AppSource.GOOGLE -> googleDelivery.browseCategory(category, optionId, page)
            source == AppSource.OPPO -> if (optionId == null) SearchPage(emptyList(), hasMore = false)
                else oppo.categoryApps(optionId, page)
            source == AppSource.TAPTAP && category == AppCategory.GAMES -> tapTap.ranking(
                when (optionId) {
                    "new" -> TapTapRanking.NEW
                    "sell" -> TapTapRanking.SELL
                    else -> TapTapRanking.HOT
                }, page,
            )
            else -> throw MarketException("Category source is not supported")
        }
    }

    override suspend fun githubRanking(category: AppCategory, page: Int, recentlyUpdated: Boolean, minStars: Long, refresh: Boolean) =
        githubCatalog.ranking(category, page, recentlyUpdated, minStars, refresh)

    override suspend fun prefetchGithubRanking(category: AppCategory, page: Int, recentlyUpdated: Boolean, minStars: Long) =
        githubCatalog.prefetch(category, page, recentlyUpdated, minStars)

    override suspend fun githubDeveloperApps(category: AppCategory, owner: String, page: Int) =
        githubCatalog.developer(category, owner, page)

    override suspend fun githubApkStatus(entry: com.app.market.domain.model.market.GithubRankingEntry) =
        releases.githubApkStatus(entry.repoUrl)

    override suspend fun cachedAppDetail(
        source: AppSource,
        appId: Long,
        packageName: String,
        externalQuery: String?,
    ): AppDetail? = if (source == AppSource.GITHUB) releases.cachedGithubDetail(appId, packageName)
        else detailCache.read(source, appId, packageName, externalQuery)

    override suspend fun appDetail(
        source: AppSource,
        appId: Long,
        packageName: String,
        externalQuery: String?,
    ): AppDetail = detailCache.fetch(source, appId, packageName, externalQuery) {
        withProxySource(source) { fetchAppDetail(source, appId, packageName, externalQuery) }
    }

    private suspend fun fetchAppDetail(
        source: AppSource,
        appId: Long,
        packageName: String,
        externalQuery: String?,
    ): AppDetail = when (source) {
        AppSource.XIAOMI -> market.appDetail(appId, packageName, externalQuery)
        AppSource.VIVO -> vivo.appDetail(
            resolveStoreAppId(source, packageName, appId) { vivo.search(it, 0) },
            packageName,
        )

        AppSource.WANDOUJIA -> wandoujia.appDetail(
            resolveStoreAppId(source, packageName, appId) { wandoujia.search(it, 0) },
        )

        AppSource.OPPO -> oppo.appDetail(appId, packageName, externalQuery)
        AppSource.SAMSUNG -> samsung.appDetail(appId, packageName, externalQuery)
        AppSource.HONOR -> honor.appDetail(appId, packageName)
        AppSource.HUAWEI -> huawei.appDetail(appId, packageName)
        AppSource.TAPTAP -> tapTap.appDetail(appId, packageName)
        AppSource.KUAIBAO -> kuaibao.appDetail(appId)
        AppSource.APPCHINA -> appchina.appDetail(appId, packageName)
        AppSource.GAME4399 -> game4399.appDetail(appId, packageName)
        AppSource.BOX7723 -> box7723.appDetail(
            resolveStoreAppId(source, packageName, appId) { box7723.search(it, 0) },
        )
        // F-Droid 无站内数字 id，以 packageName 为真实键
        AppSource.FDROID -> fdroid.appDetail(packageName)
        AppSource.FDROID_CUSTOM -> customFdroid.detail(appId, packageName)
        AppSource.COOLAPK -> coolapk.appDetail(appId, packageName)
        AppSource.TENCENT -> tencent.appDetail(packageName)
        AppSource.IZZYONDROID -> izzy.appDetail(packageName)
        AppSource.FDROID_TUNA -> tuna.appDetail(packageName)
        AppSource.GITHUB -> if (packageName.isEmpty() && externalQuery != null) {
            releases.githubRepositoryDetail(externalQuery)
        } else releases.appDetail(source, appId, packageName)
        AppSource.GITLAB -> releases.appDetail(source, appId, packageName)
        AppSource.LSPOSED -> lsposed.appDetail(packageName)
        AppSource.X360 -> x360.appDetail(appId, packageName)
        AppSource.SHOUDJI -> shoudji.appDetail(appId, packageName)
        AppSource.HAIS -> hais.appDetail(packageName)
        AppSource.GOOGLE -> googleDetailWithVersion(packageName, google.detail(packageName), googleDelivery::queryVersion)
        AppSource.APTOIDE -> aptoide.detail(packageName)
        AppSource.APKPURE -> apkPure.detail(packageName, externalQuery.orEmpty())
        AppSource.HULUXIA -> huluxia.detail(appId, packageName)
        AppSource.CCPLAY -> ccplay.detail(appId, packageName)
        AppSource.GHZS -> ghzs.detail(appId, packageName)
        AppSource.LENOVO -> lenovo.detail(appId, packageName)
        AppSource.NUBIA -> nubia.detail(appId, packageName)
    }

    override suspend fun appComments(source: AppSource, app: MarketAppInfo): AppComments = withProxySource(source) {
        if (!source.capabilities.supportsComments) return@withProxySource AppComments(emptyList(), 0L)
        when (source) {
            // 好游快爆网页端有原生评论协议
            AppSource.KUAIBAO -> {
                val target = if (app.source == AppSource.KUAIBAO) app else commentTargets.resolve(AppSource.KUAIBAO, app.packageName) {
                    var match: MarketAppInfo? = null
                    val checked = mutableSetOf<Long>()
                    for (query in listOf(app.packageName, app.displayName).filter { it.isNotBlank() }.distinct()) {
                        val hits = kuaibao.search(query, 0).items.take(8)
                        for (hit in hits) {
                            if (!checked.add(hit.appId)) continue
                            val detail = try { kuaibao.appDetail(hit.appId).app }
                            catch (error: kotlinx.coroutines.CancellationException) { throw error }
                            catch (_: Exception) { continue }
                            if (detail.packageName == app.packageName) { match = detail; break }
                        }
                        if (match != null) break
                    }
                    match ?: throw MarketException("好游快爆未收录此应用的评论")
                }
                try { kuaibao.appComments(target) }
                catch (error: kotlinx.coroutines.CancellationException) { throw error }
                catch (error: Exception) { commentTargets.invalidate(AppSource.KUAIBAO, app.packageName); throw error }
            }
            // 应用汇详情页自带最近评论，直接按包名抓取
            AppSource.APPCHINA -> appchina.appComments(app)
            // 应用宝评论页内嵌结构化评分与评论正文
            AppSource.TENCENT -> tencent.appComments(app)
            // TapTap 网页版评价接口
            AppSource.TAPTAP -> tapTap.appComments(app)
            AppSource.X360 -> x360.appComments(app)
            AppSource.SHOUDJI, AppSource.HAIS -> AppComments(emptyList(), 0L)
            AppSource.FDROID -> AppComments(emptyList(), 0L)
            else -> {
                val xiaomi = if (app.source == AppSource.XIAOMI) app else commentTargets.resolve(AppSource.XIAOMI, app.packageName) { app.onXiaomi() }
                try { market.appComments(xiaomi.appId, xiaomi.versionCode) }
                catch (error: kotlinx.coroutines.CancellationException) { throw error }
                catch (error: Exception) { commentTargets.invalidate(AppSource.XIAOMI, app.packageName); throw error }
            }
        }
    }

    override suspend fun sameDeveloperApps(source: AppSource, app: MarketAppInfo): List<MarketAppInfo> {
        if (!source.capabilities.supportsSameDeveloperApps) return emptyList()
        val xiaomi = app.onXiaomi()
        return filterSameDeveloperCandidates(app.packageName, market.sameDeveloperApps(xiaomi.appId))
    }

    override suspend fun releaseRules(app: MarketAppInfo) = releases.rules(app)

    override suspend fun setReleaseRules(app: MarketAppInfo, rules: ReleaseRules) = releases.setRules(app, rules)

    override suspend fun downloadMeta(source: AppSource, app: MarketAppInfo, keyword: String): DownloadMeta =
        withProxySource(source) { resolveDownload(source, app, keyword) }

    private suspend fun resolveDownload(source: AppSource, app: MarketAppInfo, keyword: String): DownloadMeta = when (source) {
        AppSource.XIAOMI -> market.downloadMeta(app, keyword)
        AppSource.VIVO -> vivo.downloadMeta(app)
        AppSource.WANDOUJIA -> wandoujia.downloadMeta(app)
        AppSource.OPPO -> oppo.downloadMeta(app)
        AppSource.SAMSUNG -> samsung.downloadMeta(app)
        AppSource.HONOR -> honor.downloadMeta(app)
        AppSource.HUAWEI -> huawei.downloadMeta(app)
        AppSource.TAPTAP -> tapTap.downloadMeta(app)
        AppSource.KUAIBAO -> kuaibao.downloadMeta(app)
        AppSource.APPCHINA -> appchina.downloadMeta(app)
        AppSource.BOX7723 -> box7723.downloadMeta(app)
        AppSource.GAME4399 -> game4399.downloadMeta(app)
        AppSource.FDROID -> fdroid.downloadMeta(app)
        AppSource.FDROID_CUSTOM -> customFdroid.download(app)
        AppSource.COOLAPK -> coolapk.downloadMeta(app)
        AppSource.TENCENT -> rescueIfOnly32Bit(tencent.downloadMeta(app)) {
            market.downloadMeta(app.onXiaomi(), keyword)
        }
        AppSource.IZZYONDROID -> izzy.downloadMeta(app)
        AppSource.FDROID_TUNA -> tuna.downloadMeta(app)
        AppSource.GITHUB, AppSource.GITLAB -> releases.downloadMeta(source, app)
        AppSource.LSPOSED -> lsposed.downloadMeta(app)
        AppSource.X360 -> x360.downloadMeta(app)
        AppSource.SHOUDJI -> shoudji.downloadMeta(app)
        AppSource.HAIS -> hais.downloadMeta(app)
        AppSource.GOOGLE -> googleDelivery.downloadMeta(app)
        AppSource.APTOIDE -> aptoide.downloadMeta(app)
        AppSource.APKPURE -> apkPure.downloadMeta(app)
        AppSource.HULUXIA -> huluxia.downloadMeta(app)
        AppSource.CCPLAY -> ccplay.downloadMeta(app)
        AppSource.GHZS -> ghzs.downloadMeta(app)
        AppSource.LENOVO -> lenovo.downloadMeta(app)
        AppSource.NUBIA -> nubia.downloadMeta(app)
    }

    override suspend fun downloadUpdateMeta(source: AppSource, app: MarketAppInfo): DownloadMeta =
        withProxySource(source) { resolveUpdate(source, app) }

    private suspend fun resolveUpdate(source: AppSource, app: MarketAppInfo): DownloadMeta = when (source) {
        AppSource.XIAOMI -> market.downloadUpdateMeta(app)
        AppSource.VIVO -> vivo.downloadUpdateMeta(app)
        // 批量更新来自豌豆荚自己的协议，下载元数据也用豌豆荚详情解析，避免重新按包名去小米找
        AppSource.WANDOUJIA -> wandoujia.downloadMeta(app)
        // 好游快爆网页渠道不暴露版本号，同样回退小米
        AppSource.KUAIBAO -> market.downloadUpdateMeta(app.onXiaomi())
        AppSource.APPCHINA -> appchina.downloadMeta(app)
        AppSource.BOX7723 -> market.downloadUpdateMeta(app.onXiaomi())
        AppSource.GAME4399 -> game4399.downloadMeta(app)
        AppSource.OPPO -> oppo.downloadUpdateMeta(app)
        AppSource.SAMSUNG -> samsung.downloadUpdateMeta(app)
        AppSource.HONOR -> honor.downloadUpdateMeta(app)
        AppSource.HUAWEI -> huawei.downloadUpdateMeta(app)
        AppSource.TAPTAP -> tapTap.downloadUpdateMeta(app)
        // F-Droid / 酷安使用自身全量下载解析。
        AppSource.FDROID -> fdroid.downloadMeta(app)
        AppSource.FDROID_CUSTOM -> customFdroid.download(app)
        AppSource.COOLAPK -> coolapk.downloadMeta(app)
        AppSource.TENCENT -> rescueIfOnly32Bit(tencent.downloadMeta(app)) {
            market.downloadUpdateMeta(app.onXiaomi())
        }
        AppSource.IZZYONDROID -> izzy.downloadMeta(app)
        AppSource.FDROID_TUNA -> tuna.downloadMeta(app)
        AppSource.GITHUB, AppSource.GITLAB -> releases.downloadMeta(source, app)
        AppSource.LSPOSED -> lsposed.downloadMeta(app)
        // 三个新源都只作为搜索/下载渠道，更新元数据回退小米解析。
        AppSource.X360, AppSource.SHOUDJI, AppSource.HAIS -> market.downloadUpdateMeta(app.onXiaomi())
        AppSource.GOOGLE -> googleDelivery.downloadMeta(app)
        AppSource.APTOIDE -> aptoide.downloadMeta(app)
        AppSource.APKPURE -> apkPure.downloadMeta(app)
        // 三个新源无更新协议，更新元数据回退小米解析。
        AppSource.HULUXIA, AppSource.CCPLAY, AppSource.GHZS -> market.downloadUpdateMeta(app.onXiaomi())
        AppSource.LENOVO -> lenovo.downloadMeta(app)
        AppSource.NUBIA -> nubia.downloadMeta(app)
    }

    override suspend fun loadReconciledCachedUpdates(): List<MarketAppInfo> =
        market.loadReconciledCachedUpdates()

    override fun checkUpdatesFlow(source: AppSource): Flow<List<MarketAppInfo>> = when (source) {
        AppSource.XIAOMI -> market.checkUpdatesFlow()
        AppSource.VIVO -> flow { emit(vivo.checkUpdates()) }
        AppSource.WANDOUJIA -> flow { emit(wandoujia.checkUpdates()) }
        AppSource.OPPO -> flow { emit(oppo.checkUpdates()) }
        AppSource.SAMSUNG -> flow { emit(samsung.checkUpdates()) }
        AppSource.HONOR -> flow { emit(honor.checkUpdates()) }
        AppSource.HUAWEI -> flow { emit(huawei.checkUpdates()) }
        AppSource.TAPTAP -> flow { emit(tapTap.checkUpdates()) }
        // 好游快爆无更新协议；能力声明已保证不会作为更新来源被选中
        AppSource.KUAIBAO -> flow { emit(emptyList()) }
        AppSource.APPCHINA -> flow { emit(appchina.checkUpdates()) }
        AppSource.BOX7723, AppSource.GAME4399 -> flow { emit(emptyList()) }
        // P2 起通过仓库索引做本地比对，首次调用会触发索引同步（约 20MB gzip）
        AppSource.FDROID -> flow { emit(fdroid.checkUpdates()) }
        AppSource.FDROID_CUSTOM -> flow { emit(customFdroid.updates()) }
        AppSource.COOLAPK -> flow { emit(coolapk.checkUpdates()) }
        AppSource.TENCENT -> flow { emit(tencent.checkUpdates()) }
        AppSource.IZZYONDROID -> flow { emit(izzy.checkUpdates()) }
        AppSource.FDROID_TUNA -> flow { emit(tuna.checkUpdates()) }
        AppSource.GITHUB, AppSource.GITLAB -> flow { emit(releases.checkUpdates(source)) }
        AppSource.LSPOSED -> flow { emit(lsposed.checkUpdates()) }
        // 无更新协议，能力位已保证不会被选为更新来源。
        AppSource.X360, AppSource.SHOUDJI, AppSource.HAIS, AppSource.APTOIDE, AppSource.APKPURE, AppSource.HULUXIA, AppSource.CCPLAY, AppSource.GHZS -> flow { emit(emptyList()) }
        AppSource.GOOGLE -> flow { emit(googleDelivery.checkUpdates()) }
        AppSource.LENOVO -> flow { emit(lenovo.checkUpdates()) }
        AppSource.NUBIA -> flow { emit(nubia.checkUpdates()) }
    }.flowOn(ProxySource(source))

    override suspend fun checkManualUpdate(source: AppSource, request: ManualUpdateRequest): ManualUpdateResult = withProxySource(source) {
        when (source) {
            AppSource.XIAOMI -> market.checkManualUpdate(request)
            AppSource.VIVO -> vivo.checkManualUpdate(request)
            // 豌豆荚用手动更新协议按包名单独查询，比搜索更可靠
            AppSource.WANDOUJIA -> wandoujia.checkManualUpdate(request)
            AppSource.KUAIBAO -> market.checkManualUpdate(request)
            AppSource.APPCHINA -> appchina.checkManualUpdate(request)
            AppSource.BOX7723 -> market.checkManualUpdate(request)
            AppSource.OPPO -> oppo.checkManualUpdate(request)
            AppSource.SAMSUNG -> samsung.checkManualUpdate(request)
            AppSource.HONOR -> honor.checkManualUpdate(request)
            AppSource.HUAWEI -> huawei.checkManualUpdate(request)
            AppSource.TAPTAP -> tapTap.checkManualUpdate(request)
            AppSource.FDROID -> fdroid.checkManualUpdate(request)
            AppSource.FDROID_CUSTOM -> customFdroid.manualUpdate(request)
            AppSource.COOLAPK -> coolapk.checkManualUpdate(request)
            AppSource.TENCENT -> tencent.checkManualUpdate(request)
            AppSource.IZZYONDROID -> izzy.checkManualUpdate(request)
            AppSource.FDROID_TUNA -> tuna.checkManualUpdate(request)
            AppSource.GITHUB, AppSource.GITLAB -> releases.checkManualUpdate(source, request)
            AppSource.LSPOSED -> lsposed.checkManualUpdate(request)
            AppSource.X360, AppSource.SHOUDJI, AppSource.HAIS -> market.checkManualUpdate(request)
            AppSource.GOOGLE -> googleDelivery.checkManualUpdate(request)
            AppSource.LENOVO -> lenovo.checkManualUpdate(request)
            AppSource.NUBIA -> nubia.checkManualUpdate(request)
            AppSource.GAME4399, AppSource.APTOIDE, AppSource.APKPURE, AppSource.HULUXIA, AppSource.CCPLAY, AppSource.GHZS -> ManualUpdateResult(ManualUpdateStatus.NOT_FOUND)
        }
    }

    override suspend fun goldMiFeed(source: AppSource, page: Int, pageSize: Int): TodayFeedPage = withProxySource(source) {
        when (source) {
            AppSource.OPPO -> oppo.beautyFeed(page, pageSize)
            // 无独立今日内容的来源回退小米商店今日。
            AppSource.XIAOMI, AppSource.WANDOUJIA, AppSource.SAMSUNG, AppSource.HUAWEI, AppSource.HONOR, AppSource.KUAIBAO, AppSource.APPCHINA, AppSource.BOX7723, AppSource.FDROID, AppSource.FDROID_TUNA, AppSource.COOLAPK, AppSource.TENCENT, AppSource.IZZYONDROID, AppSource.GITHUB, AppSource.GITLAB, AppSource.LSPOSED, AppSource.X360, AppSource.SHOUDJI, AppSource.HAIS, AppSource.GOOGLE, AppSource.APTOIDE, AppSource.APKPURE, AppSource.HULUXIA, AppSource.CCPLAY, AppSource.GHZS, AppSource.LENOVO, AppSource.NUBIA ->
                today.goldMiFeed(page, pageSize)
            AppSource.FDROID_CUSTOM, AppSource.GAME4399 -> today.goldMiFeed(page, pageSize)

            AppSource.VIVO -> vivo.auroraFeed(page, pageSize)
            AppSource.TAPTAP -> tapTap.todayFeed(page, pageSize)
        }
    }

    override suspend fun todayArticle(source: AppSource, rId: String): TodayArticle = withProxySource(source) {
        when (source) {
            AppSource.OPPO -> oppo.beautyArticle(rId)
            AppSource.XIAOMI, AppSource.WANDOUJIA, AppSource.SAMSUNG, AppSource.HUAWEI, AppSource.HONOR, AppSource.KUAIBAO, AppSource.APPCHINA, AppSource.BOX7723, AppSource.FDROID, AppSource.FDROID_TUNA, AppSource.COOLAPK, AppSource.TENCENT, AppSource.IZZYONDROID, AppSource.GITHUB, AppSource.GITLAB, AppSource.LSPOSED, AppSource.X360, AppSource.SHOUDJI, AppSource.HAIS, AppSource.GOOGLE, AppSource.APTOIDE, AppSource.APKPURE, AppSource.HULUXIA, AppSource.CCPLAY, AppSource.GHZS, AppSource.LENOVO, AppSource.NUBIA ->
                today.todayArticle(rId)
            AppSource.FDROID_CUSTOM, AppSource.GAME4399 -> today.todayArticle(rId)

            AppSource.VIVO -> vivo.auroraArticle(rId)
            AppSource.TAPTAP -> tapTap.todayArticle(rId)
        }
    }

    override suspend fun historicalVersions(
        source: AppSource,
        appId: Long,
        packageName: String,
        offset: Int,
    ): HistoricalVersionPage = withProxySource(source) { historyPage(source, appId, packageName, offset) }

    private suspend fun historyPage(source: AppSource, appId: Long, packageName: String, offset: Int): HistoricalVersionPage = when (source) {
        AppSource.WANDOUJIA -> wandoujia.historicalVersions(
            resolveStoreAppId(source, packageName, appId) { wandoujia.search(it, 0) },
            packageName,
            offset,
        )
        // 应用汇历史接口强制要求站内数字 id：换源进入时 appId 可能为 0，先按包名补齐。
        AppSource.APPCHINA -> appchina.historicalVersions(
            resolveStoreAppId(source, packageName, appId) { appchina.search(it, 0) },
            packageName,
            offset,
        )
        AppSource.FDROID -> fdroid.historicalVersions(packageName, offset)
        AppSource.FDROID_CUSTOM -> customFdroid.history(appId, packageName, offset)
        AppSource.IZZYONDROID -> izzy.historicalVersions(packageName, offset)
        AppSource.FDROID_TUNA -> tuna.historicalVersions(packageName, offset)
        AppSource.HAIS -> hais.historicalVersions(packageName, offset)
        AppSource.GOOGLE -> googleHistory.versions(packageName, offset)
        // 其余来源未声明 supportsHistoricalVersions，UI 不会进入；返回空页兜底
        else -> HistoricalVersionPage(items = emptyList(), nextOffset = null)
    }

    override suspend fun historicalDownloadMeta(source: AppSource, version: HistoricalVersion): DownloadMeta = withProxySource(source) {
        when (source) {
            AppSource.WANDOUJIA -> wandoujia.historicalDownloadMeta(version)
            AppSource.APPCHINA -> appchina.historicalDownloadMeta(version)
            AppSource.FDROID -> fdroid.historicalDownloadMeta(version)
            AppSource.FDROID_CUSTOM -> customFdroid.historicalDownload(version)
            AppSource.IZZYONDROID -> izzy.historicalDownloadMeta(version)
            AppSource.FDROID_TUNA -> tuna.historicalDownloadMeta(version)
            AppSource.HAIS -> hais.historicalDownloadMeta(version)
            AppSource.GOOGLE -> googleDelivery.historicalDownloadMeta(version)
            else -> throw MarketException("该来源不支持历史版本下载")
        }
    }

    /**
     * 应用宝只托管 32 位包时改用小米源重取安装包。
     *
     * 应用宝的 `apk_all_data.platform` 是「被托管包内含哪些 ABI」的位掩码，
     * 不是可请求的偏好参数——实测换 UA、加 `platform`/`cpuin`/`abi` 等几十个字段都返回同一个包，
     * 说明 64 位变体根本没有暴露在接口上（支付宝、小红书、快手、京东、唯品会、知乎、B 站都是如此）。
     * 因此这里不重试应用宝，而是直接换成按设备架构派发安装包的小米源，
     * 让 64 位设备拿到 64 位包；小米也拿不到时保持应用宝的结果，不让下载整体失败。
     */
    private suspend fun rescueIfOnly32Bit(
        tencentMeta: DownloadMeta,
        fallback: suspend () -> DownloadMeta,
    ): DownloadMeta {
        if (!tencentMeta.is32BitOnly) return tencentMeta
        // 小米按设备 cpuArchitecture 派发安装包，且不回报 ABI 列表；
        // 换源失败或换回来的也没更像 64 位时，保留应用宝的结果不让下载整体失败。
        val rescued = runCatching { fallback() }.getOrNull() ?: return tencentMeta
        return if (rescued.is32BitOnly) tencentMeta else rescued
    }

    private suspend fun MarketAppInfo.onXiaomi(): MarketAppInfo {
        if (source == AppSource.XIAOMI) return this
        return market.appDetail(
            appId = 0L,
            packageName = packageName,
            externalQuery = "id=$packageName",
        ).app.copy(
            installedVersionName = installedVersionName,
            installedVersionCode = installedVersionCode,
            installedOldApkHash = installedOldApkHash,
            installedBaseApkPath = installedBaseApkPath,
            installedSplits = installedSplits,
        )
    }
}

internal suspend fun googleDetailWithVersion(
    packageName: String,
    detail: AppDetail,
    queryVersion: suspend (String) -> GooglePlayAppVersion,
): AppDetail {
    if (detail.app.packageName != packageName) throw MarketException("Google Play detail identity mismatch")
    val version = try {
        queryVersion(packageName)
    } catch (error: kotlinx.coroutines.CancellationException) {
        throw error
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        return detail
    }
    currentCoroutineContext().ensureActive()
    if (version.packageName != packageName || version.versionCode <= 0) return detail
    return detail.copy(app = detail.app.copy(versionCode = version.versionCode, versionName = version.versionName))
}

private suspend fun resolveStoreAppId(
    source: AppSource,
    packageName: String,
    appId: Long,
    search: suspend (String) -> SearchPage,
): Long = appId.takeIf { it > 0L } ?: search(packageName).items
    .firstOrNull { it.packageName.equals(packageName, true) }
    ?.appId
?: throw IllegalStateException("${source.token} 未收录该应用")

internal fun filterSameDeveloperCandidates(
    currentPackageName: String,
    candidates: List<MarketAppInfo>,
): List<MarketAppInfo> = candidates
    .filterNot { it.packageName.equals(currentPackageName, ignoreCase = true) }
    .distinctBy { it.packageName.lowercase() }
