package com.flownote.learning.model

import com.flownote.learning.R
import com.flownote.learning.data.GoalEntity
import com.flownote.learning.data.PlanEntity
import com.flownote.learning.data.Storage
import com.flownote.learning.data.StorageBackend
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object GoalPeriod {
    const val DAILY = "daily"
    const val WEEKLY = "weekly"
    const val MONTHLY = "monthly"

    fun label(v: String): String = when (v) {
        WEEKLY -> t(R.string.goal_weekly)
        MONTHLY -> t(R.string.goal_monthly)
        else -> t(R.string.goal_daily)
    }
}

data class StudyGoal(
    val id: String = "",
    val title: String = "",
    val course: String = "",
    val scene: String = "",
    val period: String = GoalPeriod.WEEKLY,
    val minutesPerPeriod: Int = 120,
    val note: String = "",
    val createdAt: Long = 0,
    val done: Boolean = false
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
    val date: String = "",
    val title: String = "",
    val content: String = "",
    val startMillis: Long = 0L,
    val endMillis: Long = 0L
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
    val id: String = "",
    val goalId: String = "",
    val goalTitle: String = "",
    val content: String = "",
    val generatedAt: Long = 0,
    val source: String = "",
    val degraded: Boolean = false,
    val citation: String = "",
    val usedDimensions: List<String> = emptyList(),
    val webUsed: Boolean = false,
    /** 按现有计划拆出的每日计划（含起止时间，用于展示与写入系统日程）。 */
    val dailyPlans: List<DailyPlan> = emptyList()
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
    val ok: Boolean = false,
    val plan: StudyPlan? = null,
    val source: String = "",
    val degraded: Boolean = false,
    val error: String = "",
    val cancelled: Boolean = false
)

fun emptyPlanResult(): PlanResult = PlanResult()

/**
 * 目标与学习计划：按行存入 Room，写入只落变化的行；多表改动放在同一事务内，失败整体回滚。
 */
object GoalStore {
    private const val TAG = "GoalStore"
    private val mutex = Mutex()

    suspend fun goals(): List<StudyGoal> {
        val backend = Storage.backend() ?: return emptyList()
        return try {
            backend.goalDao.allGoals().map { it.toGoal() }
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取目标失败", e)
            emptyList()
        }
    }

    suspend fun plans(): List<StudyPlan> {
        val backend = Storage.backend() ?: return emptyList()
        return try {
            backend.goalDao.allPlans().map { it.toPlan() }
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取计划失败", e)
            emptyList()
        }
    }

    suspend fun addGoal(goal: StudyGoal): Boolean = mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prev = readGoals(backend) ?: return@withLock false
        val next = prev + goal.toEntity(prev.size)
        return@withLock writeGoals(backend, prev, next)
    }

    suspend fun updateGoal(goal: StudyGoal): Boolean = mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prev = readGoals(backend) ?: return@withLock false
        val existing = prev.firstOrNull { it.id == goal.id } ?: return@withLock false
        val next = prev.map { if (it.id == goal.id) goal.toEntity(existing.sortOrder) else it }
        return@withLock writeGoals(backend, prev, next)
    }

    suspend fun removeGoal(id: String): Boolean = mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prevGoals = readGoals(backend) ?: return@withLock false
        val prevPlans = readPlans(backend) ?: return@withLock false
        val nextGoals = prevGoals.filter { it.id != id }
        val nextPlans = prevPlans.filter { it.goalId != id }
        return@withLock try {
            backend.transaction {
                applyGoalsDiff(backend, prevGoals, nextGoals)
                applyPlansDiff(backend, prevPlans, nextPlans)
            }
            true
        } catch (e: Exception) {
            FlowLog.e(TAG, "删除目标失败", e)
            false
        }
    }

    suspend fun addPlan(plan: StudyPlan): Boolean = mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prevGoals = readGoals(backend) ?: return@withLock false
        // 目标可能已在计划生成期间被删除，避免写入孤儿历史计划。
        if (prevGoals.none { it.id == plan.goalId }) return@withLock false
        val prevPlans = readPlans(backend) ?: return@withLock false
        val others = prevPlans.filter { it.goalId != plan.goalId }
        val kept = prevPlans.filter { it.goalId == plan.goalId }
            .sortedByDescending { it.generatedAt }
            .take(4)
        val keptOrdered = (others + kept).mapIndexed { index, p -> p.copy(sortOrder = index) }
        val next = keptOrdered + plan.toEntity(keptOrdered.size)
        return@withLock try {
            backend.transaction { applyPlansDiff(backend, prevPlans, next) }
            true
        } catch (e: Exception) {
            FlowLog.e(TAG, "保存计划失败", e)
            false
        }
    }

    suspend fun removePlan(id: String): Boolean = mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prevPlans = readPlans(backend) ?: return@withLock false
        if (prevPlans.none { it.id == id }) return@withLock false
        val next = prevPlans.filter { it.id != id }
        return@withLock try {
            backend.transaction { applyPlansDiff(backend, prevPlans, next) }
            true
        } catch (e: Exception) {
            FlowLog.e(TAG, "删除计划失败", e)
            false
        }
    }

    suspend fun clearPlans(): Boolean = mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        return@withLock try {
            backend.transaction { backend.goalDao.clearPlans() }
            true
        } catch (e: Exception) {
            FlowLog.e(TAG, "清空计划失败", e)
            false
        }
    }

    /** 整体替换目标与计划（数据重置与回滚用）。 */
    internal suspend fun replaceAll(goals: List<StudyGoal>, plans: List<StudyPlan>): Boolean = mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prevGoals = readGoals(backend) ?: return@withLock false
        val prevPlans = readPlans(backend) ?: return@withLock false
        val nextGoals = goals.mapIndexed { index, g -> g.toEntity(index) }
        val nextPlans = plans.mapIndexed { index, p -> p.toEntity(index) }
        return@withLock try {
            backend.transaction {
                applyGoalsDiff(backend, prevGoals, nextGoals)
                applyPlansDiff(backend, prevPlans, nextPlans)
            }
            true
        } catch (e: Exception) {
            FlowLog.e(TAG, "迁移目标与计划失败", e)
            false
        }
    }

    private suspend fun readGoals(backend: StorageBackend): List<GoalEntity>? = try {
        backend.goalDao.allGoals()
    } catch (e: Exception) {
        FlowLog.e(TAG, "读取目标失败", e)
        null
    }

    private suspend fun readPlans(backend: StorageBackend): List<PlanEntity>? = try {
        backend.goalDao.allPlans()
    } catch (e: Exception) {
        FlowLog.e(TAG, "读取计划失败", e)
        null
    }

    private suspend fun writeGoals(backend: StorageBackend, prev: List<GoalEntity>, next: List<GoalEntity>): Boolean =
        try {
            backend.transaction { applyGoalsDiff(backend, prev, next) }
            true
        } catch (e: Exception) {
            FlowLog.e(TAG, "保存目标失败", e)
            false
        }

    private suspend fun applyGoalsDiff(backend: StorageBackend, from: List<GoalEntity>, to: List<GoalEntity>) {
        val dao = backend.goalDao
        val fromById = from.associateBy { it.id }
        val toIds = to.map { it.id }.toSet()
        val removed = from.filter { it.id !in toIds }.map { it.id }
        if (removed.isNotEmpty()) dao.deleteGoals(removed)
        val changed = to.filter { fromById[it.id] != it }
        if (changed.isNotEmpty()) dao.upsertGoals(changed)
    }

    private suspend fun applyPlansDiff(backend: StorageBackend, from: List<PlanEntity>, to: List<PlanEntity>) {
        val dao = backend.goalDao
        val fromById = from.associateBy { it.id }
        val toIds = to.map { it.id }.toSet()
        val removed = from.filter { it.id !in toIds }.map { it.id }
        if (removed.isNotEmpty()) dao.deletePlans(removed)
        val changed = to.filter { fromById[it.id] != it }
        if (changed.isNotEmpty()) dao.upsertPlans(changed)
    }

    private fun StudyGoal.toEntity(sortOrder: Int): GoalEntity = GoalEntity(
        id = id,
        title = title,
        course = course,
        scene = scene,
        period = period,
        minutesPerPeriod = minutesPerPeriod,
        note = note,
        createdAt = createdAt,
        done = done,
        sortOrder = sortOrder
    )

    private fun GoalEntity.toGoal(): StudyGoal = StudyGoal(
        id = id,
        title = title,
        course = course,
        scene = scene,
        period = period,
        minutesPerPeriod = minutesPerPeriod,
        note = note,
        createdAt = createdAt,
        done = done
    )

    private fun StudyPlan.toEntity(sortOrder: Int): PlanEntity = PlanEntity(
        id = id,
        goalId = goalId,
        goalTitle = goalTitle,
        content = content,
        generatedAt = generatedAt,
        source = source,
        degraded = degraded,
        citation = citation,
        usedDimensions = buildJsonArray { for (d in usedDimensions) add(d) }.toString(),
        webUsed = webUsed,
        dailyPlans = buildJsonArray { for (d in dailyPlans) add(d.toJson()) }.toString(),
        sortOrder = sortOrder
    )

    private fun PlanEntity.toPlan(): StudyPlan = StudyPlan(
        id = id,
        goalId = goalId,
        goalTitle = goalTitle,
        content = content,
        generatedAt = generatedAt,
        source = source,
        degraded = degraded,
        citation = citation,
        usedDimensions = parseJsonArray(usedDimensions)?.strings().orEmpty(),
        webUsed = webUsed,
        dailyPlans = parseJsonArray(dailyPlans)?.objects()?.map { DailyPlan.fromJson(it) }.orEmpty()
    )
}
