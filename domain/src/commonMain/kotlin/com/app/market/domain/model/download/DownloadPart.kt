package com.app.market.domain.model.download

data class DownloadPart(
    val name: String,
    val type: String,
    val url: String,
    val size: Long,
    val hash: String = "",
    val patch: DownloadPatch? = null,
    /** Google Play 分包标识；基础包显式使用空字符串，null 表示缺失。 */
    val googleSplitId: String? = null,
)
