package com.flownote.learning.model

import java.util.Calendar

private data class Bucket(val label: String, var count: Int)

object ProfileEngine {
    private const val MAX_SLICES = 6
    private const val MIN_SAMPLE = 3

    suspend fun build(sessions: List<StudySession>): LearnerProfile {
        val records = ConfirmedNoteStore.all()
        val feedback = LearnerProfileStore.loadFeedback()
        val override = LearnerProfileStore.loadOverride()
        val materialStats = MaterialStore.stats()
        val masteryJson = StorageService.getString("review_mastery", "{}")
        val mastery = HashMap<String, Int>()
        try {
            val o = org.json.JSONObject(masteryJson)
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = o.opt(k)
                if (v is Number) {
                    val d = v.toDouble()
                    if (d.isFinite() && Math.floor(d) == d) mastery[k] = d.toInt()
                }
            }
        } catch (e: Exception) {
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
            validCardIds.addAll(ReviewCardStore.parseAll(StorageService.getString(ReviewCardStore.KEY_CARDS, "")).map { it.id })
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
            Bucket(t("听觉型 A"), 0),
            Bucket(t("视觉型 V"), 0),
            Bucket(t("读写型 R"), 0)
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
            val rawParts = buckets.joinToString(t("、")) { it.label + " " + it.count.toString() + t(" 条") }
            evidence = t("推断口径：语音/录音记录 → 听觉型 A；板书/拍照记录 → 视觉型 V；") +
                t("手写批注 → 读写型 R。仅统计已确认入库的记录，是记录方式的统计推断，") +
                t("不代表真实认知偏好。") +
                t("当前已应用用户校准：{0}（校准后按该偏向作为主导偏向，饼图、画像摘要与规划问答均按校准结果生效，原始统计仅供参考）。", varkLabel(override)) +
                t("原始统计：{0}。", rawParts)
        } else {
            slices = toSlices(buckets, countSum)
            evidence = t("推断口径：语音/录音记录 → 听觉型 A；板书/拍照记录 → 视觉型 V；") +
                t("手写批注 → 读写型 R。仅统计已确认入库的记录，是记录方式的统计推断，") +
                t("不代表真实认知偏好，请在画像页「校准偏向」修正。")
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
        "A" -> t("听觉型 A")
        "V" -> t("视觉型 V")
        "R" -> t("读写型 R")
        else -> t("跟随推断值")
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
            val name = if (r.course.isNotEmpty()) r.course else t("未命名课程")
            val hit = buckets.firstOrNull { it.label == name }
            if (hit == null) buckets.add(Bucket(name, 1)) else hit.count++
        }
        return ProfileDimension(
            key = ProfileDim.COURSE,
            label = ProfileDim.label(ProfileDim.COURSE),
            slices = toSlices(buckets, total),
            inferred = false,
            evidence = t("直接统计已确认入库记录的 course 字段（按条计数）；未填写课程归入「未命名课程」。"),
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
            evidence = t("来自端侧 Natural Language Kit 分词产出的术语标签，按已确认记录的出现次数统计；") +
                t("最多展示前 {0} 项，其余归「其他」。标签未经语义合并，可能有同义词重复。", MAX_SLICES.toString()),
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.TERM)
        )
    }

    private fun buildWeak(records: List<ConfirmedRecord>, feedback: Map<String, Int>): ProfileDimension {
        val buckets = listOf(
            Bucket(t("低置信度"), 0),
            Bucket(t("曾被标疑"), 0),
            Bucket(t("曾修正"), 0),
            Bucket(t("直接确认"), 0)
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
            evidence = t("按已确认记录的 confidence / 是否曾被 AI 标为疑点 / 是否有修正留痕直接计数；") +
                t("一条记录可能同时命中多项，扇区计数之和可能大于记录数，比例按扇区计数总和归一化。") +
                t("AI 主动发现的疑点须经用户采纳才会反映到这里。"),
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.WEAK)
        )
    }

    private fun buildMastery(mastery: Map<String, Int>, validCardIds: Set<String>, feedback: Map<String, Int>): ProfileDimension {
        val buckets = listOf(
            Bucket(t("未掌握 0"), 0),
            Bucket(t("需巩固 1"), 0),
            Bucket(t("基本掌握 2"), 0),
            Bucket(t("已掌握 3"), 0)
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
            evidence = t("来自复习页「需巩固 / 已掌握」反馈写入的本机 review_mastery 记录；") +
                t("未产生复习反馈的笔记不计入，样本可能偏小。"),
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.MASTERY)
        )
    }

    private fun buildTime(records: List<ConfirmedRecord>, feedback: Map<String, Int>): ProfileDimension {
        val buckets = listOf(
            Bucket(t("早晨 5-8"), 0),
            Bucket(t("上午 8-12"), 0),
            Bucket(t("下午 12-18"), 0),
            Bucket(t("晚上 18-22"), 0),
            Bucket(t("深夜 22-5"), 0)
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
            evidence = t("按已确认记录的实际生成时间的小时段统计；时间为设备本地时间。"),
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
            Bucket(t("课堂内"), inClass),
            Bucket(t("课下"), afterClass)
        )
        return ProfileDimension(
            key = ProfileDim.SCENE,
            label = ProfileDim.label(ProfileDim.SCENE),
            slices = toSlices(buckets, inClass + afterClass),
            inferred = false,
            evidence = t("按已确认记录与上传资料标记的场景（课堂 / 课下）直接计数。") +
                t("采集页可切换场景，规划生成会据此分别给出课堂内与课下的建议。"),
            weight = LearnerProfileStore.weightOf(feedback, ProfileDim.SCENE)
        )
    }

    private fun buildMaterial(mats: MaterialStats, feedback: Map<String, Int>): ProfileDimension {
        val buckets = listOf(
            Bucket(t("中文资料"), mats.zh),
            Bucket(t("外文资料"), mats.en),
            Bucket(t("其他语种"), mats.other)
        )
        val evidence = t("按用户上传资料的语言标记直接计数；已整理 ") +
            mats.categorized.toString() + " / " + mats.total.toString() + t(" 份，") +
            t("常见分类：") + (if (mats.topCategories.isNotEmpty()) mats.topCategories.joinToString("、") else t("暂无")) + "。" +
            t("外文资料会在整理时由云端生成中文摘要与术语对照（需求 6），此处只统计数量，不推断内容。")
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
        if (rest > 0) kept.add(Bucket(t("其他"), rest))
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
            return t("画像为空：请先在笔记页确认记录，或在「资料」页上传学习资料。")
        }
        var vark = t("样本不足")
        var course = t("未知课程")
        var scene = t("未知")
        for (d in dims) {
            if (d.key == ProfileDim.VARK && d.slices.isNotEmpty()) vark = d.slices[0].label
            if (d.key == ProfileDim.COURSE && d.slices.isNotEmpty()) course = d.slices[0].label
            if (d.key == ProfileDim.SCENE && d.slices.isNotEmpty()) {
                scene = d.slices[0].label + " " + Math.round(d.slices[0].ratio * 100).toString() + "%"
            }
        }
        val cal = if (override.isNotEmpty()) t("（已校准）") else t("（推断值，可校准）")
        return t("已确认 ") + confirmed.toString() + t(" 条记录、上传 ") + mats.total.toString() +
            t(" 份资料（") + sessionCount.toString() + t(" 个会话）；主导偏向 ") + vark + cal +
            t("；主要课程：") + course + t("；主要场景：") + scene + "。"
    }

    fun compact(profile: LearnerProfile): String {
        val en = currentLanguage() == LANG_EN
        val sb = StringBuilder()
        sb.append(
            if (en) "[Learner Profile · Local snapshot, on-device statistics, not cloud-generated]\n"
            else "【学习者画像 · 本机快照，端侧统计，非云端生成】\n"
        )
        sb.append(if (en) "Confirmed records " else "已确认记录 ")
            .append(profile.confirmedNoteCount.toString())
            .append(if (en) " / uploaded materials " else " 条 / 上传资料 ")
            .append(profile.materialCount.toString())
            .append(if (en) "; sample sufficient: " else " 份；样本充足：")
            .append(if (profile.sampleEnough) (if (en) "yes" else "是") else (if (en) "no (answer conservatively)" else "否（请保守回答）"))
            .append("\n")
        val weighted = profile.dimensions.filter { Math.abs(it.weight - 1.0) > 0.001 || it.key == ProfileDim.VARK }
        if (weighted.isNotEmpty()) {
            sb.append(if (en) "Dimension weights (adjusted by user feedback): " else "维度权重（按用户反馈调整）：")
            sb.append(weighted.joinToString(if (en) ", " else "、") { d ->
                d.label + " " + String.format(java.util.Locale.US, "%.1f", d.weight)
            })
            sb.append("\n")
        }
        var dominantVark = ""
        var dominantCourse = ""
        var dominantScene = ""
        var topTerms = ""
        var topWeak = ""
        var topTime = ""
        for (d in profile.dimensions) {
            if (d.slices.isEmpty()) continue
            val head = d.slices[0].label + " " + Math.round(d.slices[0].ratio * 100).toString() + "%"
            when (d.key) {
                ProfileDim.VARK -> dominantVark = head
                ProfileDim.COURSE -> dominantCourse = head
                ProfileDim.SCENE -> dominantScene = head
                ProfileDim.TERM -> topTerms = if (d.slices.size > 1) {
                    d.slices[0].label + (if (en) ", " else "、") + d.slices[1].label
                } else d.slices[0].label
                ProfileDim.WEAK -> topWeak = head
                ProfileDim.TIME -> topTime = head
            }
        }
        if (dominantVark.isNotEmpty()) {
            val varkTag = if (profile.varkOverride.isNotEmpty()) {
                if (en) " [User calibrated]" else "【用户校准】"
            } else {
                if (en) " [Inferred; user can calibrate]" else "【推断值，用户可校准】"
            }
            sb.append(if (en) "Learning preference: " else "学习偏向：").append(dominantVark).append(varkTag).append("\n")
        }
        if (dominantCourse.isNotEmpty()) sb.append(if (en) "Main courses: " else "主要课程：").append(dominantCourse).append("\n")
        if (dominantScene.isNotEmpty()) {
            sb.append(if (en) "Learning scene: " else "学习场景：").append(dominantScene)
                .append(if (en) " (plans must separate In Class / After Class)\n" else "（规划须区分课堂内 / 课下）\n")
        }
        if (topTerms.isNotEmpty()) sb.append(if (en) "Top topics: " else "高频知识点：").append(topTerms).append("\n")
        if (topWeak.isNotEmpty()) sb.append(if (en) "Weak areas: " else "薄弱环节：").append(topWeak).append("\n")
        if (topTime.isNotEmpty()) sb.append(if (en) "Main study time: " else "主要学习时段：").append(topTime).append("\n")
        if (profile.materialCount > 0) {
            var lang = ""
            for (d in profile.dimensions) {
                if (d.key == ProfileDim.MATERIAL && d.slices.isNotEmpty()) {
                    lang = d.slices[0].label + " " + Math.round(d.slices[0].ratio * 100).toString() + "%"
                }
            }
            sb.append(if (en) "Material preference: " else "资料偏好：")
                .append(if (lang.isNotEmpty()) lang else (if (en) "No data yet" else "暂无统计")).append("\n")
        }
        if (profile.varkOverride.isNotEmpty()) {
            sb.append(if (en) "User-calibrated preference: " else "用户校准偏向：").append(varkLabel(profile.varkOverride)).append("\n")
        }
        var text = sb.toString()
        val maxLen = if (en) 900 else 820
        if (text.length > maxLen) text = text.take(maxLen) + (if (en) "\n(Profile truncated)" else "\n（画像已截断）")
        return text
    }
}
