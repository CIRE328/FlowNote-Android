package com.flownote.learning.model

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

data class LLMFeatureFlags(
    var captureTranslate: Boolean = true,
    var audioTranscribe: Boolean = true,
    var doubtDiscovery: Boolean = true,
    var materialOrganize: Boolean = true,
    var goalPlan: Boolean = true,
    var profileQA: Boolean = true,
    var noteOptimize: Boolean = true
) {
    fun copyFlags(): LLMFeatureFlags = LLMFeatureFlags(
        captureTranslate, audioTranscribe, doubtDiscovery, materialOrganize, goalPlan, profileQA, noteOptimize
    )
}

data class LLMConfig(
    var enabled: Boolean = false,
    var baseUrl: String = "",
    var apiKey: String = "",
    var model: String = "",
    var temperature: Double = 0.3,
    var maxTokens: Int = 1024,
    var features: LLMFeatureFlags = LLMFeatureFlags()
)

const val LLM_FEATURE_CAPTURE_TRANSLATE = "captureTranslate"
const val LLM_FEATURE_AUDIO_TRANSCRIBE = "audioTranscribe"
const val LLM_FEATURE_DOUBT_DISCOVERY = "doubtDiscovery"
const val LLM_FEATURE_MATERIAL_ORGANIZE = "materialOrganize"
const val LLM_FEATURE_GOAL_PLAN = "goalPlan"
const val LLM_FEATURE_PROFILE_QA = "profileQA"
const val LLM_FEATURE_NOTE_OPTIMIZE = "noteOptimize"

object LLMConfigService {
    private const val KEY_LLM_CONFIG = "llm_config_json"
    private val writeMutex = Mutex()

    fun defaultFeatures(): LLMFeatureFlags = LLMFeatureFlags()

    fun defaultConfig(): LLMConfig = LLMConfig(features = defaultFeatures())

    suspend fun load(): LLMConfig {
        val json = StorageService.getString(KEY_LLM_CONFIG, "")
        val secureKey = SecretStore.get(SECRET_ALIAS_LLM_KEY).trim()
        if (json.isEmpty()) {
            val empty = defaultConfig()
            empty.apiKey = secureKey
            return empty
        }
        return try {
            val raw = JSONObject(json)
            val base = defaultConfig()
            // 安全迁移：旧版本若把明文 apiKey 写进了 JSON，这里迁移到 Keystore 加密存储并清掉明文。
            // 清理写盘失败时保留明文，下次 load() 会再次尝试，而不是因为 effectiveKey 已存在就永久跳过。
            var effectiveKey = secureKey
            val legacyKey = raw.optString("apiKey", "").trim()
            if (legacyKey.isNotEmpty()) {
                if (effectiveKey.isEmpty() && SecretStore.put(SECRET_ALIAS_LLM_KEY, legacyKey)) {
                    effectiveKey = legacyKey
                }
                if (effectiveKey.isNotEmpty()) {
                    raw.put("apiKey", "")
                    StorageService.putStringChecked(KEY_LLM_CONFIG, raw.toString())
                }
            }
            LLMConfig(
                enabled = raw.optBoolean("enabled", false),
                baseUrl = (raw.optString("baseUrl", base.baseUrl)).trim(),
                apiKey = effectiveKey,
                model = (raw.optString("model", base.model)).trim(),
                temperature = raw.optDouble("temperature", base.temperature).let { if (it.isNaN()) base.temperature else it },
                maxTokens = raw.optInt("maxTokens", base.maxTokens),
                features = parseFeatures(raw.optJSONObject("features"))
            )
        } catch (e: Exception) {
            val fallback = defaultConfig()
            fallback.apiKey = secureKey
            fallback
        }
    }

    private fun parseFeatures(raw: JSONObject?): LLMFeatureFlags {
        if (raw == null) return defaultFeatures()
        return LLMFeatureFlags(
            captureTranslate = raw.optBoolean("captureTranslate", true),
            audioTranscribe = raw.optBoolean("audioTranscribe", true),
            doubtDiscovery = raw.optBoolean("doubtDiscovery", true),
            materialOrganize = raw.optBoolean("materialOrganize", true),
            goalPlan = raw.optBoolean("goalPlan", true),
            profileQA = raw.optBoolean("profileQA", true),
            noteOptimize = raw.optBoolean("noteOptimize", true)
        )
    }

    suspend fun save(config: LLMConfig): Boolean {
        var ok = false
        writeMutex.withLock { ok = doSave(config) }
        return ok
    }

    private suspend fun doSave(config: LLMConfig): Boolean {
        val key = config.apiKey.trim()
        val previousKey = SecretStore.readForRollback(SECRET_ALIAS_LLM_KEY)
        val keyOk = SecretStore.put(SECRET_ALIAS_LLM_KEY, key)
        if (!keyOk) return false
        val safe = JSONObject()
        safe.put("enabled", config.enabled)
        safe.put("baseUrl", config.baseUrl)
        safe.put("apiKey", "")
        safe.put("model", config.model)
        safe.put("temperature", config.temperature)
        safe.put("maxTokens", config.maxTokens)
        val f = config.features
        val fo = JSONObject()
        fo.put("captureTranslate", f.captureTranslate)
        fo.put("audioTranscribe", f.audioTranscribe)
        fo.put("doubtDiscovery", f.doubtDiscovery)
        fo.put("materialOrganize", f.materialOrganize)
        fo.put("goalPlan", f.goalPlan)
        fo.put("profileQA", f.profileQA)
        fo.put("noteOptimize", f.noteOptimize)
        safe.put("features", fo)
        val saved = StorageService.putStringChecked(KEY_LLM_CONFIG, safe.toString())
        if (!saved) {
            if (previousKey.known) SecretStore.put(SECRET_ALIAS_LLM_KEY, previousKey.value)
            return false
        }
        CloudLLMService.clearAudioCapabilityCache()
        return true
    }

    suspend fun clear(): Boolean {
        var ok = false
        writeMutex.withLock {
            val prevJson = StorageService.getString(KEY_LLM_CONFIG, "")
            val saved = StorageService.putStringChecked(KEY_LLM_CONFIG, "")
            if (!saved) return@withLock
            if (!SecretStore.remove(SECRET_ALIAS_LLM_KEY)) {
                // 密钥删除失败时恢复原配置，避免“配置已清但密钥残留/复活”。
                StorageService.putStringChecked(KEY_LLM_CONFIG, prevJson)
                return@withLock
            }
            CloudLLMService.clearAudioCapabilityCache()
            ok = true
        }
        return ok
    }

    fun isHttpsBaseUrl(baseUrl: String): Boolean {
        val trimmed = baseUrl.trim()
        if (!trimmed.lowercase().startsWith("https://")) return false
        return try {
            val uri = java.net.URI(trimmed)
            uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty()
        } catch (e: Exception) {
            false
        }
    }

    fun ready(config: LLMConfig): Boolean {
        return config.enabled && config.baseUrl.isNotEmpty() &&
            isHttpsBaseUrl(config.baseUrl) && config.apiKey.isNotEmpty() && config.model.isNotEmpty()
    }

    fun featureValue(features: LLMFeatureFlags, key: String): Boolean = when (key) {
        LLM_FEATURE_CAPTURE_TRANSLATE -> features.captureTranslate
        LLM_FEATURE_AUDIO_TRANSCRIBE -> features.audioTranscribe
        LLM_FEATURE_DOUBT_DISCOVERY -> features.doubtDiscovery
        LLM_FEATURE_MATERIAL_ORGANIZE -> features.materialOrganize
        LLM_FEATURE_GOAL_PLAN -> features.goalPlan
        LLM_FEATURE_PROFILE_QA -> features.profileQA
        LLM_FEATURE_NOTE_OPTIMIZE -> features.noteOptimize
        else -> false
    }

    fun isFeatureEnabled(config: LLMConfig, key: String): Boolean {
        if (!ready(config)) return false
        return featureValue(config.features, key)
    }
}
