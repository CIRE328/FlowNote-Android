package com.flownote.learning.model

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

const val KEY_RELAY_PACKAGE: String = "relay_package_json"
const val KEY_RELAY_LOG: String = "relay_log_json"
const val KEY_THEME_MODE: String = "theme_mode"
const val KEY_LANGUAGE: String = "language"
const val KEY_HAPTIC_ENABLED: String = "haptic_feedback_enabled"

object StorageService {
    private const val STORE_NAME = "flownote_store"
    private const val KEY_SESSIONS = "sessions_json"

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var memoryMode: Boolean = false
    private val memory: ConcurrentHashMap<String, String> = ConcurrentHashMap()

    private var simulateWriteFailure: Boolean = false

    private val writeMutex = Mutex()

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)
        memoryMode = false
    }

    /** 单元测试用：不依赖 Android 的内存存储 */
    fun initInMemoryForTest() {
        memoryMode = true
        memory.clear()
    }

    fun resetForTest() {
        memoryMode = false
        memory.clear()
        prefs = null
        simulateWriteFailure = false
    }

    fun setSimulateWriteFailure(enabled: Boolean) {
        simulateWriteFailure = enabled
    }

    private fun isReady(): Boolean = memoryMode || prefs != null

    suspend fun loadSessions(): List<StudySession> = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext emptyList()
        val json = getString(KEY_SESSIONS, "")
        if (json.isEmpty()) return@withContext emptyList()
        try {
            decodeSessions(json)
        } catch (e: Exception) {
            try {
                putStringChecked("sessions_json_corrupt", json)
            } catch (ignored: Exception) {
            }
            emptyList()
        }
    }

    suspend fun saveSessions(sessions: List<StudySession>) {
        saveSessionsChecked(sessions)
    }

    suspend fun saveSessionsChecked(sessions: List<StudySession>): Boolean = withContext(Dispatchers.IO) {
        val snapshot = try {
            encodeSessions(sessions)
        } catch (e: Exception) {
            return@withContext false
        }
        putStringChecked(KEY_SESSIONS, snapshot)
    }

    private fun writeRaw(key: String, value: String): Boolean {
        if (memoryMode) {
            memory[key] = value
            return true
        }
        val p = prefs ?: return false
        return p.edit().putString(key, value).commit()
    }

    fun encodeSessions(sessions: List<StudySession>): String {
        val arr = JSONArray()
        for (s in sessions) {
            val so = JSONObject()
            so.put("id", s.id)
            so.put("title", s.title)
            so.put("course", s.course)
            so.put("createdAt", s.createdAt)
            so.put("device", s.device)
            so.put("scene", s.scene)
            val notes = JSONArray()
            for (n in s.notes) {
                val no = JSONObject()
                no.put("id", n.id)
                no.put("text", n.text)
                no.put("originalText", n.originalText)
                no.put("source", n.source.value)
                no.put("sourceRef", n.sourceRef)
                no.put("timestamp", n.timestamp)
                no.put("confidence", n.confidence)
                no.put("verify", n.verify.value)
                no.put("mediaUri", n.mediaUri)
                no.put("mediaType", n.mediaType.value)
                no.put("editHistory", n.editHistory)
                no.put("tags", n.tags)
                no.put("doubtAdopted", n.doubtAdopted)
                no.put("createdAt", n.createdAt)
                notes.put(no)
            }
            so.put("notes", notes)
            arr.put(so)
        }
        return arr.toString()
    }

    fun decodeSessions(json: String): List<StudySession> {
        val result = ArrayList<StudySession>()
        if (json.isBlank()) return result
        val arr = try {
            JSONArray(json)
        } catch (e: Exception) {
            // 合法但非数组的 JSON（如 "{}"）返回空数组；非法 JSON 抛出，由调用方决定备份/降级
            try {
                JSONObject(json)
                return result
            } catch (e2: Exception) {
                throw e2
            }
        }
        for (i in 0 until arr.length()) {
            val raw = arr.opt(i)
            if (raw !is JSONObject) continue
            try {
                val id = raw.opt("id") as? String ?: continue
                val session = StudySession(
                    id,
                    raw.opt("title") as? String ?: "",
                    raw.opt("course") as? String ?: "",
                    parseFiniteLong(raw.opt("createdAt")) ?: 0L,
                    raw.opt("device") as? String ?: ""
                )
                session.scene = SceneUtil.normalize(raw.opt("scene") as? String ?: "")
                val rawNotes = raw.opt("notes") as? JSONArray ?: JSONArray()
                for (j in 0 until rawNotes.length()) {
                    val rawNote = rawNotes.opt(j) as? JSONObject ?: continue
                    val noteId = rawNote.opt("id") as? String ?: continue
                    val source = NoteSource.parse(rawNote.opt("source") as? String)
                    val tsRaw = (rawNote.opt("timestamp") as? Number)?.toDouble()
                    val timestamp = if (tsRaw != null && tsRaw.isFinite() && tsRaw >= 0) tsRaw.toLong() else 0L
                    val confRaw = (rawNote.opt("confidence") as? Number)?.toDouble()
                    val confidence = if (confRaw != null && confRaw.isFinite() && confRaw >= 0 && confRaw <= 1) confRaw else 0.95
                    val note = NoteItem(
                        noteId,
                        rawNote.opt("text") as? String ?: "",
                        source,
                        sanitizeSourceRef(rawNote.opt("sourceRef") as? String ?: ""),
                        timestamp,
                        confidence
                    )
                    note.originalText = rawNote.opt("originalText") as? String ?: note.text
                    val verify = VerifyState.parse(rawNote.opt("verify") as? String)
                    if (verify != null) note.verify = verify
                    note.mediaUri = rawNote.opt("mediaUri") as? String ?: ""
                    note.mediaType = MediaType.parse(rawNote.opt("mediaType") as? String)
                    note.editHistory = rawNote.opt("editHistory") as? String ?: ""
                    note.tags = rawNote.opt("tags") as? String ?: ""
                    note.doubtAdopted = rawNote.opt("doubtAdopted") == true
                    val createdRaw = (rawNote.opt("createdAt") as? Number)?.toDouble()
                    note.createdAt = if (createdRaw != null && createdRaw.isFinite() && createdRaw > 0) createdRaw.toLong() else 0L
                    session.notes.add(note)
                }
                result.add(session)
            } catch (e: Exception) {
                // 跳过损坏会话
            }
        }
        return result
    }

    private fun parseFiniteLong(v: Any?): Long? {
        val d = (v as? Number)?.toDouble() ?: return null
        return if (d.isFinite()) d.toLong() else null
    }

    suspend fun putString(key: String, value: String) {
        putStringChecked(key, value)
    }

    suspend fun putStringChecked(key: String, value: String): Boolean = withContext(Dispatchers.IO) {
        var ok = false
        writeMutex.withLock {
            if (!isReady() || simulateWriteFailure) return@withLock
            try {
                ok = writeRaw(key, value)
            } catch (e: Exception) {
                ok = false
            }
        }
        ok
    }

    suspend fun getString(key: String, defaultValue: String = ""): String = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext defaultValue
        try {
            if (memoryMode) memory[key] ?: defaultValue
            else prefs?.getString(key, defaultValue) ?: defaultValue
        } catch (e: Exception) {
            defaultValue
        }
    }

    suspend fun clearAll(): Boolean = withContext(Dispatchers.IO) {
        var ok = false
        writeMutex.withLock {
            if (!isReady() || simulateWriteFailure) return@withLock
            try {
                if (memoryMode) {
                    memory.clear()
                    ok = true
                } else {
                    ok = prefs?.edit()?.clear()?.commit() ?: false
                }
            } catch (e: Exception) {
                ok = false
            }
        }
        ok
    }
}
