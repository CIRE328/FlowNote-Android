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
import androidx.compose.runtime.collectAsState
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
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.R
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
    val vm: FlowNoteViewModel = viewModel()
    val sessions by vm.sessions.collectAsState()
    val activeId by vm.activeId.collectAsState()
    val rev by vm.rev.collectAsState()
    val dataRev by vm.dataRev.collectAsState()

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
            toast(t(R.string.goal_please_enter_a_goal_name))
            return
        }
        val rawMinutes = goalMinutes.trim()
        if (!Regex("^\\d+$").matches(rawMinutes)) {
            toast(t(R.string.goal_minutes_per_period_must_be_an_integer_be))
            return
        }
        val minutes = rawMinutes.toIntOrNull()
        if (minutes == null || minutes < 10 || minutes > 2000) {
            toast(t(R.string.goal_minutes_per_period_must_be_an_integer_be))
            return
        }
        adding = true
        vm.viewModelScope.launch {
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
                    toast(t(R.string.goal_failed_to_save_goal_please_try_again))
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
        vm.viewModelScope.launch {
            val ok = GoalStore.updateGoal(goal.copy(done = !goal.done))
            if (!ok) toast(t(R.string.goal_failed_to_save_goal_please_try_again))
            loadGoals()
        }
    }

    fun removeGoal(id: String) {
        vm.viewModelScope.launch {
            if (goalBusyId == id) {
                goalSeq[0]++
                CloudLLMService.cancel(goalCancelKey)
                goalBusyId = ""
            }
            val removed = GoalStore.removeGoal(id)
            if (!removed) {
                toast(t(R.string.goal_failed_to_delete_goal_please_try_again))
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
        vm.viewModelScope.launch {
            try {
                val ok = GoalStore.removePlan(plan.id)
                if (!ok) toast(t(R.string.goal_failed_to_delete_plan_please_retry))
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
            toast(result.message.ifEmpty { t(R.string.calendarsync_added_to_system_calendar_0_events, result.inserted.toString()) })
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
        toast(t(R.string.goal_generating_a_plan_with_your_profile))
        vm.viewModelScope.launch {
            try {
                val config = LLMConfigService.load()
                if (seq != goalSeq[0]) return@launch
                val result: PlanResult = GoalPlanService.generate(goal, vm.sessions.value, config, runKey)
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
                            val denied = t(R.string.goal_calendar_permission_not_granted_plan_gen)
                            calendarStatusByPlan = calendarStatusByPlan + (plan.id to denied)
                            toast(denied)
                        }
                    }
                }
            } catch (e: Exception) {
                if (seq != goalSeq[0]) return@launch
                val failed = emptyPlanResult()
                failed.error = t(R.string.goal_generation_failed_please_retry)
                goalResult = failed
            } finally {
                if (seq == goalSeq[0]) goalBusyId = ""
            }
        }
    }

    fun addPlanToCalendar(goal: StudyGoal, plan: StudyPlan, calendarAllowed: Boolean) {
        if (calendarBusyPlanId.isNotEmpty()) return
        if (!calendarAllowed) {
            calendarStatusByPlan = calendarStatusByPlan + (plan.id to t(R.string.calendarsync_calendar_permission_not_granted))
            return
        }
        calendarBusyPlanId = plan.id
        vm.viewModelScope.launch {
            try {
                val dailyPlans = if (plan.dailyPlans.isNotEmpty()) plan.dailyPlans
                else GoalPlanService.buildDailyPlans(goal, plan.content)
                if (dailyPlans.isEmpty()) {
                    calendarStatusByPlan = calendarStatusByPlan + (plan.id to t(R.string.calendarsync_no_daily_plans_to_add_to_the_calendar))
                    return@launch
                }
                val sync = CalendarSyncService.addDailyPlans(
                    context.applicationContext,
                    goal.title.ifEmpty { plan.goalTitle },
                    dailyPlans
                )
                applyCalendarResult(plan.id, sync)
            } catch (e: Exception) {
                calendarStatusByPlan = calendarStatusByPlan + (plan.id to t(R.string.calendarsync_failed_to_add_to_system_calendar_please))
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

    LaunchedEffect(rev, dataRev) { loadGoals() }

    DisposableEffect(Unit) {
        onDispose {
            goalSeq[0]++
            CloudLLMService.cancel(goalCancelKey)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Text(t(R.string.goal_my_goals) + goalItems.size + "）", style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
            FlowButton(
                if (goalShowAdd) t(R.string.apppanels_collapse) else t(R.string.goal_new_goal), { goalShowAdd = !goalShowAdd },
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
                FlowTextField(goalTitle, { goalTitle = it }, placeholder = t(R.string.goal_goal_e_g_master_the_application_of_defin), minHeight = 40.dp, fontSize = 12)
                Spacer(Modifier.height(6.dp))
                FlowTextField(goalCourse, { goalCourse = it }, placeholder = t(R.string.goal_subject_leave_blank_for_current_session), minHeight = 40.dp, fontSize = 12)
                Text(t(R.string.goal_cycle), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowSegmented(
                    options = listOf(t(R.string.goal_daily) to GoalPeriod.DAILY, t(R.string.goal_weekly) to GoalPeriod.WEEKLY, t(R.string.goal_monthly) to GoalPeriod.MONTHLY),
                    selected = goalPeriod,
                    onSelect = { goalPeriod = it }
                )
                Text(t(R.string.capture_scene), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowSegmented(
                    options = listOf(t(R.string.goal_any) to "all", t(R.string.data_in_class) to StudyScene.IN_CLASS, t(R.string.data_after_class) to StudyScene.AFTER_CLASS),
                    selected = goalScene,
                    onSelect = { goalScene = it }
                )
                Spacer(Modifier.height(8.dp))
                FlowTextField(
                    goalMinutes, { goalMinutes = it }, placeholder = t(R.string.goal_minutes_per_cycle),
                    minHeight = 40.dp, fontSize = 12, keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                )
                Spacer(Modifier.height(6.dp))
                FlowTextField(goalNote, { goalNote = it }, placeholder = t(R.string.goal_additional_requirements_optional), minHeight = 40.dp, fontSize = 12)
                Spacer(Modifier.height(12.dp))
                FlowButton(t(R.string.goal_save_goal), { addGoal() }, modifier = Modifier.fillMaxWidth(), height = 40.dp, bold = true)
            }
        }

        if (goalItems.isEmpty()) {
            Text(
                t(R.string.goal_no_goals_yet_tap_new_goal_to_add_one), style = MaterialTheme.typography.bodySmall, color = c.textHint,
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
                        (if (goal.scene == "all") t(R.string.goal_in_class_after_class) else SceneUtil.label(goal.scene)) +
                        t(R.string.goalplan_per_cycle) + goal.minutesPerPeriod + t(R.string.goal_min),
                    style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                )
                if (goal.note.isNotEmpty()) {
                    Text(t(R.string.goal_note) + goal.note, style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    FlowButton(
                        if (goalBusyId == goal.id) t(R.string.goal_generating) else t(R.string.goal_generate_plan_by_profile),
                        { haptics.tick(); requestGenerate(goal) },
                        modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                        bg = c.primaryLight, fg = c.onPrimaryLight,
                        enabled = goalBusyId.isEmpty()
                    )
                    Spacer(Modifier.width(6.dp))
                    FlowButton(
                        if (goal.done) t(R.string.goal_mark_incomplete) else t(R.string.goal_mark_complete),
                        { haptics.confirm(); toggleDone(goal) },
                        modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                        bg = c.primaryLight, fg = c.onPrimaryLight
                    )
                    Spacer(Modifier.width(6.dp))
                    FlowButton(
                        t(R.string.capture_delete),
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
                                        p.source.ifEmpty { if (p.degraded) t(R.string.goalplan_local_scheduling_algorithm) else t(R.string.doubtdiscovery_cloud_generated) },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (p.degraded) c.warning else c.primary, modifier = Modifier.weight(1f)
                                    )
                                    Text(dateText(p.generatedAt), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                                }
                                Text(p.content, style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                                if (p.dailyPlans.isNotEmpty()) {
                                    Text(
                                        t(R.string.goal_daily_plans),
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
                                    if (calendarBusyPlanId == p.id) t(R.string.goal_adding) else t(R.string.goal_add_to_calendar),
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
                                    t(R.string.goal_delete_this_plan),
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
                            Text(t(R.string.goal_no_plans_yet_tap_the_button_above_to_gen), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
                if (plansOf(goal.id).isNotEmpty()) {
                    FlowButton(
                        if (expanded) t(R.string.goal_collapse_plans) else t(R.string.goal_view_existing) + plansOf(goal.id).size + t(R.string.goal_plans),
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
            title = t(R.string.goal_add_to_system_calendar),
            message = t(R.string.goal_add_this_generated_plan_s_daily_schedule),
            confirmText = t(R.string.goal_yes),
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
                removeGoal(goal.id)
            },
            onDismiss = { removeTarget = null },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }
}
