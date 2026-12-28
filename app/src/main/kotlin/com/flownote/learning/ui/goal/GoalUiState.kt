package com.flownote.learning.ui.goal

import androidx.compose.runtime.Immutable
import com.flownote.learning.model.PlanResult
import com.flownote.learning.model.StudyGoal
import com.flownote.learning.model.StudyPlan
import com.flownote.learning.model.emptyPlanResult

/**
 * 目标屏业务态快照：只放业务数据与由 ViewModel 持有的忙碌 / 结果态。
 *
 * 草稿态（输入框文本、弹窗开关、展开项）留在 Composable 层，不进这里；
 * 高频瞬态（滚动位置等）本屏不存在，也不进这里。
 */
@Immutable
data class GoalUiState(
    /** 目标列表（按创建时间倒序，与界面展示顺序一致）。 */
    val goals: List<StudyGoal> = emptyList(),
    /** 全部已生成的计划（按目标分组与排序由界面侧派生）。 */
    val plans: List<StudyPlan> = emptyList(),
    /** 正在生成计划的目标 id；为空表示没有生成中的任务。 */
    val busyGoalId: String = "",
    /** 新建目标保存中。 */
    val adding: Boolean = false,
    /** 正在删除的计划 id；为空表示没有删除中的任务。 */
    val deletingPlanId: String = "",
    /** 正在写入系统日历的计划 id。 */
    val calendarBusyPlanId: String = "",
    /** 最近一次计划生成结果。 */
    val result: PlanResult = emptyPlanResult(),
    /** 最近一次计划生成结果所属的目标 id。 */
    val resultGoalId: String = "",
    /** 计划写入日历的状态提示（计划 id -> 文案）。 */
    val calendarStatusByPlan: Map<String, String> = emptyMap()
)

/** 目标屏一次性事件：由 ViewModel 发出、界面单次消费，不塞进 [GoalUiState]。 */
sealed interface GoalEvent {
    /** 弹出提示。 */
    data class Toast(val message: String) : GoalEvent

    /** 新目标保存成功：清空新建表单并收起。 */
    data object GoalSaved : GoalEvent

    /** 开始为某个目标生成计划：展开该目标。 */
    data class ExpandGoal(val goalId: String) : GoalEvent

    /** 目标已删除：若它处于展开态则收起。 */
    data class GoalRemoved(val goalId: String) : GoalEvent
}
