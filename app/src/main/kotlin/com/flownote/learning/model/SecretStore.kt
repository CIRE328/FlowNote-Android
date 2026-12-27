package com.flownote.learning.model

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplate
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.PredefinedAeadParameters
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

const val SECRET_ALIAS_LLM_KEY: String = "flownote_llm_api_key"
const val SECRET_ALIAS_SEARCH_KEY: String = "flownote_search_api_key"

data class SecretRead(val known: Boolean, val value: String)

/**
 * 敏感凭据（API Key 等）安全存储：
 * 主密钥托管在 Android Keystore，密钥集与密文由 Google Tink 管理（AEAD AES256-GCM），
 * 密文落在 Preferences DataStore，不落明文。
 */
object SecretStore {
    private const val KEYSET_PREFS = "flownote_tink_keyset"
    private const val KEYSET_NAME = "flownote_master_keyset"
    private const val MASTER_KEY_URI = "android-keystore://flownote_master_key"
    private const val DATASTORE_NAME = "flownote_secrets"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()

    @Volatile
    private var aead: Aead? = null

    @Volatile
    private var store: DataStore<Preferences>? = null

    /** Keystore + Tink 密钥集的后台初始化任务；未调用 [init]（如单元测试）时为 null。 */
    @Volatile
    private var initJob: Job? = null

    fun init(context: Context) {
        val app = context.applicationContext
        store = PreferenceDataStoreFactory.create(scope = scope) {
            app.preferencesDataStoreFile(DATASTORE_NAME)
        }
        // 密钥集构建涉及 Keystore IPC 与 SharedPreferences 读盘，放到后台线程，避免拖慢冷启动。
        initJob = scope.launch {
            aead = try {
                val handle: KeysetHandle = AndroidKeysetManager.Builder()
                    .withSharedPref(app, KEYSET_PREFS, KEYSET_NAME)
                    .withKeyTemplate(KeyTemplate.createFrom(PredefinedAeadParameters.AES256_GCM))
                    .withMasterKeyUri(MASTER_KEY_URI)
                    .build()
                    .keysetHandle
                handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
            } catch (e: Exception) {
                FlowLog.e("SecretStore", "初始化 Keystore 密钥集失败，安全存储不可用", e)
                null
            }
        }
    }

    private suspend fun aeadOrNull(): Aead? {
        initJob?.join()
        return aead
    }

    /** 本机是否具备可用的 Keystore + Tink 安全存储（用于设置页展示密钥保护状态）。 */
    suspend fun isSecureStorageAvailable(): Boolean = aeadOrNull() != null

    private fun encrypt(a: Aead, alias: String, plain: String): String? {
        return try {
            val cipher = a.encrypt(plain.toByteArray(Charsets.UTF_8), alias.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(cipher, Base64.NO_WRAP)
        } catch (e: Exception) {
            null
        }
    }

    private fun decrypt(a: Aead, alias: String, stored: String): String? {
        return try {
            val cipher = Base64.decode(stored, Base64.NO_WRAP)
            String(a.decrypt(cipher, alias.toByteArray(Charsets.UTF_8)), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun readStored(alias: String): String? {
        val ds = store ?: return null
        return try {
            ds.data.first()[stringPreferencesKey(alias)]
        } catch (e: Exception) {
            null
        }
    }

    /** 指定别名的密钥是否已加密保存且能够正常解密使用。 */
    suspend fun has(alias: String): Boolean {
        val stored = readStored(alias) ?: return false
        if (stored.isEmpty()) return false
        val a = aeadOrNull() ?: return false
        // 密文损坏或 Keystore 密钥丢失时返回 false，如实反映密钥不可用
        return decrypt(a, alias, stored) != null
    }

    suspend fun readForRollback(alias: String): SecretRead {
        val stored = readStored(alias) ?: return SecretRead(true, "")
        if (stored.isEmpty()) return SecretRead(true, "")
        val a = aeadOrNull() ?: return SecretRead(false, "")
        val value = decrypt(a, alias, stored) ?: return SecretRead(false, "")
        return SecretRead(true, value)
    }

    suspend fun put(alias: String, secret: String): Boolean {
        if (secret.isEmpty()) return remove(alias)
        val ds = store ?: return false
        val a = aeadOrNull() ?: return false
        val encrypted = encrypt(a, alias, secret) ?: return false
        return writeMutex.withLock {
            try {
                ds.edit { it[stringPreferencesKey(alias)] = encrypted }
                true
            } catch (e: Exception) {
                false
            }
        }
    }

    suspend fun get(alias: String): String {
        val stored = readStored(alias) ?: return ""
        if (stored.isEmpty()) return ""
        val a = aeadOrNull() ?: return ""
        return decrypt(a, alias, stored) ?: ""
    }

    suspend fun remove(alias: String): Boolean {
        val ds = store ?: return false
        return writeMutex.withLock {
            try {
                ds.edit { it.remove(stringPreferencesKey(alias)) }
                true
            } catch (e: Exception) {
                false
            }
        }
    }

    /** 清空全部密钥，返回是否落盘成功。 */
    suspend fun clearAll(): Boolean {
        val ds = store ?: return false
        return writeMutex.withLock {
            try {
                ds.edit { it.clear() }
                true
            } catch (e: Exception) {
                false
            }
        }
    }
}
