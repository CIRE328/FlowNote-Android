package com.flownote.learning.domain

import android.content.Context
import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.ColorSchemeService
import com.flownote.learning.model.DataResetService
import com.flownote.learning.model.HapticService
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.LLMFeatureFlags
import com.flownote.learning.model.LLMResult
import com.flownote.learning.model.SECRET_ALIAS_LLM_KEY
import com.flownote.learning.model.SECRET_ALIAS_SEARCH_KEY
import com.flownote.learning.model.SecretStore
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.ThemeModeService
import com.flownote.learning.model.WebSearchService
import com.flownote.learning.model.WebSearchTestResult

/**
 * 设置用例：把「在线大模型配置 / 联网搜索 / 密钥状态 / 主题 / 取色 / 触感 / 语言 / 清库」
 * 这些设置域的 Store / Service 调用从界面层收拢到一处。
 *
 * 过渡态：本类内部仍直接委托各 Store / Service object（薄封装），只搬位置不改行为——
 * 参数、返回值、suspend 属性、异常与日志语义、调用顺序均与原调用点一致；
 * 事务边界与回滚仍由各 Service 自己负责，这里不追加重试、不吞异常。
 *
 * 绑定到进程内唯一的 [SessionEditor]（[SessionRepository]），与其它用例共享同一份会话状态。
 */
class SettingsUseCases(private val editor: SessionEditor) {

    // ---------------------------------------------------------------- 在线大模型配置

    /** 读取已保存的在线大模型配置（密钥从安全存储读取）。 */
    suspend fun loadLlmConfig(): LLMConfig = LLMConfigService.load()

    /** 默认配置（用于补齐 temperature / maxTokens / 默认功能开关）。 */
    fun defaultLlmConfig(): LLMConfig = LLMConfigService.defaultConfig()

    /** 默认功能开关（全部开启）。 */
    fun defaultLlmFeatures(): LLMFeatureFlags = LLMConfigService.defaultFeatures()

    /** 保存在线大模型配置（密钥写安全存储，失败由 Service 内部回滚）。 */
    suspend fun saveLlmConfig(config: LLMConfig): Boolean = LLMConfigService.save(config)

    /** 清除在线大模型配置与已保存的密钥。 */
    suspend fun clearLlmConfig(): Boolean = LLMConfigService.clear()

    /** 服务地址是否满足 https 约束。 */
    fun isHttpsBaseUrl(baseUrl: String): Boolean = LLMConfigService.isHttpsBaseUrl(baseUrl)

    /** 配置是否可用（已开启 + https 地址 + 密钥 + 模型名齐全）。 */
    fun isLlmConfigReady(config: LLMConfig): Boolean = LLMConfigService.ready(config)

    /** 按功能键读取开关值（未知键返回 false）。 */
    fun featureValue(features: LLMFeatureFlags, key: String): Boolean = LLMConfigService.featureValue(features, key)

    /** 连通性测试（走云端大模型的一次最小请求）。 */
    suspend fun testLlmConnection(config: LLMConfig): LLMResult = CloudLLMService.testConnection(config)

    // ---------------------------------------------------------------- 联网搜索

    /** 默认必应 RSS 检索地址（设置页展示用）。 */
    val DEFAULT_RSS_URL: String get() = WebSearchService.DEFAULT_RSS_URL

    /** 联网搜索总开关。 */
    suspend fun webSearchEnabled(): Boolean = WebSearchService.enabled()

    /** 是否启用自定义检索端点。 */
    suspend fun webSearchCustomEnabled(): Boolean = WebSearchService.customEnabled()

    /** 已保存的自定义检索端点。 */
    suspend fun webSearchEndpoint(): String = WebSearchService.endpoint()

    /** 已保存的检索端点密钥。 */
    suspend fun webSearchApiKey(): String = WebSearchService.apiKey()

    /** 检索端点是否满足 https 约束。 */
    fun isHttpsSearchEndpoint(endpoint: String): Boolean = WebSearchService.isHttpsEndpoint(endpoint)

    /** 保存联网搜索开关与自定义端点配置（失败由 Service 内部回滚）。 */
    suspend fun saveWebSearchSettings(
        enabled: Boolean,
        customEnabled: Boolean,
        endpoint: String,
        apiKey: String
    ): Boolean = WebSearchService.saveSettings(enabled, customEnabled, endpoint, apiKey)

    /** 清除自定义检索端点与密钥。 */
    suspend fun clearWebSearchSettings(): Boolean = WebSearchService.clear()

    /** 联网搜索连通性测试。 */
    suspend fun testWebSearchConnection(
        customEnabled: Boolean,
        endpoint: String,
        apiKey: String
    ): WebSearchTestResult = WebSearchService.testConnection(customEnabled, endpoint, apiKey)

    // ---------------------------------------------------------------- 密钥状态

    /** 在线大模型密钥是否已加密保存且可正常解密。 */
    suspend fun hasLlmApiKey(): Boolean = SecretStore.has(SECRET_ALIAS_LLM_KEY)

    /** 检索端点密钥是否已加密保存且可正常解密。 */
    suspend fun hasSearchApiKey(): Boolean = SecretStore.has(SECRET_ALIAS_SEARCH_KEY)

    /** 本机是否具备可用的 Keystore + Tink 安全存储。 */
    suspend fun isSecureStorageAvailable(): Boolean = SecretStore.isSecureStorageAvailable()

    // ---------------------------------------------------------------- 主题模式

    val SYSTEM: String get() = ThemeModeService.SYSTEM
    val LIGHT: String get() = ThemeModeService.LIGHT
    val DARK: String get() = ThemeModeService.DARK

    /** 归一化主题模式（只保留 system / light / dark）。 */
    fun parseThemeMode(mode: String): String = ThemeModeService.parse(mode)

    /** 读取已保存的主题模式。 */
    suspend fun loadThemeMode(): String = ThemeModeService.load()

    /** 保存主题模式，如实返回是否落盘成功。 */
    suspend fun saveThemeMode(mode: String): Boolean = ThemeModeService.save(mode)

    // ---------------------------------------------------------------- 取色方式

    val MODE_MONET: String get() = ColorSchemeService.MODE_MONET
    val MODE_CUSTOM: String get() = ColorSchemeService.MODE_CUSTOM

    /** 自定义取色预设色板（首个同时作为默认种子色）。 */
    val PRESET_COLORS: List<Int> get() = ColorSchemeService.PRESET_COLORS

    /** 未选择时的默认种子色。 */
    val DEFAULT_SEED_COLOR: Int get() = ColorSchemeService.DEFAULT_SEED_COLOR

    /** 归一化取色方式（只保留 monet / custom）。 */
    fun normalizeColorMode(mode: String): String = ColorSchemeService.normalizeMode(mode)

    /** 读取已保存的取色方式。 */
    suspend fun loadColorMode(): String = ColorSchemeService.loadMode()

    /** 保存取色方式。 */
    suspend fun saveColorMode(mode: String): Boolean = ColorSchemeService.saveMode(mode)

    /** 读取已保存的种子色。 */
    suspend fun loadSeedColor(): Int = ColorSchemeService.loadSeed()

    /** 保存种子色。 */
    suspend fun saveSeedColor(color: Int): Boolean = ColorSchemeService.saveSeed(color)

    // ---------------------------------------------------------------- 触感 / 语言

    /** 读取触感反馈总开关（缺省为开启）。 */
    suspend fun loadHapticEnabled(): Boolean = HapticService.load()

    /** 保存触感反馈总开关。 */
    suspend fun saveHapticEnabled(enabled: Boolean): Boolean = HapticService.save(enabled)

    /** 切换应用内语言（更新进程内语言快照，界面文案在一次重组内原地切换）。 */
    fun applyLanguage(lang: String) = I18nService.apply(lang)

    // ---------------------------------------------------------------- 清库（唯一有数据破坏性的路径）

    /**
     * 清除所有本地信息（笔记、确认库、资料库、目标、复习、密钥与全部设置）。
     *
     * 直接透传 [DataResetService.clearAllInformation]：前置检查、Room 先清、密钥与设置后清、
     * 失败时的密钥恢复与媒体清理全部保持原实现，本用例不追加重试、不吞异常、不改参数。
     */
    suspend fun clearAllInformation(context: Context): Boolean = DataResetService.clearAllInformation(context)

    /**
     * 只删除学习过程数据（笔记、接力、复习进度），保留资料库、目标与计划、画像校准与云端配置。
     *
     * 直接透传 [DataResetService.clearLearningData]：快照读取失败即不执行任何清除，
     * 任一步失败整体回滚，媒体清理保留仍被资料库引用的文件；本用例不追加重试、不吞异常、不改参数。
     */
    suspend fun clearLearningData(context: Context): Boolean = DataResetService.clearLearningData(context)

    // ---------------------------------------------------------------- 通用设置键

    /** 读取一个设置键（缺省值由调用方给出）。 */
    suspend fun getSetting(key: String, default: String = ""): String = SettingsStore.getString(key, default)

    /** 写入一个设置键，返回是否落盘成功。 */
    suspend fun putSetting(key: String, value: String): Boolean = SettingsStore.putString(key, value)
}
