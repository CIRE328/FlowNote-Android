package com.flownote.learning.domain

import android.content.Context
import com.flownote.learning.model.CalendarSyncResult
import com.flownote.learning.model.CalendarSyncService
import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.DailyPlan
import com.flownote.learning.model.GoalPlanService
import com.flownote.learning.model.GoalStore
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.PlanResult
import com.flownote.learning.model.StudyGoal
import com.flownote.learning.model.StudyPlan
import com.flownote.learning.model.StudySession

/**
 * 目标与日历用例：把目标/计划存储、计划生成与系统日历写入从界面层收拢到一处。
 *
 * 只做薄封装：参数、返回值、suspend 属性与调用顺序与原界面调用完全一致，
 * 编排与回滚仍留在界面（本阶段不改行为），后续阶段再逐步下沉。
 */
class GoalUseCases(private val editor: SessionEditor) {

    /** 读取全部学习目标（顺序与存储层一致，界面侧按需反转）。 */
    suspend fun goals(): List<StudyGoal> = GoalStore.goals()

    /** 读取全部已生成的计划。 */
    suspend fun plans(): List<StudyPlan> = GoalStore.plans()

    /** 新增学习目标。 */
    suspend fun addGoal(goal: StudyGoal): Boolean = GoalStore.addGoal(goal)

    /** 更新学习目标（如完成状态）。 */
    suspend fun updateGoal(goal: StudyGoal): Boolean = GoalStore.updateGoal(goal)

    /** 删除学习目标（连同其计划历史）。 */
    suspend fun removeGoal(id: String): Boolean = GoalStore.removeGoal(id)

    /** 删除单份计划。 */
    suspend fun removePlan(id: String): Boolean = GoalStore.removePlan(id)

    /** 按画像与模型配置生成目标计划（云端不可用时回落本地排程）。 */
    suspend fun generatePlan(
        goal: StudyGoal,
        sessions: List<StudySession> = editor.currentSessions,
        config: LLMConfig,
        cancelKey: String = ""
    ): PlanResult = GoalPlanService.generate(goal, sessions, config, cancelKey)

    /** 由计划正文拆出每日计划（用于补写到系统日历）。 */
    fun buildDailyPlans(
        goal: StudyGoal,
        planContent: String,
        now: Long = System.currentTimeMillis(),
        days: Int = 7
    ): List<DailyPlan> = GoalPlanService.buildDailyPlans(goal, planContent, now, days)

    /** 把每日计划写入系统日历：已写入过的事件原地更新，不重复插入。 */
    suspend fun addDailyPlansToCalendar(
        context: Context,
        goalTitle: String,
        plans: List<DailyPlan>,
        ownerKey: String = ""
    ): CalendarSyncResult = CalendarSyncService.addDailyPlans(context, goalTitle, plans, ownerKey)

    /** 读取当前云端模型配置。 */
    suspend fun loadLlmConfig(): LLMConfig = LLMConfigService.load()

    /** 按取消键取消进行中的计划生成请求。 */
    fun cancelPlanGeneration(key: String) = CloudLLMService.cancel(key)
}
