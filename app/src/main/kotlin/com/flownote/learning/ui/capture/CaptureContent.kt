package com.flownote.learning.ui.capture

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Text
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.LANG_FOLLOW_SYSTEM
import com.flownote.learning.model.LanguageOption
import com.flownote.learning.model.LocaleCatalog
import com.flownote.learning.model.MediaType
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.SceneUtil
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.t
import com.flownote.learning.model.tp
import com.flownote.learning.ui.CaptureCreatedStat
import com.flownote.learning.ui.CaptureStat
import com.flownote.learning.ui.CaptureTile
import com.flownote.learning.ui.NativeVerticalScrollbar
import com.flownote.learning.ui.CardBox
import com.flownote.learning.ui.FlowButton
import com.flownote.learning.ui.FlowHaptics
import com.flownote.learning.ui.FlowLanguageDropdown
import com.flownote.learning.ui.FlowSwitch
import com.flownote.learning.ui.FlowTextField
import com.flownote.learning.ui.RecordingCapturePanel
import com.flownote.learning.ui.SmallLoading
import com.flownote.learning.ui.StateScoped
import com.flownote.learning.ui.TagChip
import com.flownote.learning.ui.VoiceCapturePanel
import com.flownote.learning.ui.flowColors
import com.flownote.learning.ui.screenBottomPadding
import com.flownote.learning.ui.screenTopPadding

/**
 * 采集屏草稿态：会话菜单与新建 / 编辑表单、弹层开关、存疑点输入框。
 *
 * 留在 Composable 层（不进 [CaptureUiState]），由 [rememberCaptureDraftState] 用 rememberSaveable 持有，
 * 旋转 / 配置变化后仍保留——这是相对原实现（remember）的有意行为改善。
 *
 * 删除确认目标与信息对话框不进 Saver（对象 / 非基本类型），保持原 remember 语义。
 */
@Stable
class CaptureDraftState(
    sessionMenuOpen: Boolean = false,
    showSessionSheet: Boolean = false,
    sessionSheetEdit: Boolean = false,
    newSessionTitle: String = "",
    newSessionCourse: String = "",
    newSessionScene: String = StudyScene.IN_CLASS,
    editSessionTitle: String = "",
    editSessionCourse: String = "",
    editSessionScene: String = StudyScene.IN_CLASS,
    deleteSessionConfirm: Boolean = false,
    needSessionDialog: Boolean = false,
    quickAddOpen: Boolean = false,
    doubtText: String = "",
    showCropPanel: Boolean = false,
    pendingCapturePath: String = "",
    cropDialogPath: String = ""
) {
    var sessionMenuOpen by mutableStateOf(sessionMenuOpen)
    var showSessionSheet by mutableStateOf(showSessionSheet)
    var sessionSheetEdit by mutableStateOf(sessionSheetEdit)
    var newSessionTitle by mutableStateOf(newSessionTitle)
    var newSessionCourse by mutableStateOf(newSessionCourse)
    var newSessionScene by mutableStateOf(newSessionScene)
    var editSessionTitle by mutableStateOf(editSessionTitle)
    var editSessionCourse by mutableStateOf(editSessionCourse)
    var editSessionScene by mutableStateOf(editSessionScene)
    var deleteSessionConfirm by mutableStateOf(deleteSessionConfirm)
    var needSessionDialog by mutableStateOf(needSessionDialog)
    var quickAddOpen by mutableStateOf(quickAddOpen)
    var doubtText by mutableStateOf(doubtText)
    var showCropPanel by mutableStateOf(showCropPanel)
    var pendingCapturePath by mutableStateOf(pendingCapturePath)
    var cropDialogPath by mutableStateOf(cropDialogPath)

    /** 最近采集里长按待移除的记录（保持 remember 语义，不进 Saver）。 */
    var captureDeleteTarget by mutableStateOf<NoteItem?>(null)

    /** 信息对话框（保持 remember 语义，不进 Saver）。 */
    var infoDialog by mutableStateOf<Pair<String, String>?>(null)
}

private val CaptureDraftSaver = listSaver<CaptureDraftState, Any>(
    save = {
        listOf(
            it.sessionMenuOpen, it.showSessionSheet, it.sessionSheetEdit,
            it.newSessionTitle, it.newSessionCourse, it.newSessionScene,
            it.editSessionTitle, it.editSessionCourse, it.editSessionScene,
            it.deleteSessionConfirm, it.needSessionDialog, it.quickAddOpen,
            it.doubtText,
            it.showCropPanel, it.pendingCapturePath, it.cropDialogPath
        )
    },
    restore = {
        CaptureDraftState(
            sessionMenuOpen = it[0] as Boolean,
            showSessionSheet = it[1] as Boolean,
            sessionSheetEdit = it[2] as Boolean,
            newSessionTitle = it[3] as String,
            newSessionCourse = it[4] as String,
            newSessionScene = it[5] as String,
            editSessionTitle = it[6] as String,
            editSessionCourse = it[7] as String,
            editSessionScene = it[8] as String,
            deleteSessionConfirm = it[9] as Boolean,
            needSessionDialog = it[10] as Boolean,
            quickAddOpen = it[11] as Boolean,
            doubtText = it[12] as String,
            showCropPanel = it[13] as Boolean,
            pendingCapturePath = it[14] as String,
            cropDialogPath = it[15] as String
        )
    }
)

@Composable
fun rememberCaptureDraftState(): CaptureDraftState =
    rememberSaveable(saver = CaptureDraftSaver) { CaptureDraftState() }

/**
 * 采集屏无状态内容：只接收 UiState + 草稿态 + 语音流值 + 回调，不引用 ViewModel。
 *
 * 相机 / 相册 / 文档 / 音频选择器、运行时权限与全屏弹层由 [CaptureScreen] 负责；
 * 业务操作一律经 [onAction] 交给 ViewModel。
 */
@Composable
fun CaptureContent(
    state: CaptureUiState,
    draft: CaptureDraftState,
    sessions: List<StudySession>,
    activeId: String,
    voiceActive: Boolean,
    voiceMode: String,
    voicePaused: Boolean,
    voiceText: String,
    voiceLanguage: String,
    recordElapsedMs: Long,
    captureHiddenIds: Set<String>,
    haptics: FlowHaptics,
    onAction: (CaptureAction) -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onDocumentImport: () -> Unit,
    onMediaImport: () -> Unit,
    onToggleRealtime: () -> Unit,
    onToggleRecording: () -> Unit,
    onOpenCreateSession: () -> Unit,
    onOpenEditSession: () -> Unit,
    onOpenHandwriting: () -> Unit,
    onSelectVoiceLanguage: (String) -> Unit,
    onMarkDoubt: (String) -> Unit,
    onOpenNote: (String) -> Unit,
    onGoNotes: () -> Unit,
    handwritingOpen: Boolean = false
) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme
    val session: StudySession? = sessions.firstOrNull { it.id == activeId } ?: sessions.firstOrNull()

    val realtimeActive = voiceActive && voiceMode == "realtime"
    val recordingActive = voiceActive && voiceMode == "record"
    val busy = state.busy
    val busyText = state.busyText
    val imageFlowActive = busy || state.imagePicking || draft.pendingCapturePath.isNotEmpty() || draft.showCropPanel
    val handwritingActive = handwritingOpen || state.handwritingBusy
    val photoGalleryBusy = imageFlowActive || handwritingActive

    val pageScroll = rememberScrollState()
    Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(pageScroll)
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
                                { draft.sessionMenuOpen = true },
                                height = 34.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                                icon = Icons.Rounded.KeyboardArrowDown, iconSize = 16.dp
                            )
                            DropdownMenuPopup(
                                expanded = draft.sessionMenuOpen,
                                onDismissRequest = { draft.sessionMenuOpen = false }
                            ) {
                                val hasSessions = sessions.isNotEmpty()
                                val groupCount = if (hasSessions) 2 else 1
                                if (hasSessions) {
                                    DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, groupCount)) {
                                        sessions.forEachIndexed { index, s ->
                                            SelectableDropdownMenuItem(
                                                selected = s.id == currentSession.id,
                                                onClick = {
                                                    draft.sessionMenuOpen = false
                                                    onAction(CaptureAction.SwitchSession(s.id))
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
                                                            tp(R.plurals.plural_scene_notes, s.noteCount(), SceneUtil.label(s.scene), s.noteCount().toString()),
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
                                            draft.sessionMenuOpen = false
                                            onOpenCreateSession()
                                        },
                                        text = { Text(t(R.string.capture_new_session)) },
                                        shape = MenuDefaults.itemShape(0, actionCount).shape,
                                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) }
                                    )
                                    if (hasSessions) {
                                        DropdownMenuItem(
                                            onClick = {
                                                draft.sessionMenuOpen = false
                                                onOpenEditSession()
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
                            t(R.string.capture_create_a_study_session_manually_before),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textSecondary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        FlowButton(
                            t(R.string.capture_new_session),
                            { onOpenCreateSession() },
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
                        onClick = { if (!photoGalleryBusy) { haptics.confirm(); onCamera() } },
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
                            checked = draft.quickAddOpen,
                            onCheckedChange = { haptics.toggle(); draft.quickAddOpen = it },
                            shapes = SplitButtonDefaults.trailingButtonShapesFor(56.dp),
                            contentPadding = SplitButtonDefaults.trailingButtonContentPaddingFor(56.dp),
                            modifier = Modifier.height(56.dp)
                        ) {
                            val rotation by animateFloatAsState(
                                targetValue = if (draft.quickAddOpen) 180f else 0f,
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
                            expanded = draft.quickAddOpen,
                            onDismissRequest = { draft.quickAddOpen = false }
                        ) {
                            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                                DropdownMenuItem(
                                    onClick = {
                                        draft.quickAddOpen = false
                                        haptics.tick()
                                        onGallery()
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
                ) { haptics.toggle(); onToggleRealtime() }
                Spacer(Modifier.width(8.dp))
                CaptureTile(
                    if (recordingActive) Icons.Rounded.Stop else Icons.Rounded.AudioFile,
                    if (recordingActive) t(R.string.capture_stop_recording) else t(R.string.capture_recording),
                    recordingActive, !realtimeActive,
                    Modifier.weight(1f)
                ) { haptics.toggle(); onToggleRecording() }
                Spacer(Modifier.width(8.dp))
                CaptureTile(
                    Icons.Rounded.Edit,
                    t(R.string.capture_handwritten_notes),
                    false,
                    !imageFlowActive && !state.handwritingBusy,
                    Modifier.weight(1f)
                ) { onOpenHandwriting() }
            }
            Spacer(Modifier.height(8.dp))

            // 实时语音转写语言：下拉选择器，默认「跟随设备语言」；转写/录音进行中禁用切换。
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Text(
                    t(R.string.capture_live_transcription_language),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.textSecondary,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                val followLabel = t(R.string.language_follow_system)
                val voiceOptions = listOf(LanguageOption(LANG_FOLLOW_SYSTEM, followLabel)) +
                    state.voiceLanguageOptions.map { it.copy(incomplete = false) }
                val voiceSelectedLabel = voiceOptions.firstOrNull { it.tag == voiceLanguage }?.label
                    ?: voiceLanguage.ifEmpty { followLabel }
                FlowLanguageDropdown(
                    options = voiceOptions,
                    selectedTag = voiceLanguage,
                    selectedLabel = voiceSelectedLabel,
                    onSelect = { value -> onSelectVoiceLanguage(value) },
                    searchHint = t(R.string.language_search_hint),
                    noResultText = t(R.string.language_no_results),
                    incompleteBadge = t(R.string.language_incomplete_badge),
                    enabled = !realtimeActive && !recordingActive
                )
            }

            VoiceCapturePanel(
                voiceActive = realtimeActive,
                voicePaused = voicePaused,
                vmVoiceText = voiceText,
                onTogglePause = { onAction(CaptureAction.ToggleVoicePause) }
            )
            RecordingCapturePanel(
                recording = recordingActive,
                voicePaused = voicePaused,
                recordElapsedMs = recordElapsedMs,
                onTogglePause = { onAction(CaptureAction.ToggleVoicePause) }
            )

            // 采集后翻译
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(t(R.string.capture_translate_after_capture), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                    FlowSwitch(state.translateEnabled, { onAction(CaptureAction.SetTranslateEnabled(it)) })
                }
                AnimatedVisibility(
                    visible = state.translateEnabled,
                    enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                        fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                    exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                        fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
                ) {
                    Column {
                        Spacer(Modifier.height(12.dp))
                        val translateOptions = state.translateLanguageOptions
                        val sourceSelectedLabel = translateOptions.firstOrNull { it.tag == state.sourceLang }?.label
                            ?: LocaleCatalog.nativeName(state.sourceLang).ifBlank { state.sourceLang }
                        val targetSelectedLabel = translateOptions.firstOrNull { it.tag == state.targetLang }?.label
                            ?: LocaleCatalog.nativeName(state.targetLang).ifBlank { state.targetLang }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FlowLanguageDropdown(
                                options = translateOptions,
                                selectedTag = state.sourceLang,
                                selectedLabel = sourceSelectedLabel,
                                onSelect = { onAction(CaptureAction.SetSourceLang(it)) },
                                searchHint = t(R.string.language_search_hint),
                                noResultText = t(R.string.language_no_results),
                                incompleteBadge = t(R.string.language_incomplete_badge),
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = null,
                                tint = c.textSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp).size(18.dp)
                            )
                            FlowLanguageDropdown(
                                options = translateOptions,
                                selectedTag = state.targetLang,
                                selectedLabel = targetSelectedLabel,
                                onSelect = { onAction(CaptureAction.SetTargetLang(it)) },
                                searchHint = t(R.string.language_search_hint),
                                noResultText = t(R.string.language_no_results),
                                incompleteBadge = t(R.string.language_incomplete_badge),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            // 课下导入
            if (session?.scene == StudyScene.AFTER_CLASS) {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                        Text(t(R.string.capture_after_class_import), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                        if (state.importBusy) {
                            Text(state.importBusyText, style = MaterialTheme.typography.labelSmall, color = c.primary)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        FlowButton(
                            t(R.string.capture_import_document),
                            { onDocumentImport() },
                            modifier = Modifier.weight(1f), height = 40.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                            enabled = !state.importBusy && !busy,
                            icon = Icons.Rounded.Description, iconSize = 15.dp
                        )
                        Spacer(Modifier.width(10.dp))
                        FlowButton(
                            t(R.string.capture_import_audio_video_2),
                            { onMediaImport() },
                            modifier = Modifier.weight(1f), height = 40.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                            enabled = !state.importBusy && !busy,
                            icon = Icons.Rounded.AudioFile, iconSize = 15.dp
                        )
                    }
                    AnimatedVisibility(
                        visible = state.transcribeHint.isNotEmpty(),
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
                            Text(state.transcribeHint, style = MaterialTheme.typography.labelSmall, color = c.warning, modifier = Modifier.padding(start = 6.dp))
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
                    StateScoped({ draft.doubtText }) { doubtValue ->
                        FlowTextField(
                            value = doubtValue, onValueChange = { draft.doubtText = it },
                            placeholder = t(R.string.capture_e_g_why_take_the_limit),
                            modifier = doubtFieldModifier, minHeight = 40.dp, fontSize = 12
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    FlowButton(
                        t(R.string.goalplan_mark_doubt),
                        { onMarkDoubt(draft.doubtText) },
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
                                    onClick = { haptics.tick(); onOpenNote(note.id) },
                                    onLongClick = { haptics.longPress(); draft.captureDeleteTarget = note },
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
                        t(R.string.capture_tap_to_open_note_long_press_to_remove),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textHint,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            }
            // 为右下角 FAB 菜单留出滚动余量，避免遮挡最后一张卡片
            Spacer(Modifier.height(76.dp))
        }
        NativeVerticalScrollbar(pageScroll)
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun CaptureContentPreview() {
    val session = StudySession(
        id = "s-preview",
        title = "高等数学 · 第 3 讲",
        course = "高等数学",
        createdAt = 1_767_000_000_000L,
        device = "Preview",
        scene = StudyScene.AFTER_CLASS,
        notes = listOf(
            NoteItem(
                id = "n1", text = "极限的 ε-δ 定义", source = com.flownote.learning.model.NoteSource.RECORDING,
                sourceRef = "系统录音", timestamp = 120_000L, confidence = 0.92, verify = VerifyState.CONFIRMED
            )
        )
    )
    MaterialTheme {
        CaptureContent(
            state = CaptureUiState(),
            draft = CaptureDraftState(),
            sessions = listOf(session),
            activeId = "s-preview",
            voiceActive = false,
            voiceMode = "",
            voicePaused = false,
                    voiceText = "",
                    voiceLanguage = "",
            recordElapsedMs = 0L,
            captureHiddenIds = emptySet(),
            haptics = FlowHapticsPreview,
            onAction = {},
            onCamera = {},
            onGallery = {},
            onDocumentImport = {},
            onMediaImport = {},
            onToggleRealtime = {},
            onToggleRecording = {},
            onOpenCreateSession = {},
            onOpenEditSession = {},
            onOpenHandwriting = {},
            onSelectVoiceLanguage = {},
            onMarkDoubt = {},
            onOpenNote = {},
            onGoNotes = {}
        )
    }
}

/** 预览用的空触感反馈：不依赖 Android 的 HapticFeedback。 */
private val FlowHapticsPreview = FlowHaptics(object : androidx.compose.ui.hapticfeedback.HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: androidx.compose.ui.hapticfeedback.HapticFeedbackType) = Unit
})
