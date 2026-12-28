package com.flownote.learning.model

import android.content.Context
import com.flownote.learning.data.Storage

object DataResetService {
    private const val TAG = "DataResetService"
    private const val KEY_REVIEW_MASTERY = "review_mastery"
    private const val KEY_REVIEW_SCHEDULE = "review_schedule_v1"
    private const val KEY_REVIEW_COUNTS = "review_counts_v1"
    private const val KEY_REMINDER_LAST_FIRED = "review_reminder_last_fired_at"
    private const val KEY_WIDGET_PENDING = "widget_pending_count"

    /**
     * 只删除学习过程数据（笔记、接力、复习进度），保留资料库、目标与计划、画像校准与云端配置。
     * 媒体文件仅在所有落盘操作成功后才删除，且保留仍被资料库引用的媒体。
     */
    private val learningKeys = listOf(
        KEY_RELAY_PACKAGE, KEY_RELAY_LOG, KEY_REVIEW_MASTERY, KEY_REVIEW_SCHEDULE,
        KEY_REVIEW_COUNTS, KEY_REMINDER_LAST_FIRED,
        KEY_WIDGET_PENDING, "flownote_profile_snapshot_json", "flownote_profile_signature",
        // 配对码试错计数同属接力数据；防重放包 id 列表已迁到 Room meta，见 metaKeys。
        "relay_code_attempts"
    )

    /** 与学习数据一起回滚的 Room meta 键。 */
    private val metaKeys = listOf(StoreMeta.KEY_RELAY_IMPORTED)

    /** 清空失败时用于整体回滚的快照：设置键 + Room meta + Room 中的学习数据。 */
    private class LearningSnapshot(
        val settings: Map<String, String>,
        val meta: Map<String, String?>,
        val sessions: List<StudySession>,
        val confirmed: List<ConfirmedRecord>,
        val cards: List<ReviewCard>,
        val deletedCards: Map<String, String>
    )

    /** 快照任一读取失败就返回 null：否则回滚时会把「读不到」当成空数据，直接抹掉用户数据。 */
    private suspend fun snapshotLearningState(): LearningSnapshot? {
        val backend = Storage.backend() ?: return null
        val settings = LinkedHashMap<String, String>()
        for (key in learningKeys) settings[key] = SettingsStore.getString(key, "")
        val meta = LinkedHashMap<String, String?>()
        for (key in metaKeys) meta[key] = StoreMeta.read(backend, key)
        val sessions = SessionStore.loadOrNull() ?: return null
        val confirmed = ConfirmedNoteStore.allOrNull() ?: return null
        val cards = ReviewCardStore.loadAllOrNull() ?: return null
        return LearningSnapshot(
            settings = settings,
            meta = meta,
            sessions = sessions,
            confirmed = confirmed,
            cards = cards,
            deletedCards = ReviewCardStore.deletedAll()
        )
    }

    private suspend fun restoreLearningState(snapshot: LearningSnapshot) {
        for ((key, value) in snapshot.settings) SettingsStore.putString(key, value)
        val backend = Storage.backend()
        if (backend != null) {
            for ((key, value) in snapshot.meta) {
                if (value == null) StoreMeta.remove(backend, key) else StoreMeta.write(backend, key, value)
            }
        }
        SessionStore.save(snapshot.sessions)
        ConfirmedNoteStore.replaceAll(snapshot.confirmed)
        ReviewCardStore.replaceAll(snapshot.cards, snapshot.deletedCards)
    }

    suspend fun clearLearningData(context: Context? = null): Boolean {
        return try {
            val snapshot = snapshotLearningState()
            if (snapshot == null) {
                FlowLog.e(TAG, "快照读取失败（存储不可用），未执行任何清除", null)
                return false
            }
            val mediaUris = ArrayList<String>()
            for (session in snapshot.sessions) {
                for (note in session.notes) {
                    if (note.mediaUri.isNotEmpty()) mediaUris.add(note.mediaUri)
                }
            }
            // 读不到资料库时不能当成「没有资料引用媒体」，否则可能删掉仍被引用的文件
            val materialMediaUris = MaterialStore.allOrNull()
                ?.map { it.mediaUri }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
            var allOk = true
            if (!SessionStore.save(emptyList())) allOk = false
            if (!ConfirmedNoteStore.clear()) allOk = false
            if (!ReviewCardStore.clearAll()) allOk = false
            for (key in learningKeys) {
                val target = if (key == KEY_WIDGET_PENDING) "0" else ""
                if (!SettingsStore.putString(key, target)) allOk = false
            }
            val backend = Storage.backend()
            if (backend != null) {
                try {
                    StoreMeta.write(backend, StoreMeta.KEY_RELAY_IMPORTED, "")
                } catch (e: Exception) {
                    FlowLog.w(TAG, "清空已导入包列表失败", e)
                    allOk = false
                }
            }
            if (!allOk) {
                // 任一步失败都回滚已写入的数据，避免返回 false 却留下半清空状态。
                restoreLearningState(snapshot)
                return false
            }
            if (context != null && mediaUris.isNotEmpty()) {
                if (materialMediaUris == null) {
                    FlowLog.w(TAG, "资料库读取失败，跳过学习媒体清理以免误删仍被引用的文件", null)
                } else {
                    val removable = mediaUris.filter { !materialMediaUris.contains(it) }
                    try {
                        DeviceService.removeSandboxMediaList(removable, context.filesDir.absolutePath)
                    } catch (e: Exception) {
                        FlowLog.w(TAG, "删除学习媒体失败", e)
                    }
                }
            }
            true
        } catch (e: Exception) {
            FlowLog.e(TAG, "清空学习数据失败", e)
            false
        }
    }

    /**
     * 清空前置检查：确认 Room 可用且设置存储可写。
     * 清空是不可逆的（设置键无法整体快照回滚），因此先做一次可回滚的写入探测，
     * 避免「Room 已清空但设置写入失败」导致返回失败却留下半清空状态。
     */
    private suspend fun preflight(): Boolean {
        if (Storage.backend() == null) return false
        val probe = "__flownote_reset_probe__"
        if (!SettingsStore.putString(probe, "1")) return false
        return SettingsStore.putString(probe, "")
    }

    suspend fun clearAllInformation(context: Context? = null): Boolean {
        if (!preflight()) {
            FlowLog.e(TAG, "清空前置检查失败（存储不可用或不可写），未执行任何清除", null)
            return false
        }
        val mediaUris = ArrayList<String>()
        if (context != null) {
            try {
                val sessions = SessionStore.load()
                for (session in sessions) {
                    for (note in session.notes) if (note.mediaUri.isNotEmpty()) mediaUris.add(note.mediaUri)
                }
                // 读不到资料库时不能当空处理：宁可少删文件，也不能删掉别处仍在引用的媒体
                val materials = MaterialStore.allOrNull()
                if (materials != null) {
                    for (m in materials) {
                        if (m.mediaUri.isNotEmpty()) mediaUris.add(m.mediaUri)
                        if (m.fileUri.isNotEmpty()) mediaUris.add(m.fileUri)
                    }
                } else {
                    FlowLog.w(TAG, "资料库读取失败，跳过多媒体收集", null)
                }
            } catch (e: Exception) {
                FlowLog.w(TAG, "收集待删除媒体失败", e)
            }
        }
        // 先清 Room：任一表清空失败即返回 false，此时设置与密钥仍完好，避免「返回失败但配置已丢」。
        var storageOk = true
        if (!SessionStore.save(emptyList())) storageOk = false
        if (!ConfirmedNoteStore.clear()) storageOk = false
        if (!MaterialStore.clear()) storageOk = false
        if (!GoalStore.replaceAll(emptyList(), emptyList())) storageOk = false
        if (!ReviewCardStore.clearAll()) storageOk = false
        // meta 与业务表同库，必须一起清：否则版本号与「已导入 packageId」会残留，
        // 表现为清除所有信息后，之前导入过的接力包仍被判定为已导入而拒绝。
        val backend = Storage.backend()
        if (backend != null) {
            try {
                backend.transaction { backend.metaDao.clear() }
            } catch (e: Exception) {
                FlowLog.e(TAG, "清空元数据失败", e)
                storageOk = false
            }
        } else {
            storageOk = false
        }
        if (!storageOk) {
            FlowLog.e(TAG, "清空 Room 数据失败，已中止全部清除", null)
            return false
        }
        val prevLlmKey = SecretStore.readForRollback(SECRET_ALIAS_LLM_KEY)
        val prevSearchKey = SecretStore.readForRollback(SECRET_ALIAS_SEARCH_KEY)
        // 再一次性清空密钥；若随后主存储清理失败，尽量恢复已知密钥。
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
                FlowLog.w(TAG, "删除全部媒体失败", e)
            }
        }
        return true
    }
}
