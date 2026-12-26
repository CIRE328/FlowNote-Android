package com.flownote.learning.ui

import androidx.compose.material3.MaterialTheme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.R
import com.flownote.learning.model.AIService
import com.flownote.learning.model.AudioFilePlayer
import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.ConfirmedRecord
import com.flownote.learning.model.DeviceService
import com.flownote.learning.model.DoubtDiscoveryService
import com.flownote.learning.model.DoubtItem
import com.flownote.learning.model.DoubtResult
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.LLM_FEATURE_AUDIO_TRANSCRIBE
import com.flownote.learning.model.LLM_FEATURE_NOTE_OPTIMIZE
import com.flownote.learning.model.MaterialBackup
import com.flownote.learning.model.MaterialStore
import com.flownote.learning.model.MediaType
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.ProfileSnapshotStore
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.SceneUtil
import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.SystemAudioTranscriber
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.TtsReader
import com.flownote.learning.model.TtsState
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.WebSearchService
import com.flownote.learning.model.formatDateTime
import com.flownote.learning.model.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun NotesScreen(onGoLibrary: () -> Unit) {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val vm: FlowNoteViewModel = viewModel()
    val sessions by vm.sessions.collectAsState()
    val activeId by vm.activeId.collectAsState()
    val rev by vm.rev.collectAsState()
    val dataRev by vm.dataRev.collectAsState()
    val pendingScroll by vm.pendingScroll.collectAsState()
    val pendingNoteId by vm.pendingNoteId.collectAsState()

    val currentSession: StudySession = sessions.firstOrNull { it.id == activeId }
        ?: sessions.firstOrNull()
        ?: StudySession("", t(R.string.notes_no_notes_on_this_device), "", 0, "")

    var confirmedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var correctionTarget by remember { mutableStateOf("") }
    var correctionText by remember { mutableStateOf("") }
    var showCorrection by remember { mutableStateOf(false) }
    var showDoubt by remember { mutableStateOf(false) }
    var doubtResult by remember { mutableStateOf(DoubtResult()) }
    var doubtBusy by remember { mutableStateOf(false) }
    var doubtCancelKey by remember { mutableStateOf("") }
    var confirmBusy by remember { mutableStateOf(false) }
    var correctionBusy by remember { mutableStateOf(false) }
    var noteMutationBusy by remember { mutableStateOf(false) }
    var bilingualOnly by remember { mutableStateOf(false) }
    var showSessionSheet by remember { mutableStateOf(false) }
    var newSessionTitle by remember { mutableStateOf("") }
    var newSessionCourse by remember { mutableStateOf("") }
    var newSessionScene by remember { mutableStateOf(StudyScene.IN_CLASS) }
    var renamingId by remember { mutableStateOf("") }
    var renameTitle by remember { mutableStateOf("") }
    var renameCourse by remember { mutableStateOf("") }
    var renameScene by remember { mutableStateOf(StudyScene.IN_CLASS) }
    var sessionBusy by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<NoteItem?>(null) }
    var removeSessionTarget by remember { mutableStateOf<StudySession?>(null) }
    var optTargetId by remember { mutableStateOf("") }
    var optText by remember { mutableStateOf("") }
    var optOriginal by remember { mutableStateOf("") }
    var showOptSheet by remember { mutableStateOf(false) }
    var optBusyId by remember { mutableStateOf("") }
    var audioPlayingUri by remember { mutableStateOf("") }
    var audioPaused by remember { mutableStateOf(false) }
    var ttsSpeakingId by remember { mutableStateOf("") }
    val ttsSeq = remember { intArrayOf(0) }
    val audioProgress = remember { AudioPlaybackProgress() }
    var transcribeBusyIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val tts = remember { TtsReader() }
    val audioPlayer = remember { AudioFilePlayer() }
    val listState = rememberLazyListState()
    val uiScope = rememberCoroutineScope()
    val noteHeaderCount = 3

    suspend fun loadConfirmed() {
        confirmedIds = ConfirmedNoteStore.all().map { it.noteId }.toSet()
    }

    LaunchedEffect(rev, dataRev) { loadConfirmed() }

    LaunchedEffect(Unit) {
        // 首次进入恢复上次阅读位置（首项索引 + 项内偏移），之后持续保存；读取 LazyListState 避免滚动重组。
        val restoredIndex = vm.notesIndex
        val restoredOffset = vm.notesOffset
        if (restoredIndex > 0 || restoredOffset > 0) {
            try {
                listState.scrollToItem(restoredIndex.coerceAtLeast(0), restoredOffset.coerceAtLeast(0))
            } catch (e: Exception) {
            }
        }
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> vm.updateNotesPosition(index, offset) }
    }

    LaunchedEffect(pendingScroll) {
        val target = pendingScroll
        if (target > 0) {
            delay(120)
            try {
                listState.animateScrollToItem(0, target)
            } catch (e: Exception) {
            }
            vm.consumePendingScroll()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            tts.shutdown()
            audioPlayer.stop()
            if (doubtCancelKey.isNotEmpty()) CloudLLMService.cancel(doubtCancelKey)
            vm.viewModelScope.launch { vm.persistNotesOffset() }
        }
    }

    fun isConfirmed(id: String): Boolean = confirmedIds.contains(id)

    fun noteInDb(note: NoteItem): Boolean =
        isConfirmed(note.id) || note.verify == VerifyState.CONFIRMED || note.verify == VerifyState.CORRECTED

    suspend fun restoreConfirmedAndMaterial(noteId: String, prevConfirmed: ConfirmedRecord?, prevMaterial: MaterialBackup) {
        try {
            if (prevConfirmed != null) ConfirmedNoteStore.restore(prevConfirmed)
            else ConfirmedNoteStore.remove(noteId)
        } catch (e: Exception) {
        }
        try {
            MaterialStore.restoreSnapshot(noteId, prevMaterial)
        } catch (e: Exception) {
        }
    }

    suspend fun confirmNote(note: NoteItem) {
        if (note.source == NoteSource.RECORDING && note.text.trim().isEmpty()) {
            toast(t(R.string.notes_transcribe_the_recording_before_confirmi))
            return
        }
        if (confirmBusy || noteMutationBusy) return
        confirmBusy = true
        noteMutationBusy = true
        val prevVerify = note.verify
        val prevTags = note.tags
        var stored = false
        var prevConfirmed: ConfirmedRecord? = null
        var prevMaterial = MaterialBackup(null, emptyList())
        try {
            if (isConfirmed(note.id) || ConfirmedNoteStore.has(note.id)) {
                loadConfirmed()
                return
            }
            val session = currentSession
            if (!note.hasTags()) {
                AIService.enrichTags(listOf(note), session.createdAt + note.timestamp)
            }
            prevConfirmed = ConfirmedNoteStore.get(note.id)
            prevMaterial = MaterialStore.snapshot(note.id)
            val putOk = ConfirmedNoteStore.put(note, session.id, session.course, session.scene, session.createdAt)
            if (!putOk) throw IllegalStateException("confirmed store put failed")
            stored = true
            note.verify = if (note.hasHistory()) VerifyState.CORRECTED else VerifyState.CONFIRMED
            val matOk = MaterialStore.ensureFromNote(note, session.course, session.scene, session.createdAt)
            if (!matOk) throw IllegalStateException("material ensure failed")
            val saved = SessionStore.save(vm.sessions.value)
            if (!saved) throw IllegalStateException("save sessions failed")
            vm.touchSessions()
            loadConfirmed()
            ProfileSnapshotStore.refresh(vm.sessions.value)
            vm.refreshReviewWidget()
        } catch (e: Exception) {
            note.verify = prevVerify
            note.tags = prevTags
            if (stored) restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
            vm.touchSessions()
            loadConfirmed()
            toast(t(R.string.notes_save_failed_please_retry))
        } finally {
            confirmBusy = false
            noteMutationBusy = false
        }
    }

    fun openCorrection(note: NoteItem) {
        if (noteInDb(note)) {
            toast(t(R.string.notes_undo_saving_before_correcting_a_saved_no))
            return
        }
        correctionTarget = note.id
        correctionText = note.text
        showCorrection = true
    }

    /** 仅保存未入库笔记的修正：更新笔记正文与修正历史，不写入确认库/资料库，等待用户手动入库。 */
    suspend fun applyCorrectionOnly(noteId: String, newText: String): Boolean {
        if (noteMutationBusy) return false
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) {
            toast(t(R.string.notes_correction_cannot_be_empty))
            return false
        }
        noteMutationBusy = true
        var target: NoteItem? = null
        var prevText = ""
        var prevOriginal = ""
        var prevVerify = VerifyState.UNCHECKED
        var prevHistory = ""
        var prevConfidence = 1.0
        var prevTags = ""
        return try {
            val session = currentSession
            for (note in session.notes) {
                if (note.id == noteId) {
                    if (noteInDb(note)) {
                        toast(t(R.string.notes_undo_saving_before_correcting_a_saved_no))
                        return false
                    }
                    target = note
                    prevText = note.text
                    prevOriginal = note.originalText
                    prevVerify = note.verify
                    prevHistory = note.editHistory
                    prevConfidence = note.confidence
                    prevTags = note.tags
                    val wasDoubt = note.verify == VerifyState.DOUBT
                    note.applyCorrection(trimmed)
                    // 修正不自动入库：保持未核对/待确认状态，入库由用户手动点击「放入资料库」。
                    note.verify = if (wasDoubt) VerifyState.DOUBT else VerifyState.UNCHECKED
                    note.confidence = 1.0
                    if (!note.hasTags()) AIService.enrichTags(listOf(note), session.createdAt + note.timestamp)
                    break
                }
            }
            val saved = SessionStore.save(vm.sessions.value)
            if (!saved) throw IllegalStateException("save sessions failed")
            showCorrection = false
            vm.touchSessions()
            toast(t(R.string.notes_correction_saved_not_yet_ingested))
            true
        } catch (e: Exception) {
            if (target != null) {
                target.text = prevText
                target.originalText = prevOriginal
                target.verify = prevVerify
                target.editHistory = prevHistory
                target.confidence = prevConfidence
                target.tags = prevTags
            }
            vm.touchSessions()
            toast(t(R.string.notes_failed_to_save_correction_please_try_aga))
            false
        } finally {
            noteMutationBusy = false
        }
    }

    suspend fun applyTextUpdate(noteId: String, newText: String): Boolean {
        if (noteMutationBusy) return false
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) {
            toast(t(R.string.notes_correction_cannot_be_empty))
            return false
        }
        noteMutationBusy = true
        var target: NoteItem? = null
        var prevText = ""
        var prevOriginal = ""
        var prevVerify = VerifyState.UNCHECKED
        var prevHistory = ""
        var prevConfidence = 1.0
        var prevTags = ""
        var stored = false
        var prevConfirmed: ConfirmedRecord? = null
        var prevMaterial = MaterialBackup(null, emptyList())
        return try {
            val session = currentSession
            for (note in session.notes) {
                if (note.id == noteId) {
                    target = note
                    prevText = note.text
                    prevOriginal = note.originalText
                    prevVerify = note.verify
                    prevHistory = note.editHistory
                    prevConfidence = note.confidence
                    prevTags = note.tags
                    val wasDoubt = note.verify == VerifyState.DOUBT
                    note.applyCorrection(trimmed)
                    if (note.verify != VerifyState.CORRECTED) note.verify = VerifyState.CONFIRMED
                    note.confidence = 1.0
                    if (!note.hasTags()) AIService.enrichTags(listOf(note), session.createdAt + note.timestamp)
                    if (wasDoubt) note.verify = VerifyState.DOUBT
                    prevConfirmed = ConfirmedNoteStore.get(note.id)
                    prevMaterial = MaterialStore.snapshot(note.id)
                    val putOk = ConfirmedNoteStore.put(note, session.id, session.course, session.scene, session.createdAt)
                    if (!putOk) throw IllegalStateException("confirmed store put failed")
                    stored = true
                    note.verify = if (trimmed != prevText) VerifyState.CORRECTED else VerifyState.CONFIRMED
                    val matOk = MaterialStore.ensureFromNote(note, session.course, session.scene, session.createdAt)
                    if (!matOk) throw IllegalStateException("material ensure failed")
                    break
                }
            }
            val saved = SessionStore.save(vm.sessions.value)
            if (!saved) throw IllegalStateException("save sessions failed")
            showCorrection = false
            showOptSheet = false
            vm.touchSessions()
            loadConfirmed()
            ProfileSnapshotStore.refresh(vm.sessions.value)
            vm.refreshReviewWidget()
            true
        } catch (e: Exception) {
            if (target != null) {
                target.text = prevText
                target.originalText = prevOriginal
                target.verify = prevVerify
                target.editHistory = prevHistory
                target.confidence = prevConfidence
                target.tags = prevTags
                if (stored) restoreConfirmedAndMaterial(target.id, prevConfirmed, prevMaterial)
            }
            vm.touchSessions()
            loadConfirmed()
            toast(t(R.string.notes_failed_to_save_correction_please_try_aga))
            false
        } finally {
            noteMutationBusy = false
        }
    }

    suspend fun submitCorrection() {
        if (correctionBusy || noteMutationBusy) return
        val trimmed = correctionText.trim()
        if (trimmed.isEmpty()) {
            toast(t(R.string.notes_correction_cannot_be_empty))
            return
        }
        correctionBusy = true
        try {
            applyCorrectionOnly(correctionTarget, trimmed)
        } finally {
            correctionBusy = false
        }
    }

    fun optimizeNote(note: NoteItem) {
        if (optBusyId.isNotEmpty() || noteMutationBusy) return
        val text = note.text.trim()
        if (text.isEmpty()) {
            toast(t(R.string.notes_this_note_has_no_text_to_optimize))
            return
        }
        optBusyId = note.id
        toast(t(R.string.notes_optimizing_note_with_the_cloud_llm))
        vm.viewModelScope.launch {
            try {
                val config = LLMConfigService.load()
                if (!LLMConfigService.isFeatureEnabled(config, LLM_FEATURE_NOTE_OPTIMIZE)) {
                    val reason = when {
                        !config.enabled -> t(R.string.doubtdiscovery_cloud_llm_is_off)
                        !LLMConfigService.ready(config) -> t(R.string.doubtdiscovery_online_llm_is_not_configured_yet)
                        else -> t(R.string.notes_ai_note_optimization_is_turned_off_in_fe)
                    }
                    toast(reason + t(R.string.notes_so_the_note_cannot_be_optimized))
                    return@launch
                }
                val cancelKey = "note-optimize-" + System.currentTimeMillis()
                val search = WebSearchService.search(note.text.take(80))
                val webContext = WebSearchService.toContext(search)
                val result = CloudLLMService.optimizeNote(note.text, webContext, config, cancelKey)
                if (result.ok && result.content.trim().isNotEmpty()) {
                    optTargetId = note.id
                    optOriginal = note.text
                    optText = result.content.trim()
                    showOptSheet = true
                } else if (!result.cancelled) {
                    toast(t(R.string.notes_ai_optimization_failed) + result.error)
                }
            } catch (e: Exception) {
                toast(t(R.string.notes_ai_optimization_failed_please_try_again))
            } finally {
                optBusyId = ""
            }
        }
    }

    suspend fun revokeNote(note: NoteItem) {
        if (noteMutationBusy) return
        noteMutationBusy = true
        try {
            val prevVerify = note.verify
            val prevConfirmed = ConfirmedNoteStore.get(note.id)
            val prevMaterial = MaterialStore.snapshot(note.id)
            val removed = ConfirmedNoteStore.remove(note.id)
            val matRemoved = if (removed) MaterialStore.remove(note.id) else false
            if (!removed || !matRemoved) {
                restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
                vm.touchSessions()
                loadConfirmed()
                toast(t(R.string.capture_operation_failed_please_try_again))
                return
            }
            note.verify = VerifyState.UNCHECKED
            vm.touchSessions()
            val saved = SessionStore.save(vm.sessions.value)
            if (!saved) {
                note.verify = prevVerify
                vm.touchSessions()
                restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
                loadConfirmed()
                toast(t(R.string.capture_operation_failed_please_try_again))
                return
            }
            ReviewScheduler.purgeNoteStates(listOf(note.id))
            loadConfirmed()
            ProfileSnapshotStore.refresh(vm.sessions.value)
            vm.refreshReviewWidget()
        } finally {
            noteMutationBusy = false
        }
    }

    fun isMediaUsedByOthers(uri: String, excludeNoteId: String): Boolean {
        for (session in vm.sessions.value) {
            for (n in session.notes) {
                if (n.id != excludeNoteId && n.mediaUri == uri) return true
            }
        }
        return false
    }

    suspend fun deleteNote(note: NoteItem) {
        if (noteMutationBusy) return
        noteMutationBusy = true
        try {
            val session = currentSession
            val prevNotes = ArrayList(session.notes)
            val next = session.notes.filter { it.id != note.id }.toMutableList()
            val prevConfirmed = ConfirmedNoteStore.get(note.id)
            val prevMaterial = MaterialStore.snapshot(note.id)
            val removedConfirmed = ConfirmedNoteStore.remove(note.id)
            val removedMat = if (removedConfirmed) MaterialStore.remove(note.id) else false
            if (!removedConfirmed || !removedMat) {
                restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
                vm.touchSessions()
                loadConfirmed()
                toast(t(R.string.capture_operation_failed_please_try_again))
                return
            }
            session.notes.clear()
            session.notes.addAll(next)
            vm.touchSessions()
            val saved = SessionStore.save(vm.sessions.value)
            if (!saved) {
                session.notes.clear()
                session.notes.addAll(prevNotes)
                vm.touchSessions()
                restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
                loadConfirmed()
                toast(t(R.string.capture_operation_failed_please_try_again))
                return
            }
            if (note.mediaUri.isNotEmpty() && note.mediaType != MediaType.NONE && !isMediaUsedByOthers(note.mediaUri, note.id)) {
                DeviceService.removeSandboxMedia(note.mediaUri, context.filesDir.absolutePath)
            }
            ReviewScheduler.purgeNoteStates(listOf(note.id))
            loadConfirmed()
            ProfileSnapshotStore.refresh(vm.sessions.value)
            vm.refreshReviewWidget()
            toast(t(R.string.notes_note_deleted))
        } finally {
            noteMutationBusy = false
        }
    }

    fun discoverDoubts(note: NoteItem) {
        if (doubtBusy) return
        doubtBusy = true
        toast(t(R.string.notes_analyzing_doubts_with_your_profile))
        vm.viewModelScope.launch {
            try {
                val config = LLMConfigService.load()
                val runKey = "doubt-discover-" + System.currentTimeMillis()
                doubtCancelKey = runKey
                val result = DoubtDiscoveryService.discover(note, vm.sessions.value, config, runKey)
                if (!result.cancelled) {
                    doubtResult = result
                    showDoubt = true
                }
            } catch (e: Exception) {
                toast(t(R.string.notes_doubt_analysis_failed_please_retry))
            } finally {
                doubtBusy = false
            }
        }
    }

    suspend fun decideDoubt(item: DoubtItem, adopt: Boolean): Boolean {
        val changed = DoubtDiscoveryService.apply(item, adopt, vm.sessions.value)
        vm.touchSessions()
        if (!changed) {
            loadConfirmed()
            toast(t(R.string.capture_operation_failed_please_try_again))
            return false
        }
        loadConfirmed()
        ProfileSnapshotStore.refresh(vm.sessions.value)
        vm.refreshReviewWidget()
        toast(if (adopt) t(R.string.notes_marked_to_confirm_a_mistake_card_will_be) else t(R.string.notes_ignored_profile_weights_adjusted))
        return true
    }

    fun previewImage(uri: String) {
        if (uri.isNotEmpty()) {
            vm.setPreviewImageUri(uri)
        }
    }

    fun speakNote(note: NoteItem) {
        if (ttsSpeakingId == note.id) {
            ttsSeq[0]++
            ttsSpeakingId = ""
            tts.stop()
            toast(t(R.string.notes_reading_stopped))
            return
        }
        val seq = ttsSeq[0] + 1
        ttsSeq[0] = seq
        if (tts.isSpeaking()) tts.stop()
        ttsSpeakingId = note.id
        vm.viewModelScope.launch {
            val ok = tts.speak(note.text) { state, message ->
                if (seq != ttsSeq[0]) return@speak
                if (state == TtsState.COMPLETED) {
                    ttsSpeakingId = ""
                    toast(t(R.string.notes_reading_finished))
                } else if (state == TtsState.ERROR) {
                    ttsSpeakingId = ""
                    toast(message.ifEmpty { t(R.string.aicapability_tts_failed) })
                } else if (state == TtsState.STOPPED) {
                    ttsSpeakingId = ""
                    toast(t(R.string.notes_reading_stopped))
                }
            }
            if (seq != ttsSeq[0]) return@launch
            if (!ok && ttsSpeakingId == note.id) {
                ttsSpeakingId = ""
                toast(t(R.string.notes_tts_is_not_supported_on_this_device))
            }
        }
    }

    fun playAudio(note: NoteItem) {
        if (audioPlayingUri == note.mediaUri) {
            if (audioPlayer.isPaused()) {
                if (audioPlayer.resume()) audioPaused = false
            } else if (audioPlayer.isPlaying()) {
                if (audioPlayer.pause()) {
                    audioPaused = true
                    val d = audioPlayer.durationMs()
                    if (d > 0) audioProgress.durationMs = d
                    audioProgress.positionMs = audioPlayer.currentPositionMs()
                }
            } else {
                audioPlayingUri = ""
                audioPaused = false
            }
            return
        }
        if (audioPlayer.isPlaying()) audioPlayer.stop()
        if (tts.isSpeaking()) tts.stop()
        audioPlayingUri = note.mediaUri
        audioPaused = false
        audioProgress.positionMs = 0
        audioProgress.durationMs = 0
        toast(t(R.string.notes_playing_audio))
        val started = audioPlayer.play(note.mediaUri) { state, message ->
            when (state) {
                "paused" -> {
                    audioPaused = true
                    val d = audioPlayer.durationMs()
                    if (d > 0) audioProgress.durationMs = d
                    audioProgress.positionMs = audioPlayer.currentPositionMs()
                    toast(t(R.string.notes_playback_paused))
                }
                "resumed" -> {
                    audioPaused = false
                    toast(t(R.string.notes_resume_audio))
                }
                "completed" -> {
                    audioPlayingUri = ""
                    audioPaused = false
                    audioProgress.positionMs = 0
                    audioProgress.durationMs = 0
                    toast(t(R.string.notes_audio_playback_finished))
                }
                "stopped" -> {
                    audioPlayingUri = ""
                    audioPaused = false
                    audioProgress.positionMs = 0
                    audioProgress.durationMs = 0
                }
                "error" -> {
                    audioPlayingUri = ""
                    audioPaused = false
                    audioProgress.positionMs = 0
                    audioProgress.durationMs = 0
                    toast(message.ifEmpty { t(R.string.aicapability_audio_playback_failed) })
                }
            }
        }
        if (!started) {
            audioPlayingUri = ""
            audioPaused = false
            audioProgress.positionMs = 0
            audioProgress.durationMs = 0
        }
    }

    LaunchedEffect(audioPlayingUri, audioPaused) {
        if (audioPlayingUri.isEmpty() || audioPaused) return@LaunchedEffect
        while (true) {
            val d = audioPlayer.durationMs()
            if (d > 0) audioProgress.durationMs = d
            val pos = audioPlayer.currentPositionMs()
            audioProgress.positionMs = if (d > 0) pos.coerceIn(0, d) else pos.coerceAtLeast(0)
            delay(200)
        }
    }

    fun seekAudio(note: NoteItem, ms: Int) {
        if (audioPlayingUri != note.mediaUri) return
        if (audioPlayer.seekTo(ms)) {
            val d = audioPlayer.durationMs()
            if (d > 0) audioProgress.durationMs = d
            audioProgress.positionMs = if (d > 0) ms.coerceIn(0, d) else ms.coerceAtLeast(0)
        }
    }

    fun stopAudio() {
        val wasPlaying = audioPlayer.isPlaying()
        if (wasPlaying) audioPlayer.stop()
        audioPlayingUri = ""
        audioPaused = false
        audioProgress.positionMs = 0
        audioProgress.durationMs = 0
        if (wasPlaying) toast(t(R.string.notes_playback_stopped))
    }

    suspend fun applyTranscribedText(note: NoteItem, text: String, engineLabel: String): Boolean {
        val liveSession = vm.sessions.value.firstOrNull { s -> s.notes.any { it.id == note.id } }
            ?: vm.sessions.value.firstOrNull { it.id == vm.activeId.value }
            ?: vm.sessions.value.firstOrNull() ?: currentSession
        val target = liveSession.notes.firstOrNull { it.id == note.id } ?: return false
        if (noteInDb(target)) {
            toast(t(R.string.notes_undo_ingestion_before_transcribing_this))
            return false
        }
        if (target.mediaType != MediaType.AUDIO || target.mediaUri.isEmpty()) return false
        val prevText = target.text
        val prevOriginal = target.originalText
        val prevVerify = target.verify
        val prevConfidence = target.confidence
        val prevSourceRef = target.sourceRef
        if (target.originalText.isBlank() && prevText.isNotBlank()) target.originalText = prevText
        target.text = text
        target.sourceRef = t(R.string.capture_live_recording) + engineLabel
        target.confidence = 0.78
        target.verify = VerifyState.DOUBT
        vm.touchSessions()
        val saved = SessionStore.save(vm.sessions.value)
        if (!saved) {
            target.text = prevText
            target.originalText = prevOriginal
            target.verify = prevVerify
            target.confidence = prevConfidence
            target.sourceRef = prevSourceRef
            vm.touchSessions()
            toast(t(R.string.notes_failed_to_save_transcription_please_try))
            return false
        }
        return true
    }

    fun transcribeRecordingNote(note: NoteItem) {
        if (transcribeBusyIds.contains(note.id)) return
        if (note.mediaType != MediaType.AUDIO || note.mediaUri.isEmpty()) {
            toast(t(R.string.aicapability_audio_file_is_empty_or_expired))
            return
        }
        val audioFile = java.io.File(note.mediaUri.removePrefix("file://"))
        if (!audioFile.exists() || audioFile.length() <= 0) {
            toast(t(R.string.aicapability_audio_file_is_empty_or_expired))
            return
        }
        if (noteInDb(note)) {
            toast(t(R.string.notes_undo_ingestion_before_transcribing_this))
            return
        }
        transcribeBusyIds = transcribeBusyIds + note.id
        vm.viewModelScope.launch {
            try {
                var resultText = ""
                var engineLabel = ""
                var cloudReady = false
                var cloudError = ""
                val config = try {
                    LLMConfigService.load()
                } catch (e: Exception) {
                    null
                }
                if (config != null && LLMConfigService.isFeatureEnabled(config, LLM_FEATURE_AUDIO_TRANSCRIBE)) {
                    cloudReady = true
                    toast(t(R.string.notes_transcribing_with_online_llm))
                    val cloudResult = CloudLLMService.transcribeAudio(note.mediaUri, config)
                    if (cloudResult.ok && cloudResult.content.trim().isNotEmpty()) {
                        resultText = cloudResult.content.trim()
                        engineLabel = t(R.string.notes_llm_transcribe)
                    } else {
                        cloudError = cloudResult.error
                    }
                }
                if (resultText.isEmpty()) {
                    // 在线大模型不可用/失败：尝试系统离线音频文件转写（Android 13+ 端侧识别，不支持则提示需要在线大模型）。
                    val sysResult = SystemAudioTranscriber.transcribe(note.mediaUri, vm.voiceLanguage.value)
                    if (sysResult.ok && sysResult.text.trim().isNotEmpty()) {
                        resultText = sysResult.text.trim()
                        engineLabel = t(R.string.notes_system_offline_transcription)
                    } else {
                        val message = if (!cloudReady) {
                            t(R.string.notes_the_online_llm_is_unavailable_and_system)
                        } else {
                            t(R.string.notes_online_llm_transcription_failed_0_and_sy, cloudError.ifEmpty { t(R.string.cloudllm_unknown_error) })
                        }
                        toast(message)
                        return@launch
                    }
                }
                if (applyTranscribedText(note, resultText, engineLabel)) {
                    toast(t(R.string.notes_transcription_complete_the_audio_file_is))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(t(R.string.capture_transcription_failed) + (e.message ?: t(R.string.notes_please_try_again_later)))
            } finally {
                transcribeBusyIds = transcribeBusyIds - note.id
            }
        }
    }

    fun openSessionSheet() {
        renamingId = ""
        newSessionTitle = ""
        newSessionCourse = ""
        newSessionScene = StudyScene.IN_CLASS
        showSessionSheet = true
    }

    fun createSession() {
        if (sessionBusy) return
        val title = newSessionTitle.trim()
        if (title.isEmpty()) {
            toast(t(R.string.capture_please_enter_a_session_name))
            return
        }
        sessionBusy = true
        vm.viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()
                val device = vm.localDeviceName()
                val session = StudySession(
                    "s_" + now + "_" + (0..999).random(), title, newSessionCourse.trim(), now, device
                )
                session.scene = SceneUtil.normalize(newSessionScene)
                val prevSessions = vm.sessions.value
                val prevActive = vm.activeId.value
                vm.updateSessions(listOf(session) + prevSessions)
                vm.updateActiveId(session.id)
                val saved = SessionStore.save(vm.sessions.value)
                if (!saved) {
                    vm.updateSessions(prevSessions)
                    vm.updateActiveId(prevActive)
                    toast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                ProfileSnapshotStore.refresh(vm.sessions.value)
                newSessionTitle = ""
                newSessionCourse = ""
                showSessionSheet = false
            } finally {
                sessionBusy = false
            }
        }
    }

    fun beginRename(session: StudySession) {
        renamingId = session.id
        renameTitle = session.title
        renameCourse = session.course
        renameScene = session.scene
    }

    fun saveRename() {
        if (sessionBusy) return
        val title = renameTitle.trim()
        if (title.isEmpty()) {
            toast(t(R.string.capture_session_name_cannot_be_empty))
            return
        }
        sessionBusy = true
        vm.viewModelScope.launch {
            try {
                var target: StudySession? = null
                var prevTitle = ""
                var prevCourse = ""
                var prevScene = StudyScene.IN_CLASS
                for (s in vm.sessions.value) {
                    if (s.id == renamingId) {
                        target = s
                        prevTitle = s.title
                        prevCourse = s.course
                        prevScene = s.scene
                        s.title = title
                        s.course = renameCourse.trim()
                        s.scene = SceneUtil.normalize(renameScene)
                        break
                    }
                }
                vm.touchSessions()
                val saved = SessionStore.save(vm.sessions.value)
                if (!saved) {
                    if (target != null) {
                        target.title = prevTitle
                        target.course = prevCourse
                        target.scene = prevScene
                    }
                    vm.touchSessions()
                    toast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                renamingId = ""
                ProfileSnapshotStore.refresh(vm.sessions.value)
            } finally {
                sessionBusy = false
            }
        }
    }

    fun removeSession(target: StudySession) {
        if (sessionBusy) return
        sessionBusy = true
        vm.viewModelScope.launch {
            try {
                val noteIds = target.notes.map { it.id }
                val mediaUris = target.notes.filter { it.mediaUri.isNotEmpty() && it.mediaType != MediaType.NONE }.map { it.mediaUri }
                val prevSessions = vm.sessions.value
                val prevActive = vm.activeId.value
                // 先备份确认库与资料库记录，删除中途失败时一并恢复
                val confirmedBackups = noteIds.associateWith { ConfirmedNoteStore.get(it) }
                val materialBackups = noteIds.associateWith { MaterialStore.snapshot(it) }
                val next = vm.sessions.value.filter { it.id != target.id }
                vm.updateSessions(next)
                if (vm.activeId.value == target.id) vm.updateActiveId(next.firstOrNull()?.id ?: "")
                var allOk = SessionStore.save(vm.sessions.value)
                if (allOk) {
                    for (id in noteIds) {
                        if (!ConfirmedNoteStore.remove(id)) allOk = false
                    }
                    if (!MaterialStore.removeMany(noteIds)) allOk = false
                }
                if (!allOk) {
                    // 回滚：重写会话、恢复确认库与资料库
                    SessionStore.save(prevSessions)
                    for (id in noteIds) {
                        val record = confirmedBackups[id]
                        if (record != null) ConfirmedNoteStore.restore(record) else ConfirmedNoteStore.remove(id)
                        val snapshot = materialBackups[id]
                        if (snapshot != null) MaterialStore.restoreSnapshot(id, snapshot)
                    }
                    vm.updateSessions(prevSessions)
                    vm.updateActiveId(prevActive)
                    loadConfirmed()
                    toast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                for (uri in mediaUris) {
                    if (!isMediaUsedByOthers(uri, "")) DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
                }
                if (renamingId == target.id) renamingId = ""
                ReviewScheduler.purgeNoteStates(noteIds)
                loadConfirmed()
                ProfileSnapshotStore.refresh(vm.sessions.value)
                vm.refreshReviewWidget()
                toast(t(R.string.capture_session_deleted))
            } finally {
                sessionBusy = false
            }
        }
    }

    fun sessionButtonTitle(title: String): String {
        val idx = title.indexOf("】")
        if (idx < 0) return title
        val rest = title.substring(idx + 1).trim()
        return rest.ifEmpty { title }
    }

    // 笔记按加入时间倒序展示：最晚加入的笔记排在最上面（与原展示顺序相反）。
    val orderedNotes = remember(rev, activeId, currentSession) {
        currentSession.notes.reversed()
    }
    val bilingualList = remember(orderedNotes) {
        orderedNotes.filter {
            it.source == NoteSource.TRANSLATION && it.originalText.isNotEmpty() && it.originalText != it.text
        }
    }
    val bilingualIdSet = remember(bilingualList) { bilingualList.map { it.id }.toSet() }
    // 开启「原文-译文对照阅读」时仅把译文笔记切换为对照卡片，其余笔记仍以普通卡片完整展示。
    val noteCardsList = remember(orderedNotes, bilingualOnly, bilingualIdSet) {
        if (bilingualOnly) orderedNotes.filter { it.id !in bilingualIdSet } else orderedNotes
    }
    val noteIndexMap = remember(orderedNotes) {
        orderedNotes.withIndex().associate { it.value.id to it.index }
    }
    val confirmedCount = remember(confirmedIds, rev, activeId, currentSession) {
        currentSession.notes.count { isConfirmed(it.id) }
    }
    val totalCount = currentSession.noteCount()

    LaunchedEffect(pendingNoteId) {
        val targetId = pendingNoteId
        if (targetId.isNotEmpty()) {
            val bilingualTarget = if (bilingualOnly) bilingualList.indexOfFirst { it.id == targetId } else -1
            val cardsTarget = noteCardsList.indexOfFirst { it.id == targetId }
            val extraBeforeCards = if (bilingualOnly) {
                bilingualList.size + if (bilingualList.isEmpty()) 1 else 0
            } else 0
            val targetIndex = when {
                cardsTarget >= 0 -> noteHeaderCount + extraBeforeCards + cardsTarget
                bilingualTarget >= 0 -> noteHeaderCount + bilingualTarget
                else -> -1
            }
            if (targetIndex >= 0) {
                delay(220)
                try {
                    listState.animateScrollToItem(targetIndex)
                } catch (e: Exception) {
                }
            }
            vm.consumePendingNoteId()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = screenTopPadding(), bottom = screenBottomPadding()
            )
        ) {
            // 会话切换条
            item(key = "sessions") {
            if (sessions.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FlowButton(
                        t(R.string.notes_manage), { openSessionSheet() }, modifier = Modifier.padding(end = 8.dp),
                        height = 32.dp, bg = c.accentLight, fg = c.onAccentLight, horizontalPadding = 12.dp
                    )
                    for (s in sessions) {
                        val fullTitle = sessionButtonTitle(s.title)
                        val isSelected = s.id == activeId
                        val chipTitle = if (!isSelected && fullTitle.length > 6) fullTitle.take(6) + "……" else fullTitle
                        FlowFilterChip(
                            selected = isSelected,
                            onClick = {
                                if (vm.activeId.value != s.id) {
                                    haptics.tick()
                                    vm.updateActiveId(s.id)
                                    vm.updateNotesPosition(0, 0)
                                    uiScope.launch { listState.animateScrollToItem(0) }
                                }
                            },
                            label = { Text(chipTitle, style = MaterialTheme.typography.bodySmall, maxLines = 1) },
                            modifier = Modifier.padding(end = 8.dp),
                            shape = MaterialTheme.shapes.small
                        )
                    }
                }
            }
            }

            // 入库进度
            item(key = "progress") {
            CardBox(animateSize = true) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                t(R.string.notes_saved) + confirmedCount + " / " + totalCount,
                                style = MaterialTheme.typography.bodyMedium, color = c.text
                            )
                            TagChip(SceneUtil.label(currentSession.scene), c.onAccentLight, c.accentLight, Modifier.padding(start = 8.dp))
                        }
                        if (currentSession.createdAt > 0) {
                            Text(
                                t(R.string.components_created) + formatDateTime(currentSession.createdAt),
                                style = MaterialTheme.typography.labelSmall,
                                color = c.textHint,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    FlowButton(
                        t(R.string.apppanels_material_organizing), onGoLibrary, height = 32.dp, radius = 12.dp,
                        bg = c.primaryLight, fg = c.onPrimaryLight
                    )
                }
                if (totalCount > 0) {
                    FlowWavyProgress(
                        progress = confirmedCount.toFloat() / totalCount,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        color = c.success,
                        trackColor = c.inputBg
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            }

            // 原文-译文对照阅读
            item(key = "bilingual") {
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(t(R.string.notes_original_translation_side_by_side), style = MaterialTheme.typography.bodyMedium, color = c.text)
                        Text(t(R.string.notes_total) + bilingualList.size + t(R.string.notes_groups), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp))
                    }
                    FlowSwitch(bilingualOnly, { bilingualOnly = it })
                }
            }
            Spacer(Modifier.height(12.dp))
            }

            if (bilingualOnly) {
                if (bilingualList.isEmpty()) {
                    item(key = "bilingualEmpty") {
                        Text(
                            t(R.string.notes_no_translation_notes_in_this_session), style = MaterialTheme.typography.bodySmall, color = c.textHint,
                            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
                        )
                    }
                }
                itemsIndexed(bilingualList, key = { _, note -> "bilingual_${note.id}" }) { index, note ->
                    Box(
                        modifier = Modifier.animateItem(
                            fadeInSpec = motion.fastEffectsSpec(),
                            placementSpec = motion.defaultSpatialSpec<IntOffset>(),
                            fadeOutSpec = motion.fastEffectsSpec()
                        )
                    ) {
                    Column {
                    CardBox {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                            Text(
                                t(R.string.notes_compare) + (index + 1) + " · " + SceneUtil.label(currentSession.scene),
                                style = MaterialTheme.typography.labelSmall, color = c.primary, modifier = Modifier.weight(1f)
                            )
                            Text(note.verifyLabel(), style = MaterialTheme.typography.labelSmall, color = c.warning)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Column(
                                modifier = Modifier.weight(1f).clip(MaterialTheme.shapes.small).background(c.bg).padding(8.dp)
                            ) {
                                Text(t(R.string.components_original), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                                Text(note.originalText, style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.padding(top = 4.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(
                                modifier = Modifier.weight(1f).clip(MaterialTheme.shapes.small).background(c.primaryLight).padding(8.dp)
                            ) {
                                Text(t(R.string.notes_translation_cloud_generated_to_verify), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                                Text(note.text, style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Text(
                                t(R.string.components_source) + com.flownote.learning.model.sanitizeSourceRef(note.sourceRef), style = MaterialTheme.typography.labelSmall, color = c.textHint,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                            )
                            Text(t(R.string.components_confidence) + note.confidencePercent() + "%", style = MaterialTheme.typography.labelSmall, color = c.warning)
                        }
                        Text(
                            t(R.string.components_created) + note.createdAtText(currentSession.createdAt),
                            style = MaterialTheme.typography.labelSmall, color = c.textHint,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                        )
                        val inDb = noteInDb(note)
                        Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                            FlowButton(
                                if (inDb) t(R.string.components_saved_counts_toward_profile) else t(R.string.components_save_to_library),
                                { vm.viewModelScope.launch { confirmNote(note) } },
                                modifier = Modifier.weight(0.6f), height = 34.dp,
                                enabled = !inDb,
                                bg = if (inDb) c.bg else c.success,
                                fg = if (inDb) c.textHint else c.onSuccess
                            )
                            Spacer(Modifier.width(8.dp))
                            if (inDb) {
                                FlowButton(
                                    t(R.string.components_undo_save), { vm.viewModelScope.launch { revokeNote(note) } }, modifier = Modifier.weight(0.4f),
                                    height = 34.dp, bg = c.primaryLight, fg = c.onPrimaryLight
                                )
                            } else {
                                FlowButton(
                                    t(R.string.notes_edit_translation), { openCorrection(note) }, modifier = Modifier.weight(0.4f),
                                    height = 34.dp, bg = c.warningLight, fg = c.onWarningLight
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    }
                    }
                }
            }

            itemsIndexed(noteCardsList, key = { _, note -> note.id }) { index, note ->
                Box(
                    modifier = Modifier.animateItem(
                        fadeInSpec = motion.fastEffectsSpec(),
                        placementSpec = motion.defaultSpatialSpec<IntOffset>(),
                        fadeOutSpec = motion.fastEffectsSpec()
                    )
                ) {
                    Column {
                        NoteCard(
                            note = note,
                            index = noteIndexMap[note.id] ?: index,
                            inDb = isConfirmed(note.id),
                            sceneLabel = SceneUtil.label(currentSession.scene),
                            createdAtText = note.createdAtText(currentSession.createdAt),
                            optimizing = optBusyId == note.id,
                            onConfirm = { vm.viewModelScope.launch { confirmNote(note) } },
                            onCorrect = { openCorrection(note) },
                            onRevoke = { vm.viewModelScope.launch { revokeNote(note) } },
                            onOpenImage = { previewImage(note.mediaUri) },
                            onSpeak = { speakNote(note) },
                            speaking = ttsSpeakingId == note.id,
                            audioPlaying = audioPlayingUri == note.mediaUri,
                            audioPaused = audioPaused && audioPlayingUri == note.mediaUri,
                            audioTranscribing = transcribeBusyIds.contains(note.id),
                            audioProgress = audioProgress,
                            onPlayAudio = { playAudio(note) },
                            onStopAudio = { stopAudio() },
                            onTranscribeAudio = { transcribeRecordingNote(note) },
                            onSeekAudio = { ms -> seekAudio(note, ms) },
                            onOptimize = { optimizeNote(note) },
                            onDoubt = { discoverDoubts(note) },
                            onDelete = {
                                if (isConfirmed(note.id)) {
                                    toast(t(R.string.notes_undo_saving_before_deleting_a_saved_note))
                                } else {
                                    deleteTarget = note
                                }
                            }
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
            if (currentSession.noteCount() == 0) {
                item(key = "empty") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(top = 56.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Description,
                            contentDescription = null,
                            tint = c.divider,
                            modifier = Modifier.padding(bottom = 2.dp).width(46.dp).height(46.dp)
                        )
                        Text(t(R.string.notes_no_notes), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(top = 12.dp))
                        Text(t(R.string.notes_add_content_on_the_capture_page_first), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }

    // 修正弹层
    if (showCorrection) {
        BottomSheetBox(onDismiss = { showCorrection = false }) {
            Text(t(R.string.components_edit_note), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))
            // 长 OCR 文字不再无限撑高输入框：编辑区限定最大高度并可独立滚动，底部按钮固定可见。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 435.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                FlowTextField(
                    value = correctionText, onValueChange = { correctionText = it },
                    placeholder = t(R.string.notes_enter_the_correct_content), singleLine = false, minHeight = 140.dp, maxHeight = 420.dp, fontSize = 14,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }
            Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                FlowButton(
                    t(R.string.apppanels_cancel), { showCorrection = false }, modifier = Modifier.weight(1f), height = 42.dp,
                    bg = c.bg, fg = c.textSecondary, fontSize = 14
                )
                Spacer(Modifier.width(12.dp))
                FlowButton(
                    t(R.string.notes_save_correction), { vm.viewModelScope.launch { submitCorrection() } },
                    modifier = Modifier.weight(1f), height = 42.dp, fontSize = 14, bold = true
                )
            }
        }
    }

    // 疑点弹层
    if (showDoubt) {
        BottomSheetBox(onDismiss = { showDoubt = false }) {
            DoubtPanel(result = doubtResult, onDecide = { item, adopt -> decideDoubt(item, adopt) }, onClose = { showDoubt = false })
        }
    }

    // AI 优化结果弹层
    if (showOptSheet) {
        BottomSheetBox(onDismiss = { if (optBusyId.isEmpty()) showOptSheet = false }) {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                Text(t(R.string.notes_ai_optimization_result), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 8.dp))
                Text(t(R.string.notes_original_note), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                Text(
                    optOriginal, style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                        .clip(MaterialTheme.shapes.small).background(c.bg).padding(10.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(t(R.string.notes_optimized_you_can_keep_editing), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                FlowTextField(
                    value = optText, onValueChange = { optText = it },
                    placeholder = t(R.string.notes_optimized_note_content), singleLine = false, minHeight = 140.dp, fontSize = 14
                )
                Text(
                    t(R.string.notes_applying_saves_it_as_a_correction_and_in),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    FlowButton(
                        t(R.string.apppanels_cancel), { showOptSheet = false }, modifier = Modifier.weight(1f), height = 42.dp,
                        bg = c.bg, fg = c.textSecondary, fontSize = 14
                    )
                    Spacer(Modifier.width(12.dp))
                    FlowButton(
                        t(R.string.notes_apply_save),
                        {
                            if (noteMutationBusy) return@FlowButton
                            vm.viewModelScope.launch {
                                applyTextUpdate(optTargetId, optText)
                            }
                        },
                        modifier = Modifier.weight(1f), height = 42.dp, fontSize = 14, bold = true,
                        enabled = optText.trim().isNotEmpty()
                    )
                }
            }
        }
    }

    // 会话管理弹层
    if (showSessionSheet) {
        BottomSheetBox(onDismiss = { showSessionSheet = false }) {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                Text(t(R.string.notes_session_management), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))
                Text(t(R.string.capture_new_session), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 6.dp))
                FlowTextField(
                    value = newSessionTitle, onValueChange = { newSessionTitle = it },
                    placeholder = t(R.string.capture_session_name_e_g_calculus_lecture_3), minHeight = 40.dp, fontSize = 12
                )
                Spacer(Modifier.height(8.dp))
                FlowTextField(
                    value = newSessionCourse, onValueChange = { newSessionCourse = it },
                    placeholder = t(R.string.capture_course_optional), minHeight = 40.dp, fontSize = 12
                )
                Spacer(Modifier.height(8.dp))
                FlowSegmented(
                    options = listOf(t(R.string.data_in_class) to StudyScene.IN_CLASS, t(R.string.data_after_class) to StudyScene.AFTER_CLASS),
                    selected = newSessionScene,
                    onSelect = { newSessionScene = it }
                )
                Spacer(Modifier.height(12.dp))
                FlowButton(
                    if (sessionBusy) t(R.string.capture_processing) else t(R.string.capture_create_switch), { createSession() },
                    modifier = Modifier.fillMaxWidth(), height = 40.dp, fontSize = 12, bold = true, enabled = !sessionBusy
                )
                Spacer(Modifier.height(16.dp))
                FlowDivider()
                Spacer(Modifier.height(16.dp))
                Text(
                    t(R.string.notes_existing_sessions) + sessions.size + "）", style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary, modifier = Modifier.padding(bottom = 8.dp)
                )
                AnimatedPlacementColumn(items = sessions, keyOf = { it.id }) { s ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(c.bg)
                            .padding(12.dp)
                    ) {
                        if (renamingId == s.id) {
                            FlowTextField(
                                value = renameTitle, onValueChange = { renameTitle = it },
                                placeholder = t(R.string.capture_session_name), minHeight = 40.dp, fontSize = 12
                            )
                            Spacer(Modifier.height(8.dp))
                            FlowTextField(
                                value = renameCourse, onValueChange = { renameCourse = it },
                                placeholder = t(R.string.capture_course_optional), minHeight = 40.dp, fontSize = 12
                            )
                            Spacer(Modifier.height(8.dp))
                            FlowSegmented(
                                options = listOf(t(R.string.data_in_class) to StudyScene.IN_CLASS, t(R.string.data_after_class) to StudyScene.AFTER_CLASS),
                                selected = renameScene,
                                onSelect = { renameScene = it }
                            )
                            Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                FlowButton(
                                    t(R.string.apppanels_cancel), { renamingId = "" }, modifier = Modifier.weight(1f), height = 34.dp,
                                    bg = c.bg, fg = c.textSecondary, borderColor = c.divider
                                )
                                Spacer(Modifier.width(8.dp))
                                FlowButton(
                                    t(R.string.material_save), { saveRename() }, modifier = Modifier.weight(1f), height = 34.dp,
                                    fontSize = 12, bold = true
                                )
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        s.title, style = MaterialTheme.typography.bodySmall, color = c.text,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        (if (s.course.isNotEmpty()) s.course + " · " else "") + s.notes.size + t(R.string.capture_notes) +
                                            (if (s.id == activeId) t(R.string.notes_current) else ""),
                                        style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                                    )
                                    Text(
                                        t(R.string.components_created) + formatDateTime(s.createdAt),
                                        style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                                FlowButton(
                                    t(R.string.notes_rename), { haptics.tick(); beginRename(s) }, height = 28.dp, radius = 8.dp,
                                    bg = c.primaryLight, fg = c.onPrimaryLight, fontSize = 11, horizontalPadding = 10.dp
                                )
                                Spacer(Modifier.width(6.dp))
                                FlowButton(
                                    t(R.string.capture_delete), { haptics.reject(); removeSessionTarget = s }, height = 28.dp, radius = 8.dp,
                                    bg = c.dangerLight, fg = c.onDangerLight, fontSize = 11, horizontalPadding = 10.dp
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 删除笔记确认
    deleteTarget?.let { note ->
        FlowDialog(
            title = t(R.string.components_delete_note),
            message = t(R.string.notes_deleting_removes_this_note_and_its_libra),
            confirmText = t(R.string.capture_delete),
            onConfirm = {
                deleteTarget = null
                vm.viewModelScope.launch { deleteNote(note) }
            },
            onDismiss = { deleteTarget = null },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }

    // 删除会话确认
    removeSessionTarget?.let { target ->
        FlowDialog(
            title = t(R.string.capture_delete_session),
            message = t(R.string.notes_will_delete) + target.title + t(R.string.capture_and_its) + target.notes.size +
                t(R.string.capture_notes_and_removes_confirmed_records_and),
            confirmText = t(R.string.capture_delete),
            onConfirm = {
                removeSessionTarget = null
                removeSession(target)
            },
            onDismiss = { removeSessionTarget = null },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }

}
