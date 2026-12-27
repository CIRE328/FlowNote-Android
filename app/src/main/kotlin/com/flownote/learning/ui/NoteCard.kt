package com.flownote.learning.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.MediaType
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.t

@Composable
fun NoteCard(
    note: NoteItem,
    index: Int,
    inDb: Boolean,
    sceneLabel: String,
    createdAtText: String,
    optimizing: Boolean,
    onConfirm: () -> Unit,
    onCorrect: () -> Unit,
    onRevoke: () -> Unit,
    onOpenImage: () -> Unit,
    onSpeak: () -> Unit,
    speaking: Boolean = false,
    audioPlaying: Boolean = false,
    audioPaused: Boolean = false,
    audioTranscribing: Boolean = false,
    audioProgress: AudioPlaybackProgress? = null,
    onPlayAudio: () -> Unit,
    onStopAudio: () -> Unit = {},
    onTranscribeAudio: () -> Unit = {},
    onSeekAudio: (Int) -> Unit = {},
    onOptimize: () -> Unit,
    onDoubt: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = flowColors()
    val haptics = rememberFlowHaptics()
    val vm: FlowNoteViewModel = viewModel()
    val sharedScope = LocalSharedTransitionScope.current
    val motion = MaterialTheme.motionScheme
    var showHistory by remember(note.id) { mutableStateOf(false) }
    val isLongText = remember(note.id, note.text, note.originalText) {
        val textLong = note.text.length > 180 || note.text.count { it == '\n' } >= 6
        val origLong = note.source == NoteSource.TRANSLATION &&
            (note.originalText.length > 180 || note.originalText.count { it == '\n' } >= 6)
        textLong || origLong
    }
    var textExpanded by remember(note.id, note.text, note.originalText) { mutableStateOf(false) }
    val isInDb = inDb || note.verify == VerifyState.CONFIRMED || note.verify == VerifyState.CORRECTED
    // 标签/修改历史每次调用都会 split 出新集合；只在源字符串变化时重算，避免每次重组重复分配。
    val tagList = remember(note.id, note.tags) { note.tagList() }
    val historyLines = remember(note.id, note.editHistory) { note.historyLines() }
    // 用 derivedStateOf 收敛失效范围：只有被预览的那张卡片会随 previewImageUri 变化重组。
    val previewUri by vm.previewImageUri.collectAsStateWithLifecycle()
    val previewOpen by remember(note.mediaUri, vm) {
        derivedStateOf { note.mediaUri.isNotEmpty() && previewUri == note.mediaUri }
    }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = motion.defaultSpatialSpec<IntSize>()),
        shape = CardDefaults.shape,
        colors = CardDefaults.cardColors(),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                Text(
                    "#${index + 1}  ${note.sourceLabel()}",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.primary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TagChip(sceneLabel.ifEmpty { t(R.string.data_in_class) }, c.onAccentLight, c.accentLight, Modifier.padding(start = 6.dp))
                val verifyColor = when (note.verify) {
                    VerifyState.CONFIRMED, VerifyState.CORRECTED -> c.success
                    VerifyState.DOUBT -> c.warning
                    else -> c.textHint
                }
                val verifyBg = when (note.verify) {
                    VerifyState.CONFIRMED, VerifyState.CORRECTED -> c.successLight
                    VerifyState.DOUBT -> c.warningLight
                    else -> c.bg
                }
                val animatedVerifyColor by animateColorAsState(
                    targetValue = verifyColor,
                    animationSpec = motion.fastEffectsSpec(),
                    label = "verifyColor"
                )
                val animatedVerifyBg by animateColorAsState(
                    targetValue = verifyBg,
                    animationSpec = motion.fastEffectsSpec(),
                    label = "verifyBg"
                )
                TagChip(note.verifyLabel(), animatedVerifyColor, animatedVerifyBg, Modifier.padding(start = 6.dp))
            }
            if (createdAtText.isNotEmpty()) {
                Text(
                    t(R.string.components_created) + createdAtText,
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textHint,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                )
            } else {
                Spacer(Modifier.height(6.dp))
            }

            if (note.mediaType == MediaType.IMAGE && note.mediaUri.isNotEmpty()) {
                val (bitmap, failed) = rememberLocalBitmap(note.mediaUri, maxSide = 1200)
                val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
                if (failed) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                            .clip(MaterialTheme.shapes.medium).background(c.inputBg).padding(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = c.textHint,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            t(R.string.components_image_file_is_missing_or_wasn_t_migrated),
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textHint,
                            modifier = Modifier.padding(start = 6.dp)
                        )
                    }
                } else if (bitmap != null && imageBitmap != null) {
                    AnimatedVisibility(
                        visible = !previewOpen,
                        enter = fadeIn(animationSpec = motion.fastEffectsSpec()),
                        exit = fadeOut(animationSpec = motion.fastEffectsSpec())
                    ) {
                        val imgInteraction = remember { MutableInteractionSource() }
                        val imageBase = Modifier
                            .pressScale(imgInteraction)
                            .fillMaxWidth()
                            .height(170.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(
                                interactionSource = imgInteraction,
                                indication = LocalIndication.current,
                                onClickLabel = t(R.string.components_tap_to_view)
                            ) {
                                haptics.tick()
                                onOpenImage()
                            }
                        Box(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = t(R.string.components_tap_to_view),
                                modifier = if (sharedScope != null) {
                                    with(sharedScope) {
                                        imageBase.sharedElement(
                                            sharedContentState = rememberSharedContentState(key = "preview-image-${note.mediaUri}"),
                                            animatedVisibilityScope = this@AnimatedVisibility,
                                            boundsTransform = { _, _ -> motion.defaultSpatialSpec() }
                                        )
                                    }
                                } else imageBase,
                                contentScale = ContentScale.Crop
                            )
                            TagChip(
                                t(R.string.components_tap_to_view), Color.White, c.mask,
                                Modifier.align(Alignment.BottomEnd).padding(8.dp)
                            )
                        }
                    }
                }
            }
            if (note.mediaType == MediaType.AUDIO && note.mediaUri.isNotEmpty()) {
                val isRecordingNote = note.source == NoteSource.RECORDING
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    TagChip(t(R.string.capture_audio), c.onAccent, c.accent)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FlowButton(
                            when {
                                !audioPlaying -> t(R.string.components_play_audio)
                                audioPaused -> t(R.string.components_resume_playback)
                                else -> t(R.string.capture_pause)
                            },
                            onPlayAudio,
                            bg = c.primaryLight, fg = c.onPrimaryLight, height = 32.dp, fontSize = 11,
                            icon = if (audioPlaying && !audioPaused) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            iconSize = 14.dp
                        )
                        if (isRecordingNote && audioPlaying) {
                            FlowButton(
                                t(R.string.components_stop_playback),
                                onStopAudio,
                                bg = c.dangerLight, fg = c.onDangerLight, height = 32.dp, fontSize = 11,
                                icon = Icons.Rounded.Stop, iconSize = 13.dp
                            )
                        }
                        if (isRecordingNote) {
                            FlowButton(
                                when {
                                    audioTranscribing -> t(R.string.components_transcribing)
                                    note.text.trim().isEmpty() -> t(R.string.components_transcribe_to_text)
                                    else -> t(R.string.components_transcribe_again)
                                },
                                onTranscribeAudio,
                                bg = c.accentLight, fg = c.onAccentLight, height = 32.dp, fontSize = 11,
                                enabled = !audioTranscribing,
                                icon = Icons.Rounded.AutoAwesome, iconSize = 13.dp
                            )
                        }
                        if (note.text.trim().isNotEmpty()) {
                            FlowButton(
                                if (speaking) t(R.string.components_stop_reading) else t(R.string.components_read_aloud), onSpeak,
                                bg = if (speaking) c.dangerLight else c.accentLight,
                                fg = if (speaking) c.onDangerLight else c.onAccentLight,
                                height = 32.dp, fontSize = 11,
                                icon = if (speaking) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp, iconSize = 13.dp
                            )
                        }
                    }
                    if (audioPlaying && audioProgress != null) {
                        AudioProgressBar(progress = audioProgress, onSeek = onSeekAudio)
                    }
                }
            }
            if (!(note.mediaType == MediaType.AUDIO && note.mediaUri.isNotEmpty()) && note.text.trim().isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    FlowButton(
                        if (speaking) t(R.string.components_stop_reading) else t(R.string.components_read_aloud), onSpeak,
                        bg = if (speaking) c.dangerLight else c.accentLight,
                        fg = if (speaking) c.onDangerLight else c.onAccentLight,
                        height = 32.dp, fontSize = 11,
                        icon = if (speaking) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp, iconSize = 13.dp
                    )
                }
            }
            if (note.mediaType == MediaType.VIDEO && note.mediaUri.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    TagChip(t(R.string.capture_video), c.onAccent, c.accent)
                    Text(
                        t(R.string.components_in_note_video_playback_is_not_supported),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textHint, modifier = Modifier.padding(start = 8.dp).weight(1f)
                    )
                }
            }

            if (note.source == NoteSource.TRANSLATION && note.originalText.isNotEmpty() && note.originalText != note.text) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            t(R.string.components_original_translation_side_by_side),
                            style = MaterialTheme.typography.labelMedium,
                            color = c.primary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(t(R.string.components_cloud_translation_to_verify), style = MaterialTheme.typography.labelSmall, color = c.warning)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Column(
                            modifier = Modifier.weight(1f).clip(MaterialTheme.shapes.medium).background(c.inputBg).padding(10.dp)
                        ) {
                            Text(t(R.string.components_original), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                            Text(
                                note.originalText, style = MaterialTheme.typography.bodySmall, color = c.text,
                                maxLines = if (isLongText && !textExpanded) 6 else Int.MAX_VALUE,
                                overflow = if (isLongText && !textExpanded) TextOverflow.Ellipsis else TextOverflow.Clip,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(
                            modifier = Modifier.weight(1f).clip(MaterialTheme.shapes.medium).background(c.primaryLight).padding(10.dp)
                        ) {
                            Text(t(R.string.components_translation), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                            Text(
                                note.text, style = MaterialTheme.typography.bodySmall, color = c.text,
                                maxLines = if (isLongText && !textExpanded) 6 else Int.MAX_VALUE,
                                overflow = if (isLongText && !textExpanded) TextOverflow.Ellipsis else TextOverflow.Clip,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                    if (isLongText) {
                        FlowButton(
                            if (textExpanded) t(R.string.apppanels_collapse) else t(R.string.apppanels_expand),
                            { haptics.tick(); textExpanded = !textExpanded },
                            modifier = Modifier.padding(top = 6.dp), height = 30.dp, fontSize = 11,
                            bg = c.primaryLight, fg = c.onPrimaryLight,
                            icon = if (textExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, iconSize = 14.dp
                        )
                    }
                }
            } else if (note.source == NoteSource.RECORDING &&
                note.mediaType == MediaType.AUDIO && note.mediaUri.isNotEmpty() && note.text.trim().isEmpty()
            ) {
                Text(
                    t(R.string.components_this_recording_has_not_been_transcribed),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textHint,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Text(
                    note.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.text,
                    maxLines = if (isLongText && !textExpanded) 6 else Int.MAX_VALUE,
                    overflow = if (isLongText && !textExpanded) TextOverflow.Ellipsis else TextOverflow.Clip,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isLongText) {
                    FlowButton(
                        if (textExpanded) t(R.string.apppanels_collapse) else t(R.string.apppanels_expand),
                        { haptics.tick(); textExpanded = !textExpanded },
                        modifier = Modifier.padding(top = 6.dp), height = 30.dp, fontSize = 11,
                        bg = c.primaryLight, fg = c.onPrimaryLight,
                        icon = if (textExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, iconSize = 14.dp
                    )
                }
            }

            if (note.hasTags()) {
                FlowRow(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    for (tag in tagList) {
                        TagChip(tag, c.onAccentLight, c.accentLight, Modifier.padding(end = 6.dp, bottom = 6.dp))
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(
                    t(R.string.components_source) + note.sourceRef,
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textHint,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                Text(
                    t(R.string.components_confidence) + note.confidencePercent().toString() + "%",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (note.confidence >= 0.75) c.success else c.warning,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }

            if (note.hasHistory()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(
                        t(R.string.data_corrected) + " " + historyLines.size.toString() + " " + t(R.string.components_times),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.success, modifier = Modifier.weight(1f)
                    )
                    FlowButton(
                        if (showHistory) t(R.string.apppanels_collapse) else t(R.string.components_view), { showHistory = !showHistory },
                        bg = c.primaryLight, fg = c.onPrimaryLight, height = 30.dp, fontSize = 11
                    )
                }
                AnimatedVisibility(
                    visible = showHistory,
                    enter = expandVertically(animationSpec = MaterialTheme.motionScheme.fastSpatialSpec()) +
                        fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                    exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.fastSpatialSpec()) +
                        fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                            .clip(MaterialTheme.shapes.medium).background(c.inputBg).padding(10.dp)
                    ) {
                        for (line in historyLines) {
                            Text(
                                line,
                                style = MaterialTheme.typography.labelSmall,
                                color = c.textSecondary,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                }
            }

            val confirmBg by animateColorAsState(
                targetValue = if (isInDb) c.inputBg else c.success,
                animationSpec = motion.fastEffectsSpec(),
                label = "noteConfirmBg"
            )
            val confirmFg by animateColorAsState(
                targetValue = if (isInDb) c.textHint else c.onSuccess,
                animationSpec = motion.fastEffectsSpec(),
                label = "noteConfirmFg"
            )
            Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                FlowButton(
                    if (isInDb) t(R.string.components_saved_counts_toward_profile) else t(R.string.components_save_to_library),
                    { if (!isInDb) { haptics.confirm(); onConfirm() } },
                    modifier = Modifier.weight(0.6f), height = 42.dp, fontSize = 13, bold = true,
                    enabled = !isInDb,
                    bg = confirmBg, fg = confirmFg,
                    icon = if (isInDb) Icons.Rounded.CheckCircle else Icons.Rounded.Check, iconSize = 15.dp
                )
                Spacer(Modifier.width(8.dp))
                if (isInDb) {
                    FlowButton(
                        t(R.string.components_undo_save), { haptics.reject(); onRevoke() }, modifier = Modifier.weight(0.4f), height = 42.dp, fontSize = 13, bold = true,
                        bg = c.primaryLight, fg = c.onPrimaryLight,
                        icon = Icons.AutoMirrored.Rounded.Undo, iconSize = 15.dp
                    )
                } else {
                    FlowButton(
                        t(R.string.components_edit_note), { haptics.tick(); onCorrect() }, modifier = Modifier.weight(0.4f), height = 42.dp, fontSize = 13, bold = true,
                        bg = c.warningLight, fg = c.onWarningLight,
                        icon = Icons.Rounded.Edit, iconSize = 15.dp
                    )
                }
            }
            FlowButton(
                if (optimizing) t(R.string.components_optimizing) else t(R.string.components_ai_optimize_note), { haptics.tick(); onOptimize() },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                bg = c.primaryLight, fg = c.onPrimaryLight, height = 40.dp, fontSize = 13, bold = true,
                enabled = !optimizing, icon = Icons.Rounded.AutoAwesome, iconSize = 15.dp
            )
            FlowButton(
                t(R.string.components_find_doubts_with_profile), { haptics.tick(); onDoubt() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                bg = c.accentLight, fg = c.onAccentLight, height = 40.dp, fontSize = 13, bold = true,
                icon = Icons.Rounded.Search, iconSize = 15.dp
            )
            AnimatedVisibility(
                visible = !isInDb,
                enter = expandVertically(animationSpec = motion.fastSpatialSpec()) +
                    fadeIn(animationSpec = motion.fastEffectsSpec()),
                exit = shrinkVertically(animationSpec = motion.fastSpatialSpec()) +
                    fadeOut(animationSpec = motion.fastEffectsSpec())
            ) {
                FlowButton(
                    t(R.string.components_delete_note), { haptics.reject(); onDelete() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    bg = c.dangerLight, fg = c.onDangerLight, height = 40.dp, fontSize = 13,
                    icon = Icons.Rounded.Delete, iconSize = 15.dp
                )
            }
        }
    }
}
