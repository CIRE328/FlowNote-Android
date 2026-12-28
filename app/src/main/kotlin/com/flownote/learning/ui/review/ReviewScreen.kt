package com.flownote.learning.ui.review

import com.flownote.learning.di.AppContainer
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.flownote.learning.ui.rememberFlowHaptics
import com.flownote.learning.ui.rememberToast
import com.flownote.learning.vm.ReviewViewModel
import java.util.concurrent.atomic.AtomicLong

/**
 * 复习屏草稿态：「仅看待复习」开关、已展开答案的卡片集合。
 *
 * 留在 Composable 层（不进 [ReviewUiState]），由 [rememberReviewDraftState] 用 rememberSaveable 持有，
 * 旋转 / 配置变化后仍保留——这是相对原实现（remember）的有意行为改善。
 *
 * 展开项在原实现里是 Map<String, Boolean>，读取处只有 map[id] == true，
 * 这里换成等价的 id 集合，避免把不可保存的 Map 塞进 Bundle。
 */
@Stable
class ReviewDraftState(
    dueOnly: Boolean = false,
    expandedIds: Set<String> = emptySet()
) {
    var dueOnly by mutableStateOf(dueOnly)
    var expandedIds by mutableStateOf(expandedIds)
}

private val ReviewDraftSaver: Saver<ReviewDraftState, Any> = listSaver<ReviewDraftState, Any>(
    save = { listOf(it.dueOnly, it.expandedIds.toList()) },
    restore = {
        ReviewDraftState(
            dueOnly = it[0] as Boolean,
            expandedIds = (it[1] as List<*>).filterIsInstance<String>().toSet()
        )
    }
)

@Composable
fun rememberReviewDraftState(): ReviewDraftState =
    rememberSaveable(saver = ReviewDraftSaver) { ReviewDraftState() }

/** 界面实例编号：主界面 AnimatedContent 动画窗口内新旧实例并存时，用它区分「谁才是当前实例」。 */
private val reviewInstanceIds = AtomicLong(0L)

/**
 * 复习屏有状态入口：只做状态订阅、把用户操作转成 [ReviewAction] 交给 ViewModel。
 *
 * 业务判断与业务协程都在 ViewModel 里；这里保留的只有界面层职责：
 * 触感反馈、草稿态回写、通知权限申请与一次性事件落地。
 */
@Composable
fun ReviewScreen(onGoNotes: () -> Unit) {
    val vm: ReviewViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val state by vm.reviewUiState.collectAsStateWithLifecycle()
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val draft = rememberReviewDraftState()
    val instanceId = remember { reviewInstanceIds.incrementAndGet() }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.onAction(ReviewAction.NotificationPermissionResult(granted))
    }

    // 触感反馈与原实现逐个按钮一一对应：先反馈，再把意图交给 ViewModel。
    val onAction: (ReviewAction) -> Unit = { action ->
        when (action) {
            is ReviewAction.MarkMastery -> if (action.level >= 3) haptics.confirm() else haptics.tick()
            is ReviewAction.DeleteCard -> haptics.reject()
            ReviewAction.Regenerate -> haptics.tick()
            ReviewAction.SendReminder -> haptics.tick()
            is ReviewAction.SetPushEnabled -> haptics.toggle()
            else -> Unit
        }
        vm.onAction(action)
    }

    LaunchedEffect(Unit) { vm.onAction(ReviewAction.Enter(instanceId)) }

    DisposableEffect(Unit) {
        onDispose { vm.onAction(ReviewAction.Leave(instanceId)) }
    }

    LaunchedEffect(Unit) {
        vm.reviewEvents.collect { event ->
            when (event) {
                is ReviewEvent.Toast -> toast(event.message)
                ReviewEvent.ResetExpanded -> draft.expandedIds = emptySet()
                is ReviewEvent.CollapseCard -> draft.expandedIds = draft.expandedIds - event.cardId
                ReviewEvent.RequestNotificationPermission ->
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    ReviewContent(
        state = state,
        draft = draft,
        onAction = onAction,
        onToggleAnswer = { cardId ->
            haptics.tick()
            draft.expandedIds =
                if (draft.expandedIds.contains(cardId)) draft.expandedIds - cardId else draft.expandedIds + cardId
        },
        onDueOnlyChange = { checked ->
            haptics.toggle()
            draft.dueOnly = checked
        },
        onGoNotes = onGoNotes
    )
}
