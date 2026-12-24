package com.flownote.learning.model

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

object ProfileDim {
    const val VARK = "vark"
    const val COURSE = "course"
    const val TERM = "term"
    const val WEAK = "weak"
    const val MASTERY = "mastery"
    const val TIME = "time"
    const val SCENE = "scene"
    const val MATERIAL = "material"

    fun all(): List<String> = listOf(VARK, COURSE, TERM, WEAK, MASTERY, TIME, SCENE, MATERIAL)

    fun label(key: String): String = when (key) {
        VARK -> t("学习偏向")
        COURSE -> t("课程分布")
        TERM -> t("知识点热度")
        WEAK -> t("薄弱环节")
        MASTERY -> t("掌握度")
        TIME -> t("学习时段")
        SCENE -> t("课堂/课下")
        MATERIAL -> t("资料偏好")
        else -> key
    }
}

data class ProfileSlice(val label: String, val count: Int, val ratio: Double)

data class ProfileDimension(
    var key: String,
    var label: String,
    var slices: List<ProfileSlice>,
    var inferred: Boolean,
    var evidence: String,
    var weight: Double
)

data class LearnerProfile(
    var generatedAt: Long = 0,
    var sessionCount: Int = 0,
    var noteCount: Int = 0,
    var dimensions: List<ProfileDimension> = emptyList(),
    var varkOverride: String = "",
    var feedback: Map<String, Int> = emptyMap(),
    var sampleEnough: Boolean = false,
    var summary: String = "",
    var confirmedNoteCount: Int = 0,
    var materialCount: Int = 0,
    var compact: String = ""
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("generatedAt", generatedAt)
        o.put("sessionCount", sessionCount)
        o.put("noteCount", noteCount)
        val dims = JSONArray()
        for (d in dimensions) {
            val dobj = JSONObject()
            dobj.put("key", d.key)
            dobj.put("label", d.label)
            val slices = JSONArray()
            for (s in d.slices) {
                val so = JSONObject()
                so.put("label", s.label)
                so.put("count", s.count)
                so.put("ratio", s.ratio)
                slices.put(so)
            }
            dobj.put("slices", slices)
            dobj.put("inferred", d.inferred)
            dobj.put("evidence", d.evidence)
            dobj.put("weight", d.weight)
            dims.put(dobj)
        }
        o.put("dimensions", dims)
        o.put("varkOverride", varkOverride)
        val fb = JSONObject()
        for ((k, v) in feedback) fb.put(k, v)
        o.put("feedback", fb)
        o.put("sampleEnough", sampleEnough)
        o.put("summary", summary)
        o.put("confirmedNoteCount", confirmedNoteCount)
        o.put("materialCount", materialCount)
        o.put("compact", compact)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): LearnerProfile {
            val dims = ArrayList<ProfileDimension>()
            val rawDims = o.optJSONArray("dimensions") ?: JSONArray()
            for (i in 0 until rawDims.length()) {
                val d = rawDims.optJSONObject(i) ?: continue
                val slices = ArrayList<ProfileSlice>()
                val rawSlices = d.optJSONArray("slices") ?: JSONArray()
                for (j in 0 until rawSlices.length()) {
                    val s = rawSlices.optJSONObject(j) ?: continue
                    slices.add(ProfileSlice(s.optString("label", ""), s.optInt("count", 0), s.optDouble("ratio", 0.0)))
                }
                dims.add(
                    ProfileDimension(
                        key = d.optString("key", ""),
                        label = d.optString("label", ""),
                        slices = slices,
                        inferred = d.optBoolean("inferred", false),
                        evidence = d.optString("evidence", ""),
                        weight = d.optDouble("weight", 1.0)
                    )
                )
            }
            val fb = LinkedHashMap<String, Int>()
            val rawFb = o.optJSONObject("feedback")
            if (rawFb != null) {
                val keys = rawFb.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    fb[k] = rawFb.optInt(k, 0)
                }
            }
            return LearnerProfile(
                generatedAt = o.optLong("generatedAt", 0),
                sessionCount = o.optInt("sessionCount", 0),
                noteCount = o.optInt("noteCount", 0),
                dimensions = dims,
                varkOverride = o.optString("varkOverride", ""),
                feedback = fb,
                sampleEnough = o.optBoolean("sampleEnough", false),
                summary = o.optString("summary", ""),
                confirmedNoteCount = o.optInt("confirmedNoteCount", 0),
                materialCount = o.optInt("materialCount", 0),
                compact = o.optString("compact", "")
            )
        }
    }
}

object LearnerProfileStore {
    private const val KEY_PROFILE_FEEDBACK = "profile_feedback_json"
    private const val KEY_PROFILE_OVERRIDE = "profile_vark_override"
    private const val KEY_PROFILE_CAL_VERSION = "profile_cal_version"
    private val mutex = Mutex()

    suspend fun loadFeedback(): MutableMap<String, Int> {
        val json = StorageService.getString(KEY_PROFILE_FEEDBACK, "")
        if (json.isEmpty()) return LinkedHashMap()
        return try {
            val o = JSONObject(json)
            val map = LinkedHashMap<String, Int>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = o.optInt(k, 0)
            }
            map
        } catch (e: Exception) {
            LinkedHashMap()
        }
    }

    suspend fun saveFeedback(map: Map<String, Int>): Boolean {
        val o = JSONObject()
        for ((k, v) in map) o.put(k, v)
        return StorageService.putStringChecked(KEY_PROFILE_FEEDBACK, o.toString())
    }

    suspend fun loadOverride(): String = StorageService.getString(KEY_PROFILE_OVERRIDE, "")

    suspend fun saveOverride(value: String): Boolean =
        StorageService.putStringChecked(KEY_PROFILE_OVERRIDE, value)

    suspend fun recordFeedback(dimKey: String, useful: Boolean): Boolean =
        applyFeedback(listOf(dimKey), useful)

    /** 一次性应用一组维度的反馈；任一步失败时完整恢复旧反馈内容与版本，避免夹紧回滚误差。 */
    suspend fun applyFeedback(dimKeys: List<String>, useful: Boolean): Boolean {
        if (dimKeys.isEmpty()) return true
        return mutex.withLock {
            val prevRaw = StorageService.getString(KEY_PROFILE_FEEDBACK, "")
            val map = loadFeedback()
            for (dimKey in dimKeys) {
                val next = ((map[dimKey] ?: 0) + if (useful) 1 else -1).coerceIn(-4, 4)
                map[dimKey] = next
            }
            if (!saveFeedback(map)) return@withLock false
            if (!bumpCalVersion()) {
                StorageService.putStringChecked(KEY_PROFILE_FEEDBACK, prevRaw)
                return@withLock false
            }
            true
        }
    }

    fun weightOf(feedback: Map<String, Int>, key: String): Double {
        val f = feedback[key] ?: 0
        val w = 1 + f * 0.1
        if (w < 0.5) return 0.5
        if (w > 2) return 2.0
        return w
    }

    suspend fun reset(): Boolean = mutex.withLock {
        val prevFeedback = StorageService.getString(KEY_PROFILE_FEEDBACK, "")
        val prevOverride = StorageService.getString(KEY_PROFILE_OVERRIDE, "")
        val feedbackOk = StorageService.putStringChecked(KEY_PROFILE_FEEDBACK, "")
        val overrideOk = StorageService.putStringChecked(KEY_PROFILE_OVERRIDE, "")
        if (!feedbackOk || !overrideOk) {
            if (feedbackOk) StorageService.putStringChecked(KEY_PROFILE_FEEDBACK, prevFeedback)
            if (overrideOk) StorageService.putStringChecked(KEY_PROFILE_OVERRIDE, prevOverride)
            return@withLock false
        }
        if (!bumpCalVersion()) {
            StorageService.putStringChecked(KEY_PROFILE_FEEDBACK, prevFeedback)
            StorageService.putStringChecked(KEY_PROFILE_OVERRIDE, prevOverride)
            return@withLock false
        }
        true
    }

    suspend fun calVersion(): Int {
        val raw = StorageService.getString(KEY_PROFILE_CAL_VERSION, "0")
        return raw.trim().toIntOrNull() ?: 0
    }

    private suspend fun bumpCalVersion(): Boolean {
        val v = calVersion()
        return StorageService.putStringChecked(KEY_PROFILE_CAL_VERSION, (v + 1).toString())
    }

    suspend fun saveOverrideWithVersion(value: String): Boolean = mutex.withLock {
        val prevOverride = StorageService.getString(KEY_PROFILE_OVERRIDE, "")
        val saved = saveOverride(value)
        if (!saved) return@withLock false
        if (!bumpCalVersion()) {
            StorageService.putStringChecked(KEY_PROFILE_OVERRIDE, prevOverride)
            return@withLock false
        }
        true
    }

    /** 恢复默认推断来源：清除用户校准偏向，但保留画像反馈权重。 */
    suspend fun clearOverrideWithVersion(): Boolean = saveOverrideWithVersion("")
}
