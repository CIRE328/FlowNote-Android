package com.flownote.learning.ui.goal

import com.flownote.learning.model.StudyGoal
import com.flownote.learning.model.StudyPlan

/**
 * 目标屏用户意图：界面只发出 Action，业务协程与用例调用全部由 ViewModel 启动。
 */
sealed interface GoalAction {

    /** 界面进入组合：开始订阅会话 / 数据版本变化并加载目标与计划。 */
    data object Enter : GoalAction

    /** 界面离开组合：取消进行中的计划生成并停止订阅。 */
    data object Leave : GoalAction

    /** 保存新目标（表单原文交给 ViewModel 校验，与原界面校验顺序一致）。 */
    data class AddGoal(
        val title: String,
        val course: String,
        val period: String,
        val scene: String,
        val minutes: String,
        val note: String
    ) : GoalAction

    /** 切换目标完成状态。 */
    data class ToggleDone(val goal: StudyGoal) : GoalAction

    /** 删除目标（连同计划历史）。 */
    data class RemoveGoal(val id: String) : GoalAction

    /** 删除单份计划。 */
    data class RemovePlan(val planId: String) : GoalAction

    /**
     * 按画像生成计划。
     *
     * @param calendarAllowed 是否已获得日历权限（写入系统日历）
     * @param calendarSkipped 用户明确跳过写入日历（不再提示未授权）
     */
    data class Generate(
        val goal: StudyGoal,
        val calendarAllowed: Boolean,
        val calendarSkipped: Boolean = false
    ) : GoalAction

    /** 把某份计划的每日安排写入系统日历。 */
    data class AddPlanToCalendar(
        val goal: StudyGoal,
        val plan: StudyPlan,
        val calendarAllowed: Boolean
    ) : GoalAction
}
