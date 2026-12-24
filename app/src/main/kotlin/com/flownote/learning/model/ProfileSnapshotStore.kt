package com.flownote.learning.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class SnapshotInfo(
    val exists: Boolean,
    val generatedAt: Long,
    val signature: String,
    val compactLength: Int
)

object ProfileSnapshotStore {
    private const val KEY_SNAPSHOT = "flownote_profile_snapshot_json"
    private const val KEY_SIGNATURE = "flownote_profile_signature"
    private val mutex = Mutex()

    private fun hashText(text: String): String {
        var hash = 0x811c9dc5.toInt()
        for (c in text) {
            hash = hash xor c.code
            hash *= 0x01000193
        }
        var hex = Integer.toHexString(hash)
        while (hex.length < 8) hex = "0$hex"
        return hex
    }

    suspend fun currentSignature(sessions: List<StudySession>? = null): String {
        val c = ConfirmedNoteStore.version()
        val m = MaterialStore.version()
        val k = LearnerProfileStore.calVersion()
        val r = StorageService.getString("review_mastery", "")
        val langMarker = currentLanguage()
        val sessionMarker = sessions?.let { list ->
            hashText(list.joinToString("|") { it.id + ":" + it.title + ":" + it.notes.size }) + "-" + list.size
        } ?: "none"
        return c.toString() + "-" + m.toString() + "-" + k.toString() + "-" +
            hashText(r) + "-" + r.length.toString() + "-" + langMarker + "-" + sessionMarker
    }

    suspend fun load(): LearnerProfile? {
        val json = StorageService.getString(KEY_SNAPSHOT, "")
        if (json.isEmpty()) return null
        return withContext(Dispatchers.Default) {
            try {
                val o = JSONObject(json)
                LearnerProfile.fromJson(o)
            } catch (e: Exception) {
                null
            }
        }
    }

    suspend fun resolve(sessions: List<StudySession>): LearnerProfile = mutex.withLock {
        val signature = currentSignature(sessions)
        val saved = StorageService.getString(KEY_SIGNATURE, "")
        val snapshot = load()
        if (snapshot != null && saved == signature) return@withLock snapshot
        refreshLocked(sessions)
    }

    suspend fun refresh(sessions: List<StudySession>): LearnerProfile = mutex.withLock {
        refreshLocked(sessions)
    }

    private suspend fun refreshLocked(sessions: List<StudySession>): LearnerProfile = withContext(Dispatchers.Default) {
        val before = currentSignature(sessions)
        val profile = ProfileEngine.build(sessions)
        val snapshotOk = StorageService.putStringChecked(KEY_SNAPSHOT, profile.toJson().toString())
        if (!snapshotOk) {
            // 快照写入失败时清空签名，避免之后误用旧快照
            StorageService.putStringChecked(KEY_SIGNATURE, "")
            return@withContext profile
        }
        val after = currentSignature(sessions)
        if (before == after) {
            StorageService.putStringChecked(KEY_SIGNATURE, after)
        } else {
            StorageService.putStringChecked(KEY_SIGNATURE, "")
        }
        profile
    }

    suspend fun info(): SnapshotInfo {
        val snapshot = load()
        val signature = StorageService.getString(KEY_SIGNATURE, "")
        if (snapshot == null) return SnapshotInfo(false, 0, signature, 0)
        return SnapshotInfo(true, snapshot.generatedAt, signature, snapshot.compact.length)
    }

    suspend fun clear(): Boolean = mutex.withLock {
        val snapshotOk = StorageService.putStringChecked(KEY_SNAPSHOT, "")
        val signatureOk = StorageService.putStringChecked(KEY_SIGNATURE, "")
        snapshotOk && signatureOk
    }
}
