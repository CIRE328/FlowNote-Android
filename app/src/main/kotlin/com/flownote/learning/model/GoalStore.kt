package com.flownote.learning.model

import com.flownote.learning.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.flownote.learning.model.SettingsStore

object GoalPeriod {
    const val DAILY = "daily"
    const val WEEKLY = "weekly"
    const val MONTHLY = "monthly"

    fun label(v: String): String = when (v) {
        WEEKLY -> t(R.string.goal_weekly)
        MONTHLY -> t(R.string.goal_monthly)
        else -> t(R.string.goal_daily)
    }

    fun all(): List<String> = listOf(DAILY, WEEKLY, MONTHLY)
}

data class StudyGoal(
    var id: String = "",
    var title: String = "",
    var course: String = "",
    var scene: String = "",
    var period: String = GoalPeriod.WEEKLY,
    var minutesPerPeriod: Int = 120,
    var note: String = "",
    var createdAt: Long = 0,
    var done: Boolean = false
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("title", title)
        put("course", course)
        put("scene", scene)
        put("period", period)
        put("minutesPerPeriod", minutesPerPeriod)
        put("note", note)
        put("createdAt", createdAt)
        put("done", done)
    }

    companion object {
        fun fromJson(o: JsonObject): StudyGoal = StudyGoal(
            id = o.string("id"),
            title = o.string("title"),
            course = o.string("course"),
            scene = o.string("scene"),
            period = o.string("period", GoalPeriod.WEEKLY),
            minutesPerPeriod = o.int("minutesPerPeriod", 120),
            note = o.string("note"),
            createdAt = o.long("createdAt", 0),
            done = o.boolean("done", false)
        )
    }
}

data class DailyPlan(
    var date: String = "",
    var title: String = "",
    var content: String = "",
    var startMillis: Long = 0L,
    var endMillis: Long = 0L
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("date", date)
        put("title", title)
        put("content", content)
        put("startMillis", startMillis)
        put("endMillis", endMillis)
    }

    companion object {
        fun fromJson(o: JsonObject): DailyPlan = DailyPlan(
            date = o.string("date"),
            title = o.string("title"),
            content = o.string("content"),
            startMillis = o.long("startMillis", 0L),
            endMillis = o.long("endMillis", 0L)
        )
    }
}

data class StudyPlan(
    var id: String = "",
    var goalId: String = "",
    var goalTitle: String = "",
    var content: String = "",
    var generatedAt: Long = 0,
    var source: String = "",
    var degraded: Boolean = false,
    var citation: String = "",
    var usedDimensions: List<String> = emptyList(),
    var webUsed: Boolean = false,
    /** 按现有计划拆出的每日计划（含起止时间，用于展示与写入系统日程）。 */
    var dailyPlans: List<DailyPlan> = emptyList()
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("goalId", goalId)
        put("goalTitle", goalTitle)
        put("content", content)
        put("generatedAt", generatedAt)
        put("source", source)
        put("degraded", degraded)
        put("citation", citation)
        put("usedDimensions", buildJsonArray { for (d in usedDimensions) add(d) })
        put("webUsed", webUsed)
        put("dailyPlans", buildJsonArray { for (d in dailyPlans) add(d.toJson()) })
    }

    companion object {
        fun fromJson(o: JsonObject): StudyPlan = StudyPlan(
            id = o.string("id"),
            goalId = o.string("goalId"),
            goalTitle = o.string("goalTitle"),
            content = o.string("content"),
            generatedAt = o.long("generatedAt", 0),
            source = o.string("source"),
            degraded = o.boolean("degraded", false),
            citation = o.string("citation"),
            usedDimensions = o.array("usedDimensions")?.strings().orEmpty(),
            webUsed = o.boolean("webUsed", false),
            dailyPlans = o.array("dailyPlans")?.objects()?.map { DailyPlan.fromJson(it) }.orEmpty()
        )
    }
}

data class PlanResult(
    var ok: Boolean = false,
    var plan: StudyPlan? = null,
    var source: String = "",
    var degraded: Boolean = false,
    var error: String = "",
    var cancelled: Boolean = false
)

fun emptyPlanResult(): PlanResult = PlanResult()

object GoalStore {
    private const val KEY_GOALS = "flownote_goals_json"
    private const val KEY_PLANS = "flownote_plans_json"
    private val mutex = Mutex()

    suspend fun goals(): List<StudyGoal> {
        val json = SettingsStore.getString(KEY_GOALS, "")
        if (json.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            val arr = parseJsonArray(json)
            if (arr == null) {
                SettingsStore.putString("flownote_goals_corrupt", json)
                emptyList()
            } else {
                arr.objects().map { StudyGoal.fromJson(it) }
            }
        }
    }

    private fun goalsJson(list: List<StudyGoal>): String = buildJsonArray {
        for (g in list) add(g.toJson())
    }.toString()

    suspend fun addGoal(goal: StudyGoal): Boolean {
        var ok = false
        mutex.withLock {
            val list = goals().toMutableList()
            list.add(goal)
            ok = SettingsStore.putString(KEY_GOALS, goalsJson(list))
        }
        return ok
    }

    suspend fun updateGoal(goal: StudyGoal): Boolean {
        var ok = false
        mutex.withLock {
            val list = goals()
            if (list.none { it.id == goal.id }) return@withLock
            val next = list.map { if (it.id == goal.id) goal else it }
            ok = SettingsStore.putString(KEY_GOALS, goalsJson(next))
        }
        return ok
    }

    suspend fun removeGoal(id: String): Boolean {
        var ok = false
        mutex.withLock {
            val prevGoalsJson = SettingsStore.getString(KEY_GOALS, "")
            val prevPlansJson = SettingsStore.getString(KEY_PLANS, "")
            val list = goals()
            val next = list.filter { it.id != id }
            val goalsOk = SettingsStore.putString(KEY_GOALS, goalsJson(next))
            if (!goalsOk) return@withLock
            val planList = plans()
            val nextPlans = planList.filter { it.goalId != id }
            val plansOk = SettingsStore.putString(KEY_PLANS, plansJson(nextPlans))
            if (!plansOk) {
                SettingsStore.putString(KEY_GOALS, prevGoalsJson)
                return@withLock
            }
            ok = true
        }
        return ok
    }

    suspend fun plans(): List<StudyPlan> {
        val json = SettingsStore.getString(KEY_PLANS, "")
        if (json.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            val arr = parseJsonArray(json)
            if (arr == null) {
                SettingsStore.putString("flownote_plans_corrupt", json)
                emptyList()
            } else {
                arr.objects().map { StudyPlan.fromJson(it) }
            }
        }
    }

    private fun plansJson(list: List<StudyPlan>): String = buildJsonArray {
        for (p in list) add(p.toJson())
    }.toString()

    suspend fun addPlan(plan: StudyPlan): Boolean {
        var ok = false
        mutex.withLock {
            // 目标可能已在计划生成期间被删除，避免写入孤儿历史计划。
            if (goals().none { it.id == plan.goalId }) return@withLock
            val list = plans()
            val others = list.filter { it.goalId != plan.goalId }
            val same = list.filter { it.goalId == plan.goalId }.sortedByDescending { it.generatedAt }
            val kept = same.take(4)
            val next = others + kept + plan
            ok = SettingsStore.putString(KEY_PLANS, plansJson(next))
        }
        return ok
    }

    suspend fun removePlan(id: String): Boolean {
        var ok = false
        mutex.withLock {
            val list = plans()
            if (list.none { it.id == id }) return@withLock
            val prev = SettingsStore.getString(KEY_PLANS, "")
            val next = list.filter { it.id != id }
            ok = SettingsStore.putString(KEY_PLANS, plansJson(next))
            if (!ok) SettingsStore.putString(KEY_PLANS, prev)
        }
        return ok
    }

    suspend fun latestPlan(goalId: String): StudyPlan? {
        return plans().filter { it.goalId == goalId }.maxByOrNull { it.generatedAt }
    }

    suspend fun clearPlans(): Boolean {
        var ok = false
        mutex.withLock { ok = SettingsStore.putString(KEY_PLANS, "") }
        return ok
    }
}
