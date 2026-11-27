package com.app.market.data.local.cache

import com.app.market.domain.model.market.AppComment
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppPromotion
import com.app.market.domain.model.market.AppScreenshot
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.AppVideo
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.ScreenshotOrientation
import kotlinx.serialization.Serializable

/** 白名单序列化，仅保存页面展示字段。 */
@Serializable
@ConsistentCopyVisibility
internal data class AppDetailSnapshot private constructor(
    private val app: MarketAppSnapshot,
    private val brief: String,
    private val introduction: String,
    private val changeLog: String,
    private val category: String,
    private val ageClassification: String,
    private val downloadCount: Long,
    private val registrationNum: String,
    private val updateTime: Long,
    private val privacyUrl: String,
    private val screenshots: List<ScreenshotSnapshot>,
    private val videos: List<VideoSnapshot>,
    private val commentCount: Long,
    private val comments: List<CommentSnapshot>,
    private val sameDeveloperApps: List<MarketAppSnapshot>,
    private val promotions: List<PromotionSnapshot>,
    private val signerFingerprints: List<String> = emptyList(),
    private val antiFeatures: List<String> = emptyList(),
    private val declaredPermissions: List<String> = emptyList(),
) {
    constructor(detail: AppDetail) : this(
        MarketAppSnapshot(detail.app), detail.brief, detail.introduction, detail.changeLog,
        detail.category, detail.ageClassification, detail.downloadCount, detail.registrationNum,
        detail.updateTime, detail.privacyUrl, detail.screenshots.map(::ScreenshotSnapshot),
        detail.videos.map(::VideoSnapshot), detail.commentCount, detail.comments.map(::CommentSnapshot),
        detail.sameDeveloperApps.map(::MarketAppSnapshot), detail.promotions.map(::PromotionSnapshot),
        detail.signerFingerprints, detail.antiFeatures, detail.declaredPermissions,
    )

    fun restore(): AppDetail = AppDetail(
        app = app.restore(), brief = brief, introduction = introduction, changeLog = changeLog,
        category = category, ageClassification = ageClassification, downloadCount = downloadCount,
        registrationNum = registrationNum, updateTime = updateTime, privacyUrl = privacyUrl,
        screenshots = screenshots.map { it.restore() }, videos = videos.map { it.restore() },
        commentCount = commentCount, comments = comments.map { it.restore() },
        sameDeveloperApps = sameDeveloperApps.map { it.restore() }, promotions = promotions.map { it.restore() },
        signerFingerprints = signerFingerprints, antiFeatures = antiFeatures, declaredPermissions = declaredPermissions,
    )
}

@Serializable
private data class MarketAppSnapshot(
    val appId: Long,
    val packageName: String,
    val displayName: String,
    val publisherName: String,
    val versionName: String,
    val versionCode: Long,
    val icon: String,
    val ratingScore: Double,
    val changeLog: String,
    val type: String,
    val source: AppSource,
    val category: String,
    val downloadCount: Long,
) {
    constructor(app: MarketAppInfo) : this(
        app.appId, app.packageName, app.displayName, app.publisherName, app.versionName, app.versionCode,
        app.icon, app.ratingScore, app.changeLog, app.type, app.source, app.category, app.downloadCount,
    )

    fun restore(): MarketAppInfo = MarketAppInfo(
        appId = appId, packageName = packageName, displayName = displayName, publisherName = publisherName,
        versionName = versionName, versionCode = versionCode, icon = icon, apkSize = 0L,
        ratingScore = ratingScore, changeLog = changeLog, type = type, source = source,
        category = category, downloadCount = downloadCount,
    )
}

@Serializable
private data class ScreenshotSnapshot(val url: String, val orientation: ScreenshotOrientation, val expandedUrl: String) {
    constructor(item: AppScreenshot) : this(item.url, item.orientation, item.expandedUrl)
    fun restore() = AppScreenshot(url, orientation, expandedUrl)
}

@Serializable
private data class VideoSnapshot(val url: String, val coverUrl: String, val orientation: ScreenshotOrientation, val title: String) {
    constructor(item: AppVideo) : this(item.url, item.coverUrl, item.orientation, item.title)
    fun restore() = AppVideo(url, coverUrl, orientation, title)
}

@Serializable
private data class CommentSnapshot(val userName: String, val content: String, val score: Double) {
    constructor(item: AppComment) : this(item.userName, item.content, item.score)
    fun restore() = AppComment(userName, content, score)
}

@Serializable
private data class PromotionSnapshot(
    val previewImageUrl: String,
    val expandedImageUrl: String,
    val title: String,
    val description: String,
    val category: String,
    val activityTag: String,
    val jumpUrl: String,
) {
    constructor(item: AppPromotion) : this(
        item.previewImageUrl, item.expandedImageUrl, item.title, item.description, item.category, item.activityTag, item.jumpUrl,
    )

    fun restore() = AppPromotion(previewImageUrl, expandedImageUrl, title, description, category, activityTag, jumpUrl)
}
