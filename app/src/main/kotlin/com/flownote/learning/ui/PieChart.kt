package com.flownote.learning.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.ProfileSlice
import com.flownote.learning.model.t
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.PI
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** 扇区上限：与 [sliceColors] 的 7 个颜色、ProfileEngine.MAX_SLICES 对齐，动画池按这个长度固定分配。 */
private const val PIE_MAX_SLICES = 7

@Composable
fun PieChart(slices: List<ProfileSlice>, centerLabel: String, onSliceTap: (Int) -> Unit) {
    val c = flowColors()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val scheme = MaterialTheme.colorScheme
    // 使用 M3 角色色而非 error/透明度造色，且最多 7 个扇区正好覆盖。
    val sliceColors: List<Color> = remember(scheme) {
        listOf(
            scheme.primary, scheme.secondary, scheme.tertiary,
            scheme.primaryFixedDim, scheme.secondaryFixedDim, scheme.tertiaryFixedDim, scheme.outline
        )
    }
    var selectedIndex by remember(slices) { mutableStateOf(-1) }
    val total = slices.sumOf { it.count }
    // 使用 Expressive 慢速空间动效让扇区从 0 扫入
    val sweepSpec = motion.slowSpatialSpec<Float>()
    val sweepProgress = remember(slices) { Animatable(0f) }
    LaunchedEffect(slices) {
        sweepProgress.snapTo(0f)
        sweepProgress.animateTo(1f, animationSpec = sweepSpec)
    }
    // 选中扇区：沿扇区角平分线外移并轻微放大，用 Expressive 弹簧平滑过渡。
    // 用固定长度的 Animatable 池：在随数据变长的循环里调 animateFloatAsState 会因状态槽按位置
    // 复用而错位；而用「单个索引动画 + 距离换算」会让动画途经的扇区短暂拿到满强度（依次闪一下）。
    val selectionStates = remember { List(PIE_MAX_SLICES) { Animatable(0f) } }
    LaunchedEffect(selectedIndex) {
        selectionStates.forEachIndexed { i, anim ->
            anim.animateTo(if (i == selectedIndex) 1f else 0f, motion.defaultSpatialSpec())
        }
    }
    fun select(index: Int) {
        haptics.tick()
        selectedIndex = index
        onSliceTap(index)
    }
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.fillMaxWidth(0.72f).widthIn(max = 260.dp).aspectRatio(1f),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = t(R.string.pie_tap_a_slice_to_view_sources) }
                    .pointerInput(slices) {
                        detectTapGestures { offset ->
                            if (total <= 0) return@detectTapGestures
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val side = min(size.width, size.height).toFloat()
                            val radius = side * 0.40f
                            val inner = side * 0.20f
                            val dx = offset.x - center.x
                            val dy = offset.y - center.y
                            val distance = sqrt((dx * dx + dy * dy).toDouble()).toFloat()
                            if (distance > radius || distance < inner) return@detectTapGestures
                            var angle = atan2(dy.toDouble(), dx.toDouble()) + PI / 2
                            if (angle < 0) angle += PI * 2
                            var acc = 0.0
                            for (i in slices.indices) {
                                acc += slices[i].count.toDouble() / total * PI * 2
                                if (angle <= acc) {
                                    select(i)
                                    break
                                }
                            }
                        }
                    }
            ) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val side = min(size.width, size.height)
                val radius = side * 0.40f
                val inner = side * 0.20f
                if (total > 0) {
                    val progress = sweepProgress.value
                    var start = -90f
                    for (i in slices.indices) {
                        val sweep = slices[i].count.toFloat() / total * 360f
                        val animatedSweep = sweep * progress
                        val sel = selectionStates.getOrNull(i)?.value ?: 0f
                        val midRad = Math.toRadians((start + sweep / 2f).toDouble())
                        val offsetDist = 10.dp.toPx() * sel
                        val sliceCenter = Offset(
                            center.x + (cos(midRad) * offsetDist).toFloat(),
                            center.y + (sin(midRad) * offsetDist).toFloat()
                        )
                        val sliceRadius = radius * (1f + 0.05f * sel)
                        val topLeft = Offset(sliceCenter.x - sliceRadius, sliceCenter.y - sliceRadius)
                        val arcSize = Size(sliceRadius * 2, sliceRadius * 2)
                        drawArc(
                            color = sliceColors[i % sliceColors.size],
                            startAngle = start, sweepAngle = animatedSweep, useCenter = true,
                            topLeft = topLeft, size = arcSize
                        )
                        drawArc(
                            color = if (sel > 0.5f) c.card else c.card.copy(alpha = 0.9f),
                            startAngle = start, sweepAngle = animatedSweep, useCenter = false,
                            topLeft = topLeft, size = arcSize,
                            style = Stroke(width = (1.dp + 1.dp * sel).toPx())
                        )
                        start += sweep
                    }
                    drawCircle(color = c.card, radius = inner, center = center)
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                AnimatedContent(
                    targetState = centerLabel,
                    transitionSpec = {
                        (fadeIn(animationSpec = motion.fastEffectsSpec<Float>()) +
                            scaleIn(animationSpec = motion.fastSpatialSpec<Float>(), initialScale = 0.8f))
                            .togetherWith(
                                fadeOut(animationSpec = motion.fastEffectsSpec<Float>()) +
                                    scaleOut(animationSpec = motion.fastSpatialSpec<Float>(), targetScale = 0.8f)
                            )
                    },
                    label = "pieCenterLabel"
                ) { label ->
                    Text(label, style = MaterialTheme.typography.titleMedium, color = c.text)
                }
                Text(t(R.string.pie_records), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp))
            }
        }
        FlowRow(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
            for ((index, slice) in slices.withIndex()) {
                val pct = (slice.ratio * 100).roundToLong().toString() + "%"
                key(index) {
                    val interaction = remember { MutableInteractionSource() }
                    val isSelected = selectedIndex == index
                    val legendBg by animateColorAsState(
                        targetValue = if (isSelected) c.primaryLight else Color.Transparent,
                        animationSpec = motion.fastEffectsSpec(),
                        label = "legendBg"
                    )
                    val legendFg by animateColorAsState(
                        targetValue = if (isSelected) c.onPrimaryLight else c.textSecondary,
                        animationSpec = motion.fastEffectsSpec(),
                        label = "legendFg"
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(end = 4.dp, bottom = 4.dp)
                            .heightIn(min = 48.dp)
                            .pressScale(interaction, pressedScale = 0.92f)
                            .clip(MaterialTheme.shapes.small)
                            .background(legendBg)
                            .clickable(
                                interactionSource = interaction,
                                indication = LocalIndication.current,
                                role = Role.Button,
                                onClickLabel = slice.label + " " + pct
                            ) { select(index) }
                            .semantics {
                                contentDescription = slice.label + " " + pct
                                selected = isSelected
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(sliceColors[index % sliceColors.size])
                        )
                        Text(slice.label, style = MaterialTheme.typography.labelMedium, color = legendFg, modifier = Modifier.padding(start = 6.dp))
                        Text(
                            pct,
                            style = MaterialTheme.typography.labelMedium,
                            color = c.textHint, modifier = Modifier.padding(start = 6.dp)
                        )
                    }
                }
            }
        }
    }
}
