package com.flownote.learning

import com.flownote.learning.model.SettingsBackend
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** 内存后端：语义与 DataStore 一致（写入成功、读取最新值）。 */
class InMemorySettingsBackend : SettingsBackend {
    private val values = ConcurrentHashMap<String, String>()

    override suspend fun get(key: String): String? = values[key]

    override suspend fun put(key: String, value: String): Boolean {
        values[key] = value
        return true
    }

    override suspend fun clear(): Boolean {
        values.clear()
        return true
    }
}

/** 存储不可用：读写都失败，用于验证上层回落默认值并如实上报写入失败。 */
class UnavailableSettingsBackend : SettingsBackend {
    override suspend fun get(key: String): String? = throw IOException("storage unavailable")

    override suspend fun put(key: String, value: String): Boolean = throw IOException("storage unavailable")

    override suspend fun clear(): Boolean = throw IOException("storage unavailable")
}
