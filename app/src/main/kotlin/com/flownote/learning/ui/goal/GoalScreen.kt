package com.flownote.learning.ui.goal

import com.flownote.learning.di.AppContainer
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.R
import com.flownote.learning.model.GoalPeriod
import com.flownote.learning.model.StudyGoal
import com.flownote.learning.model.StudyPlan
import com.flownote.learning.model.t
import com.flownote.learning.ui.FlowDialog
import com.flownote.learning.ui.rememberFlowHaptics
import com.flownote.learning.ui.rememberToast
import com.flownote.learning.vm.GoalViewModel

/**
 * 目标屏草稿态：输入框文本、选中项、展开项、新建表单开关。
 *
 * 留在 Composable 层（不进 [GoalUiState]），由 [rememberGoalDraftState] 用 rememberSaveable 持有，
 * 旋转 / 配置变化后仍保留——这是相对原实现（remember）的有意行为改善。
 */
@Stable
class GoalDraftState(
    showAdd: Boolean = false,
    title: String = "",
    course: String = "",
    period: String = GoalPeriod.WEEKLY,
    scene: String = "all",
    minutes: String = "120",
    note: String = "",
    expandedId: String = ""
) {
    var showAdd by mutableStateOf(showAdd)
    var title by mutableStateOf(title)
    var course by mutableStateOf(course)
    var period by mutableStateOf(period)
    var scene by mutableStateOf(scene)
    var minutes by mutableStateOf(minutes)
    var note by mutableStateOf(note)
    var expandedId by mutableStateOf(expandedId)
}

private val GoalDraftSaver: Saver<GoalDraftState, Any> = listSaver<GoalDraftState, Any>(
    save = { listOf(it.showAdd, it.title, it.course, it.period, it.scene, it.minutes, it.note, it.expandedId) },
    restore = {
        GoalDraftState(
            showAdd = it[0] as Boolean,
            title = it[1] as String,
            course = it[2] as String,
            period = it[3] as String,
            scene = it[4] as String,
            minutes = it[5] as String,
            note = it[6] as String,
            expandedId = it[7] as String
        )
    }
)

@Composable
fun rememberGoalDraftState(): GoalDraftState = rememberSaveable(saver = GoalDraftSaver) { GoalDraftState() }

/**
 * 目标屏有状态入口：只做状态订阅、把用户操作转成 [GoalAction] 交给 ViewModel。
 *
 * 业务判断与业务协程都在 ViewModel 里；这里保留的只有界面层职责：
 * 触感反馈、确认弹窗、日历运行时权限申请。
 */
@Composable
fun GoalScreen() {
    val vm: GoalViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val state by vm.goalUiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val draft = rememberGoalDraftState()

    // 确认弹窗与权限申请期间的临时对象：StudyGoal / StudyPlan 不可写入 Bundle，保持 remember（与原实现一致）。
    var calendarConfirmGoal by remember { mutableStateOf<StudyGoal?>(null) }
    var removeTarget by remember { mutableStateOf<StudyGoal?>(null) }
    var pendingCalendarGoal by remember { mutableStateOf<StudyGoal?>(null) }
    var pendingAddPlan by remember { mutableStateOf<StudyPlan?>(null) }

    val onAction: (GoalAction) -> Unit = { vm.onAction(it) }

    LaunchedEffect(Unit) { vm.onAction(GoalAction.Enter) }

    DisposableEffect(Unit) {
        onDispose { vm.onAction(GoalAction.Leave) }
    }

    LaunchedEffect(Unit) {
        vm.goalEvents.collect { event ->
            when (event) {
                is GoalEvent.Toast -> toast(event.message)
                GoalEvent.GoalSaved -> {
                    draft.title = ""
                    draft.course = ""
                    draft.note = ""
                    draft.showAdd = false
                }
                is GoalEvent.ExpandGoal -> draft.expandedId = event.goalId
                is GoalEvent.GoalRemoved -> if (draft.expandedId == event.goalId) draft.expandedId = ""
            }
        }
    }

    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val targetPlan = pendingAddPlan
        val targetGoal = pendingCalendarGoal
        pendingAddPlan = null
        pendingCalendarGoal = null
        val granted = grants[Manifest.permission.WRITE_CALENDAR] == true
        if (targetPlan != null && targetGoal != null) {
            onAction(GoalAction.AddPlanToCalendar(targetGoal, targetPlan, granted))
        } else if (targetGoal != null) {
            onAction(GoalAction.Generate(targetGoal, granted))
        }
    }

    GoalContent(
        state = state,
        draft = draft,
        onAction = onAction,
        onRequestGenerate = { goal ->
            haptics.tick()
            if (state.busyGoalId.isEmpty()) calendarConfirmGoal = goal
        },
        onToggleDone = { goal ->
            haptics.confirm()
            onAction(GoalAction.ToggleDone(goal))
        },
        onRequestDeleteGoal = { goal ->
            haptics.reject()
            removeTarget = goal
        },
        onToggleExpanded = { goalId ->
            haptics.tick()
            draft.expandedId = if (draft.expandedId == goalId) "" else goalId
        },
        onRequestAddPlanToCalendar = { goal, plan ->
            haptics.tick()
            if (state.calendarBusyPlanId.isEmpty()) {
                if (hasCalendarPermission(context)) {
                    onAction(GoalAction.AddPlanToCalendar(goal, plan, true))
                } else {
                    pendingCalendarGoal = goal
                    pendingAddPlan = plan
                    calendarPermissionLauncher.launch(
                        arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
                    )
                }
            }
        },
        onDeletePlan = { plan ->
            haptics.reject()
            onAction(GoalAction.RemovePlan(plan.id))
        }
    )

    calendarConfirmGoal?.let { target ->
        FlowDialog(
            title = t(R.string.goal_add_to_system_calendar),
            message = t(R.string.goal_add_this_generated_plan_s_daily),
            confirmText = t(R.string.goal_yes),
            onConfirm = {
                calendarConfirmGoal = null
                if (hasCalendarPermission(context)) {
                    onAction(GoalAction.Generate(target, calendarAllowed = true))
                } else {
                    pendingAddPlan = null
                    pendingCalendarGoal = target
                    calendarPermissionLauncher.launch(
                        arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
                    )
                }
            },
            onDismiss = {
                calendarConfirmGoal = null
                onAction(GoalAction.Generate(target, calendarAllowed = false, calendarSkipped = true))
            },
            dismissText = t(R.string.goal_no)
        )
    }

    removeTarget?.let { goal ->
        FlowDialog(
            title = t(R.string.goal_delete_goal),
            message = t(R.string.goal_delete) + goal.title + t(R.string.goal_will_also_remove_its_plan_history_delete),
            confirmText = t(R.string.capture_delete),
            onConfirm = {
                removeTarget = null
                onAction(GoalAction.RemoveGoal(goal.id))
            },
            onDismiss = { removeTarget = null },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }
}

private fun hasCalendarPermission(context: Context): Boolean = ContextCompat.checkSelfPermission(
    context, Manifest.permission.WRITE_CALENDAR
) == PackageManager.PERMISSION_GRANTED && ContextCompat.checkSelfPermission(
    context, Manifest.permission.READ_CALENDAR
) == PackageManager.PERMISSION_GRANTED
