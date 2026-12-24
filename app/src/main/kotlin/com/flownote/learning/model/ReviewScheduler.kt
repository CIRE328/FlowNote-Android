package com.flownote.learning.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class ReviewSchedule(
    var cardId: String = "",
    var repetitions: Int = 0,
    var intervalDays: Int = 0,
    var ease: Double = 2.5,
    var dueAt: Long = 0,
    var lastReviewedAt: Long = 0,
    var lapses: Int = 0
)

object ReviewScheduler {
    private const val KEY_SCHEDULE = "review_schedule_v1"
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

    suspend fun loadAll(): Map<String, ReviewSchedule> {
        val json = StorageService.getString(KEY_SCHEDULE, "")
        return withContext(Dispatchers.Default) { parseAll(json) }
    }

    fun parseAll(json: String, now: Long = System.currentTimeMillis()): Map<String, ReviewSchedule> {
        if (json.isEmpty()) return emptyMap()
        return try {
            val root = JSONObject(json)
            val map = LinkedHashMap<String, ReviewSchedule>()
            val maxDueAt = now + MAX_INTERVAL_DAYS.toLong() * DAY_MS
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val o = root.optJSONObject(key) ?: continue
                val rawEase = o.optDouble("ease", 2.5)
                val ease = if (rawEase.isNaN() || rawEase.isInfinite()) 2.5 else rawEase.coerceIn(1.3, 2.8)
                val rawInterval = o.optInt("intervalDays", 0)
                val rawDueAt = o.optLong("dueAt", 0)
                // 兼容旧版本遗留的超长排期：间隔限制在 365 天内，到期时间不超过 now + 365 天。
                val dueAt = if (rawDueAt > maxDueAt) maxDueAt else rawDueAt
                map[key] = ReviewSchedule(
                    cardId = o.optString("cardId", key),
                    repetitions = o.optInt("repetitions", 0).coerceAtLeast(0),
                    intervalDays = rawInterval.coerceIn(0, MAX_INTERVAL_DAYS),
                    ease = ease,
                    dueAt = dueAt,
                    lastReviewedAt = o.optLong("lastReviewedAt", 0),
                    lapses = o.optInt("lapses", 0).coerceAtLeast(0)
                )
            }
            map
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun toJsonString(map: Map<String, ReviewSchedule>): String {
        val root = JSONObject()
        for ((key, s) in map) {
            val o = JSONObject()
            o.put("cardId", s.cardId)
            o.put("repetitions", s.repetitions)
            o.put("intervalDays", s.intervalDays)
            o.put("ease", s.ease)
            o.put("dueAt", s.dueAt)
            o.put("lastReviewedAt", s.lastReviewedAt)
            o.put("lapses", s.lapses)
            root.put(key, o)
        }
        return root.toString()
    }

    suspend fun saveAll(map: Map<String, ReviewSchedule>): Boolean {
        val json = withContext(Dispatchers.Default) { toJsonString(map) }
        return StorageService.putStringChecked(KEY_SCHEDULE, json)
    }

    suspend fun clear(): Boolean = StorageService.putStringChecked(KEY_SCHEDULE, "")

    /** 笔记/会话被删除或撤销入库后清理对应复习进度（含多知识点卡 card-<id>-N 与错题卡 wrong-<id>*），避免残留污染画像。 */
    suspend fun purgeNoteStates(noteIds: List<String>): Boolean {
        val validIds = noteIds.filter { it.isNotBlank() }
        if (validIds.isEmpty()) return true
        fun matches(id: String): Boolean = validIds.any { nid ->
            id == "card-$nid" || id.startsWith("card-$nid-") ||
                id == "wrong-$nid" || id.startsWith("wrong-$nid-")
        }
        var ok = true
        for (key in listOf("review_mastery", "review_counts_v1")) {
            val raw = StorageService.getString(key, "")
            if (raw.isBlank()) continue
            try {
                val o = JSONObject(raw)
                var changed = false
                val keys = ArrayList<String>()
                val it = o.keys()
                while (it.hasNext()) keys.add(it.next())
                for (id in keys) {
                    if (matches(id)) {
                        o.remove(id)
                        changed = true
                    }
                }
                if (changed) {
                    val next = if (o.length() == 0) "" else o.toString()
                    if (!StorageService.putStringChecked(key, next)) ok = false
                }
            } catch (e: Exception) {
                ok = false
            }
        }
        val prevSchedules = loadAll()
        val nextSchedules = prevSchedules.filterKeys { !matches(it) }
        if (nextSchedules.size != prevSchedules.size) {
            if (!saveAll(nextSchedules)) ok = false
        }
        return ok
    }

    /** 删除单张卡片后清理它对应的掌握度、复习次数与排期，避免残留状态继续影响统计。 */
    suspend fun purgeCardIds(cardIds: List<String>): Boolean {
        val valid = cardIds.filter { it.isNotBlank() }.toSet()
        if (valid.isEmpty()) return true
        var ok = true
        for (key in listOf("review_mastery", "review_counts_v1")) {
            val raw = StorageService.getString(key, "")
            if (raw.isBlank()) continue
            try {
                val o = JSONObject(raw)
                var changed = false
                val keys = ArrayList<String>()
                val it = o.keys()
                while (it.hasNext()) keys.add(it.next())
                for (id in keys) {
                    if (valid.contains(id)) {
                        o.remove(id)
                        changed = true
                    }
                }
                if (changed) {
                    val next = if (o.length() == 0) "" else o.toString()
                    if (!StorageService.putStringChecked(key, next)) ok = false
                }
            } catch (e: Exception) {
                ok = false
            }
        }
        val prevSchedules = loadAll()
        val nextSchedules = prevSchedules.filterKeys { !valid.contains(it) }
        if (nextSchedules.size != prevSchedules.size) {
            if (!saveAll(nextSchedules)) ok = false
        }
        return ok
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
            ease = Math.max(1.3, ease - 0.2)
            dueAt = now + HOUR_MS
        } else {
            val easeDelta = when (quality) {
                5 -> 0.1
                4 -> 0.0
                else -> -0.14
            }
            ease = Math.max(1.3, Math.min(2.8, ease + easeDelta))
            intervalDays = when (repetitions) {
                0 -> 1
                1 -> 3
                else -> {
                    // 用 Long/Double 计算并限制在 365 天内，避免 Int 截断溢出后变回 1 天。
                    val grown = Math.round(intervalDays.toDouble() * ease)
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
        if (dueAt <= 0) return t("今日待复习")
        val diff = dueAt - now
        if (diff <= 0) return t("已到期")
        val hours = Math.ceil(diff.toDouble() / HOUR_MS).toLong()
        if (hours <= 1) return t("1 小时内")
        if (hours <= 24) return t("{0} 小时后", hours.toString())
        val days = Math.round(diff.toDouble() / DAY_MS)
            .coerceIn(1L, MAX_INTERVAL_DAYS.toLong())
        return t("{0} 天后", days.toString())
    }

    fun intervalText(schedule: ReviewSchedule?): String {
        val days = schedule?.intervalDays?.coerceIn(0, MAX_INTERVAL_DAYS) ?: 0
        if (schedule == null || days <= 0) return t("新卡")
        if (days == 1) return t("间隔 1 天")
        return t("间隔 {0} 天", days.toString())
    }
}
