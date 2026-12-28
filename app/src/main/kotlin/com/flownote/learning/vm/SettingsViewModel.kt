package com.flownote.learning.vm

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LocaleCatalog
import com.flownote.learning.model.normalizeLanguage
import com.flownote.learning.model.t
import com.flownote.learning.ui.settings.SettingsAction
import com.flownote.learning.ui.settings.SettingsEvent
import com.flownote.learning.ui.settings.SettingsUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * 设置面板 ViewModel：主题 / 配色 / 语言 / 触感开关与清库。
 *
 * 阶段 3 拆分自原 `FlowNoteViewModel` 的对应分段；全局状态通过 `app`（AppContainer.appState 单例）共享。
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = AppContainer.appState

    private val settingsUseCases = AppContainer.settingsUseCases

    // ───────────── 设置面板（阶段 2 · 第五屏） ─────────────
    // 界面只发 SettingsAction、只读 settingsUiState；业务协程与用例调用全部在这里启动。
    // 草稿态（两个清库确认弹窗开关、取色器开关）留在 Composable，不进状态。

    private val _settingsUiState = MutableStateFlow(settingsSnapshot())

    /** 设置面板业务态快照：界面只订阅这一个流。 */
    val settingsUiState: StateFlow<SettingsUiState> = _settingsUiState.asStateFlow()

    private val settingsEventChannel = Channel<SettingsEvent>(Channel.BUFFERED)

    /** 设置面板一次性事件（toast），由界面单次消费。 */
    val settingsEvents: Flow<SettingsEvent> = settingsEventChannel.receiveAsFlow()

    /** 当前界面实例编号：只有它自己的 Leave 才会真正停止订阅。 */
    private var settingsInstanceId = 0L

    private var settingsObserveJob: Job? = null

    /** 设置面板统一入口：把用户意图翻译成用例调用。 */
    fun onAction(action: SettingsAction) {
        when (action) {
            is SettingsAction.Enter -> settingsEnter(action.instanceId)
            is SettingsAction.Leave -> settingsLeave(action.instanceId)
            is SettingsAction.ChooseTheme -> settingsChooseTheme(action.mode)
            is SettingsAction.ChooseLanguage -> settingsChooseLanguage(action.value)
            is SettingsAction.ChooseHaptic -> settingsChooseHaptic(action.enabled)
            is SettingsAction.ChooseColorMode -> settingsChooseColorMode(action.mode)
            is SettingsAction.ChooseSeedColor -> settingsChooseSeedColor(action.color)
            is SettingsAction.ClearAllInformation -> settingsClearAllInformation(action.context)
            is SettingsAction.ClearLearningData -> settingsClearLearningData(action.context)
        }
    }

    /**
     * 业务态快照：把界面原先直读的六个流与派生统计收进一个不可变快照。
     *
     * 统计口径与原实现逐字一致：笔记总数按会话累加 notes.size，已修订数按 hasHistory() 计数，
     * 疑问数按会话 doubtCount() 累加。
     */
    private fun settingsSnapshot(): SettingsUiState {
        val list = app.sessions.value
        return SettingsUiState(
            language = app.language.value,
            languages = I18nService.languageOptions(),
            languageIncomplete = LocaleCatalog.isIncomplete(I18nService.currentLanguage()),
            themeMode = app.themeMode.value,
            colorMode = app.colorMode.value,
            seedColor = app.seedColor.value,
            hapticEnabled = app.hapticEnabled.value,
            sessionCount = list.size,
            noteCount = list.sumOf { it.notes.size },
            correctedCount = list.sumOf { s -> s.notes.count { it.hasHistory() } },
            doubtCount = list.sumOf { it.doubtCount() },
            themeSystem = settingsUseCases.SYSTEM,
            themeLight = settingsUseCases.LIGHT,
            themeDark = settingsUseCases.DARK,
            colorModeMonet = settingsUseCases.MODE_MONET,
            colorModeCustom = settingsUseCases.MODE_CUSTOM,
            presetColors = settingsUseCases.PRESET_COLORS
        )
    }

    /**
     * 进入界面：先取消旧订阅再重建（不用「已有订阅则 return」去重），
     * 并立即同步一次快照，避免首帧显示默认值。
     */
    private fun settingsEnter(instanceId: Long) {
        settingsObserveJob?.cancel()
        settingsObserveJob = null
        settingsInstanceId = instanceId
        _settingsUiState.value = settingsSnapshot()
        settingsObserveJob = viewModelScope.launch {
            merge<Any?>(app.language, app.effectiveLanguage, app.themeMode, app.colorMode, app.seedColor, app.hapticEnabled, app.sessions).collect {
                _settingsUiState.value = settingsSnapshot()
            }
        }
    }

    /** 离开界面：只有当前实例的离开才会停止订阅。 */
    private fun settingsLeave(instanceId: Long) {
        if (instanceId != settingsInstanceId) return
        settingsInstanceId = 0L
        settingsObserveJob?.cancel()
        settingsObserveJob = null
    }

    private fun settingsToast(message: String) {
        settingsEventChannel.trySend(SettingsEvent.Toast(message))
    }

    /** 主题模式：先改内存态再落盘，落盘失败回滚到原值并提示，成功则刷新桌面小组件（顺序与原实现一致）。 */
    private fun settingsChooseTheme(mode: String) {
        val normalized = settingsUseCases.parseThemeMode(mode)
        val prev = app.themeMode.value
        app.updateThemeMode(normalized)
        viewModelScope.launch {
            val saved = settingsUseCases.saveThemeMode(normalized)
            if (!saved) {
                app.updateThemeMode(prev)
                settingsToast(t(R.string.apppanels_failed_to_save_settings_please_try))
            } else {
                app.refreshReviewWidget()
            }
        }
    }

    /** 语言：与当前语言相同时不动作；否则先应用语言快照，再更新状态并刷新桌面小组件。 */
    private fun settingsChooseLanguage(value: String) {
        val next = normalizeLanguage(value)
        if (next == app.language.value) return
        settingsUseCases.applyLanguage(next)
        app.updateLanguage(next)
        app.refreshReviewWidget()
    }

    /** 触感开关：与当前值相同时不动作；否则先改内存态再落盘，落盘失败回滚到原值并提示。 */
    private fun settingsChooseHaptic(enabled: Boolean) {
        val prev = app.hapticEnabled.value
        if (prev == enabled) return
        app.updateHapticEnabled(enabled)
        viewModelScope.launch {
            val saved = settingsUseCases.saveHapticEnabled(enabled)
            if (!saved) {
                app.updateHapticEnabled(prev)
                settingsToast(t(R.string.apppanels_failed_to_save_settings_please_try))
            }
        }
    }

    /** 取色方式：落盘失败只提示（状态由 updateColorMode 内部在落盘成功后才写入）。 */
    private fun settingsChooseColorMode(mode: String) {
        viewModelScope.launch {
            val saved = app.updateColorMode(mode)
            if (!saved) {
                settingsToast(t(R.string.apppanels_failed_to_save_color_settings_please))
                return@launch
            }
        }
    }

    /** 种子色：落盘失败只提示（状态由 updateSeedColor 内部在落盘成功后才写入）。 */
    private fun settingsChooseSeedColor(color: Int) {
        viewModelScope.launch {
            val saved = app.updateSeedColor(color)
            if (!saved) {
                settingsToast(t(R.string.apppanels_failed_to_save_color_settings_please))
                return@launch
            }
        }
    }

    /**
     * 清除所有本地信息：全项目唯一有数据破坏性的路径，参数、调用顺序与后续动作与原实现逐字一致。
     *
     * context 由界面随 Action 传入（与原实现 LocalContext.current 相同），不替换成 Application Context；
     * 成功分支依次为「主题复位到跟随系统 → 重置运行时状态 → 重启应用」，失败分支只提示。
     */
    private fun settingsClearAllInformation(context: Context) {
        viewModelScope.launch {
            val ok = settingsUseCases.clearAllInformation(context)
            if (ok) {
                app.updateThemeMode(settingsUseCases.SYSTEM)
                app.resetRuntimeState()
                app.restartApp(context)
            } else {
                settingsToast(t(R.string.apppanels_clear_failed_please_retry_later))
            }
        }
    }

    /**
     * 只删除学习过程数据：参数、调用顺序与后续动作与原实现逐字一致。
     *
     * 成功分支为「重置运行时状态 → 提示已删除」，失败分支只提示；不追加重试、不吞异常。
     */
    private fun settingsClearLearningData(context: Context) {
        viewModelScope.launch {
            val ok = settingsUseCases.clearLearningData(context)
            if (ok) {
                app.resetRuntimeState()
                settingsToast(t(R.string.apppanels_notes_relay_and_review_progress_deleted))
            } else {
                settingsToast(t(R.string.apppanels_delete_failed_please_retry_later))
            }
        }
    }
}
