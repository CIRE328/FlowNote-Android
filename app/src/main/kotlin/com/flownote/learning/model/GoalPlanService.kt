package com.flownote.learning.model

import com.flownote.learning.R
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

private data class PlanTask(val title: String, val minutes: Int, val detail: String)

object GoalPlanService {
    suspend fun generate(
        goal: StudyGoal, sessions: List<StudySession>, config: LLMConfig, cancelKey: String = ""
    ): PlanResult {
        val profile = ProfileSnapshotStore.resolve(sessions)
        if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
            return PlanResult(ok = false, error = t(R.string.cloudllm_request_cancelled), cancelled = true)
        }
        val goalText = describeGoal(goal)
        val canCloud = LLMConfigService.isFeatureEnabled(config, LLM_FEATURE_GOAL_PLAN)
        if (!canCloud) {
            var reason = t(R.string.goalplan_cloud_call_for_goal_plans_is_turned)
            if (!config.enabled) reason = t(R.string.doubtdiscovery_cloud_llm_is_off)
            else if (!LLMConfigService.ready(config)) reason = t(R.string.doubtdiscovery_online_llm_is_not_configured_yet)
            val fallback = localSchedule(goal, sessions, profile, reason)
            if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
                return PlanResult(ok = false, error = t(R.string.cloudllm_request_cancelled), cancelled = true)
            }
            return persist(fallback)
        }
        val isCancelled = { cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey) }
        val searchQuery = (goal.title + " " + goal.course).trim()
        val search = WebSearchService.search(searchQuery, isCancelled)
        if (isCancelled()) return PlanResult(ok = false, error = t(R.string.cloudllm_request_cancelled), cancelled = true)
        val webContext = WebSearchService.toContext(search)
        val bundle = PromptBuilder.goalPlan(goalText, profile, webContext)
        val result = CloudLLMService.chat(bundle.messages, config, false, emptyList(), cancelKey)
        if (!result.ok) {
            if (result.cancelled || (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey))) {
                return PlanResult(ok = false, error = t(R.string.cloudllm_request_cancelled), cancelled = true)
            }
            val fallback = localSchedule(goal, sessions, profile, result.error)
            if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
                return PlanResult(ok = false, error = t(R.string.cloudllm_request_cancelled), cancelled = true)
            }
            return persist(fallback)
        }
        if (result.content.trim().isEmpty()) {
            val fallback = localSchedule(goal, sessions, profile, t(R.string.goalplan_cloud_returned_empty_content))
            if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
                return PlanResult(ok = false, error = t(R.string.cloudllm_request_cancelled), cancelled = true)
            }
            return persist(fallback)
        }
        if (!hasRequiredSections(result.content)) {
            val fallback = localSchedule(goal, sessions, profile, t(R.string.goalplan_the_cloud_plan_did_not_separate_the))
            if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
                return PlanResult(ok = false, error = t(R.string.cloudllm_request_cancelled), cancelled = true)
            }
            return persist(fallback)
        }
        if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
            return PlanResult(ok = false, error = t(R.string.cloudllm_request_cancelled), cancelled = true)
        }
        val now = System.currentTimeMillis()
        val plan = StudyPlan(
            id = "plan-" + now.toString(),
            goalId = goal.id,
            goalTitle = goal.title,
            content = result.content.trim(),
            generatedAt = now,
            source = t(R.string.doubtdiscovery_cloud_generated),
            degraded = false,
            citation = bundle.citation,
            usedDimensions = bundle.usedDimensions,
            webUsed = search.ok && search.hits.isNotEmpty(),
            dailyPlans = buildDailyPlans(goal, result.content.trim(), now)
        )
        val saved = GoalStore.addPlan(plan)
        if (!saved) {
            return PlanResult(ok = false, plan = null, source = t(R.string.doubtdiscovery_cloud_generated), degraded = false, error = t(R.string.goalplan_failed_to_save_plan_please_try_again))
        }
        return PlanResult(ok = true, plan = plan, source = t(R.string.doubtdiscovery_cloud_generated), degraded = false, error = "")
    }

    private fun hasRequiredSections(content: String): Boolean {
        val lower = content.lowercase()
        fun hasAny(markers: List<String>): Boolean =
            markers.any { it.isNotBlank() && lower.contains(it.lowercase()) }

        // 解析提示词统一要求保留 [In Class] / [After Class] 字面标记，中文基线使用【课堂内】/【课下】；
        // 同时兼容各语言界面的本地化场景词（data_*/profile_in_class 等资源已随翻译流水线覆盖全语言）。
        val inClass = hasAny(
            listOf(
                "课堂内", "in class", "in-class", "[in class]",
                t(R.string.data_in_class),
                t(R.string.profile_in_class)
            )
        )
        val afterClass = hasAny(
            listOf(
                "课下", "课后", "after class", "after-class", "[after class]",
                t(R.string.data_after_class),
                t(R.string.goalplan_in_class_and_after_class)
            )
        )
        return inClass && afterClass
    }

    private suspend fun persist(result: PlanResult): PlanResult {
        val plan = result.plan ?: return result
        val saved = GoalStore.addPlan(plan)
        if (!saved) {
            return PlanResult(ok = false, plan = null, source = result.source, degraded = result.degraded, error = t(R.string.goalplan_failed_to_save_plan_please_try_again))
        }
        return result
    }

    private fun describeGoal(goal: StudyGoal): String {
        val scene = if (goal.scene == "all") t(R.string.goalplan_cover_both_in_class_and_after_class) else t(R.string.goalplan_s_0_focused, SceneUtil.label(goal.scene))
        return t(R.string.goalplan_goal) + goal.title + t(R.string.goalplan_cycle) + GoalPeriod.label(goal.period) +
            t(R.string.goalplan_subject) + (if (goal.course.isNotEmpty()) goal.course else t(R.string.goalplan_unspecified)) +
            t(R.string.goalplan_minutes_per_cycle) + goal.minutesPerPeriod.toString() + t(R.string.goalplan_min_scene) + scene +
            (if (goal.note.isNotEmpty()) t(R.string.goalplan_additional_requirements) + goal.note else "")
    }

    private fun matchedSessions(goal: StudyGoal, sessions: List<StudySession>): List<StudySession> {
        val course = goal.course.trim()
        if (course.isEmpty()) return sessions
        val matched = sessions.filter { it.course.trim() == course }
        return if (matched.isNotEmpty()) matched else sessions
    }

    private fun allocate(weights: List<Int>, total: Int): List<Int> {
        val out = MutableList(weights.size) { 0 }
        if (total <= 0 || weights.isEmpty()) return out
        val activeIndices = weights.indices.filter { weights[it] > 0 }
        var weightSum = 0
        for (i in activeIndices) weightSum += weights[i]
        val activeCount = activeIndices.size
        if (activeCount == 0 || weightSum <= 0) return out
        if (total < activeCount) {
            val sortedIdx = activeIndices.sortedByDescending { weights[it] }
            for (k in 0 until total) out[sortedIdx[k]] = 1
            return out
        }
        val minEach = if (total >= activeCount * 5) 5 else 1
        val remaining = total - minEach * activeCount
        val fractional = DoubleArray(weights.size)
        val fracOrder = ArrayList<Int>()
        for (i in activeIndices) {
            out[i] = minEach
            fractional[i] = 0.0
        }
        for (i in weights.indices) {
            if (weights[i] <= 0) continue
            val raw = remaining.toDouble() * weights[i] / weightSum
            val floor = floor(raw).toInt()
            out[i] += floor
            fractional[i] = raw - floor
            fracOrder.add(i)
        }
        var used = 0
        for (i in activeIndices) used += out[i]
        fracOrder.sortByDescending { fractional[it] }
        var left = total - used
        var k = 0
        while (k < fracOrder.size && left > 0) {
            out[fracOrder[k]] += 1
            left--
            k++
        }
        return out
    }

    private fun weakSummary(profile: LearnerProfile): String {
        val parts = ArrayList<String>()
        for (d in profile.dimensions) {
            if (d.key == ProfileDim.WEAK) {
                for (s in d.slices) {
                    if (s.label != t(R.string.goalplan_directly_confirmed) && s.count > 0 && parts.size < 2) {
                        parts.add(s.label + " " + s.count.toString() + t(R.string.edgeskill_items))
                    }
                }
            }
        }
        return parts.joinToString(t(R.string.edgeskill_k641e74))
    }

    private fun masteryPending(profile: LearnerProfile): String {
        for (d in profile.dimensions) {
            if (d.key == ProfileDim.MASTERY) {
                val parts = ArrayList<String>()
                for (s in d.slices) {
                    if ((s.label.contains(t(R.string.goalplan_not_mastered)) || s.label.contains(t(R.string.data_needs_review))) && s.count > 0) {
                        parts.add(s.label + " " + s.count.toString() + t(R.string.goalplan_cards))
                    }
                }
                return parts.joinToString(t(R.string.edgeskill_k641e74))
            }
        }
        return ""
    }

    private suspend fun localSchedule(
        goal: StudyGoal, sessions: List<StudySession>, profile: LearnerProfile, reason: String
    ): PlanResult {
        val now = System.currentTimeMillis()
        val scoped = matchedSessions(goal, sessions)
        val schedules = ReviewScheduler.loadAll()
        var dueCount = 0
        var lapseCardCount = 0
        var lapseTotal = 0
        var lowEaseCount = 0
        val scopedNoteIds = HashSet<String>()
        for (s in scoped) for (n in s.notes) scopedNoteIds.add(n.id)
        val activeCards = ReviewCardStore.sync(sessions, now).filter { !it.resolved && it.sourceNoteId in scopedNoteIds }
        for (card in activeCards) {
            val sch = schedules[card.id]
            val dueAt = sch?.dueAt ?: 0L
            if (ReviewScheduler.isDue(dueAt, now)) dueCount++
            if (sch != null) {
                if (sch.lapses > 0) {
                    lapseCardCount++
                    lapseTotal += sch.lapses
                }
                if (sch.ease < 2.2) lowEaseCount++
            }
        }
        var unconfirmedCount = 0
        for (s in scoped) {
            for (note in s.notes) {
                if (note.verify != VerifyState.CONFIRMED && note.verify != VerifyState.CORRECTED) unconfirmedCount++
            }
        }
        val materials = MaterialStore.uploaded()
        val weekAgo = now - 7L * 24 * 60 * 60 * 1000
        val freshMaterials = materials.count { it.createdAt >= weekAgo }

        val totalMinutes = maxOf(10, goal.minutesPerPeriod)
        val includeIn = goal.scene != StudyScene.AFTER_CLASS
        val includeAfter = goal.scene != StudyScene.IN_CLASS
        var inRatio = 0.4
        if (goal.scene == StudyScene.IN_CLASS) inRatio = 1.0
        else if (goal.scene == StudyScene.AFTER_CLASS) inRatio = 0.0
        var inMinutes = (totalMinutes * inRatio).roundToInt()
        if (includeIn && includeAfter) {
            if (inMinutes < 5) inMinutes = 5
            if (totalMinutes - inMinutes < 5) inMinutes = totalMinutes - 5
            if (inMinutes < 5) inMinutes = 5
        }
        var afterMinutes = if (includeAfter) (if (includeIn) totalMinutes - inMinutes else totalMinutes) else 0
        if (includeIn && !includeAfter) inMinutes = totalMinutes

        val inAlloc = allocate(listOf(3, 2), inMinutes)
        val inTasks = listOf(
            PlanTask(t(R.string.goalplan_light_capture), inAlloc[0], t(R.string.goalplan_only_low_effort_capture_in_class)),
            PlanTask(t(R.string.goalplan_mark_doubt), inAlloc[1], t(R.string.goalplan_jot_down_or_mark_anything_unclear_for))
        )

        val hasDue = dueCount > 0
        val hasLapse = lapseCardCount > 0 || lowEaseCount > 0
        val hasUnconfirmed = unconfirmedCount > 0
        val hasReading = freshMaterials > 0
        val afterTasks = ArrayList<PlanTask>()
        if (!hasDue && !hasLapse && !hasUnconfirmed && !hasReading) {
            val baseAlloc = allocate(listOf(1, 1), afterMinutes)
            afterTasks.add(PlanTask(t(R.string.goalplan_review_confirmed_records), baseAlloc[0], t(R.string.goalplan_no_due_cards_lapses_or_unconfirmed)))
            afterTasks.add(PlanTask(t(R.string.goalplan_preview_or_add_materials), baseAlloc[1], t(R.string.goalplan_no_new_materials_in_the_library_read)))
        } else {
            val weights = listOf(
                if (hasDue) dueCount else 0,
                if (hasLapse) maxOf(lapseCardCount, lowEaseCount) else 0,
                if (hasUnconfirmed) unconfirmedCount else 0,
                if (hasReading) freshMaterials else 0
            )
            val alloc = allocate(weights, afterMinutes)
            if (hasDue) {
                afterTasks.add(
                    PlanTask(
                        t(R.string.goalplan_due_review), alloc[0],
                        tp(R.plurals.plural_cards_due_today, dueCount, dueCount.toString())
                    )
                )
            }
            if (hasLapse) {
                var detail = t(R.string.goalplan_redo_forgotten_cards)
                if (lapseCardCount > 0) detail += t(R.string.goalplan_s_0_cards_forgotten_1_times, lapseCardCount.toString(), lapseTotal.toString())
                if (lowEaseCount > 0) {
                    detail += (if (lapseCardCount > 0) t(R.string.documentparse_kd01594) else "") +
                        t(R.string.goalplan_s_0_cards_with_ease_factor_below_2_2, lowEaseCount.toString())
                }
                detail += t(R.string.goalplan_review_the_original_for_each_card_and)
                afterTasks.add(PlanTask(t(R.string.goalplan_lapsed_doubts), alloc[1], detail))
            }
            if (hasUnconfirmed) {
                afterTasks.add(
                    PlanTask(
                        t(R.string.goalplan_unconfirmed_items), alloc[2],
                        t(R.string.goalplan_check_the_unconfirmed_to_confirm_records, unconfirmedCount.toString())
                    )
                )
            }
            if (hasReading) {
                afterTasks.add(
                    PlanTask(
                        t(R.string.goalplan_read_new_materials), alloc[3],
                        tp(R.plurals.plural_materials_recent, freshMaterials, freshMaterials.toString())
                    )
                )
            }
        }

        val period = GoalPeriod.label(goal.period)
        val course = if (goal.course.isNotEmpty()) goal.course else t(R.string.goalplan_current_course)
        val sceneText = if (goal.scene == "all") t(R.string.goalplan_in_class_and_after_class) else SceneUtil.label(goal.scene)
        val weakText = weakSummary(profile)
        val masteryText = masteryPending(profile)
        val lines = ArrayList<String>()
        lines.add(t(R.string.goalplan_local_scheduling_algorithm_deterministic))
        lines.add(t(R.string.goalplan_reason_the_schedule_below_is_based, reason))
        lines.add("")
        lines.add(
            t(R.string.goalplan_goal) + goal.title + t(R.string.punct_paren_open) + course + " · " + period + t(R.string.goalplan_scene) + sceneText +
                t(R.string.goalplan_per_cycle) + totalMinutes.toString() + t(R.string.goalplan_min) + t(R.string.punct_paren_close)
        )
        lines.add(
            t(R.string.goalplan_schedule_basis_due_today) + dueCount.toString() + t(R.string.goalplan_cards_forgotten_cards) +
                lapseCardCount.toString() + t(R.string.goalplan_cards_forgotten) + lapseTotal.toString() +
                t(R.string.goalplan_times_low_ease_factor_cards) + lowEaseCount.toString() + t(R.string.goalplan_cards_unconfirmed_notes) +
                unconfirmedCount.toString() + t(R.string.goalplan_items_new_materials_in_last_7_days) + freshMaterials.toString() + t(R.string.goalplan_items)
        )
        lines.add(
            t(R.string.goalplan_profile_reference_weak_areas) + (if (weakText.isNotEmpty()) weakText else t(R.string.goalplan_no_statistics)) +
                (if (masteryText.isNotEmpty()) t(R.string.goalplan_mastery_to_consolidate) + masteryText else "")
        )
        if (includeIn) {
            lines.add("")
            lines.add(t(R.string.goalplan_in_class_0_min, inMinutes.toString()))
            for (i in inTasks.indices) {
                val task = inTasks[i]
                lines.add(
                    t(
                        R.string.goalplan_numbered_task,
                        (i + 1).toString(),
                        task.title + t(R.string.goalplan_k01ac3c) + task.minutes.toString() + t(R.string.goalplan_min_2) + task.detail
                    )
                )
            }
        }
        if (includeAfter) {
            lines.add("")
            lines.add(t(R.string.goalplan_after_class_0_min, afterMinutes.toString()))
            for (i in afterTasks.indices) {
                val task = afterTasks[i]
                lines.add(
                    t(
                        R.string.goalplan_numbered_task,
                        (i + 1).toString(),
                        task.title + t(R.string.goalplan_k01ac3c) + task.minutes.toString() + t(R.string.goalplan_min_2) + task.detail
                    )
                )
            }
        }
        lines.add("")
        lines.add(t(R.string.goalplan_note_the_above_is_an_explainable))
        val source = t(R.string.goalplan_local_scheduling_algorithm)
        val localDims = listOf(ProfileDim.COURSE, ProfileDim.SCENE, ProfileDim.WEAK, ProfileDim.MASTERY)
        val plan = StudyPlan(
            id = "plan-local-" + now.toString(),
            goalId = goal.id,
            goalTitle = goal.title,
            content = lines.joinToString("\n"),
            generatedAt = now,
            source = source,
            degraded = true,
            citation = PromptBuilder.citation(localDims),
            usedDimensions = localDims,
            webUsed = false,
            dailyPlans = buildDailyPlans(goal, lines.joinToString("\n"), now)
        )
        return PlanResult(
            ok = true, plan = plan, source = source, degraded = true,
            error = t(R.string.doubtdiscovery_cloud_not_involved) + reason
        )
    }

    /** 从计划正文提取任务条目，生成未来 7 天的每日计划（含建议时段），供展示与系统日程使用。 */
    fun buildDailyPlans(goal: StudyGoal, planContent: String, now: Long = System.currentTimeMillis(), days: Int = 7): List<DailyPlan> {
        if (days <= 0) return emptyList()
        val tasks = extractPlanTasks(planContent, goal)
        val periodDays = when (goal.period) {
            GoalPeriod.DAILY -> 1
            GoalPeriod.MONTHLY -> 30
            else -> 7
        }
        val dailyMinutes = maxOf(10, (goal.minutesPerPeriod.toDouble() / periodDays).roundToInt())
            .coerceAtMost(240)
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        val hour = if (goal.scene == StudyScene.IN_CLASS) 10 else 19
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, if (hour == 19) 30 else 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val out = ArrayList<DailyPlan>()
        for (d in 0 until days) {
            if (d > 0) cal.add(Calendar.DAY_OF_YEAR, 1)
            val start = cal.timeInMillis
            val end = start + dailyMinutes * 60_000L
            val picked = ArrayList<String>()
            val take = minOf(2, tasks.size)
            for (k in 0 until take) picked.add(tasks[(d + k) % tasks.size])
            if (picked.isEmpty()) picked.add(t(R.string.goalplan_review_key_points_related_to_0, goal.title))
            val content = picked.withIndex().joinToString("\n") { (i, task) ->
                t(R.string.goalplan_numbered_task, (i + 1).toString(), task)
            }
            out.add(
                DailyPlan(
                    date = dateFmt.format(Date(start)),
                    title = t(R.string.goalplan_daily_plan_day_0, (d + 1).toString()),
                    content = content,
                    startMillis = start,
                    endMillis = end
                )
            )
        }
        return out
    }

    private fun extractPlanTasks(content: String, goal: StudyGoal): List<String> {
        val numbered = Regex("^\\s*(?:\\d+[.、)）]|[-*•])\\s*(.+)$")
        val out = ArrayList<String>()
        for (raw in content.lines()) {
            val m = numbered.find(raw.trim()) ?: continue
            var task = m.groupValues[1].replace("**", "").trim()
            if (task.length > 100) task = task.take(100) + "…"
            if (task.isNotEmpty()) out.add(task)
            if (out.size >= 10) break
        }
        if (out.isEmpty()) {
            out.add(t(R.string.goalplan_review_key_points_related_to_0, goal.title))
            if (goal.course.isNotBlank()) out.add(t(R.string.goalplan_organize_0_course_notes_and_practice, goal.course))
            else out.add(t(R.string.goalplan_organize_today_s_notes_and_complete))
            out.add(t(R.string.goalplan_review_mistakes_and_weak_areas))
        }
        return out
    }
}
