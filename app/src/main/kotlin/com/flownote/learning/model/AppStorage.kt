package com.flownote.learning.model

import java.util.concurrent.ConcurrentHashMap

/** 对应 HarmonyOS 的 AppStorage：跨模块共享的轻量 KV 容器（非 Compose 状态，UI 层由 AppState 镜像）。 */
object AppStorage {
    private val data = ConcurrentHashMap<String, Any?>()

    @Suppress("UNCHECKED_CAST")
    fun <T> get(key: String): T? = data[key] as? T

    fun has(key: String): Boolean = data.containsKey(key)

    fun setOrCreate(key: String, value: Any?) {
        if (value == null) data.remove(key) else data[key] = value
    }

    fun clear() = data.clear()
}
