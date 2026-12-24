@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.flownote.learning.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.flownote.learning.model.CalendarSyncResult
import com.flownote.learning.model.CalendarSyncService
import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.DailyPlan
import com.flownote.learning.model.GoalPeriod
import com.flownote.learning.model.GoalPlanService
import com.flownote.learning.model.GoalStore
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.PlanResult
import com.flownote.learning.model.SceneUtil
import com.flownote.learning.model.StudyGoal
import com.flownote.learning.model.StudyPlan
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.emptyPlanResult
import com.flownote.learning.model.t
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun GoalPanelContent() {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val sessions = AppState.sessions
    val activeId = AppState.activeId
    val rev = AppState.rev
    val lang = AppState.language

    var goalItems by remember { mutableStateOf<List<StudyGoal>>(emptyList()) }
    var goalPlans by remember { mutableStateOf<List<StudyPlan>>(emptyList()) }
    var goalShowAdd by remember { mutableStateOf(false) }
    var goalTitle by remember { mutableStateOf("") }
    var goalCourse by remember { mutableStateOf("") }
    var goalPeriod by remember { mutableStateOf(GoalPeriod.WEEKLY) }
    var goalScene by remember { mutableStateOf("all") }
    var goalMinutes by remember { mutableStateOf("120") }
    var goalNote by remember { mutableStateOf("") }
    var goalBusyId by remember { mutableStateOf("") }
    var goalResult by remember { mutableStateOf(emptyPlanResult()) }
    var goalResultGoalId by remember { mutableStateOf("") }
    var goalExpandedId by remember { mutableStateOf("") }
    var planDeletingId by remember { mutableStateOf("") }
    var pendingCalendarGoal by remember { mutableStateOf<StudyGoal?>(null) }
    var pendingAddPlan by remember { mutableStateOf<StudyPlan?>(null) }
    var calendarConfirmGoal by remember { mutableStateOf<StudyGoal?>(null) }
    var calendarBusyPlanId by remember { mutableStateOf("") }
    var calendarStatusByPlan by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var removeTarget by remember { mutableStateOf<StudyGoal?>(null) }
    var adding by remember { mutableStateOf(false) }
    val goalSeq = remember { intArrayOf(0) }
    var goalCancelKey by remember { mutableStateOf("") }

    suspend fun loadGoals() {
        goalItems = GoalStore.goals().reversed()
        goalPlans = GoalStore.plans()
    }

    fun currentCourse(): String {
        return sessions.firstOrNull { it.id == activeId }?.course ?: sessions.firstOrNull()?.course ?: ""
    }

    val plansByGoal = remember(goalPlans) {
        goalPlans.groupBy { it.goalId }.mapValues { entry -> entry.value.sortedByDescending { it.generatedAt } }
    }

    fun plansOf(goalId: String): List<StudyPlan> = plansByGoal[goalId].orEmpty()

    fun dateText(ts: Long): String {
        if (ts <= 0) return ""
        return com.flownote.learning.model.formatDateTime(ts)
    }

    fun addGoal() {
        if (adding) return
        if (goalTitle.trim().isEmpty()) {
            toast(t("请填写目标名称"))
            return
        }
        val rawMinutes = goalMinutes.trim()
        if (!Regex("^\\d+$").matches(rawMinutes)) {
            toast(t("每周期投入分钟数需为 10~2000 的整数"))
            return
        }
        val minutes = rawMinutes.toIntOrNull()
        if (minutes == null || minutes < 10 || minutes > 2000) {
            toast(t("每周期投入分钟数需为 10~2000 的整数"))
            return
        }
        adding = true
        AppState.scope.launch {
            try {
                val goal = StudyGoal(
                    id = "goal-" + System.currentTimeMillis() + "-" + (0..999).random(),
                    title = goalTitle.trim(),
                    course = if (goalCourse.trim().isNotEmpty()) goalCourse.trim() else currentCourse(),
                    scene = goalScene,
                    period = goalPeriod,
                    minutesPerPeriod = minutes,
                    note = goalNote.trim(),
                    createdAt = System.currentTimeMillis(),
                    done = false
                )
                if (!GoalStore.addGoal(goal)) {
                    toast(t("目标保存失败，请重试"))
                    return@launch
                }
                goalTitle = ""
                goalCourse = ""
                goalNote = ""
                goalShowAdd = false
                loadGoals()
            } finally {
                adding = false
            }
        }
    }

    fun toggleDone(goal: StudyGoal) {
        AppState.scope.launch {
            val ok = GoalStore.updateGoal(goal.copy(done = !goal.done))
            if (!ok) toast(t("目标保存失败，请重试"))
            loadGoals()
        }
    }

    fun removeGoal(id: String) {
        AppState.scope.launch {
            if (goalBusyId == id) {
                goalSeq[0]++
                CloudLLMService.cancel(goalCancelKey)
                goalBusyId = ""
            }
            val removed = GoalStore.removeGoal(id)
            if (!removed) {
                toast(t("目标删除失败，请重试"))
                loadGoals()
                return@launch
            }
            if (goalExpandedId == id) goalExpandedId = ""
            loadGoals()
        }
    }

    fun removePlan(plan: StudyPlan) {
        if (planDeletingId.isNotEmpty()) return
        planDeletingId = plan.id
        AppState.scope.launch {
            try {
                val ok = GoalStore.removePlan(plan.id)
                if (!ok) toast(t("计划删除失败，请重试"))
                calendarStatusByPlan = calendarStatusByPlan - plan.id
                loadGoals()
            } finally {
                planDeletingId = ""
            }
        }
    }

    fun applyCalendarResult(planId: String, result: CalendarSyncResult) {
        if (result.ok) {
            calendarStatusByPlan = calendarStatusByPlan - planId
            toast(result.message.ifEmpty { t("已加入系统日程：{0} 项", result.inserted.toString()) })
        } else {
            calendarStatusByPlan = calendarStatusByPlan + (planId to result.message)
            if (!result.noCalendar) toast(result.message)
        }
    }

    fun generate(goal: StudyGoal, calendarAllowed: Boolean, calendarSkipped: Boolean = false) {
        if (goalBusyId.isNotEmpty()) return
        val seq = goalSeq[0] + 1
        goalSeq[0] = seq
        val runKey = "goal-plan-$seq"
        goalCancelKey = runKey
        goalBusyId = goal.id
        goalResultGoalId = goal.id
        goalExpandedId = goal.id
        goalResult = emptyPlanResult()
        toast(t("正在结合画像生成计划…"))
        AppState.scope.launch {
            try {
                val config = LLMConfigService.load()
                if (seq != goalSeq[0]) return@launch
                val result: PlanResult = GoalPlanService.generate(goal, AppState.sessions, config, runKey)
                if (seq != goalSeq[0]) return@launch
                goalResult = result
                loadGoals()
                if (result.ok && seq == goalSeq[0]) {
                    val plan = result.plan
                    val dailyPlans = plan?.dailyPlans.orEmpty()
                    if (plan != null && dailyPlans.isNotEmpty()) {
                        if (calendarAllowed) {
                            val sync = CalendarSyncService.addDailyPlans(context.applicationContext, goal.title, dailyPlans)
                            applyCalendarResult(plan.id, sync)
                        } else if (!calendarSkipped) {
                            val denied = t("未获得日历权限，仅生成计划，未写入系统日程")
                            calendarStatusByPlan = calendarStatusByPlan + (plan.id to denied)
                            toast(denied)
                        }
                    }
                }
            } catch (e: Exception) {
                if (seq != goalSeq[0]) return@launch
                val failed = emptyPlanResult()
                failed.error = t("生成失败，请重试")
                goalResult = failed
            } finally {
                if (seq == goalSeq[0]) goalBusyId = ""
            }
        }
    }

    fun addPlanToCalendar(goal: StudyGoal, plan: StudyPlan, calendarAllowed: Boolean) {
        if (calendarBusyPlanId.isNotEmpty()) return
        if (!calendarAllowed) {
            calendarStatusByPlan = calendarStatusByPlan + (plan.id to t("未获得日历权限"))
            return
        }
        calendarBusyPlanId = plan.id
        AppState.scope.launch {
            try {
                val dailyPlans = if (plan.dailyPlans.isNotEmpty()) plan.dailyPlans
                else GoalPlanService.buildDailyPlans(goal, plan.content)
                if (dailyPlans.isEmpty()) {
                    calendarStatusByPlan = calendarStatusByPlan + (plan.id to t("没有可加入日程的每日计划"))
                    return@launch
                }
                val sync = CalendarSyncService.addDailyPlans(
                    context.applicationContext,
                    goal.title.ifEmpty { plan.goalTitle },
                    dailyPlans
                )
                applyCalendarResult(plan.id, sync)
            } catch (e: Exception) {
                calendarStatusByPlan = calendarStatusByPlan + (plan.id to t("加入系统日程失败，请重试"))
            } finally {
                calendarBusyPlanId = ""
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
            addPlanToCalendar(targetGoal, targetPlan, granted)
        } else if (targetGoal != null) {
            generate(targetGoal, granted)
        }
    }

    fun hasCalendarPermission(): Boolean = ContextCompat.checkSelfPermission(
        context, Manifest.permission.WRITE_CALENDAR
    ) == PackageManager.PERMISSION_GRANTED && ContextCompat.checkSelfPermission(
        context, Manifest.permission.READ_CALENDAR
    ) == PackageManager.PERMISSION_GRANTED

    fun requestGenerate(goal: StudyGoal) {
        if (goalBusyId.isNotEmpty()) return
        calendarConfirmGoal = goal
    }

    fun requestAddPlanToCalendar(goal: StudyGoal, plan: StudyPlan) {
        if (calendarBusyPlanId.isNotEmpty()) return
        if (hasCalendarPermission()) {
            addPlanToCalendar(goal, plan, true)
        } else {
            pendingCalendarGoal = goal
            pendingAddPlan = plan
            calendarPermissionLauncher.launch(
                arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
            )
        }
    }

    fun dailyTimeText(plan: DailyPlan): String {
        if (plan.startMillis <= 0L) return ""
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        return fmt.format(Date(plan.startMillis)) + "–" + fmt.format(Date(plan.endMillis))
    }

    LaunchedEffect(rev, AppState.dataRev) { loadGoals() }

    DisposableEffect(Unit) {
        onDispose {
            goalSeq[0]++
            CloudLLMService.cancel(goalCancelKey)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Text(t("我的目标（") + goalItems.size + "）", style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
            FlowButton(
                if (goalShowAdd) t("收起") else t("+ 新目标"), { goalShowAdd = !goalShowAdd },
                height = 32.dp, bg = c.primaryLight, fg = c.onPrimaryLight, horizontalPadding = 12.dp
            )
        }

        AnimatedVisibility(
            visible = goalShowAdd,
            enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
            exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
        ) {
            CardBox(modifier = Modifier.padding(bottom = 12.dp)) {
                FlowTextField(goalTitle, { goalTitle = it }, placeholder = t("目标，例如：掌握定积分的应用"), minHeight = 40.dp, fontSize = 12)
                Spacer(Modifier.height(6.dp))
                FlowTextField(goalCourse, { goalCourse = it }, placeholder = t("科目（留空用当前会话课程）"), minHeight = 40.dp, fontSize = 12)
                Text(t("周期"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowSegmented(
                    options = listOf(t("每天") to GoalPeriod.DAILY, t("每周") to GoalPeriod.WEEKLY, t("每月") to GoalPeriod.MONTHLY),
                    selected = goalPeriod,
                    onSelect = { goalPeriod = it }
                )
                Text(t("场景"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowSegmented(
                    options = listOf(t("不限") to "all", t("课堂") to StudyScene.IN_CLASS, t("课下") to StudyScene.AFTER_CLASS),
                    selected = goalScene,
                    onSelect = { goalScene = it }
                )
                Spacer(Modifier.height(8.dp))
                FlowTextField(
                    goalMinutes, { goalMinutes = it }, placeholder = t("每周期可投入分钟数"),
                    minHeight = 40.dp, fontSize = 12, keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                )
                Spacer(Modifier.height(6.dp))
                FlowTextField(goalNote, { goalNote = it }, placeholder = t("补充要求（可选）"), minHeight = 40.dp, fontSize = 12)
                Spacer(Modifier.height(12.dp))
                FlowButton(t("保存目标"), { addGoal() }, modifier = Modifier.fillMaxWidth(), height = 40.dp, bold = true)
            }
        }

        if (goalItems.isEmpty()) {
            Text(
                t("还没有目标，点「+ 新目标」添加"), style = MaterialTheme.typography.bodySmall, color = c.textHint,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
            )
        }

        AnimatedPlacementColumn(items = goalItems, keyOf = { it.id }) { goal ->
            val expanded = goalExpandedId == goal.id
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
                        (if (goal.scene == "all") t("课堂内+课下") else SceneUtil.label(goal.scene)) +
                        t(" · 每周期 ") + goal.minutesPerPeriod + t(" 分钟"),
                    style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                )
                if (goal.note.isNotEmpty()) {
                    Text(t("备注：") + goal.note, style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    FlowButton(
                        if (goalBusyId == goal.id) t("生成中…") else t("按画像生成计划"),
                        { haptics.tick(); requestGenerate(goal) },
                        modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                        bg = c.primaryLight, fg = c.onPrimaryLight,
                        enabled = goalBusyId.isEmpty()
                    )
                    Spacer(Modifier.width(6.dp))
                    FlowButton(
                        if (goal.done) t("标记未完成") else t("标记完成"),
                        { haptics.confirm(); toggleDone(goal) },
                        modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                        bg = c.primaryLight, fg = c.onPrimaryLight
                    )
                    Spacer(Modifier.width(6.dp))
                    FlowButton(
                        t("删除"),
                        { haptics.reject(); removeTarget = goal },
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
                        if (goalResultGoalId == goal.id && goalResult.error.isNotEmpty()) {
                            Text(goalResult.error, style = MaterialTheme.typography.labelSmall, color = c.danger, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
                        }
                        val plans = plansOf(goal.id)
                        for (p in plans) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(c.inputBg)
                                    .padding(12.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        p.source.ifEmpty { if (p.degraded) t("本地排期算法") else t("云端生成") },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (p.degraded) c.warning else c.primary, modifier = Modifier.weight(1f)
                                    )
                                    Text(dateText(p.generatedAt), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                                }
                                Text(p.content, style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                                if (p.dailyPlans.isNotEmpty()) {
                                    Text(
                                        t("每日计划"),
                                        style = MaterialTheme.typography.labelMedium, color = c.primary,
                                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                                    )
                                    for (dp in p.dailyPlans) {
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
                                }
                                if (p.citation.isNotEmpty()) {
                                    Text(p.citation, style = MaterialTheme.typography.labelSmall, color = c.accent, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                                }
                                FlowButton(
                                    if (calendarBusyPlanId == p.id) t("添加中…") else t("添加到日历"),
                                    { haptics.tick(); requestAddPlanToCalendar(goal, p) },
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    height = 34.dp, fontSize = 11, horizontalPadding = 10.dp,
                                    bg = c.accentLight, fg = c.onAccentLight,
                                    enabled = calendarBusyPlanId.isEmpty()
                                )
                                val calendarStatus = calendarStatusByPlan[p.id]
                                if (!calendarStatus.isNullOrEmpty()) {
                                    Text(
                                        calendarStatus,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = c.danger,
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                                    )
                                }
                                FlowButton(
                                    t("删除此计划"),
                                    { haptics.reject(); removePlan(p) },
                                    modifier = Modifier.padding(top = 8.dp),
                                    height = 32.dp, fontSize = 11, horizontalPadding = 10.dp,
                                    bg = c.dangerLight, fg = c.onDangerLight,
                                    enabled = planDeletingId != p.id,
                                    icon = Icons.Rounded.Delete, iconSize = 14.dp
                                )
                            }
                        }
                        if (plans.isEmpty()) {
                            Text(t("暂无计划，点上方按钮生成。"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
                if (plansOf(goal.id).isNotEmpty()) {
                    FlowButton(
                        if (expanded) t("收起计划单") else t("查看已有 ") + plansOf(goal.id).size + t(" 份计划"),
                        { haptics.tick(); goalExpandedId = if (expanded) "" else goal.id },
                        modifier = Modifier.padding(top = 8.dp), height = 28.dp, radius = 8.dp,
                        bg = c.primaryLight, fg = c.onPrimaryLight, fontSize = 11, horizontalPadding = 10.dp,
                        icon = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, iconSize = 13.dp
                    )
                }
            }
        }
    }

    calendarConfirmGoal?.let { target ->
        FlowDialog(
            title = t("添加到系统日历"),
            message = t("是否将本次生成的每日计划添加到系统日历？"),
            confirmText = t("是"),
            onConfirm = {
                calendarConfirmGoal = null
                if (hasCalendarPermission()) {
                    generate(target, true)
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
                generate(target, false, calendarSkipped = true)
            },
            dismissText = t("否")
        )
    }

    removeTarget?.let { goal ->
        FlowDialog(
            title = t("删除目标"),
            message = t("删除「") + goal.title + t("」将同时移除它的历史计划，确定删除吗？"),
            confirmText = t("删除"),
            onConfirm = {
                removeTarget = null
                removeGoal(goal.id)
            },
            onDismiss = { removeTarget = null },
            dismissText = t("取消"),
            danger = true
        )
    }
}
