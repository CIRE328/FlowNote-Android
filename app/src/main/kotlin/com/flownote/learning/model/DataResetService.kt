package com.flownote.learning.model

import android.content.Context
import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.SettingsStore

object DataResetService {
    private const val KEY_REVIEW_MASTERY = "review_mastery"
    private const val KEY_REVIEW_SCHEDULE = "review_schedule_v1"
    private const val KEY_REVIEW_COUNTS = "review_counts_v1"
    private const val KEY_REVIEW_CARDS = "review_cards_v1"
    private const val KEY_REVIEW_DELETED_CARDS = "review_deleted_cards_v1"
    private const val KEY_REMINDER_LAST_FIRED = "review_reminder_last_fired_at"
    private const val KEY_WIDGET_PENDING = "widget_pending_count"

    /**
     * 只删除学习过程数据（笔记、接力、复习进度），保留资料库、目标与计划、画像校准与云端配置。
     * 媒体文件仅在所有落盘操作成功后才删除，且保留仍被资料库引用的媒体。
     */
    private val learningKeys = listOf(
        KEY_RELAY_PACKAGE, KEY_RELAY_LOG, KEY_REVIEW_MASTERY, KEY_REVIEW_SCHEDULE,
        KEY_REVIEW_COUNTS, KEY_REVIEW_CARDS, KEY_REVIEW_DELETED_CARDS, KEY_REMINDER_LAST_FIRED,
        KEY_WIDGET_PENDING, "flownote_profile_snapshot_json", "flownote_profile_signature"
    )

    private suspend fun snapshotLearningState(): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (key in learningKeys) map[key] = SettingsStore.getString(key, "")
        map["sessions_json"] = SettingsStore.getString("sessions_json", "")
        map["flownote_confirmed_db_json"] = SettingsStore.getString("flownote_confirmed_db_json", "")
        map["flownote_confirmed_db_version"] = SettingsStore.getString("flownote_confirmed_db_version", "")
        return map
    }

    private suspend fun restoreLearningState(snapshot: Map<String, String>) {
        for ((key, value) in snapshot) SettingsStore.putString(key, value)
    }

    suspend fun clearLearningData(context: Context? = null): Boolean {
        return try {
            val snapshot = snapshotLearningState()
            val sessions = SessionStore.load()
            val mediaUris = ArrayList<String>()
            for (session in sessions) {
                for (note in session.notes) {
                    if (note.mediaUri.isNotEmpty()) mediaUris.add(note.mediaUri)
                }
            }
            val materialMediaUris = try {
                MaterialStore.all().map { it.mediaUri }.filter { it.isNotEmpty() }.toSet()
            } catch (e: Exception) {
                emptySet()
            }
            var allOk = true
            if (!SessionStore.save(emptyList())) allOk = false
            if (!ConfirmedNoteStore.clear()) allOk = false
            for (key in learningKeys) {
                val target = if (key == KEY_WIDGET_PENDING) "0" else ""
                if (!SettingsStore.putString(key, target)) allOk = false
            }
            if (!allOk) {
                // 任一步失败都回滚已写入的键，避免返回 false 却留下半清空状态。
                restoreLearningState(snapshot)
                return false
            }
            if (context != null && mediaUris.isNotEmpty()) {
                val removable = mediaUris.filter { !materialMediaUris.contains(it) }
                try {
                    DeviceService.removeSandboxMediaList(removable, context.filesDir.absolutePath)
                } catch (e: Exception) {
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    suspend fun clearAllInformation(context: Context? = null): Boolean {
        val mediaUris = ArrayList<String>()
        if (context != null) {
            try {
                val sessions = SessionStore.load()
                for (session in sessions) {
                    for (note in session.notes) if (note.mediaUri.isNotEmpty()) mediaUris.add(note.mediaUri)
                }
                for (m in MaterialStore.all()) {
                    if (m.mediaUri.isNotEmpty()) mediaUris.add(m.mediaUri)
                    if (m.fileUri.isNotEmpty()) mediaUris.add(m.fileUri)
                }
            } catch (e: Exception) {
            }
        }
        val prevLlmKey = SecretStore.readForRollback(SECRET_ALIAS_LLM_KEY)
        val prevSearchKey = SecretStore.readForRollback(SECRET_ALIAS_SEARCH_KEY)
        // 先一次性清空密钥；若随后主存储清理失败，尽量恢复已知密钥，避免“返回失败但配置已丢”。
        if (!SecretStore.clearAll()) return false
        if (!SettingsStore.clearAll()) {
            if (prevLlmKey.known && prevLlmKey.value.isNotEmpty()) SecretStore.put(SECRET_ALIAS_LLM_KEY, prevLlmKey.value)
            if (prevSearchKey.known && prevSearchKey.value.isNotEmpty()) SecretStore.put(SECRET_ALIAS_SEARCH_KEY, prevSearchKey.value)
            return false
        }
        if (context != null && mediaUris.isNotEmpty()) {
            try {
                DeviceService.removeSandboxMediaList(mediaUris, context.filesDir.absolutePath)
            } catch (e: Exception) {
            }
        }
        return true
    }
}
