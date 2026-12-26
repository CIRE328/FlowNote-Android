package com.flownote.learning.domain

import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.MaterialStore
import com.flownote.learning.model.MediaType
import com.flownote.learning.model.ProfileSnapshotStore
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.SceneUtil
import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.updateSession

/** 删除会话的结果：成功时带回待清理的媒体 uri 列表，由界面层决定是否真正删文件。 */
data class SessionDeletion(
    val ok: Boolean,
    val sessions: List<StudySession>,
    val mediaUris: List<String>
)

/**
 * 会话用例：新建 / 改名 / 删除会话的跨存储编排（会话、确认库、资料库、复习进度）。
 * 失败时回滚已写入的存储，保证界面只需处理结果与提示。
 */
class SessionUseCases(private val editor: SessionEditor) {
    private val tag = "SessionUseCases"

    /** 新建会话并置顶；失败返回 null。调用方负责标题非空校验与切换当前会话。 */
    suspend fun create(
        title: String,
        course: String,
        scene: String,
        device: String,
        now: Long = System.currentTimeMillis()
    ): StudySession? {
        val created = StudySession(
            id = "s_" + now + "_" + (0..999).random(),
            title = title.trim(),
            course = course.trim(),
            createdAt = now,
            device = device,
            scene = SceneUtil.normalize(scene)
        )
        val saved = editor.commitSessions { list -> listOf(created) + list }
        if (!saved) return null
        ProfileSnapshotStore.refresh(editor.currentSessions)
        return created
    }

    /** 修改会话标题 / 课程 / 场景；目标不存在或保存失败返回 false。 */
    suspend fun update(id: String, title: String, course: String, scene: String): Boolean {
        if (editor.currentSessions.none { it.id == id }) return false
        val saved = editor.commitSessions { list ->
            list.updateSession(id) { s ->
                s.copy(title = title.trim(), course = course.trim(), scene = SceneUtil.normalize(scene))
            }
        }
        if (!saved) return false
        ProfileSnapshotStore.refresh(editor.currentSessions)
        return true
    }

    /**
     * 删除会话：级联移除其笔记对应的确认库记录与资料库镜像。
     * 任一步失败则回滚会话、确认库与资料库并返回 [SessionDeletion.ok] = false。
     */
    suspend fun delete(target: StudySession): SessionDeletion {
        val prevSessions = editor.currentSessions
        val noteIds = target.notes.map { it.id }
        val mediaUris = target.notes
            .filter { it.mediaUri.isNotEmpty() && it.mediaType != MediaType.NONE }
            .map { it.mediaUri }
            .distinct()
        val confirmedBackups = noteIds.associateWith { ConfirmedNoteStore.get(it) }
        val materialBackups = noteIds.associateWith { MaterialStore.snapshot(it) }
        val next = prevSessions.filter { it.id != target.id }
        var allOk = SessionStore.save(next)
        if (allOk) {
            for (id in noteIds) {
                if (!ConfirmedNoteStore.remove(id)) allOk = false
            }
            if (!MaterialStore.removeMany(noteIds)) allOk = false
        }
        if (!allOk) {
            FlowLog.e(tag, "删除会话失败，开始回滚", null)
            SessionStore.save(prevSessions)
            for (id in noteIds) {
                val record = confirmedBackups[id]
                if (record != null) ConfirmedNoteStore.restore(record) else ConfirmedNoteStore.remove(id)
                val snapshot = materialBackups[id]
                if (snapshot != null) MaterialStore.restoreSnapshot(id, snapshot)
            }
            return SessionDeletion(false, prevSessions, emptyList())
        }
        editor.publishSessions(next)
        ReviewScheduler.purgeNoteStates(noteIds)
        ProfileSnapshotStore.refresh(editor.currentSessions)
        return SessionDeletion(true, next, mediaUris)
    }
}
