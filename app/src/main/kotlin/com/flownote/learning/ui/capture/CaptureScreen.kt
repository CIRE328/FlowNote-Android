package com.flownote.learning.ui.capture

import com.flownote.learning.di.AppContainer
import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.R
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.t
import com.flownote.learning.ui.BottomSheetBox
import com.flownote.learning.ui.FlowButton
import com.flownote.learning.ui.FlowDialog
import com.flownote.learning.ui.FlowSegmented
import com.flownote.learning.ui.FlowTextField
import com.flownote.learning.ui.FullScreenDialog
import com.flownote.learning.ui.HandwritingBoard
import com.flownote.learning.ui.InfoDialog
import com.flownote.learning.ui.PhotoCropPanel
import com.flownote.learning.ui.flowColors
import com.flownote.learning.ui.rememberFlowHaptics
import com.flownote.learning.ui.rememberToast
import com.flownote.learning.vm.CaptureViewModel
import java.io.File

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

/**
 * 采集屏有状态入口：订阅 [CaptureViewModel.captureUiState] 与语音流，把用户操作转成 [CaptureAction]。
 *
 * 业务判断与业务协程（语音状态机、OCR、文档 / 媒体导入、转写、会话管理）都在 ViewModel 里；
 * 这里保留的只有界面层职责：相机 / 相册 / 文档 / 音视频选择器、运行时权限、裁剪与手写全屏弹层、草稿态回写。
 */
@Composable
fun CaptureScreen(
    onGoNotes: () -> Unit,
    fabBridge: CaptureFabBridge,
    handwritingOpen: Boolean = false,
    onOpenHandwriting: () -> Unit = {}
) {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()

    val vm: CaptureViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val state by vm.captureUiState.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val activeId by vm.activeId.collectAsStateWithLifecycle()
    val voiceActive by vm.voiceActive.collectAsStateWithLifecycle()
    val voiceMode by vm.voiceMode.collectAsStateWithLifecycle()
    val voicePaused by vm.voicePaused.collectAsStateWithLifecycle()
    val voiceText by vm.voiceText.collectAsStateWithLifecycle()
    val voiceLanguage by vm.voiceLanguage.collectAsStateWithLifecycle()
    val recordElapsedMs by vm.recordElapsedMs.collectAsStateWithLifecycle()
    val captureHiddenIds by vm.captureHiddenIds.collectAsStateWithLifecycle()

    val draft = rememberCaptureDraftState()
    val session = sessions.firstOrNull { it.id == activeId } ?: sessions.firstOrNull()
    val onAction: (CaptureAction) -> Unit = { vm.onAction(it) }

    val realtimeActive = voiceActive && voiceMode == "realtime"
    val recordingActive = voiceActive && voiceMode == "record"
    val photoGalleryBusy = state.busy || state.imagePicking || draft.pendingCapturePath.isNotEmpty() ||
        draft.showCropPanel || handwritingOpen || state.handwritingBusy

    var pendingVoiceMode by remember { mutableStateOf("") }

    // 没有任何学习会话时，不自动创建占位会话：拦截采集并引导手动新建。
    fun hasSessionOrPrompt(): Boolean {
        if (session == null) {
            draft.needSessionDialog = true
            return false
        }
        return true
    }

    fun openHandwritingBoard() {
        if (!hasSessionOrPrompt()) return
        if (state.busy || state.imagePicking || draft.showCropPanel || draft.pendingCapturePath.isNotEmpty() ||
            state.handwritingBusy || handwritingOpen
        ) {
            if (!handwritingOpen) toast(t(R.string.capture_finish_the_current_photo_gallery))
            return
        }
        onOpenHandwriting()
    }

    fun cleanupPendingCapture() {
        val path = draft.pendingCapturePath
        if (path.isNotEmpty()) {
            try {
                File(path).delete()
            } catch (e: Exception) {
                FlowLog.w("CaptureScreen", "swallowed exception", e)
            }
        }
        draft.pendingCapturePath = ""
    }

    // 直接调起系统相机（ACTION_IMAGE_CAPTURE + FileProvider 输出 URI），不再内置相机预览界面
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val path = draft.pendingCapturePath
            val file = if (path.isNotEmpty()) File(path) else null
            if (file != null && file.exists() && file.length() > 0L) {
                draft.cropDialogPath = draft.pendingCapturePath
                draft.showCropPanel = true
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
        if (state.busy || state.imagePicking || handwritingOpen || state.handwritingBusy ||
            draft.showCropPanel || draft.pendingCapturePath.isNotEmpty()
        ) {
            if (!draft.showCropPanel) toast(t(R.string.capture_finish_the_current_photo_gallery_2))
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
            draft.pendingCapturePath = file.absolutePath
            cameraLauncher.launch(intent)
        } catch (e: Exception) {
            cleanupPendingCapture()
            toast(t(R.string.capture_unable_to_launch_the_system_camera) + (e.message ?: ""))
        }
    }

    // ===== 语音采集权限：麦克风 → 通知权限（Android 13+）→ 交给 ViewModel 启动 =====
    val notifPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val mode = pendingVoiceMode
        pendingVoiceMode = ""
        if (!granted) toast(t(R.string.capture_notification_permission_not_granted))
        if (mode.isNotEmpty()) {
            onAction(CaptureAction.StartVoice(mode))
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
                onAction(CaptureAction.StartVoice(mode))
            }
        } else {
            onAction(CaptureAction.StartVoice(mode))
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
        if (voiceActive) {
            if (voiceMode == "realtime") {
                onAction(CaptureAction.StopVoice)
            } else {
                toast(t(R.string.capture_finish_recording_before_starting_live))
            }
            return
        }
        if (voiceMode.isNotEmpty()) return
        requestVoiceStart("realtime")
    }

    fun toggleRecording() {
        if (!hasSessionOrPrompt()) return
        if (vm.voiceStarting || vm.voiceStopping) return
        if (voiceActive) {
            if (voiceMode == "record") {
                onAction(CaptureAction.StopVoice)
            } else {
                toast(t(R.string.capture_finish_live_transcription_before))
            }
            return
        }
        if (voiceMode.isNotEmpty()) return
        requestVoiceStart("record")
    }

    // ===== 相册 / 文档 / 音视频选择器 =====
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) {
            onAction(CaptureAction.SetImagePicking(false))
            return@rememberLauncherForActivityResult
        }
        if (!hasSessionOrPrompt()) {
            onAction(CaptureAction.SetImagePicking(false))
            return@rememberLauncherForActivityResult
        }
        if (state.busy || handwritingOpen || state.handwritingBusy || draft.showCropPanel ||
            draft.pendingCapturePath.isNotEmpty()
        ) {
            onAction(CaptureAction.SetImagePicking(false))
            toast(t(R.string.capture_finish_the_current_photo_gallery_2))
            return@rememberLauncherForActivityResult
        }
        onAction(CaptureAction.PickedImage(context, uri.toString()))
    }

    fun launchGalleryPicker() {
        if (!hasSessionOrPrompt()) return
        if (state.busy || state.imagePicking || handwritingOpen || state.handwritingBusy ||
            draft.showCropPanel || draft.pendingCapturePath.isNotEmpty()
        ) {
            toast(t(R.string.capture_finish_the_current_photo_gallery_2))
            return
        }
        onAction(CaptureAction.SetImagePicking(true))
        try {
            galleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (e: Exception) {
            onAction(CaptureAction.SetImagePicking(false))
            toast(t(R.string.capture_unable_to_launch_gallery_picker) + (e.message ?: ""))
        }
    }

    val docLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && hasSessionOrPrompt()) onAction(CaptureAction.DocumentPicked(context, uri.toString()))
    }

    val mediaLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && hasSessionOrPrompt()) onAction(CaptureAction.MediaPicked(context, uri.toString()))
    }

    fun openCreateSession() {
        draft.newSessionTitle = ""
        draft.newSessionCourse = ""
        draft.newSessionScene = StudyScene.IN_CLASS
        draft.sessionSheetEdit = false
        draft.showSessionSheet = true
    }

    fun openEditSession() {
        val s = session ?: return
        draft.editSessionTitle = s.title
        draft.editSessionCourse = s.course
        draft.editSessionScene = s.scene
        draft.sessionSheetEdit = true
        draft.showSessionSheet = true
    }

    // 进入 / 离开：业务侧订阅与计时刷新由 ViewModel 管理，这里只处理一次性事件与草稿回写。
    LaunchedEffect(Unit) { onAction(CaptureAction.Enter) }

    LaunchedEffect(Unit) {
        vm.captureEvents.collect { event ->
            when (event) {
                is CaptureEvent.Toast -> toast(event.message)
                CaptureEvent.NeedSession -> draft.needSessionDialog = true
                is CaptureEvent.InfoDialog -> draft.infoDialog = Pair(event.title, event.message)
                CaptureEvent.SessionSheetDone -> draft.showSessionSheet = false
                CaptureEvent.DoubtSaved -> draft.doubtText = ""
                CaptureEvent.OpenNotes -> onGoNotes()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            fabBridge.clear()
            onAction(CaptureAction.Leave)
        }
    }

    CaptureContent(
        state = state,
        draft = draft,
        sessions = sessions,
        activeId = activeId,
        voiceActive = voiceActive,
        voiceMode = voiceMode,
        voicePaused = voicePaused,
        voiceText = voiceText,
        voiceLanguage = voiceLanguage,
        recordElapsedMs = recordElapsedMs,
        captureHiddenIds = captureHiddenIds,
        haptics = haptics,
        onAction = onAction,
        onCamera = { launchSystemCamera() },
        onGallery = { launchGalleryPicker() },
        onDocumentImport = {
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
        onMediaImport = {
            if (hasSessionOrPrompt()) mediaLauncher.launch(arrayOf("audio/*", "video/*"))
        },
        onToggleRealtime = { toggleRealtime() },
        onToggleRecording = { toggleRecording() },
        onOpenCreateSession = { openCreateSession() },
        onOpenEditSession = { openEditSession() },
        onOpenHandwriting = { openHandwritingBoard() },
        onSelectVoiceLanguage = { value ->
            if (voiceActive) toast(t(R.string.capture_finish_the_current_live_transcription))
            else onAction(CaptureAction.SetVoiceLanguage(value))
        },
        onMarkDoubt = { text ->
            if (hasSessionOrPrompt()) onAction(CaptureAction.MarkDoubt(text))
        },
        onOpenNote = { noteId ->
            if (session != null) onAction(CaptureAction.OpenNote(noteId))
        },
        onGoNotes = onGoNotes,
        handwritingOpen = handwritingOpen
    )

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

    // 新建 / 编辑当前会话
    if (draft.showSessionSheet) {
        BottomSheetBox(onDismiss = { draft.showSessionSheet = false }) {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(
                    if (draft.sessionSheetEdit) t(R.string.capture_edit_current_session) else t(R.string.capture_new_session),
                    style = MaterialTheme.typography.titleMedium,
                    color = c.text,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                Text(t(R.string.capture_session_name), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                if (draft.sessionSheetEdit) {
                    FlowTextField(
                        value = draft.editSessionTitle, onValueChange = { draft.editSessionTitle = it },
                        placeholder = t(R.string.capture_session_name_e_g_calculus_lecture_3), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(t(R.string.capture_course_optional), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                    FlowTextField(
                        value = draft.editSessionCourse, onValueChange = { draft.editSessionCourse = it },
                        placeholder = t(R.string.capture_e_g_advanced_mathematics), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(t(R.string.capture_scene), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 6.dp))
                    FlowSegmented(
                        options = listOf(t(R.string.data_in_class) to StudyScene.IN_CLASS, t(R.string.data_after_class) to StudyScene.AFTER_CLASS),
                        selected = draft.editSessionScene,
                        onSelect = { draft.editSessionScene = it }
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        FlowButton(
                            t(R.string.capture_save_changes),
                            { onAction(CaptureAction.EditSession(draft.editSessionTitle, draft.editSessionCourse, draft.editSessionScene)) },
                            modifier = Modifier.weight(1f), height = 42.dp,
                            bold = true, enabled = !state.sessionBusy
                        )
                        Spacer(Modifier.width(8.dp))
                        FlowButton(
                            t(R.string.capture_delete_session), { draft.deleteSessionConfirm = true }, modifier = Modifier.weight(1f), height = 42.dp,
                            bg = c.dangerLight, fg = c.onDangerLight, enabled = !state.sessionBusy
                        )
                    }
                } else {
                    FlowTextField(
                        value = draft.newSessionTitle, onValueChange = { draft.newSessionTitle = it },
                        placeholder = t(R.string.capture_session_name_e_g_calculus_lecture_3), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(t(R.string.capture_course_optional), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                    FlowTextField(
                        value = draft.newSessionCourse, onValueChange = { draft.newSessionCourse = it },
                        placeholder = t(R.string.capture_e_g_advanced_mathematics), minHeight = 44.dp, fontSize = 13
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(t(R.string.capture_scene), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 6.dp))
                    FlowSegmented(
                        options = listOf(t(R.string.data_in_class) to StudyScene.IN_CLASS, t(R.string.data_after_class) to StudyScene.AFTER_CLASS),
                        selected = draft.newSessionScene,
                        onSelect = { draft.newSessionScene = it }
                    )
                    Spacer(Modifier.height(14.dp))
                    FlowButton(
                        if (state.sessionBusy) t(R.string.capture_processing) else t(R.string.capture_create_switch),
                        { onAction(CaptureAction.CreateSession(draft.newSessionTitle, draft.newSessionCourse, draft.newSessionScene)) },
                        modifier = Modifier.fillMaxWidth(), height = 42.dp, bold = true, enabled = !state.sessionBusy
                    )
                }
            }
        }
    }

    if (draft.deleteSessionConfirm) {
        val target = session
        if (target != null) {
            FlowDialog(
                title = t(R.string.capture_delete_session),
                message = t(R.string.capture_this_will_delete_the_current_session) + target.title + t(R.string.capture_and_its) + target.notes.size +
                    t(R.string.capture_u0020notes_and_removes_confirmed_records),
                confirmText = t(R.string.capture_delete),
                onConfirm = {
                    draft.deleteSessionConfirm = false
                    onAction(CaptureAction.DeleteCurrentSession)
                },
                onDismiss = { draft.deleteSessionConfirm = false },
                dismissText = t(R.string.apppanels_cancel),
                danger = true
            )
        }
    }

    if (draft.needSessionDialog) {
        FlowDialog(
            title = t(R.string.capture_create_a_session_first),
            message = t(R.string.capture_there_is_no_study_session_yet_create),
            confirmText = t(R.string.apppanels_ok),
            onConfirm = {
                draft.needSessionDialog = false
                openCreateSession()
            },
            onDismiss = { draft.needSessionDialog = false },
            dismissText = t(R.string.apppanels_cancel)
        )
    }

    draft.captureDeleteTarget?.let { note ->
        FlowDialog(
            title = t(R.string.capture_remove_capture_record),
            message = t(R.string.capture_this_only_removes_it_from_recent_capture),
            confirmText = t(R.string.capture_remove),
            onConfirm = {
                draft.captureDeleteTarget = null
                onAction(CaptureAction.HideCaptureRecord(note.id))
            },
            onDismiss = { draft.captureDeleteTarget = null },
            dismissText = t(R.string.apppanels_cancel)
        )
    }

    FullScreenDialog(
        visible = draft.showCropPanel && draft.cropDialogPath.isNotEmpty(),
        onDismiss = {
            draft.showCropPanel = false
            cleanupPendingCapture()
        }
    ) {
        PhotoCropPanel(
            imagePath = draft.cropDialogPath,
            onConfirm = { uri ->
                draft.showCropPanel = false
                cleanupPendingCapture()
                onAction(CaptureAction.RecognizeImage(uri))
            },
            onRetake = {
                draft.showCropPanel = false
                cleanupPendingCapture()
                launchSystemCamera()
            },
            onCancel = {
                draft.showCropPanel = false
                cleanupPendingCapture()
            }
        )
    }

    draft.infoDialog?.let { (title, message) ->
        InfoDialog(title = title, message = message, onDismiss = { draft.infoDialog = null })
    }
}

/** 手写批注二级页入口：保存成功后交给采集 ViewModel 写入笔记并关闭页面。 */
@Composable
fun HandwritingScreen(
    onInkChanged: (Boolean) -> Unit,
    onClose: () -> Unit
) {
    val vm: CaptureViewModel = viewModel(factory = AppContainer.viewModelFactory)
    HandwritingBoard(
        onSave = { uri ->
            vm.onAction(CaptureAction.SavedHandwriting(uri))
            onClose()
        },
        onInkChanged = onInkChanged
    )
}
