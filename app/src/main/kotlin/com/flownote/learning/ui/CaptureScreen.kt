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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.flownote.learning.FlowNoteApp
import com.flownote.learning.model.AICapabilityService
import com.flownote.learning.model.AppStorage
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
import com.flownote.learning.model.SpeechSession
import com.flownote.learning.model.StorageService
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

private fun isOcrPlaceholder(text: String): Boolean = text.trim().startsWith(t("（未识别到文字"))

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

private fun currentCaptureSession(): StudySession? =
    AppState.sessions.firstOrNull { it.id == AppState.activeId } ?: AppState.sessions.firstOrNull()

private suspend fun commitCaptureNote(
    note: NoteItem,
    targetSessionId: String,
    translateEnabled: Boolean,
    targetLang: String,
    toast: (String) -> Unit,
    allowTranslate: Boolean = true
): Boolean {
    val session: StudySession? = if (targetSessionId.isEmpty()) currentCaptureSession()
    else AppState.sessions.firstOrNull { it.id == targetSessionId }
    if (session == null) return false
    val now = System.currentTimeMillis()
    val offset = Math.max(0L, now - session.createdAt)
    note.timestamp = offset
    note.createdAt = now
    session.notes.add(note)
    val saved = StorageService.saveSessionsChecked(AppState.sessions)
    if (!saved) {
        session.notes.remove(note)
        AppState.touchSessions()
        return false
    }
    AppState.touchSessions()
    AppState.refreshReviewWidget()
    // 未确认入库的采集内容只留在笔记页，确认入库后才进入资料库
    if (allowTranslate && translateEnabled && note.source != NoteSource.TRANSLATION &&
        note.text.trim().isNotEmpty() && !isOcrPlaceholder(note.text)
    ) {
        val langLabel = if (targetLang == "en") t("中→英") else t("英→中")
        AppState.scope.launch { translateCaptureText(note.text, session.id, langLabel, toast) }
    }
    return true
}

private suspend fun translateCaptureText(
    text: String, targetSessionId: String, langLabel: String, toast: (String) -> Unit
) {
    val cancelKey = "capture-translate-" + System.currentTimeMillis()
    try {
        val config = LLMConfigService.load()
        if (!LLMConfigService.isFeatureEnabled(config, "captureTranslate")) {
            toast(t("采集后自动翻译未开启（总开关或详细功能设置关闭），未生成译文"))
            return
        }
        val target = if (langLabel == t("中→英")) t("英语") else t("中文")
        val result = CloudLLMService.translate(text, target, config, cancelKey)
        if (result.ok && result.content.trim().isNotEmpty()) {
            val note = NoteItem(
                DeviceService.newId("trans-"), result.content.trim(), NoteSource.TRANSLATION,
                t("云端翻译 · ") + langLabel, 0, 0.7
            )
            note.originalText = text
            note.verify = VerifyState.DOUBT
            if (commitCaptureNote(note, targetSessionId, false, "en", toast, allowTranslate = false)) {
                toast(t("已生成译文笔记"))
            }
        } else if (!result.cancelled) {
            toast(t("翻译失败：") + result.error)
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

    // 订阅全局状态
    val sessions = AppState.sessions
    val activeId = AppState.activeId
    val lang = AppState.language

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
    val voiceActive = AppState.voiceActive
    val voiceMode = AppState.voiceMode
    val realtimeActive = voiceActive && voiceMode == "realtime"
    val recordingActive = voiceActive && voiceMode == "record"
    val imageFlowActive = busy || imagePicking || pendingCapturePath.isNotEmpty() || showCropPanel
    val handwritingActive = showHandwriting || handwritingBusy
    val photoGalleryBusy = imageFlowActive || handwritingActive

    LaunchedEffect(AppState.voiceActive, AppState.voiceMode, AppState.voicePaused) {
        if (AppState.voiceActive && AppState.voiceMode == "record") {
            while (true) {
                AppState.recordElapsedMs = AppState.recordSession?.elapsedMs() ?: AppState.recordElapsedMs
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
            if (!showHandwriting) toast(t("请先完成当前拍照、相册识别或手写保存"))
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
                toast(t("拍照失败，请重试"))
            }
        } else {
            cleanupPendingCapture()
        }
    }

    fun launchSystemCamera() {
        if (!hasSessionOrPrompt()) return
        if (busy || imagePicking || showHandwriting || handwritingBusy || showCropPanel || pendingCapturePath.isNotEmpty()) {
            if (!showCropPanel) toast(t("请先完成当前拍照、相册识别或手写批注"))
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
            toast(t("无法启动系统相机：") + (e.message ?: ""))
        }
    }

    fun markTranscribeClosed(status: String) {
        transcribeHint = if (status == "unconfigured") t("内容转写：未配置云端大模型，暂不开放")
        else t("内容转写：当前模型不支持，暂不开放")
    }

    suspend fun checkTranscribeCapability() {
        try {
            val config = LLMConfigService.load()
            if (!LLMConfigService.isFeatureEnabled(config, "audioTranscribe")) {
                var reason = t("云端转写已在「详细功能设置」中关闭")
                if (!config.enabled) reason = t("云端大模型总开关未开启")
                else if (!LLMConfigService.ready(config)) reason = t("在线大模型尚未配置好")
                transcribeHint = t("内容转写：") + reason + t("，仅使用端侧离线转写")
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
            toast(t("正在识别中，请稍候"))
            return
        }
        val targetSessionId = currentCaptureSession()?.id
        if (targetSessionId == null) {
            DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
            needSessionDialog = true
            return
        }
        busy = true
        busyText = t("正在识别文字…")
        try {
            val ocr = AICapabilityService.recognizeImage(uri)
            val recognized = ocr.success && ocr.text.trim().isNotEmpty()
            val text = if (recognized) ocr.text.trim() else t("（未识别到文字，可稍后在笔记中手动补充）")
            // 拍照识别与相册选图统一标注为「图片识别」，不再区分板书/现场拍照等来源。
            val note = NoteItem(
                DeviceService.newId("ocr-"), text, NoteSource.OCR, t("图片识别"),
                0, if (recognized) 0.9 else 0.4
            )
            note.mediaUri = uri
            note.mediaType = MediaType.IMAGE
            if (!recognized) note.verify = VerifyState.DOUBT
            if (!commitCaptureNote(note, targetSessionId, translateEnabled, targetLang, toast)) {
                DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
                return
            }
            toast(
                when {
                    recognized -> t("已识别并加入笔记")
                    ocr.success -> t("未识别到文字，已加入待补充")
                    else -> ocr.message
                }
            )
        } catch (e: CancellationException) {
            DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
            throw e
        } catch (e: Exception) {
            DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
            toast(t("图片识别失败，请重试"))
        } finally {
            busy = false
            busyText = ""
        }
    }

    suspend fun startRealtime() {
        if (AppState.voiceStarting || AppState.voiceStopping) return
        AppState.voiceStarting = true
        try {
            val targetSessionId = currentCaptureSession()?.id
            if (targetSessionId == null) {
                needSessionDialog = true
                toast(t("请先新建一个会话"))
                return
            }
            val speech = SpeechSession()
            val ok = speech.start(
                language = AppState.voiceLanguage,
                onUpdate = { text -> if (AppState.voiceSession === speech) AppState.voiceText = text },
                onError = { message ->
                    if (AppState.voiceSession == null || AppState.voiceSession === speech) {
                        AppState.voiceSession = null
                        AppState.voiceActive = false
                        AppState.voiceMode = ""
                        AppState.voicePaused = false
                        AppState.voiceText = ""
                    }
                    toast(message)
                }
            )
            if (!ok) {
                speech.cancel()
                toast(t("当前设备无法启动实时语音转写，请检查系统语音识别服务与中文/英文语言包，或改用「录音」"))
                return
            }
            AppState.voiceTargetSessionId = targetSessionId
            AppState.voiceSession = speech
            AppState.voiceMode = "realtime"
            AppState.voiceActive = true
            AppState.voicePaused = false
            AppState.voiceText = ""
        } catch (e: Exception) {
            toast(t("实时语音转写启动失败，请重试"))
        } finally {
            AppState.voiceStarting = false
        }
    }

    suspend fun startRecording() {
        if (AppState.voiceStarting || AppState.voiceStopping) return
        AppState.voiceStarting = true
        try {
            val targetSessionId = currentCaptureSession()?.id
            if (targetSessionId == null) {
                needSessionDialog = true
                toast(t("请先新建一个会话"))
                return
            }
            val session = VoiceRecordingSession()
            if (!session.start()) {
                toast(session.errorMessage().ifEmpty { t("录音启动失败，请重试") })
                return
            }
            AppState.voiceTargetSessionId = targetSessionId
            AppState.recordSession = session
            AppState.recordElapsedMs = 0L
            AppState.voiceMode = "record"
            AppState.voiceActive = true
            AppState.voicePaused = false
            AppState.voiceText = ""
        } catch (e: Exception) {
            toast(t("录音启动失败，请重试"))
        } finally {
            AppState.voiceStarting = false
        }
    }

    suspend fun stopVoice() {
        if (AppState.voiceStopping) return
        val mode = AppState.voiceMode
        AppState.voiceStopping = true
        try {
            if (mode == "record") {
                val session = AppState.recordSession
                if (session == null) {
                    AppState.voiceActive = false
                    AppState.voicePaused = false
                    AppState.voiceMode = ""
                    return
                }
                val targetSessionId = AppState.voiceTargetSessionId
                AppState.voiceTargetSessionId = ""
                val result = session.stop()
                if (AppState.recordSession === session) AppState.recordSession = null
                AppState.voiceActive = false
                AppState.voicePaused = false
                AppState.voiceMode = ""
                AppState.recordElapsedMs = 0L
                if (result == null) {
                    toast(t("录音时间过短或保存失败"))
                    return
                }
                val note = NoteItem(
                    DeviceService.newId("rec-"), "", NoteSource.RECORDING,
                    t("现场录音 · ") + formatRecordDuration(result.durationMs), 0, 0.95
                )
                note.mediaUri = result.filePath
                note.mediaType = MediaType.AUDIO
                // 纯录音不自动翻译；后续在笔记页可播放、暂停，并按需点击「大模型转写」
                val committed = commitCaptureNote(note, targetSessionId, false, targetLang, toast, allowTranslate = false)
                if (committed) {
                    toast(t("录音已保存并加入笔记，可在笔记页播放或转写为文字"))
                } else {
                    DeviceService.removeSandboxFile(result.filePath)
                    toast(t("目标会话已删除，录音未保存"))
                }
                return
            }
            val speech = AppState.voiceSession
            if (speech == null) {
                AppState.voiceActive = false
                AppState.voicePaused = false
                AppState.voiceMode = ""
                return
            }
            val targetSessionId = AppState.voiceTargetSessionId
            AppState.voiceTargetSessionId = ""
            val text = speech.stop()
            if (AppState.voiceSession === speech) AppState.voiceSession = null
            AppState.voiceActive = false
            AppState.voicePaused = false
            AppState.voiceMode = ""
            if (text.trim().isEmpty()) {
                toast(t("未识别到语音内容"))
                AppState.voiceText = ""
                return
            }
            val sourceRef = if (speech.usedSystemFallback()) t("实时语音转写 · 系统识别")
            else t("实时语音转写 · 端侧识别")
            val note = NoteItem(
                DeviceService.newId("asr-"), text.trim(), NoteSource.AUDIO,
                sourceRef, 0, 0.92
            )
            val committed = commitCaptureNote(note, targetSessionId, translateEnabled, targetLang, toast)
            AppState.voiceText = ""
            if (committed) toast(t("语音已转写并加入笔记"))
            else toast(t("目标会话已删除，语音结果未保存"))
        } catch (e: Exception) {
            AppState.voiceSession = null
            try {
                AppState.recordSession?.cancel()
            } catch (ignored: Exception) {
            }
            AppState.recordSession = null
            AppState.voiceActive = false
            AppState.voicePaused = false
            AppState.voiceMode = ""
            AppState.voiceText = ""
            AppState.recordElapsedMs = 0L
            toast(t("停止语音采集失败，请重试"))
        } finally {
            AppState.voiceStopping = false
        }
    }

    fun toggleVoicePause() {
        AppState.scope.launch {
            try {
                if (AppState.voiceMode == "record") {
                    val session = AppState.recordSession ?: return@launch
                    if (AppState.voicePaused) {
                        if (session.resume()) {
                            AppState.voicePaused = false
                            AppState.recordElapsedMs = session.elapsedMs()
                        } else {
                            toast(t("继续录音失败，请重试"))
                        }
                    } else {
                        if (session.pause()) {
                            AppState.voicePaused = true
                            AppState.recordElapsedMs = session.elapsedMs()
                        } else {
                            toast(t("暂停录音失败，请重试"))
                        }
                    }
                } else {
                    val speech = AppState.voiceSession ?: return@launch
                    if (AppState.voicePaused) {
                        if (speech.resume()) AppState.voicePaused = false
                        else toast(t("继续语音识别失败，请重试"))
                    } else {
                        if (speech.pause()) AppState.voicePaused = true
                        else toast(t("暂停语音识别失败，请重试"))
                    }
                }
            } catch (e: Exception) {
                toast(t("操作失败，请重试"))
            }
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val mode = pendingVoiceMode
        pendingVoiceMode = ""
        if (!granted) toast(t("未获得通知权限，后台语音采集的常驻通知可能无法显示"))
        if (mode.isNotEmpty()) {
            AppState.scope.launch { if (mode == "record") startRecording() else startRealtime() }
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
                AppState.scope.launch { if (mode == "record") startRecording() else startRealtime() }
            }
        } else {
            AppState.scope.launch { if (mode == "record") startRecording() else startRealtime() }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val mode = pendingVoiceMode
        pendingVoiceMode = ""
        if (!granted) {
            toast(t("未获得麦克风权限"))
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
        if (AppState.voiceStarting || AppState.voiceStopping) return
        if (AppState.voiceActive) {
            if (AppState.voiceMode == "realtime") {
                AppState.scope.launch { stopVoice() }
            } else {
                toast(t("请先结束录音再开启实时语音转写"))
            }
            return
        }
        if (AppState.voiceMode.isNotEmpty()) return
        requestVoiceStart("realtime")
    }

    fun toggleRecording() {
        if (!hasSessionOrPrompt()) return
        if (AppState.voiceStarting || AppState.voiceStopping) return
        if (AppState.voiceActive) {
            if (AppState.voiceMode == "record") {
                AppState.scope.launch { stopVoice() }
            } else {
                toast(t("请先结束实时语音转写再开始录音"))
            }
            return
        }
        if (AppState.voiceMode.isNotEmpty()) return
        requestVoiceStart("record")
    }

    fun handlePickedImage(uri: Uri) {
        if (!hasSessionOrPrompt()) {
            imagePicking = false
            return
        }
        if (busy || showHandwriting || handwritingBusy || showCropPanel || pendingCapturePath.isNotEmpty()) {
            imagePicking = false
            toast(t("请先完成当前拍照、相册识别或手写批注"))
            return
        }
        imagePicking = true
        busy = true
        busyText = t("正在选择图片…")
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
                toast(t("图片保存失败，请重试"))
            }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) handlePickedImage(uri) else imagePicking = false
    }

    fun launchGalleryPicker() {
        if (!hasSessionOrPrompt()) return
        if (busy || imagePicking || showHandwriting || handwritingBusy || showCropPanel || pendingCapturePath.isNotEmpty()) {
            toast(t("请先完成当前拍照、相册识别或手写批注"))
            return
        }
        imagePicking = true
        try {
            galleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (e: Exception) {
            imagePicking = false
            toast(t("无法启动相册选图：") + (e.message ?: ""))
        }
    }

    fun handleDocPicked(uri: Uri) {
        if (!hasSessionOrPrompt()) return
        scope.launch {
            importBusy = true
            importBusyText = t("正在解析文档…")
            var sandboxPath = ""
            try {
                val fileName = DeviceService.fileNameFromUri(context, uri.toString())
                val suffix = DeviceService.fileSuffix(fileName)
                if (suffix != "pdf" && suffix != "docx" && suffix != "pptx") {
                    toast(t("仅支持 PDF / Word / PPT 文档"))
                    return@launch
                }
                val targetSessionId = currentCaptureSession()?.id
                if (targetSessionId == null) {
                    needSessionDialog = true
                    return@launch
                }
                sandboxPath = try {
                    withContext(Dispatchers.IO) { DeviceService.copyUriToSandbox(context, uri.toString(), ".$suffix") }
                } catch (e: Exception) {
                    toast(t("读取文件失败"))
                    return@launch
                }
                val result = withContext(Dispatchers.IO) { DocumentParseService.parse(sandboxPath, suffix) }
                if (result.success && result.text.trim().isNotEmpty()) {
                    var text = result.text.trim()
                    if (text.length > 3000) text = text.take(3000) + t("\n…（内容过长已截断，完整内容见原始文件）")
                    val note = NoteItem(
                        DeviceService.newId("doc-"), text, NoteSource.DOCUMENT,
                        t("导入文档 · ") + fileName + t(" · 端侧解析"), 0, 0.85
                    )
                    note.mediaUri = sandboxPath
                    note.mediaType = MediaType.DOCUMENT
                    if (!commitCaptureNote(note, targetSessionId, translateEnabled, targetLang, toast)) {
                        DeviceService.removeSandboxFile(sandboxPath)
                        return@launch
                    }
                    toast(result.message + t("，已加入笔记"))
                } else if (suffix == "pdf") {
                    DeviceService.removeSandboxFile(sandboxPath)
                    infoDialog = Pair(t("PDF 识别失败"), result.message)
                } else {
                    DeviceService.removeSandboxFile(sandboxPath)
                    toast(result.message)
                }
            } catch (e: CancellationException) {
                if (sandboxPath.isNotEmpty()) DeviceService.removeSandboxFile(sandboxPath)
                throw e
            } catch (e: Exception) {
                toast(t("文档解析失败，请重试"))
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
            importBusyText = t("正在读取媒体信息…")
            var sandboxPathForCleanup = ""
            try {
                if (!capChecked) {
                    capChecked = true
                    scope.launch { checkTranscribeCapability() }
                }
                val fileName = DeviceService.fileNameFromUri(context, uri.toString())
                val suffix = DeviceService.fileSuffix(fileName)
                val isAudio = suffix == "mp3" || suffix == "m4a" || suffix == "wav" || suffix == "aac" || suffix == "flac"
                val targetSessionId = currentCaptureSession()?.id
                if (targetSessionId == null) {
                    needSessionDialog = true
                    return@launch
                }
                val sandboxPath = try {
                    withContext(Dispatchers.IO) { DeviceService.copyUriToSandbox(context, uri.toString(), ".$suffix") }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(t("读取文件失败"))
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
                    t("导入音视频 · ") + fileName, 0, 0.9
                )
                note.mediaUri = sandboxPath
                note.mediaType = if (isAudio) MediaType.AUDIO else MediaType.VIDEO
                if (!commitCaptureNote(note, targetSessionId, translateEnabled, targetLang, toast)) {
                    DeviceService.removeSandboxFile(sandboxPath)
                    toast(t("操作失败，请重试"))
                    return@launch
                }
                // Android 无内置离线文件转写：音频/视频内容转写统一走在线大模型 /audio/transcriptions
                val offlineReason = if (isAudio) t("Android 无内置离线文件转写，将使用在线大模型转写") else ""
                importBusyText = t("正在检测云端转写能力…")
                val transKey = "capture-transcribe-" + System.currentTimeMillis()
                val config = LLMConfigService.load()
                if (!LLMConfigService.isFeatureEnabled(config, "audioTranscribe")) {
                    var featureReason = t("已在「详细功能设置」中关闭")
                    if (!config.enabled) featureReason = t("云端大模型总开关未开启")
                    else if (!LLMConfigService.ready(config)) featureReason = t("在线大模型尚未配置好")
                    val hint = if (isAudio) {
                        t("云端转写") + featureReason + t("，仅使用端侧离线转写") +
                            (if (offlineReason.isNotEmpty()) t("（端侧离线转写不可用：") + offlineReason + "）" else "")
                    } else {
                        t("云端视频内容转写") + featureReason + t("，仅保留媒体信息")
                    }
                    toast(hint)
                    return@launch
                }
                val cap = CloudLLMService.probeAudioSupport(config, transKey)
                if (cap.status == "unconfigured" || cap.status == "unsupported") {
                    markTranscribeClosed(cap.status)
                    val kindLabel = if (isAudio) t("音频") else t("视频")
                    val reason = if (cap.status == "unconfigured") {
                        t("尚未开启或未完整配置云端大模型（") + cap.detail + "）。"
                    } else {
                        t("当前接入的大模型服务不支持音频转写接口（") + cap.detail + "）。"
                    }
                    val localHint = if (offlineReason.isNotEmpty()) t("端侧离线转写不可用：") + offlineReason + "。" else ""
                    infoDialog = Pair(
                        t("内容转写暂不开放"),
                        localHint + reason + t("暂不开放") + kindLabel + t("内容转写，已仅保留媒体信息。")
                    )
                    return@launch
                }
                if (cap.status == "auth_error") {
                    toast(cap.detail + t("，无法转写（已保留媒体信息）"))
                    return@launch
                }
                transcribeHint = ""
                importBusyText = if (isAudio) t("正在云端转写音频…") else t("正在云端转写视频内容…")
                val trans = CloudLLMService.transcribeAudio(sandboxPath, config, transKey)
                if (trans.ok && trans.content.trim().isNotEmpty()) {
                    val transNote = NoteItem(
                        DeviceService.newId("media-asr-"), trans.content.trim(),
                        if (isAudio) NoteSource.AUDIO else NoteSource.MEDIA,
                        (if (isAudio) t("音频转写 · 云端生成 · ") else t("视频内容转写 · 云端生成 · ")) + fileName,
                        0, 0.7
                    )
                    transNote.mediaUri = sandboxPath
                    transNote.mediaType = if (isAudio) MediaType.AUDIO else MediaType.VIDEO
                    transNote.verify = VerifyState.DOUBT
                    if (commitCaptureNote(transNote, targetSessionId, translateEnabled, targetLang, toast)) {
                        toast((if (isAudio) t("音频") else t("视频")) + t("内容已转写并加入笔记"))
                    } else {
                        toast(t("操作失败，请重试"))
                    }
                } else if (trans.statusCode == 404 || trans.statusCode == 405 || trans.statusCode == 501) {
                    CloudLLMService.markAudioUnsupported(config, trans.error)
                    markTranscribeClosed("unsupported")
                    infoDialog = Pair(
                        t("内容转写暂不开放"),
                        t("当前接入的大模型服务不支持音频转写接口（") + trans.error + "）。" +
                            t("暂不开放内容转写，已仅保留媒体信息。")
                    )
                } else if (!trans.cancelled) {
                    toast((if (isAudio) t("音频") else t("视频")) + t("转写失败：") + trans.error + t("（已保留媒体信息）"))
                }
            } catch (e: CancellationException) {
                if (sandboxPathForCleanup.isNotEmpty()) DeviceService.removeSandboxFile(sandboxPathForCleanup)
                throw e
            } catch (e: Exception) {
                toast(t("导入音视频失败，请重试"))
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
            toast(t("请填写会话名称"))
            return
        }
        sessionBusy = true
        AppState.scope.launch {
            try {
                val now = System.currentTimeMillis()
                val created = StudySession(
                    "s_" + now + "_" + (0..999).random(), title, newSessionCourse.trim(), now,
                    AppState.localDeviceName()
                )
                created.scene = SceneUtil.normalize(newSessionScene)
                val prevSessions = AppState.sessions
                val prevActive = AppState.activeId
                AppState.updateSessions(listOf(created) + prevSessions)
                AppState.updateActiveId(created.id)
                val saved = StorageService.saveSessionsChecked(AppState.sessions)
                if (!saved) {
                    AppState.updateSessions(prevSessions)
                    AppState.updateActiveId(prevActive)
                    toast(t("操作失败，请重试"))
                    return@launch
                }
                ProfileSnapshotStore.refresh(AppState.sessions)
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
            toast(t("会话名称不能为空"))
            return
        }
        sessionBusy = true
        AppState.scope.launch {
            try {
                var prevTitle = ""
                var prevCourse = ""
                var prevScene = StudyScene.IN_CLASS
                var changed = false
                for (s in AppState.sessions) {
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
                    toast(t("操作失败，请重试"))
                    return@launch
                }
                AppState.touchSessions()
                val saved = StorageService.saveSessionsChecked(AppState.sessions)
                if (!saved) {
                    for (s in AppState.sessions) {
                        if (s.id == activeId) {
                            s.title = prevTitle
                            s.course = prevCourse
                            s.scene = prevScene
                            break
                        }
                    }
                    AppState.touchSessions()
                    toast(t("操作失败，请重试"))
                    return@launch
                }
                ProfileSnapshotStore.refresh(AppState.sessions)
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
        AppState.scope.launch {
            try {
                val noteIds = target.notes.map { it.id }
                val mediaUris = target.notes
                    .filter { it.mediaUri.isNotEmpty() && it.mediaType != MediaType.NONE }
                    .map { it.mediaUri }
                val prevSessions = AppState.sessions
                val prevActive = AppState.activeId
                val confirmedBackups = noteIds.associateWith { ConfirmedNoteStore.get(it) }
                val materialBackups = noteIds.associateWith { MaterialStore.snapshot(it) }
                val next = AppState.sessions.filter { it.id != target.id }
                AppState.updateSessions(next)
                AppState.updateActiveId(next.firstOrNull()?.id ?: "")
                var allOk = StorageService.saveSessionsChecked(AppState.sessions)
                if (allOk) {
                    for (id in noteIds) {
                        if (!ConfirmedNoteStore.remove(id)) allOk = false
                    }
                    if (!MaterialStore.removeMany(noteIds)) allOk = false
                }
                if (!allOk) {
                    StorageService.saveSessionsChecked(prevSessions)
                    for (id in noteIds) {
                        val record = confirmedBackups[id]
                        if (record != null) ConfirmedNoteStore.restore(record) else ConfirmedNoteStore.remove(id)
                        val snapshot = materialBackups[id]
                        if (snapshot != null) MaterialStore.restoreSnapshot(id, snapshot)
                    }
                    AppState.updateSessions(prevSessions)
                    AppState.updateActiveId(prevActive)
                    toast(t("操作失败，请重试"))
                    return@launch
                }
                if (AppState.voiceActive && AppState.voiceTargetSessionId == target.id) {
                    AppState.voiceSession?.let { AppState.scope.launch { it.cancel() } }
                    try {
                        AppState.recordSession?.cancel()
                    } catch (e: Exception) {
                    }
                    AppState.voiceSession = null
                    AppState.recordSession = null
                    AppState.voiceActive = false
                    AppState.voicePaused = false
                    AppState.voiceMode = ""
                    AppState.voiceText = ""
                    AppState.recordElapsedMs = 0L
                    AppState.voiceTargetSessionId = ""
                    try {
                        com.flownote.learning.model.VoiceCaptureService.stop(context.applicationContext)
                    } catch (e: Exception) {
                    }
                }
                ReviewScheduler.purgeNoteStates(noteIds)
                for (uri in mediaUris) {
                    var stillUsed = AppState.sessions.any { s -> s.notes.any { it.mediaUri == uri } }
                    if (!stillUsed) stillUsed = MaterialStore.all().any { it.mediaUri == uri }
                    if (!stillUsed) DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
                }
                ProfileSnapshotStore.refresh(AppState.sessions)
                AppState.refreshReviewWidget()
                showSessionSheet = false
                toast(t("会话已删除"))
            } finally {
                sessionBusy = false
            }
        }
    }

    fun openNoteFromCapture(note: NoteItem) {
        val s = session ?: return
        if (AppState.activeId != s.id) AppState.updateActiveId(s.id)
        AppState.requestOpenNote(note.id)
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
                                t("切换会话"),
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
                                                    AppState.updateActiveId(s.id)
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
                                                            SceneUtil.label(s.scene) + " · " + s.noteCount() + t(" 条笔记"),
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
                                        text = { Text(t("新建会话")) },
                                        shape = MenuDefaults.itemShape(0, actionCount).shape,
                                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) }
                                    )
                                    if (hasSessions) {
                                        DropdownMenuItem(
                                            onClick = {
                                                sessionMenuOpen = false
                                                openEditSession()
                                            },
                                            text = { Text(t("编辑当前会话")) },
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
                        CaptureStat(t("采集"), currentSession.noteCount(), c.text, 0.20f)
                        CaptureStat(t("待确认"), currentSession.doubtCount(), c.warning, 0.20f)
                        CaptureStat(t("图片"), currentSession.notes.count { it.mediaType == MediaType.IMAGE }, c.accent, 0.20f)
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
                            t("还没有学习会话"),
                            style = MaterialTheme.typography.titleMedium,
                            color = c.text,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                        Text(
                            t("请先手动新建一个学习会话，再开始拍照、语音、手写或导入资料。"),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textSecondary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        FlowButton(
                            t("新建会话"),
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
                            targetState = if (busy) busyText else t("拍照识别"),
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
                                contentDescription = t("更多采集方式"),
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
                                    text = { Text(t("相册选图")) },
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
                    if (realtimeActive) t("结束转写") else t("实时语音转写"),
                    realtimeActive, !recordingActive,
                    Modifier.weight(1f)
                ) { haptics.toggle(); toggleRealtime() }
                Spacer(Modifier.width(8.dp))
                CaptureTile(
                    if (recordingActive) Icons.Rounded.Stop else Icons.Rounded.AudioFile,
                    if (recordingActive) t("结束录音") else t("录音"),
                    recordingActive, !realtimeActive,
                    Modifier.weight(1f)
                ) { haptics.toggle(); toggleRecording() }
                Spacer(Modifier.width(8.dp))
                CaptureTile(
                    Icons.Rounded.Edit,
                    t("手写批注"),
                    false,
                    !imageFlowActive && !handwritingBusy,
                    Modifier.weight(1f)
                ) { openHandwritingBoard() }
            }
            Spacer(Modifier.height(8.dp))

            // 实时语音转写语言：原生 SingleChoiceSegmentedButtonRow，支持中文 / 英文
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Text(
                    t("实时语音转写语言"),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.textSecondary,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                FlowSegmented(
                    options = listOf(t("中文") to "zh-CN", t("英语") to "en-US"),
                    selected = AppState.voiceLanguage,
                    enabled = !realtimeActive && !recordingActive,
                    onSelect = { value ->
                        if (AppState.voiceActive) toast(t("请先结束当前实时语音转写再切换语言"))
                        else AppState.voiceLanguage = value
                    }
                )
            }

            VoiceCapturePanel(onTogglePause = { toggleVoicePause() })
            RecordingCapturePanel(onTogglePause = { toggleVoicePause() })

            // 采集后翻译
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(t("采集后翻译"), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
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
                            options = listOf(t("中→英") to "en", t("英→中") to "zh"),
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
                        Text(t("课下导入"), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                        if (importBusy) {
                            Text(importBusyText, style = MaterialTheme.typography.labelSmall, color = c.primary)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        FlowButton(
                            t("导入文档"),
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
                            t("导入音视频"),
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
                    Text(t("记下没听懂的点"), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                    Text((currentSession?.doubtCount() ?: 0).toString() + t(" 条待确认"), style = MaterialTheme.typography.labelSmall, color = c.warning)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    val doubtFieldModifier = Modifier.weight(1f)
                    StateScoped({ doubtText }) { doubtValue ->
                        FlowTextField(
                            value = doubtValue, onValueChange = { doubtText = it },
                            placeholder = t("例如：为什么取极限？"),
                            modifier = doubtFieldModifier, minHeight = 40.dp, fontSize = 12
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    FlowButton(
                        t("标记存疑"),
                        {
                            if (hasSessionOrPrompt()) {
                                scope.launch {
                                    val text = doubtText.trim()
                                    if (text.isEmpty()) {
                                        toast(t("请先写下没听懂的地方"))
                                        return@launch
                                    }
                                    val targetSessionId = currentCaptureSession()?.id
                                    if (targetSessionId == null) {
                                        needSessionDialog = true
                                        return@launch
                                    }
                                    val note = NoteItem(DeviceService.newId("doubt-"), text, NoteSource.MANUAL, t("手动存疑"), 0, 0.5)
                                    note.verify = VerifyState.DOUBT
                                    if (!commitCaptureNote(note, targetSessionId, translateEnabled, targetLang, toast)) {
                                        toast(t("操作失败，请重试"))
                                        return@launch
                                    }
                                    doubtText = ""
                                    toast(t("已标记存疑，将在笔记中高亮"))
                                }
                            }
                        },
                        height = 40.dp, bg = c.warning, fg = c.onWarning
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            // 最近采集：点击跳转到笔记页对应记录，长按可移除这条采集记录（不删除笔记）
            val visibleCaptureNotes = currentSession?.notes?.filter { !AppState.captureHiddenIds.contains(it.id) }.orEmpty()
            if (visibleCaptureNotes.isNotEmpty()) {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Text(t("最近采集"), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                        FlowButton(
                            t("全部 →"), onGoNotes, bg = c.primaryLight, fg = c.onPrimaryLight,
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
                                    onClickLabel = t("查看笔记"),
                                    onLongClickLabel = t("从最近采集移除"),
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
                        t("点击跳转笔记 · 长按移除记录"),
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
        fabBridge.voiceActive = AppState.voiceActive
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
                    if (sessionSheetEdit) t("编辑当前会话") else t("新建会话"),
                    style = MaterialTheme.typography.titleMedium,
                    color = c.text,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                Text(t("会话名称"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                if (sessionSheetEdit) {
                    FlowTextField(
                        value = editSessionTitle, onValueChange = { editSessionTitle = it },
                        placeholder = t("会话名称，如：高等数学·第3讲"), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(t("课程（可选）"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                    FlowTextField(
                        value = editSessionCourse, onValueChange = { editSessionCourse = it },
                        placeholder = t("例如：高等数学"), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(t("场景"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 6.dp))
                    FlowSegmented(
                        options = listOf(t("课堂") to StudyScene.IN_CLASS, t("课下") to StudyScene.AFTER_CLASS),
                        selected = editSessionScene,
                        onSelect = { editSessionScene = it }
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        FlowButton(
                            t("保存修改"), { saveEditSession() }, modifier = Modifier.weight(1f), height = 42.dp,
                            bold = true, enabled = !sessionBusy
                        )
                        Spacer(Modifier.width(8.dp))
                        FlowButton(
                            t("删除会话"), { deleteSessionConfirm = true }, modifier = Modifier.weight(1f), height = 42.dp,
                            bg = c.dangerLight, fg = c.onDangerLight, enabled = !sessionBusy
                        )
                    }
                } else {
                    FlowTextField(
                        value = newSessionTitle, onValueChange = { newSessionTitle = it },
                        placeholder = t("会话名称，如：高等数学·第3讲"), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(t("课程（可选）"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                    FlowTextField(
                        value = newSessionCourse, onValueChange = { newSessionCourse = it },
                        placeholder = t("例如：高等数学"), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(t("场景"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 6.dp))
                    FlowSegmented(
                        options = listOf(t("课堂") to StudyScene.IN_CLASS, t("课下") to StudyScene.AFTER_CLASS),
                        selected = newSessionScene,
                        onSelect = { newSessionScene = it }
                    )
                    Spacer(Modifier.height(14.dp))
                    FlowButton(
                        if (sessionBusy) t("处理中…") else t("创建并切换"),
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
                title = t("删除会话"),
                message = t("将删除当前会话「") + target.title + t("」及其中 ") + target.notes.size +
                    t(" 条笔记，并同步移除入库记录与资料库镜像，不可恢复。确定删除吗？"),
                confirmText = t("删除"),
                onConfirm = {
                    deleteSessionConfirm = false
                    deleteCurrentSession()
                },
                onDismiss = { deleteSessionConfirm = false },
                dismissText = t("取消"),
                danger = true
            )
        }
    }

    if (needSessionDialog) {
        FlowDialog(
            title = t("请先新建一个会话"),
            message = t("当前还没有学习会话，请先手动新建一个会话后再开始采集。"),
            confirmText = t("确定"),
            onConfirm = {
                needSessionDialog = false
                openCreateSession()
            },
            onDismiss = { needSessionDialog = false },
            dismissText = t("取消")
        )
    }

    captureDeleteTarget?.let { note ->
        FlowDialog(
            title = t("移除采集记录"),
            message = t("仅从最近采集移除，不会删除笔记。确定移除吗？"),
            confirmText = t("移除"),
            onConfirm = {
                captureDeleteTarget = null
                AppState.hideCaptureRecord(note.id)
                toast(t("已从最近采集移除，笔记仍保留"))
            },
            onDismiss = { captureDeleteTarget = null },
            dismissText = t("取消")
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
                        val targetSessionId = currentCaptureSession()?.id
                        if (targetSessionId == null) {
                            DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
                            needSessionDialog = true
                            return@launch
                        }
                        val noteId = DeviceService.newId("hw-")
                        val createdText = formatDateTime(System.currentTimeMillis())
                        val note = NoteItem(noteId, t("手写笔记 ") + createdText, NoteSource.HANDWRITING, t("手写批注"), 0, 0.95)
                        note.mediaUri = uri
                        note.mediaType = MediaType.IMAGE
                        if (!commitCaptureNote(note, targetSessionId, translateEnabled, targetLang, toast)) {
                            DeviceService.removeSandboxMedia(uri, context.filesDir.absolutePath)
                            toast(t("操作失败，请重试"))
                            return@launch
                        }
                        toast(t("手写笔记已加入笔记，确认入库后进入资料库"))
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
        Text(t("创建时间"), style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp))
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
    val voiceScroll = rememberScrollState()
    val voiceActive = AppState.voiceActive && AppState.voiceMode == "realtime"
    LaunchedEffect(AppState.voiceText, voiceActive) {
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
                    if (AppState.voicePaused) {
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
                        if (AppState.voicePaused) t("已暂停，点击继续") else t("正在实时转写，识别文字实时显示"),
                        style = MaterialTheme.typography.labelMedium,
                        color = c.primary,
                        modifier = Modifier.padding(start = 8.dp).weight(1f)
                    )
                    FlowButton(
                        if (AppState.voicePaused) t("继续") else t("暂停"),
                        onTogglePause,
                        height = 32.dp, fontSize = 11, horizontalPadding = 10.dp,
                        bg = c.card, fg = c.primary,
                        icon = if (AppState.voicePaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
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
                    val voiceText = AppState.voiceText
                    Text(
                        if (voiceText.isNotEmpty()) voiceText else t("识别出的文字会实时显示"),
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
    val recording = AppState.voiceActive && AppState.voiceMode == "record"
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
                    if (AppState.voicePaused) {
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
                            if (AppState.voicePaused) t("录音已暂停") else t("正在录音"),
                            style = MaterialTheme.typography.labelMedium,
                            color = c.primary
                        )
                        Text(
                            formatRecordDuration(AppState.recordElapsedMs),
                            style = MaterialTheme.typography.titleMedium,
                            color = c.text
                        )
                    }
                    FlowButton(
                        if (AppState.voicePaused) t("继续") else t("暂停"),
                        onTogglePause,
                        height = 32.dp, fontSize = 11, horizontalPadding = 10.dp,
                        bg = c.card, fg = c.primary,
                        icon = if (AppState.voicePaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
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
                    contentDescription = t("快捷采集"),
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
            text = { Text(t("拍照识别")) }
        )
        FloatingActionButtonMenuItem(
            onClick = {
                onExpandedChange(false)
                haptics.tick()
                onGallery()
            },
            icon = { Icon(Icons.Rounded.PhotoLibrary, contentDescription = null) },
            text = { Text(t("相册选图")) }
        )
        FloatingActionButtonMenuItem(
            onClick = {
                onExpandedChange(false)
                haptics.toggle()
                onRealtime()
            },
            icon = { Icon(if (realtimeActive) Icons.Rounded.Stop else Icons.Rounded.Mic, contentDescription = null) },
            text = { Text(if (realtimeActive) t("结束转写") else t("实时语音转写")) }
        )
        FloatingActionButtonMenuItem(
            onClick = {
                onExpandedChange(false)
                haptics.toggle()
                onRecord()
            },
            icon = { Icon(if (recordingActive) Icons.Rounded.Stop else Icons.Rounded.AudioFile, contentDescription = null) },
            text = { Text(if (recordingActive) t("结束录音") else t("录音")) }
        )
        FloatingActionButtonMenuItem(
            onClick = {
                onExpandedChange(false)
                haptics.tick()
                onHandwriting()
            },
            icon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
            text = { Text(t("手写批注")) }
        )
    }
}
