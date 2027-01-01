package com.flownote.learning.ui.notes

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.Icon
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.DoubtItem
import com.flownote.learning.model.DoubtResult
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.SceneUtil
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.formatDateTime
import com.flownote.learning.model.closingPunctuationFor
import com.flownote.learning.model.t
import com.flownote.learning.model.tp
import com.flownote.learning.ui.AnimatedPlacementColumn
import com.flownote.learning.ui.BottomSheetBox
import com.flownote.learning.ui.CardBox
import com.flownote.learning.ui.DoubtPanel
import com.flownote.learning.ui.FlowButton
import com.flownote.learning.ui.FlowDialog
import com.flownote.learning.ui.FlowDivider
import com.flownote.learning.ui.FlowFilterChip
import com.flownote.learning.ui.FlowSegmented
import com.flownote.learning.ui.FlowSwitch
import com.flownote.learning.ui.FlowTextField
import com.flownote.learning.ui.FlowWavyProgress
import com.flownote.learning.ui.NativeVerticalScrollbar
import com.flownote.learning.ui.NoteCard
import com.flownote.learning.ui.TagChip
import com.flownote.learning.ui.flowColors
import com.flownote.learning.ui.screenBottomPadding
import com.flownote.learning.ui.screenTopPadding

/**
 * 笔记屏草稿态：修正 / 优化 / 会话管理弹层及其输入、对照阅读开关。
 *
 * 留在 Composable 层（不进 [NotesUiState]），由 [rememberNotesDraftState] 用 rememberSaveable 持有，
 * 旋转 / 配置变化后仍保留——这是相对原实现（remember）的有意行为改善。
 *
 * [doubtResult] 与删除确认目标不进 Saver（非基本类型 / 可空对象），保持原实现的 remember 语义。
 */
@androidx.compose.runtime.Stable
class NotesDraftState(
    correctionTarget: String = "",
    correctionText: String = "",
    showCorrection: Boolean = false,
    bilingualOnly: Boolean = false,
    showSessionSheet: Boolean = false,
    newSessionTitle: String = "",
    newSessionCourse: String = "",
    newSessionScene: String = StudyScene.IN_CLASS,
    renamingId: String = "",
    renameTitle: String = "",
    renameCourse: String = "",
    renameScene: String = StudyScene.IN_CLASS,
    optTargetId: String = "",
    optText: String = "",
    optOriginal: String = "",
    showOptSheet: Boolean = false
) {
    var correctionTarget by androidx.compose.runtime.mutableStateOf(correctionTarget)
    var correctionText by androidx.compose.runtime.mutableStateOf(correctionText)
    var showCorrection by androidx.compose.runtime.mutableStateOf(showCorrection)
    var bilingualOnly by androidx.compose.runtime.mutableStateOf(bilingualOnly)
    var showSessionSheet by androidx.compose.runtime.mutableStateOf(showSessionSheet)
    var newSessionTitle by androidx.compose.runtime.mutableStateOf(newSessionTitle)
    var newSessionCourse by androidx.compose.runtime.mutableStateOf(newSessionCourse)
    var newSessionScene by androidx.compose.runtime.mutableStateOf(newSessionScene)
    var renamingId by androidx.compose.runtime.mutableStateOf(renamingId)
    var renameTitle by androidx.compose.runtime.mutableStateOf(renameTitle)
    var renameCourse by androidx.compose.runtime.mutableStateOf(renameCourse)
    var renameScene by androidx.compose.runtime.mutableStateOf(renameScene)
    var optTargetId by androidx.compose.runtime.mutableStateOf(optTargetId)
    var optText by androidx.compose.runtime.mutableStateOf(optText)
    var optOriginal by androidx.compose.runtime.mutableStateOf(optOriginal)
    var showOptSheet by androidx.compose.runtime.mutableStateOf(showOptSheet)

    /** 疑点分析结果与其弹层开关（保持 remember 语义，不进 Saver）。 */
    var doubtResult by androidx.compose.runtime.mutableStateOf(DoubtResult())
    var showDoubt by androidx.compose.runtime.mutableStateOf(false)

    /** 删除确认目标（保持 remember 语义，不进 Saver）。 */
    var deleteTarget by androidx.compose.runtime.mutableStateOf<NoteItem?>(null)
    var removeSessionTarget by androidx.compose.runtime.mutableStateOf<StudySession?>(null)
}

private val NotesDraftSaver = androidx.compose.runtime.saveable.listSaver<NotesDraftState, Any>(
    save = {
        listOf(
            it.correctionTarget, it.correctionText, it.showCorrection, it.bilingualOnly,
            it.showSessionSheet, it.newSessionTitle, it.newSessionCourse, it.newSessionScene,
            it.renamingId, it.renameTitle, it.renameCourse, it.renameScene,
            it.optTargetId, it.optText, it.optOriginal, it.showOptSheet
        )
    },
    restore = {
        NotesDraftState(
            correctionTarget = it[0] as String,
            correctionText = it[1] as String,
            showCorrection = it[2] as Boolean,
            bilingualOnly = it[3] as Boolean,
            showSessionSheet = it[4] as Boolean,
            newSessionTitle = it[5] as String,
            newSessionCourse = it[6] as String,
            newSessionScene = it[7] as String,
            renamingId = it[8] as String,
            renameTitle = it[9] as String,
            renameCourse = it[10] as String,
            renameScene = it[11] as String,
            optTargetId = it[12] as String,
            optText = it[13] as String,
            optOriginal = it[14] as String,
            showOptSheet = it[15] as Boolean
        )
    }
)

@Composable
fun rememberNotesDraftState(): NotesDraftState =
    androidx.compose.runtime.saveable.rememberSaveable(saver = NotesDraftSaver) { NotesDraftState() }

/** 笔记屏高频瞬态：朗读 / 播放状态与播放进度，不进 UiState（避免每次进度刷新触发整屏重组）。 */
@androidx.compose.runtime.Stable
class NotesPlaybackState {
    var speakingId by androidx.compose.runtime.mutableStateOf("")
    var playingUri by androidx.compose.runtime.mutableStateOf("")
    var paused by androidx.compose.runtime.mutableStateOf(false)
    val progress = com.flownote.learning.ui.AudioPlaybackProgress()
}

/** 笔记展示顺序：按加入时间倒序（最晚加入的笔记排在最上面）。 */
internal fun notesOrdered(session: StudySession): List<NoteItem> = session.notes.reversed()

/** 原文-译文对照阅读的译文笔记列表。 */
internal fun notesBilingual(ordered: List<NoteItem>): List<NoteItem> = ordered.filter {
    it.source == NoteSource.TRANSLATION && it.originalText.isNotEmpty() && it.originalText != it.text
}

/**
 * 笔记屏无状态内容：只接收 UiState + 草稿态 / 播放态 + 回调，不引用 ViewModel。
 *
 * 朗读与音频播放由界面层的播放器对象驱动（[onSpeak] / [onPlayAudio] / [onStopAudio] / [onSeekAudio]），
 * 业务操作一律经 [onAction] 交给 ViewModel。
 */
@Composable
fun NotesContent(
    state: NotesUiState,
    sessions: List<StudySession>,
    activeId: String,
    draft: NotesDraftState,
    playback: NotesPlaybackState,
    previewUri: String,
    listState: LazyListState,
    onAction: (NotesAction) -> Unit,
    onDecideDoubt: suspend (DoubtItem, Boolean) -> Boolean,
    onSpeak: (NoteItem) -> Unit,
    onPlayAudio: (NoteItem) -> Unit,
    onStopAudio: () -> Unit,
    onSeekAudio: (NoteItem, Int) -> Unit,
    onSwitchSession: (String) -> Unit,
    onRenameSession: (StudySession) -> Unit,
    onRequestDeleteSession: (StudySession) -> Unit,
    onGoLibrary: () -> Unit
) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme
    val noteHeaderCount = 3

    val currentSession: StudySession = sessions.firstOrNull { it.id == activeId }
        ?: sessions.firstOrNull()
        ?: StudySession("", t(R.string.notes_no_notes_on_this_device), "", 0, "")

    fun isConfirmed(id: String): Boolean = state.confirmedIds.contains(id)

    fun noteInDb(note: NoteItem): Boolean =
        isConfirmed(note.id) || note.verify == VerifyState.CONFIRMED || note.verify == VerifyState.CORRECTED

    val orderedNotes = remember(activeId, currentSession) { notesOrdered(currentSession) }
    val bilingualList = remember(orderedNotes) { notesBilingual(orderedNotes) }
    val bilingualIdSet = remember(bilingualList) { bilingualList.map { it.id }.toSet() }
    // 开启「原文-译文对照阅读」时仅把译文笔记切换为对照卡片，其余笔记仍以普通卡片完整展示。
    val noteCardsList = remember(orderedNotes, draft.bilingualOnly, bilingualIdSet) {
        if (draft.bilingualOnly) orderedNotes.filter { it.id !in bilingualIdSet } else orderedNotes
    }
    val noteIndexMap = remember(orderedNotes) {
        orderedNotes.withIndex().associate { it.value.id to it.index }
    }
    val confirmedCount = remember(state.confirmedIds, activeId, currentSession) {
        currentSession.notes.count { isConfirmed(it.id) }
    }
    val totalCount = currentSession.noteCount()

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
                            t(R.string.notes_manage), { draft.showSessionSheet = true },
                            modifier = Modifier.padding(end = 8.dp),
                            height = 32.dp, bg = c.accentLight, fg = c.onAccentLight, horizontalPadding = 12.dp
                        )
                        for (s in sessions) {
                            val fullTitle = sessionButtonTitle(s.title)
                            val isSelected = s.id == activeId
                            val chipTitle = if (!isSelected && fullTitle.length > 6) fullTitle.take(6) + "……" else fullTitle
                            FlowFilterChip(
                                selected = isSelected,
                                onClick = { onSwitchSession(s.id) },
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
                                TagChip(
                                    SceneUtil.label(currentSession.scene), c.onAccentLight, c.accentLight,
                                    Modifier.padding(start = 8.dp)
                                )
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
                            Text(
                                t(R.string.notes_original_translation_side_by_side),
                                style = MaterialTheme.typography.bodyMedium, color = c.text
                            )
                            Text(
                                tp(R.plurals.plural_notes_groups, bilingualList.size, bilingualList.size.toString()),
                                style = MaterialTheme.typography.labelSmall, color = c.textHint,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        FlowSwitch(draft.bilingualOnly, { draft.bilingualOnly = it })
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            if (draft.bilingualOnly) {
                if (bilingualList.isEmpty()) {
                    item(key = "bilingualEmpty") {
                        Text(
                            t(R.string.notes_no_translation_notes_in_this_session),
                            style = MaterialTheme.typography.bodySmall, color = c.textHint,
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                                ) {
                                    Text(
                                        t(R.string.notes_compare) + (index + 1) + " · " + SceneUtil.label(currentSession.scene),
                                        style = MaterialTheme.typography.labelSmall, color = c.primary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(note.verifyLabel(), style = MaterialTheme.typography.labelSmall, color = c.warning)
                                }
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                    Column(
                                        modifier = Modifier.weight(1f).clip(MaterialTheme.shapes.small)
                                            .background(c.subCard).padding(8.dp)
                                    ) {
                                        Text(
                                            t(R.string.components_original),
                                            style = MaterialTheme.typography.labelSmall, color = c.textHint
                                        )
                                        Text(
                                            note.originalText, style = MaterialTheme.typography.bodySmall,
                                            color = c.text, modifier = Modifier.padding(top = 4.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Column(
                                        modifier = Modifier.weight(1f).clip(MaterialTheme.shapes.small)
                                            .background(c.primaryLight).padding(8.dp)
                                    ) {
                                        Text(
                                            t(R.string.notes_translation_cloud_generated_to_verify),
                                            style = MaterialTheme.typography.labelSmall, color = c.textHint
                                        )
                                        Text(
                                            note.text, style = MaterialTheme.typography.bodySmall,
                                            color = c.text, modifier = Modifier.padding(top = 4.dp)
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                                ) {
                                    Text(
                                        t(R.string.components_source) + note.sourceRef,
                                        style = MaterialTheme.typography.labelSmall, color = c.textHint,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        t(R.string.components_confidence) + note.confidencePercent() + "%",
                                        style = MaterialTheme.typography.labelSmall, color = c.warning
                                    )
                                }
                                Text(
                                    t(R.string.components_created) + note.createdAtText(currentSession.createdAt),
                                    style = MaterialTheme.typography.labelSmall, color = c.textHint,
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                                )
                                val inDb = noteInDb(note)
                                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                                    FlowButton(
                                        if (inDb) t(R.string.components_saved_counts_toward_profile)
                                        else t(R.string.components_save_to_library),
                                        { onAction(NotesAction.Confirm(note)) },
                                        modifier = Modifier.weight(0.6f), height = 34.dp,
                                        enabled = !inDb,
                                        bg = if (inDb) c.bg else c.success,
                                        fg = if (inDb) c.textHint else c.onSuccess
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    if (inDb) {
                                        FlowButton(
                                            t(R.string.components_undo_save),
                                            { onAction(NotesAction.Revoke(note)) }, modifier = Modifier.weight(0.4f),
                                            height = 34.dp, bg = c.primaryLight, fg = c.onPrimaryLight
                                        )
                                    } else {
                                        FlowButton(
                                            t(R.string.notes_edit_translation),
                                            { onAction(NotesAction.OpenCorrection(note)) },
                                            modifier = Modifier.weight(0.4f),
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
                            optimizing = state.optBusyId == note.id,
                            onConfirm = { onAction(NotesAction.Confirm(note)) },
                            onCorrect = { onAction(NotesAction.OpenCorrection(note)) },
                            onRevoke = { onAction(NotesAction.Revoke(note)) },
                            onOpenImage = { onAction(NotesAction.OpenPreview(note.mediaUri)) },
                            onSpeak = { onSpeak(note) },
                            speaking = playback.speakingId == note.id,
                            audioPlaying = playback.playingUri == note.mediaUri,
                            audioPaused = playback.paused && playback.playingUri == note.mediaUri,
                            audioTranscribing = state.transcribeBusyIds.contains(note.id),
                            audioProgress = playback.progress,
                            onPlayAudio = { onPlayAudio(note) },
                            onStopAudio = onStopAudio,
                            onTranscribeAudio = { onAction(NotesAction.Transcribe(note)) },
                            onSeekAudio = { ms -> onSeekAudio(note, ms) },
                            onOptimize = { onAction(NotesAction.Optimize(note)) },
                            onDoubt = { onAction(NotesAction.DiscoverDoubts(note)) },
                            onDelete = {
                                if (isConfirmed(note.id)) {
                                    // 已入库笔记需先撤销入库；交由 ViewModel 统一提示。
                                    onAction(NotesAction.DeleteNote(note))
                                } else {
                                    draft.deleteTarget = note
                                }
                            },
                            previewUri = previewUri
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
                        Text(
                            t(R.string.notes_no_notes), style = MaterialTheme.typography.bodyMedium,
                            color = c.textSecondary, modifier = Modifier.padding(top = 12.dp)
                        )
                        Text(
                            t(R.string.notes_add_content_on_the_capture_page_first),
                            style = MaterialTheme.typography.bodySmall, color = c.textHint,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        }
        NativeVerticalScrollbar(listState)
    }

    // 修正弹层
    if (draft.showCorrection) {
        BottomSheetBox(onDismiss = { draft.showCorrection = false }) {
            Text(
                t(R.string.components_edit_note), style = MaterialTheme.typography.titleMedium, color = c.text,
                modifier = Modifier.padding(bottom = 12.dp)
            )
            // 长 OCR 文字不再无限撑高输入框：编辑区限定最大高度并可独立滚动，底部按钮固定可见。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 435.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                FlowTextField(
                    value = draft.correctionText, onValueChange = { draft.correctionText = it },
                    placeholder = t(R.string.notes_enter_the_correct_content), singleLine = false,
                    minHeight = 140.dp, maxHeight = 420.dp, fontSize = 14,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }
            Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                FlowButton(
                    t(R.string.apppanels_cancel), { draft.showCorrection = false }, modifier = Modifier.weight(1f),
                    height = 42.dp, bg = c.bg, fg = c.textSecondary, fontSize = 14
                )
                Spacer(Modifier.width(12.dp))
                FlowButton(
                    t(R.string.notes_save_correction),
                    { onAction(NotesAction.SaveCorrection(draft.correctionTarget, draft.correctionText)) },
                    modifier = Modifier.weight(1f), height = 42.dp, fontSize = 14, bold = true
                )
            }
        }
    }

    // 疑点弹层
    if (draft.showDoubt) {
        BottomSheetBox(onDismiss = { draft.showDoubt = false }) {
            DoubtPanel(
                result = draft.doubtResult,
                onDecide = onDecideDoubt,
                onClose = { draft.showDoubt = false }
            )
        }
    }

    // AI 优化结果弹层
    if (draft.showOptSheet) {
        BottomSheetBox(onDismiss = { if (state.optBusyId.isEmpty()) draft.showOptSheet = false }) {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                Text(
                    t(R.string.notes_ai_optimization_result), style = MaterialTheme.typography.titleMedium,
                    color = c.text, modifier = Modifier.padding(bottom = 8.dp)
                )
                Text(t(R.string.notes_original_note), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                Text(
                    draft.optOriginal, style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                        .clip(MaterialTheme.shapes.small).background(c.bg).padding(10.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    t(R.string.notes_optimized_you_can_keep_editing),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                FlowTextField(
                    value = draft.optText, onValueChange = { draft.optText = it },
                    placeholder = t(R.string.notes_optimized_note_content), singleLine = false,
                    minHeight = 140.dp, fontSize = 14
                )
                Text(
                    t(R.string.notes_applying_saves_it_as_a_correction_and),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    FlowButton(
                        t(R.string.apppanels_cancel), { draft.showOptSheet = false }, modifier = Modifier.weight(1f),
                        height = 42.dp, bg = c.bg, fg = c.textSecondary, fontSize = 14
                    )
                    Spacer(Modifier.width(12.dp))
                    FlowButton(
                        t(R.string.notes_apply_save),
                        {
                            if (state.noteMutationBusy) return@FlowButton
                            onAction(NotesAction.ApplyText(draft.optTargetId, draft.optText))
                        },
                        modifier = Modifier.weight(1f), height = 42.dp, fontSize = 14, bold = true,
                        enabled = draft.optText.trim().isNotEmpty()
                    )
                }
            }
        }
    }

    // 会话管理弹层
    if (draft.showSessionSheet) {
        BottomSheetBox(onDismiss = { draft.showSessionSheet = false }) {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                Text(
                    t(R.string.notes_session_management), style = MaterialTheme.typography.titleMedium, color = c.text,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                Text(
                    t(R.string.capture_new_session), style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary, modifier = Modifier.padding(bottom = 6.dp)
                )
                FlowTextField(
                    value = draft.newSessionTitle, onValueChange = { draft.newSessionTitle = it },
                    placeholder = t(R.string.capture_session_name_e_g_calculus_lecture_3),
                    minHeight = 40.dp, fontSize = 12
                )
                Spacer(Modifier.height(8.dp))
                FlowTextField(
                    value = draft.newSessionCourse, onValueChange = { draft.newSessionCourse = it },
                    placeholder = t(R.string.capture_course_optional), minHeight = 40.dp, fontSize = 12
                )
                Spacer(Modifier.height(8.dp))
                FlowSegmented(
                    options = listOf(
                        t(R.string.data_in_class) to StudyScene.IN_CLASS,
                        t(R.string.data_after_class) to StudyScene.AFTER_CLASS
                    ),
                    selected = draft.newSessionScene,
                    onSelect = { draft.newSessionScene = it }
                )
                Spacer(Modifier.height(12.dp))
                FlowButton(
                    if (state.sessionBusy) t(R.string.capture_processing) else t(R.string.capture_create_switch),
                    {
                        onAction(
                            NotesAction.CreateSession(
                                draft.newSessionTitle, draft.newSessionCourse, draft.newSessionScene
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth(), height = 40.dp, fontSize = 12, bold = true,
                    enabled = !state.sessionBusy
                )
                Spacer(Modifier.height(16.dp))
                FlowDivider()
                Spacer(Modifier.height(16.dp))
                Text(
                    t(R.string.notes_existing_sessions) + sessions.size + closingPunctuationFor(t(R.string.notes_existing_sessions)),
                    style = MaterialTheme.typography.bodySmall,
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
                        if (draft.renamingId == s.id) {
                            FlowTextField(
                                value = draft.renameTitle, onValueChange = { draft.renameTitle = it },
                                placeholder = t(R.string.capture_session_name), minHeight = 40.dp, fontSize = 12
                            )
                            Spacer(Modifier.height(8.dp))
                            FlowTextField(
                                value = draft.renameCourse, onValueChange = { draft.renameCourse = it },
                                placeholder = t(R.string.capture_course_optional), minHeight = 40.dp, fontSize = 12
                            )
                            Spacer(Modifier.height(8.dp))
                            FlowSegmented(
                                options = listOf(
                                    t(R.string.data_in_class) to StudyScene.IN_CLASS,
                                    t(R.string.data_after_class) to StudyScene.AFTER_CLASS
                                ),
                                selected = draft.renameScene,
                                onSelect = { draft.renameScene = it }
                            )
                            Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                FlowButton(
                                    t(R.string.apppanels_cancel), { draft.renamingId = "" },
                                    modifier = Modifier.weight(1f), height = 34.dp,
                                    bg = c.bg, fg = c.textSecondary, borderColor = c.divider
                                )
                                Spacer(Modifier.width(8.dp))
                                FlowButton(
                                    t(R.string.material_save),
                                    {
                                        onAction(
                                            NotesAction.RenameSession(
                                                draft.renamingId, draft.renameTitle, draft.renameCourse, draft.renameScene
                                            )
                                        )
                                    },
                                    modifier = Modifier.weight(1f), height = 34.dp, fontSize = 12, bold = true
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
                                        (if (s.course.isNotEmpty()) s.course + " · " else "") + s.notes.size +
                                            t(R.string.capture_notes) +
                                            (if (s.id == activeId) t(R.string.notes_current) else ""),
                                        style = MaterialTheme.typography.labelSmall, color = c.textHint,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                    Text(
                                        t(R.string.components_created) + formatDateTime(s.createdAt),
                                        style = MaterialTheme.typography.labelSmall, color = c.textHint,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                                FlowButton(
                                    t(R.string.notes_rename), { onRenameSession(s) }, height = 28.dp, radius = 8.dp,
                                    bg = c.primaryLight, fg = c.onPrimaryLight, fontSize = 11, horizontalPadding = 10.dp
                                )
                                Spacer(Modifier.width(6.dp))
                                FlowButton(
                                    t(R.string.capture_delete), { onRequestDeleteSession(s) }, height = 28.dp,
                                    radius = 8.dp, bg = c.dangerLight, fg = c.onDangerLight, fontSize = 11,
                                    horizontalPadding = 10.dp
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 删除笔记确认
    draft.deleteTarget?.let { note ->
        FlowDialog(
            title = t(R.string.components_delete_note),
            message = t(R.string.notes_deleting_removes_this_note_and_its),
            confirmText = t(R.string.capture_delete),
            onConfirm = {
                draft.deleteTarget = null
                onAction(NotesAction.DeleteNote(note))
            },
            onDismiss = { draft.deleteTarget = null },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }

    // 删除会话确认
    draft.removeSessionTarget?.let { target ->
        FlowDialog(
            title = t(R.string.capture_delete_session),
            message = t(R.string.notes_will_delete) + target.title + t(R.string.capture_and_its) + target.notes.size +
                t(R.string.capture_u0020notes_and_removes_confirmed_records),
            confirmText = t(R.string.capture_delete),
            onConfirm = {
                draft.removeSessionTarget = null
                onAction(NotesAction.DeleteSession(target))
            },
            onDismiss = { draft.removeSessionTarget = null },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }
}

private fun sessionButtonTitle(title: String): String {
    val idx = title.indexOf("】")
    if (idx < 0) return title
    val rest = title.substring(idx + 1).trim()
    return rest.ifEmpty { title }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun NotesContentPreview() {
    val session = StudySession(
        id = "s-preview",
        title = "高等数学 · 第 3 讲",
        course = "高等数学",
        createdAt = 1_767_000_000_000L,
        device = "Preview",
        notes = listOf(
            NoteItem(
                id = "n1", text = "极限的 ε-δ 定义：对任意 ε > 0，存在 δ > 0，使得当 0 < |x - x0| < δ 时 |f(x) - A| < ε。",
                source = NoteSource.RECORDING, sourceRef = "系统录音", timestamp = 120_000L, confidence = 0.92,
                verify = VerifyState.CONFIRMED
            ),
            NoteItem(
                id = "n2", text = "连续函数的性质：局部有界性、局部保号性、四则运算与复合运算仍连续。",
                source = NoteSource.OCR, sourceRef = "拍照识别", timestamp = 240_000L, confidence = 0.88
            )
        )
    )
    MaterialTheme {
        NotesContent(
            state = NotesUiState(confirmedIds = setOf("n1")),
            sessions = listOf(session),
            activeId = "s-preview",
            draft = NotesDraftState(),
            playback = remember { NotesPlaybackState() },
            previewUri = "",
            listState = rememberLazyListState(),
            onAction = {},
            onDecideDoubt = { _, _ -> true },
            onSpeak = {},
            onPlayAudio = {},
            onStopAudio = {},
            onSeekAudio = { _, _ -> },
            onSwitchSession = {},
            onRenameSession = {},
            onRequestDeleteSession = {},
            onGoLibrary = {}
        )
    }
}
