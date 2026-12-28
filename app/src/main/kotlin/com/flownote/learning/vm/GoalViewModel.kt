package com.flownote.learning.vm

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.CalendarSyncResult
import com.flownote.learning.model.PlanResult
import com.flownote.learning.model.StudyGoal
import com.flownote.learning.model.StudyPlan
import com.flownote.learning.model.emptyPlanResult
import com.flownote.learning.model.t
import com.flownote.learning.ui.goal.GoalAction
import com.flownote.learning.ui.goal.GoalEvent
import com.flownote.learning.ui.goal.GoalUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 目标屏 ViewModel：目标 / 计划的展示与增删改、AI 生成计划与日历写入。
 *
 * 阶段 3 拆分自原 `FlowNoteViewModel` 的对应分段；全局状态通过 `app`（AppContainer.appState 单例）共享。
 */
class GoalViewModel(application: Application) : AndroidViewModel(application) {
    private val app = AppContainer.appState

    private val goalUseCases = AppContainer.goalUseCases

    // ───────────── 目标屏（阶段 2 · 第一屏） ─────────────
    // 界面只发 GoalAction、只读 goalUiState；业务协程与用例调用全部在这里启动。

    private val _goalUiState = MutableStateFlow(GoalUiState())

    /** 目标屏业务态快照：界面只订阅这一个流。 */
    val goalUiState: StateFlow<GoalUiState> = _goalUiState.asStateFlow()

    private val goalEventChannel = Channel<GoalEvent>(Channel.BUFFERED)

    /** 目标屏一次性事件（toast / 清空表单 / 展开 / 收起），由界面单次消费。 */
    val goalEvents: Flow<GoalEvent> = goalEventChannel.receiveAsFlow()

    /** 计划生成序号：接受新请求或离开界面时递增，用于丢弃过期结果。 */
    private var goalSeq = 0

    /** 当前生成请求的取消键：离开界面或删除生成中的目标时用它取消云端请求。 */
    private var goalCancelKey = ""

    /** 进入 / 离开界面各递增一次；过期协程据此跳过状态写入，避免污染下一次进入时的初始态。 */
    private var goalEpoch = 0

    private var goalObserveJob: Job? = null

    /** 目标屏统一入口：把用户意图翻译成用例调用。 */
    fun onAction(action: GoalAction) {
        when (action) {
            GoalAction.Enter -> goalEnter()
            GoalAction.Leave -> goalLeave()
            is GoalAction.AddGoal -> goalAdd(action)
            is GoalAction.ToggleDone -> goalToggleDone(action.goal)
            is GoalAction.RemoveGoal -> goalRemove(action.id)
            is GoalAction.RemovePlan -> goalRemovePlan(action.planId)
            is GoalAction.Generate -> goalGeneratePlan(action.goal, action.calendarAllowed, action.calendarSkipped)
            is GoalAction.AddPlanToCalendar -> goalAddPlanToCalendar(action.goal, action.plan, action.calendarAllowed)
        }
    }

    /** 进入界面：与原实现一致，回到一个全新状态，并在会话 / 数据版本变化时重新加载。 */
    private fun goalEnter() {
        if (goalObserveJob != null) return
        goalEpoch++
        _goalUiState.value = GoalUiState()
        goalObserveJob = viewModelScope.launch {
            combine(app.sessions, app.dataRev) { _, _ -> Unit }.collect { goalLoad() }
        }
    }

    /** 离开界面：取消进行中的计划生成并停止订阅（对应原实现的 onDispose）。 */
    private fun goalLeave() {
        goalEpoch++
        goalSeq++
        goalUseCases.cancelPlanGeneration(goalCancelKey)
        goalCancelKey = ""
        goalObserveJob?.cancel()
        goalObserveJob = null
    }

    private suspend fun goalLoad(epoch: Int = goalEpoch) {
        val goals = goalUseCases.goals().reversed()
        val plans = goalUseCases.plans()
        if (epoch != goalEpoch) return
        _goalUiState.update { it.copy(goals = goals, plans = plans) }
    }

    private fun goalToast(message: String) {
        goalEventChannel.trySend(GoalEvent.Toast(message))
    }

    private fun goalAppContext(): Context = getApplication<Application>().applicationContext

    private fun goalCurrentCourse(): String {
        val list = app.sessions.value
        val active = app.activeId.value
        return list.firstOrNull { it.id == active }?.course ?: list.firstOrNull()?.course ?: ""
    }

    private fun goalAdd(action: GoalAction.AddGoal) {
        if (_goalUiState.value.adding) return
        if (action.title.trim().isEmpty()) {
            goalToast(t(R.string.goal_please_enter_a_goal_name))
            return
        }
        val rawMinutes = action.minutes.trim()
        if (!Regex("^\\d+$").matches(rawMinutes)) {
            goalToast(t(R.string.goal_minutes_per_period_must_be_an_integer))
            return
        }
        val minutes = rawMinutes.toIntOrNull()
        if (minutes == null || minutes < 10 || minutes > 2000) {
            goalToast(t(R.string.goal_minutes_per_period_must_be_an_integer))
            return
        }
        val epoch = goalEpoch
        _goalUiState.update { it.copy(adding = true) }
        viewModelScope.launch {
            try {
                val goal = StudyGoal(
                    id = "goal-" + System.currentTimeMillis() + "-" + (0..999).random(),
                    title = action.title.trim(),
                    course = if (action.course.trim().isNotEmpty()) action.course.trim() else goalCurrentCourse(),
                    scene = action.scene,
                    period = action.period,
                    minutesPerPeriod = minutes,
                    note = action.note.trim(),
                    createdAt = System.currentTimeMillis(),
                    done = false
                )
                if (!goalUseCases.addGoal(goal)) {
                    goalToast(t(R.string.goal_failed_to_save_goal_please_try_again))
                    return@launch
                }
                if (epoch != goalEpoch) return@launch
                goalEventChannel.trySend(GoalEvent.GoalSaved)
                goalLoad(epoch)
            } finally {
                if (epoch == goalEpoch) _goalUiState.update { it.copy(adding = false) }
            }
        }
    }

    private fun goalToggleDone(goal: StudyGoal) {
        val epoch = goalEpoch
        viewModelScope.launch {
            val ok = goalUseCases.updateGoal(goal.copy(done = !goal.done))
            if (!ok) goalToast(t(R.string.goal_failed_to_save_goal_please_try_again))
            goalLoad(epoch)
        }
    }

    private fun goalRemove(id: String) {
        val epoch = goalEpoch
        viewModelScope.launch {
            if (_goalUiState.value.busyGoalId == id) {
                goalSeq++
                goalUseCases.cancelPlanGeneration(goalCancelKey)
                _goalUiState.update { it.copy(busyGoalId = "") }
            }
            val removed = goalUseCases.removeGoal(id)
            if (!removed) {
                goalToast(t(R.string.goal_failed_to_delete_goal_please_try_again))
                goalLoad(epoch)
                return@launch
            }
            if (epoch == goalEpoch) goalEventChannel.trySend(GoalEvent.GoalRemoved(id))
            goalLoad(epoch)
        }
    }

    private fun goalRemovePlan(planId: String) {
        if (_goalUiState.value.deletingPlanId.isNotEmpty()) return
        val epoch = goalEpoch
        _goalUiState.update { it.copy(deletingPlanId = planId) }
        viewModelScope.launch {
            try {
                val ok = goalUseCases.removePlan(planId)
                if (!ok) goalToast(t(R.string.goal_failed_to_delete_plan_please_retry))
                if (epoch == goalEpoch) {
                    _goalUiState.update { it.copy(calendarStatusByPlan = it.calendarStatusByPlan - planId) }
                }
                goalLoad(epoch)
            } finally {
                if (epoch == goalEpoch) _goalUiState.update { it.copy(deletingPlanId = "") }
            }
        }
    }

    private fun goalGeneratePlan(goal: StudyGoal, calendarAllowed: Boolean, calendarSkipped: Boolean) {
        if (_goalUiState.value.busyGoalId.isNotEmpty()) return
        val seq = goalSeq + 1
        goalSeq = seq
        val runKey = "goal-plan-$seq"
        goalCancelKey = runKey
        val epoch = goalEpoch
        _goalUiState.update {
            it.copy(busyGoalId = goal.id, resultGoalId = goal.id, result = emptyPlanResult())
        }
        if (epoch == goalEpoch) goalEventChannel.trySend(GoalEvent.ExpandGoal(goal.id))
        goalToast(t(R.string.goal_generating_a_plan_with_your_profile))
        viewModelScope.launch {
            try {
                val config = goalUseCases.loadLlmConfig()
                if (seq != goalSeq) return@launch
                val result: PlanResult = goalUseCases.generatePlan(goal, app.sessions.value, config, runKey)
                if (seq != goalSeq) return@launch
                if (epoch != goalEpoch) return@launch
                _goalUiState.update { it.copy(result = result) }
                goalLoad(epoch)
                if (result.ok && seq == goalSeq) {
                    val plan = result.plan
                    val dailyPlans = plan?.dailyPlans.orEmpty()
                    if (plan != null && dailyPlans.isNotEmpty()) {
                        if (calendarAllowed) {
                            val sync = goalUseCases.addDailyPlansToCalendar(
                                goalAppContext(), goal.title, dailyPlans, plan.id
                            )
                            goalApplyCalendarResult(plan.id, sync, epoch)
                        } else if (!calendarSkipped) {
                            val denied = t(R.string.goal_calendar_permission_not_granted_plan)
                            _goalUiState.update {
                                it.copy(calendarStatusByPlan = it.calendarStatusByPlan + (plan.id to denied))
                            }
                            goalToast(denied)
                        }
                    }
                }
            } catch (e: Exception) {
                if (seq != goalSeq) return@launch
                if (epoch != goalEpoch) return@launch
                val failed = emptyPlanResult().copy(error = t(R.string.goal_generation_failed_please_retry))
                _goalUiState.update { it.copy(result = failed) }
            } finally {
                if (seq == goalSeq && epoch == goalEpoch) _goalUiState.update { it.copy(busyGoalId = "") }
            }
        }
    }

    private fun goalAddPlanToCalendar(goal: StudyGoal, plan: StudyPlan, calendarAllowed: Boolean) {
        if (_goalUiState.value.calendarBusyPlanId.isNotEmpty()) return
        if (!calendarAllowed) {
            _goalUiState.update {
                it.copy(
                    calendarStatusByPlan = it.calendarStatusByPlan +
                        (plan.id to t(R.string.calendarsync_calendar_permission_not_granted))
                )
            }
            return
        }
        val epoch = goalEpoch
        _goalUiState.update { it.copy(calendarBusyPlanId = plan.id) }
        viewModelScope.launch {
            try {
                val dailyPlans = if (plan.dailyPlans.isNotEmpty()) plan.dailyPlans
                else goalUseCases.buildDailyPlans(goal, plan.content)
                if (dailyPlans.isEmpty()) {
                    if (epoch == goalEpoch) {
                        _goalUiState.update {
                            it.copy(
                                calendarStatusByPlan = it.calendarStatusByPlan +
                                    (plan.id to t(R.string.calendarsync_no_daily_plans_to_add_to_the_calendar))
                            )
                        }
                    }
                    return@launch
                }
                val sync = goalUseCases.addDailyPlansToCalendar(
                    goalAppContext(),
                    goal.title.ifEmpty { plan.goalTitle },
                    dailyPlans,
                    plan.id
                )
                goalApplyCalendarResult(plan.id, sync, epoch)
            } catch (e: Exception) {
                if (epoch == goalEpoch) {
                    _goalUiState.update {
                        it.copy(
                            calendarStatusByPlan = it.calendarStatusByPlan +
                                (plan.id to t(R.string.calendarsync_failed_to_add_to_system_calendar_please))
                        )
                    }
                }
            } finally {
                if (epoch == goalEpoch) _goalUiState.update { it.copy(calendarBusyPlanId = "") }
            }
        }
    }

    private fun goalApplyCalendarResult(planId: String, result: CalendarSyncResult, epoch: Int) {
        if (result.ok) {
            if (epoch == goalEpoch) {
                _goalUiState.update { it.copy(calendarStatusByPlan = it.calendarStatusByPlan - planId) }
            }
            goalToast(
                result.message.ifEmpty {
                    t(R.string.calendarsync_added_to_system_calendar_0_events, result.inserted.toString())
                }
            )
        } else {
            if (epoch == goalEpoch) {
                _goalUiState.update {
                    it.copy(calendarStatusByPlan = it.calendarStatusByPlan + (planId to result.message))
                }
            }
            if (!result.noCalendar) goalToast(result.message)
        }
    }
}
