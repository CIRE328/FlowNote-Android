package com.flownote.learning.ui.settings

import android.content.Context

/**
 * 设置面板用户意图：界面只发出 Action，业务协程与用例调用全部由 ViewModel 启动。
 */
sealed interface SettingsAction {

    /**
     * 界面进入组合：重建业务态快照订阅。
     *
     * @param instanceId 界面实例编号：宿主面板切换 / 动画窗口内新旧实例并存时，
     *                    用它区分「谁才是当前实例」，过期实例的 [Leave] 不会停掉新实例刚建立的订阅。
     */
    data class Enter(val instanceId: Long) : SettingsAction

    /** 界面离开组合：停止订阅；只有当前实例的离开才会真正生效。 */
    data class Leave(val instanceId: Long) : SettingsAction

    /** 切换主题模式（先改内存态再落盘，失败回滚并提示）。 */
    data class ChooseTheme(val mode: String) : SettingsAction

    /** 切换界面语言（与当前语言相同时不动作）。 */
    data class ChooseLanguage(val value: String) : SettingsAction

    /** 切换触感反馈总开关（与当前值相同时不动作）。 */
    data class ChooseHaptic(val enabled: Boolean) : SettingsAction

    /** 切换取色方式（落盘失败时提示）。 */
    data class ChooseColorMode(val mode: String) : SettingsAction

    /** 选择种子色（预设色块与取色器确认共用；落盘失败时提示）。 */
    data class ChooseSeedColor(val color: Int) : SettingsAction

    /**
     * 清除所有本地信息（弹窗确认后发出）。
     *
     * @param context 界面侧的 Context 原文透传：清库与重启都用它，不替换成 Application Context。
     */
    data class ClearAllInformation(val context: Context) : SettingsAction

    /**
     * 只删除学习过程数据（弹窗确认后发出）。
     *
     * @param context 界面侧的 Context 原文透传，不替换成 Application Context。
     */
    data class ClearLearningData(val context: Context) : SettingsAction
}
