@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)

package com.flownote.learning.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.flownote.learning.FlowNoteApp
import com.flownote.learning.R
import com.flownote.learning.model.AICapabilityService
import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.DeviceService
import com.flownote.learning.model.DocumentParseService
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.MediaImportService
import com.flownote.learning.model.MediaType
import com.flownote.learning.model.MaterialLang
import com.flownote.learning.model.MaterialOrigin
import com.flownote.learning.model.MaterialStore
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.ProfileSnapshotStore
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.SceneUtil
import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.SpeechSession
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.VoiceRecordingSession
import com.flownote.learning.model.formatDateOnly
import com.flownote.learning.model.formatDateTime
import com.flownote.learning.model.formatElapsedMinutes
import com.flownote.learning.model.formatTimeOfDay
import com.flownote.learning.model.t
import com.flownote.learning.model.ConfirmedNoteStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun isOcrPlaceholder(text: String): Boolean = text.trim().startsWith(t(R.string.capture_no_text_recognized))

private fun detectMaterialLang(text: String): String {
    var cjk = 0
    var latin = 0
    val n = Math.min(text.length, 600)
    for (i in 0 until n) {
        val ch = text[i]
        if (ch.code in 0x4E00..0x9FFF) cjk++
        else if (ch in 'A'..'Z' || ch in 'a'..'z') latin++
    }
    return if (latin > 20 && cjk < latin * 0.3) MaterialLang.EN else MaterialLang.ZH
}

private fun materialOriginFor(note: NoteItem): String = when (note.source) {
    NoteSource.OCR -> MaterialOrigin.OCR
    NoteSource.AUDIO, NoteSource.RECORDING -> MaterialOrigin.ASR
    NoteSource.DOCUMENT, NoteSource.MEDIA -> MaterialOrigin.IMPORT
    else -> MaterialOrigin.PASTE
}

private fun currentCaptureSession(vm: FlowNoteViewModel): StudySession? =
    vm.sessions.value.firstOrNull { it.id == vm.activeId.value } ?: vm.sessions.value.firstOrNull()

private suspend fun commitCaptureNote(
    vm: FlowNoteViewModel,
    note: NoteItem,
    targetSessionId: String,
    translateEnabled: Boolean,
    targetLang: String,
    toast: (String) -> Unit,
    allowTranslate: Boolean = true
): Boolean {
    val session: StudySession? = if (targetSessionId.isEmpty()) currentCaptureSession(vm)
    else vm.sessions.value.firstOrNull { it.id == targetSessionId }
    if (session == null) return false
    val now = System.currentTimeMillis()
    val offset = Math.max(0L, now - session.createdAt)
    note.timestamp = offset
    note.createdAt = now
    session.notes.add(note)
    val saved = SessionStore.save(vm.sessions.value)
    if (!saved) {
        session.notes.remove(note)
        vm.touchSessions()
        return false
    }
    vm.touchSessions()
    vm.refreshReviewWidget()
    // 未确认入库的采集内容只留在笔记页，确认入库后才进入资料库
    if (allowTranslate && translateEnabled && note.source != NoteSource.TRANSLATION &&
        note.text.trim().isNotEmpty() && !isOcrPlaceholder(note.text)
    ) {
        val langLabel = if (targetLang == "en") t(R.string.capture_zh_en) else t(R.string.capture_en_zh)
        vm.viewModelScope.launch { translateCaptureText(vm, note.text, session.id, langLabel, toast) }
    }
    return true
}

private suspend fun translateCaptureText(
    vm: FlowNoteViewModel, text: String, targetSessionId: String, langLabel: String, toast: (String) -> Unit
) {
    val cancelKey = "capture-translate-" + System.currentTimeMillis()
    try {
        val config = LLMConfigService.load()
        if (!LLMConfigService.isFeatureEnabled(config, "captureTranslate")) {
            toast(t(R.string.capture_auto_translate_after_capture_is_off_mast))
            return
        }
        val target = if (langLabel == t(R.string.capture_zh_en)) t(R.string.apppanels_english) else t(R.string.material_chinese)
        val result = CloudLLMService.translate(text, target, config, cancelKey)
        if (result.ok && result.content.trim().isNotEmpty()) {
            val note = NoteItem(
                DeviceService.newId("trans-"), result.content.trim(), NoteSource.TRANSLATION,
                t(R.string.capture_cloud_translation) + langLabel, 0, 0.7
            )
            note.originalText = text
            note.verify = VerifyState.DOUBT
            if (commitCaptureNote(vm, note, targetSessionId, false, "en", toast, allowTranslate = false)) {
                toast(t(R.string.capture_translation_note_generated))
            }
        } else if (!result.cancelled) {
            toast(t(R.string.capture_translation_failed) + result.error)
        }
    } catch (e: Exception) {
    }
}

/**
 * 采集页快捷采集 FAB 桥：采集页把内部动作注册进来，由 MainScreen 的 Scaffold
 * floatingActionButton 槽位承载菜单渲染，从而自动避让底部导航栏与 Snackbar。
 */
class CaptureFabBridge {
    internal var onCamera: () -> Unit = {}
    internal var onGallery: () -> Unit = {}
    internal var onRealtime: () -> Unit = {}
    internal var onRecord: () -> Unit = {}
    internal var onHandwriting: () -> Unit = {}

    var voiceActive by mutableStateOf(false)
        internal set

    var realtimeActive by mutableStateOf(false)
        internal set

    var recordingActive by mutableStateOf(false)
        internal set

    var registered by mutableStateOf(false)
        internal set

    internal fun clear() {
        registered = false
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CaptureScreen(onGoNotes: () -> Unit, fabBridge: CaptureFabBridge) {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val scope = rememberCoroutineScope()

    val vm: FlowNoteViewModel = viewModel()
    val sessions by vm.sessions.collectAsState()
    val activeId by vm.activeId.collectAsState()
    val voiceLanguage by vm.voiceLanguage.collectAsState()
    val captureHiddenIds by vm.captureHiddenIds.collectAsState()

    val session = sessions.firstOrNull { it.id == activeId } ?: sessions.firstOrNull()

    var busy by remember { mutableStateOf(false) }
    var busyText by remember { mutableStateOf("") }
    var doubtText by remember { mutableStateOf("") }
    var sessionMenuOpen by remember { mutableStateOf(false) }
    var showSessionSheet by remember { mutableStateOf(false) }
    var sessionSheetEdit by remember { mutableStateOf(false) }
    var newSessionTitle by remember { mutableStateOf("") }
    var newSessionCourse by remember { mutableStateOf("") }
    var newSessionScene by remember { mutableStateOf(StudyScene.IN_CLASS) }
    var editSessionTitle by remember { mutableStateOf("") }
    var editSessionCourse by remember { mutableStateOf("") }
    var editSessionScene by remember { mutableStateOf(StudyScene.IN_CLASS) }
    var sessionBusy by remember { mutableStateOf(false) }
    var deleteSessionConfirm by remember { mutableStateOf(false) }
    var captureDeleteTarget by remember { mutableStateOf<NoteItem?>(null) }
    var showHandwriting by remember { mutableStateOf(false) }
    var handwritingBusy by remember { mutableStateOf(false) }
    var pendingVoiceMode by remember { mutableStateOf("") }
    var showCropPanel by remember { mutableStateOf(false) }
    var pendingCapturePath by remember { mutableStateOf("") }
    var cropDialogPath by remember { mutableStateOf("") }
    var quickAddOpen by remember { mutableStateOf(false) }
    var translateEnabled by remember { mutableStateOf(false) }
    var targetLang by remember { mutableStateOf("en") }
    var importBusy by remember { mutableStateOf(false) }
    var importBusyText by remember { mutableStateOf("") }
    var transcribeHint by remember { mutableStateOf("") }
    var infoDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var capChecked by remember { mutableStateOf(false) }
    var imagePicking by remember { mutableStateOf(false) }
    var needSessionDialog by remember { mutableStateOf(false) }

    // 采集方式状态：两个语音入口互斥；拍照、相册选图、手写批注三者互斥；语音与另外三者互不阻塞（语音由前台服务保活）。
    val voiceActive by vm.voiceActive.collectAsState()
    val voiceMode by vm.voiceMode.collectAsState()
    val voicePaused by vm.voicePaused.collectAsState()
    val realtimeActive = voiceActive && voiceMode == "realtime"
    val recordingActive = voiceActive && voiceMode == "record"
    val imageFlowActive = busy || imagePicking || pendingCapturePath.isNotEmpty() || showCropPanel
    val handwritingActive = showHandwriting || handwritingBusy
    val photoGalleryBusy = imageFlowActive || handwritingActive

    LaunchedEffect(voiceActive, voiceMode, voicePaused) {
        if (voiceActive && voiceMode == "record") {
            while (true) {
                vm.setRecordElapsedMs(vm.recordSession?.elapsedMs() ?: vm.recordElapsedMs.value)
                delay(200)
            }
        }
    }

    // 没有任何学习会话时，不自动创建占位会话：拦截采集并引导手动新建。
    fun hasSessionOrPrompt(): Boolean {
        if (session == null) {
            needSessionDialog = true
            return false
        }
        return true
    }

    fun openHandwritingBoard() {
        if (!hasSessionOrPrompt()) return
        if (busy || imagePicking || showCropPanel || pendingCapturePath.isNotEmpty() || handwritingBusy || showHandwriting) {
            if (!showHandwriting) toast(t(R.string.capture_finish_the_current_photo_gallery_recogni))
            return
        }
        showHandwriting = true
    }

    fun cleanupPendingCapture() {
        val path = pendingCapturePath
        if (path.isNotEmpty()) {
            try {
                File(path).delete()
            } catch (e: Exception) {
            }
        }
        pendingCapturePath = ""
    }

    // 直接调起系统相机（ACTION_IMAGE_CAPTURE + FileProvider 输出 URI），不再内置相机预览界面
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val path = pendingCapturePath
            val file = if (path.isNotEmpty()) File(path) else null
            if (file != null && file.exists() && file.length() > 0L) {
                cropDialogPath = pendingCapturePath
                showCropPanel = true
            } else {
                cleanupPendingCapture()
                toast(t(R.string.capture_photo_capture_failed_please_try_again))
            }
        } else {
            cleanupPendingCapture()
        }
    }

    fun launchSystemCamera() {
        if (!hasSessionOrPrompt()) return
        if (busy || imagePicking || showHandwriting || handwritingBusy || showCropPanel || pendingCapturePath.isNotEmpty()) {
            if (!showCropPanel) toast(t(R.string.capture_finish_the_current_photo_gallery_recogni_2))
            return
        }
        try {
            val cameraDir = File(context.cacheDir, "camera").apply { mkdirs() }
            val file = File(cameraDir, "camera_" + System.currentTimeMillis() + ".jpg")
            if (file.exists()) file.delete()
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, uri)
                clipData = ClipData.newRawUri("", uri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            pendingCapturePath = file.absolutePath
            cameraLauncher.launch(intent)
        } catch (e: Exception) {
            cleanupPendingCapture()
            toast(t(R.string.capture_unable_to_launch_the_system_camera) + (e.message ?: ""))
        }
    }

    fun markTranscribeClosed(status: String) {
        transcribeHint = if (status == "unconfigured") t(R.string.capture_content_transcription_cloud_llm_not_conf)
        else t(R.string.capture_content_transcription_current_model_does)
    }

    suspend fun checkTranscribeCapability() {
        try {
            val config = LLMConfigService.load()
            if (!LLMConfigService.isFeatureEnabled(config, "audioTranscribe")) {
                var reason = t(R.string.capture_cloud_transcription_is_turned_off_in_det)
                if (!config.enabled) reason = t(R.string.capture_cloud_llm_master_switch_is_off)
                else if (!LLMConfigService.ready(config)) reason = t(R.string.doubtdiscovery_online_llm_is_not_configured_yet)
                transcribeHint = t(R.string.capture_content_transcription) + reason + t(R.string.capture_using_on_device_offline_transcription_on)
                return
            }
            val cap = CloudLLMService.probeAudioSupport(config)
            if (cap.status == "unconfigured" || cap.status == "unsupported") {
                markTranscribeClosed(cap.status)
            } else {
                transcribeHint = ""
            }
        } catch (e: Exception) {
            transcribeHint = ""
        }
    }

    suspend fun recognizeIntoNote(uri: String) {
        if (busy) {
            DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
            toast(t(R.string.capture_recognizing_please_wait))
            return
        }
        val targetSessionId = currentCaptureSession(vm)?.id
        if (targetSessionId == null) {
            DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
            needSessionDialog = true
            return
        }
        busy = true
        busyText = t(R.string.capture_recognizing_text)
        try {
            val ocr = AICapabilityService.recognizeImage(uri)
            val recognized = ocr.success && ocr.text.trim().isNotEmpty()
            val text = if (recognized) ocr.text.trim() else t(R.string.capture_no_text_recognized_you_can_add_it_manual)
            // 拍照识别与相册选图统一标注为「图片识别」，不再区分板书/现场拍照等来源。
            val note = NoteItem(
                DeviceService.newId("ocr-"), text, NoteSource.OCR, t(R.string.data_image_ocr),
                0, if (recognized) 0.9 else 0.4
            )
            note.mediaUri = uri
            note.mediaType = MediaType.IMAGE
            if (!recognized) note.verify = VerifyState.DOUBT
            if (!commitCaptureNote(vm, note, targetSessionId, translateEnabled, targetLang, toast)) {
                DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
                return
            }
            toast(
                when {
                    recognized -> t(R.string.capture_recognized_and_added_to_notes)
                    ocr.success -> t(R.string.capture_no_text_recognized_added_as_pending)
                    else -> ocr.message
                }
            )
        } catch (e: CancellationException) {
            DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
            throw e
        } catch (e: Exception) {
            DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
            toast(t(R.string.capture_image_recognition_failed_please_try_agai))
        } finally {
            busy = false
            busyText = ""
        }
    }

    suspend fun startRealtime() {
        if (vm.voiceStarting || vm.voiceStopping) return
        vm.voiceStarting = true
        try {
            val targetSessionId = currentCaptureSession(vm)?.id
            if (targetSessionId == null) {
                needSessionDialog = true
                toast(t(R.string.capture_create_a_session_first))
                return
            }
            val speech = SpeechSession()
            val ok = speech.start(
                language = vm.voiceLanguage.value,
                onUpdate = { text -> if (vm.voiceSession === speech) vm.setVoiceText(text) },
                onError = { message ->
                    if (vm.voiceSession == null || vm.voiceSession === speech) {
                        vm.voiceSession = null
                        vm.setVoiceActive(false)
                        vm.setVoiceMode("")
                        vm.setVoicePaused(false)
                        vm.setVoiceText("")
                    }
                    toast(message)
                }
            )
            if (!ok) {
                speech.cancel()
                toast(t(R.string.capture_live_transcription_cannot_start_on_this))
                return
            }
            vm.voiceTargetSessionId = targetSessionId
            vm.voiceSession = speech
            vm.setVoiceMode("realtime")
            vm.setVoiceActive(true)
            vm.setVoicePaused(false)
            vm.setVoiceText("")
        } catch (e: Exception) {
            toast(t(R.string.capture_failed_to_start_live_transcription_pleas))
        } finally {
            vm.voiceStarting = false
        }
    }

    suspend fun startRecording() {
        if (vm.voiceStarting || vm.voiceStopping) return
        vm.voiceStarting = true
        try {
            val targetSessionId = currentCaptureSession(vm)?.id
            if (targetSessionId == null) {
                needSessionDialog = true
                toast(t(R.string.capture_create_a_session_first))
                return
            }
            val session = VoiceRecordingSession()
            if (!session.start()) {
                toast(session.errorMessage().ifEmpty { t(R.string.capture_failed_to_start_recording_please_try_aga) })
                return
            }
            vm.voiceTargetSessionId = targetSessionId
            vm.recordSession = session
            vm.setRecordElapsedMs(0L)
            vm.setVoiceMode("record")
            vm.setVoiceActive(true)
            vm.setVoicePaused(false)
            vm.setVoiceText("")
        } catch (e: Exception) {
            toast(t(R.string.capture_failed_to_start_recording_please_try_aga))
        } finally {
            vm.voiceStarting = false
        }
    }

    suspend fun stopVoice() {
        if (vm.voiceStopping) return
        val mode = vm.voiceMode.value
        vm.voiceStopping = true
        try {
            if (mode == "record") {
                val session = vm.recordSession
                if (session == null) {
                    vm.setVoiceActive(false)
                    vm.setVoicePaused(false)
                    vm.setVoiceMode("")
                    return
                }
                val targetSessionId = vm.voiceTargetSessionId
                vm.voiceTargetSessionId = ""
                val result = session.stop()
                if (vm.recordSession === session) vm.recordSession = null
                vm.setVoiceActive(false)
                vm.setVoicePaused(false)
                vm.setVoiceMode("")
                vm.setRecordElapsedMs(0L)
                if (result == null) {
                    toast(t(R.string.capture_recording_is_too_short_or_failed_to_save))
                    return
                }
                val note = NoteItem(
                    DeviceService.newId("rec-"), "", NoteSource.RECORDING,
                    t(R.string.capture_live_recording) + formatRecordDuration(result.durationMs), 0, 0.95
                )
                note.mediaUri = result.filePath
                note.mediaType = MediaType.AUDIO
                // 纯录音不自动翻译；后续在笔记页可播放、暂停，并按需点击「大模型转写」
                val committed = commitCaptureNote(vm, note, targetSessionId, false, targetLang, toast, allowTranslate = false)
                if (committed) {
                    toast(t(R.string.capture_recording_saved_and_added_to_notes_play))
                } else {
                    DeviceService.removeSandboxFile(result.filePath)
                    toast(t(R.string.capture_target_session_was_deleted_the_recording))
                }
                return
            }
            val speech = vm.voiceSession
            if (speech == null) {
                vm.setVoiceActive(false)
                vm.setVoicePaused(false)
                vm.setVoiceMode("")
                return
            }
            val targetSessionId = vm.voiceTargetSessionId
            vm.voiceTargetSessionId = ""
            val text = speech.stop()
            if (vm.voiceSession === speech) vm.voiceSession = null
            vm.setVoiceActive(false)
            vm.setVoicePaused(false)
            vm.setVoiceMode("")
            if (text.trim().isEmpty()) {
                toast(t(R.string.capture_no_speech_recognized))
                vm.setVoiceText("")
                return
            }
            val sourceRef = if (speech.usedSystemFallback()) t(R.string.capture_live_transcription_system_recognition)
            else t(R.string.capture_live_transcription_on_device_recognition)
            val note = NoteItem(
                DeviceService.newId("asr-"), text.trim(), NoteSource.AUDIO,
                sourceRef, 0, 0.92
            )
            val committed = commitCaptureNote(vm, note, targetSessionId, translateEnabled, targetLang, toast)
            vm.setVoiceText("")
            if (committed) toast(t(R.string.capture_speech_transcribed_and_added_to_notes))
            else toast(t(R.string.capture_target_session_was_deleted_speech_result))
        } catch (e: Exception) {
            vm.voiceSession = null
            try {
                vm.recordSession?.cancel()
            } catch (ignored: Exception) {
            }
            vm.recordSession = null
            vm.setVoiceActive(false)
            vm.setVoicePaused(false)
            vm.setVoiceMode("")
            vm.setVoiceText("")
            vm.setRecordElapsedMs(0L)
            toast(t(R.string.capture_failed_to_stop_voice_capture_please_try))
        } finally {
            vm.voiceStopping = false
        }
    }

    fun toggleVoicePause() {
        vm.viewModelScope.launch {
            try {
                if (vm.voiceMode.value == "record") {
                    val session = vm.recordSession ?: return@launch
                    if (vm.voicePaused.value) {
                        if (session.resume()) {
                            vm.setVoicePaused(false)
                            vm.setRecordElapsedMs(session.elapsedMs())
                        } else {
                            toast(t(R.string.capture_failed_to_resume_recording_please_try_ag))
                        }
                    } else {
                        if (session.pause()) {
                            vm.setVoicePaused(true)
                            vm.setRecordElapsedMs(session.elapsedMs())
                        } else {
                            toast(t(R.string.capture_failed_to_pause_recording_please_try_aga))
                        }
                    }
                } else {
                    val speech = vm.voiceSession ?: return@launch
                    if (vm.voicePaused.value) {
                        if (speech.resume()) vm.setVoicePaused(false)
                        else toast(t(R.string.capture_failed_to_resume_speech_recognition_plea))
                    } else {
                        if (speech.pause()) vm.setVoicePaused(true)
                        else toast(t(R.string.capture_failed_to_pause_speech_recognition_pleas))
                    }
                }
            } catch (e: Exception) {
                toast(t(R.string.capture_operation_failed_please_try_again))
            }
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val mode = pendingVoiceMode
        pendingVoiceMode = ""
        if (!granted) toast(t(R.string.capture_notification_permission_not_granted_the))
        if (mode.isNotEmpty()) {
            vm.viewModelScope.launch { if (mode == "record") startRecording() else startRealtime() }
        }
    }

    fun continueVoiceStartWithNotification(mode: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingVoiceMode = mode
            try {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (e: Exception) {
                vm.viewModelScope.launch { if (mode == "record") startRecording() else startRealtime() }
            }
        } else {
            vm.viewModelScope.launch { if (mode == "record") startRecording() else startRealtime() }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val mode = pendingVoiceMode
        pendingVoiceMode = ""
        if (!granted) {
            toast(t(R.string.voicerecording_microphone_permission_not_granted))
        } else if (mode.isNotEmpty()) {
            continueVoiceStartWithNotification(mode)
        }
    }

    fun requestVoiceStart(mode: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingVoiceMode = mode
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            continueVoiceStartWithNotification(mode)
        }
    }

    fun toggleRealtime() {
        if (!hasSessionOrPrompt()) return
        if (vm.voiceStarting || vm.voiceStopping) return
        if (vm.voiceActive.value) {
            if (vm.voiceMode.value == "realtime") {
                vm.viewModelScope.launch { stopVoice() }
            } else {
                toast(t(R.string.capture_finish_recording_before_starting_live_tr))
            }
            return
        }
        if (vm.voiceMode.value.isNotEmpty()) return
        requestVoiceStart("realtime")
    }

    fun toggleRecording() {
        if (!hasSessionOrPrompt()) return
        if (vm.voiceStarting || vm.voiceStopping) return
        if (vm.voiceActive.value) {
            if (vm.voiceMode.value == "record") {
                vm.viewModelScope.launch { stopVoice() }
            } else {
                toast(t(R.string.capture_finish_live_transcription_before_startin))
            }
            return
        }
        if (vm.voiceMode.value.isNotEmpty()) return
        requestVoiceStart("record")
    }

    fun handlePickedImage(uri: Uri) {
        if (!hasSessionOrPrompt()) {
            imagePicking = false
            return
        }
        if (busy || showHandwriting || handwritingBusy || showCropPanel || pendingCapturePath.isNotEmpty()) {
            imagePicking = false
            toast(t(R.string.capture_finish_the_current_photo_gallery_recogni_2))
            return
        }
        imagePicking = true
        busy = true
        busyText = t(R.string.capture_selecting_image)
        scope.launch {
            var sandboxPath = ""
            try {
                val name = DeviceService.fileNameFromUri(context, uri.toString())
                val rawSuffix = DeviceService.fileSuffix(name)
                val suffix = if (rawSuffix.isNotEmpty()) ".$rawSuffix" else ".jpg"
                sandboxPath = withContext(Dispatchers.IO) { DeviceService.copyUriToSandbox(context, uri.toString(), suffix) }
                val fileUri = "file://" + sandboxPath
                imagePicking = false
                busy = false
                busyText = ""
                scope.launch { recognizeIntoNote(fileUri) }
            } catch (e: CancellationException) {
                if (sandboxPath.isNotEmpty()) DeviceService.removeSandboxFile(sandboxPath)
                imagePicking = false
                busy = false
                busyText = ""
                throw e
            } catch (e: Exception) {
                imagePicking = false
                busy = false
                busyText = ""
                toast(t(R.string.capture_failed_to_save_image_please_retry))
            }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) handlePickedImage(uri) else imagePicking = false
    }

    fun launchGalleryPicker() {
        if (!hasSessionOrPrompt()) return
        if (busy || imagePicking || showHandwriting || handwritingBusy || showCropPanel || pendingCapturePath.isNotEmpty()) {
            toast(t(R.string.capture_finish_the_current_photo_gallery_recogni_2))
            return
        }
        imagePicking = true
        try {
            galleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (e: Exception) {
            imagePicking = false
            toast(t(R.string.capture_unable_to_launch_gallery_picker) + (e.message ?: ""))
        }
    }

    fun handleDocPicked(uri: Uri) {
        if (!hasSessionOrPrompt()) return
        scope.launch {
            importBusy = true
            importBusyText = t(R.string.capture_parsing_document)
            var sandboxPath = ""
            try {
                val fileName = DeviceService.fileNameFromUri(context, uri.toString())
                val suffix = DeviceService.fileSuffix(fileName)
                if (suffix != "pdf" && suffix != "docx" && suffix != "pptx") {
                    toast(t(R.string.capture_only_pdf_word_ppt_documents_are_supporte))
                    return@launch
                }
                val targetSessionId = currentCaptureSession(vm)?.id
                if (targetSessionId == null) {
                    needSessionDialog = true
                    return@launch
                }
                sandboxPath = try {
                    withContext(Dispatchers.IO) { DeviceService.copyUriToSandbox(context, uri.toString(), ".$suffix") }
                } catch (e: Exception) {
                    toast(t(R.string.aicapability_failed_to_read_file))
                    return@launch
                }
                val result = withContext(Dispatchers.IO) { DocumentParseService.parse(sandboxPath, suffix) }
                if (result.success && result.text.trim().isNotEmpty()) {
                    var text = result.text.trim()
                    if (text.length > 3000) text = text.take(3000) + t(R.string.capture_content_truncated_see_the_original_file)
                    val note = NoteItem(
                        DeviceService.newId("doc-"), text, NoteSource.DOCUMENT,
                        t(R.string.capture_imported_document) + fileName + t(R.string.capture_on_device_parsing), 0, 0.85
                    )
                    note.mediaUri = sandboxPath
                    note.mediaType = MediaType.DOCUMENT
                    if (!commitCaptureNote(vm, note, targetSessionId, translateEnabled, targetLang, toast)) {
                        DeviceService.removeSandboxFile(sandboxPath)
                        return@launch
                    }
                    toast(result.message + t(R.string.capture_added_to_notes))
                } else if (suffix == "pdf") {
                    DeviceService.removeSandboxFile(sandboxPath)
                    infoDialog = Pair(t(R.string.capture_pdf_recognition_failed), result.message)
                } else {
                    DeviceService.removeSandboxFile(sandboxPath)
                    toast(result.message)
                }
            } catch (e: CancellationException) {
                if (sandboxPath.isNotEmpty()) DeviceService.removeSandboxFile(sandboxPath)
                throw e
            } catch (e: Exception) {
                toast(t(R.string.capture_document_parsing_failed_please_try_again))
            } finally {
                importBusy = false
                importBusyText = ""
            }
        }
    }

    val docLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleDocPicked(uri)
    }

    fun handleMediaPicked(uri: Uri) {
        if (!hasSessionOrPrompt()) return
        scope.launch {
            importBusy = true
            importBusyText = t(R.string.capture_reading_media_info)
            var sandboxPathForCleanup = ""
            try {
                if (!capChecked) {
                    capChecked = true
                    scope.launch { checkTranscribeCapability() }
                }
                val fileName = DeviceService.fileNameFromUri(context, uri.toString())
                val suffix = DeviceService.fileSuffix(fileName)
                val isAudio = suffix == "mp3" || suffix == "m4a" || suffix == "wav" || suffix == "aac" || suffix == "flac"
                val targetSessionId = currentCaptureSession(vm)?.id
                if (targetSessionId == null) {
                    needSessionDialog = true
                    return@launch
                }
                val sandboxPath = try {
                    withContext(Dispatchers.IO) { DeviceService.copyUriToSandbox(context, uri.toString(), ".$suffix") }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(t(R.string.aicapability_failed_to_read_file))
                    return@launch
                }
                sandboxPathForCleanup = sandboxPath
                val meta = withContext(Dispatchers.IO) { MediaImportService.extractMetadata(sandboxPath) }
                if (!meta.success) {
                    DeviceService.removeSandboxFile(sandboxPath)
                    toast(meta.message)
                    return@launch
                }
                val summary = withContext(Dispatchers.IO) { MediaImportService.summarize(meta, fileName) }
                val note = NoteItem(
                    DeviceService.newId("media-"), summary, NoteSource.MEDIA,
                    t(R.string.capture_import_audio_video) + fileName, 0, 0.9
                )
                note.mediaUri = sandboxPath
                note.mediaType = if (isAudio) MediaType.AUDIO else MediaType.VIDEO
                if (!commitCaptureNote(vm, note, targetSessionId, translateEnabled, targetLang, toast)) {
                    DeviceService.removeSandboxFile(sandboxPath)
                    toast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                // Android 无内置离线文件转写：音频/视频内容转写统一走在线大模型 /audio/transcriptions
                val offlineReason = if (isAudio) t(R.string.capture_android_has_no_built_in_offline_file_tra) else ""
                importBusyText = t(R.string.capture_checking_cloud_transcription_capability)
                val transKey = "capture-transcribe-" + System.currentTimeMillis()
                val config = LLMConfigService.load()
                if (!LLMConfigService.isFeatureEnabled(config, "audioTranscribe")) {
                    var featureReason = t(R.string.capture_turned_off_in_detailed_feature_settings)
                    if (!config.enabled) featureReason = t(R.string.capture_cloud_llm_master_switch_is_off)
                    else if (!LLMConfigService.ready(config)) featureReason = t(R.string.doubtdiscovery_online_llm_is_not_configured_yet)
                    val hint = if (isAudio) {
                        t(R.string.capture_cloud_transcription) + featureReason + t(R.string.capture_using_on_device_offline_transcription_on) +
                            (if (offlineReason.isNotEmpty()) t(R.string.capture_on_device_offline_transcription_unavaila) + offlineReason + "）" else "")
                    } else {
                        t(R.string.capture_cloud_video_content_transcription) + featureReason + t(R.string.capture_media_info_only)
                    }
                    toast(hint)
                    return@launch
                }
                val cap = CloudLLMService.probeAudioSupport(config, transKey)
                if (cap.status == "unconfigured" || cap.status == "unsupported") {
                    markTranscribeClosed(cap.status)
                    val kindLabel = if (isAudio) t(R.string.capture_audio) else t(R.string.capture_video)
                    val reason = if (cap.status == "unconfigured") {
                        t(R.string.capture_cloud_llm_is_not_enabled_or_not_fully_co) + cap.detail + "）。"
                    } else {
                        t(R.string.capture_the_connected_llm_service_does_not_suppo) + cap.detail + "）。"
                    }
                    val localHint = if (offlineReason.isNotEmpty()) t(R.string.capture_on_device_offline_transcription_unavaila_2) + offlineReason + "。" else ""
                    infoDialog = Pair(
                        t(R.string.capture_content_transcription_is_not_available_y),
                        localHint + reason + t(R.string.capture_unavailable) + kindLabel + t(R.string.capture_content_transcription_media_info_only_wa)
                    )
                    return@launch
                }
                if (cap.status == "auth_error") {
                    toast(cap.detail + t(R.string.capture_cannot_transcribe_media_info_kept))
                    return@launch
                }
                transcribeHint = ""
                importBusyText = if (isAudio) t(R.string.capture_transcribing_audio_in_the_cloud) else t(R.string.capture_transcribing_video_content_in_the_cloud)
                val trans = CloudLLMService.transcribeAudio(sandboxPath, config, transKey)
                if (trans.ok && trans.content.trim().isNotEmpty()) {
                    val transNote = NoteItem(
                        DeviceService.newId("media-asr-"), trans.content.trim(),
                        if (isAudio) NoteSource.AUDIO else NoteSource.MEDIA,
                        (if (isAudio) t(R.string.capture_audio_transcription_cloud_generated) else t(R.string.capture_video_transcription_cloud_generated)) + fileName,
                        0, 0.7
                    )
                    transNote.mediaUri = sandboxPath
                    transNote.mediaType = if (isAudio) MediaType.AUDIO else MediaType.VIDEO
                    transNote.verify = VerifyState.DOUBT
                    if (commitCaptureNote(vm, transNote, targetSessionId, translateEnabled, targetLang, toast)) {
                        toast((if (isAudio) t(R.string.capture_audio) else t(R.string.capture_video)) + t(R.string.capture_content_transcribed_and_added_to_notes))
                    } else {
                        toast(t(R.string.capture_operation_failed_please_try_again))
                    }
                } else if (trans.statusCode == 404 || trans.statusCode == 405 || trans.statusCode == 501) {
                    CloudLLMService.markAudioUnsupported(config, trans.error)
                    markTranscribeClosed("unsupported")
                    infoDialog = Pair(
                        t(R.string.capture_content_transcription_is_not_available_y),
                        t(R.string.capture_the_connected_llm_service_does_not_suppo) + trans.error + "）。" +
                            t(R.string.capture_content_transcription_is_not_available_m)
                    )
                } else if (!trans.cancelled) {
                    toast((if (isAudio) t(R.string.capture_audio) else t(R.string.capture_video)) + t(R.string.capture_transcription_failed) + trans.error + t(R.string.capture_media_info_kept))
                }
            } catch (e: CancellationException) {
                if (sandboxPathForCleanup.isNotEmpty()) DeviceService.removeSandboxFile(sandboxPathForCleanup)
                throw e
            } catch (e: Exception) {
                toast(t(R.string.capture_audio_video_import_failed_please_try_aga))
            } finally {
                importBusy = false
                importBusyText = ""
            }
        }
    }

    val mediaLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleMediaPicked(uri)
    }

    fun openCreateSession() {
        newSessionTitle = ""
        newSessionCourse = ""
        newSessionScene = StudyScene.IN_CLASS
        sessionSheetEdit = false
        showSessionSheet = true
    }

    fun openEditSession() {
        val s = session ?: return
        editSessionTitle = s.title
        editSessionCourse = s.course
        editSessionScene = s.scene
        sessionSheetEdit = true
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
                val created = StudySession(
                    "s_" + now + "_" + (0..999).random(), title, newSessionCourse.trim(), now,
                    vm.localDeviceName()
                )
                created.scene = SceneUtil.normalize(newSessionScene)
                val prevSessions = vm.sessions.value
                val prevActive = vm.activeId.value
                vm.updateSessions(listOf(created) + prevSessions)
                vm.updateActiveId(created.id)
                val saved = SessionStore.save(vm.sessions.value)
                if (!saved) {
                    vm.updateSessions(prevSessions)
                    vm.updateActiveId(prevActive)
                    toast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                ProfileSnapshotStore.refresh(vm.sessions.value)
                showSessionSheet = false
            } finally {
                sessionBusy = false
            }
        }
    }

    fun saveEditSession() {
        if (sessionBusy) return
        val title = editSessionTitle.trim()
        if (title.isEmpty()) {
            toast(t(R.string.capture_session_name_cannot_be_empty))
            return
        }
        sessionBusy = true
        vm.viewModelScope.launch {
            try {
                var prevTitle = ""
                var prevCourse = ""
                var prevScene = StudyScene.IN_CLASS
                var changed = false
                for (s in vm.sessions.value) {
                    if (s.id == activeId) {
                        prevTitle = s.title
                        prevCourse = s.course
                        prevScene = s.scene
                        s.title = title
                        s.course = editSessionCourse.trim()
                        s.scene = SceneUtil.normalize(editSessionScene)
                        changed = true
                        break
                    }
                }
                if (!changed) {
                    toast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                vm.touchSessions()
                val saved = SessionStore.save(vm.sessions.value)
                if (!saved) {
                    for (s in vm.sessions.value) {
                        if (s.id == activeId) {
                            s.title = prevTitle
                            s.course = prevCourse
                            s.scene = prevScene
                            break
                        }
                    }
                    vm.touchSessions()
                    toast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                ProfileSnapshotStore.refresh(vm.sessions.value)
                showSessionSheet = false
            } finally {
                sessionBusy = false
            }
        }
    }

    fun deleteCurrentSession() {
        if (sessionBusy) return
        val target = sessions.firstOrNull { it.id == activeId } ?: return
        sessionBusy = true
        vm.viewModelScope.launch {
            try {
                val noteIds = target.notes.map { it.id }
                val mediaUris = target.notes
                    .filter { it.mediaUri.isNotEmpty() && it.mediaType != MediaType.NONE }
                    .map { it.mediaUri }
                val prevSessions = vm.sessions.value
                val prevActive = vm.activeId.value
                val confirmedBackups = noteIds.associateWith { ConfirmedNoteStore.get(it) }
                val materialBackups = noteIds.associateWith { MaterialStore.snapshot(it) }
                val next = vm.sessions.value.filter { it.id != target.id }
                vm.updateSessions(next)
                vm.updateActiveId(next.firstOrNull()?.id ?: "")
                var allOk = SessionStore.save(vm.sessions.value)
                if (allOk) {
                    for (id in noteIds) {
                        if (!ConfirmedNoteStore.remove(id)) allOk = false
                    }
                    if (!MaterialStore.removeMany(noteIds)) allOk = false
                }
                if (!allOk) {
                    SessionStore.save(prevSessions)
                    for (id in noteIds) {
                        val record = confirmedBackups[id]
                        if (record != null) ConfirmedNoteStore.restore(record) else ConfirmedNoteStore.remove(id)
                        val snapshot = materialBackups[id]
                        if (snapshot != null) MaterialStore.restoreSnapshot(id, snapshot)
                    }
                    vm.updateSessions(prevSessions)
                    vm.updateActiveId(prevActive)
                    toast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                if (vm.voiceActive.value && vm.voiceTargetSessionId == target.id) {
                    vm.voiceSession?.let { vm.viewModelScope.launch { it.cancel() } }
                    try {
                        vm.recordSession?.cancel()
                    } catch (e: Exception) {
                    }
                    vm.voiceSession = null
                    vm.recordSession = null
                    vm.setVoiceActive(false)
                    vm.setVoicePaused(false)
                    vm.setVoiceMode("")
                    vm.setVoiceText("")
                    vm.setRecordElapsedMs(0L)
                    vm.voiceTargetSessionId = ""
                    try {
                        com.flownote.learning.model.VoiceCaptureService.stop(context.applicationContext)
                    } catch (e: Exception) {
                    }
                }
                ReviewScheduler.purgeNoteStates(noteIds)
                for (uri in mediaUris) {
                    var stillUsed = vm.sessions.value.any { s -> s.notes.any { it.mediaUri == uri } }
                    if (!stillUsed) stillUsed = MaterialStore.all().any { it.mediaUri == uri }
                    if (!stillUsed) DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
                }
                ProfileSnapshotStore.refresh(vm.sessions.value)
                vm.refreshReviewWidget()
                showSessionSheet = false
                toast(t(R.string.capture_session_deleted))
            } finally {
                sessionBusy = false
            }
        }
    }

    fun openNoteFromCapture(note: NoteItem) {
        val s = session ?: return
        if (vm.activeId.value != s.id) vm.updateActiveId(s.id)
        vm.requestOpenNote(note.id)
        onGoNotes()
    }

    Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = screenTopPadding(), bottom = screenBottomPadding())
        ) {
            // 当前会话选择与编辑；没有任何会话时显示手动新建引导，不生成占位会话
            val currentSession = session
            if (currentSession != null) {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                currentSession.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = c.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                                TagChip(
                                    SceneUtil.label(currentSession.scene),
                                    c.onAccentLight, c.accentLight
                                )
                                if (currentSession.course.isNotEmpty()) {
                                    Text(
                                        currentSession.course,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = c.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(start = 8.dp)
                                    )
                                }
                            }
                        }
                        Box {
                            FlowButton(
                                t(R.string.capture_switch_session),
                                { sessionMenuOpen = true },
                                height = 34.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                                icon = Icons.Rounded.KeyboardArrowDown, iconSize = 16.dp
                            )
                            DropdownMenuPopup(
                                expanded = sessionMenuOpen,
                                onDismissRequest = { sessionMenuOpen = false }
                            ) {
                                val hasSessions = sessions.isNotEmpty()
                                val groupCount = if (hasSessions) 2 else 1
                                if (hasSessions) {
                                    DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, groupCount)) {
                                        sessions.forEachIndexed { index, s ->
                                            SelectableDropdownMenuItem(
                                                selected = s.id == currentSession.id,
                                                onClick = {
                                                    sessionMenuOpen = false
                                                    vm.updateActiveId(s.id)
                                                },
                                                text = {
                                                    Column {
                                                        Text(
                                                            s.title,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            SceneUtil.label(s.scene) + " · " + s.noteCount() + t(R.string.capture_notes),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = c.textHint
                                                        )
                                                    }
                                                },
                                                shapes = MenuDefaults.itemShape(index, sessions.size),
                                                leadingIcon = { Icon(Icons.Rounded.Description, contentDescription = null) },
                                                selectedLeadingIcon = { Icon(Icons.Rounded.Check, contentDescription = null) }
                                            )
                                        }
                                    }
                                }
                                DropdownMenuGroup(
                                    shapes = MenuDefaults.groupShape(if (hasSessions) 1 else 0, groupCount)
                                ) {
                                    val actionCount = if (hasSessions) 2 else 1
                                    DropdownMenuItem(
                                        onClick = {
                                            sessionMenuOpen = false
                                            openCreateSession()
                                        },
                                        text = { Text(t(R.string.capture_new_session)) },
                                        shape = MenuDefaults.itemShape(0, actionCount).shape,
                                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) }
                                    )
                                    if (hasSessions) {
                                        DropdownMenuItem(
                                            onClick = {
                                                sessionMenuOpen = false
                                                openEditSession()
                                            },
                                            text = { Text(t(R.string.capture_edit_current_session)) },
                                            shape = MenuDefaults.itemShape(1, actionCount).shape,
                                            leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))

                // 本节概览：创建时间占 40%，其余三项各占 20%
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        CaptureCreatedStat(currentSession.createdAt, Modifier.weight(0.40f))
                        CaptureStat(t(R.string.capture_capture), currentSession.noteCount(), c.text, 0.20f)
                        CaptureStat(t(R.string.data_to_confirm), currentSession.doubtCount(), c.warning, 0.20f)
                        CaptureStat(t(R.string.capture_image), currentSession.notes.count { it.mediaType == MediaType.IMAGE }, c.accent, 0.20f)
                    }
                }
                Spacer(Modifier.height(12.dp))
            } else {
                CardBox {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            t(R.string.capture_no_study_session_yet),
                            style = MaterialTheme.typography.titleMedium,
                            color = c.text,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                        Text(
                            t(R.string.capture_create_a_study_session_manually_before_t),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textSecondary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        FlowButton(
                            t(R.string.capture_new_session),
                            { openCreateSession() },
                            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                            height = 44.dp,
                            icon = Icons.Rounded.Add,
                            iconSize = 18.dp,
                            bold = true
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // 拍照主按钮（M3E SplitButton：主按钮 + 下拉箭头打开快捷采集菜单）
            SplitButtonLayout(
                modifier = Modifier.fillMaxWidth(),
                leadingButton = {
                    SplitButtonDefaults.LeadingButton(
                        onClick = { if (!photoGalleryBusy) { haptics.confirm(); launchSystemCamera() } },
                        enabled = !photoGalleryBusy,
                        shapes = SplitButtonDefaults.leadingButtonShapesFor(56.dp),
                        contentPadding = SplitButtonDefaults.leadingButtonContentPaddingFor(56.dp),
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        if (busy) {
                            SmallLoading(color = LocalContentColor.current, size = 22.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.CameraAlt,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        AnimatedContent(
                            targetState = if (busy) busyText else t(R.string.capture_photo_recognition),
                            transitionSpec = {
                                (fadeIn(animationSpec = motion.fastEffectsSpec<Float>()) +
                                    scaleIn(animationSpec = motion.fastSpatialSpec<Float>(), initialScale = 0.9f))
                                    .togetherWith(fadeOut(animationSpec = motion.fastEffectsSpec<Float>()))
                            },
                            label = "captureMainLabel"
                        ) { label ->
                            Text(
                                label,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                trailingButton = {
                    Box {
                        SplitButtonDefaults.TrailingButton(
                            checked = quickAddOpen,
                            onCheckedChange = { haptics.toggle(); quickAddOpen = it },
                            shapes = SplitButtonDefaults.trailingButtonShapesFor(56.dp),
                            contentPadding = SplitButtonDefaults.trailingButtonContentPaddingFor(56.dp),
                            modifier = Modifier.height(56.dp)
                        ) {
                            val rotation by animateFloatAsState(
                                targetValue = if (quickAddOpen) 180f else 0f,
                                animationSpec = motion.fastSpatialSpec(),
                                label = "splitArrow"
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = t(R.string.capture_more_capture_options),
                                modifier = Modifier
                                    .size(SplitButtonDefaults.TrailingIconSize)
                                    .graphicsLayer { rotationZ = rotation }
                            )
                        }
                        DropdownMenuPopup(
                            expanded = quickAddOpen,
                            onDismissRequest = { quickAddOpen = false }
                        ) {
                            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                                DropdownMenuItem(
                                    onClick = {
                                        quickAddOpen = false
                                        haptics.tick()
                                        launchGalleryPicker()
                                    },
                                    text = { Text(t(R.string.capture_pick_from_gallery)) },
                                    shape = MenuDefaults.itemShape(0, 1).shape,
                                    enabled = !photoGalleryBusy,
                                    leadingIcon = { Icon(Icons.Rounded.PhotoLibrary, contentDescription = null) }
                                )
                            }
                        }
                    }
                }
            )
            Spacer(Modifier.height(8.dp))

            // 快捷入口（三种方块入口放在同一行：实时语音转写 / 录音 / 手写批注；相册选图在拍照识别旁的下拉菜单中）
            Row(modifier = Modifier.fillMaxWidth()) {
                CaptureTile(
                    if (realtimeActive) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    if (realtimeActive) t(R.string.capture_stop_transcribing) else t(R.string.capture_live_transcription),
                    realtimeActive, !recordingActive,
                    Modifier.weight(1f)
                ) { haptics.toggle(); toggleRealtime() }
                Spacer(Modifier.width(8.dp))
                CaptureTile(
                    if (recordingActive) Icons.Rounded.Stop else Icons.Rounded.AudioFile,
                    if (recordingActive) t(R.string.capture_stop_recording) else t(R.string.capture_recording),
                    recordingActive, !realtimeActive,
                    Modifier.weight(1f)
                ) { haptics.toggle(); toggleRecording() }
                Spacer(Modifier.width(8.dp))
                CaptureTile(
                    Icons.Rounded.Edit,
                    t(R.string.capture_handwritten_notes),
                    false,
                    !imageFlowActive && !handwritingBusy,
                    Modifier.weight(1f)
                ) { openHandwritingBoard() }
            }
            Spacer(Modifier.height(8.dp))

            // 实时语音转写语言：原生 SingleChoiceSegmentedButtonRow，支持中文 / 英文
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Text(
                    t(R.string.capture_live_transcription_language),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.textSecondary,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                FlowSegmented(
                    options = listOf(t(R.string.material_chinese) to "zh-CN", t(R.string.apppanels_english) to "en-US"),
                    selected = voiceLanguage,
                    enabled = !realtimeActive && !recordingActive,
                    onSelect = { value ->
                        if (vm.voiceActive.value) toast(t(R.string.capture_finish_the_current_live_transcription_be))
                        else vm.setVoiceLanguage(value)
                    }
                )
            }

            VoiceCapturePanel(onTogglePause = { toggleVoicePause() })
            RecordingCapturePanel(onTogglePause = { toggleVoicePause() })

            // 采集后翻译
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(t(R.string.capture_translate_after_capture), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                    FlowSwitch(translateEnabled, { translateEnabled = it })
                }
                AnimatedVisibility(
                    visible = translateEnabled,
                    enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                        fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                    exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                        fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
                ) {
                    Column {
                        Spacer(Modifier.height(12.dp))
                        FlowSegmented(
                            options = listOf(t(R.string.capture_zh_en) to "en", t(R.string.capture_en_zh) to "zh"),
                            selected = targetLang,
                            onSelect = { targetLang = it }
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            // 课下导入
            if (session?.scene == StudyScene.AFTER_CLASS) {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                        Text(t(R.string.capture_after_class_import), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                        if (importBusy) {
                            Text(importBusyText, style = MaterialTheme.typography.labelSmall, color = c.primary)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        FlowButton(
                            t(R.string.capture_import_document),
                            {
                                if (hasSessionOrPrompt()) {
                                    docLauncher.launch(
                                        arrayOf(
                                            "application/pdf",
                                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                            "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                                        )
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f), height = 40.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                            enabled = !importBusy && !busy,
                            icon = Icons.Rounded.Description, iconSize = 15.dp
                        )
                        Spacer(Modifier.width(10.dp))
                        FlowButton(
                            t(R.string.capture_import_audio_video_2),
                            { if (hasSessionOrPrompt()) mediaLauncher.launch(arrayOf("audio/*", "video/*")) },
                            modifier = Modifier.weight(1f), height = 40.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                            enabled = !importBusy && !busy,
                            icon = Icons.Rounded.AudioFile, iconSize = 15.dp
                        )
                    }
                    AnimatedVisibility(
                        visible = transcribeHint.isNotEmpty(),
                        enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                            fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                        exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                            fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = c.warning,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(transcribeHint, style = MaterialTheme.typography.labelSmall, color = c.warning, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // 存疑点
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                    Text(t(R.string.capture_note_what_you_didn_t_understand), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                    Text((currentSession?.doubtCount() ?: 0).toString() + t(R.string.capture_to_confirm), style = MaterialTheme.typography.labelSmall, color = c.warning)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    val doubtFieldModifier = Modifier.weight(1f)
                    StateScoped({ doubtText }) { doubtValue ->
                        FlowTextField(
                            value = doubtValue, onValueChange = { doubtText = it },
                            placeholder = t(R.string.capture_e_g_why_take_the_limit),
                            modifier = doubtFieldModifier, minHeight = 40.dp, fontSize = 12
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    FlowButton(
                        t(R.string.goalplan_mark_doubt),
                        {
                            if (hasSessionOrPrompt()) {
                                scope.launch {
                                    val text = doubtText.trim()
                                    if (text.isEmpty()) {
                                        toast(t(R.string.capture_write_down_what_you_didn_t_understand_fi))
                                        return@launch
                                    }
                                    val targetSessionId = currentCaptureSession(vm)?.id
                                    if (targetSessionId == null) {
                                        needSessionDialog = true
                                        return@launch
                                    }
                                    val note = NoteItem(DeviceService.newId("doubt-"), text, NoteSource.MANUAL, t(R.string.data_mark_doubt), 0, 0.5)
                                    note.verify = VerifyState.DOUBT
                                    if (!commitCaptureNote(vm, note, targetSessionId, translateEnabled, targetLang, toast)) {
                                        toast(t(R.string.capture_operation_failed_please_try_again))
                                        return@launch
                                    }
                                    doubtText = ""
                                    toast(t(R.string.capture_marked_doubtful_will_be_highlighted_in_n))
                                }
                            }
                        },
                        height = 40.dp, bg = c.warning, fg = c.onWarning
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            // 最近采集：点击跳转到笔记页对应记录，长按可移除这条采集记录（不删除笔记）
            val visibleCaptureNotes = currentSession?.notes?.filter { !captureHiddenIds.contains(it.id) }.orEmpty()
            if (visibleCaptureNotes.isNotEmpty()) {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Text(t(R.string.capture_recent_captures), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                        FlowButton(
                            t(R.string.capture_all), onGoNotes, bg = c.primaryLight, fg = c.onPrimaryLight,
                            height = 28.dp, horizontalPadding = 10.dp
                        )
                    }
                    // M3E Carousel：最近采集以可滑动的多浏览卡片展示
                    val recentNotes = visibleCaptureNotes.takeLast(3).reversed()
                    val carouselState = rememberCarouselState(itemCount = { recentNotes.size })
                    HorizontalMultiBrowseCarousel(
                        state = carouselState,
                        preferredItemWidth = 200.dp,
                        modifier = Modifier.fillMaxWidth().height(98.dp).padding(bottom = 4.dp),
                        itemSpacing = 8.dp,
                        contentPadding = PaddingValues(horizontal = 0.dp)
                    ) { index ->
                        val note = recentNotes.getOrNull(index) ?: return@HorizontalMultiBrowseCarousel
                        val doubt = note.verify == VerifyState.DOUBT
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(MaterialTheme.shapes.medium)
                                .background(c.bg)
                                .combinedClickable(
                                    onClick = { haptics.tick(); openNoteFromCapture(note) },
                                    onLongClick = { haptics.longPress(); captureDeleteTarget = note },
                                    onClickLabel = t(R.string.capture_view_note),
                                    onLongClickLabel = t(R.string.capture_remove_from_recent_capture),
                                    role = androidx.compose.ui.semantics.Role.Button
                                )
                                .padding(10.dp)
                        ) {
                            TagChip(
                                note.sourceLabel(),
                                if (doubt) c.onWarningLight else c.onPrimaryLight,
                                if (doubt) c.warningLight else c.primaryLight
                            )
                            Text(
                                note.text, style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                    Text(
                        t(R.string.capture_tap_to_open_note_long_press_to_remove_re),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textHint,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            }
            // 为右下角 FAB 菜单留出滚动余量，避免遮挡最后一张卡片
            Spacer(Modifier.height(76.dp))
        }
    }

    // 把快捷采集动作注册给 MainScreen 的 Scaffold floatingActionButton 槽位
    SideEffect {
        fabBridge.onCamera = {
            if (!photoGalleryBusy) launchSystemCamera()
        }
        fabBridge.onGallery = { launchGalleryPicker() }
        fabBridge.onRealtime = { toggleRealtime() }
        fabBridge.onRecord = { toggleRecording() }
        fabBridge.onHandwriting = { openHandwritingBoard() }
        fabBridge.voiceActive = voiceActive
        fabBridge.realtimeActive = realtimeActive
        fabBridge.recordingActive = recordingActive
        fabBridge.registered = true
    }
    DisposableEffect(Unit) {
        onDispose { fabBridge.clear() }
    }

    // 新建 / 编辑当前会话
    if (showSessionSheet) {
        BottomSheetBox(onDismiss = { showSessionSheet = false }) {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(
                    if (sessionSheetEdit) t(R.string.capture_edit_current_session) else t(R.string.capture_new_session),
                    style = MaterialTheme.typography.titleMedium,
                    color = c.text,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                Text(t(R.string.capture_session_name), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                if (sessionSheetEdit) {
                    FlowTextField(
                        value = editSessionTitle, onValueChange = { editSessionTitle = it },
                        placeholder = t(R.string.capture_session_name_e_g_calculus_lecture_3), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(t(R.string.capture_course_optional), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                    FlowTextField(
                        value = editSessionCourse, onValueChange = { editSessionCourse = it },
                        placeholder = t(R.string.capture_e_g_advanced_mathematics), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(t(R.string.capture_scene), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 6.dp))
                    FlowSegmented(
                        options = listOf(t(R.string.data_in_class) to StudyScene.IN_CLASS, t(R.string.data_after_class) to StudyScene.AFTER_CLASS),
                        selected = editSessionScene,
                        onSelect = { editSessionScene = it }
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        FlowButton(
                            t(R.string.capture_save_changes), { saveEditSession() }, modifier = Modifier.weight(1f), height = 42.dp,
                            bold = true, enabled = !sessionBusy
                        )
                        Spacer(Modifier.width(8.dp))
                        FlowButton(
                            t(R.string.capture_delete_session), { deleteSessionConfirm = true }, modifier = Modifier.weight(1f), height = 42.dp,
                            bg = c.dangerLight, fg = c.onDangerLight, enabled = !sessionBusy
                        )
                    }
                } else {
                    FlowTextField(
                        value = newSessionTitle, onValueChange = { newSessionTitle = it },
                        placeholder = t(R.string.capture_session_name_e_g_calculus_lecture_3), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(t(R.string.capture_course_optional), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                    FlowTextField(
                        value = newSessionCourse, onValueChange = { newSessionCourse = it },
                        placeholder = t(R.string.capture_e_g_advanced_mathematics), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(t(R.string.capture_scene), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 6.dp))
                    FlowSegmented(
                        options = listOf(t(R.string.data_in_class) to StudyScene.IN_CLASS, t(R.string.data_after_class) to StudyScene.AFTER_CLASS),
                        selected = newSessionScene,
                        onSelect = { newSessionScene = it }
                    )
                    Spacer(Modifier.height(14.dp))
                    FlowButton(
                        if (sessionBusy) t(R.string.capture_processing) else t(R.string.capture_create_switch),
                        { createSession() },
                        modifier = Modifier.fillMaxWidth(), height = 42.dp, bold = true, enabled = !sessionBusy
                    )
                }
            }
        }
    }

    if (deleteSessionConfirm) {
        val target = session
        if (target != null) {
            FlowDialog(
                title = t(R.string.capture_delete_session),
                message = t(R.string.capture_this_will_delete_the_current_session) + target.title + t(R.string.capture_and_its) + target.notes.size +
                    t(R.string.capture_notes_and_removes_confirmed_records_and),
                confirmText = t(R.string.capture_delete),
                onConfirm = {
                    deleteSessionConfirm = false
                    deleteCurrentSession()
                },
                onDismiss = { deleteSessionConfirm = false },
                dismissText = t(R.string.apppanels_cancel),
                danger = true
            )
        }
    }

    if (needSessionDialog) {
        FlowDialog(
            title = t(R.string.capture_create_a_session_first),
            message = t(R.string.capture_there_is_no_study_session_yet_create_one),
            confirmText = t(R.string.apppanels_ok),
            onConfirm = {
                needSessionDialog = false
                openCreateSession()
            },
            onDismiss = { needSessionDialog = false },
            dismissText = t(R.string.apppanels_cancel)
        )
    }

    captureDeleteTarget?.let { note ->
        FlowDialog(
            title = t(R.string.capture_remove_capture_record),
            message = t(R.string.capture_this_only_removes_it_from_recent_capture),
            confirmText = t(R.string.capture_remove),
            onConfirm = {
                captureDeleteTarget = null
                vm.hideCaptureRecord(note.id)
                toast(t(R.string.capture_removed_from_recent_capture_the_note_is))
            },
            onDismiss = { captureDeleteTarget = null },
            dismissText = t(R.string.apppanels_cancel)
        )
    }

    FullScreenDialog(
        visible = showCropPanel && cropDialogPath.isNotEmpty(),
        onDismiss = {
            showCropPanel = false
            cleanupPendingCapture()
        }
    ) {
        PhotoCropPanel(
            imagePath = cropDialogPath,
            onConfirm = { uri ->
                showCropPanel = false
                cleanupPendingCapture()
                scope.launch { recognizeIntoNote(uri) }
            },
            onRetake = {
                showCropPanel = false
                cleanupPendingCapture()
                launchSystemCamera()
            },
            onCancel = {
                showCropPanel = false
                cleanupPendingCapture()
            }
        )
    }

    FullScreenDialog(visible = showHandwriting, onDismiss = { showHandwriting = false }) {
        HandwritingBoard(
            onSave = { uri ->
                showHandwriting = false
                handwritingBusy = true
                scope.launch {
                    try {
                        val targetSessionId = currentCaptureSession(vm)?.id
                        if (targetSessionId == null) {
                            DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
                            needSessionDialog = true
                            return@launch
                        }
                        val noteId = DeviceService.newId("hw-")
                        val createdText = formatDateTime(System.currentTimeMillis())
                        val note = NoteItem(noteId, t(R.string.capture_handwritten_note) + createdText, NoteSource.HANDWRITING, t(R.string.capture_handwritten_notes), 0, 0.95)
                        note.mediaUri = uri
                        note.mediaType = MediaType.IMAGE
                        if (!commitCaptureNote(vm, note, targetSessionId, translateEnabled, targetLang, toast)) {
                            DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
                            toast(t(R.string.capture_operation_failed_please_try_again))
                            return@launch
                        }
                        toast(t(R.string.capture_handwritten_note_added_to_notes_it_enter))
                    } catch (e: CancellationException) {
                        DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
                        throw e
                    } finally {
                        handwritingBusy = false
                    }
                }
            },
            onCancel = { showHandwriting = false }
        )
    }

    infoDialog?.let { (title, message) ->
        InfoDialog(title = title, message = message, onDismiss = { infoDialog = null })
    }
}

/**
 * 全屏 Dialog 加缩放/淡入淡出过渡：可见时进入，关闭时保留 Dialog 约 320ms 播放退出动画后再移除。
 */
@Composable
fun FullScreenDialog(visible: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    var keep by remember { mutableStateOf(visible) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            keep = true
            delay(16)
            shown = true
        } else {
            shown = false
            if (keep) {
                delay(320)
                keep = false
            } else {
                keep = false
            }
        }
    }
    if (keep) {
        val motion = MaterialTheme.motionScheme
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            AnimatedVisibility(
                visible = shown,
                enter = fadeIn(animationSpec = motion.fastEffectsSpec<Float>()) +
                    scaleIn(animationSpec = motion.defaultSpatialSpec<Float>(), initialScale = 0.9f),
                exit = fadeOut(animationSpec = motion.fastEffectsSpec<Float>()) +
                    scaleOut(animationSpec = motion.fastSpatialSpec<Float>(), targetScale = 0.92f)
            ) {
                Box(modifier = Modifier.fillMaxSize()) { content() }
            }
        }
    }
}

@Composable
private fun CaptureCreatedStat(createdAt: Long, modifier: Modifier = Modifier) {
    val c = flowColors()
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            formatDateOnly(createdAt),
            style = MaterialTheme.typography.labelLarge,
            color = c.primary,
            maxLines = 1
        )
        Text(
            formatTimeOfDay(createdAt),
            style = MaterialTheme.typography.labelLarge,
            color = c.primary,
            maxLines = 1,
            modifier = Modifier.padding(top = 2.dp)
        )
        Text(t(R.string.capture_created), style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.CaptureStat(label: String, value: Int, color: Color, weight: Float) {
    val c = flowColors()
    Column(modifier = Modifier.weight(weight), horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedNumber(value = value, style = MaterialTheme.typography.titleLarge, color = color)
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = c.textSecondary,
            maxLines = 1,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

/**
 * 语音识别状态面板：只在该组件作用域内读取 voiceText/voicePaused，
 * 实时转写的中间结果高频更新时只重组这块小面板，不再整页重组采集页。
 */
@Composable
private fun VoiceCapturePanel(onTogglePause: () -> Unit) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme
    val vm: FlowNoteViewModel = viewModel()
    val vmVoiceActive by vm.voiceActive.collectAsState()
    val vmVoiceMode by vm.voiceMode.collectAsState()
    val voicePaused by vm.voicePaused.collectAsState()
    val vmVoiceText by vm.voiceText.collectAsState()
    val voiceScroll = rememberScrollState()
    val voiceActive = vmVoiceActive && vmVoiceMode == "realtime"
    LaunchedEffect(vmVoiceText, voiceActive) {
        if (voiceActive) {
            delay(30)
            voiceScroll.scrollTo(voiceScroll.maxValue)
        }
    }
    AnimatedVisibility(
        visible = voiceActive,
        enter = expandVertically(animationSpec = motion.fastSpatialSpec()) +
            fadeIn(animationSpec = motion.fastEffectsSpec()),
        exit = shrinkVertically(animationSpec = motion.fastSpatialSpec()) +
            fadeOut(animationSpec = motion.fastEffectsSpec())
    ) {
        Column {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .background(c.primaryLight)
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    if (voicePaused) {
                        Icon(
                            imageVector = Icons.Rounded.Pause,
                            contentDescription = null,
                            tint = c.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        SmallWavyLoading(color = c.accent, size = 18.dp)
                    }
                    Text(
                        if (voicePaused) t(R.string.capture_paused_tap_resume_to_continue) else t(R.string.capture_live_transcribing_recognized_text_appear),
                        style = MaterialTheme.typography.labelMedium,
                        color = c.primary,
                        modifier = Modifier.padding(start = 8.dp).weight(1f)
                    )
                    FlowButton(
                        if (voicePaused) t(R.string.capture_resume) else t(R.string.capture_pause),
                        onTogglePause,
                        height = 32.dp, fontSize = 11, horizontalPadding = 10.dp,
                        bg = c.card, fg = c.primary,
                        icon = if (voicePaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        iconSize = 15.dp
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .heightIn(max = 130.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(c.card.copy(alpha = 0.6f))
                        .verticalScroll(voiceScroll)
                        .padding(8.dp)
                ) {
                    val voiceText = vmVoiceText
                    Text(
                        if (voiceText.isNotEmpty()) voiceText else t(R.string.capture_recognized_text_appears_here_in_real_tim),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (voiceText.isNotEmpty()) c.text else c.textHint
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun formatRecordDuration(ms: Long): String {
    val totalSeconds = Math.max(0L, ms) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    else String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
}

@Composable
private fun RecordingCapturePanel(onTogglePause: () -> Unit) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme
    val vm: FlowNoteViewModel = viewModel()
    val vmVoiceActive by vm.voiceActive.collectAsState()
    val vmVoiceMode by vm.voiceMode.collectAsState()
    val voicePaused by vm.voicePaused.collectAsState()
    val recordElapsedMs by vm.recordElapsedMs.collectAsState()
    val recording = vmVoiceActive && vmVoiceMode == "record"
    AnimatedVisibility(
        visible = recording,
        enter = expandVertically(animationSpec = motion.fastSpatialSpec()) +
            fadeIn(animationSpec = motion.fastEffectsSpec()),
        exit = shrinkVertically(animationSpec = motion.fastSpatialSpec()) +
            fadeOut(animationSpec = motion.fastEffectsSpec())
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .background(c.primaryLight)
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    if (voicePaused) {
                        Icon(
                            imageVector = Icons.Rounded.Pause,
                            contentDescription = null,
                            tint = c.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        SmallWavyLoading(color = c.accent, size = 18.dp)
                    }
                    Column(modifier = Modifier.padding(start = 8.dp).weight(1f)) {
                        Text(
                            if (voicePaused) t(R.string.voicerecording_recording_paused) else t(R.string.voicecapture_recording),
                            style = MaterialTheme.typography.labelMedium,
                            color = c.primary
                        )
                        Text(
                            formatRecordDuration(recordElapsedMs),
                            style = MaterialTheme.typography.titleMedium,
                            color = c.text
                        )
                    }
                    FlowButton(
                        if (voicePaused) t(R.string.capture_resume) else t(R.string.capture_pause),
                        onTogglePause,
                        height = 32.dp, fontSize = 11, horizontalPadding = 10.dp,
                        bg = c.card, fg = c.primary,
                        icon = if (voicePaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        iconSize = 15.dp
                    )
                }
            }
        }
    }
}

@Composable
private fun CaptureTile(icon: ImageVector, label: String, active: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = flowColors()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (active) c.danger else c.card,
        animationSpec = motion.fastEffectsSpec(),
        label = "captureTileBg"
    )
    val fg by animateColorAsState(
        targetValue = if (active) c.onDanger else MaterialTheme.colorScheme.onSurface,
        animationSpec = motion.fastEffectsSpec(),
        label = "captureTileFg"
    )
    Surface(
        onClick = { haptics.tick(); onClick() },
        enabled = enabled,
        modifier = modifier.height(84.dp).pressScale(interaction, pressedScale = 0.95f),
        shape = MaterialTheme.shapes.small,
        color = bg,
        contentColor = fg,
        interactionSource = interaction
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (active) {
                    MorphingShapeBadge(
                        color = LocalContentColor.current.copy(alpha = 0.28f),
                        modifier = Modifier.size(42.dp)
                    )
                }
                AnimatedContent(
                    targetState = icon,
                    transitionSpec = {
                        (fadeIn(animationSpec = motion.fastEffectsSpec<Float>()) +
                            scaleIn(animationSpec = motion.fastSpatialSpec<Float>(), initialScale = 0.6f))
                            .togetherWith(
                                fadeOut(animationSpec = motion.fastEffectsSpec<Float>()) +
                                    scaleOut(animationSpec = motion.fastSpatialSpec<Float>(), targetScale = 0.6f)
                            )
                    },
                    label = "captureTileIcon"
                ) { vec ->
                    Icon(
                        imageVector = vec,
                        contentDescription = null,
                        tint = LocalContentColor.current,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = LocalContentColor.current,
                modifier = Modifier.padding(top = 6.dp),
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * M3E FloatingActionButtonMenu：快捷采集入口（拍照 / 相册 / 语音 / 手写）。
 * 由 MainScreen 的 Scaffold floatingActionButton 槽位承载，自动避让底部导航栏与 Snackbar，
 * 保留原有展开、图标旋转与触感反馈动画。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CaptureFabMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    voiceActive: Boolean,
    realtimeActive: Boolean,
    recordingActive: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onRealtime: () -> Unit,
    onRecord: () -> Unit,
    onHandwriting: () -> Unit
) {
    val motion = MaterialTheme.motionScheme
    val haptics = rememberFlowHaptics()
    FloatingActionButtonMenu(
        expanded = expanded,
        button = {
            ToggleFloatingActionButton(
                checked = expanded,
                onCheckedChange = { haptics.toggle(); onExpandedChange(it) }
            ) {
                val progress = checkedProgress
                val rotation by animateFloatAsState(
                    targetValue = if (progress > 0.5f) 90f else 0f,
                    animationSpec = motion.fastSpatialSpec(),
                    label = "fabRotation"
                )
                Icon(
                    imageVector = if (progress > 0.5f) Icons.Rounded.Close else Icons.Rounded.Add,
                    contentDescription = t(R.string.capture_quick_capture),
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer { rotationZ = rotation }
                )
            }
        }
    ) {
        FloatingActionButtonMenuItem(
            onClick = {
                onExpandedChange(false)
                haptics.confirm()
                onCamera()
            },
            icon = { Icon(Icons.Rounded.CameraAlt, contentDescription = null) },
            text = { Text(t(R.string.capture_photo_recognition)) }
        )
        FloatingActionButtonMenuItem(
            onClick = {
                onExpandedChange(false)
                haptics.tick()
                onGallery()
            },
            icon = { Icon(Icons.Rounded.PhotoLibrary, contentDescription = null) },
            text = { Text(t(R.string.capture_pick_from_gallery)) }
        )
        FloatingActionButtonMenuItem(
            onClick = {
                onExpandedChange(false)
                haptics.toggle()
                onRealtime()
            },
            icon = { Icon(if (realtimeActive) Icons.Rounded.Stop else Icons.Rounded.Mic, contentDescription = null) },
            text = { Text(if (realtimeActive) t(R.string.capture_stop_transcribing) else t(R.string.capture_live_transcription)) }
        )
        FloatingActionButtonMenuItem(
            onClick = {
                onExpandedChange(false)
                haptics.toggle()
                onRecord()
            },
            icon = { Icon(if (recordingActive) Icons.Rounded.Stop else Icons.Rounded.AudioFile, contentDescription = null) },
            text = { Text(if (recordingActive) t(R.string.capture_stop_recording) else t(R.string.capture_recording)) }
        )
        FloatingActionButtonMenuItem(
            onClick = {
                onExpandedChange(false)
                haptics.tick()
                onHandwriting()
            },
            icon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
            text = { Text(t(R.string.capture_handwritten_notes)) }
        )
    }
}
