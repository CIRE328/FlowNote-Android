package com.flownote.learning.ui.goal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.DailyPlan
import com.flownote.learning.model.GoalPeriod
import com.flownote.learning.model.SceneUtil
import com.flownote.learning.model.StudyGoal
import com.flownote.learning.model.StudyPlan
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.formatDateTime
import com.flownote.learning.model.closingPunctuationFor
import com.flownote.learning.model.t
import com.flownote.learning.model.tp
import com.flownote.learning.ui.AnimatedPlacementColumn
import com.flownote.learning.ui.CardBox
import com.flownote.learning.ui.FlowButton
import com.flownote.learning.ui.FlowSegmented
import com.flownote.learning.ui.FlowTextField
import com.flownote.learning.ui.flowColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 目标屏无状态内容：只接收 [GoalUiState]、草稿态容器与回调。
 *
 * 不持有视图模型引用、不调存储 / 服务、不起业务协程；所有可变输入都来自参数。
 * 草稿态（表单文本、展开项、新建表单开关）由 [GoalDraftState] 传入，这里只读值并回写。
 */
@Composable
fun GoalContent(
    state: GoalUiState,
    draft: GoalDraftState,
    onAction: (GoalAction) -> Unit,
    onRequestGenerate: (StudyGoal) -> Unit,
    onToggleDone: (StudyGoal) -> Unit,
    onRequestDeleteGoal: (StudyGoal) -> Unit,
    onToggleExpanded: (String) -> Unit,
    onRequestAddPlanToCalendar: (StudyGoal, StudyPlan) -> Unit,
    onDeletePlan: (StudyPlan) -> Unit
) {
    val c = flowColors()
    val plansByGoal = remember(state.plans) {
        state.plans.groupBy { it.goalId }.mapValues { entry -> entry.value.sortedByDescending { it.generatedAt } }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        GoalHeaderRow(
            goalCount = state.goals.size,
            showAdd = draft.showAdd,
            onToggleAdd = { draft.showAdd = !draft.showAdd }
        )

        AnimatedVisibility(
            visible = draft.showAdd,
            enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
            exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
        ) {
            GoalAddForm(
                draft = draft,
                onSave = {
                    onAction(
                        GoalAction.AddGoal(
                            title = draft.title,
                            course = draft.course,
                            period = draft.period,
                            scene = draft.scene,
                            minutes = draft.minutes,
                            note = draft.note
                        )
                    )
                }
            )
        }

        if (state.goals.isEmpty()) {
            Text(
                t(R.string.goal_no_goals_yet_tap_new_goal_to_add_one), style = MaterialTheme.typography.bodySmall, color = c.textHint,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
            )
        }

        AnimatedPlacementColumn(items = state.goals, keyOf = { it.id }) { goal ->
            val plans = plansByGoal[goal.id].orEmpty()
            GoalCard(
                goal = goal,
                expanded = draft.expandedId == goal.id,
                plans = plans,
                busy = state.busyGoalId == goal.id,
                generateEnabled = state.busyGoalId.isEmpty(),
                resultError = if (state.resultGoalId == goal.id) state.result.error else "",
                calendarBusyPlanId = state.calendarBusyPlanId,
                calendarStatusByPlan = state.calendarStatusByPlan,
                deletingPlanId = state.deletingPlanId,
                onRequestGenerate = { onRequestGenerate(goal) },
                onToggleDone = { onToggleDone(goal) },
                onRequestDelete = { onRequestDeleteGoal(goal) },
                onToggleExpanded = { onToggleExpanded(goal.id) },
                onRequestAddPlanToCalendar = { plan -> onRequestAddPlanToCalendar(goal, plan) },
                onDeletePlan = onDeletePlan
            )
        }
    }
}

/** 标题行：目标数量 + 新建 / 收起按钮。 */
@Composable
private fun GoalHeaderRow(
    goalCount: Int,
    showAdd: Boolean,
    onToggleAdd: () -> Unit
) {
    val c = flowColors()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(t(R.string.goal_my_goals) + goalCount + closingPunctuationFor(t(R.string.goal_my_goals)), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
        FlowButton(
            if (showAdd) t(R.string.apppanels_collapse) else t(R.string.goal_new_goal), onToggleAdd,
            height = 32.dp, bg = c.primaryLight, fg = c.onPrimaryLight, horizontalPadding = 12.dp
        )
    }
}

/** 新建目标表单：全部字段绑定到草稿态容器。 */
@Composable
private fun GoalAddForm(
    draft: GoalDraftState,
    onSave: () -> Unit
) {
    val c = flowColors()
    CardBox(modifier = Modifier.padding(bottom = 12.dp)) {
        FlowTextField(draft.title, { draft.title = it }, placeholder = t(R.string.goal_goal_e_g_master_the_application_of), minHeight = 40.dp, fontSize = 12)
        Spacer(Modifier.height(6.dp))
        FlowTextField(draft.course, { draft.course = it }, placeholder = t(R.string.goal_subject_leave_blank_for_current_session), minHeight = 40.dp, fontSize = 12)
        Text(t(R.string.goal_cycle), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
        FlowSegmented(
            options = listOf(t(R.string.goal_daily) to GoalPeriod.DAILY, t(R.string.goal_weekly) to GoalPeriod.WEEKLY, t(R.string.goal_monthly) to GoalPeriod.MONTHLY),
            selected = draft.period,
            onSelect = { draft.period = it }
        )
        Text(t(R.string.capture_scene), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
        FlowSegmented(
            options = listOf(t(R.string.goal_any) to "all", t(R.string.data_in_class) to StudyScene.IN_CLASS, t(R.string.data_after_class) to StudyScene.AFTER_CLASS),
            selected = draft.scene,
            onSelect = { draft.scene = it }
        )
        Spacer(Modifier.height(8.dp))
        FlowTextField(
            draft.minutes, { draft.minutes = it }, placeholder = t(R.string.goal_minutes_per_cycle),
            minHeight = 40.dp, fontSize = 12, keyboardType = KeyboardType.Number
        )
        Spacer(Modifier.height(6.dp))
        FlowTextField(draft.note, { draft.note = it }, placeholder = t(R.string.goal_additional_requirements_optional), minHeight = 40.dp, fontSize = 12)
        Spacer(Modifier.height(12.dp))
        FlowButton(t(R.string.goal_save_goal), onSave, modifier = Modifier.fillMaxWidth(), height = 40.dp, bold = true)
    }
}

/** 单个目标卡片：标题信息 + 操作按钮 + 可展开的计划列表。 */
@Composable
private fun GoalCard(
    goal: StudyGoal,
    expanded: Boolean,
    plans: List<StudyPlan>,
    busy: Boolean,
    generateEnabled: Boolean,
    resultError: String,
    calendarBusyPlanId: String,
    calendarStatusByPlan: Map<String, String>,
    deletingPlanId: String,
    onRequestGenerate: () -> Unit,
    onToggleDone: () -> Unit,
    onRequestDelete: () -> Unit,
    onToggleExpanded: () -> Unit,
    onRequestAddPlanToCalendar: (StudyPlan) -> Unit,
    onDeletePlan: (StudyPlan) -> Unit
) {
    val c = flowColors()
    CardBox(modifier = Modifier.padding(bottom = 8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (goal.done) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = c.success,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                goal.title, style = MaterialTheme.typography.bodyMedium, color = c.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
        }
        Text(
            GoalPeriod.label(goal.period) + " · " + goal.course + " · " +
                (if (goal.scene == "all") t(R.string.goal_in_class_after_class) else SceneUtil.label(goal.scene)) +
                t(R.string.goalplan_per_cycle) + goal.minutesPerPeriod + t(R.string.goal_min),
            style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
        )
        if (goal.note.isNotEmpty()) {
            Text(t(R.string.goal_note) + goal.note, style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
        }
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            FlowButton(
                if (busy) t(R.string.goal_generating) else t(R.string.goal_generate_plan_by_profile),
                onRequestGenerate,
                modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                bg = c.primaryLight, fg = c.onPrimaryLight,
                enabled = generateEnabled
            )
            Spacer(Modifier.width(6.dp))
            FlowButton(
                if (goal.done) t(R.string.goal_mark_incomplete) else t(R.string.goal_mark_complete),
                onToggleDone,
                modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                bg = c.primaryLight, fg = c.onPrimaryLight
            )
            Spacer(Modifier.width(6.dp))
            FlowButton(
                t(R.string.capture_delete),
                onRequestDelete,
                modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                bg = c.dangerLight, fg = c.onDangerLight
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
            exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                if (resultError.isNotEmpty()) {
                    Text(resultError, style = MaterialTheme.typography.labelSmall, color = c.danger, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
                }
                for (p in plans) {
                    GoalPlanCard(
                        plan = p,
                        calendarBusy = calendarBusyPlanId == p.id,
                        calendarEnabled = calendarBusyPlanId.isEmpty(),
                        calendarStatus = calendarStatusByPlan[p.id],
                        deleting = deletingPlanId == p.id,
                        onRequestAddToCalendar = { onRequestAddPlanToCalendar(p) },
                        onDelete = { onDeletePlan(p) }
                    )
                }
                if (plans.isEmpty()) {
                    Text(t(R.string.goal_no_plans_yet_tap_the_button_above_to), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        if (plans.isNotEmpty()) {
            FlowButton(
                if (expanded) t(R.string.goal_collapse_plans) else tp(R.plurals.plural_goal_existing_plans, plans.size, plans.size.toString()),
                onToggleExpanded,
                modifier = Modifier.padding(top = 8.dp), height = 28.dp, radius = 8.dp,
                bg = c.primaryLight, fg = c.onPrimaryLight, fontSize = 11, horizontalPadding = 10.dp,
                icon = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, iconSize = 13.dp
            )
        }
    }
}

/** 单份计划卡片：来源 / 时间 / 正文 / 每日安排 / 引用 + 写日历与删除。 */
@Composable
private fun GoalPlanCard(
    plan: StudyPlan,
    calendarBusy: Boolean,
    calendarEnabled: Boolean,
    calendarStatus: String?,
    deleting: Boolean,
    onRequestAddToCalendar: () -> Unit,
    onDelete: () -> Unit
) {
    val c = flowColors()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(MaterialTheme.shapes.small)
            .background(c.subCard)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                plan.source.ifEmpty { if (plan.degraded) t(R.string.goalplan_local_scheduling_algorithm) else t(R.string.doubtdiscovery_cloud_generated) },
                style = MaterialTheme.typography.labelSmall,
                color = if (plan.degraded) c.warning else c.primary, modifier = Modifier.weight(1f)
            )
            Text(goalDateText(plan.generatedAt), style = MaterialTheme.typography.labelSmall, color = c.textHint)
        }
        Text(plan.content, style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        if (plan.dailyPlans.isNotEmpty()) {
            Text(
                t(R.string.goal_daily_plans),
                style = MaterialTheme.typography.labelMedium, color = c.primary,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
            )
            for (dp in plan.dailyPlans) {
                GoalDailyPlanItem(dp)
            }
        }
        if (plan.citation.isNotEmpty()) {
            Text(plan.citation, style = MaterialTheme.typography.labelSmall, color = c.accent, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        FlowButton(
            if (calendarBusy) t(R.string.goal_adding) else t(R.string.goal_add_to_calendar),
            onRequestAddToCalendar,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            height = 34.dp, fontSize = 11, horizontalPadding = 10.dp,
            bg = c.accentLight, fg = c.onAccentLight,
            enabled = calendarEnabled
        )
        if (!calendarStatus.isNullOrEmpty()) {
            Text(
                calendarStatus,
                style = MaterialTheme.typography.labelSmall,
                color = c.danger,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            )
        }
        FlowButton(
            t(R.string.goal_delete_this_plan),
            onDelete,
            modifier = Modifier.padding(top = 8.dp),
            height = 32.dp, fontSize = 11, horizontalPadding = 10.dp,
            bg = c.dangerLight, fg = c.onDangerLight,
            enabled = !deleting,
            icon = Icons.Rounded.Delete, iconSize = 14.dp
        )
    }
}

/** 每日计划条目：日期 + 时间段 + 内容。 */
@Composable
private fun GoalDailyPlanItem(dp: DailyPlan) {
    val c = flowColors()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clip(MaterialTheme.shapes.small)
            .background(c.card)
            .padding(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                dp.date, style = MaterialTheme.typography.labelMedium, color = c.text,
                modifier = Modifier.weight(1f)
            )
            Text(
                dailyTimeText(dp), style = MaterialTheme.typography.labelSmall, color = c.textHint
            )
        }
        if (dp.content.isNotBlank()) {
            Text(
                dp.content, style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
            )
        }
    }
}

private fun goalDateText(ts: Long): String {
    if (ts <= 0) return ""
    return formatDateTime(ts)
}

private fun dailyTimeText(plan: DailyPlan): String {
    if (plan.startMillis <= 0L) return ""
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    return fmt.format(Date(plan.startMillis)) + "–" + fmt.format(Date(plan.endMillis))
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun GoalContentPreview() {
    MaterialTheme {
        GoalContent(
            state = GoalUiState(
                goals = listOf(
                    StudyGoal(
                        id = "goal-preview-1",
                        title = "掌握 Compose 布局",
                        course = "Android",
                        scene = "all",
                        period = GoalPeriod.WEEKLY,
                        minutesPerPeriod = 120,
                        note = "每天 30 分钟",
                        createdAt = 1_767_000_000_000L,
                        done = false
                    ),
                    StudyGoal(
                        id = "goal-preview-2",
                        title = "背完核心词汇",
                        course = "英语",
                        scene = StudyScene.AFTER_CLASS,
                        period = GoalPeriod.DAILY,
                        minutesPerPeriod = 30,
                        createdAt = 1_767_000_000_000L,
                        done = true
                    )
                ),
                plans = listOf(
                    StudyPlan(
                        id = "plan-preview-1",
                        goalId = "goal-preview-1",
                        goalTitle = "掌握 Compose 布局",
                        content = "第 1 天：Row / Column 约束；第 2 天：Modifier 顺序。",
                        generatedAt = 1_767_000_000_000L,
                        source = "cloud",
                        dailyPlans = listOf(
                            DailyPlan(date = "2026-12-28", content = "Row / Column 约束", startMillis = 1_767_000_000_000L, endMillis = 1_767_003_600_000L)
                        )
                    )
                ),
                calendarStatusByPlan = mapOf("plan-preview-1" to "未获得日历权限")
            ),
            draft = rememberGoalDraftState(),
            onAction = {},
            onRequestGenerate = {},
            onToggleDone = {},
            onRequestDeleteGoal = {},
            onToggleExpanded = {},
            onRequestAddPlanToCalendar = { _, _ -> },
            onDeletePlan = {}
        )
    }
}
