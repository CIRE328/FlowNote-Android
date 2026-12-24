package com.flownote.learning.model

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class PlanTask(val title: String, val minutes: Int, val detail: String)

object GoalPlanService {
    suspend fun generate(
        goal: StudyGoal, sessions: List<StudySession>, config: LLMConfig, cancelKey: String = ""
    ): PlanResult {
        val profile = ProfileSnapshotStore.resolve(sessions)
        if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
            return PlanResult(ok = false, error = t("请求已取消"), cancelled = true)
        }
        val goalText = describeGoal(goal)
        val canCloud = LLMConfigService.isFeatureEnabled(config, LLM_FEATURE_GOAL_PLAN)
        if (!canCloud) {
            var reason = t("目标与学习计划的云端调用已在详细功能设置中关闭")
            if (!config.enabled) reason = t("云端大模型已关闭")
            else if (!LLMConfigService.ready(config)) reason = t("在线大模型尚未配置好")
            val fallback = localSchedule(goal, sessions, profile, reason)
            if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
                return PlanResult(ok = false, error = t("请求已取消"), cancelled = true)
            }
            return persist(fallback)
        }
        val isCancelled = { cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey) }
        val searchQuery = (goal.title + " " + goal.course).trim()
        val search = WebSearchService.search(searchQuery, isCancelled)
        if (isCancelled()) return PlanResult(ok = false, error = t("请求已取消"), cancelled = true)
        val webContext = WebSearchService.toContext(search)
        val bundle = PromptBuilder.goalPlan(goalText, profile, webContext)
        val result = CloudLLMService.chat(bundle.messages, config, false, emptyList(), cancelKey)
        if (!result.ok) {
            if (result.cancelled || (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey))) {
                return PlanResult(ok = false, error = t("请求已取消"), cancelled = true)
            }
            val fallback = localSchedule(goal, sessions, profile, result.error)
            if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
                return PlanResult(ok = false, error = t("请求已取消"), cancelled = true)
            }
            return persist(fallback)
        }
        if (result.content.trim().isEmpty()) {
            val fallback = localSchedule(goal, sessions, profile, t("云端返回内容为空"))
            if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
                return PlanResult(ok = false, error = t("请求已取消"), cancelled = true)
            }
            return persist(fallback)
        }
        if (!hasRequiredSections(result.content)) {
            val fallback = localSchedule(goal, sessions, profile, t("云端计划未区分「课堂内」与「课下」两个小节"))
            if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
                return PlanResult(ok = false, error = t("请求已取消"), cancelled = true)
            }
            return persist(fallback)
        }
        if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
            return PlanResult(ok = false, error = t("请求已取消"), cancelled = true)
        }
        val now = System.currentTimeMillis()
        val plan = StudyPlan(
            id = "plan-" + now.toString(),
            goalId = goal.id,
            goalTitle = goal.title,
            content = result.content.trim(),
            generatedAt = now,
            source = t("云端生成"),
            degraded = false,
            citation = bundle.citation,
            usedDimensions = bundle.usedDimensions,
            webUsed = search.ok && search.hits.isNotEmpty(),
            dailyPlans = buildDailyPlans(goal, result.content.trim(), now)
        )
        val saved = GoalStore.addPlan(plan)
        if (!saved) {
            return PlanResult(ok = false, plan = null, source = t("云端生成"), degraded = false, error = t("计划保存失败，请重试"))
        }
        return PlanResult(ok = true, plan = plan, source = t("云端生成"), degraded = false, error = "")
    }

    private fun hasRequiredSections(content: String): Boolean {
        val lower = content.lowercase()
        val inClass = content.contains("课堂内") || lower.contains("in class") || lower.contains("in-class")
        val afterClass = content.contains("课下") || content.contains("课后") ||
            lower.contains("after class") || lower.contains("after-class")
        return inClass && afterClass
    }

    private suspend fun persist(result: PlanResult): PlanResult {
        val plan = result.plan ?: return result
        val saved = GoalStore.addPlan(plan)
        if (!saved) {
            return PlanResult(ok = false, plan = null, source = result.source, degraded = result.degraded, error = t("计划保存失败，请重试"))
        }
        return result
    }

    private fun describeGoal(goal: StudyGoal): String {
        val scene = if (goal.scene == "all") t("课堂内与课下都要覆盖") else t("{0}为主", SceneUtil.label(goal.scene))
        return t("目标：") + goal.title + t("；周期：") + GoalPeriod.label(goal.period) +
            t("；科目：") + (if (goal.course.isNotEmpty()) goal.course else t("未指定")) +
            t("；每周期可投入 ") + goal.minutesPerPeriod.toString() + t(" 分钟；场景：") + scene +
            (if (goal.note.isNotEmpty()) t("；补充要求：") + goal.note else "")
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
            val floor = Math.floor(raw).toInt()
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
                    if (s.label != t("直接确认") && s.count > 0 && parts.size < 2) {
                        parts.add(s.label + " " + s.count.toString() + t(" 条"))
                    }
                }
            }
        }
        return parts.joinToString(t("、"))
    }

    private fun masteryPending(profile: LearnerProfile): String {
        for (d in profile.dimensions) {
            if (d.key == ProfileDim.MASTERY) {
                val parts = ArrayList<String>()
                for (s in d.slices) {
                    if ((s.label.contains(t("未掌握")) || s.label.contains(t("需巩固"))) && s.count > 0) {
                        parts.add(s.label + " " + s.count.toString() + t(" 张"))
                    }
                }
                return parts.joinToString(t("、"))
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

        val totalMinutes = Math.max(10, goal.minutesPerPeriod)
        val includeIn = goal.scene != StudyScene.AFTER_CLASS
        val includeAfter = goal.scene != StudyScene.IN_CLASS
        var inRatio = 0.4
        if (goal.scene == StudyScene.IN_CLASS) inRatio = 1.0
        else if (goal.scene == StudyScene.AFTER_CLASS) inRatio = 0.0
        var inMinutes = Math.round(totalMinutes * inRatio).toInt()
        if (includeIn && includeAfter) {
            if (inMinutes < 5) inMinutes = 5
            if (totalMinutes - inMinutes < 5) inMinutes = totalMinutes - 5
            if (inMinutes < 5) inMinutes = 5
        }
        var afterMinutes = if (includeAfter) (if (includeIn) totalMinutes - inMinutes else totalMinutes) else 0
        if (includeIn && !includeAfter) inMinutes = totalMinutes

        val inAlloc = allocate(listOf(3, 2), inMinutes)
        val inTasks = listOf(
            PlanTask(t("轻量采集"), inAlloc[0], t("课堂只做低负担采集：拍照识别板书或开启语音转写，不逐字整理。")),
            PlanTask(t("标记存疑"), inAlloc[1], t("没听懂的地方随手记下或标为存疑，留到课下复核，不打断听课节奏。"))
        )

        val hasDue = dueCount > 0
        val hasLapse = lapseCardCount > 0 || lowEaseCount > 0
        val hasUnconfirmed = unconfirmedCount > 0
        val hasReading = freshMaterials > 0
        val afterTasks = ArrayList<PlanTask>()
        if (!hasDue && !hasLapse && !hasUnconfirmed && !hasReading) {
            val baseAlloc = allocate(listOf(1, 1), afterMinutes)
            afterTasks.add(PlanTask(t("浏览已确认记录"), baseAlloc[0], t("当前无到期卡、无遗忘记录与未确认笔记，先回看已确认入库内容。")))
            afterTasks.add(PlanTask(t("预习或补充资料"), baseAlloc[1], t("资料库暂无新增资料，可先阅读教材或导入新资料。")))
        } else {
            val weights = listOf(
                if (hasDue) dueCount else 0,
                if (hasLapse) Math.max(lapseCardCount, lowEaseCount) else 0,
                if (hasUnconfirmed) unconfirmedCount else 0,
                if (hasReading) freshMaterials else 0
            )
            val alloc = allocate(weights, afterMinutes)
            if (hasDue) {
                afterTasks.add(
                    PlanTask(
                        t("到期复习"), alloc[0],
                        t("按间隔重复排程完成今日到期的 {0} 张复习卡，优先处理已到期/新卡。", dueCount.toString())
                    )
                )
            }
            if (hasLapse) {
                var detail = t("重点重做遗忘卡：")
                if (lapseCardCount > 0) detail += t("{0} 张卡累计遗忘 {1} 次", lapseCardCount.toString(), lapseTotal.toString())
                if (lowEaseCount > 0) {
                    detail += (if (lapseCardCount > 0) t("，") else "") +
                        t("{0} 张卡难度因子低于 2.2", lowEaseCount.toString())
                }
                detail += t("；逐张回看原文并口述答案。")
                afterTasks.add(PlanTask(t("遗忘疑点"), alloc[1], detail))
            }
            if (hasUnconfirmed) {
                afterTasks.add(
                    PlanTask(
                        t("未确认入库"), alloc[2],
                        t("在笔记页逐条核对 {0} 条未确认/待确认记录，确认或修正后再入库。", unconfirmedCount.toString())
                    )
                )
            }
            if (hasReading) {
                afterTasks.add(
                    PlanTask(
                        t("新资料阅读"), alloc[3],
                        t("阅读近 7 天新增的 {0} 份资料，摘记要点后可加入资料库整理。", freshMaterials.toString())
                    )
                )
            }
        }

        val period = GoalPeriod.label(goal.period)
        val course = if (goal.course.isNotEmpty()) goal.course else t("当前课程")
        val sceneText = if (goal.scene == "all") t("课堂内与课下") else SceneUtil.label(goal.scene)
        val weakText = weakSummary(profile)
        val masteryText = masteryPending(profile)
        val lines = ArrayList<String>()
        lines.add(t("【本地排期算法 · 端侧确定性排期，非云端大模型生成】"))
        lines.add(t("原因：{0}。以下依据本机目标参数、复习排程与画像统计排期。", reason))
        lines.add("")
        lines.add(
            t("目标：") + goal.title + "（" + course + " · " + period + t(" · 场景：") + sceneText +
                t(" · 每周期 ") + totalMinutes.toString() + t(" 分钟）")
        )
        lines.add(
            t("排期依据：今日到期卡 ") + dueCount.toString() + t(" 张；遗忘卡 ") +
                lapseCardCount.toString() + t(" 张（累计遗忘 ") + lapseTotal.toString() +
                t(" 次）；低难度因子卡 ") + lowEaseCount.toString() + t(" 张；未确认笔记 ") +
                unconfirmedCount.toString() + t(" 条；近 7 天新增资料 ") + freshMaterials.toString() + t(" 份。")
        )
        lines.add(
            t("画像参考：薄弱环节 ") + (if (weakText.isNotEmpty()) weakText else t("暂无统计")) +
                (if (masteryText.isNotEmpty()) t("；掌握度待巩固 ") + masteryText else "")
        )
        if (includeIn) {
            lines.add("")
            lines.add(t("【课堂内】（约 {0} 分钟）", inMinutes.toString()))
            for (i in inTasks.indices) {
                val task = inTasks[i]
                lines.add((i + 1).toString() + ". " + task.title + t("（约 ") + task.minutes.toString() + t(" 分钟）：") + task.detail)
            }
        }
        if (includeAfter) {
            lines.add("")
            lines.add(t("【课下】（约 {0} 分钟）", afterMinutes.toString()))
            for (i in afterTasks.indices) {
                val task = afterTasks[i]
                lines.add((i + 1).toString() + ". " + task.title + t("（约 ") + task.minutes.toString() + t(" 分钟）：") + task.detail)
            }
        }
        lines.add("")
        lines.add(t("说明：以上为可解释的确定性排期，所有任务均来自本机数据；开启并配置云端大模型后可生成结合画像的个性化计划。"))
        val source = t("本地排期算法")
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
            error = t("云端未参与：") + reason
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
        val dailyMinutes = Math.max(10, Math.round(goal.minutesPerPeriod.toDouble() / periodDays).toInt())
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
            val take = Math.min(2, tasks.size)
            for (k in 0 until take) picked.add(tasks[(d + k) % tasks.size])
            if (picked.isEmpty()) picked.add(t("复习「{0}」相关知识点", goal.title))
            val content = picked.withIndex().joinToString("\n") { (i, task) ->
                (i + 1).toString() + ". " + task
            }
            out.add(
                DailyPlan(
                    date = dateFmt.format(Date(start)),
                    title = t("每日计划 · 第 {0} 天", (d + 1).toString()),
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
            out.add(t("复习「{0}」相关知识点", goal.title))
            if (goal.course.isNotBlank()) out.add(t("整理「{0}」课程笔记与练习", goal.course))
            else out.add(t("整理今日笔记并完成练习"))
            out.add(t("回顾错题与薄弱环节"))
        }
        return out
    }
}
