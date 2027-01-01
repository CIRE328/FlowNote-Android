package com.flownote.learning.model

import com.flownote.learning.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.ceil
import kotlin.math.roundToLong

data class ReviewSchedule(
    val cardId: String = "",
    val repetitions: Int = 0,
    val intervalDays: Int = 0,
    val ease: Double = 2.5,
    val dueAt: Long = 0,
    val lastReviewedAt: Long = 0,
    val lapses: Int = 0
)

object ReviewScheduler {
    const val KEY_SCHEDULE = "review_schedule_v1"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val HOUR_MS = 60L * 60 * 1000
    /** 单张卡片复习间隔上限：365 天，避免连续评分导致排期无限增长或 Int 溢出。 */
    const val MAX_INTERVAL_DAYS = 365
    /** 同一张卡在短时间内被重复评分的判定窗口（10 分钟）。 */
    const val REPEAT_GRADE_WINDOW_MS = 10L * 60L * 1000L

    fun emptySchedule(cardId: String): ReviewSchedule = ReviewSchedule(
        cardId = cardId, repetitions = 0, intervalDays = 0, ease = 2.5,
        dueAt = 0, lastReviewedAt = 0, lapses = 0
    )

    /**
     * 进程内读写互斥锁：把「读出 JSON → 修改 → 写回」收敛成原子操作，
     * 避免多协程（复习页评分 / 定时提醒 / 画像统计 / 清理任务）并发读改写丢失更新。
     * 注意：Mutex 不可重入，公开方法之间不互相调用，内部一律走 *Locked 版本。
     */
    private val storeLock = Mutex()

    suspend fun loadAll(): Map<String, ReviewSchedule> = storeLock.withLock { loadAllLocked() }

    private suspend fun loadAllLocked(): Map<String, ReviewSchedule> {
        val json = SettingsStore.getString(KEY_SCHEDULE, "")
        return withContext(Dispatchers.Default) { parseAll(json) }
    }

    fun parseAll(json: String, now: Long = System.currentTimeMillis()): Map<String, ReviewSchedule> {
        if (json.isEmpty()) return emptyMap()
        val root = parseJsonObject(json) ?: return emptyMap()
        val map = LinkedHashMap<String, ReviewSchedule>()
        val maxDueAt = now + MAX_INTERVAL_DAYS.toLong() * DAY_MS
        for ((key, value) in root) {
            val o = value as? JsonObject ?: continue
            val ease = o.double("ease", 2.5).coerceIn(1.3, 2.8)
            val rawInterval = o.int("intervalDays", 0)
            val rawDueAt = o.long("dueAt", 0)
            // 防御异常排期：间隔限制在 365 天内，到期时间不超过 now + 365 天。
            val dueAt = if (rawDueAt > maxDueAt) maxDueAt else rawDueAt
            map[key] = ReviewSchedule(
                cardId = o.string("cardId", key),
                repetitions = o.int("repetitions", 0).coerceAtLeast(0),
                intervalDays = rawInterval.coerceIn(0, MAX_INTERVAL_DAYS),
                ease = ease,
                dueAt = dueAt,
                lastReviewedAt = o.long("lastReviewedAt", 0),
                lapses = o.int("lapses", 0).coerceAtLeast(0)
            )
        }
        return map
    }

    fun toJsonString(map: Map<String, ReviewSchedule>): String = buildJsonObject {
        for ((key, s) in map) {
            put(key, buildJsonObject {
                put("cardId", s.cardId)
                put("repetitions", s.repetitions)
                put("intervalDays", s.intervalDays)
                put("ease", s.ease)
                put("dueAt", s.dueAt)
                put("lastReviewedAt", s.lastReviewedAt)
                put("lapses", s.lapses)
            })
        }
    }.toString()

    suspend fun saveAll(map: Map<String, ReviewSchedule>): Boolean = storeLock.withLock { saveAllLocked(map) }

    private suspend fun saveAllLocked(map: Map<String, ReviewSchedule>): Boolean {
        val json = withContext(Dispatchers.Default) { toJsonString(map) }
        return SettingsStore.putString(KEY_SCHEDULE, json)
    }

    suspend fun clear(): Boolean = storeLock.withLock { SettingsStore.putString(KEY_SCHEDULE, "") }

    /**
     * 原子读改写：在同一把锁内完成「读出排期 → 变换 → 单次写回」，
     * 供需要“基于最新值再改”的调用方使用，避免自行 loadAll + saveAll 之间的竞态。
     */
    suspend fun update(
        transform: (Map<String, ReviewSchedule>) -> Map<String, ReviewSchedule>
    ): Boolean = storeLock.withLock {
        val previous = loadAllLocked()
        saveAllLocked(transform(previous))
    }

    /** 笔记/会话被删除或撤销入库后清理对应复习进度（含多知识点卡 card-<id>-N 与错题卡 wrong-<id>*），避免残留污染画像。 */
    suspend fun purgeNoteStates(noteIds: List<String>): Boolean {
        val validIds = noteIds.filter { it.isNotBlank() }
        if (validIds.isEmpty()) return true
        fun matches(id: String): Boolean = validIds.any { nid ->
            id == "card-$nid" || id.startsWith("card-$nid-") ||
                id == "wrong-$nid" || id.startsWith("wrong-$nid-")
        }
        // 整个「读 → 过滤 → 写回」过程在同一把锁内完成，避免与其他读改写交叉。
        return storeLock.withLock {
            var ok = true
            for (key in listOf("review_mastery", "review_counts_v1")) {
                val raw = SettingsStore.getString(key, "")
                if (raw.isBlank()) continue
                val o = parseJsonObject(raw)
                if (o == null) {
                    ok = false
                    continue
                }
                val next = JsonObject(o.filterKeys { !matches(it) })
                if (next.size != o.size) {
                    if (!SettingsStore.putString(key, if (next.isEmpty()) "" else next.toString())) ok = false
                }
            }
            val prevSchedules = loadAllLocked()
            val nextSchedules = prevSchedules.filterKeys { !matches(it) }
            if (nextSchedules.size != prevSchedules.size) {
                if (!saveAllLocked(nextSchedules)) ok = false
            }
            ok
        }
    }

    /** 删除单张卡片后清理它对应的掌握度、复习次数与排期，避免残留状态继续影响统计。 */
    suspend fun purgeCardIds(cardIds: List<String>): Boolean {
        val valid = cardIds.filter { it.isNotBlank() }.toSet()
        if (valid.isEmpty()) return true
        // 整个「读 → 过滤 → 写回」过程在同一把锁内完成，避免与其他读改写交叉。
        return storeLock.withLock {
            var ok = true
            for (key in listOf("review_mastery", "review_counts_v1")) {
                val raw = SettingsStore.getString(key, "")
                if (raw.isBlank()) continue
                val o = parseJsonObject(raw)
                if (o == null) {
                    ok = false
                    continue
                }
                val next = JsonObject(o.filterKeys { !valid.contains(it) })
                if (next.size != o.size) {
                    if (!SettingsStore.putString(key, if (next.isEmpty()) "" else next.toString())) ok = false
                }
            }
            val prevSchedules = loadAllLocked()
            val nextSchedules = prevSchedules.filterKeys { !valid.contains(it) }
            if (nextSchedules.size != prevSchedules.size) {
                if (!saveAllLocked(nextSchedules)) ok = false
            }
            ok
        }
    }

    fun grade(cardId: String, prev: ReviewSchedule?, quality: Int, now: Long): ReviewSchedule {
        val base = prev ?: emptySchedule(cardId)
        var repetitions = base.repetitions.coerceAtLeast(0)
        var intervalDays = base.intervalDays.coerceIn(0, MAX_INTERVAL_DAYS)
        var ease = if (base.ease > 0) base.ease.coerceIn(1.3, 2.8) else 2.5
        var lapses = base.lapses.coerceAtLeast(0)
        var dueAt = now
        if (quality < 3) {
            lapses += 1
            repetitions = 0
            intervalDays = 0
            ease = maxOf(1.3, ease - 0.2)
            dueAt = now + HOUR_MS
        } else {
            val easeDelta = when (quality) {
                5 -> 0.1
                4 -> 0.0
                else -> -0.14
            }
            ease = maxOf(1.3, minOf(2.8, ease + easeDelta))
            intervalDays = when (repetitions) {
                0 -> 1
                1 -> 3
                else -> {
                    // 用 Long/Double 计算并限制在 365 天内，避免 Int 截断溢出后变回 1 天。
                    val grown = (intervalDays.toDouble() * ease).roundToLong()
                    when {
                        grown <= 1 -> 1
                        grown >= MAX_INTERVAL_DAYS -> MAX_INTERVAL_DAYS
                        else -> grown.toInt()
                    }
                }
            }
            if (intervalDays > MAX_INTERVAL_DAYS) intervalDays = MAX_INTERVAL_DAYS
            repetitions += 1
            dueAt = now + intervalDays.toLong() * DAY_MS
        }
        return ReviewSchedule(cardId, repetitions, intervalDays, ease, dueAt, now, lapses)
    }

    /** 同一张卡在短时间内（默认 10 分钟）已被评分，视为重复评分。 */
    fun isRecentlyReviewed(schedule: ReviewSchedule?, now: Long): Boolean {
        if (schedule == null) return false
        val last = schedule.lastReviewedAt
        if (last <= 0L) return false
        val elapsed = now - last
        return elapsed in 0 until REPEAT_GRADE_WINDOW_MS
    }

    fun isDue(dueAt: Long, now: Long): Boolean = dueAt <= 0 || dueAt <= now

    fun dueText(dueAt: Long, now: Long): String {
        if (dueAt <= 0) return t(R.string.review_due_today)
        val diff = dueAt - now
        if (diff <= 0) return t(R.string.review_due)
        val hours = ceil(diff.toDouble() / HOUR_MS).toLong()
        if (hours <= 1) return t(R.string.review_within_1_hour)
        if (hours <= 24) return t(R.string.review_in_0_hours, hours.toString())
        val days = (diff.toDouble() / DAY_MS).roundToLong()
            .coerceIn(1L, MAX_INTERVAL_DAYS.toLong())
        return tp(R.plurals.plural_review_in_days, days.toInt(), days.toString())
    }
}
