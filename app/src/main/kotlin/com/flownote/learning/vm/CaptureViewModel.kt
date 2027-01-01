package com.flownote.learning.vm

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LANG_EN
import com.flownote.learning.model.LLM_FEATURE_AUDIO_TRANSCRIBE
import com.flownote.learning.model.LLM_FEATURE_CAPTURE_TRANSLATE
import com.flownote.learning.model.LocaleCatalog
import com.flownote.learning.model.MediaType
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.SpeechSession
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.VoiceRecordingSession
import com.flownote.learning.model.currentLanguage
import com.flownote.learning.model.formatDateTime
import com.flownote.learning.model.normalizeLanguage
import com.flownote.learning.model.closingPunctuationFor
import com.flownote.learning.model.t
import com.flownote.learning.model.updateSession
import com.flownote.learning.ui.capture.CaptureAction
import com.flownote.learning.ui.capture.CaptureEvent
import com.flownote.learning.ui.capture.CaptureUiState
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

/**
 * 采集屏 ViewModel：语音采集状态机、OCR、文档 / 媒体导入、云转写与会话管理。
 *
 * 阶段 3 拆分自原 `FlowNoteViewModel` 的对应分段；全局状态通过 `app`（AppContainer.appState 单例）共享。
 */
class CaptureViewModel(application: Application) : AndroidViewModel(application) {
    private val app = AppContainer.appState

    private val mediaUseCases = AppContainer.mediaUseCases
    private val captureUseCases = AppContainer.captureUseCases
    private val sessionUseCases = AppContainer.sessionUseCases

    // ───────────── 采集屏（阶段 2 · 第十屏） ─────────────
    // 界面只发 CaptureAction、只读 captureUiState / 语音流；语音状态机、OCR、文档 / 媒体导入、转写、会话管理都在这里。

    private val _captureUiState = MutableStateFlow(CaptureUiState())

    /** 采集屏业务态快照：忙态、导入进度与转写提示。 */
    val captureUiState: StateFlow<CaptureUiState> = _captureUiState.asStateFlow()

    private val captureEventChannel = Channel<CaptureEvent>(Channel.BUFFERED)

    /** 采集屏一次性事件（toast / 会话引导 / 信息对话框 / 跳转笔记页），由界面单次消费。 */
    val captureEvents: Flow<CaptureEvent> = captureEventChannel.receiveAsFlow()

    init {
        refreshLocalizedOptions()
        viewModelScope.launch {
            app.effectiveLanguage.collect { refreshLocalizedOptions() }
        }
    }

    /** 用户是否手动选过翻译目标语言；未选过时目标语言跟随当前界面语言。 */
    private var translateTargetPinned = false

    /** 上一次用于刷新语言目录的界面语言，用于识别界面语言切换。 */
    private var lastUiLanguage: String? = null

    /** 语言目录与采集后翻译源 / 目标语随界面语言变化刷新；界面语言切换后翻译方向重置为英语 → 当前显示语言。 */
    private fun refreshLocalizedOptions() {
        val options = I18nService.languageOptions()
        val translateOptions = options.map { it.copy(incomplete = false) }
        val validTags = translateOptions.mapTo(HashSet()) { it.tag }
        val uiLang = normalizeLanguage(currentLanguage()).ifEmpty { LANG_EN }
        val uiLanguageChanged = lastUiLanguage != null && lastUiLanguage != uiLang
        lastUiLanguage = uiLang
        if (uiLanguageChanged) translateTargetPinned = false
        _captureUiState.update { state ->
            val source = if (uiLanguageChanged) {
                LANG_EN.takeIf { it in validTags } ?: translateOptions.firstOrNull()?.tag ?: LANG_EN
            } else {
                normalizeLanguage(state.sourceLang)
                    .takeIf { it in validTags }
                    ?: LANG_EN.takeIf { it in validTags }
                    ?: translateOptions.firstOrNull()?.tag
                    ?: LANG_EN
            }
            val target = if (uiLanguageChanged || !translateTargetPinned) {
                uiLang.takeIf { it in validTags }
                    ?: translateOptions.firstOrNull()?.tag
                    ?: LANG_EN
            } else {
                normalizeLanguage(state.targetLang)
                    .takeIf { it in validTags }
                    ?: uiLang.takeIf { it in validTags }
                    ?: translateOptions.firstOrNull()?.tag
                    ?: LANG_EN
            }
            state.copy(
                voiceLanguageOptions = options,
                translateLanguageOptions = translateOptions,
                sourceLang = source,
                targetLang = target
            )
        }
    }

    /** 录音计时刷新任务：录音期间每 200ms 把已录时长写回 [recordElapsedMs]。 */
    private var captureRecordTickJob: Job? = null

    /** 是否已做过一次云转写能力探测（对应原实现 capChecked）。 */
    private var captureCapChecked = false

    /** 采集屏统一入口：把用户意图翻译成用例调用。 */
    fun onAction(action: CaptureAction) {
        when (action) {
            CaptureAction.Enter -> captureEnter()
            CaptureAction.Leave -> captureLeave()
            is CaptureAction.SetVoiceLanguage -> app.setVoiceLanguage(action.language)
            is CaptureAction.StartVoice -> captureStartVoice(action.mode)
            CaptureAction.StopVoice -> captureStopVoice()
            CaptureAction.ToggleVoicePause -> captureToggleVoicePause()
            is CaptureAction.SetTranslateEnabled -> _captureUiState.update { it.copy(translateEnabled = action.enabled) }
            is CaptureAction.SetSourceLang -> _captureUiState.update {
                it.copy(sourceLang = normalizeLanguage(action.lang).ifEmpty { LANG_EN })
            }
            is CaptureAction.SetTargetLang -> {
                translateTargetPinned = true
                _captureUiState.update { it.copy(targetLang = normalizeLanguage(action.lang).ifEmpty { LANG_EN }) }
            }
            is CaptureAction.SetImagePicking -> _captureUiState.update { it.copy(imagePicking = action.picking) }
            is CaptureAction.RecognizeImage -> captureRecognizeImage(action.uri)
            is CaptureAction.PickedImage -> capturePickedImage(action.context, action.uri)
            is CaptureAction.DocumentPicked -> captureDocumentPicked(action.context, action.uri)
            is CaptureAction.MediaPicked -> captureMediaPicked(action.context, action.uri)
            is CaptureAction.MarkDoubt -> captureMarkDoubt(action.text)
            is CaptureAction.SavedHandwriting -> captureSavedHandwriting(action.uri)
            is CaptureAction.SwitchSession -> app.updateActiveId(action.sessionId)
            is CaptureAction.CreateSession -> captureCreateSession(action.title, action.course, action.scene)
            is CaptureAction.EditSession -> captureEditSession(action.title, action.course, action.scene)
            CaptureAction.DeleteCurrentSession -> captureDeleteCurrentSession()
            is CaptureAction.OpenNote -> captureOpenNote(action.noteId)
            is CaptureAction.HideCaptureRecord -> captureHideCaptureRecord(action.noteId)
        }
    }

    private fun captureToast(message: String) {
        captureEventChannel.trySend(CaptureEvent.Toast(message))
    }

    /** 进入界面：若仍在录音则恢复计时刷新（与原 LaunchedEffect 的键一致）。 */
    private fun captureEnter() {
        if (app.voiceActive.value && app.voiceMode.value == "record") captureStartRecordTicker()
    }

    /** 离开界面：停止计时刷新（录音本体由前台服务保活，不受影响）。 */
    private fun captureLeave() {
        captureRecordTickJob?.cancel()
        captureRecordTickJob = null
    }

    private fun captureStartRecordTicker() {
        captureRecordTickJob?.cancel()
        captureRecordTickJob = viewModelScope.launch {
            while (true) {
                app.setRecordElapsedMs(recordSession?.elapsedMs() ?: app.recordElapsedMs.value)
                delay(200)
            }
        }
    }

    /** 当前会话：与界面一致地回落到第一个会话；都没有时返回 null。 */
    private fun captureSession(): StudySession? {
        val list = app.sessions.value
        return list.firstOrNull { it.id == app.activeId.value } ?: list.firstOrNull()
    }

    private fun captureFormatDuration(ms: Long): String {
        val totalSeconds = maxOf(0L, ms) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) "%d:%02d:%02d".format(java.util.Locale.US, hours, minutes, seconds)
        else "%02d:%02d".format(java.util.Locale.US, minutes, seconds)
    }

    /**
     * 把采集到的笔记写入目标会话（空 id 回落到当前会话），成功后按开关自动翻译。
     * 未确认入库的采集内容只留在笔记页，确认入库后才进入资料库。
     */
    private suspend fun captureCommitNote(
        note: NoteItem,
        targetSessionId: String,
        translateEnabled: Boolean,
        sourceLang: String,
        targetLang: String,
        allowTranslate: Boolean = true
    ): Boolean {
        val session: StudySession? = if (targetSessionId.isEmpty()) captureSession()
        else app.sessions.value.firstOrNull { it.id == targetSessionId }
        if (session == null) return false
        val now = System.currentTimeMillis()
        val offset = maxOf(0L, now - session.createdAt)
        val finalized = note.copy(timestamp = offset, createdAt = now)
        val saved = app.commitSessions { list -> list.updateSession(session.id) { it.addNote(finalized) } }
        if (!saved) return false
        app.refreshReviewWidget()
        if (allowTranslate && translateEnabled && finalized.source != NoteSource.TRANSLATION &&
            finalized.text.trim().isNotEmpty() && !finalized.placeholder
        ) {
            viewModelScope.launch { captureTranslate(finalized.text, session.id, sourceLang, targetLang) }
        }
        return true
    }

    /** 采集后自动翻译：成功时再生成一条译文笔记。sourceTag / targetTag 为源与目标语言 BCP-47 tag。 */
    private suspend fun captureTranslate(
        text: String,
        targetSessionId: String,
        sourceTag: String,
        targetTag: String
    ) {
        val cancelKey = "capture-translate-" + System.currentTimeMillis()
        val normalizedSource = normalizeLanguage(sourceTag).ifEmpty { LANG_EN }
        val normalizedTarget = normalizeLanguage(targetTag).ifEmpty { LANG_EN }
        val sourceLabel = translateLanguageLabel(normalizedSource)
        val targetLabel = translateLanguageLabel(normalizedTarget)
        try {
            val config = captureUseCases.loadLlmConfig()
            if (!captureUseCases.isLlmFeatureEnabled(config, captureUseCases.LLM_FEATURE_CAPTURE_TRANSLATE)) {
                captureToast(t(R.string.capture_auto_translate_after_capture_is_off))
                return
            }
            val result = captureUseCases.translate(text, normalizedSource, normalizedTarget, config, cancelKey)
            if (result.ok && result.content.trim().isNotEmpty()) {
                val note = NoteItem(
                    id = mediaUseCases.newId("trans-"),
                    text = result.content.trim(),
                    source = NoteSource.TRANSLATION,
                    sourceRef = t(R.string.capture_cloud_translation) + sourceLabel + " → " + targetLabel,
                    timestamp = 0,
                    confidence = 0.7,
                    originalText = text,
                    verify = VerifyState.DOUBT
                )
                if (captureCommitNote(note, targetSessionId, false, normalizedSource, normalizedTarget, allowTranslate = false)) {
                    captureToast(t(R.string.capture_translation_note_generated))
                }
            } else if (!result.cancelled) {
                captureToast(t(R.string.capture_translation_failed) + result.error)
            }
        } catch (e: Exception) {
            FlowLog.w("CaptureScreen", "swallowed exception", e)
        }
    }

    private fun translateLanguageLabel(tag: String): String {
        val normalized = normalizeLanguage(tag).ifEmpty { LANG_EN }
        val uiLocale = Locale.forLanguageTag(currentLanguage().ifEmpty { LANG_EN })
        return LocaleCatalog.displayName(normalized, uiLocale)
            .ifBlank { LocaleCatalog.nativeName(normalized).ifBlank { normalized } }
    }

    // ── 语音采集：实时转写 / 纯录音 ──────────────────────────────

    private fun captureStartVoice(mode: String) {
        viewModelScope.launch { if (mode == "record") captureStartRecording() else captureStartRealtime() }
    }

    /** 实时语音转写：启动 SpeechSession，中间结果写回 [voiceText]。 */
    private suspend fun captureStartRealtime() {
        if (!app.tryBeginVoiceTransition()) return
        voiceStartingFlag = true
        try {
            val targetSessionId = captureSession()?.id
            if (targetSessionId == null) {
                captureEventChannel.trySend(CaptureEvent.NeedSession)
                captureToast(t(R.string.capture_create_a_session_first))
                return
            }
            val voiceLang = app.effectiveVoiceLanguage()
            // Android 13+ 启动前按语言查询系统识别支持情况：端侧未安装离线包且无在线语言支持时，
            // 复用既有文案给出明确提示并提前返回（不新增额外 UI）；查询失败/低版本回退原有启动与报错链路。
            val availability = SpeechSession.checkLanguageAvailability(voiceLang)
            if (availability.checked && !availability.onDeviceInstalled && !availability.onlineSupported) {
                if (availability.onDeviceSupported || availability.onDevicePending) {
                    captureToast(t(R.string.speech_local_speech_recognition_does_not))
                } else {
                    captureToast(t(R.string.capture_live_transcription_cannot_start_on))
                }
                return
            }
            val speech = SpeechSession()
            val ok = speech.start(
                language = voiceLang,
                onUpdate = { text -> if (voiceSession === speech) app.setVoiceText(text) },
                onError = { message ->
                    if (voiceSession == null || voiceSession === speech) {
                        voiceSession = null
                        app.setVoiceActive(false)
                        app.setVoiceMode("")
                        app.setVoicePaused(false)
                        app.setVoiceText("")
                    }
                    captureToast(message)
                }
            )
            if (!ok) {
                speech.cancel()
                captureToast(t(R.string.capture_live_transcription_cannot_start_on))
                return
            }
            voiceTargetSessionId = targetSessionId
            voiceSession = speech
            app.setVoiceMode("realtime")
            app.setVoiceActive(true)
            app.setVoicePaused(false)
            app.setVoiceText("")
        } catch (e: Exception) {
            captureToast(t(R.string.capture_failed_to_start_live_transcription))
        } finally {
            voiceStartingFlag = false
            app.endVoiceTransition()
        }
    }

    /** 纯录音：启动 VoiceRecordingSession 并开始计时刷新。 */
    private suspend fun captureStartRecording() {
        if (!app.tryBeginVoiceTransition()) return
        voiceStartingFlag = true
        try {
            val targetSessionId = captureSession()?.id
            if (targetSessionId == null) {
                captureEventChannel.trySend(CaptureEvent.NeedSession)
                captureToast(t(R.string.capture_create_a_session_first))
                return
            }
            val session = VoiceRecordingSession()
            if (!session.start()) {
                captureToast(session.errorMessage().ifEmpty { t(R.string.capture_failed_to_start_recording_please_try) })
                return
            }
            voiceTargetSessionId = targetSessionId
            recordSession = session
            app.setRecordElapsedMs(0L)
            app.setVoiceMode("record")
            app.setVoiceActive(true)
            app.setVoicePaused(false)
            app.setVoiceText("")
            captureStartRecordTicker()
        } catch (e: Exception) {
            captureToast(t(R.string.capture_failed_to_start_recording_please_try))
        } finally {
            voiceStartingFlag = false
            app.endVoiceTransition()
        }
    }

    /** 停止语音采集：录音生成录音笔记，实时转写生成文字笔记（并按开关翻译）。 */
    private fun captureStopVoice() {
        viewModelScope.launch { captureStopVoiceInternal() }
    }

    private suspend fun captureStopVoiceInternal() {
        if (!app.tryBeginVoiceTransition()) return
        val mode = app.voiceMode.value
        app.setVoiceStopping(true)
        try {
            if (mode == "record") {
                val session = recordSession
                if (session == null) {
                    app.setVoiceActive(false)
                    app.setVoicePaused(false)
                    app.setVoiceMode("")
                    return
                }
                val targetSessionId = voiceTargetSessionId
                voiceTargetSessionId = ""
                val result = session.stop()
                if (recordSession === session) recordSession = null
                captureRecordTickJob?.cancel()
                captureRecordTickJob = null
                app.setVoiceActive(false)
                app.setVoicePaused(false)
                app.setVoiceMode("")
                app.setRecordElapsedMs(0L)
                if (result == null) {
                    captureToast(t(R.string.capture_recording_is_too_short_or_failed_to))
                    return
                }
                val note = NoteItem(
                    id = mediaUseCases.newId("rec-"),
                    text = "",
                    source = NoteSource.RECORDING,
                    sourceRef = t(R.string.capture_live_recording) + captureFormatDuration(result.durationMs),
                    timestamp = 0,
                    confidence = 0.95,
                    mediaUri = result.filePath,
                    mediaType = MediaType.AUDIO
                )
                // 纯录音不自动翻译；后续在笔记页可播放、暂停，并按需点击「大模型转写」
                val committed = captureCommitNote(
                    note, targetSessionId,
                    _captureUiState.value.translateEnabled, _captureUiState.value.sourceLang, _captureUiState.value.targetLang,
                    allowTranslate = false
                )
                if (committed) {
                    captureToast(t(R.string.capture_recording_saved_and_added_to_notes))
                } else {
                    mediaUseCases.removeSandboxFile(result.filePath)
                    captureToast(t(R.string.capture_target_session_was_deleted_the_recording))
                }
                return
            }
            val speech = voiceSession
            if (speech == null) {
                app.setVoiceActive(false)
                app.setVoicePaused(false)
                app.setVoiceMode("")
                return
            }
            val targetSessionId = voiceTargetSessionId
            voiceTargetSessionId = ""
            val text = speech.stop()
            if (voiceSession === speech) voiceSession = null
            app.setVoiceActive(false)
            app.setVoicePaused(false)
            app.setVoiceMode("")
            if (text.trim().isEmpty()) {
                captureToast(t(R.string.capture_no_speech_recognized))
                app.setVoiceText("")
                return
            }
            val sourceRef = if (speech.usedSystemFallback()) t(R.string.capture_live_transcription_system_recognition)
            else t(R.string.capture_live_transcription_on_device_recognition)
            val note = NoteItem(
                mediaUseCases.newId("asr-"), text.trim(), NoteSource.AUDIO,
                sourceRef, 0, 0.92
            )
            val committed = captureCommitNote(
                note, targetSessionId,
                _captureUiState.value.translateEnabled, _captureUiState.value.sourceLang, _captureUiState.value.targetLang
            )
            app.setVoiceText("")
            if (committed) captureToast(t(R.string.capture_speech_transcribed_and_added_to_notes))
            else captureToast(t(R.string.capture_target_session_was_deleted_speech_result))
        } catch (e: Exception) {
            voiceSession = null
            try {
                recordSession?.cancel()
            } catch (ignored: Exception) {
                FlowLog.w("CaptureScreen", "swallowed exception", ignored)
            }
            recordSession = null
            captureRecordTickJob?.cancel()
            captureRecordTickJob = null
            app.setVoiceActive(false)
            app.setVoicePaused(false)
            app.setVoiceMode("")
            app.setVoiceText("")
            app.setRecordElapsedMs(0L)
            captureToast(t(R.string.capture_failed_to_stop_voice_capture_please))
        } finally {
            app.setVoiceStopping(false)
            app.endVoiceTransition()
        }
    }

    /** 暂停 / 恢复当前语音采集。 */
    private fun captureToggleVoicePause() {
        viewModelScope.launch {
            try {
                if (app.voiceMode.value == "record") {
                    val session = recordSession ?: return@launch
                    if (app.voicePaused.value) {
                        if (session.resume()) {
                            app.setVoicePaused(false)
                            app.setRecordElapsedMs(session.elapsedMs())
                        } else {
                            captureToast(t(R.string.capture_failed_to_resume_recording_please_try))
                        }
                    } else {
                        if (session.pause()) {
                            app.setVoicePaused(true)
                            app.setRecordElapsedMs(session.elapsedMs())
                        } else {
                            captureToast(t(R.string.capture_failed_to_pause_recording_please_try))
                        }
                    }
                } else {
                    val speech = voiceSession ?: return@launch
                    if (app.voicePaused.value) {
                        if (speech.resume()) app.setVoicePaused(false)
                        else captureToast(t(R.string.capture_failed_to_resume_speech_recognition))
                    } else {
                        if (speech.pause()) app.setVoicePaused(true)
                        else captureToast(t(R.string.capture_failed_to_pause_speech_recognition))
                    }
                }
            } catch (e: Exception) {
                captureToast(t(R.string.capture_operation_failed_please_try_again))
            }
        }
    }

    // ── 图片识别 / 相册 / 文档 / 音视频导入 ──────────────────────

    private fun captureRecognizeImage(uri: String) {
        viewModelScope.launch { captureRecognizeIntoNote(uri) }
    }

    private suspend fun captureRecognizeIntoNote(uri: String) {
        val filesDir = getApplication<Application>().filesDir.absolutePath
        if (_captureUiState.value.busy) {
            mediaUseCases.removeSandboxMedia(uri, filesDir)
            captureToast(t(R.string.capture_recognizing_please_wait))
            return
        }
        val targetSessionId = captureSession()?.id
        if (targetSessionId == null) {
            mediaUseCases.removeSandboxMedia(uri, filesDir)
            captureEventChannel.trySend(CaptureEvent.NeedSession)
            return
        }
        _captureUiState.update { it.copy(busy = true, busyText = t(R.string.capture_recognizing_text)) }
        try {
            val ocr = captureUseCases.recognizeImage(uri)
            val recognized = ocr.success && ocr.text.trim().isNotEmpty()
            val text = if (recognized) ocr.text.trim() else t(R.string.capture_no_text_recognized_you_can_add_it)
            // 拍照识别与相册选图统一标注为「图片识别」，不再区分板书/现场拍照等来源。
            val note = NoteItem(
                id = mediaUseCases.newId("ocr-"),
                text = text,
                source = NoteSource.OCR,
                sourceRef = t(R.string.data_image_ocr),
                timestamp = 0,
                confidence = if (recognized) 0.9 else 0.4,
                mediaUri = uri,
                mediaType = MediaType.IMAGE,
                verify = if (recognized) VerifyState.UNCHECKED else VerifyState.DOUBT,
                placeholder = !recognized
            )
            val state = _captureUiState.value
            if (!captureCommitNote(note, targetSessionId, state.translateEnabled, state.sourceLang, state.targetLang)) {
                mediaUseCases.removeSandboxMedia(uri, filesDir)
                return
            }
            captureToast(
                when {
                    recognized -> t(R.string.capture_recognized_and_added_to_notes)
                    ocr.success -> t(R.string.capture_no_text_recognized_added_as_pending)
                    else -> ocr.message
                }
            )
        } catch (e: CancellationException) {
            mediaUseCases.removeSandboxMedia(uri, filesDir)
            throw e
        } catch (e: Exception) {
            mediaUseCases.removeSandboxMedia(uri, filesDir)
            captureToast(t(R.string.capture_image_recognition_failed_please_try))
        } finally {
            _captureUiState.update { it.copy(busy = false, busyText = "") }
        }
    }

    /** 相册选图：拷贝到沙箱后识别。 */
    private fun capturePickedImage(context: Context, uri: String) {
        viewModelScope.launch {
            _captureUiState.update {
                it.copy(imagePicking = true, busy = true, busyText = t(R.string.capture_selecting_image))
            }
            var sandboxPath = ""
            try {
                val name = mediaUseCases.fileNameFromUri(context, uri)
                val rawSuffix = mediaUseCases.fileSuffix(name)
                val suffix = if (rawSuffix.isNotEmpty()) ".$rawSuffix" else ".jpg"
                // 显式传入默认上限（32 MB）：超限在读入前即抛 file_too_large，由 catch 走 toast 提示
                sandboxPath = withContext(Dispatchers.IO) {
                    mediaUseCases.copyUriToSandbox(context, uri, suffix, mediaUseCases.defaultImportMaxBytes)
                }
                val fileUri = "file://" + sandboxPath
                _captureUiState.update { it.copy(imagePicking = false, busy = false, busyText = "") }
                captureRecognizeIntoNote(fileUri)
            } catch (e: CancellationException) {
                if (sandboxPath.isNotEmpty()) mediaUseCases.removeSandboxFile(sandboxPath)
                _captureUiState.update { it.copy(imagePicking = false, busy = false, busyText = "") }
                throw e
            } catch (e: Exception) {
                _captureUiState.update { it.copy(imagePicking = false, busy = false, busyText = "") }
                captureToast(t(R.string.capture_failed_to_save_image_please_retry))
            }
        }
    }

    /** 文档导入：拷贝到沙箱 → 解析正文 → 写入笔记。 */
    private fun captureDocumentPicked(context: Context, uri: String) {
        viewModelScope.launch {
            _captureUiState.update {
                it.copy(importBusy = true, importBusyText = t(R.string.capture_parsing_document))
            }
            var sandboxPath = ""
            try {
                val fileName = mediaUseCases.fileNameFromUri(context, uri)
                val suffix = mediaUseCases.fileSuffix(fileName)
                if (suffix != "pdf" && suffix != "docx" && suffix != "pptx") {
                    captureToast(t(R.string.capture_only_pdf_word_ppt_documents_are))
                    return@launch
                }
                val targetSessionId = captureSession()?.id
                if (targetSessionId == null) {
                    captureEventChannel.trySend(CaptureEvent.NeedSession)
                    return@launch
                }
                sandboxPath = try {
                    // 文档导入上限 32 MB（DEFAULT_IMPORT_MAX_BYTES）；超限在读入前失败，走下方 toast 提示
                    withContext(Dispatchers.IO) {
                        mediaUseCases.copyUriToSandbox(context, uri, ".$suffix", mediaUseCases.defaultImportMaxBytes)
                    }
                } catch (e: Exception) {
                    captureToast(t(R.string.aicapability_failed_to_read_file))
                    return@launch
                }
                val result = withContext(Dispatchers.IO) { captureUseCases.parseDocument(sandboxPath, suffix) }
                if (result.success && result.text.trim().isNotEmpty()) {
                    var text = result.text.trim()
                    if (text.length > 3000) text = text.take(3000) + t(R.string.capture_n_content_truncated_see_the_original)
                    val note = NoteItem(
                        id = mediaUseCases.newId("doc-"),
                        text = text,
                        source = NoteSource.DOCUMENT,
                        sourceRef = t(R.string.capture_imported_document) + fileName + t(R.string.capture_on_device_parsing),
                        timestamp = 0,
                        confidence = 0.85,
                        mediaUri = sandboxPath,
                        mediaType = MediaType.DOCUMENT
                    )
                    val state = _captureUiState.value
                    if (!captureCommitNote(note, targetSessionId, state.translateEnabled, state.sourceLang, state.targetLang)) {
                        mediaUseCases.removeSandboxFile(sandboxPath)
                        return@launch
                    }
                    captureToast(result.message + t(R.string.capture_added_to_notes))
                } else if (suffix == "pdf") {
                    mediaUseCases.removeSandboxFile(sandboxPath)
                    captureEventChannel.trySend(
                        CaptureEvent.InfoDialog(t(R.string.capture_pdf_recognition_failed), result.message)
                    )
                } else {
                    mediaUseCases.removeSandboxFile(sandboxPath)
                    captureToast(result.message)
                }
            } catch (e: CancellationException) {
                if (sandboxPath.isNotEmpty()) mediaUseCases.removeSandboxFile(sandboxPath)
                throw e
            } catch (e: Exception) {
                captureToast(t(R.string.capture_document_parsing_failed_please_try))
            } finally {
                _captureUiState.update { it.copy(importBusy = false, importBusyText = "") }
            }
        }
    }

    /** 音视频导入：拷贝到沙箱 → 读元信息 → 云转写（不可用时保留元信息笔记）。 */
    private fun captureMediaPicked(context: Context, uri: String) {
        viewModelScope.launch {
            _captureUiState.update {
                it.copy(importBusy = true, importBusyText = t(R.string.capture_reading_media_info))
            }
            var sandboxPathForCleanup = ""
            try {
                if (!captureCapChecked) {
                    captureCapChecked = true
                    viewModelScope.launch { captureCheckTranscribeCapability() }
                }
                val fileName = mediaUseCases.fileNameFromUri(context, uri)
                val suffix = mediaUseCases.fileSuffix(fileName)
                val isAudio = suffix == "mp3" || suffix == "m4a" || suffix == "wav" || suffix == "aac" || suffix == "flac"
                val targetSessionId = captureSession()?.id
                if (targetSessionId == null) {
                    captureEventChannel.trySend(CaptureEvent.NeedSession)
                    return@launch
                }
                val sandboxPath = try {
                    // 音视频体积天然更大，显式使用 128 MB 上限（MAX_MEDIA_IMPORT_BYTES）；超限走下方 toast 提示
                    withContext(Dispatchers.IO) {
                        mediaUseCases.copyUriToSandbox(context, uri, ".$suffix", mediaUseCases.maxMediaImportBytes)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    captureToast(t(R.string.aicapability_failed_to_read_file))
                    return@launch
                }
                sandboxPathForCleanup = sandboxPath
                val meta = withContext(Dispatchers.IO) { captureUseCases.extractMediaMetadata(sandboxPath) }
                if (!meta.success) {
                    mediaUseCases.removeSandboxFile(sandboxPath)
                    captureToast(meta.message)
                    return@launch
                }
                val summary = withContext(Dispatchers.IO) { captureUseCases.summarizeMedia(meta, fileName) }
                val note = NoteItem(
                    id = mediaUseCases.newId("media-"),
                    text = summary,
                    source = NoteSource.MEDIA,
                    sourceRef = t(R.string.capture_import_audio_video) + fileName,
                    timestamp = 0,
                    confidence = 0.9,
                    mediaUri = sandboxPath,
                    mediaType = if (isAudio) MediaType.AUDIO else MediaType.VIDEO
                )
                val probeState = _captureUiState.value
                if (!captureCommitNote(note, targetSessionId, probeState.translateEnabled, probeState.sourceLang, probeState.targetLang)) {
                    mediaUseCases.removeSandboxFile(sandboxPath)
                    captureToast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                // Android 无内置离线文件转写：音频/视频内容转写统一走在线大模型 /audio/transcriptions
                val offlineReason = if (isAudio) t(R.string.capture_android_has_no_built_in_offline_file) else ""
                _captureUiState.update {
                    it.copy(importBusyText = t(R.string.capture_checking_cloud_transcription_capability))
                }
                val transKey = "capture-transcribe-" + System.currentTimeMillis()
                val config = captureUseCases.loadLlmConfig()
                if (!captureUseCases.isLlmFeatureEnabled(config, captureUseCases.LLM_FEATURE_AUDIO_TRANSCRIBE)) {
                    var featureReason = t(R.string.capture_turned_off_in_detailed_feature_settings)
                    if (!config.enabled) featureReason = t(R.string.capture_cloud_llm_master_switch_is_off)
                    else if (!captureUseCases.isLlmReady(config)) featureReason = t(R.string.doubtdiscovery_online_llm_is_not_configured_yet)
                    val hint = if (isAudio) {
                        t(R.string.capture_cloud_transcription) + featureReason + t(R.string.capture_using_on_device_offline_transcription) +
                            (if (offlineReason.isNotEmpty()) {
                                val prefix = t(R.string.capture_on_device_offline_transcription)
                                prefix + offlineReason + closingPunctuationFor(prefix)
                            } else "")
                    } else {
                        t(R.string.capture_cloud_video_content_transcription) + featureReason + t(R.string.capture_media_info_only)
                    }
                    captureToast(hint)
                    return@launch
                }
                val cap = captureUseCases.probeAudioSupport(config, transKey)
                if (cap.status == "unconfigured" || cap.status == "unsupported") {
                    captureMarkTranscribeClosed(cap.status)
                    val kindLabel = if (isAudio) t(R.string.capture_audio) else t(R.string.capture_video)
                    val reasonPrefix = if (cap.status == "unconfigured") {
                        t(R.string.capture_cloud_llm_is_not_enabled_or_not_fully)
                    } else {
                        t(R.string.capture_the_connected_llm_service_does_not)
                    }
                    val reason = reasonPrefix + cap.detail + closingPunctuationFor(reasonPrefix + cap.detail) + t(R.string.punct_period)
                    val localHint = if (offlineReason.isNotEmpty()) {
                        val prefix = t(R.string.capture_on_device_offline_transcription_2)
                        prefix + offlineReason + closingPunctuationFor(prefix + offlineReason) + t(R.string.punct_period)
                    } else ""
                    captureEventChannel.trySend(
                        CaptureEvent.InfoDialog(
                            t(R.string.capture_content_transcription_is_not_available_2),
                            localHint + reason + t(R.string.capture_unavailable) + kindLabel + t(R.string.capture_content_transcription_media_info_only)
                        )
                    )
                    return@launch
                }
                if (cap.status == "auth_error") {
                    captureToast(cap.detail + t(R.string.capture_cannot_transcribe_media_info_kept))
                    return@launch
                }
                _captureUiState.update {
                    it.copy(
                        transcribeHint = "",
                        importBusyText = if (isAudio) t(R.string.capture_transcribing_audio_in_the_cloud)
                        else t(R.string.capture_transcribing_video_content_in_the_cloud)
                    )
                }
                val trans = captureUseCases.transcribeAudio(sandboxPath, config, transKey)
                if (trans.ok && trans.content.trim().isNotEmpty()) {
                    val transNote = NoteItem(
                        id = mediaUseCases.newId("media-asr-"),
                        text = trans.content.trim(),
                        source = if (isAudio) NoteSource.AUDIO else NoteSource.MEDIA,
                        sourceRef = (if (isAudio) t(R.string.capture_audio_transcription_cloud_generated)
                        else t(R.string.capture_video_transcription_cloud_generated)) + fileName,
                        timestamp = 0,
                        confidence = 0.7,
                        mediaUri = sandboxPath,
                        mediaType = if (isAudio) MediaType.AUDIO else MediaType.VIDEO,
                        verify = VerifyState.DOUBT
                    )
                    val transState = _captureUiState.value
                    if (captureCommitNote(transNote, targetSessionId, transState.translateEnabled, transState.sourceLang, transState.targetLang)) {
                        captureToast(
                            (if (isAudio) t(R.string.capture_audio) else t(R.string.capture_video)) +
                                t(R.string.capture_content_transcribed_and_added_to_notes)
                        )
                    } else {
                        captureToast(t(R.string.capture_operation_failed_please_try_again))
                    }
                } else if (trans.statusCode == 404 || trans.statusCode == 405 || trans.statusCode == 501) {
                    captureUseCases.markAudioUnsupported(config, trans.error)
                    captureMarkTranscribeClosed("unsupported")
                    captureEventChannel.trySend(
                        CaptureEvent.InfoDialog(
                            t(R.string.capture_content_transcription_is_not_available_2),
                            t(R.string.capture_the_connected_llm_service_does_not) + trans.error + "）。" +
                                t(R.string.capture_content_transcription_is_not_available)
                        )
                    )
                } else if (!trans.cancelled) {
                    captureToast(
                        (if (isAudio) t(R.string.capture_audio) else t(R.string.capture_video)) +
                            t(R.string.capture_transcription_failed) + trans.error + t(R.string.capture_media_info_kept)
                    )
                }
            } catch (e: CancellationException) {
                if (sandboxPathForCleanup.isNotEmpty()) mediaUseCases.removeSandboxFile(sandboxPathForCleanup)
                throw e
            } catch (e: Exception) {
                captureToast(t(R.string.capture_audio_video_import_failed_please_try))
            } finally {
                _captureUiState.update { it.copy(importBusy = false, importBusyText = "") }
            }
        }
    }

    private suspend fun captureCheckTranscribeCapability() {
        try {
            val config = captureUseCases.loadLlmConfig()
            if (!captureUseCases.isLlmFeatureEnabled(config, captureUseCases.LLM_FEATURE_AUDIO_TRANSCRIBE)) {
                var reason = t(R.string.capture_cloud_transcription_is_turned_off_in)
                if (!config.enabled) reason = t(R.string.capture_cloud_llm_master_switch_is_off)
                else if (!captureUseCases.isLlmReady(config)) reason = t(R.string.doubtdiscovery_online_llm_is_not_configured_yet)
                _captureUiState.update {
                    it.copy(
                        transcribeHint = t(R.string.capture_content_transcription) + reason +
                            t(R.string.capture_using_on_device_offline_transcription)
                    )
                }
                return
            }
            val cap = captureUseCases.probeAudioSupport(config)
            if (cap.status == "unconfigured" || cap.status == "unsupported") {
                captureMarkTranscribeClosed(cap.status)
            } else {
                _captureUiState.update { it.copy(transcribeHint = "") }
            }
        } catch (e: Exception) {
            _captureUiState.update { it.copy(transcribeHint = "") }
        }
    }

    private fun captureMarkTranscribeClosed(status: String) {
        val hint = if (status == "unconfigured") t(R.string.capture_content_transcription_cloud_llm_not)
        else t(R.string.capture_content_transcription_current_model)
        _captureUiState.update { it.copy(transcribeHint = hint) }
    }

    // ── 存疑点 / 手写批注 ────────────────────────────────────────

    /** 记录一条存疑点：成功后通知界面清空输入框。 */
    private fun captureMarkDoubt(text: String) {
        viewModelScope.launch {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) {
                captureToast(t(R.string.capture_write_down_what_you_didn_t_understand))
                return@launch
            }
            val targetSessionId = captureSession()?.id
            if (targetSessionId == null) {
                captureEventChannel.trySend(CaptureEvent.NeedSession)
                return@launch
            }
            val note = NoteItem(
                id = mediaUseCases.newId("doubt-"),
                text = trimmed,
                source = NoteSource.MANUAL,
                sourceRef = t(R.string.data_mark_doubt),
                timestamp = 0,
                confidence = 0.5,
                verify = VerifyState.DOUBT
            )
            val state = _captureUiState.value
            if (!captureCommitNote(note, targetSessionId, state.translateEnabled, state.sourceLang, state.targetLang)) {
                captureToast(t(R.string.capture_operation_failed_please_try_again))
                return@launch
            }
            captureEventChannel.trySend(CaptureEvent.DoubtSaved)
            captureToast(t(R.string.capture_marked_doubtful_will_be_highlighted))
        }
    }

    /** 手写批注保存的图片：写入笔记。 */
    private fun captureSavedHandwriting(uri: String) {
        viewModelScope.launch {
            _captureUiState.update { it.copy(handwritingBusy = true) }
            val filesDir = getApplication<Application>().filesDir.absolutePath
            try {
                val targetSessionId = captureSession()?.id
                if (targetSessionId == null) {
                    mediaUseCases.removeSandboxMedia(uri, filesDir)
                    captureEventChannel.trySend(CaptureEvent.NeedSession)
                    return@launch
                }
                val noteId = mediaUseCases.newId("hw-")
                val createdText = formatDateTime(System.currentTimeMillis())
                val note = NoteItem(
                    id = noteId,
                    text = t(R.string.capture_handwritten_note) + createdText,
                    source = NoteSource.HANDWRITING,
                    sourceRef = t(R.string.capture_handwritten_notes),
                    timestamp = 0,
                    confidence = 0.95,
                    mediaUri = uri,
                    mediaType = MediaType.IMAGE
                )
                val state = _captureUiState.value
                if (!captureCommitNote(note, targetSessionId, state.translateEnabled, state.sourceLang, state.targetLang)) {
                    mediaUseCases.removeSandboxMedia(uri, filesDir)
                    captureToast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                captureToast(t(R.string.capture_handwritten_note_added_to_notes_it))
            } catch (e: CancellationException) {
                mediaUseCases.removeSandboxMedia(uri, filesDir)
                throw e
            } finally {
                _captureUiState.update { it.copy(handwritingBusy = false) }
            }
        }
    }

    // ── 会话管理 / 跳转 ──────────────────────────────────────────

    private fun captureCreateSession(title: String, course: String, scene: String) {
        if (_captureUiState.value.sessionBusy) return
        val trimmed = title.trim()
        if (trimmed.isEmpty()) {
            captureToast(t(R.string.capture_please_enter_a_session_name))
            return
        }
        _captureUiState.update { it.copy(sessionBusy = true) }
        viewModelScope.launch {
            try {
                val created = sessionUseCases.create(
                    title = trimmed,
                    course = course,
                    scene = scene,
                    device = app.localDeviceName()
                )
                if (created == null) {
                    captureToast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                app.updateActiveId(created.id)
                captureEventChannel.trySend(CaptureEvent.SessionSheetDone)
            } finally {
                _captureUiState.update { it.copy(sessionBusy = false) }
            }
        }
    }

    private fun captureEditSession(title: String, course: String, scene: String) {
        if (_captureUiState.value.sessionBusy) return
        val trimmed = title.trim()
        if (trimmed.isEmpty()) {
            captureToast(t(R.string.capture_session_name_cannot_be_empty))
            return
        }
        _captureUiState.update { it.copy(sessionBusy = true) }
        val editingId = app.activeId.value
        viewModelScope.launch {
            try {
                val saved = sessionUseCases.update(editingId, trimmed, course, scene)
                if (!saved) {
                    captureToast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                captureEventChannel.trySend(CaptureEvent.SessionSheetDone)
            } finally {
                _captureUiState.update { it.copy(sessionBusy = false) }
            }
        }
    }

    private fun captureDeleteCurrentSession() {
        if (_captureUiState.value.sessionBusy) return
        val target = app.sessions.value.firstOrNull { it.id == app.activeId.value } ?: return
        _captureUiState.update { it.copy(sessionBusy = true) }
        viewModelScope.launch {
            try {
                val result = sessionUseCases.delete(target)
                if (!result.ok) {
                    captureToast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                app.updateActiveId(result.sessions.firstOrNull()?.id ?: "")
                if (app.voiceActive.value && voiceTargetSessionId == target.id) {
                    voiceSession?.let { viewModelScope.launch { it.cancel() } }
                    try {
                        recordSession?.cancel()
                    } catch (e: Exception) {
                        FlowLog.w("CaptureScreen", "swallowed exception", e)
                    }
                    voiceSession = null
                    recordSession = null
                    captureRecordTickJob?.cancel()
                    captureRecordTickJob = null
                    app.setVoiceActive(false)
                    app.setVoicePaused(false)
                    app.setVoiceMode("")
                    app.setVoiceText("")
                    app.setRecordElapsedMs(0L)
                    voiceTargetSessionId = ""
                    try {
                        captureUseCases.stopVoiceCaptureService(getApplication<Application>().applicationContext)
                    } catch (e: Exception) {
                        FlowLog.w("CaptureScreen", "swallowed exception", e)
                    }
                }
                // 资料库读取失败返回 null：此时无法确认媒体是否仍被引用，宁可留下文件也不能误删
                val materials = captureUseCases.allMaterialsOrNull()
                val filesDir = getApplication<Application>().filesDir.absolutePath
                for (uri in result.mediaUris) {
                    var stillUsed = app.sessions.value.any { s -> s.notes.any { it.mediaUri == uri } }
                    if (!stillUsed && materials != null) stillUsed = materials.any { it.mediaUri == uri }
                    if (!stillUsed && materials != null) {
                        mediaUseCases.removeSandboxMedia(uri, filesDir)
                    }
                }
                app.refreshReviewWidget()
                captureEventChannel.trySend(CaptureEvent.SessionSheetDone)
                captureToast(t(R.string.capture_session_deleted))
            } finally {
                _captureUiState.update { it.copy(sessionBusy = false) }
            }
        }
    }

    /** 点击最近采集：切换会话、记录待定位笔记 id，并通知界面跳转笔记页。 */
    private fun captureOpenNote(noteId: String) {
        val s = captureSession() ?: return
        if (app.activeId.value != s.id) app.updateActiveId(s.id)
        app.requestOpenNote(noteId)
        captureEventChannel.trySend(CaptureEvent.OpenNotes)
    }

    private fun captureHideCaptureRecord(noteId: String) {
        app.hideCaptureRecord(noteId)
        captureToast(t(R.string.capture_removed_from_recent_capture_the_note))
    }

    // ── 由界面读取的全局语音 / 会话状态委托 ──
    val sessions: StateFlow<List<StudySession>> get() = app.sessions
    val activeId: StateFlow<String> get() = app.activeId
    val captureHiddenIds: StateFlow<Set<String>> get() = app.captureHiddenIds
    val voiceActive: StateFlow<Boolean> get() = app.voiceActive
    val voicePaused: StateFlow<Boolean> get() = app.voicePaused
    val voiceText: StateFlow<String> get() = app.voiceText
    val voiceLanguage: StateFlow<String> get() = app.voiceLanguage
    val voiceMode: StateFlow<String> get() = app.voiceMode
    val recordElapsedMs: StateFlow<Long> get() = app.recordElapsedMs
    val voiceStarting: Boolean get() = app.voiceStartingValue
    val voiceStopping: Boolean get() = app.voiceStoppingValue

    // 语音会话句柄与启停标记由 AppState 私有持有，这里以属性代理转接，显式暴露读写入口。
    private var voiceSession: SpeechSession?
        get() = app.voiceSessionValue
        set(value) { app.setVoiceSession(value) }
    private var recordSession: VoiceRecordingSession?
        get() = app.recordSessionValue
        set(value) { app.setRecordSession(value) }
    private var voiceTargetSessionId: String
        get() = app.voiceTargetSessionIdValue
        set(v) { app.setVoiceTargetSessionId(v) }
    private var voiceStartingFlag: Boolean
        get() = app.voiceStartingValue
        set(v) { app.setVoiceStarting(v) }
}
