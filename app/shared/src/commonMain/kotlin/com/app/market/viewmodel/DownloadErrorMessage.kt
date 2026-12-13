package com.app.market.viewmodel

import com.app.market.domain.exception.Game4399DownloadUnavailable
import com.app.market.domain.exception.ReleaseAssetFilterException
import com.app.market.platform.AppStrings
import com.app.market.resources.Res
import com.app.market.resources.download_failed
import com.app.market.resources.game4399_website_only
import com.app.market.resources.release_filter_no_match

internal suspend fun AppStrings.downloadErrorMessage(error: Throwable): String = when (error) {
    is Game4399DownloadUnavailable -> getString(Res.string.game4399_website_only)
    is ReleaseAssetFilterException -> getString(Res.string.release_filter_no_match)
    else -> error.message ?: getString(Res.string.download_failed)
}
