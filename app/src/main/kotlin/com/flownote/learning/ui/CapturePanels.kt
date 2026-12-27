package com.flownote.learning.ui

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
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flownote.learning.R
import com.flownote.learning.model.formatDateOnly
import com.flownote.learning.model.formatTimeOfDay
import com.flownote.learning.model.t
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun FullScreenDialog(visible: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    var keep by remember { mutableStateOf(visible) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            keep = true
            delay(16.milliseconds)
            shown = true
        } else {
            shown = false
            if (keep) {
                delay(320.milliseconds)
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
internal fun CaptureCreatedStat(createdAt: Long, modifier: Modifier = Modifier) {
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
internal fun androidx.compose.foundation.layout.RowScope.CaptureStat(label: String, value: Int, color: Color, weight: Float) {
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
internal fun VoiceCapturePanel(onTogglePause: () -> Unit) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme
    val vm: FlowNoteViewModel = viewModel()
    val vmVoiceActive by vm.voiceActive.collectAsStateWithLifecycle()
    val vmVoiceMode by vm.voiceMode.collectAsStateWithLifecycle()
    val voicePaused by vm.voicePaused.collectAsStateWithLifecycle()
    val vmVoiceText by vm.voiceText.collectAsStateWithLifecycle()
    val voiceScroll = rememberScrollState()
    val voiceActive = vmVoiceActive && vmVoiceMode == "realtime"
    LaunchedEffect(vmVoiceText, voiceActive) {
        if (voiceActive) {
            delay(30.milliseconds)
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
                        if (voicePaused) t(R.string.capture_paused_tap_resume_to_continue) else t(R.string.capture_live_transcribing_recognized_text),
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
                        if (voiceText.isNotEmpty()) voiceText else t(R.string.capture_recognized_text_appears_here_in_real),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (voiceText.isNotEmpty()) c.text else c.textHint
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

internal fun formatRecordDuration(ms: Long): String {
    val totalSeconds = maxOf(0L, ms) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) "%d:%02d:%02d".format(java.util.Locale.US, hours, minutes, seconds)
    else "%02d:%02d".format(java.util.Locale.US, minutes, seconds)
}

@Composable
internal fun RecordingCapturePanel(onTogglePause: () -> Unit) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme
    val vm: FlowNoteViewModel = viewModel()
    val vmVoiceActive by vm.voiceActive.collectAsStateWithLifecycle()
    val vmVoiceMode by vm.voiceMode.collectAsStateWithLifecycle()
    val voicePaused by vm.voicePaused.collectAsStateWithLifecycle()
    val recordElapsedMs by vm.recordElapsedMs.collectAsStateWithLifecycle()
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
internal fun CaptureTile(icon: ImageVector, label: String, active: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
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
