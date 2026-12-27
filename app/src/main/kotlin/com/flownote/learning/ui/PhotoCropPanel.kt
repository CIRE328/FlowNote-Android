package com.flownote.learning.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

private const val CROP_MIN_SELECTION = 0.08f

private fun fitRect(container: IntSize, imgW: Int, imgH: Int): Rect {
    if (container.width <= 0 || container.height <= 0 || imgW <= 0 || imgH <= 0) return Rect.Zero
    val scale = min(container.width.toFloat() / imgW, container.height.toFloat() / imgH)
    val w = imgW * scale
    val h = imgH * scale
    val left = (container.width - w) / 2f
    val top = (container.height - h) / 2f
    return Rect(left, top, left + w, top + h)
}

/** 读取相机 JPEG 并按 EXIF 方向旋转为正向位图，最大边限制 4096px 以控制内存占用。 */
private fun loadOrientedBitmap(path: String): Bitmap? {
    val file = File(path.removePrefix("file://"))
    if (!file.exists() || file.length() <= 0) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
    if (maxSide <= 0) return null
    var sample = 1
    while (maxSide / sample > 4096) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
    val orientation = readExifOrientation(file)
    if (orientation == 1) return bmp
    val matrix = Matrix()
    when (orientation) {
        2 -> matrix.setScale(-1f, 1f)
        3 -> matrix.setRotate(180f)
        4 -> {
            matrix.setRotate(180f)
            matrix.postScale(-1f, 1f)
        }
        5 -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        6 -> matrix.setRotate(90f)
        7 -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        8 -> matrix.setRotate(-90f)
    }
    return try {
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        if (rotated !== bmp) bmp.recycle()
        rotated
    } catch (e: Throwable) {
        bmp
    }
}

private fun readExifOrientation(file: File): Int {
    return try {
        file.inputStream().use { ins ->
            val soi = ByteArray(2)
            if (ins.read(soi) != 2 || (soi[0].toInt() and 0xFF) != 0xFF || (soi[1].toInt() and 0xFF) != 0xD8) return 1
            while (true) {
                var b = ins.read()
                if (b < 0) return 1
                if (b != 0xFF) continue
                var marker = ins.read()
                while (marker == 0xFF) marker = ins.read()
                if (marker < 0) return 1
                val m = marker and 0xFF
                if (m == 0xD9 || m == 0xDA) return 1
                if (m in 0xD0..0xD7 || m == 0x01) continue
                val hi = ins.read()
                val lo = ins.read()
                if (hi < 0 || lo < 0) return 1
                val len = ((hi shl 8) or lo) - 2
                if (len < 0) return 1
                val data = ByteArray(len)
                var off = 0
                while (off < len) {
                    val r = ins.read(data, off, len - off)
                    if (r < 0) break
                    off += r
                }
                if (m == 0xE1 && len >= 14 &&
                    data[0] == 'E'.code.toByte() && data[1] == 'x'.code.toByte() &&
                    data[2] == 'i'.code.toByte() && data[3] == 'f'.code.toByte() &&
                    data[4] == 0.toByte() && data[5] == 0.toByte()
                ) {
                    return parseTiffOrientation(data, 6)
                }
            }
            1
        }
    } catch (e: Exception) {
        1
    }
}

private fun parseTiffOrientation(d: ByteArray, base: Int): Int {
    if (base + 8 > d.size) return 1
    val little = d[base] == 'I'.code.toByte() && d[base + 1] == 'I'.code.toByte()
    val big = d[base] == 'M'.code.toByte() && d[base + 1] == 'M'.code.toByte()
    if (!little && !big) return 1
    fun u16(o: Int): Int {
        if (o < 0 || o + 2 > d.size) return 0
        return if (little) (d[o].toInt() and 0xFF) or ((d[o + 1].toInt() and 0xFF) shl 8)
        else ((d[o].toInt() and 0xFF) shl 8) or (d[o + 1].toInt() and 0xFF)
    }
    fun u32(o: Int): Int {
        if (o < 0 || o + 4 > d.size) return 0
        return if (little) (d[o].toInt() and 0xFF) or ((d[o + 1].toInt() and 0xFF) shl 8) or
            ((d[o + 2].toInt() and 0xFF) shl 16) or ((d[o + 3].toInt() and 0xFF) shl 24)
        else ((d[o].toInt() and 0xFF) shl 24) or ((d[o + 1].toInt() and 0xFF) shl 16) or
            ((d[o + 2].toInt() and 0xFF) shl 8) or (d[o + 3].toInt() and 0xFF)
    }
    val ifd = base + u32(base + 4)
    if (ifd < base || ifd + 2 > d.size) return 1
    val count = u16(ifd)
    for (i in 0 until count) {
        val entry = ifd + 2 + i * 12
        if (entry + 12 > d.size) break
        if (u16(entry) == 0x0112) {
            val v = u16(entry + 8)
            if (v in 1..8) return v
        }
    }
    return 1
}

/**
 * 主图位图的持有者：负责在位图被替换或面板离开组合时 recycle()，
 * 并保证仍有导出任务（保存整张 / 裁剪保存）在读取时不会回收，避免 “trying to use a recycled bitmap”。
 * 所有方法都只在主线程调用（LaunchedEffect / 组合回调 / rememberCoroutineScope 续体），不需要额外加锁。
 */
private class CropBitmapHolder {
    private var current: Bitmap? = null
    private var readers = 0
    private var disposed = false
    private val pending = mutableListOf<Bitmap>()

    /** 安装新位图；旧实例在没有读取者时立即回收，否则等读取结束后回收。 */
    fun install(next: Bitmap?) {
        val old = current
        if (old === next) return
        current = next
        if (old != null && old !== next && !old.isRecycled) {
            if (readers == 0) old.recycle() else pending.add(old)
        }
    }

    /** 导出任务开始读取前调用；返回非空时必须配对调用 [release]。 */
    fun acquire(): Bitmap? {
        val b = current
        if (b == null || b.isRecycled) return null
        readers++
        return b
    }

    fun release() {
        if (readers > 0) readers--
        if (readers == 0) drain()
    }

    /** 面板离开组合或图片路径变化时调用：立即回收主图，仍被读取的位图等读取结束后回收。 */
    fun dispose() {
        disposed = true
        if (readers == 0) drain()
    }

    private fun drain() {
        if (disposed) {
            val b = current
            current = null
            if (b != null && !b.isRecycled) b.recycle()
        }
        for (p in pending) {
            if (!p.isRecycled) p.recycle()
        }
        pending.clear()
    }
}

private fun saveBitmapJpeg(context: android.content.Context, bitmap: Bitmap, quality: Int = 92): String? {
    return try {
        val file = File(context.filesDir, "photo_" + System.currentTimeMillis() + ".jpg")
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out) }
        if (file.length() > 0) "file://" + file.absolutePath else {
            file.delete()
            null
        }
    } catch (e: Exception) {
        null
    }
}

private fun cropAndSave(context: android.content.Context, source: Bitmap, sel: Rect): String? {
    val bw = source.width
    val bh = source.height
    if (bw <= 1 || bh <= 1) return null
    val left = (sel.left * bw).roundToInt().coerceIn(0, bw - 1)
    val top = (sel.top * bh).roundToInt().coerceIn(0, bh - 1)
    val right = (sel.right * bw).roundToInt().coerceIn(left + 1, bw)
    val bottom = (sel.bottom * bh).roundToInt().coerceIn(top + 1, bh)
    val w = right - left
    val h = bottom - top
    if (w <= 0 || h <= 0) return null
    return try {
        val cropped = if (left == 0 && top == 0 && w == bw && h == bh) source
        else Bitmap.createBitmap(source, left, top, w, h)
        val uri = saveBitmapJpeg(context, cropped)
        if (cropped !== source) cropped.recycle()
        uri
    } catch (e: Exception) {
        null
    }
}

/**
 * 系统相机拍照后的框选裁剪面板：
 *  - 拖动空白处重新框选区域；
 *  - 拖动选区内部移动选区，拖动四角手柄调整大小；
 *  - 支持「完成裁剪」保存选区、「使用整张」保存原图、「重新拍摄」再次调起系统相机。
 */
@Composable
fun PhotoCropPanel(
    imagePath: String,
    onConfirm: (String) -> Unit,
    onRetake: () -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val scope = rememberCoroutineScope()
    var bitmap by remember(imagePath) { mutableStateOf<Bitmap?>(null) }
    val holder = remember(imagePath) { CropBitmapHolder() }
    var loadFailed by remember(imagePath) { mutableStateOf(false) }
    var selection by remember(imagePath) { mutableStateOf(Rect(0.05f, 0.05f, 0.95f, 0.95f)) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var busy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf("") }

    LaunchedEffect(imagePath) {
        val loaded = withContext(Dispatchers.IO) {
            try {
                loadOrientedBitmap(imagePath)
            } catch (e: Throwable) {
                null
            }
        }
        holder.install(loaded)
        bitmap = loaded
        loadFailed = loaded == null
    }

    // 离开组合或 imagePath 变化时回收主图（导出任务进行中则延后），避免最大边 4096 的位图泄漏。
    DisposableEffect(imagePath, holder) {
        onDispose {
            holder.dispose()
            bitmap = null
        }
    }

    val handleHitPx = with(density) { 28.dp.toPx() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                t(R.string.photocrop_crop_by_selection),
                style = MaterialTheme.typography.titleLarge,
                color = scheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            FlowIconButton(onClick = { haptics.tick(); onCancel() }, enabled = !busy) {
                Icon(Icons.Rounded.Close, contentDescription = t(R.string.apppanels_cancel))
            }
        }
        Text(
            t(R.string.photocrop_drag_to_select_the_area_to_recognize),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            val bmp = bitmap
            if (bmp != null) {
                // ImageBitmap 包装只创建一次，避免每次重组都新建包装对象。
                val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics {
                            contentDescription = t(R.string.photocrop_crop_selection_preview_use_the_buttons)
                        }
                        .onSizeChanged { boxSize = it }
                        .pointerInput(bmp, boxSize) {
                            var mode = 0
                            var activeSel = selection
                            var startNorm = Offset.Zero
                            detectDragGestures(
                                onDragStart = { pos ->
                                    haptics.threshold()
                                    mode = 0
                                    val fit = fitRect(boxSize, bmp.width, bmp.height)
                                    if (fit.width > 0f && fit.height > 0f) {
                                        val selRect = Rect(
                                            fit.left + selection.left * fit.width,
                                            fit.top + selection.top * fit.height,
                                            fit.left + selection.right * fit.width,
                                            fit.top + selection.bottom * fit.height
                                        )
                                        val corners = listOf(
                                            Offset(selRect.left, selRect.top),
                                            Offset(selRect.right, selRect.top),
                                            Offset(selRect.left, selRect.bottom),
                                            Offset(selRect.right, selRect.bottom)
                                        )
                                        val near = corners.indexOfFirst { (it - pos).getDistance() <= handleHitPx }
                                        activeSel = selection
                                        val nx = ((pos.x - fit.left) / fit.width).coerceIn(0f, 1f)
                                        val ny = ((pos.y - fit.top) / fit.height).coerceIn(0f, 1f)
                                        startNorm = Offset(nx, ny)
                                        mode = when {
                                            near >= 0 -> near + 1
                                            pos.x >= selRect.left && pos.x <= selRect.right &&
                                                pos.y >= selRect.top && pos.y <= selRect.bottom -> 5
                                            else -> 6
                                        }
                                    }
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val fit = fitRect(boxSize, bmp.width, bmp.height)
                                    if (fit.width > 0f && fit.height > 0f) {
                                        // dragAmount 是本次事件相对上一次事件的增量，必须以当前选区（activeSel）为基准累加，
                                        // 若每次都基于按下时的 startSel 加单个增量，选区只会随最后一次微小位移抖动而无法拖动。
                                        val dx = dragAmount.x / fit.width
                                        val dy = dragAmount.y / fit.height
                                        val cur = activeSel
                                        val next = when (mode) {
                                            1 -> Rect(
                                                (cur.left + dx).coerceIn(0f, cur.right - CROP_MIN_SELECTION),
                                                (cur.top + dy).coerceIn(0f, cur.bottom - CROP_MIN_SELECTION),
                                                cur.right, cur.bottom
                                            )
                                            2 -> Rect(
                                                cur.left,
                                                (cur.top + dy).coerceIn(0f, cur.bottom - CROP_MIN_SELECTION),
                                                (cur.right + dx).coerceIn(cur.left + CROP_MIN_SELECTION, 1f),
                                                cur.bottom
                                            )
                                            3 -> Rect(
                                                (cur.left + dx).coerceIn(0f, cur.right - CROP_MIN_SELECTION),
                                                cur.top,
                                                cur.right,
                                                (cur.bottom + dy).coerceIn(cur.top + CROP_MIN_SELECTION, 1f)
                                            )
                                            4 -> Rect(
                                                cur.left, cur.top,
                                                (cur.right + dx).coerceIn(cur.left + CROP_MIN_SELECTION, 1f),
                                                (cur.bottom + dy).coerceIn(cur.top + CROP_MIN_SELECTION, 1f)
                                            )
                                            5 -> {
                                                val sx = dx.coerceIn(-cur.left, 1f - cur.right)
                                                val sy = dy.coerceIn(-cur.top, 1f - cur.bottom)
                                                Rect(
                                                    cur.left + sx, cur.top + sy,
                                                    cur.right + sx, cur.bottom + sy
                                                )
                                            }
                                            else -> {
                                                val nx = ((change.position.x - fit.left) / fit.width).coerceIn(0f, 1f)
                                                val ny = ((change.position.y - fit.top) / fit.height).coerceIn(0f, 1f)
                                                val l = min(startNorm.x, nx)
                                                val r = maxOf(startNorm.x, nx)
                                                val tp = min(startNorm.y, ny)
                                                val b = maxOf(startNorm.y, ny)
                                                if (r - l >= CROP_MIN_SELECTION && b - tp >= CROP_MIN_SELECTION) {
                                                    Rect(l, tp, r, b)
                                                } else cur
                                            }
                                        }
                                        activeSel = next
                                        selection = next
                                    }
                                }
                            )
                        }
                ) {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = t(R.string.photocrop_captured_photo_preview),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val fit = fitRect(IntSize(size.width.toInt(), size.height.toInt()), bmp.width, bmp.height)
                        if (fit.width > 0f && fit.height > 0f) {
                            val sel = Rect(
                                fit.left + selection.left * fit.width,
                                fit.top + selection.top * fit.height,
                                fit.left + selection.right * fit.width,
                                fit.top + selection.bottom * fit.height
                            )
                            val scrim = scheme.scrim.copy(alpha = 0.55f)
                            drawRect(scrim, Offset(fit.left, fit.top), Size(fit.width, sel.top - fit.top))
                            drawRect(scrim, Offset(fit.left, sel.bottom), Size(fit.width, fit.bottom - sel.bottom))
                            drawRect(scrim, Offset(fit.left, sel.top), Size(sel.left - fit.left, sel.height))
                            drawRect(scrim, Offset(sel.right, sel.top), Size(fit.right - sel.right, sel.height))
                            // 裁剪框、网格与手柄固定使用浅色，避免浅色模式下边框变黑看不清。
                            val guideColor = Color.White
                            val grid = guideColor.copy(alpha = 0.55f)
                            for (i in 1..2) {
                                val x = sel.left + sel.width * i / 3f
                                val y = sel.top + sel.height * i / 3f
                                drawLine(grid, Offset(x, sel.top), Offset(x, sel.bottom), strokeWidth = 1.dp.toPx())
                                drawLine(grid, Offset(sel.left, y), Offset(sel.right, y), strokeWidth = 1.dp.toPx())
                            }
                            drawRect(guideColor, sel.topLeft, sel.size, style = Stroke(width = 2.dp.toPx()))
                            val r = 7.dp.toPx()
                            listOf(
                                Offset(sel.left, sel.top),
                                Offset(sel.right, sel.top),
                                Offset(sel.left, sel.bottom),
                                Offset(sel.right, sel.bottom)
                            ).forEach { drawCircle(guideColor, radius = r, center = it) }
                        }
                    }
                }
            } else if (loadFailed) {
                Text(
                    t(R.string.photocrop_failed_to_read_the_photo_please_take),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.error,
                    textAlign = TextAlign.Center
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    SmallLoading()
                    Text(
                        t(R.string.photocrop_loading_photo),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = errorText.isNotEmpty(),
            enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                fadeIn(animationSpec = motion.fastEffectsSpec()),
            exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                fadeOut(animationSpec = motion.fastEffectsSpec())
        ) {
            Text(
                errorText,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.error,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                textAlign = TextAlign.Center
            )
        }
        Column(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Row(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { haptics.tick(); onRetake() },
                    enabled = !busy,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(t(R.string.photocrop_retake), maxLines = 1)
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = {
                        if (!busy) {
                            val bmp = holder.acquire()
                            if (bmp != null) {
                                haptics.tick()
                                busy = true
                                errorText = ""
                                scope.launch {
                                    val uri = try {
                                        withContext(Dispatchers.IO) { saveBitmapJpeg(context, bmp) }
                                    } finally {
                                        holder.release()
                                    }
                                    busy = false
                                    if (uri != null) onConfirm(uri) else errorText = t(R.string.photocrop_failed_to_save_photo_please_try_again)
                                }
                            }
                        }
                    },
                    enabled = bitmap != null && !busy,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(t(R.string.photocrop_use_full_image), maxLines = 1)
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    if (!busy) {
                        val bmp = holder.acquire()
                        if (bmp != null) {
                            haptics.confirm()
                            busy = true
                            errorText = ""
                            scope.launch {
                                val uri = try {
                                    withContext(Dispatchers.IO) { cropAndSave(context, bmp, selection) }
                                } finally {
                                    holder.release()
                                }
                                busy = false
                                if (uri != null) onConfirm(uri) else errorText = t(R.string.photocrop_crop_failed_please_try_again)
                            }
                        }
                    }
                },
                enabled = bitmap != null && !busy,
                shapes = ButtonDefaults.shapesFor(52.dp).copy(shape = ButtonDefaults.shape),
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                if (busy) {
                    SmallLoading(color = LocalContentColor.current)
                } else {
                    Icon(Icons.Rounded.Crop, contentDescription = null)
                }
                Spacer(Modifier.width(8.dp))
                Text(t(R.string.photocrop_crop_and_use), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
