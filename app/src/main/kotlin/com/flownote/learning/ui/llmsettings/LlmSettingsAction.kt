package com.flownote.learning.ui.llmsettings

/**
 * 表单文本快照：点击瞬间的输入框原文。
 *
 * 草稿态留在 Composable 层，ViewModel 需要文本时由界面随 Action 一并带上；
 * ViewModel 只做 trim / 校验 / 保存，不持有草稿。
 */
data class LlmSettingsForm(
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val searchEndpoint: String = "",
    val searchKey: String = ""
)

/**
 * 设置屏用户意图：界面只发出 Action，业务协程与用例调用全部由 ViewModel 启动。
 */
sealed interface LlmSettingsAction {

    /**
     * 界面进入组合：开始订阅数据版本变化并加载配置。
     *
     * @param instanceId 界面实例编号：宿主页面切换动画窗口内新旧实例并存时，
     *                    用它区分「谁才是当前实例」，过期实例的 [Leave] 不会停掉新实例刚建立的订阅。
     */
    data class Enter(val instanceId: Long) : LlmSettingsAction

    /** 界面离开组合：停止订阅，之后完成的异步结果不再写状态、不再回写草稿；只有当前实例的离开才会真正生效。 */
    data class Leave(val instanceId: Long) : LlmSettingsAction

    /** 切换在线大模型总开关（切换后立即自动保存）。 */
    data class SetLlmEnabled(val enabled: Boolean, val form: LlmSettingsForm) : LlmSettingsAction

    /** 切换单个功能开关（切换后立即自动保存）。 */
    data class SetFeature(val key: String, val value: Boolean, val form: LlmSettingsForm) : LlmSettingsAction

    /** 全部功能恢复为开启（随后立即自动保存）。 */
    data class RestoreAllFeatures(val form: LlmSettingsForm) : LlmSettingsAction

    /** 保存在线大模型配置。 */
    data class SaveConfig(val form: LlmSettingsForm) : LlmSettingsAction

    /** 在线大模型连通性测试。 */
    data class TestConnection(val form: LlmSettingsForm) : LlmSettingsAction

    /** 清除在线大模型配置与已保存的密钥。 */
    data object ClearConfig : LlmSettingsAction

    /** 保存联网搜索设置。 */
    data class SaveSearchConfig(val form: LlmSettingsForm) : LlmSettingsAction

    /** 切换联网搜索总开关（切换后立即自动保存，失败回滚）。 */
    data class SetSearchEnabled(val enabled: Boolean, val form: LlmSettingsForm) : LlmSettingsAction

    /** 切换「使用自定义检索端点」（切换后立即自动保存，失败回滚）。 */
    data class SetSearchCustomEnabled(val enabled: Boolean, val form: LlmSettingsForm) : LlmSettingsAction

    /** 联网搜索连通性测试。 */
    data class TestSearchConnection(val form: LlmSettingsForm) : LlmSettingsAction

    /** 清除自定义检索端点与密钥。 */
    data object ClearSearchConfig : LlmSettingsAction
}
