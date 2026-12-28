package com.flownote.learning.ui.llmsettings

import androidx.compose.runtime.Immutable
import com.flownote.learning.model.LLMFeatureFlags

/**
 * 在线大模型 / 联网搜索设置屏业务态快照：只放由 ViewModel 持有的业务数据与结果态。
 *
 * 草稿态（输入框文本、弹窗开关、展开项、脏字段标记）留在 Composable 层（[LlmSettingsDraftState]），不进这里；
 * 本屏没有高频瞬态（外层滚动位置由宿主面板持有），也不进这里。
 */
@Immutable
data class LlmSettingsUiState(
    /** 在线大模型总开关。 */
    val llmEnabled: Boolean = false,
    /** 功能开关（保存与展示的唯一数据源）。 */
    val features: LLMFeatureFlags = LLMFeatureFlags(),
    /** 按功能键展开的开关值：由 ViewModel 依据 [features] 生成，界面不再调用用例。 */
    val featureValues: Map<String, Boolean> = emptyMap(),
    /** 联网搜索总开关。 */
    val searchEnabled: Boolean = true,
    /** 是否启用自定义检索端点。 */
    val searchCustomEnabled: Boolean = false,
    /** 在线大模型连通性测试进行中。 */
    val testing: Boolean = false,
    /** 在线大模型连通性测试结果文案（为空表示不展示）。 */
    val resultText: String = "",
    /** 在线大模型连通性测试是否成功（决定结果文案配色）。 */
    val resultOk: Boolean = false,
    /** 联网搜索连通性测试进行中。 */
    val searchTesting: Boolean = false,
    /** 联网搜索连通性测试结果文案（为空表示不展示）。 */
    val searchResultText: String = "",
    /** 联网搜索连通性测试是否成功（决定结果文案配色）。 */
    val searchResultOk: Boolean = false,
    /** 在线大模型密钥是否已加密保存。 */
    val apiKeySaved: Boolean = false,
    /** 检索端点密钥是否已加密保存。 */
    val searchKeySaved: Boolean = false,
    /** 本机是否具备可用的安全存储。 */
    val secureAvailable: Boolean = false,
    /** 已完成配置加载（加载完成前不触发自动保存）。 */
    val loaded: Boolean = false,
    /** 默认必应 RSS 检索地址（只读展示）。 */
    val defaultRssUrl: String = ""
)

/**
 * 设置屏一次性事件：由 ViewModel 发出、界面单次消费，不塞进 [LlmSettingsUiState]。
 *
 * 草稿态归 Composable 所有，因此异步结果对输入框的回写（加载、清除、trim 归一化）也走这里。
 */
sealed interface LlmSettingsEvent {

    /** 弹出提示。 */
    data class Toast(val message: String) : LlmSettingsEvent

    /** 开始新一轮配置加载：界面清空脏字段标记（对应原实现在数据版本变化时 dirtyFields.clear()）。 */
    data object LoadStarted : LlmSettingsEvent

    /** 配置加载完成：界面按脏字段保护把已保存值写回输入框。 */
    data class ConfigLoaded(
        val baseUrl: String,
        val apiKey: String,
        val model: String,
        val searchEndpoint: String,
        val searchKey: String
    ) : LlmSettingsEvent

    /** 弹出「服务地址必须为 https」提示弹窗。 */
    data object ShowHttpsDialog : LlmSettingsEvent

    /** 清除在线大模型配置成功：输入框回写默认值（密钥清空）。 */
    data class LlmDraftReplaced(
        val baseUrl: String,
        val apiKey: String,
        val model: String
    ) : LlmSettingsEvent

    /** 联网搜索配置落盘成功 / 被清除：输入框回写（保存时为 trim 后的值）。 */
    data class SearchDraftReplaced(
        val searchEndpoint: String,
        val searchKey: String
    ) : LlmSettingsEvent
}
