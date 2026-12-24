package com.flownote.learning.model

/**
 * 触感反馈总开关持久化：
 * - 缺省/异常读取均返回 true，旧版本升级后保持原有震动行为；
 * - 保存走 StorageService.putStringChecked，如实返回是否真实落盘。
 */
object HapticService {
    suspend fun load(): Boolean {
        val saved = StorageService.getString(KEY_HAPTIC_ENABLED, "true")
        return saved != "false"
    }

    suspend fun save(enabled: Boolean): Boolean {
        return StorageService.putStringChecked(KEY_HAPTIC_ENABLED, if (enabled) "true" else "false")
    }
}
