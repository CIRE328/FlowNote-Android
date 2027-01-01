package com.flownote.learning.model

import com.flownote.learning.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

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

    fun normalize(raw: String): String = if (raw == StudyScene.AFTER_CLASS) StudyScene.AFTER_CLASS else StudyScene.IN_CLASS
}

const val TAG_SEP: String = ";"

/**
 * 笔记条目：不可变值对象，任何修改都通过 [copy] 产生新实例。
 * 旧代码里的「先改字段再整表保存」改为「copy 后替换进会话」，由 [StudySession] 的更新辅助函数完成。
 */
data class NoteItem(
    val id: String,
    val text: String,
    val source: NoteSource,
    val sourceRef: String,
    val timestamp: Long,
    val confidence: Double,
    val originalText: String = text,
    val verify: VerifyState = if (confidence < 0.75) VerifyState.DOUBT else VerifyState.UNCHECKED,
    val mediaUri: String = "",
    val mediaType: MediaType = MediaType.NONE,
    val editHistory: String = "",
    val tags: String = "",
    val doubtAdopted: Boolean = false,
    /** 绝对创建时间（毫秒）；为 0 时由 sessionCreatedAt + timestamp 偏移推算。 */
    val createdAt: Long = 0L,
    /**
     * 占位笔记标记：OCR 未识别到文字时生成的提示占位内容。
     * 业务判断一律用该标记，不再比较本地化文案（切换语言后判断才会失效）。
     */
    val placeholder: Boolean = false
) {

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

    fun verifyLabel(): String = when (verify) {
        VerifyState.CONFIRMED -> t(R.string.data_verified)
        VerifyState.CORRECTED -> t(R.string.data_corrected)
        VerifyState.DOUBT -> t(R.string.data_to_confirm)
        else -> t(R.string.data_unverified)
    }

    fun confidencePercent(): Int = (confidence * 100).roundToInt()

    fun hasHistory(): Boolean = editHistory.isNotEmpty()

    fun historyLines(): List<String> = if (editHistory.isEmpty()) emptyList() else editHistory.split("\n")

    fun tagList(): List<String> {
        if (tags.isEmpty()) return emptyList()
        return tags.split(TAG_SEP).map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun hasTags(): Boolean = tags.isNotEmpty()

    /** 记录一次正文修正并返回新实例；内容未变化时返回自身。 */
    fun applyCorrection(newText: String): NoteItem {
        val trimmed = newText.trim()
        if (trimmed.isEmpty() || trimmed == text) return this
        val open = t(R.string.punct_quote_open)
        val close = t(R.string.punct_quote_close)
        val line = open + text + close + "→" + open + trimmed + close + " " + formatTimeOfDay(System.currentTimeMillis())
        return copy(
            originalText = if (originalText.isEmpty()) text else originalText,
            editHistory = if (editHistory.isNotEmpty()) editHistory + "\n" + line else line,
            text = trimmed,
            verify = VerifyState.CORRECTED
        )
    }

    /** 在修正历史末尾追加一行并返回新实例（用于疑点采纳等不改写正文的留痕）。 */
    fun appendHistory(line: String): NoteItem =
        copy(editHistory = if (editHistory.isNotEmpty()) editHistory + "\n" + line else line)
}

/**
 * 学习会话：不可变值对象，笔记列表为只读视图。
 * 所有增删改都通过下面的辅助函数返回新会话，避免原地修改导致界面状态无法感知变化。
 */
data class StudySession(
    val id: String,
    val title: String,
    val course: String,
    val createdAt: Long,
    val device: String,
    val scene: String = StudyScene.IN_CLASS,
    val notes: List<NoteItem> = emptyList()
) {
    fun sceneLabel(): String = SceneUtil.label(scene)

    fun noteCount(): Int = notes.size

    fun doubtCount(): Int = notes.count { it.verify == VerifyState.DOUBT || it.verify == VerifyState.UNCHECKED }

    fun findNote(noteId: String): NoteItem? = notes.firstOrNull { it.id == noteId }

    fun addNote(note: NoteItem): StudySession = copy(notes = notes + note)

    fun removeNote(noteId: String): StudySession = copy(notes = notes.filter { it.id != noteId })

    /** 按 id 替换笔记；不存在时追加到末尾。 */
    fun replaceNote(note: NoteItem): StudySession {
        val index = notes.indexOfFirst { it.id == note.id }
        return if (index < 0) {
            copy(notes = notes + note)
        } else {
            copy(notes = notes.toMutableList().also { it[index] = note })
        }
    }

    /** 对指定笔记应用变换；笔记不存在时原样返回。 */
    fun updateNote(noteId: String, transform: (NoteItem) -> NoteItem): StudySession {
        val index = notes.indexOfFirst { it.id == noteId }
        if (index < 0) return this
        val updated = transform(notes[index])
        if (updated == notes[index]) return this
        return copy(notes = notes.toMutableList().also { it[index] = updated })
    }

    /** 对全部笔记应用变换，保持原有顺序。 */
    fun mapNotes(transform: (NoteItem) -> NoteItem): StudySession {
        val mapped = notes.map(transform)
        return if (mapped == notes) this else copy(notes = mapped)
    }
}

/** 在会话列表中定位笔记。 */
fun List<StudySession>.findNote(noteId: String): NoteItem? {
    for (session in this) {
        val note = session.findNote(noteId)
        if (note != null) return note
    }
    return null
}

/** 对指定会话应用变换，返回新的会话列表；会话不存在时原样返回。 */
fun List<StudySession>.updateSession(sessionId: String, transform: (StudySession) -> StudySession): List<StudySession> {
    val index = indexOfFirst { it.id == sessionId }
    if (index < 0) return this
    val updated = transform(this[index])
    if (updated == this[index]) return this
    return toMutableList().also { it[index] = updated }
}

/** 对指定笔记应用变换（跨会话查找），返回新的会话列表；笔记不存在时原样返回。 */
fun List<StudySession>.updateNote(noteId: String, transform: (NoteItem) -> NoteItem): List<StudySession> {
    var changed = false
    val mapped = map { session ->
        val updated = session.updateNote(noteId) { transform(it) }
        if (updated !== session) changed = true
        updated
    }
    return if (changed) mapped else this
}

/** 按 id 替换或追加一条笔记，返回新的会话列表。 */
fun List<StudySession>.replaceNote(note: NoteItem, sessionId: String? = null): List<StudySession> {
    val index = if (sessionId != null) indexOfFirst { it.id == sessionId } else -1
    if (index >= 0) return toMutableList().also { it[index] = this[index].replaceNote(note) }
    val ownerIndex = indexOfFirst { it.findNote(note.id) != null }
    if (ownerIndex < 0) return this
    return toMutableList().also { it[ownerIndex] = this[ownerIndex].replaceNote(note) }
}

data class ReviewCard(
    val id: String,
    val question: String,
    val answer: String,
    val sourceNoteId: String,
    val sourceRef: String,
    val mastery: Int = 0,
    val kind: CardKind = CardKind.REVIEW,
    /** 题型：definition / cloze / compare / process / function / fallback（知识点卡）或沿用错题来源题型。 */
    val questionType: String = "",
    /** 错题卡：最近一次错误原因（例如「需巩固时未答出」）。 */
    val errorReason: String = "",
    /** 错题卡：累计错误次数。 */
    val wrongCount: Int = 0,
    /** 错题卡：是否已攻克归档（归档后不再计入待复习/错题列表，再次出错会自动恢复）。 */
    val resolved: Boolean = false,
    /** 来源知识点内容哈希，用于笔记正文变化时识别卡片内容更新。 */
    val contentHash: String = "",
    val createdAt: Long = 0L,
    val lastWrongAt: Long = 0L,
    /** 来源笔记所属会话，仅用于落库时挂 (sessionId, sourceNoteId) 外键；UI 不读取。 */
    val sessionId: String = ""
) {
    fun masteryLabel(level: Int = mastery): String = when {
        level >= 3 -> t(R.string.data_mastered)
        level == 2 -> t(R.string.data_mostly_mastered)
        level == 1 -> t(R.string.data_needs_review)
        else -> t(R.string.data_not_reviewed)
    }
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
    val totalMinutes = maxOf(0L, ms) / 60000
    val days = totalMinutes / 1440
    val hours = (totalMinutes % 1440) / 60
    val minutes = totalMinutes % 60
    if (days > 0) return t(R.string.data_s_0_d_1_h_2_min, days.toString(), hours.toString(), minutes.toString())
    if (hours > 0) return t(R.string.data_s_0_h_1_min, hours.toString(), minutes.toString())
    return t(R.string.data_s_0_min, minutes.toString())
}

