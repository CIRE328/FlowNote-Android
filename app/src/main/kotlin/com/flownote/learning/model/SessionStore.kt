package com.flownote.learning.model

import com.flownote.learning.data.NoteEntity
import com.flownote.learning.data.SessionEntity
import com.flownote.learning.data.Storage
import com.flownote.learning.data.StorageBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 会话与笔记的持久化：按行存入 Room（会话表 + 笔记表），写入只落变化的行。
 * [encode] / [decode] 是纯 JSON 编解码，用于接力包线格式。
 */
object SessionStore {
    private const val TAG = "SessionStore"

    /** 读取全部会话；存储不可用或读取失败时返回 null（写库、回滚、删文件等路径必须用它）。 */
    suspend fun loadOrNull(): List<StudySession>? {
        val backend = Storage.backend() ?: return null
        return try {
            // 行读取后的分组与对象映射是 O(n) 的 CPU 工作，放到 IO 线程，避免调用方在主线程上做全量组装。
            withContext(Dispatchers.IO) { readAll(backend) }
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取会话失败", e)
            null
        }
    }

    suspend fun load(): List<StudySession> = loadOrNull() ?: emptyList()

    /**
     * 保存会话；[markImportedPackageId] 非空时，把「该接力包已导入」的标记与本次落库放进同一个事务，
     * 避免「笔记已存、防重放标记没写」导致同一个包被重复导入。
     */
    suspend fun save(sessions: List<StudySession>, markImportedPackageId: String? = null): Boolean {
        val backend = Storage.backend() ?: return false
        return try {
            // 全表读取 + 差异比对 + 写入都在 IO 线程，调用方（界面/用例层）无需自己切线程。
            withContext(Dispatchers.IO) {
                backend.transaction {
                    writeAll(backend, sessions)
                    if (markImportedPackageId != null) {
                        StoreMeta.markImportedInTransaction(backend, markImportedPackageId)
                    }
                }
            }
            true
        } catch (e: Exception) {
            FlowLog.e(TAG, "保存会话失败", e)
            false
        }
    }

    private suspend fun readAll(backend: StorageBackend): List<StudySession> {
        val sessionRows = backend.sessionDao.allSessions()
        val notesBySession = backend.sessionDao.allNotes().groupBy { it.sessionId }
        return sessionRows.map { row ->
            StudySession(
                id = row.id,
                title = row.title,
                course = row.course,
                createdAt = row.createdAt,
                device = row.device,
                scene = SceneUtil.normalize(row.scene),
                notes = notesBySession[row.id].orEmpty().map { it.toNote() }
            )
        }
    }

    /** 只写入变化的行：删除已移除的会话/笔记，upsert 内容或顺序发生变化的行。 */
    private suspend fun writeAll(backend: StorageBackend, sessions: List<StudySession>) {
        val dao = backend.sessionDao
        val existingSessions = dao.allSessions()
        val existingNotes = dao.allNotes()
        val targetSessions = sessions.mapIndexed { index, session -> session.toEntity(index) }
        val targetNotes = sessions.flatMap { session ->
            session.notes.mapIndexed { index, note -> note.toEntity(session.id, index) }
        }

        val targetSessionIds = targetSessions.map { it.id }.toSet()
        val removedSessionIds = existingSessions.map { it.id }.filter { it !in targetSessionIds }
        if (removedSessionIds.isNotEmpty()) dao.deleteSessions(removedSessionIds)

        val existingSessionById = existingSessions.associateBy { it.id }
        val changedSessions = targetSessions.filter { existingSessionById[it.id] != it }
        if (changedSessions.isNotEmpty()) dao.upsertSessions(changedSessions)

        val targetNoteKeys = targetNotes.map { it.key() }.toSet()
        for (stale in existingNotes) {
            if (stale.key() !in targetNoteKeys) dao.deleteNote(stale.sessionId, stale.id)
        }

        val existingNoteByKey = existingNotes.associateBy { it.key() }
        val changedNotes = targetNotes.filter { existingNoteByKey[it.key()] != it }
        if (changedNotes.isNotEmpty()) dao.upsertNotes(changedNotes)
    }

    private fun NoteEntity.key(): String = sessionId + "\u0000" + id

    private fun StudySession.toEntity(sortOrder: Int): SessionEntity = SessionEntity(
        id = id,
        title = title,
        course = course,
        createdAt = createdAt,
        device = device,
        scene = scene,
        sortOrder = sortOrder
    )

    private fun NoteItem.toEntity(sessionId: String, sortOrder: Int): NoteEntity = NoteEntity(
        sessionId = sessionId,
        id = id,
        sortOrder = sortOrder,
        text = text,
        originalText = originalText,
        source = source.value,
        sourceRef = sourceRef,
        timestamp = timestamp,
        confidence = confidence,
        verify = verify.value,
        mediaUri = mediaUri,
        mediaType = mediaType.value,
        editHistory = editHistory,
        tags = tags,
        doubtAdopted = doubtAdopted,
        createdAt = createdAt,
        placeholder = placeholder
    )

    private fun NoteEntity.toNote(): NoteItem = NoteItem(
        id = id,
        text = text,
        source = NoteSource.parse(source),
        sourceRef = sourceRef,
        timestamp = timestamp,
        confidence = confidence,
        originalText = originalText,
        verify = VerifyState.parse(verify) ?: if (confidence < 0.75) VerifyState.DOUBT else VerifyState.UNCHECKED,
        mediaUri = mediaUri,
        mediaType = MediaType.parse(mediaType),
        editHistory = editHistory,
        tags = tags,
        doubtAdopted = doubtAdopted,
        createdAt = createdAt,
        placeholder = placeholder
    )

    fun encode(sessions: List<StudySession>): String = buildJsonArray {
        for (s in sessions) {
            addSession(s)
        }
    }.toString()

    fun decode(json: String): List<StudySession> {
        val result = ArrayList<StudySession>()
        if (json.isBlank()) return result
        val root = Json.parseToJsonElement(json)
        // 合法但非数组的 JSON（如 "{}"）返回空列表；非法 JSON 抛出，由调用方决定备份/降级
        val arr = root as? JsonArray ?: return if (root is JsonObject) result else throw IllegalArgumentException("not a JSON array")
        for (element in arr) {
            val raw = element as? JsonObject ?: continue
            try {
                val id = raw.stringOrNull("id") ?: continue
                val notes = ArrayList<NoteItem>()
                val rawNotes = raw["notes"] as? JsonArray
                if (rawNotes != null) {
                    for (noteElement in rawNotes) {
                        val rawNote = noteElement as? JsonObject ?: continue
                        val noteId = rawNote.stringOrNull("id") ?: continue
                        val confidence = rawNote.doubleOrNull("confidence")
                            ?.takeIf { it.isFinite() && it >= 0 && it <= 1 } ?: 0.95
                        val text = rawNote.stringOrNull("text") ?: ""
                        notes.add(
                            NoteItem(
                                id = noteId,
                                text = text,
                                source = NoteSource.parse(rawNote.stringOrNull("source")),
                                sourceRef = rawNote.stringOrNull("sourceRef") ?: "",
                                timestamp = rawNote.doubleOrNull("timestamp")
                                    ?.takeIf { it.isFinite() && it >= 0 }?.toLong() ?: 0L,
                                confidence = confidence,
                                originalText = rawNote.stringOrNull("originalText") ?: text,
                                verify = VerifyState.parse(rawNote.stringOrNull("verify"))
                                    ?: if (confidence < 0.75) VerifyState.DOUBT else VerifyState.UNCHECKED,
                                mediaUri = rawNote.stringOrNull("mediaUri") ?: "",
                                mediaType = MediaType.parse(rawNote.stringOrNull("mediaType")),
                                editHistory = rawNote.stringOrNull("editHistory") ?: "",
                                tags = rawNote.stringOrNull("tags") ?: "",
                                doubtAdopted = rawNote.booleanOrFalse("doubtAdopted"),
                                createdAt = rawNote.doubleOrNull("createdAt")
                                    ?.takeIf { it.isFinite() && it > 0 }?.toLong() ?: 0L,
                                placeholder = rawNote.booleanOrFalse("placeholder")
                            )
                        )
                    }
                }
                result.add(
                    StudySession(
                        id = id,
                        title = raw.stringOrNull("title") ?: "",
                        course = raw.stringOrNull("course") ?: "",
                        createdAt = raw.longOrNull("createdAt") ?: 0L,
                        device = raw.stringOrNull("device") ?: "",
                        scene = SceneUtil.normalize(raw.stringOrNull("scene") ?: ""),
                        notes = notes
                    )
                )
            } catch (e: Exception) {
                // 跳过损坏会话
                FlowLog.w("SessionStore", "skip corrupt session", e)
            }
        }
        return result
    }

    private fun JsonArrayBuilder.addSession(s: StudySession) {
        add(buildJsonObject {
            put("id", s.id)
            put("title", s.title)
            put("course", s.course)
            put("createdAt", s.createdAt)
            put("device", s.device)
            put("scene", s.scene)
            put("notes", buildJsonArray {
                for (n in s.notes) addNote(n)
            })
        })
    }

    private fun JsonArrayBuilder.addNote(n: NoteItem) {
        add(buildJsonObject {
            put("id", n.id)
            put("text", n.text)
            put("originalText", n.originalText)
            put("source", n.source.value)
            put("sourceRef", n.sourceRef)
            put("timestamp", n.timestamp)
            put("confidence", n.confidence)
            put("verify", n.verify.value)
            put("mediaUri", n.mediaUri)
            put("mediaType", n.mediaType.value)
            put("editHistory", n.editHistory)
            put("tags", n.tags)
            put("doubtAdopted", n.doubtAdopted)
            put("createdAt", n.createdAt)
            put("placeholder", n.placeholder)
        })
    }

    private fun JsonObject.primitiveOrNull(name: String): JsonPrimitive? = this[name] as? JsonPrimitive

    private fun JsonObject.stringOrNull(name: String): String? =
        primitiveOrNull(name)?.takeIf { it.isString }?.content

    private fun JsonObject.doubleOrNull(name: String): Double? {
        val primitive = primitiveOrNull(name) ?: return null
        if (primitive.isString) return null
        return primitive.content.toDoubleOrNull()
    }

    private fun JsonObject.longOrNull(name: String): Long? {
        val d = doubleOrNull(name) ?: return null
        return if (d.isFinite()) d.toLong() else null
    }

    private fun JsonObject.booleanOrFalse(name: String): Boolean {
        val primitive = primitiveOrNull(name) ?: return false
        return !primitive.isString && primitive.content == "true"
    }
}
