package com.flownote.learning.ui.settings

import androidx.compose.runtime.Immutable
import com.flownote.learning.model.LanguageOption

/**
 * 设置面板业务态快照：只放由 ViewModel 持有的业务数据与只读常量。
 *
 * 草稿态（两个清库确认弹窗开关、取色器开关）留在 Composable 层（[SettingsDraftState]），不进这里；
 * 高频瞬态（外层滚动位置由宿主面板持有）也保持原位，不进这里。
 *
 * 主题 / 取色方式的取值常量与预设色板由 ViewModel 从用例层读出后放进快照，
 * 界面不再直接访问 `AppContainer.settingsUseCases`（与 LlmSettingsUiState.defaultRssUrl 同一做法）。
 */
@Immutable
data class SettingsUiState(
    /** 当前界面语言偏好：空串 = 跟随设备语言；否则为 BCP-47 tag。 */
    val language: String = "",
    /** 语言下拉目录（设备可用语言，按当前界面语言显示名称并排序；不含「跟随设备语言」项）。 */
    val languages: List<LanguageOption> = emptyList(),
    /** 当前生效语言翻译是否不完善（复用语区块既有说明文字位提示）。 */
    val languageIncomplete: Boolean = false,
    /** 当前主题模式（system / light / dark）。 */
    val themeMode: String = "",
    /** 当前取色方式（monet / custom）。 */
    val colorMode: String = "",
    /** 当前种子色（ARGB）。 */
    val seedColor: Int = 0,
    /** 触感反馈总开关。 */
    val hapticEnabled: Boolean = true,
    /** 会话数（使用统计）。 */
    val sessionCount: Int = 0,
    /** 笔记总数（使用统计）。 */
    val noteCount: Int = 0,
    /** 有修订历史的笔记数（使用统计）。 */
    val correctedCount: Int = 0,
    /** 疑问总数（使用统计）。 */
    val doubtCount: Int = 0,
    /** 主题模式取值：跟随系统。 */
    val themeSystem: String = "",
    /** 主题模式取值：浅色。 */
    val themeLight: String = "",
    /** 主题模式取值：深色。 */
    val themeDark: String = "",
    /** 取色方式取值：莫奈取色。 */
    val colorModeMonet: String = "",
    /** 取色方式取值：自定义颜色。 */
    val colorModeCustom: String = "",
    /** 自定义取色预设色板（首个同时作为默认种子色）。 */
    val presetColors: List<Int> = emptyList()
)

/**
 * 设置面板一次性事件：由 ViewModel 发出、界面单次消费，不塞进 [SettingsUiState]。
 *
 * 投递策略：不做「离开界面即丢弃」的期次判断——事件写入 [kotlinx.coroutines.channels.Channel]（BUFFERED）后
 * 一直保留到被消费；面板已关闭时产生的结果（例如清库失败提示）在下次进入设置面板时补投，不会静默丢失。
 */
sealed interface SettingsEvent {

    /** 弹出提示。 */
    data class Toast(val message: String) : SettingsEvent
}
