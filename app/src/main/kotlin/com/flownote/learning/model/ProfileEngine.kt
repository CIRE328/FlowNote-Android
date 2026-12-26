package com.flownote.learning.model

import com.flownote.learning.R
import java.util.Calendar
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

private data class Bucket(val label: String, var count: Int)

object ProfileEngine {
    private const val MAX_SLICES = 6
    private const val MIN_SAMPLE = 3

    suspend fun build(sessions: List<StudySession>): LearnerProfile {
        val records = ConfirmedNoteStore.all()
        val feedback = LearnerProfileStore.loadFeedback()
        val override = LearnerProfileStore.loadOverride()
        val materialStats = MaterialStore.stats()
        val masteryJson = SettingsStore.getString("review_mastery", "{}")
        val mastery = HashMap<String, Int>()
        val o = parseJsonObject(masteryJson)
        if (o != null) {
            for ((k, v) in o) {
                val p = v as? JsonPrimitive ?: continue
                if (p.isString) continue
                val d = p.content.toDoubleOrNull() ?: continue
                if (d.isFinite() && floor(d) == d) mastery[k] = d.toInt()
            }
        }
        val validCardIds = HashSet<String>()
        for (session in sessions) {
            for (note in session.notes) {
                // 新规则：待确认笔记不再生成卡片；已入库笔记保留旧版单卡 id 兼容，再并入库中已落盘的多知识点卡/错题卡。
                if (note.verify == VerifyState.CONFIRMED || note.verify == VerifyState.CORRECTED) {
                    validCardIds.add("card-" + note.id)
                }
            }
        }
        try {
            validCardIds.addAll(ReviewCardStore.parseAll(SettingsStore.getString(ReviewCardStore.KEY_CARDS, "")).map { it.id })
        } catch (e: Exception) {
        }
        val dimensions = listOf(
            buildVark(records, feedback, override),
            buildCourse(records, feedback),
            buildTerms(records, feedback),
            buildWeak(records, feedback),
            buildMastery(mastery, validCardIds, feedback),
            buildTime(records, feedback),
            buildScene(records, materialStats, feedback),
            buildMaterial(materialStats, feedback)
        )
        val sampleCount = records.size + materialStats.total
        val profile = LearnerProfile(
            generatedAt = System.currentTimeMillis(),
            sessionCount = sessions.size,
            noteCount = records.size,
            dimensions = dimensions,
            varkOverride = override,
            feedback = feedback,
            sampleEnough = sampleCount >= MIN_SAMPLE,
            summary = summary(records.size, materialStats, sessions.size, dimensions, override),
            confirmedNoteCount = records.size,
            materialCount = materialStats.total,
            compact = ""
        )
        profile.compact = compact(profile)
        return profile
    }

    private fun buildVark(records: List<ConfirmedRecord>, feedback: Map<String, Int>, override: String): ProfileDimension {
        val buckets = listOf(
            Bucket(t(R.string.profile_auditory_a), 0),
            Bucket(t(R.string.profile_visual_v), 0),
            Bucket(t(R.string.profile_read_write_r), 0)
        )
        for (r in records) {
            when (r.source) {
                NoteSource.AUDIO.value, NoteSource.RECORDING.value -> buckets[0].count++
                NoteSource.OCR.value, NoteSource.PHOTO.value -> buckets[1].count++
                else -> buckets[2].count++
            }
        }
        val overrideIdx = varkIndex(override)
        val calibrated = overrideIdx >= 0
        val countSum = buckets[0].count + buckets[1].count + buckets[2].count
        val slices: List<ProfileSlice>
        val evidence: String
        if (calibrated) {
            // 校准真正生效：用户选定的偏向作为主导结果，切片按校准结果呈现（占比 100%），
            // 而不是仅把原桶挪到第一位；原始记录方式的统计仍完整保留在数据口径中，恢复默认推断后可还原。
            val effectiveCount = if (countSum > 0) countSum else 1
            slices = listOf(ProfileSlice(buckets[overrideIdx].label, effectiveCount, 1.0))
            val rawParts = buckets.joinToString(t(R.string.edgeskill_k641e74)) { it.label + " " + it.count.toString() + t(R.string.edgeskill_items) }
            evidence = t(R.string.profile_inference_basis_voice_recording_auditory) +
                t(R.string.profile_handwriting_read_write_r_counts_only_con) +
                t(R.string.profile_does_not_represent_real_cognitive_prefer) +
                t(R.string.profile_user_calibration_applied_0_this_preferen, varkLabel(override)) +
                t(R.string.profile_raw_statistics_0, rawParts)
        } else {
            slices = toSlices(buckets, countSum)
            evidence = t(R.string.profile_inference_basis_voice_recording_auditory) +
                t(R.string.profile_handwriting_read_write_r_counts_only_con) +
                t(R.string.profile_not_true_cognitive_preference_correct_it)
        }
        return ProfileDimension(
            key = ProfileDim.VARK,
            label = ProfileDim.label(ProfileDim.VARK),
            slices = slices,
            inferred = !calibrated,
            evidence = evidence,
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.VARK)
        )
    }

    /** VARK 偏向值（A/V/R）对应的可读名称；空值表示跟随默认推断。 */
    fun varkLabel(value: String): String = when (value) {
        "A" -> t(R.string.profile_auditory_a)
        "V" -> t(R.string.profile_visual_v)
        "R" -> t(R.string.profile_read_write_r)
        else -> t(R.string.profile_follow_inferred)
    }

    private fun varkIndex(override: String): Int = when (override) {
        "A" -> 0
        "V" -> 1
        "R" -> 2
        else -> -1
    }

    private fun buildCourse(records: List<ConfirmedRecord>, feedback: Map<String, Int>): ProfileDimension {
        val buckets = ArrayList<Bucket>()
        var total = 0
        for (r in records) {
            total++
            val name = if (r.course.isNotEmpty()) r.course else t(R.string.confirmednote_untitled_course)
            val hit = buckets.firstOrNull { it.label == name }
            if (hit == null) buckets.add(Bucket(name, 1)) else hit.count++
        }
        return ProfileDimension(
            key = ProfileDim.COURSE,
            label = ProfileDim.label(ProfileDim.COURSE),
            slices = toSlices(buckets, total),
            inferred = false,
            evidence = t(R.string.profile_counts_the_course_field_of_confirmed_rec),
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.COURSE)
        )
    }

    private fun buildTerms(records: List<ConfirmedRecord>, feedback: Map<String, Int>): ProfileDimension {
        val buckets = ArrayList<Bucket>()
        var total = 0
        for (r in records) {
            if (r.tags.isEmpty()) continue
            for (tag in r.tags.split(";")) {
                val trimmed = tag.trim()
                if (trimmed.isEmpty() || trimmed.contains("·")) continue
                total++
                val hit = buckets.firstOrNull { it.label == trimmed }
                if (hit == null) buckets.add(Bucket(trimmed, 1)) else hit.count++
            }
        }
        return ProfileDimension(
            key = ProfileDim.TERM,
            label = ProfileDim.label(ProfileDim.TERM),
            slices = toSlices(buckets, total),
            inferred = false,
            evidence = t(R.string.profile_from_term_tags_produced_by_on_device_nat) +
                t(R.string.profile_shows_up_to_the_top_0_items_the_rest_und, MAX_SLICES.toString()),
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.TERM)
        )
    }

    private fun buildWeak(records: List<ConfirmedRecord>, feedback: Map<String, Int>): ProfileDimension {
        val buckets = listOf(
            Bucket(t(R.string.profile_low_confidence), 0),
            Bucket(t(R.string.profile_once_doubtful), 0),
            Bucket(t(R.string.profile_once_corrected), 0),
            Bucket(t(R.string.goalplan_directly_confirmed), 0)
        )
        for (r in records) {
            if (r.confidence < 0.75) buckets[0].count++
            if (r.hadDoubt) buckets[1].count++
            if (r.corrected) buckets[2].count++
            if (!r.hadDoubt && !r.corrected) buckets[3].count++
        }
        return ProfileDimension(
            key = ProfileDim.WEAK,
            label = ProfileDim.label(ProfileDim.WEAK),
            slices = toSlices(buckets, records.size),
            inferred = false,
            evidence = t(R.string.profile_directly_counts_confirmed_records_confid) +
                t(R.string.profile_a_record_may_hit_multiple_items_so_the_s) +
                t(R.string.profile_ai_discovered_doubts_are_reflected_here),
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.WEAK)
        )
    }

    private fun buildMastery(mastery: Map<String, Int>, validCardIds: Set<String>, feedback: Map<String, Int>): ProfileDimension {
        val buckets = listOf(
            Bucket(t(R.string.profile_not_mastered_0), 0),
            Bucket(t(R.string.profile_needs_review_1), 0),
            Bucket(t(R.string.profile_mostly_mastered_2), 0),
            Bucket(t(R.string.profile_mastered_3), 0)
        )
        var total = 0
        for ((cardId, raw) in mastery) {
            // 只统计当前仍存在的笔记卡片，避免已删除笔记的残留掌握度污染画像。
            if (cardId !in validCardIds) continue
            if (raw in 0..3) {
                buckets[raw].count++
                total++
            }
        }
        return ProfileDimension(
            key = ProfileDim.MASTERY,
            label = ProfileDim.label(ProfileDim.MASTERY),
            slices = toSlices(buckets, total),
            inferred = false,
            evidence = t(R.string.profile_from_local_review_mastery_records_writte) +
                t(R.string.profile_notes_without_review_feedback_are_exclud),
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.MASTERY)
        )
    }

    private fun buildTime(records: List<ConfirmedRecord>, feedback: Map<String, Int>): ProfileDimension {
        val buckets = listOf(
            Bucket(t(R.string.profile_morning_5_8), 0),
            Bucket(t(R.string.profile_forenoon_8_12), 0),
            Bucket(t(R.string.profile_afternoon_12_18), 0),
            Bucket(t(R.string.profile_evening_18_22), 0),
            Bucket(t(R.string.profile_late_night_22_5), 0)
        )
        val cal = Calendar.getInstance()
        for (r in records) {
            cal.timeInMillis = r.createdAt
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val idx = when {
                hour in 5..7 -> 0
                hour in 8..11 -> 1
                hour in 12..17 -> 2
                hour in 18..21 -> 3
                else -> 4
            }
            buckets[idx].count++
        }
        return ProfileDimension(
            key = ProfileDim.TIME,
            label = ProfileDim.label(ProfileDim.TIME),
            slices = toSlices(buckets, records.size),
            inferred = false,
            evidence = t(R.string.profile_counted_by_the_hour_range_of_confirmed_r),
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.TIME)
        )
    }

    private fun buildScene(records: List<ConfirmedRecord>, mats: MaterialStats, feedback: Map<String, Int>): ProfileDimension {
        var inClass = mats.inClass
        var afterClass = mats.afterClass
        for (r in records) {
            if (r.scene == StudyScene.AFTER_CLASS) afterClass++ else inClass++
        }
        val buckets = listOf(
            Bucket(t(R.string.profile_in_class), inClass),
            Bucket(t(R.string.data_after_class), afterClass)
        )
        return ProfileDimension(
            key = ProfileDim.SCENE,
            label = ProfileDim.label(ProfileDim.SCENE),
            slices = toSlices(buckets, inClass + afterClass),
            inferred = false,
            evidence = t(R.string.profile_directly_counts_the_scene_in_class_after) +
                t(R.string.profile_the_scene_can_be_switched_on_the_capture),
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.SCENE)
        )
    }

    private fun buildMaterial(mats: MaterialStats, feedback: Map<String, Int>): ProfileDimension {
        val buckets = listOf(
            Bucket(t(R.string.profile_chinese_materials), mats.zh),
            Bucket(t(R.string.profile_foreign_materials), mats.en),
            Bucket(t(R.string.material_other_languages), mats.other)
        )
        val evidence = t(R.string.profile_counts_uploaded_materials_by_language_ta) +
            mats.categorized.toString() + " / " + mats.total.toString() + t(R.string.profile_files) +
            t(R.string.profile_common_categories) + (if (mats.topCategories.isNotEmpty()) mats.topCategories.joinToString("、") else t(R.string.profile_none)) + "。" +
            t(R.string.profile_chinese_summaries_and_terminology_notes)
        return ProfileDimension(
            key = ProfileDim.MATERIAL,
            label = ProfileDim.label(ProfileDim.MATERIAL),
            slices = toSlices(buckets, mats.total),
            inferred = false,
            evidence = evidence,
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.MATERIAL)
        )
    }

    private fun toSlices(buckets: List<Bucket>, total: Int): List<ProfileSlice> {
        val sorted = buckets.filter { it.count > 0 }.sortedByDescending { it.count }
        val kept = ArrayList<Bucket>()
        var rest = 0
        for (i in sorted.indices) {
            if (i < MAX_SLICES) kept.add(sorted[i]) else rest += sorted[i].count
        }
        if (rest > 0) kept.add(Bucket(t(R.string.profile_other), rest))
        val base = if (total > 0) total else 1
        val slices = kept.map { ProfileSlice(it.label, it.count, it.count.toDouble() / base) }
        val sum = slices.sumOf { it.count }
        if (sum > 0 && sum != total) {
            return slices.map { ProfileSlice(it.label, it.count, it.count.toDouble() / sum) }
        }
        return slices
    }

    private fun summary(
        confirmed: Int, mats: MaterialStats, sessionCount: Int,
        dims: List<ProfileDimension>, override: String
    ): String {
        if (confirmed == 0 && mats.total == 0) {
            return t(R.string.profile_profile_is_empty_confirm_records_on_the)
        }
        var vark = t(R.string.profile_insufficient_samples)
        var course = t(R.string.profile_unknown_course)
        var scene = t(R.string.profile_unknown)
        for (d in dims) {
            if (d.key == ProfileDim.VARK && d.slices.isNotEmpty()) vark = d.slices[0].label
            if (d.key == ProfileDim.COURSE && d.slices.isNotEmpty()) course = d.slices[0].label
            if (d.key == ProfileDim.SCENE && d.slices.isNotEmpty()) {
                scene = d.slices[0].label + " " + (d.slices[0].ratio * 100).roundToLong().toString() + "%"
            }
        }
        val cal = if (override.isNotEmpty()) t(R.string.profile_calibrated) else t(R.string.profile_inferred_calibratable)
        return t(R.string.profile_confirmed) + confirmed.toString() + t(R.string.profile_records_uploaded) + mats.total.toString() +
            t(R.string.profile_files_2) + sessionCount.toString() + t(R.string.profile_sessions_dominant_preference) + vark + cal +
            t(R.string.profile_main_course) + course + t(R.string.profile_main_scene) + scene + "。"
    }

    fun compact(profile: LearnerProfile): String {
        val en = currentLanguage() == LANG_EN
        var text = buildString {
            append(
                t(R.string.profile_learner_profile_local_snapshot_on_device)
            )
            append(t(R.string.profile_confirmed_records))
                .append(profile.confirmedNoteCount.toString())
                .append(t(R.string.profile_uploaded_materials))
                .append(profile.materialCount.toString())
                .append(t(R.string.profile_sample_sufficient))
                .append(if (profile.sampleEnough) (t(R.string.profile_prompt_yes)) else (t(R.string.profile_no_answer_conservatively)))
                .append("\n")
            val weighted = profile.dimensions.filter { abs(it.weight - 1.0) > 0.001 || it.key == ProfileDim.VARK }
            if (weighted.isNotEmpty()) {
                append(t(R.string.profile_dimension_weights_adjusted_by_user_feedb))
                append(weighted.joinToString(t(R.string.edgeskill_k641e74)) { d ->
                    d.label + " " + "%.1f".format(java.util.Locale.US, d.weight)
                })
                append("\n")
            }
            var dominantVark = ""
            var dominantCourse = ""
            var dominantScene = ""
            var topTerms = ""
            var topWeak = ""
            var topTime = ""
            for (d in profile.dimensions) {
                if (d.slices.isEmpty()) continue
                val head = d.slices[0].label + " " + (d.slices[0].ratio * 100).roundToLong().toString() + "%"
                when (d.key) {
                    ProfileDim.VARK -> dominantVark = head
                    ProfileDim.COURSE -> dominantCourse = head
                    ProfileDim.SCENE -> dominantScene = head
                    ProfileDim.TERM -> topTerms = if (d.slices.size > 1) {
                        d.slices[0].label + (t(R.string.edgeskill_k641e74)) + d.slices[1].label
                    } else d.slices[0].label
                    ProfileDim.WEAK -> topWeak = head
                    ProfileDim.TIME -> topTime = head
                }
            }
            if (dominantVark.isNotEmpty()) {
                val varkTag = if (profile.varkOverride.isNotEmpty()) {
                    t(R.string.profile_user_calibrated_2)
                } else {
                    t(R.string.profile_inferred_user_can_calibrate)
                }
                append(t(R.string.profile_learning_preference)).append(dominantVark).append(varkTag).append("\n")
            }
            if (dominantCourse.isNotEmpty()) append(t(R.string.profile_main_courses)).append(dominantCourse).append("\n")
            if (dominantScene.isNotEmpty()) {
                append(t(R.string.profile_learning_scene)).append(dominantScene)
                    .append(t(R.string.profile_plans_must_separate_in_class_after_class))
            }
            if (topTerms.isNotEmpty()) append(t(R.string.profile_top_topics)).append(topTerms).append("\n")
            if (topWeak.isNotEmpty()) append(t(R.string.profile_weak_areas)).append(topWeak).append("\n")
            if (topTime.isNotEmpty()) append(t(R.string.profile_main_study_time)).append(topTime).append("\n")
            if (profile.materialCount > 0) {
                var lang = ""
                for (d in profile.dimensions) {
                    if (d.key == ProfileDim.MATERIAL && d.slices.isNotEmpty()) {
                        lang = d.slices[0].label + " " + (d.slices[0].ratio * 100).roundToLong().toString() + "%"
                    }
                }
                append(t(R.string.profile_material_preference))
                    .append(if (lang.isNotEmpty()) lang else (t(R.string.profile_prompt_no_data_yet))).append("\n")
            }
            if (profile.varkOverride.isNotEmpty()) {
                append(t(R.string.profile_user_calibrated_preference)).append(varkLabel(profile.varkOverride)).append("\n")
            }
        }
        val maxLen = if (en) 900 else 820
        if (text.length > maxLen) text = text.take(maxLen) + (t(R.string.profile_profile_truncated))
        return text
    }
}
