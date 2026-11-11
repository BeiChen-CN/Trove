package com.app.market.domain.exception

/** 当前 Release 没有符合应用文件名规则的 APK。 */
class ReleaseAssetFilterException : RuntimeException("No APK matches the filename filter")
