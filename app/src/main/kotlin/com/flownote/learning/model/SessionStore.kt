package com.flownote.learning.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.flownote.learning.model.SettingsStore

/**
 * 会话与笔记的持久化：整表以 JSON 存入 Preferences DataStore（单进程、异步写入）。
 * 编解码使用 kotlinx.serialization 的 JSON 树 API，对历史脏数据保持容错：
 * 字段类型不符时回落默认值，损坏的会话/笔记条目跳过，非法 JSON 抛出由调用方降级。
 */
object SessionStore {
    const val KEY_SESSIONS: String = "sessions_json"

    suspend fun load(): List<StudySession> {
        val json = SettingsStore.getString(KEY_SESSIONS, "")
        if (json.isEmpty()) return emptyList()
        return try {
            decode(json)
        } catch (e: Exception) {
            SettingsStore.putString("sessions_json_corrupt", json)
            emptyList()
        }
    }

    suspend fun save(sessions: List<StudySession>): Boolean {
        val snapshot = try {
            encode(sessions)
        } catch (e: Exception) {
            return false
        }
        return SettingsStore.putString(KEY_SESSIONS, snapshot)
    }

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
                val session = StudySession(
                    id,
                    raw.stringOrNull("title") ?: "",
                    raw.stringOrNull("course") ?: "",
                    raw.longOrNull("createdAt") ?: 0L,
                    raw.stringOrNull("device") ?: ""
                )
                session.scene = SceneUtil.normalize(raw.stringOrNull("scene") ?: "")
                val rawNotes = raw["notes"] as? JsonArray
                if (rawNotes != null) {
                    for (noteElement in rawNotes) {
                        val rawNote = noteElement as? JsonObject ?: continue
                        val noteId = rawNote.stringOrNull("id") ?: continue
                        val confidence = rawNote.doubleOrNull("confidence")
                            ?.takeIf { it.isFinite() && it >= 0 && it <= 1 } ?: 0.95
                        val note = NoteItem(
                            noteId,
                            rawNote.stringOrNull("text") ?: "",
                            NoteSource.parse(rawNote.stringOrNull("source")),
                            sanitizeSourceRef(rawNote.stringOrNull("sourceRef") ?: ""),
                            rawNote.doubleOrNull("timestamp")
                                ?.takeIf { it.isFinite() && it >= 0 }?.toLong() ?: 0L,
                            confidence
                        )
                        note.originalText = rawNote.stringOrNull("originalText") ?: note.text
                        VerifyState.parse(rawNote.stringOrNull("verify"))?.let { note.verify = it }
                        note.mediaUri = rawNote.stringOrNull("mediaUri") ?: ""
                        note.mediaType = MediaType.parse(rawNote.stringOrNull("mediaType"))
                        note.editHistory = rawNote.stringOrNull("editHistory") ?: ""
                        note.tags = rawNote.stringOrNull("tags") ?: ""
                        note.doubtAdopted = rawNote.booleanOrFalse("doubtAdopted")
                        note.createdAt = rawNote.doubleOrNull("createdAt")
                            ?.takeIf { it.isFinite() && it > 0 }?.toLong() ?: 0L
                        session.notes.add(note)
                    }
                }
                result.add(session)
            } catch (e: Exception) {
                // 跳过损坏会话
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
