package com.flownote.learning.ui.profile

import com.flownote.learning.di.AppContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.ui.rememberFlowHaptics
import com.flownote.learning.ui.rememberToast
import com.flownote.learning.vm.ProfileViewModel

/**
 * 画像屏草稿态：选中维度、选中扇区、数据依据展开项、输入框文本、技能开关、重置确认弹窗开关。
 *
 * 留在 Composable 层（不进 [ProfileUiState]），由 [rememberProfileDraftState] 用 rememberSaveable 持有，
 * 旋转 / 配置变化后仍保留——这是相对原实现（remember）的有意行为改善。
 */
@Stable
class ProfileDraftState(
    dimIndex: Int = 0,
    selectedSlice: Int = -1,
    showEvidence: Boolean = false,
    question: String = "",
    useSkills: Boolean = true,
    resetConfirm: Boolean = false
) {
    var dimIndex by mutableStateOf(dimIndex)
    var selectedSlice by mutableStateOf(selectedSlice)
    var showEvidence by mutableStateOf(showEvidence)
    var question by mutableStateOf(question)
    var useSkills by mutableStateOf(useSkills)
    var resetConfirm by mutableStateOf(resetConfirm)
}

private val ProfileDraftSaver: Saver<ProfileDraftState, Any> = listSaver<ProfileDraftState, Any>(
    save = { listOf(it.dimIndex, it.selectedSlice, it.showEvidence, it.question, it.useSkills, it.resetConfirm) },
    restore = {
        ProfileDraftState(
            dimIndex = it[0] as Int,
            selectedSlice = it[1] as Int,
            showEvidence = it[2] as Boolean,
            question = it[3] as String,
            useSkills = it[4] as Boolean,
            resetConfirm = it[5] as Boolean
        )
    }
)

@Composable
fun rememberProfileDraftState(): ProfileDraftState =
    rememberSaveable(saver = ProfileDraftSaver) { ProfileDraftState() }

/**
 * 画像屏有状态入口：只做状态订阅、把用户操作转成 [ProfileAction] 交给 ViewModel。
 *
 * 业务判断与业务协程都在 ViewModel 里；这里保留的只有界面层职责：触感反馈与一次性事件落地。
 */
@Composable
fun ProfileScreen() {
    val vm: ProfileViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val state by vm.profileUiState.collectAsStateWithLifecycle()
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val draft = rememberProfileDraftState()

    val onAction: (ProfileAction) -> Unit = { vm.onAction(it) }

    LaunchedEffect(Unit) { vm.onAction(ProfileAction.Enter) }

    DisposableEffect(Unit) {
        onDispose { vm.onAction(ProfileAction.Leave) }
    }

    LaunchedEffect(Unit) {
        vm.profileEvents.collect { event ->
            when (event) {
                is ProfileEvent.Toast -> toast(event.message)
                ProfileEvent.ResetSelection -> {
                    draft.selectedSlice = -1
                    draft.showEvidence = false
                }
            }
        }
    }

    ProfileContent(
        state = state,
        draft = draft,
        onAction = onAction,
        onSelectDimension = { index ->
            if (draft.dimIndex != index) {
                haptics.tick()
                draft.dimIndex = index
                draft.selectedSlice = -1
                draft.showEvidence = false
            }
        },
        onToggleEvidence = {
            haptics.tick()
            draft.showEvidence = !draft.showEvidence
        }
    )
}
