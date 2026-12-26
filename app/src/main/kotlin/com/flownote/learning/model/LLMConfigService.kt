package com.flownote.learning.model

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class LLMFeatureFlags(
    val captureTranslate: Boolean = true,
    val audioTranscribe: Boolean = true,
    val doubtDiscovery: Boolean = true,
    val materialOrganize: Boolean = true,
    val goalPlan: Boolean = true,
    val profileQA: Boolean = true,
    val noteOptimize: Boolean = true
) {
    /** 按功能键返回切换后的新实例；未知键原样返回。 */
    fun withFeature(key: String, value: Boolean): LLMFeatureFlags = when (key) {
        LLM_FEATURE_CAPTURE_TRANSLATE -> copy(captureTranslate = value)
        LLM_FEATURE_AUDIO_TRANSCRIBE -> copy(audioTranscribe = value)
        LLM_FEATURE_DOUBT_DISCOVERY -> copy(doubtDiscovery = value)
        LLM_FEATURE_MATERIAL_ORGANIZE -> copy(materialOrganize = value)
        LLM_FEATURE_GOAL_PLAN -> copy(goalPlan = value)
        LLM_FEATURE_PROFILE_QA -> copy(profileQA = value)
        LLM_FEATURE_NOTE_OPTIMIZE -> copy(noteOptimize = value)
        else -> this
    }
}

data class LLMConfig(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val temperature: Double = 0.3,
    val maxTokens: Int = 1024,
    val features: LLMFeatureFlags = LLMFeatureFlags()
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
        val json = SettingsStore.getString(KEY_LLM_CONFIG, "")
        val secureKey = SecretStore.get(SECRET_ALIAS_LLM_KEY).trim()
        val fallback = defaultConfig().copy(apiKey = secureKey)
        if (json.isEmpty()) return fallback
        return try {
            val raw = parseJsonObject(json) ?: return fallback
            val base = defaultConfig()
            LLMConfig(
                enabled = raw.boolean("enabled", false),
                baseUrl = (raw.string("baseUrl", base.baseUrl)).trim(),
                apiKey = secureKey,
                model = (raw.string("model", base.model)).trim(),
                temperature = raw.double("temperature", base.temperature),
                maxTokens = raw.int("maxTokens", base.maxTokens),
                features = parseFeatures(raw.obj("features"))
            )
        } catch (e: Exception) {
            fallback
        }
    }

    private fun parseFeatures(raw: JsonObject?): LLMFeatureFlags {
        if (raw == null) return defaultFeatures()
        return LLMFeatureFlags(
            captureTranslate = raw.boolean("captureTranslate", true),
            audioTranscribe = raw.boolean("audioTranscribe", true),
            doubtDiscovery = raw.boolean("doubtDiscovery", true),
            materialOrganize = raw.boolean("materialOrganize", true),
            goalPlan = raw.boolean("goalPlan", true),
            profileQA = raw.boolean("profileQA", true),
            noteOptimize = raw.boolean("noteOptimize", true)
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
        val safe = buildJsonObject {
            put("enabled", config.enabled)
            put("baseUrl", config.baseUrl)
            put("apiKey", "")
            put("model", config.model)
            put("temperature", config.temperature)
            put("maxTokens", config.maxTokens)
            val f = config.features
            put("features", buildJsonObject {
                put("captureTranslate", f.captureTranslate)
                put("audioTranscribe", f.audioTranscribe)
                put("doubtDiscovery", f.doubtDiscovery)
                put("materialOrganize", f.materialOrganize)
                put("goalPlan", f.goalPlan)
                put("profileQA", f.profileQA)
                put("noteOptimize", f.noteOptimize)
            })
        }
        val saved = SettingsStore.putString(KEY_LLM_CONFIG, safe.toString())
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
            val prevJson = SettingsStore.getString(KEY_LLM_CONFIG, "")
            val saved = SettingsStore.putString(KEY_LLM_CONFIG, "")
            if (!saved) return@withLock
            if (!SecretStore.remove(SECRET_ALIAS_LLM_KEY)) {
                // 密钥删除失败时恢复原配置，避免“配置已清但密钥残留/复活”。
                SettingsStore.putString(KEY_LLM_CONFIG, prevJson)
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
