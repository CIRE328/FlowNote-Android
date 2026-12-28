package com.flownote.learning.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.t

/**
 * 笔记页音频播放进度状态：只在进度条小部件内读取，避免进度刷新导致整页笔记列表重组。
 * 标 @Stable：内部字段全部是 mutableStateOf，变更会自行触发读取方重组，
 * 不加注解时 Compose 会把 NoteCard 的该参数判为不稳定，连带整张卡片无法跳过重组。
 */
@Stable
class AudioPlaybackProgress {
    var positionMs by mutableStateOf(0)
    var durationMs by mutableStateOf(0)
}

private fun formatAudioTime(ms: Long): String {
    val totalSeconds = maxOf(0L, ms) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) "%d:%02d:%02d".format(java.util.Locale.US, hours, minutes, seconds)
    else "%02d:%02d".format(java.util.Locale.US, minutes, seconds)
}

@Composable
internal fun AudioProgressBar(progress: AudioPlaybackProgress, onSeek: (Int) -> Unit) {
    val c = flowColors()
    val duration = progress.durationMs.coerceAtLeast(0)
    val position = progress.positionMs.coerceIn(0, if (duration > 0) duration else Int.MAX_VALUE)
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val maxValue = if (duration > 0) duration.toFloat() else 1f
    val shownMs = if (dragging) dragValue.toInt() else position
    val sliderState = remember(maxValue) { SliderState(0f, 0, 0f..maxValue) }
    sliderState.value = (if (dragging) dragValue else position.toFloat()).coerceIn(0f, maxValue)
    Column(modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 10.dp)) {
        Slider(
            state = sliderState,
            onValueChange = { value ->
                if (duration > 0) {
                    dragging = true
                    dragValue = value.coerceIn(0f, maxValue)
                }
            },
            onValueChangeFinished = {
                if (dragging) {
                    val target = dragValue.toInt().coerceIn(0, duration)
                    dragging = false
                    onSeek(target)
                }
            },
            enabled = duration > 0,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .semantics { contentDescription = t(R.string.components_audio_playback_progress) }
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
            Text(formatAudioTime(shownMs.toLong()), style = MaterialTheme.typography.labelSmall, color = c.textHint)
            Spacer(Modifier.weight(1f))
            Text(formatAudioTime(duration.toLong()), style = MaterialTheme.typography.labelSmall, color = c.textHint)
        }
    }
}
