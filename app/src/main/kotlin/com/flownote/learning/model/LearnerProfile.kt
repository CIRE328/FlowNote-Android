package com.flownote.learning.model

import com.flownote.learning.R
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.flownote.learning.model.SettingsStore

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
        VARK -> t(R.string.learnerprofile_learning_preference)
        COURSE -> t(R.string.learnerprofile_course_distribution)
        TERM -> t(R.string.learnerprofile_topic_heat)
        WEAK -> t(R.string.learnerprofile_weak_areas)
        MASTERY -> t(R.string.learnerprofile_mastery)
        TIME -> t(R.string.learnerprofile_study_hours)
        SCENE -> t(R.string.learnerprofile_class_after_class)
        MATERIAL -> t(R.string.learnerprofile_material_preference)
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
    fun toJson(): JsonObject = buildJsonObject {
        put("generatedAt", generatedAt)
        put("sessionCount", sessionCount)
        put("noteCount", noteCount)
        put("dimensions", buildJsonArray {
            for (d in dimensions) {
                add(buildJsonObject {
                    put("key", d.key)
                    put("label", d.label)
                    put("slices", buildJsonArray {
                        for (s in d.slices) {
                            add(buildJsonObject {
                                put("label", s.label)
                                put("count", s.count)
                                put("ratio", s.ratio)
                            })
                        }
                    })
                    put("inferred", d.inferred)
                    put("evidence", d.evidence)
                    put("weight", d.weight)
                })
            }
        })
        put("varkOverride", varkOverride)
        put("feedback", buildJsonObject {
            for ((k, v) in feedback) put(k, v)
        })
        put("sampleEnough", sampleEnough)
        put("summary", summary)
        put("confirmedNoteCount", confirmedNoteCount)
        put("materialCount", materialCount)
        put("compact", compact)
    }

    companion object {
        fun fromJson(o: JsonObject): LearnerProfile {
            val dims = ArrayList<ProfileDimension>()
            for (d in o.array("dimensions")?.objects().orEmpty()) {
                val slices = ArrayList<ProfileSlice>()
                for (s in d.array("slices")?.objects().orEmpty()) {
                    slices.add(ProfileSlice(s.string("label"), s.int("count"), s.double("ratio")))
                }
                dims.add(
                    ProfileDimension(
                        key = d.string("key"),
                        label = d.string("label"),
                        slices = slices,
                        inferred = d.boolean("inferred"),
                        evidence = d.string("evidence"),
                        weight = d.double("weight", 1.0)
                    )
                )
            }
            val fb = LinkedHashMap<String, Int>()
            val rawFb = o.obj("feedback")
            if (rawFb != null) {
                for ((k, _) in rawFb) fb[k] = rawFb.int(k, 0)
            }
            return LearnerProfile(
                generatedAt = o.long("generatedAt"),
                sessionCount = o.int("sessionCount"),
                noteCount = o.int("noteCount"),
                dimensions = dims,
                varkOverride = o.string("varkOverride"),
                feedback = fb,
                sampleEnough = o.boolean("sampleEnough"),
                summary = o.string("summary"),
                confirmedNoteCount = o.int("confirmedNoteCount"),
                materialCount = o.int("materialCount"),
                compact = o.string("compact")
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
        val json = SettingsStore.getString(KEY_PROFILE_FEEDBACK, "")
        if (json.isEmpty()) return LinkedHashMap()
        val o = parseJsonObject(json) ?: return LinkedHashMap()
        val map = LinkedHashMap<String, Int>()
        for ((k, _) in o) map[k] = o.int(k, 0)
        return map
    }

    suspend fun saveFeedback(map: Map<String, Int>): Boolean {
        val json = buildJsonObject {
            for ((k, v) in map) put(k, v)
        }
        return SettingsStore.putString(KEY_PROFILE_FEEDBACK, json.toString())
    }

    suspend fun loadOverride(): String = SettingsStore.getString(KEY_PROFILE_OVERRIDE, "")

    suspend fun saveOverride(value: String): Boolean =
        SettingsStore.putString(KEY_PROFILE_OVERRIDE, value)

    suspend fun recordFeedback(dimKey: String, useful: Boolean): Boolean =
        applyFeedback(listOf(dimKey), useful)

    /** 一次性应用一组维度的反馈；任一步失败时完整恢复旧反馈内容与版本，避免夹紧回滚误差。 */
    suspend fun applyFeedback(dimKeys: List<String>, useful: Boolean): Boolean {
        if (dimKeys.isEmpty()) return true
        return mutex.withLock {
            val prevRaw = SettingsStore.getString(KEY_PROFILE_FEEDBACK, "")
            val map = loadFeedback()
            for (dimKey in dimKeys) {
                val next = ((map[dimKey] ?: 0) + if (useful) 1 else -1).coerceIn(-4, 4)
                map[dimKey] = next
            }
            if (!saveFeedback(map)) return@withLock false
            if (!bumpCalVersion()) {
                SettingsStore.putString(KEY_PROFILE_FEEDBACK, prevRaw)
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
        val prevFeedback = SettingsStore.getString(KEY_PROFILE_FEEDBACK, "")
        val prevOverride = SettingsStore.getString(KEY_PROFILE_OVERRIDE, "")
        val feedbackOk = SettingsStore.putString(KEY_PROFILE_FEEDBACK, "")
        val overrideOk = SettingsStore.putString(KEY_PROFILE_OVERRIDE, "")
        if (!feedbackOk || !overrideOk) {
            if (feedbackOk) SettingsStore.putString(KEY_PROFILE_FEEDBACK, prevFeedback)
            if (overrideOk) SettingsStore.putString(KEY_PROFILE_OVERRIDE, prevOverride)
            return@withLock false
        }
        if (!bumpCalVersion()) {
            SettingsStore.putString(KEY_PROFILE_FEEDBACK, prevFeedback)
            SettingsStore.putString(KEY_PROFILE_OVERRIDE, prevOverride)
            return@withLock false
        }
        true
    }

    suspend fun calVersion(): Int {
        val raw = SettingsStore.getString(KEY_PROFILE_CAL_VERSION, "0")
        return raw.trim().toIntOrNull() ?: 0
    }

    private suspend fun bumpCalVersion(): Boolean {
        val v = calVersion()
        return SettingsStore.putString(KEY_PROFILE_CAL_VERSION, (v + 1).toString())
    }

    suspend fun saveOverrideWithVersion(value: String): Boolean = mutex.withLock {
        val prevOverride = SettingsStore.getString(KEY_PROFILE_OVERRIDE, "")
        val saved = saveOverride(value)
        if (!saved) return@withLock false
        if (!bumpCalVersion()) {
            SettingsStore.putString(KEY_PROFILE_OVERRIDE, prevOverride)
            return@withLock false
        }
        true
    }

    /** 恢复默认推断来源：清除用户校准偏向，但保留画像反馈权重。 */
    suspend fun clearOverrideWithVersion(): Boolean = saveOverrideWithVersion("")
}
