package com.flownote.learning.ui.notes

import com.flownote.learning.di.AppContainer
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.R
import com.flownote.learning.model.AudioFilePlayer
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.TtsReader
import com.flownote.learning.model.TtsState
import com.flownote.learning.model.t
import com.flownote.learning.ui.rememberFlowHaptics
import com.flownote.learning.ui.rememberToast
import com.flownote.learning.vm.NotesViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * 笔记屏有状态入口：只做状态订阅、把用户操作转成 [NotesAction] 交给 ViewModel。
 *
 * 业务判断与业务协程都在 ViewModel 里；这里保留的只有界面层职责：
 * 朗读 / 音频播放器、列表滚动位置恢复与保存、进入定位动画、一次性事件落地。
 */
@Composable
fun NotesScreen(onGoLibrary: () -> Unit) {
    val vm: NotesViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val state by vm.notesUiState.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val activeId by vm.activeId.collectAsStateWithLifecycle()
    val pendingScroll by vm.pendingScroll.collectAsStateWithLifecycle()
    val pendingNoteId by vm.pendingNoteId.collectAsStateWithLifecycle()
    val previewUri by vm.previewImageUri.collectAsStateWithLifecycle()

    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val draft = rememberNotesDraftState()
    val playback = remember { NotesPlaybackState() }
    val tts = remember { TtsReader() }
    val audioPlayer = remember { AudioFilePlayer() }
    val listState = rememberLazyListState()
    val uiScope = rememberCoroutineScope()
    val ttsSeq = remember { intArrayOf(0) }
    val noteHeaderCount = 3

    val onAction: (NotesAction) -> Unit = { vm.onAction(it) }

    LaunchedEffect(Unit) { onAction(NotesAction.Enter) }

    DisposableEffect(Unit) {
        onDispose {
            tts.shutdown()
            audioPlayer.stop()
            onAction(NotesAction.Leave)
        }
    }

    // 首次进入恢复上次阅读位置（首项索引 + 项内偏移），之后持续保存；读取 LazyListState 避免滚动重组。
    LaunchedEffect(Unit) {
        val restoredIndex = vm.notesIndex
        val restoredOffset = vm.notesOffset
        if (restoredIndex > 0 || restoredOffset > 0) {
            try {
                listState.scrollToItem(restoredIndex.coerceAtLeast(0), restoredOffset.coerceAtLeast(0))
            } catch (e: Exception) {
                FlowLog.w("NotesScreen", "swallowed exception", e)
            }
        }
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> vm.updateNotesPosition(index, offset) }
    }

    LaunchedEffect(pendingScroll) {
        val target = pendingScroll
        if (target > 0) {
            delay(120.milliseconds)
            try {
                listState.animateScrollToItem(0, target)
            } catch (e: Exception) {
                FlowLog.w("NotesScreen", "swallowed exception", e)
            }
            vm.consumePendingScroll()
        }
    }

    // 一次性事件落地：toast 与草稿态回写。
    LaunchedEffect(Unit) {
        vm.notesEvents.collect { event ->
            when (event) {
                is NotesEvent.Toast -> toast(event.message)
                is NotesEvent.OpenCorrection -> {
                    draft.correctionTarget = event.noteId
                    draft.correctionText = event.text
                    draft.showCorrection = true
                }
                NotesEvent.CorrectionSaved -> draft.showCorrection = false
                NotesEvent.TextUpdated -> {
                    draft.showCorrection = false
                    draft.showOptSheet = false
                }
                is NotesEvent.OptimizeReady -> {
                    draft.optTargetId = event.noteId
                    draft.optOriginal = event.original
                    draft.optText = event.optimized
                    draft.showOptSheet = true
                }
                is NotesEvent.DoubtReady -> {
                    draft.doubtResult = event.result
                    draft.showDoubt = true
                }
                NotesEvent.SessionCreated -> {
                    draft.newSessionTitle = ""
                    draft.newSessionCourse = ""
                    draft.showSessionSheet = false
                }
                NotesEvent.SessionRenamed -> draft.renamingId = ""
                is NotesEvent.SessionDeleted -> if (draft.renamingId == event.sessionId) draft.renamingId = ""
            }
        }
    }

    // 朗读（TTS）：与播放器一样属于界面层资源，回调里直接写播放态。
    fun speakNote(note: com.flownote.learning.model.NoteItem) {
        if (playback.speakingId == note.id) {
            ttsSeq[0]++
            playback.speakingId = ""
            tts.stop()
            toast(t(R.string.notes_reading_stopped))
            return
        }
        val seq = ttsSeq[0] + 1
        ttsSeq[0] = seq
        if (tts.isSpeaking()) tts.stop()
        playback.speakingId = note.id
        uiScope.launch {
            val ok = tts.speak(note.text) { state, message ->
                if (seq != ttsSeq[0]) return@speak
                if (state == TtsState.COMPLETED) {
                    playback.speakingId = ""
                    toast(t(R.string.notes_reading_finished))
                } else if (state == TtsState.ERROR) {
                    playback.speakingId = ""
                    toast(message.ifEmpty { t(R.string.aicapability_tts_failed) })
                } else if (state == TtsState.STOPPED) {
                    playback.speakingId = ""
                    toast(t(R.string.notes_reading_stopped))
                }
            }
            if (seq != ttsSeq[0]) return@launch
            if (!ok && playback.speakingId == note.id) {
                playback.speakingId = ""
                toast(t(R.string.notes_tts_is_not_supported_on_this_device))
            }
        }
    }

    fun playAudio(note: com.flownote.learning.model.NoteItem) {
        if (playback.playingUri == note.mediaUri) {
            if (audioPlayer.isPaused()) {
                if (audioPlayer.resume()) playback.paused = false
            } else if (audioPlayer.isPlaying()) {
                if (audioPlayer.pause()) {
                    playback.paused = true
                    val d = audioPlayer.durationMs()
                    if (d > 0) playback.progress.durationMs = d
                    playback.progress.positionMs = audioPlayer.currentPositionMs()
                }
            } else {
                playback.playingUri = ""
                playback.paused = false
            }
            return
        }
        if (audioPlayer.isPlaying()) audioPlayer.stop()
        if (tts.isSpeaking()) tts.stop()
        playback.playingUri = note.mediaUri
        playback.paused = false
        playback.progress.positionMs = 0
        playback.progress.durationMs = 0
        toast(t(R.string.notes_playing_audio))
        val started = audioPlayer.play(note.mediaUri) { state, message ->
            when (state) {
                "paused" -> {
                    playback.paused = true
                    val d = audioPlayer.durationMs()
                    if (d > 0) playback.progress.durationMs = d
                    playback.progress.positionMs = audioPlayer.currentPositionMs()
                    toast(t(R.string.notes_playback_paused))
                }
                "resumed" -> {
                    playback.paused = false
                    toast(t(R.string.notes_resume_audio))
                }
                "completed" -> {
                    playback.playingUri = ""
                    playback.paused = false
                    playback.progress.positionMs = 0
                    playback.progress.durationMs = 0
                    toast(t(R.string.notes_audio_playback_finished))
                }
                "stopped" -> {
                    playback.playingUri = ""
                    playback.paused = false
                    playback.progress.positionMs = 0
                    playback.progress.durationMs = 0
                }
                "error" -> {
                    playback.playingUri = ""
                    playback.paused = false
                    playback.progress.positionMs = 0
                    playback.progress.durationMs = 0
                    toast(message.ifEmpty { t(R.string.aicapability_audio_playback_failed) })
                }
            }
        }
        if (!started) {
            playback.playingUri = ""
            playback.paused = false
            playback.progress.positionMs = 0
            playback.progress.durationMs = 0
        }
    }

    // 播放进度轮询（高频瞬态：只写播放态对象，不进 UiState）。
    LaunchedEffect(playback.playingUri, playback.paused) {
        if (playback.playingUri.isEmpty() || playback.paused) return@LaunchedEffect
        while (true) {
            val d = audioPlayer.durationMs()
            if (d > 0) playback.progress.durationMs = d
            val pos = audioPlayer.currentPositionMs()
            playback.progress.positionMs = if (d > 0) pos.coerceIn(0, d) else pos.coerceAtLeast(0)
            delay(200.milliseconds)
        }
    }

    fun seekAudio(note: com.flownote.learning.model.NoteItem, ms: Int) {
        if (playback.playingUri != note.mediaUri) return
        if (audioPlayer.seekTo(ms)) {
            val d = audioPlayer.durationMs()
            if (d > 0) playback.progress.durationMs = d
            playback.progress.positionMs = if (d > 0) ms.coerceIn(0, d) else ms.coerceAtLeast(0)
        }
    }

    fun stopAudio() {
        val wasPlaying = audioPlayer.isPlaying()
        if (wasPlaying) audioPlayer.stop()
        playback.playingUri = ""
        playback.paused = false
        playback.progress.positionMs = 0
        playback.progress.durationMs = 0
        if (wasPlaying) toast(t(R.string.notes_playback_stopped))
    }

    // 进入定位：采集页点某条记录后滚动到对应笔记（与列表展示顺序保持一致）。
    val currentSession = sessions.firstOrNull { it.id == activeId } ?: sessions.firstOrNull()
    val orderedNotes = remember(activeId, currentSession) {
        if (currentSession == null) emptyList() else notesOrdered(currentSession)
    }
    val bilingualAll = remember(orderedNotes) { notesBilingual(orderedNotes) }
    val bilingualIdSet = remember(bilingualAll) { bilingualAll.map { it.id }.toSet() }
    val noteCardsList = remember(orderedNotes, draft.bilingualOnly, bilingualIdSet, bilingualAll) {
        if (draft.bilingualOnly) orderedNotes.filter { it.id !in bilingualIdSet } else orderedNotes
    }

    LaunchedEffect(pendingNoteId) {
        val targetId = pendingNoteId
        if (targetId.isNotEmpty()) {
            val bilingualTarget = if (draft.bilingualOnly) bilingualAll.indexOfFirst { it.id == targetId } else -1
            val cardsTarget = noteCardsList.indexOfFirst { it.id == targetId }
            val extraBeforeCards = if (draft.bilingualOnly) {
                bilingualAll.size + if (bilingualAll.isEmpty()) 1 else 0
            } else 0
            val targetIndex = when {
                cardsTarget >= 0 -> noteHeaderCount + extraBeforeCards + cardsTarget
                bilingualTarget >= 0 -> noteHeaderCount + bilingualTarget
                else -> -1
            }
            if (targetIndex >= 0) {
                delay(220.milliseconds)
                try {
                    listState.animateScrollToItem(targetIndex)
                } catch (e: Exception) {
                    FlowLog.w("NotesScreen", "swallowed exception", e)
                }
            }
            vm.consumePendingNoteId()
        }
    }

    NotesContent(
        state = state,
        sessions = sessions,
        activeId = activeId,
        draft = draft,
        playback = playback,
        previewUri = previewUri,
        listState = listState,
        onAction = onAction,
        onDecideDoubt = { item, adopt -> vm.decideDoubtForNotes(item, adopt) },
        onSpeak = { speakNote(it) },
        onPlayAudio = { playAudio(it) },
        onStopAudio = { stopAudio() },
        onSeekAudio = { note, ms -> seekAudio(note, ms) },
        onSwitchSession = { id ->
            if (activeId != id) {
                haptics.tick()
                onAction(NotesAction.SwitchSession(id))
                uiScope.launch { listState.animateScrollToItem(0) }
            }
        },
        onRenameSession = { s ->
            haptics.tick()
            draft.renamingId = s.id
            draft.renameTitle = s.title
            draft.renameCourse = s.course
            draft.renameScene = s.scene
        },
        onRequestDeleteSession = { s ->
            haptics.reject()
            draft.removeSessionTarget = s
        },
        onGoLibrary = onGoLibrary
    )
}
