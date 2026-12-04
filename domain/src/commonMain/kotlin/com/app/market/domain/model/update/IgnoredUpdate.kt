package com.app.market.domain.model.update

import com.app.market.domain.model.market.AppSource

data class IgnoredUpdate(
    val appId: Long,
    val packageName: String,
    val displayName: String,
    val versionName: String,
    val versionCode: Long,
    val icon: String,
    val isSystemApp: Boolean,
    /** 手动添加的本机应用和旧版记录可能没有商店来源。 */
    val source: AppSource? = null,
)
