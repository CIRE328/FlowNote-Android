package com.flownote.learning.model

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first

const val KEY_RELAY_PACKAGE: String = "relay_package_json"
const val KEY_RELAY_LOG: String = "relay_log_json"
const val KEY_THEME_MODE: String = "theme_mode"
const val KEY_HAPTIC_ENABLED: String = "haptic_feedback_enabled"

/**
 * 键值后端：生产实现基于 Preferences DataStore（异步、单进程串行写入）。
 * 单元测试注入内存实现，避免依赖 Android 文件系统。
 */
internal interface SettingsBackend {
    suspend fun get(key: String): String?
    suspend fun put(key: String, value: String): Boolean
    suspend fun clear(): Boolean
}

/**
 * 应用设置与轻量键值存储：Preferences DataStore。
 * 读取失败回落默认值，写入失败如实返回 false，调用方据此提示用户。
 */
object SettingsStore {
    private const val DATASTORE_NAME = "flownote_settings"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var backend: SettingsBackend? = null

    fun init(context: Context) {
        val app = context.applicationContext
        backend = DataStoreBackend(
            PreferenceDataStoreFactory.create(scope = scope) {
                app.preferencesDataStoreFile(DATASTORE_NAME)
            }
        )
    }

    internal fun useBackend(backend: SettingsBackend) {
        this.backend = backend
    }

    internal fun clearBackend() {
        backend = null
    }

    suspend fun getString(key: String, default: String = ""): String {
        val store = backend ?: return default
        return try {
            store.get(key) ?: default
        } catch (e: Exception) {
            default
        }
    }

    suspend fun putString(key: String, value: String): Boolean {
        val store = backend ?: return false
        return try {
            store.put(key, value)
        } catch (e: Exception) {
            false
        }
    }

    suspend fun clearAll(): Boolean {
        val store = backend ?: return false
        return try {
            store.clear()
        } catch (e: Exception) {
            false
        }
    }

    private class DataStoreBackend(private val dataStore: DataStore<Preferences>) : SettingsBackend {
        override suspend fun get(key: String): String? = dataStore.data.first()[stringPreferencesKey(key)]

        override suspend fun put(key: String, value: String): Boolean {
            dataStore.edit { it[stringPreferencesKey(key)] = value }
            return true
        }

        override suspend fun clear(): Boolean {
            dataStore.edit { it.clear() }
            return true
        }
    }
}
