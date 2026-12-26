package com.flownote.learning.model

/**
 * 触感反馈总开关持久化：
 * - 缺省/异常读取均返回 true（默认开启触感反馈）；
 * - 保存走 SettingsStore（DataStore），如实返回是否真实落盘。
 */
object HapticService {
    suspend fun load(): Boolean {
        val saved = SettingsStore.getString(KEY_HAPTIC_ENABLED, "true")
        return saved != "false"
    }

    suspend fun save(enabled: Boolean): Boolean {
        return SettingsStore.putString(KEY_HAPTIC_ENABLED, if (enabled) "true" else "false")
    }
}
