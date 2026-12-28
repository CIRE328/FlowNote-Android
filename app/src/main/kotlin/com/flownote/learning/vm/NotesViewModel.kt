package com.flownote.learning.vm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.domain.NoteOpResult
import com.flownote.learning.model.DoubtItem
import com.flownote.learning.model.MediaType
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.SystemAudioTranscriber
import com.flownote.learning.model.findNote
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.replaceNote
import com.flownote.learning.model.t
import com.flownote.learning.ui.notes.NotesAction
import com.flownote.learning.ui.notes.NotesEvent
import com.flownote.learning.ui.notes.NotesUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * 笔记屏 ViewModel：确认入库、撤销、删除、修正、AI 优化、疑点分析、转写与会话管理。
 *
 * 阶段 3 拆分自原 `FlowNoteViewModel` 的对应分段；全局状态通过 `app`（AppContainer.appState 单例）共享。
 */
class NotesViewModel(application: Application) : AndroidViewModel(application) {
    private val app = AppContainer.appState

    private val mediaUseCases = AppContainer.mediaUseCases
    private val noteUseCases = AppContainer.noteUseCases
    private val sessionUseCases = AppContainer.sessionUseCases

    // ───────────── 笔记屏（阶段 2 · 第八屏） ─────────────
    // 界面只发 NotesAction、只读 notesUiState；业务协程与用例调用全部在这里启动。
    // 草稿态（修正 / 优化 / 会话管理弹层、疑点结果、对照开关、删除目标）留在 Composable，异步结果对它的回写走 notesEvents。

    private val _notesUiState = MutableStateFlow(NotesUiState())

    /** 笔记屏业务态快照：界面只订阅这一个流。 */
    val notesUiState: StateFlow<NotesUiState> = _notesUiState.asStateFlow()

    private val notesEventChannel = Channel<NotesEvent>(Channel.BUFFERED)

    /** 笔记屏一次性事件（toast / 弹层回写），由界面单次消费。 */
    val notesEvents: Flow<NotesEvent> = notesEventChannel.receiveAsFlow()

    /** 进入 / 离开界面各递增一次；过期协程据此跳过状态写入与事件投递。 */
    private var notesEpoch = 0

    private var notesObserveJob: Job? = null

    /** 进行中的疑点分析请求键：离开界面时取消，避免结果回写到已销毁的弹层。 */
    private var notesDoubtCancelKey = ""

    /** 笔记屏统一入口：把用户意图翻译成用例调用。 */
    fun onAction(action: NotesAction) {
        when (action) {
            NotesAction.Enter -> notesEnter()
            NotesAction.Leave -> notesLeave()
            is NotesAction.Confirm -> notesConfirm(action.note)
            is NotesAction.Revoke -> notesRevoke(action.note)
            is NotesAction.DeleteNote -> notesDelete(action.note)
            is NotesAction.OpenCorrection -> notesOpenCorrection(action.note)
            is NotesAction.SaveCorrection -> notesSaveCorrection(action.noteId, action.text)
            is NotesAction.ApplyText -> notesApplyText(action.noteId, action.text)
            is NotesAction.Optimize -> notesOptimize(action.note)
            is NotesAction.DiscoverDoubts -> notesDiscoverDoubts(action.note)
            is NotesAction.Transcribe -> notesTranscribe(action.note)
            is NotesAction.CreateSession -> notesCreateSession(action.title, action.course, action.scene)
            is NotesAction.RenameSession ->
                notesRenameSession(action.sessionId, action.title, action.course, action.scene)
            is NotesAction.DeleteSession -> notesDeleteSession(action.session)
            is NotesAction.SwitchSession -> notesSwitchSession(action.sessionId)
            is NotesAction.OpenPreview -> app.setPreviewImageUri(action.uri)
        }
    }

    /** 进入界面：开始订阅会话 / 数据版本变化并刷新已入库集合。 */
    private fun notesEnter() {
        notesEpoch++
        val epoch = notesEpoch
        notesObserveJob?.cancel()
        notesObserveJob = viewModelScope.launch {
            combine(app.sessions, app.dataRev) { _, _ -> Unit }.collect {
                if (epoch != notesEpoch) return@collect
                notesLoadConfirmed()
            }
        }
    }

    /** 离开界面：停止订阅、取消进行中的疑点分析并持久化阅读位置。 */
    private fun notesLeave() {
        notesEpoch++
        notesObserveJob?.cancel()
        notesObserveJob = null
        if (notesDoubtCancelKey.isNotEmpty()) {
            noteUseCases.cancelLlmRequest(notesDoubtCancelKey)
            notesDoubtCancelKey = ""
        }
        viewModelScope.launch { app.persistNotesOffset() }
    }

    /** 事件只在界面仍处于本次进入期内投递：离开后的异步结果直接丢弃。 */
    private fun notesSend(epoch: Int, event: NotesEvent) {
        if (epoch == notesEpoch) notesEventChannel.trySend(event)
    }

    private fun notesToast(epoch: Int, message: String) = notesSend(epoch, NotesEvent.Toast(message))

    private suspend fun notesLoadConfirmed() {
        _notesUiState.update { it.copy(confirmedIds = noteUseCases.confirmedNoteIds()) }
    }

    /** 当前会话：与界面一致地回落到第一个会话；都没有时返回空会话占位。 */
    private fun notesCurrentSession(): StudySession {
        val list = app.sessions.value
        val active = app.activeId.value
        return list.firstOrNull { it.id == active } ?: list.firstOrNull()
            ?: StudySession("", "", "", 0, "")
    }

    private fun notesInDb(note: NoteItem): Boolean =
        _notesUiState.value.confirmedIds.contains(note.id) ||
            note.verify == VerifyState.CONFIRMED || note.verify == VerifyState.CORRECTED

    /** 确认入库。 */
    private fun notesConfirm(note: NoteItem) {
        if (note.source == NoteSource.RECORDING && note.text.trim().isEmpty()) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.notes_transcribe_the_recording_before)))
            return
        }
        val state = _notesUiState.value
        if (state.confirmBusy || state.noteMutationBusy) return
        val epoch = notesEpoch
        _notesUiState.update { it.copy(confirmBusy = true, noteMutationBusy = true) }
        viewModelScope.launch {
            try {
                when (noteUseCases.confirm(note, notesCurrentSession())) {
                    NoteOpResult.OK -> {
                        notesLoadConfirmed()
                        app.refreshReviewWidget()
                    }
                    NoteOpResult.ALREADY_CONFIRMED -> notesLoadConfirmed()
                    else -> {
                        notesLoadConfirmed()
                        notesToast(epoch, t(R.string.notes_save_failed_please_retry))
                    }
                }
            } finally {
                _notesUiState.update { it.copy(confirmBusy = false, noteMutationBusy = false) }
            }
        }
    }

    /** 撤销入库。 */
    private fun notesRevoke(note: NoteItem) {
        if (_notesUiState.value.noteMutationBusy) return
        val epoch = notesEpoch
        _notesUiState.update { it.copy(noteMutationBusy = true) }
        viewModelScope.launch {
            try {
                when (noteUseCases.revoke(note)) {
                    NoteOpResult.OK -> {
                        notesLoadConfirmed()
                        app.refreshReviewWidget()
                    }
                    else -> {
                        notesLoadConfirmed()
                        notesToast(epoch, t(R.string.capture_operation_failed_please_try_again))
                    }
                }
            } finally {
                _notesUiState.update { it.copy(noteMutationBusy = false) }
            }
        }
    }

    /** 删除笔记：不再被其它笔记引用的沙箱媒体一并清理。 */
    private fun notesDelete(note: NoteItem) {
        if (_notesUiState.value.noteMutationBusy) return
        val epoch = notesEpoch
        _notesUiState.update { it.copy(noteMutationBusy = true) }
        viewModelScope.launch {
            try {
                when (noteUseCases.delete(note, notesCurrentSession())) {
                    NoteOpResult.OK -> {
                        if (note.mediaUri.isNotEmpty() && note.mediaType != MediaType.NONE &&
                            !noteUseCases.isMediaUsedByOthers(note.mediaUri, note.id)
                        ) {
                            mediaUseCases.removeSandboxMedia(
                                note.mediaUri, getApplication<Application>().filesDir.absolutePath
                            )
                        }
                        notesLoadConfirmed()
                        app.refreshReviewWidget()
                        notesToast(epoch, t(R.string.notes_note_deleted))
                    }
                    else -> {
                        notesLoadConfirmed()
                        notesToast(epoch, t(R.string.capture_operation_failed_please_try_again))
                    }
                }
            } finally {
                _notesUiState.update { it.copy(noteMutationBusy = false) }
            }
        }
    }

    /** 打开修正弹层：已入库笔记必须先撤销入库才能走仅修正流程。 */
    private fun notesOpenCorrection(note: NoteItem) {
        if (notesInDb(note)) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.notes_undo_saving_before_correcting_a_saved)))
            return
        }
        notesEventChannel.trySend(NotesEvent.OpenCorrection(note.id, note.text))
    }

    /** 保存未入库笔记的修正。 */
    private fun notesSaveCorrection(noteId: String, newText: String) {
        val state = _notesUiState.value
        if (state.correctionBusy || state.noteMutationBusy) return
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.notes_correction_cannot_be_empty)))
            return
        }
        val epoch = notesEpoch
        _notesUiState.update { it.copy(correctionBusy = true, noteMutationBusy = true) }
        viewModelScope.launch {
            try {
                when (noteUseCases.saveCorrectionOnly(noteId, notesCurrentSession(), trimmed)) {
                    NoteOpResult.OK -> {
                        notesSend(epoch, NotesEvent.CorrectionSaved)
                        notesToast(epoch, t(R.string.notes_correction_saved_not_yet_ingested))
                    }
                    NoteOpResult.LOCKED_IN_DB ->
                        notesToast(epoch, t(R.string.notes_undo_saving_before_correcting_a_saved))
                    else -> notesToast(epoch, t(R.string.notes_failed_to_save_correction_please_try))
                }
            } finally {
                _notesUiState.update { it.copy(correctionBusy = false, noteMutationBusy = false) }
            }
        }
    }

    /** 应用修正 / AI 优化后的正文。 */
    private fun notesApplyText(noteId: String, newText: String) {
        if (_notesUiState.value.noteMutationBusy) return
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.notes_correction_cannot_be_empty)))
            return
        }
        val epoch = notesEpoch
        _notesUiState.update { it.copy(noteMutationBusy = true) }
        viewModelScope.launch {
            try {
                when (noteUseCases.updateText(noteId, notesCurrentSession(), trimmed)) {
                    NoteOpResult.OK -> {
                        notesSend(epoch, NotesEvent.TextUpdated)
                        notesLoadConfirmed()
                        app.refreshReviewWidget()
                    }
                    else -> {
                        notesLoadConfirmed()
                        notesToast(epoch, t(R.string.notes_failed_to_save_correction_please_try))
                    }
                }
            } finally {
                _notesUiState.update { it.copy(noteMutationBusy = false) }
            }
        }
    }

    /** 请求 AI 优化：成功时把优化稿随事件交给界面草稿态，由用户确认后再应用。 */
    private fun notesOptimize(note: NoteItem) {
        val state = _notesUiState.value
        if (state.optBusyId.isNotEmpty() || state.noteMutationBusy) return
        val text = note.text.trim()
        if (text.isEmpty()) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.notes_this_note_has_no_text_to_optimize)))
            return
        }
        val epoch = notesEpoch
        _notesUiState.update { it.copy(optBusyId = note.id) }
        notesEventChannel.trySend(NotesEvent.Toast(t(R.string.notes_optimizing_note_with_the_cloud_llm)))
        viewModelScope.launch {
            try {
                val config = noteUseCases.loadLlmConfig()
                if (!noteUseCases.isNoteOptimizeEnabled(config)) {
                    val reason = when {
                        !config.enabled -> t(R.string.doubtdiscovery_cloud_llm_is_off)
                        !noteUseCases.isLlmReady(config) -> t(R.string.doubtdiscovery_online_llm_is_not_configured_yet)
                        else -> t(R.string.notes_ai_note_optimization_is_turned_off)
                    }
                    notesToast(epoch, reason + t(R.string.notes_so_the_note_cannot_be_optimized))
                    return@launch
                }
                val cancelKey = "note-optimize-" + System.currentTimeMillis()
                val search = noteUseCases.searchWeb(note.text.take(80))
                val webContext = noteUseCases.toWebContext(search)
                val result = noteUseCases.optimizeNote(note.text, webContext, config, cancelKey)
                if (result.ok && result.content.trim().isNotEmpty()) {
                    notesSend(epoch, NotesEvent.OptimizeReady(note.id, note.text, result.content.trim()))
                } else if (!result.cancelled) {
                    notesToast(epoch, t(R.string.notes_ai_optimization_failed) + result.error)
                }
            } catch (e: Exception) {
                notesToast(epoch, t(R.string.notes_ai_optimization_failed_please_try_again))
            } finally {
                _notesUiState.update { it.copy(optBusyId = "") }
            }
        }
    }

    /** 分析疑点：结果随事件交给界面草稿态打开弹层。 */
    private fun notesDiscoverDoubts(note: NoteItem) {
        if (_notesUiState.value.doubtBusy) return
        val epoch = notesEpoch
        _notesUiState.update { it.copy(doubtBusy = true) }
        notesEventChannel.trySend(NotesEvent.Toast(t(R.string.notes_analyzing_doubts_with_your_profile)))
        viewModelScope.launch {
            try {
                val config = noteUseCases.loadLlmConfig()
                val runKey = "doubt-discover-" + System.currentTimeMillis()
                notesDoubtCancelKey = runKey
                val result = noteUseCases.discoverDoubts(note, app.sessions.value, config, runKey)
                if (!result.cancelled) {
                    notesSend(epoch, NotesEvent.DoubtReady(result))
                }
            } catch (e: Exception) {
                notesToast(epoch, t(R.string.notes_doubt_analysis_failed_please_retry))
            } finally {
                _notesUiState.update { it.copy(doubtBusy = false) }
            }
        }
    }

    /**
     * 采纳 / 忽略一条疑点：弹层需要等待结果决定是否移除该条目，因此保留挂起返回。
     * 由界面在弹层的协程里调用，不涉及 viewModelScope。
     */
    suspend fun decideDoubtForNotes(item: DoubtItem, adopt: Boolean): Boolean {
        val epoch = notesEpoch
        val applied = noteUseCases.applyDoubt(item, adopt, app.sessions.value)
        if (!applied.ok) {
            notesLoadConfirmed()
            notesToast(epoch, t(R.string.capture_operation_failed_please_try_again))
            return false
        }
        app.updateSessions(applied.sessions)
        notesLoadConfirmed()
        noteUseCases.refreshProfileSnapshot(app.sessions.value)
        app.refreshReviewWidget()
        notesToast(
            epoch,
            if (adopt) t(R.string.notes_marked_to_confirm_a_mistake_card_will)
            else t(R.string.notes_ignored_profile_weights_adjusted)
        )
        return true
    }

    /** 把转写结果写回笔记（保留原实现：优先找笔记所在会话，其次当前会话）。 */
    private suspend fun notesApplyTranscribedText(note: NoteItem, text: String, engineLabel: String): Boolean {
        val liveSessions = app.sessions.value
        val liveSession = liveSessions.firstOrNull { s -> s.notes.any { it.id == note.id } }
            ?: liveSessions.firstOrNull { it.id == app.activeId.value }
            ?: liveSessions.firstOrNull() ?: notesCurrentSession()
        val target = liveSession.findNote(note.id) ?: return false
        if (notesInDb(target)) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.notes_undo_ingestion_before_transcribing)))
            return false
        }
        if (target.mediaType != MediaType.AUDIO || target.mediaUri.isEmpty()) return false
        val updated = target.copy(
            originalText = if (target.originalText.isBlank() && target.text.isNotBlank()) target.text else target.originalText,
            text = text,
            sourceRef = t(R.string.capture_live_recording) + engineLabel,
            confidence = 0.78,
            verify = VerifyState.DOUBT
        )
        val saved = app.commitSessions { list -> list.replaceNote(updated, liveSession.id) }
        if (!saved) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.notes_failed_to_save_transcription_please)))
            return false
        }
        return true
    }

    /** 转写录音笔记：优先在线大模型，失败回落到系统离线转写。 */
    private fun notesTranscribe(note: NoteItem) {
        if (_notesUiState.value.transcribeBusyIds.contains(note.id)) return
        if (note.mediaType != MediaType.AUDIO || note.mediaUri.isEmpty()) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.aicapability_audio_file_is_empty_or_expired)))
            return
        }
        val audioFile = java.io.File(note.mediaUri.removePrefix("file://"))
        if (!audioFile.exists() || audioFile.length() <= 0) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.aicapability_audio_file_is_empty_or_expired)))
            return
        }
        if (notesInDb(note)) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.notes_undo_ingestion_before_transcribing)))
            return
        }
        val epoch = notesEpoch
        _notesUiState.update { it.copy(transcribeBusyIds = it.transcribeBusyIds + note.id) }
        viewModelScope.launch {
            try {
                var resultText = ""
                var engineLabel = ""
                var cloudReady = false
                var cloudError = ""
                val config = try {
                    noteUseCases.loadLlmConfig()
                } catch (e: Exception) {
                    null
                }
                if (config != null && noteUseCases.isAudioTranscribeEnabled(config)) {
                    cloudReady = true
                    notesToast(epoch, t(R.string.notes_transcribing_with_online_llm))
                    val cloudResult = noteUseCases.transcribeAudio(note.mediaUri, config)
                    if (cloudResult.ok && cloudResult.content.trim().isNotEmpty()) {
                        resultText = cloudResult.content.trim()
                        engineLabel = t(R.string.notes_llm_transcribe)
                    } else {
                        cloudError = cloudResult.error
                    }
                }
                if (resultText.isEmpty()) {
                    // 在线大模型不可用/失败：尝试系统离线音频文件转写（Android 13+ 端侧识别，不支持则提示需要在线大模型）。
                    val sysResult = SystemAudioTranscriber.transcribe(note.mediaUri, app.effectiveVoiceLanguage())
                    if (sysResult.ok && sysResult.text.trim().isNotEmpty()) {
                        resultText = sysResult.text.trim()
                        engineLabel = t(R.string.notes_system_offline_transcription)
                    } else {
                        val message = if (!cloudReady) {
                            t(R.string.notes_the_online_llm_is_unavailable_and_system)
                        } else {
                            t(
                                R.string.notes_online_llm_transcription_failed_and,
                                cloudError.ifEmpty { t(R.string.cloudllm_unknown_error) }
                            )
                        }
                        notesToast(epoch, message)
                        return@launch
                    }
                }
                if (notesApplyTranscribedText(note, resultText, engineLabel)) {
                    notesToast(epoch, t(R.string.notes_transcription_complete_the_audio_file))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                notesToast(
                    epoch,
                    t(R.string.capture_transcription_failed) + (e.message ?: t(R.string.notes_please_try_again_later))
                )
            } finally {
                _notesUiState.update { it.copy(transcribeBusyIds = it.transcribeBusyIds - note.id) }
            }
        }
    }

    /** 新建会话并切换为当前会话。 */
    private fun notesCreateSession(title: String, course: String, scene: String) {
        if (_notesUiState.value.sessionBusy) return
        val trimmed = title.trim()
        if (trimmed.isEmpty()) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.capture_please_enter_a_session_name)))
            return
        }
        val epoch = notesEpoch
        _notesUiState.update { it.copy(sessionBusy = true) }
        viewModelScope.launch {
            try {
                val session = sessionUseCases.create(
                    title = trimmed,
                    course = course,
                    scene = scene,
                    device = app.localDeviceName()
                )
                if (session == null) {
                    notesToast(epoch, t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                app.updateActiveId(session.id)
                notesSend(epoch, NotesEvent.SessionCreated)
            } finally {
                _notesUiState.update { it.copy(sessionBusy = false) }
            }
        }
    }

    /** 修改会话标题 / 课程 / 场景。 */
    private fun notesRenameSession(sessionId: String, title: String, course: String, scene: String) {
        if (_notesUiState.value.sessionBusy) return
        val trimmed = title.trim()
        if (trimmed.isEmpty()) {
            notesEventChannel.trySend(NotesEvent.Toast(t(R.string.capture_session_name_cannot_be_empty)))
            return
        }
        val epoch = notesEpoch
        _notesUiState.update { it.copy(sessionBusy = true) }
        viewModelScope.launch {
            try {
                val saved = sessionUseCases.update(sessionId, trimmed, course, scene)
                if (!saved) {
                    notesToast(epoch, t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                notesSend(epoch, NotesEvent.SessionRenamed)
            } finally {
                _notesUiState.update { it.copy(sessionBusy = false) }
            }
        }
    }

    /** 删除会话并清理不再被引用的沙箱媒体。 */
    private fun notesDeleteSession(target: StudySession) {
        if (_notesUiState.value.sessionBusy) return
        val epoch = notesEpoch
        _notesUiState.update { it.copy(sessionBusy = true) }
        viewModelScope.launch {
            try {
                val wasActive = app.activeId.value == target.id
                val result = sessionUseCases.delete(target)
                if (!result.ok) {
                    notesLoadConfirmed()
                    notesToast(epoch, t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                if (wasActive) app.updateActiveId(result.sessions.firstOrNull()?.id ?: "")
                val filesDir = getApplication<Application>().filesDir.absolutePath
                for (uri in result.mediaUris) {
                    if (!noteUseCases.isMediaUsedByOthers(uri, "")) {
                        mediaUseCases.removeSandboxMedia(uri, filesDir)
                    }
                }
                notesSend(epoch, NotesEvent.SessionDeleted(target.id))
                notesLoadConfirmed()
                app.refreshReviewWidget()
                notesToast(epoch, t(R.string.capture_session_deleted))
            } finally {
                _notesUiState.update { it.copy(sessionBusy = false) }
            }
        }
    }

    /** 切换当前会话：把阅读位置归零。 */
    private fun notesSwitchSession(sessionId: String) {
        if (app.activeId.value == sessionId) return
        app.updateActiveId(sessionId)
        app.updateNotesPosition(0, 0)
    }

    // ── 由界面读取的全局状态委托（保留原 FlowNoteViewModel 的界面访问面） ──
    val sessions: StateFlow<List<StudySession>> get() = app.sessions
    val activeId: StateFlow<String> get() = app.activeId
    val pendingScroll: StateFlow<Int> get() = app.pendingScroll
    val pendingNoteId: StateFlow<String> get() = app.pendingNoteId
    val previewImageUri: StateFlow<String> get() = app.previewImageUri
    val notesIndex: Int get() = app.notesIndex
    val notesOffset: Int get() = app.notesOffset
    fun updateNotesPosition(index: Int, offset: Int) = app.updateNotesPosition(index, offset)
    fun consumePendingScroll() = app.consumePendingScroll()
    fun consumePendingNoteId() = app.consumePendingNoteId()
}
