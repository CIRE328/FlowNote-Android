package com.flownote.learning.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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

    /** 增量计算会话指纹：逐字段滚动哈希，避免每次刷新都拼接一份完整的大字符串。 */
    private fun hashSessions(list: List<StudySession>): String {
        var hash = 0x811c9dc5.toInt()
        fun fold(text: String) {
            for (c in text) {
                hash = (hash xor c.code) * 0x01000193
            }
            // 字段分隔符，避免 "ab"+"c" 与 "a"+"bc" 碰撞
            hash = (hash xor 0x1f) * 0x01000193
        }
        for (s in list) {
            fold(s.id)
            fold(s.title)
            fold(s.notes.size.toString())
        }
        var hex = Integer.toHexString(hash)
        while (hex.length < 8) hex = "0$hex"
        return hex + "-" + list.size
    }

    suspend fun currentSignature(sessions: List<StudySession>? = null): String {
        val c = ConfirmedNoteStore.version()
        val m = MaterialStore.version()
        val k = LearnerProfileStore.calVersion()
        val r = SettingsStore.getString("review_mastery", "")
        val langMarker = currentLanguage()
        val sessionMarker = sessions?.let { hashSessions(it) } ?: "none"
        return c.toString() + "-" + m.toString() + "-" + k.toString() + "-" +
            hashText(r) + "-" + r.length.toString() + "-" + langMarker + "-" + sessionMarker
    }

    suspend fun load(): LearnerProfile? {
        val json = SettingsStore.getString(KEY_SNAPSHOT, "")
        if (json.isEmpty()) return null
        return withContext(Dispatchers.Default) {
            val o = parseJsonObject(json) ?: return@withContext null
            try {
                LearnerProfile.fromJson(o)
            } catch (e: Exception) {
                null
            }
        }
    }

    suspend fun resolve(sessions: List<StudySession>): LearnerProfile = mutex.withLock {
        val signature = currentSignature(sessions)
        val saved = SettingsStore.getString(KEY_SIGNATURE, "")
        val snapshot = load()
        if (snapshot != null && saved == signature) return@withLock snapshot
        refreshLocked(sessions)
    }

    suspend fun refresh(sessions: List<StudySession>): LearnerProfile = mutex.withLock {
        refreshLocked(sessions)
    }

    private suspend fun refreshLocked(sessions: List<StudySession>): LearnerProfile = withContext(Dispatchers.Default) {
        val before = currentSignature(sessions)
        // 版本号与所有输入都没变时直接复用已有快照，避免每次提交都重新跑一遍画像引擎。
        if (SettingsStore.getString(KEY_SIGNATURE, "") == before) {
            val cached = load()
            if (cached != null) return@withContext cached
        }
        // 存储读不到时 build 返回 null：不写快照、不更新签名，保留上一份可用画像，下次再试
        val profile = ProfileEngine.build(sessions) ?: return@withContext (load() ?: LearnerProfile())
        val snapshotOk = SettingsStore.putString(KEY_SNAPSHOT, profile.toJson().toString())
        if (!snapshotOk) {
            // 快照写入失败时清空签名，避免之后误用旧快照
            SettingsStore.putString(KEY_SIGNATURE, "")
            return@withContext profile
        }
        val after = currentSignature(sessions)
        if (before == after) {
            SettingsStore.putString(KEY_SIGNATURE, after)
        } else {
            SettingsStore.putString(KEY_SIGNATURE, "")
        }
        profile
    }

    suspend fun clear(): Boolean = mutex.withLock {
        val snapshotOk = SettingsStore.putString(KEY_SNAPSHOT, "")
        val signatureOk = SettingsStore.putString(KEY_SIGNATURE, "")
        snapshotOk && signatureOk
    }
}
