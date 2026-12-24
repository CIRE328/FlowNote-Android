package com.flownote.learning.model

/**
 * Android 没有与 HarmonyOS distributedDataObject 等价的系统级跨设备对象同步；
 * 本工程改用 Android 原生分享（ACTION_SEND）与深度链接（flownote://relay?package=...）完成跨设备接力，
 * 本地接力包恢复（RelayService）保持完全一致。此对象保留接口以便页面统一处理降级状态。
 */
object DistributedSyncService {
    fun hasPermission(context: Any?): Boolean = false

    suspend fun ensurePermission(context: Any?): Boolean = false

    fun releasePublisher() {}

    suspend fun publish(context: Any?, payload: String): String = ""

    fun publishSync(context: Any?, payload: String): String = ""

    suspend fun subscribe(context: Any?, sessionId: String, onPayload: (String) -> Unit): Boolean = false

    fun unsubscribe(sessionId: String) {}

    fun resetAll() {}

    fun isActive(): Boolean = false
}
