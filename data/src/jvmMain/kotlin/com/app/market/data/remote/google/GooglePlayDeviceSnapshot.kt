package com.app.market.data.remote.google

import com.app.market.domain.model.download.GooglePlayDevicePropertyKeys
import com.app.market.domain.model.download.GooglePlayDeviceSnapshot
import com.aurora.gplayapi.device.DeviceProfile
import com.aurora.gplayapi.device.DeviceRegistry
import java.util.Locale
import java.util.Properties

/** 只复制已知设备属性，排除任何会话或下载凭据。 */
internal fun googlePlaySnapshot(properties: Properties, locale: Locale = Locale.getDefault()): GooglePlayDeviceSnapshot {
    val allowed = properties.stringPropertyNames().filter { it in GooglePlayDevicePropertyKeys }
        .associateWith { properties.getProperty(it) }
    val snapshot = GooglePlayDeviceSnapshot(properties = allowed, locale = locale.toLanguageTag())
    snapshot.toDeviceProfile() // 在持久化前校验必需属性和数值。
    return snapshot
}

internal fun desktopGooglePlaySnapshot(): GooglePlayDeviceSnapshot =
    googlePlaySnapshot(requireNotNull(DeviceRegistry.byId("px_9a")).toProperties())

/** 旧版本始终使用 gplayapi 4.0.0 的默认 px_9a。 */
internal fun legacyGooglePlaySnapshot(): GooglePlayDeviceSnapshot = desktopGooglePlaySnapshot()

internal fun validateGooglePlaySnapshot(snapshot: GooglePlayDeviceSnapshot) { snapshot.toDeviceProfile() }

internal fun GooglePlayDeviceSnapshot.toDeviceProfile(): DeviceProfile {
    val values = Properties().apply { properties.forEach { (key, value) -> setProperty(key, value) } }
    return DeviceRegistry.parse("snapshot-v$schemaVersion", values)
}
