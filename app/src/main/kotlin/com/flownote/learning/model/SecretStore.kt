package com.flownote.learning.model

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

const val SECRET_ALIAS_LLM_KEY: String = "flownote_llm_api_key"
const val SECRET_ALIAS_SEARCH_KEY: String = "flownote_search_api_key"

data class SecretRead(val known: Boolean, val value: String)

/**
 * 敏感凭据（API Key 等）安全存储：使用 Android Keystore AES/GCM 加密后存入本机 SharedPreferences，
 * 不落明文；对应 HarmonyOS 的 Asset Store 语义（写操作串行、替换失败尽量回滚）。
 */
object SecretStore {
    private const val PREFS_NAME = "flownote_secrets"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val MASTER_ALIAS = "flownote_master_key"

    @Volatile
    private var prefs: SharedPreferences? = null
    private val memory = ConcurrentHashMap<String, String>()
    private val writeMutex = Mutex()

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun masterKey(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            val existing = ks.getKey(MASTER_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                MASTER_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generator.init(spec)
            generator.generateKey()
        } catch (e: Exception) {
            null
        }
    }

    private fun encrypt(plain: String): String? {
        return try {
            val key = masterKey() ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "$ivB64:$dataB64"
        } catch (e: Exception) {
            null
        }
    }

    private fun decrypt(stored: String): String? {
        return try {
            val parts = stored.split(":")
            if (parts.size != 2) return null
            val key = masterKey() ?: return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val data = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    private fun isMemoryMode(): Boolean = prefs == null

    /** 本机是否具备可用的 Android Keystore 安全存储（用于设置页展示密钥保护状态）。 */
    fun isSecureStorageAvailable(): Boolean {
        if (prefs == null) return false
        return try {
            val ks = KeyStore.getInstance(KEYSTORE)
            ks.load(null)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** 指定别名的密钥是否已加密保存且能够正常解密使用。 */
    suspend fun has(alias: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (isMemoryMode()) !memory[alias].isNullOrEmpty()
            else {
                val stored = prefs?.getString(alias, null)
                // 加密存储损坏或 Keystore 密钥丢失时返回 false，如实反映密钥不可用
                !stored.isNullOrEmpty() && decrypt(stored) != null
            }
        } catch (e: Exception) {
            false
        }
    }

    suspend fun readForRollback(alias: String): SecretRead = withContext(Dispatchers.IO) {
        try {
            if (isMemoryMode()) {
                SecretRead(true, memory[alias] ?: "")
            } else {
                val stored = prefs?.getString(alias, null)
                if (stored == null) SecretRead(true, "")
                else {
                    val value = decrypt(stored)
                    if (value == null) SecretRead(false, "") else SecretRead(true, value)
                }
            }
        } catch (e: Exception) {
            SecretRead(false, "")
        }
    }

    private suspend fun doRemove(alias: String): Boolean {
        return try {
            if (isMemoryMode()) {
                memory.remove(alias)
                true
            } else {
                prefs?.edit()?.remove(alias)?.commit() ?: false
            }
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun doPut(alias: String, secret: String): Boolean {
        if (secret.isEmpty()) return doRemove(alias)
        return try {
            if (isMemoryMode()) {
                memory[alias] = secret
                true
            } else {
                val encrypted = encrypt(secret) ?: return false
                prefs?.edit()?.putString(alias, encrypted)?.commit() ?: false
            }
        } catch (e: Exception) {
            false
        }
    }

    suspend fun put(alias: String, secret: String): Boolean = withContext(Dispatchers.IO) {
        var ok = false
        writeMutex.withLock { ok = doPut(alias, secret) }
        ok
    }

    suspend fun get(alias: String): String = withContext(Dispatchers.IO) {
        try {
            if (isMemoryMode()) {
                memory[alias] ?: ""
            } else {
                val stored = prefs?.getString(alias, null) ?: return@withContext ""
                decrypt(stored) ?: ""
            }
        } catch (e: Exception) {
            ""
        }
    }

    suspend fun remove(alias: String): Boolean = withContext(Dispatchers.IO) {
        var ok = false
        writeMutex.withLock { ok = doRemove(alias) }
        ok
    }

    /** 清空全部密钥（含存储文件本身），返回是否全部落盘成功。 */
    suspend fun clearAll(): Boolean = withContext(Dispatchers.IO) {
        var ok = false
        writeMutex.withLock {
            try {
                if (isMemoryMode()) {
                    memory.clear()
                    ok = true
                } else {
                    val p = prefs
                    if (p == null) {
                        ok = true
                    } else {
                        memory.clear()
                        ok = p.edit().clear().commit()
                    }
                }
            } catch (e: Exception) {
                ok = false
            }
        }
        ok
    }
}
