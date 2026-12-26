package com.flownote.learning.model

import com.flownote.learning.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.flownote.learning.model.SettingsStore

data class ConfirmedRecord(
    var noteId: String = "",
    var sessionId: String = "",
    var course: String = "",
    var scene: String = "",
    var source: String = "",
    var tags: String = "",
    var confidence: Double = 0.0,
    var corrected: Boolean = false,
    var hadDoubt: Boolean = false,
    var createdAt: Long = 0,
    var confirmedAt: Long = 0,
    var textExcerpt: String = ""
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("noteId", noteId)
        put("sessionId", sessionId)
        put("course", course)
        put("scene", scene)
        put("source", source)
        put("tags", tags)
        put("confidence", confidence)
        put("corrected", corrected)
        put("hadDoubt", hadDoubt)
        put("createdAt", createdAt)
        put("confirmedAt", confirmedAt)
        put("textExcerpt", textExcerpt)
    }

    companion object {
        fun fromJson(o: JsonObject): ConfirmedRecord = ConfirmedRecord(
            noteId = o.string("noteId"),
            sessionId = o.string("sessionId"),
            course = o.string("course"),
            scene = o.string("scene"),
            source = o.string("source"),
            tags = o.string("tags"),
            confidence = o.double("confidence", 0.0),
            corrected = o.boolean("corrected", false),
            hadDoubt = o.boolean("hadDoubt", false),
            createdAt = o.long("createdAt", 0),
            confirmedAt = o.long("confirmedAt", 0),
            textExcerpt = o.string("textExcerpt")
        )
    }
}

object ConfirmedNoteStore {
    private const val KEY_DB = "flownote_confirmed_db_json"
    private const val KEY_VERSION = "flownote_confirmed_db_version"
    private const val EXCERPT_MAX = 60
    private val mutex = Mutex()

    suspend fun all(): List<ConfirmedRecord> {
        val json = SettingsStore.getString(KEY_DB, "")
        if (json.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            val arr = parseJsonArray(json)
            if (arr == null) {
                SettingsStore.putString("flownote_confirmed_db_corrupt", json)
                emptyList()
            } else {
                arr.objects().map { ConfirmedRecord.fromJson(it) }
            }
        }
    }

    suspend fun count(): Int = all().size

    suspend fun has(noteId: String): Boolean = all().any { it.noteId == noteId }

    suspend fun get(noteId: String): ConfirmedRecord? = all().firstOrNull { it.noteId == noteId }

    private fun recordsJson(list: List<ConfirmedRecord>): String = buildJsonArray {
        for (r in list) add(r.toJson())
    }.toString()

    /** 写入 DB 后递增版本；版本写入失败时回滚 DB 到写入前的内容。 */
    private suspend fun writeDbAndBump(nextJson: String, prevJson: String): Boolean {
        val dbOk = SettingsStore.putString(KEY_DB, nextJson)
        if (!dbOk) return false
        if (!bumpVersion()) {
            SettingsStore.putString(KEY_DB, prevJson)
            return false
        }
        return true
    }

    suspend fun restore(record: ConfirmedRecord): Boolean {
        var ok = false
        mutex.withLock {
            val prevJson = SettingsStore.getString(KEY_DB, "")
            val list = all()
            val next = ArrayList<ConfirmedRecord>()
            var replaced = false
            for (r in list) {
                if (r.noteId == record.noteId) {
                    next.add(record)
                    replaced = true
                } else next.add(r)
            }
            if (!replaced) next.add(record)
            ok = writeDbAndBump(recordsJson(next), prevJson)
        }
        return ok
    }

    private fun buildRecord(
        note: NoteItem, sessionId: String, course: String, scene: String, sessionCreatedAt: Long, confirmedAt: Long
    ): ConfirmedRecord {
        val excerpt = if (note.text.length > EXCERPT_MAX) note.text.take(EXCERPT_MAX) else note.text
        val absoluteCreated = note.absoluteCreatedAt(sessionCreatedAt).takeIf { it > 0 } ?: confirmedAt
        return ConfirmedRecord(
            noteId = note.id,
            sessionId = sessionId,
            course = if (course.trim().isNotEmpty()) course.trim() else t(R.string.confirmednote_untitled_course),
            scene = if (scene == StudyScene.AFTER_CLASS) StudyScene.AFTER_CLASS else StudyScene.IN_CLASS,
            source = note.source.value,
            tags = note.tags,
            confidence = note.confidence,
            corrected = note.hasHistory(),
            hadDoubt = note.verify == VerifyState.DOUBT || note.doubtAdopted,
            createdAt = absoluteCreated,
            confirmedAt = confirmedAt,
            textExcerpt = excerpt
        )
    }

    private suspend fun putUnlocked(
        note: NoteItem, sessionId: String, course: String, scene: String, sessionCreatedAt: Long
    ): Boolean {
        val prevJson = SettingsStore.getString(KEY_DB, "")
        val list = all()
        val record = buildRecord(note, sessionId, course, scene, sessionCreatedAt, System.currentTimeMillis())
        val next = ArrayList<ConfirmedRecord>()
        var replaced = false
        for (r in list) {
            if (r.noteId == note.id) {
                next.add(record)
                replaced = true
            } else next.add(r)
        }
        if (!replaced) next.add(record)
        return writeDbAndBump(recordsJson(next), prevJson)
    }

    suspend fun put(note: NoteItem, sessionId: String, course: String, scene: String, sessionCreatedAt: Long): Boolean {
        var ok = false
        mutex.withLock { ok = putUnlocked(note, sessionId, course, scene, sessionCreatedAt) }
        return ok
    }

    suspend fun remove(noteId: String): Boolean {
        var ok = false
        mutex.withLock {
            val prevJson = SettingsStore.getString(KEY_DB, "")
            val list = all()
            val next = list.filter { it.noteId != noteId }
            ok = writeDbAndBump(recordsJson(next), prevJson)
        }
        return ok
    }

    suspend fun clear(): Boolean {
        var ok = false
        mutex.withLock {
            val prevJson = SettingsStore.getString(KEY_DB, "")
            ok = writeDbAndBump("", prevJson)
        }
        return ok
    }

    /**
     * 以会话中的确认状态为准对账确认库：补齐缺失记录、更新内容变化记录、移除不再处于已确认/已修正状态的记录。
     * 同一批写盘一次，失败时回滚。
     */
    suspend fun syncFromSessions(sessions: List<StudySession>): Boolean {
        var allOk = true
        mutex.withLock {
            val existing = all()
            val prevJson = SettingsStore.getString(KEY_DB, "")
            val existingMap = existing.associateBy { it.noteId }
            val next = ArrayList<ConfirmedRecord>()
            val confirmedPairs = ArrayList<Pair<NoteItem, StudySession>>()
            val seen = HashSet<String>()
            for (session in sessions) {
                for (note in session.notes) {
                    val inDbState = note.verify == VerifyState.CONFIRMED || note.verify == VerifyState.CORRECTED
                    if (!inDbState || !seen.add(note.id)) continue
                    val rebuilt = buildRecord(note, session.id, session.course, session.scene, session.createdAt, System.currentTimeMillis())
                    val old = existingMap[note.id]
                    if (old != null) {
                        val unchanged = old.sessionId == rebuilt.sessionId && old.course == rebuilt.course &&
                            old.scene == rebuilt.scene && old.source == rebuilt.source && old.tags == rebuilt.tags &&
                            old.confidence == rebuilt.confidence && old.corrected == rebuilt.corrected &&
                            old.hadDoubt == rebuilt.hadDoubt && old.createdAt == rebuilt.createdAt &&
                            old.textExcerpt == rebuilt.textExcerpt
                        next.add(if (unchanged) old else rebuilt.copy(confirmedAt = old.confirmedAt))
                    } else {
                        next.add(rebuilt)
                    }
                    confirmedPairs.add(note to session)
                }
            }
            val changed = existing.size != next.size || next.any { existingMap[it.noteId] != it }
            if (changed && !writeDbAndBump(recordsJson(next), prevJson)) {
                allOk = false
                return@withLock
            }
            // 对所有已确认记录对账/补齐镜像：不仅处理新增记录，也同步接力修正后的旧记录与旧版缺字段镜像。
            for ((note, session) in confirmedPairs) {
                if (!MaterialStore.ensureFromNote(note, session.course, session.scene, session.createdAt)) allOk = false
            }
        }
        return allOk
    }

    suspend fun version(): Int {
        val raw = SettingsStore.getString(KEY_VERSION, "0")
        return raw.trim().toIntOrNull() ?: 0
    }

    private suspend fun bumpVersion(): Boolean {
        val v = version()
        return SettingsStore.putString(KEY_VERSION, (v + 1).toString())
    }
}
