package com.flownote.learning.domain

import com.flownote.learning.model.AIService
import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.ConfirmedRecord
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.MaterialBackup
import com.flownote.learning.model.MaterialStore
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.ProfileSnapshotStore
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.findNote
import com.flownote.learning.model.replaceNote
import com.flownote.learning.model.updateNote
import com.flownote.learning.model.updateSession

/** 笔记用例结果：界面据此选择提示文案，避免把业务判断留在 Composable 中。 */
enum class NoteOpResult {
    OK,
    /** 已在确认库中，无需重复入库。 */
    ALREADY_CONFIRMED,
    /** 正文为空。 */
    EMPTY_TEXT,
    /** 录音笔记尚无转写文字，需先转写。 */
    NEED_TRANSCRIBE,
    /** 已入库笔记需先撤销入库才能走仅修正流程。 */
    LOCKED_IN_DB,
    FAILED
}

/**
 * 笔记用例：把「确认入库 / 修正 / 撤销入库 / 删除」这些跨确认库、资料库、会话与复习进度的
 * 多存储编排从 Composable 中抽出来，统一处理顺序与回滚。
 */
class NoteUseCases(private val editor: SessionEditor) {
    private val tag = "NoteUseCases"

    /**
     * 确认入库：写确认库 → 更新资料库镜像 → 提交笔记状态为已核对/已修正。
     * 确认库按入库前的核对态记录（保留「曾存疑」留痕）。
     */
    suspend fun confirm(note: NoteItem, session: StudySession): NoteOpResult {
        if (note.source == NoteSource.RECORDING && note.text.trim().isEmpty()) return NoteOpResult.NEED_TRANSCRIBE
        if (ConfirmedNoteStore.has(note.id)) return NoteOpResult.ALREADY_CONFIRMED
        val tagged = if (!note.hasTags()) {
            AIService.enrichTags(listOf(note), session.createdAt + note.timestamp).first()
        } else {
            note
        }
        val prevConfirmed = ConfirmedNoteStore.get(note.id)
        val prevMaterial = MaterialStore.snapshot(note.id)
        var stored = false
        return try {
            val putOk = ConfirmedNoteStore.put(tagged, session.id, session.course, session.scene, session.createdAt)
            if (!putOk) throw IllegalStateException("confirmed store put failed")
            stored = true
            val confirmed = tagged.copy(
                verify = if (tagged.hasHistory()) VerifyState.CORRECTED else VerifyState.CONFIRMED
            )
            val matOk = MaterialStore.ensureFromNote(confirmed, session.course, session.scene, session.createdAt, session.id)
            if (!matOk) throw IllegalStateException("material ensure failed")
            val saved = editor.commitSessions { list -> list.replaceNote(confirmed, session.id) }
            if (!saved) throw IllegalStateException("save sessions failed")
            ProfileSnapshotStore.refresh(editor.currentSessions)
            NoteOpResult.OK
        } catch (e: Exception) {
            FlowLog.e(tag, "确认入库失败", e)
            if (stored) restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
            NoteOpResult.FAILED
        }
    }

    /** 仅保存未入库笔记的修正：更新正文与修正历史，不写入确认库/资料库，等待用户手动入库。 */
    suspend fun saveCorrectionOnly(noteId: String, session: StudySession, newText: String): NoteOpResult {
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return NoteOpResult.EMPTY_TEXT
        val note = session.findNote(noteId) ?: return NoteOpResult.OK
        if (isInDb(note)) return NoteOpResult.LOCKED_IN_DB
        return try {
            val wasDoubt = note.verify == VerifyState.DOUBT
            // 修正不自动入库：保持未核对/待确认状态，入库由用户手动点击「放入资料库」。
            val corrected = note.applyCorrection(trimmed).copy(
                verify = if (wasDoubt) VerifyState.DOUBT else VerifyState.UNCHECKED,
                confidence = 1.0
            )
            val tagged = if (!corrected.hasTags()) {
                AIService.enrichTags(listOf(corrected), session.createdAt + corrected.timestamp).first()
            } else {
                corrected
            }
            val saved = editor.commitSessions { list -> list.replaceNote(tagged, session.id) }
            if (!saved) throw IllegalStateException("save sessions failed")
            NoteOpResult.OK
        } catch (e: Exception) {
            FlowLog.e(tag, "保存笔记修正失败", e)
            NoteOpResult.FAILED
        }
    }

    /** 已入库笔记改正文：同步更新确认库与资料库镜像，再提交笔记状态。 */
    suspend fun updateText(noteId: String, session: StudySession, newText: String): NoteOpResult {
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return NoteOpResult.EMPTY_TEXT
        val note = session.findNote(noteId) ?: return NoteOpResult.OK
        var stored = false
        val prevConfirmed = ConfirmedNoteStore.get(note.id)
        val prevMaterial = MaterialStore.snapshot(note.id)
        return try {
            val wasDoubt = note.verify == VerifyState.DOUBT
            var updated = note.applyCorrection(trimmed)
            if (updated.verify != VerifyState.CORRECTED) updated = updated.copy(verify = VerifyState.CONFIRMED)
            updated = updated.copy(confidence = 1.0)
            if (!updated.hasTags()) {
                updated = AIService.enrichTags(listOf(updated), session.createdAt + updated.timestamp).first()
            }
            if (wasDoubt) updated = updated.copy(verify = VerifyState.DOUBT)
            val putOk = ConfirmedNoteStore.put(updated, session.id, session.course, session.scene, session.createdAt)
            if (!putOk) throw IllegalStateException("confirmed store put failed")
            stored = true
            val finalNote = updated.copy(
                verify = if (trimmed != note.text) VerifyState.CORRECTED else VerifyState.CONFIRMED
            )
            val matOk = MaterialStore.ensureFromNote(finalNote, session.course, session.scene, session.createdAt, session.id)
            if (!matOk) throw IllegalStateException("material ensure failed")
            val saved = editor.commitSessions { list -> list.replaceNote(finalNote, session.id) }
            if (!saved) throw IllegalStateException("save sessions failed")
            ProfileSnapshotStore.refresh(editor.currentSessions)
            NoteOpResult.OK
        } catch (e: Exception) {
            FlowLog.e(tag, "更新已入库笔记失败", e)
            if (stored) restoreConfirmedAndMaterial(noteId, prevConfirmed, prevMaterial)
            NoteOpResult.FAILED
        }
    }

    /** 撤销入库：移除确认库记录与资料库镜像，笔记退回未核对状态并清理复习进度。 */
    suspend fun revoke(note: NoteItem): NoteOpResult {
        val prevConfirmed = ConfirmedNoteStore.get(note.id)
        val prevMaterial = MaterialStore.snapshot(note.id)
        val removed = ConfirmedNoteStore.remove(note.id)
        val matRemoved = if (removed) MaterialStore.remove(note.id) else false
        if (!removed || !matRemoved) {
            restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
            return NoteOpResult.FAILED
        }
        val saved = editor.commitSessions { list -> list.updateNote(note.id) { it.copy(verify = VerifyState.UNCHECKED) } }
        if (!saved) {
            restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
            return NoteOpResult.FAILED
        }
        ReviewScheduler.purgeNoteStates(listOf(note.id))
        ProfileSnapshotStore.refresh(editor.currentSessions)
        return NoteOpResult.OK
    }

    /** 删除单条笔记：移除确认库记录与资料库镜像，再从会话中移除并清理复习进度。 */
    suspend fun delete(note: NoteItem, session: StudySession): NoteOpResult {
        val prevConfirmed = ConfirmedNoteStore.get(note.id)
        val prevMaterial = MaterialStore.snapshot(note.id)
        val removedConfirmed = ConfirmedNoteStore.remove(note.id)
        val removedMat = if (removedConfirmed) MaterialStore.remove(note.id) else false
        if (!removedConfirmed || !removedMat) {
            restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
            return NoteOpResult.FAILED
        }
        val saved = editor.commitSessions { list -> list.updateSession(session.id) { it.removeNote(note.id) } }
        if (!saved) {
            restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
            return NoteOpResult.FAILED
        }
        ReviewScheduler.purgeNoteStates(listOf(note.id))
        ProfileSnapshotStore.refresh(editor.currentSessions)
        return NoteOpResult.OK
    }

    /** 该媒体是否仍被其它笔记引用（删除笔记后决定是否清理沙箱文件）。 */
    fun isMediaUsedByOthers(uri: String, excludeNoteId: String): Boolean {
        for (session in editor.currentSessions) {
            for (n in session.notes) {
                if (n.id != excludeNoteId && n.mediaUri == uri) return true
            }
        }
        return false
    }

    private suspend fun isInDb(note: NoteItem): Boolean =
        note.verify == VerifyState.CONFIRMED || note.verify == VerifyState.CORRECTED || ConfirmedNoteStore.has(note.id)

    /** 回滚确认库与资料库到操作前快照。 */
    suspend fun restoreConfirmedAndMaterial(noteId: String, prevConfirmed: ConfirmedRecord?, prevMaterial: MaterialBackup) {
        try {
            if (prevConfirmed != null) ConfirmedNoteStore.restore(prevConfirmed)
            else ConfirmedNoteStore.remove(noteId)
        } catch (e: Exception) {
            FlowLog.w(tag, "回滚确认库失败", e)
        }
        try {
            MaterialStore.restoreSnapshot(noteId, prevMaterial)
        } catch (e: Exception) {
            FlowLog.w(tag, "回滚资料库失败", e)
        }
    }
}
