package com.flownote.learning.model

import com.flownote.learning.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class NoteSource(val value: String) {
    AUDIO("audio"),
    OCR("ocr"),
    HANDWRITING("handwriting"),
    MANUAL("manual"),
    PHOTO("photo"),
    RECORDING("recording"),
    DOCUMENT("document"),
    MEDIA("media"),
    TRANSLATION("translation");

    companion object {
        fun parse(raw: String?): NoteSource = when (raw) {
            "audio" -> AUDIO
            "ocr" -> OCR
            "handwriting" -> HANDWRITING
            "manual" -> MANUAL
            "photo" -> PHOTO
            "recording" -> RECORDING
            "document" -> DOCUMENT
            "media" -> MEDIA
            "translation" -> TRANSLATION
            else -> HANDWRITING
        }
    }
}

enum class MediaType(val value: String) {
    NONE("none"),
    IMAGE("image"),
    AUDIO("audio"),
    VIDEO("video"),
    DOCUMENT("document");

    companion object {
        fun parse(raw: String?): MediaType = when (raw) {
            "image" -> IMAGE
            "audio" -> AUDIO
            "video" -> VIDEO
            "document" -> DOCUMENT
            else -> NONE
        }
    }
}

enum class VerifyState(val value: String) {
    UNCHECKED("unchecked"),
    CONFIRMED("confirmed"),
    CORRECTED("corrected"),
    DOUBT("doubt");

    companion object {
        fun parse(raw: String?): VerifyState? = when (raw) {
            "confirmed" -> CONFIRMED
            "corrected" -> CORRECTED
            "doubt" -> DOUBT
            "unchecked" -> UNCHECKED
            else -> null
        }
    }
}

enum class CardKind(val value: String) {
    REVIEW("review"),
    WRONG("wrong")
}

object StudyScene {
    const val IN_CLASS = "in_class"
    const val AFTER_CLASS = "after_class"
}

object SceneUtil {
    fun label(scene: String): String = if (scene == StudyScene.AFTER_CLASS) t(R.string.data_after_class) else t(R.string.data_in_class)

    fun all(): List<String> = listOf(StudyScene.IN_CLASS, StudyScene.AFTER_CLASS)

    fun normalize(raw: String): String = if (raw == StudyScene.AFTER_CLASS) StudyScene.AFTER_CLASS else StudyScene.IN_CLASS
}

const val TAG_SEP: String = ";"

class NoteItem(
    var id: String,
    var text: String,
    var source: NoteSource,
    var sourceRef: String,
    var timestamp: Long,
    var confidence: Double
) {
    var originalText: String = text
    var verify: VerifyState = if (confidence < 0.75) VerifyState.DOUBT else VerifyState.UNCHECKED
    var mediaUri: String = ""
    var mediaType: MediaType = MediaType.NONE
    var editHistory: String = ""
    var tags: String = ""
    var doubtAdopted: Boolean = false
    /** 绝对创建时间（毫秒）；旧数据为 0 时由会话创建时间 + timestamp 偏移推算。 */
    var createdAt: Long = 0L

    /** 返回这条笔记的绝对创建时间。 */
    fun absoluteCreatedAt(sessionCreatedAt: Long): Long =
        if (createdAt > 0) createdAt else if (sessionCreatedAt > 0) sessionCreatedAt + timestamp else timestamp

    fun createdAtText(sessionCreatedAt: Long): String = formatDateTime(absoluteCreatedAt(sessionCreatedAt))

    fun sourceLabel(): String = when (source) {
        NoteSource.AUDIO -> t(R.string.data_voice_transcription)
        NoteSource.OCR -> t(R.string.data_image_ocr)
        NoteSource.PHOTO -> t(R.string.data_image_ocr)
        NoteSource.RECORDING -> t(R.string.data_live_recording)
        NoteSource.DOCUMENT -> t(R.string.data_document_parse)
        NoteSource.MEDIA -> t(R.string.data_audio_video)
        NoteSource.TRANSLATION -> t(R.string.data_translation)
        NoteSource.MANUAL -> t(R.string.data_mark_doubt)
        else -> t(R.string.data_handwritten_note)
    }

    fun hasMedia(): Boolean = mediaUri.isNotEmpty()

    fun verifyLabel(): String = when (verify) {
        VerifyState.CONFIRMED -> t(R.string.data_verified)
        VerifyState.CORRECTED -> t(R.string.data_corrected)
        VerifyState.DOUBT -> t(R.string.data_to_confirm)
        else -> t(R.string.data_unverified)
    }

    fun confidencePercent(): Int = Math.round(confidence * 100).toInt()

    fun hasHistory(): Boolean = editHistory.isNotEmpty()

    fun historyLines(): List<String> = if (editHistory.isEmpty()) emptyList() else editHistory.split("\n").map { line ->
        // 旧版修正记录在句尾带 HH:mm:ss，仅保留到分钟
        line.replace(Regex("(\\d{1,2}:\\d{2}):\\d{2}\\s*$"), "$1")
    }

    fun tagList(): List<String> {
        if (tags.isEmpty()) return emptyList()
        return tags.split(TAG_SEP).map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun hasTags(): Boolean = tags.isNotEmpty()

    fun applyCorrection(newText: String) {
        val trimmed = newText.trim()
        if (trimmed.isEmpty() || trimmed == text) return
        if (originalText.isEmpty()) originalText = text
        val line = "「" + text + "」→「" + trimmed + "」 " + formatTimeOfDay(System.currentTimeMillis())
        editHistory = if (editHistory.isNotEmpty()) editHistory + "\n" + line else line
        text = trimmed
        verify = VerifyState.CORRECTED
    }
}

class StudySession(
    var id: String,
    var title: String,
    var course: String,
    var createdAt: Long,
    var device: String
) {
    var scene: String = StudyScene.IN_CLASS
    val notes: MutableList<NoteItem> = ArrayList()

    fun sceneLabel(): String = SceneUtil.label(scene)

    fun noteCount(): Int = notes.size

    fun doubtCount(): Int = notes.count { it.verify == VerifyState.DOUBT || it.verify == VerifyState.UNCHECKED }
}

class ReviewCard(
    var id: String,
    var question: String,
    var answer: String,
    var sourceNoteId: String,
    var sourceRef: String
) {
    var mastery: Int = 0
    var reviewCount: Int = 0
    var kind: CardKind = CardKind.REVIEW
    /** 题型：definition / cloze / compare / process / function / fallback（知识点卡）或沿用错题来源题型。 */
    var questionType: String = ""
    /** 错题卡：最近一次错误原因（例如「需巩固时未答出」）。 */
    var errorReason: String = ""
    /** 错题卡：累计错误次数。 */
    var wrongCount: Int = 0
    /** 错题卡：是否已攻克归档（归档后不再计入待复习/错题列表，再次出错会自动恢复）。 */
    var resolved: Boolean = false
    /** 来源知识点内容哈希，用于笔记正文变化时识别卡片内容更新。 */
    var contentHash: String = ""
    var createdAt: Long = 0L
    var lastWrongAt: Long = 0L

    fun masteryLabel(level: Int = mastery): String = when {
        level >= 3 -> t(R.string.data_mastered)
        level == 2 -> t(R.string.data_mostly_mastered)
        level == 1 -> t(R.string.data_needs_review)
        else -> t(R.string.data_not_reviewed)
    }
}

private val DATE_TIME_TAIL = Regex("\\d{4}-\\d{2}-\\d{2}\\s+\\d{1,2}:\\d{2}(\\s*[AaPp][Mm])?\\s*$")

/**
 * 移除旧版本自动追加在来源引用末尾的计时/时间码（例如「语音 · 端侧识别 · 03:12」「录音 00:12」）。
 * 已包含完整日期时间的文本（如新格式创建时间）保持不变，避免误删。
 */
fun sanitizeSourceRef(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return trimmed
    if (DATE_TIME_TAIL.containsMatchIn(trimmed)) return trimmed
    val m = Regex("^(.*?)(?:\\s*·\\s*|\\s+)(\\d{1,5}:\\d{2}(?::\\d{2})?)\\s*$").find(trimmed) ?: return trimmed
    val prefix = m.groupValues[1].trim().trimEnd('·', '-', '—').trim()
    return prefix.ifEmpty { trimmed }
}

/**
 * 移除旧版本资料条目标题末尾的计时/时间码（如「语音转写 · 03:12」「手写笔记 00:12」）。
 * 仅处理带间隔符的旧镜像标题或已知来源前缀，保留新格式创建时间与用户自定义标题。
 */
fun sanitizeMaterialTitle(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return trimmed
    if (DATE_TIME_TAIL.containsMatchIn(trimmed)) return trimmed
    // 仅清理旧版笔记镜像已知来源前缀 + 计时，避免误伤“数学 · 01:30”这类用户自定义标题。
    val knownPrefixes = "语音转写|板书识别|现场拍照|现场录音|文档解析|音视频|翻译|手动存疑|手写笔记|手写批注|Handwritten note|ASR|OCR"
    val dotted = Regex("^($knownPrefixes)\\s*·\\s*\\d{1,5}:\\d{2}(?::\\d{2})?$", RegexOption.IGNORE_CASE).find(trimmed)
    if (dotted != null) return dotted.groupValues[1].trim()
    val spaced = Regex("^(手写笔记|Handwritten note|手写批注)\\s+\\d{1,5}:\\d{2}$", RegexOption.IGNORE_CASE).find(trimmed)
    if (spaced != null) return spaced.groupValues[1].trim()
    return trimmed
}

/** 跟随系统 12/24 小时制设置。 */
fun systemPrefers24Hour(): Boolean {
    return try {
        val ctx = com.flownote.learning.FlowNoteApp.appContext
        android.text.format.DateFormat.is24HourFormat(ctx)
    } catch (e: Throwable) {
        true
    }
}

/** 完整日期时间，精确到分钟：2026-12-24 14:30（12 小时制为 2026-12-24 上午 02:30）。 */
fun formatDateTime(ms: Long): String {
    if (ms <= 0) return ""
    val pattern = if (systemPrefers24Hour()) "yyyy-MM-dd HH:mm" else "yyyy-MM-dd a hh:mm"
    return try {
        SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))
    } catch (e: Throwable) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))
    }
}

/** 日期：2026-12-24。 */
fun formatDateOnly(ms: Long): String {
    if (ms <= 0) return ""
    val pattern = if (systemPrefers24Hour()) "yyyy-MM-dd" else "yyyy-MM-dd"
    return try {
        SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))
    } catch (e: Throwable) {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))
    }
}

/** 时刻，精确到分钟并跟随系统 12/24 小时制：14:30 或 上午 02:30。 */
fun formatTimeOfDay(ms: Long): String {
    if (ms <= 0) return ""
    val pattern = if (systemPrefers24Hour()) "HH:mm" else "a hh:mm"
    return try {
        SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))
    } catch (e: Throwable) {
        SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))
    }
}

fun formatElapsedMinutes(ms: Long): String {
    val totalMinutes = Math.max(0L, ms) / 60000
    val days = totalMinutes / 1440
    val hours = (totalMinutes % 1440) / 60
    val minutes = totalMinutes % 60
    if (days > 0) return t(R.string.data_s_0_d_1_h_2_min, days.toString(), hours.toString(), minutes.toString())
    if (hours > 0) return t(R.string.data_s_0_h_1_min, hours.toString(), minutes.toString())
    return t(R.string.data_s_0_min, minutes.toString())
}

