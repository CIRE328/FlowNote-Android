package com.flownote.learning.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object GoalPeriod {
    const val DAILY = "daily"
    const val WEEKLY = "weekly"
    const val MONTHLY = "monthly"

    fun label(v: String): String = when (v) {
        WEEKLY -> t("每周")
        MONTHLY -> t("每月")
        else -> t("每天")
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
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("id", id)
        o.put("title", title)
        o.put("course", course)
        o.put("scene", scene)
        o.put("period", period)
        o.put("minutesPerPeriod", minutesPerPeriod)
        o.put("note", note)
        o.put("createdAt", createdAt)
        o.put("done", done)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): StudyGoal = StudyGoal(
            id = o.optString("id", ""),
            title = o.optString("title", ""),
            course = o.optString("course", ""),
            scene = o.optString("scene", ""),
            period = o.optString("period", GoalPeriod.WEEKLY),
            minutesPerPeriod = o.optInt("minutesPerPeriod", 120),
            note = o.optString("note", ""),
            createdAt = o.optLong("createdAt", 0),
            done = o.optBoolean("done", false)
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
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("date", date)
        o.put("title", title)
        o.put("content", content)
        o.put("startMillis", startMillis)
        o.put("endMillis", endMillis)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): DailyPlan = DailyPlan(
            date = o.optString("date", ""),
            title = o.optString("title", ""),
            content = o.optString("content", ""),
            startMillis = o.optLong("startMillis", 0L),
            endMillis = o.optLong("endMillis", 0L)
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
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("id", id)
        o.put("goalId", goalId)
        o.put("goalTitle", goalTitle)
        o.put("content", content)
        o.put("generatedAt", generatedAt)
        o.put("source", source)
        o.put("degraded", degraded)
        o.put("citation", citation)
        o.put("usedDimensions", JSONArray(usedDimensions))
        o.put("webUsed", webUsed)
        val dailyArr = JSONArray()
        for (d in dailyPlans) dailyArr.put(d.toJson())
        o.put("dailyPlans", dailyArr)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): StudyPlan {
            val dims = ArrayList<String>()
            val arr = o.optJSONArray("usedDimensions")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    (arr.opt(i) as? String)?.let { dims.add(it) }
                }
            }
            val daily = ArrayList<DailyPlan>()
            val dailyArr = o.optJSONArray("dailyPlans")
            if (dailyArr != null) {
                for (i in 0 until dailyArr.length()) {
                    val entry = dailyArr.optJSONObject(i) ?: continue
                    daily.add(DailyPlan.fromJson(entry))
                }
            }
            return StudyPlan(
                id = o.optString("id", ""),
                goalId = o.optString("goalId", ""),
                goalTitle = o.optString("goalTitle", ""),
                content = o.optString("content", ""),
                generatedAt = o.optLong("generatedAt", 0),
                source = o.optString("source", ""),
                degraded = o.optBoolean("degraded", false),
                citation = o.optString("citation", ""),
                usedDimensions = dims,
                webUsed = o.optBoolean("webUsed", false),
                dailyPlans = daily
            )
        }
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
        val json = StorageService.getString(KEY_GOALS, "")
        if (json.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            try {
                val arr = JSONArray(json)
                val result = ArrayList<StudyGoal>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    result.add(StudyGoal.fromJson(o))
                }
                result
            } catch (e: Exception) {
                StorageService.putString("flownote_goals_corrupt", json)
                emptyList()
            }
        }
    }

    private fun goalsJson(list: List<StudyGoal>): String {
        val arr = JSONArray()
        for (g in list) arr.put(g.toJson())
        return arr.toString()
    }

    suspend fun addGoal(goal: StudyGoal): Boolean {
        var ok = false
        mutex.withLock {
            val list = goals().toMutableList()
            list.add(goal)
            ok = StorageService.putStringChecked(KEY_GOALS, goalsJson(list))
        }
        return ok
    }

    suspend fun updateGoal(goal: StudyGoal): Boolean {
        var ok = false
        mutex.withLock {
            val list = goals()
            if (list.none { it.id == goal.id }) return@withLock
            val next = list.map { if (it.id == goal.id) goal else it }
            ok = StorageService.putStringChecked(KEY_GOALS, goalsJson(next))
        }
        return ok
    }

    suspend fun removeGoal(id: String): Boolean {
        var ok = false
        mutex.withLock {
            val prevGoalsJson = StorageService.getString(KEY_GOALS, "")
            val prevPlansJson = StorageService.getString(KEY_PLANS, "")
            val list = goals()
            val next = list.filter { it.id != id }
            val goalsOk = StorageService.putStringChecked(KEY_GOALS, goalsJson(next))
            if (!goalsOk) return@withLock
            val planList = plans()
            val nextPlans = planList.filter { it.goalId != id }
            val plansArr = JSONArray()
            for (p in nextPlans) plansArr.put(p.toJson())
            val plansOk = StorageService.putStringChecked(KEY_PLANS, plansArr.toString())
            if (!plansOk) {
                StorageService.putStringChecked(KEY_GOALS, prevGoalsJson)
                return@withLock
            }
            ok = true
        }
        return ok
    }

    suspend fun plans(): List<StudyPlan> {
        val json = StorageService.getString(KEY_PLANS, "")
        if (json.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            try {
                val arr = JSONArray(json)
                val result = ArrayList<StudyPlan>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    result.add(StudyPlan.fromJson(o))
                }
                result
            } catch (e: Exception) {
                StorageService.putString("flownote_plans_corrupt", json)
                emptyList()
            }
        }
    }

    private fun plansJson(list: List<StudyPlan>): String {
        val arr = JSONArray()
        for (p in list) arr.put(p.toJson())
        return arr.toString()
    }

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
            ok = StorageService.putStringChecked(KEY_PLANS, plansJson(next))
        }
        return ok
    }

    suspend fun removePlan(id: String): Boolean {
        var ok = false
        mutex.withLock {
            val list = plans()
            if (list.none { it.id == id }) return@withLock
            val prev = StorageService.getString(KEY_PLANS, "")
            val next = list.filter { it.id != id }
            ok = StorageService.putStringChecked(KEY_PLANS, plansJson(next))
            if (!ok) StorageService.putStringChecked(KEY_PLANS, prev)
        }
        return ok
    }

    suspend fun latestPlan(goalId: String): StudyPlan? {
        return plans().filter { it.goalId == goalId }.maxByOrNull { it.generatedAt }
    }

    suspend fun clearPlans(): Boolean {
        var ok = false
        mutex.withLock { ok = StorageService.putStringChecked(KEY_PLANS, "") }
        return ok
    }
}
