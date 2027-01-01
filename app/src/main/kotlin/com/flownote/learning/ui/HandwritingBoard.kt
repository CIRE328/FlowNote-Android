package com.flownote.learning.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class HStroke(val points: MutableList<Offset>, val color: Color, val width: Float, val eraser: Boolean)

private val PEN_COLORS = listOf(
    Color(0xFF212121), Color(0xFFE53935), Color(0xFF1E88E5), Color(0xFF43A047), Color(0xFFFB8C00)
)

@Composable
fun HandwritingBoard(onSave: (String) -> Unit, onInkChanged: (Boolean) -> Unit = {}) {
    val c = flowColors()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val dark = isDarkFlow()
    val paperColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val paperArgb = paperColor.toArgb()
    val context = LocalContext.current
    val toast = rememberToast()
    val scope = rememberCoroutineScope()
    val strokes = remember { mutableStateListOf<HStroke>() }
    val pathCache = remember { ArrayList<Path?>() }
    // 深色模式下纸面为深色：把默认第一个黑色笔替换为白色笔，其余颜色保持不变。
    val penColors = remember(dark) {
        if (dark) listOf(Color(0xFFFFFFFF)) + PEN_COLORS.drop(1) else PEN_COLORS
    }
    var strokeVersion by remember { mutableIntStateOf(0) }
    var hasEraser by remember { mutableStateOf(false) }
    var penColor by remember(dark) { mutableStateOf(penColors[0]) }
    var penWidthDp by remember { mutableFloatStateOf(3f) }
    var eraserWidthDp by remember { mutableFloatStateOf(20f) }
    val penSliderState = remember { SliderState(3f, 0, 1f..16f) }
    val eraserSliderState = remember { SliderState(20f, 0, 6f..60f) }
    penSliderState.value = penWidthDp
    eraserSliderState.value = eraserWidthDp
    var eraserOn by remember { mutableStateOf(false) }
    var hasInk by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var confirmClear by remember { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current

    LaunchedEffect(hasInk) { onInkChanged(hasInk) }

    fun startStroke(offset: Offset) {
        val width = with(density) { (if (eraserOn) eraserWidthDp.dp else penWidthDp.dp).toPx() }
        strokes.add(HStroke(mutableListOf(offset), penColor, width, eraserOn))
        pathCache.add(null)
        if (eraserOn) hasEraser = true
        strokeVersion++
        hasInk = true
    }

    fun addPoint(offset: Offset) {
        if (strokes.isEmpty()) return
        val last = strokes.last()
        if (last.points.size > 400) return
        // 就地追加当前笔迹点，只递增版本号触发 Canvas 重绘，避免每个触摸点复制整段点列表。
        last.points.add(offset)
        strokeVersion++
    }

    fun exportBitmap(): Bitmap? {
        if (canvasSize.width <= 0 || canvasSize.height <= 0) return null
        val transparent = Bitmap.createBitmap(canvasSize.width, canvasSize.height, Bitmap.Config.ARGB_8888)
        var finalBmp: Bitmap? = null
        var succeeded = false
        try {
            val canvas = Canvas(transparent)
            for (s in strokes) {
                if (s.points.isEmpty()) continue
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    strokeWidth = s.width
                    if (s.eraser) {
                        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                        color = android.graphics.Color.BLACK
                    } else {
                        color = s.color.toArgb()
                    }
                }
                if (s.points.size == 1) {
                    val p = s.points[0]
                    canvas.drawPoint(p.x, p.y, paint.apply { style = Paint.Style.FILL })
                } else {
                    val path = smoothAndroidPath(s.points)
                    canvas.drawPath(path, paint)
                }
            }
            val composed = Bitmap.createBitmap(canvasSize.width, canvasSize.height, Bitmap.Config.ARGB_8888)
            finalBmp = composed
            val fc = Canvas(composed)
            fc.drawColor(paperArgb)
            fc.drawBitmap(transparent, 0f, 0f, null)
            succeeded = true
            return composed
        } finally {
            // 无论成功还是中途抛异常（OOM / 绘制失败），临时透明层与未交付的合成层都要释放。
            transparent.recycle()
            if (!succeeded) {
                val leaked = finalBmp
                if (leaked != null && !leaked.isRecycled) leaked.recycle()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
            .padding(start = 16.dp, end = 16.dp, top = screenTopPadding(), bottom = screenBottomPadding())
    ) {
        // M3E FloatingToolbar：浮动工具栏承载画笔颜色、橡皮擦切换、清空与当前工具的粗细调节。
        // 右侧固定一列放置橡皮与清空，使两者上下对齐，左侧粗细调节相应缩短。
        HorizontalFloatingToolbar(
            expanded = true,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).height(112.dp),
            shape = RoundedCornerShape(12.dp),
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
                toolbarContainerColor = c.card,
                toolbarContentColor = c.text
            ),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(start = 6.dp, end = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Brush,
                            contentDescription = t(R.string.handwriting_brush),
                            tint = c.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            t(R.string.handwriting_brush),
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textSecondary
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).selectableGroup().horizontalScroll(rememberScrollState())
                    ) {
                        for (color in penColors) {
                            val selected = penColor == color && !eraserOn
                            val colorHex = ColorUtils.hexString(color.toArgb())
                            val interaction = remember { MutableInteractionSource() }
                            val dotSize by animateDpAsState(
                                targetValue = if (selected) 30.dp else 24.dp,
                                animationSpec = motion.fastSpatialSpec(),
                                label = "penDotSize"
                            )
                            val borderWidth by animateDpAsState(
                                targetValue = if (selected) 3.dp else 1.dp,
                                animationSpec = motion.fastEffectsSpec(),
                                label = "penDotBorder"
                            )
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .pressScale(interaction, pressedScale = 0.88f)
                                    .clip(CircleShape)
                                    .selectable(
                                        selected = selected,
                                        interactionSource = interaction,
                                        indication = LocalIndication.current,
                                        role = Role.RadioButton
                                    ) {
                                        haptics.tick()
                                        penColor = color
                                        eraserOn = false
                                    }
                                    .semantics { contentDescription = t(R.string.handwriting_brush) + " " + colorHex },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(dotSize)
                                        .clip(CircleShape)
                                        .background(color)
                                        .border(borderWidth, if (selected) c.primary else c.divider, CircleShape)
                                )
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    if (eraserOn) {
                        Text(
                            t(R.string.handwriting_eraser_size), style = MaterialTheme.typography.labelSmall, color = c.textSecondary,
                            modifier = Modifier.width(58.dp)
                        )
                        Slider(
                            state = eraserSliderState,
                            onValueChange = { eraserWidthDp = it },
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            eraserWidthDp.roundToInt().toString(), style = MaterialTheme.typography.labelSmall, color = c.textHint,
                            modifier = Modifier.width(24.dp)
                        )
                    } else {
                        Text(
                            t(R.string.handwriting_brush_size), style = MaterialTheme.typography.labelSmall, color = c.textSecondary,
                            modifier = Modifier.width(58.dp)
                        )
                        Slider(
                            state = penSliderState,
                            onValueChange = { penWidthDp = it },
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            penWidthDp.roundToInt().toString(), style = MaterialTheme.typography.labelSmall, color = c.textHint,
                            modifier = Modifier.width(24.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Column(
                modifier = Modifier.fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
            ) {
                FilledTonalToggleButton(
                    checked = eraserOn,
                    onCheckedChange = { checked ->
                        haptics.toggle()
                        eraserOn = checked
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixNormal,
                            contentDescription = t(R.string.handwriting_eraser),
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            t(R.string.handwriting_eraser),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                FlowButton(
                    text = t(R.string.handwriting_clear),
                    onClick = { if (hasInk) { haptics.tick(); confirmClear = true } },
                    modifier = Modifier.width(48.dp),
                    bg = c.warningLight,
                    fg = c.onWarningLight,
                    height = 32.dp,
                    radius = 8.dp,
                    horizontalPadding = 4.dp
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(MaterialTheme.shapes.small)
                .background(paperColor)
                .semantics { contentDescription = t(R.string.handwriting_handwriting_canvas) }
                .onSizeChanged { canvasSize = it }
                .pointerInput(penColor, eraserOn, penWidthDp, eraserWidthDp) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            haptics.threshold()
                            startStroke(offset)
                        },
                        onDrag = { change, _ -> addPoint(change.position) },
                        onDragEnd = {},
                        onDragCancel = {}
                    )
                }
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        compositingStrategy = if (hasEraser) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                    )
            ) {
                @Suppress("UNUSED_VARIABLE")
                val redrawTick = strokeVersion
                val lastIndex = strokes.lastIndex
                for (i in strokes.indices) {
                    val s = strokes[i]
                    if (s.points.isEmpty()) continue
                    if (s.points.size == 1) {
                        drawCircle(
                            color = if (s.eraser) Color.Transparent else s.color,
                            radius = s.width / 2,
                            center = s.points[0],
                            blendMode = if (s.eraser) BlendMode.Clear else BlendMode.SrcOver
                        )
                    } else {
                        // 已完成笔迹复用缓存的 Path，仅当前正在书写的笔画每帧重建路径。
                        val path = if (i == lastIndex) {
                            smoothComposePath(s.points)
                        } else {
                            var cached = pathCache.getOrNull(i)
                            if (cached == null) {
                                cached = smoothComposePath(s.points)
                                if (i < pathCache.size) pathCache[i] = cached
                            }
                            cached
                        }
                        drawPath(
                            path = path,
                            color = if (s.eraser) paperColor else s.color,
                            style = Stroke(width = s.width, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            blendMode = if (s.eraser) BlendMode.Clear else BlendMode.SrcOver
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = saving,
            enter = fadeIn(animationSpec = motion.fastEffectsSpec()),
            exit = fadeOut(animationSpec = motion.fastEffectsSpec())
        ) {
            FlowWavyProgress(
                progress = null,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                color = c.primary,
                trackColor = c.bg
            )
        }
        Spacer(Modifier.height(8.dp))
        FlowButton(
            if (saving) t(R.string.handwriting_saving) else t(R.string.handwriting_save_as_note),
            {
                if (saving) return@FlowButton
                if (!hasInk) {
                    toast(t(R.string.handwriting_nothing_written_yet))
                    return@FlowButton
                }
                if (canvasSize.width <= 0 || canvasSize.height <= 0) {
                    toast(t(R.string.handwriting_canvas_is_not_ready_yet_please_try))
                    return@FlowButton
                }
                haptics.confirm()
                saving = true
                scope.launch {
                    val uri = try {
                        val bmp = withContext(Dispatchers.Default) { exportBitmap() }
                        if (bmp != null) {
                            try {
                                withContext(Dispatchers.IO) { AppContainer.mediaUseCases.saveHandwritingPng(context, bmp) }
                            } finally {
                                // 保存成功、失败或协程被取消都要回收导出位图，避免异常路径泄漏。
                                bmp.recycle()
                            }
                        } else null
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    } finally {
                        saving = false
                    }
                    if (uri != null) onSave(uri) else toast(t(R.string.handwriting_save_failed) + t(R.string.aicapability_failed_to_read_file))
                }
            },
            modifier = Modifier.fillMaxWidth(), height = 46.dp, fontSize = 14, bold = true, enabled = !saving
        )
    }

    if (confirmClear) {
        FlowDialog(
            title = t(R.string.handwriting_clear_board),
            message = t(R.string.handwriting_this_will_clear_all_handwriting_clear),
            confirmText = t(R.string.handwriting_clear),
            onConfirm = {
                strokes.clear()
                pathCache.clear()
                hasEraser = false
                strokeVersion++
                hasInk = false
                confirmClear = false
            },
            onDismiss = { confirmClear = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }
}

/** 使用中点二次贝塞尔曲线平滑折线笔迹（Compose Path）。 */
private fun smoothComposePath(points: List<Offset>): Path {
    val path = Path()
    path.moveTo(points[0].x, points[0].y)
    if (points.size == 2) {
        path.lineTo(points[1].x, points[1].y)
        return path
    }
    for (i in 1 until points.size - 1) {
        val p = points[i]
        val next = points[i + 1]
        val mid = Offset((p.x + next.x) / 2f, (p.y + next.y) / 2f)
        path.quadraticTo(p.x, p.y, mid.x, mid.y)
    }
    val last = points.last()
    path.lineTo(last.x, last.y)
    return path
}

/** 导出位图时使用同样的中点二次曲线平滑，避免画布与导出结果不一致。 */
private fun smoothAndroidPath(points: List<Offset>): android.graphics.Path {
    val path = android.graphics.Path()
    path.moveTo(points[0].x, points[0].y)
    if (points.size == 2) {
        path.lineTo(points[1].x, points[1].y)
        return path
    }
    for (i in 1 until points.size - 1) {
        val p = points[i]
        val next = points[i + 1]
        val midX = (p.x + next.x) / 2f
        val midY = (p.y + next.y) / 2f
        path.quadTo(p.x, p.y, midX, midY)
    }
    val last = points.last()
    path.lineTo(last.x, last.y)
    return path
}
