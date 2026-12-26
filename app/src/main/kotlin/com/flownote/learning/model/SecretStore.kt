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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.KeyStore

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
    private const val LEGACY_PREFS = "flownote_secrets"
    private const val LEGACY_KEYSTORE_ALIAS = "flownote_master_key"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()

    @Volatile
    private var aead: Aead? = null

    @Volatile
    private var store: DataStore<Preferences>? = null

    fun init(context: Context) {
        val app = context.applicationContext
        purgeLegacy(app)
        store = PreferenceDataStoreFactory.create(scope = scope) {
            app.preferencesDataStoreFile(DATASTORE_NAME)
        }
        aead = try {
            val handle: KeysetHandle = AndroidKeysetManager.Builder()
                .withSharedPref(app, KEYSET_PREFS, KEYSET_NAME)
                .withKeyTemplate(KeyTemplate.createFrom(PredefinedAeadParameters.AES256_GCM))
                .withMasterKeyUri(MASTER_KEY_URI)
                .build()
                .keysetHandle
            handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        } catch (e: Exception) {
            null
        }
    }

    /** 旧版手写 Keystore 加密数据不再使用：删除遗留密文与主密钥，避免明文以外的残留继续留在设备上。 */
    private fun purgeLegacy(context: Context) {
        try {
            val prefs = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            if (prefs.all.isNotEmpty()) context.deleteSharedPreferences(LEGACY_PREFS)
        } catch (e: Exception) {
        }
        try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (ks.containsAlias(LEGACY_KEYSTORE_ALIAS)) ks.deleteEntry(LEGACY_KEYSTORE_ALIAS)
        } catch (e: Exception) {
        }
    }

    /** 本机是否具备可用的 Keystore + Tink 安全存储（用于设置页展示密钥保护状态）。 */
    fun isSecureStorageAvailable(): Boolean = aead != null

    private fun encrypt(alias: String, plain: String): String? {
        val a = aead ?: return null
        return try {
            val cipher = a.encrypt(plain.toByteArray(Charsets.UTF_8), alias.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(cipher, Base64.NO_WRAP)
        } catch (e: Exception) {
            null
        }
    }

    private fun decrypt(alias: String, stored: String): String? {
        val a = aead ?: return null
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
        // 密文损坏或 Keystore 密钥丢失时返回 false，如实反映密钥不可用
        return decrypt(alias, stored) != null
    }

    suspend fun readForRollback(alias: String): SecretRead {
        val stored = readStored(alias) ?: return SecretRead(true, "")
        if (stored.isEmpty()) return SecretRead(true, "")
        val value = decrypt(alias, stored) ?: return SecretRead(false, "")
        return SecretRead(true, value)
    }

    suspend fun put(alias: String, secret: String): Boolean {
        if (secret.isEmpty()) return remove(alias)
        val ds = store ?: return false
        val encrypted = encrypt(alias, secret) ?: return false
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
        return decrypt(alias, stored) ?: ""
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
