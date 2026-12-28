package com.flownote.learning.ui.settings

import com.flownote.learning.di.AppContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.ui.llmsettings.LlmSettingsScreen
import com.flownote.learning.ui.rememberFlowHaptics
import com.flownote.learning.ui.rememberToast
import com.flownote.learning.vm.SettingsViewModel
import java.util.concurrent.atomic.AtomicLong

/**
 * 设置面板草稿态：两个清库确认弹窗开关、自定义取色器开关。
 *
 * 留在 Composable 层（不进 [SettingsUiState]），由 [rememberSettingsDraftState] 用 rememberSaveable 持有，
 * 旋转 / 配置变化后仍保留——这是相对原实现（remember）的有意行为改善。
 */
@Stable
class SettingsDraftState(
    confirmClearAll: Boolean = false,
    confirmClearLearning: Boolean = false,
    showColorPicker: Boolean = false
) {
    var confirmClearAll by mutableStateOf(confirmClearAll)
    var confirmClearLearning by mutableStateOf(confirmClearLearning)
    var showColorPicker by mutableStateOf(showColorPicker)
}

private val SettingsDraftSaver: Saver<SettingsDraftState, Any> = listSaver<SettingsDraftState, Any>(
    save = { listOf(it.confirmClearAll, it.confirmClearLearning, it.showColorPicker) },
    restore = {
        SettingsDraftState(
            confirmClearAll = it[0] as Boolean,
            confirmClearLearning = it[1] as Boolean,
            showColorPicker = it[2] as Boolean
        )
    }
)

@Composable
fun rememberSettingsDraftState(): SettingsDraftState =
    rememberSaveable(saver = SettingsDraftSaver) { SettingsDraftState() }

/** 界面实例编号：宿主面板动画窗口内新旧实例并存时，用它区分「谁才是当前实例」。 */
private val settingsInstanceIds = AtomicLong(0L)

/**
 * 设置面板有状态入口：只做状态订阅、把用户操作转成 [SettingsAction] 交给 ViewModel。
 *
 * 业务判断与业务协程都在 ViewModel 里；这里保留的只有界面层职责：
 * 触感反馈（预设色块点击、触感开关打开时的确认震动）与一次性事件落地。
 *
 * 触感顺序与原实现逐字保持：预设色块是「先 tick 再选色」，触感开关是「先改开关态、再 toggle」
 * （FlowHaptics 在调用时读取总开关，顺序颠倒会导致打开时没有震动）。
 */
@Composable
fun SettingsScreen() {
    val vm: SettingsViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val state by vm.settingsUiState.collectAsStateWithLifecycle()
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val draft = rememberSettingsDraftState()
    val instanceId = remember { settingsInstanceIds.incrementAndGet() }

    LaunchedEffect(Unit) { vm.onAction(SettingsAction.Enter(instanceId)) }

    DisposableEffect(Unit) {
        onDispose { vm.onAction(SettingsAction.Leave(instanceId)) }
    }

    LaunchedEffect(Unit) {
        vm.settingsEvents.collect { event ->
            when (event) {
                is SettingsEvent.Toast -> toast(event.message)
            }
        }
    }

    SettingsContent(
        state = state,
        draft = draft,
        onAction = { action -> vm.onAction(action) },
        onPickPresetColor = { color ->
            haptics.tick()
            vm.onAction(SettingsAction.ChooseSeedColor(color))
        },
        onChooseHaptic = { enabled ->
            // 与原实现一致：开关值没变就直接返回，不改状态、不落盘、也不给触感。
            if (state.hapticEnabled != enabled) {
                vm.onAction(SettingsAction.ChooseHaptic(enabled))
                if (enabled) haptics.toggle()
            }
        },
        llmSettings = { LlmSettingsScreen() }
    )
}
