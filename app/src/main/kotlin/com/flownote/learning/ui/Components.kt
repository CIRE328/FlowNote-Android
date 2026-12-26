@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.animation.ExperimentalSharedTransitionApi::class
)

package com.flownote.learning.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateBounds
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.Morph
import com.flownote.learning.R
import com.flownote.learning.model.MediaType
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.t
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 全局 Material 3 Snackbar 通道：所有页面提示统一由 MainScreen 的 SnackbarHost 展示，
 * 自动避让底部导航栏与手势安全区，使用 M3 默认 inverseSurface 配色与形状。
 *
 * 队列策略：单一消费者 + CONFLATED 通道，实现“最新覆盖当前”——
 * 新消息到达时立即关闭当前正在显示的旧提示并展示最新一条，不再多条排队依次播放。
 */
object SnackbarManager {
    val hostState = SnackbarHostState()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pending = Channel<String>(Channel.CONFLATED)

    init {
        scope.launch {
            for (message in pending) {
                hostState.currentSnackbarData?.dismiss()
                hostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
            }
        }
    }

    fun show(message: String) {
        scope.launch {
            // 同一条消息正在显示时不重复触发
            if (hostState.currentSnackbarData?.visuals?.message == message) return@launch
            // 立即结束当前提示，并把最新消息投递给消费者（旧消息被 CONFLATED 丢弃）
            hostState.currentSnackbarData?.dismiss()
            pending.trySend(message)
        }
    }
}

fun Context.toast(message: String) {
    SnackbarManager.show(message)
}

@Composable
fun rememberToast(): (String) -> Unit {
    val context = LocalContext.current
    return { msg -> context.toast(msg) }
}

/** Scaffold 注入的页面内容上下留白（包含状态栏 / 顶栏 / 底部导航栏避让）。 */
val LocalScreenTopPadding = staticCompositionLocalOf { 0.dp }
val LocalScreenBottomPadding = staticCompositionLocalOf { 0.dp }

@Composable
fun screenTopPadding(): Dp = LocalScreenTopPadding.current

@Composable
fun screenBottomPadding(): Dp = LocalScreenBottomPadding.current

/** 共享元素转场作用域（由 MainScreen 的 SharedTransitionLayout 注入），未注入时为 null。 */
val LocalSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/**
 * M3E 触觉反馈统一入口：与弹簧动效配合，在关键操作上提供确认/切换/阈值触感。
 * 所有方法执行前都通过 [enabled] 在上层统一检查总开关；关闭时直接跳过，不触发系统震动。
 */
@Stable
class FlowHaptics internal constructor(
    private val feedback: HapticFeedback,
    private val enabled: () -> Boolean = { true }
) {
    private fun perform(type: HapticFeedbackType) {
        if (enabled()) feedback.performHapticFeedback(type)
    }

    fun tick() = perform(HapticFeedbackType.SegmentTick)
    fun toggle() = perform(HapticFeedbackType.ToggleOn)
    fun confirm() = perform(HapticFeedbackType.Confirm)
    fun reject() = perform(HapticFeedbackType.Reject)
    fun longPress() = perform(HapticFeedbackType.LongPress)
    fun threshold() = perform(HapticFeedbackType.GestureThresholdActivate)
}

@Composable
fun rememberFlowHaptics(): FlowHaptics {
    val feedback = LocalHapticFeedback.current
    val vm: FlowNoteViewModel = viewModel()
    // 在调用时读取触感开关：切换开关不会引起各页面重组，下一次点击立即使用最新值。
    return remember(feedback) { FlowHaptics(feedback) { vm.hapticEnabled.value } }
}

/** 将状态读取下沉到最小作用域：只有读取该值的子树会随其变化重组，避免整页随输入/预览等高频状态重组。 */
@Composable
fun <T> StateScoped(read: () -> T, content: @Composable (T) -> Unit) {
    content(read())
}

/** 自定义可点控件的 M3E 按压反馈：按下按空间动效收缩，抬起用 Expressive 弹簧回弹。 */
@Composable
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.94f
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "pressScale"
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** 列表项布局变化动画：不依赖 LazyColumn，也能让 Column 内增删/重排后的剩余项平滑移动。 */
@Composable
fun <T> AnimatedPlacementColumn(
    items: List<T>,
    keyOf: (T) -> Any,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit
) {
    val motion = MaterialTheme.motionScheme
    val boundsTransform = remember(motion) {
        BoundsTransform { _, _ -> motion.defaultSpatialSpec<Rect>() }
    }
    LookaheadScope {
        val scope = this
        Column(modifier = modifier) {
            items.forEach { item ->
                key(keyOf(item)) {
                    Box(
                        modifier = Modifier
                            .animateBounds(lookaheadScope = scope, boundsTransform = boundsTransform)
                            .fillMaxWidth()
                    ) {
                        content(item)
                    }
                }
            }
        }
    }
}

/** 数字变化动画：方向感知的上下滑动 + 淡入淡出，使用 Expressive 空间/效果曲线。 */
@Composable
fun AnimatedNumber(
    value: Int,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier
) {
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = value,
        modifier = modifier,
        transitionSpec = {
            val up = targetState > initialState
            (slideInVertically(animationSpec = motion.defaultSpatialSpec<IntOffset>()) { h -> if (up) h else -h } +
                fadeIn(animationSpec = motion.fastEffectsSpec<Float>()))
                .togetherWith(
                    slideOutVertically(animationSpec = motion.fastSpatialSpec<IntOffset>()) { h -> if (up) -h else h } +
                        fadeOut(animationSpec = motion.fastEffectsSpec<Float>())
                )
        },
        label = "animatedNumber"
    ) { v ->
        Text(v.toString(), style = style, color = color, maxLines = 1)
    }
}

/** M3E 波浪进度：progress 为 null 时显示不确定进度，否则显示确定进度。 */
@Composable
fun FlowWavyProgress(
    progress: Float?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest
) {
    if (progress == null) {
        LinearWavyProgressIndicator(
            modifier = modifier.fillMaxWidth().height(24.dp),
            color = color,
            trackColor = trackColor
        )
    } else {
        LinearWavyProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = modifier.fillMaxWidth().height(24.dp),
            color = color,
            trackColor = trackColor
        )
    }
}

/** 紧凑圆形波浪加载指示器，用于行内/按钮内的等待态。 */
@Composable
fun SmallWavyLoading(
    color: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 20.dp
) {
    CircularWavyProgressIndicator(
        modifier = Modifier.size(size.coerceIn(16.dp, 64.dp)),
        color = color,
        trackColor = Color.Transparent
    )
}

/**
 * MaterialShapes 形状形变徽标：在 Circle 与 Sunny 之间用 Expressive 弹簧往复形变，
 * 用于录音等活跃状态的呼吸提示。
 */
@Composable
fun MorphingShapeBadge(
    color: Color,
    modifier: Modifier = Modifier,
    active: Boolean = true
) {
    val morph = remember {
        Morph(MaterialShapes.Circle.normalized(), MaterialShapes.Sunny.normalized())
    }
    val progress = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    LaunchedEffect(active) {
        if (!active) {
            progress.snapTo(0f)
            return@LaunchedEffect
        }
        while (true) {
            progress.animateTo(1f, animationSpec = spec)
            progress.animateTo(0f, animationSpec = spec)
        }
    }
    val path = remember { Path() }
    Canvas(modifier = modifier) {
        path.reset()
        val cubics = morph.asCubics(progress.value.coerceIn(0f, 1f))
        if (cubics.isEmpty()) return@Canvas
        path.moveTo(cubics.first().anchor0X, cubics.first().anchor0Y)
        for (c in cubics) {
            path.cubicTo(c.control0X, c.control0Y, c.control1X, c.control1Y, c.anchor1X, c.anchor1Y)
        }
        path.close()
        val bounds = path.getBounds()
        if (bounds.width > 0f && bounds.height > 0f) {
            val s = minOf(size.width / bounds.width, size.height / bounds.height) * 0.92f
            withTransform({
                translate(size.width / 2f, size.height / 2f)
                scale(s, s)
                translate(-bounds.center.x, -bounds.center.y)
            }) {
                drawPath(path, color)
            }
        }
    }
}

/** 原生 Material 3 填充卡片（默认容器色 / 形状 / 内容色；可选 animateSize 让高度变化平滑过渡）。 */
@Composable
fun CardBox(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    animateSize: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (animateSize) Modifier.animateContentSize(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
                ) else Modifier
            ),
        shape = CardDefaults.shape,
        colors = CardDefaults.cardColors(),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
fun TagChip(
    text: String,
    color: Color,
    bg: Color,
    modifier: Modifier = Modifier,
    fontSize: Int = 11
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = bg,
        contentColor = color,
        modifier = modifier
    ) {
        Text(
            text = text,
            style = if (fontSize <= 11) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            maxLines = 1
        )
    }
}

/** 原生 Material 3 按钮：按参数映射到主题形状/字阶，outlined 用 OutlinedButton，禁用态使用 M3 默认 token。 */
@Composable
fun FlowButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    bg: Color = flowColors().primary,
    fg: Color = flowColors().onPrimary,
    height: Dp = 40.dp,
    radius: Dp = 50.dp,
    fontSize: Int = 12,
    enabled: Boolean = true,
    borderColor: Color? = null,
    bold: Boolean = false,
    horizontalPadding: Dp = 14.dp,
    icon: ImageVector? = null,
    iconSize: Dp = 18.dp,
    iconContentDescription: String? = null
) {
    val scheme = MaterialTheme.colorScheme
    val c = flowColors()
    val shape = when {
        radius >= 24.dp -> ButtonDefaults.shape
        radius >= 15.dp -> MaterialTheme.shapes.large
        radius >= 11.dp -> MaterialTheme.shapes.medium
        radius >= 7.dp -> MaterialTheme.shapes.small
        else -> MaterialTheme.shapes.extraSmall
    }
    val labelStyle = when {
        fontSize <= 11 -> MaterialTheme.typography.labelSmall
        fontSize <= 12 -> MaterialTheme.typography.labelMedium
        else -> MaterialTheme.typography.labelLarge
    }
    val minButtonHeight = height.coerceAtLeast(40.dp)
    val padding = PaddingValues(
        horizontal = if (text.isEmpty()) 10.dp else horizontalPadding.coerceAtLeast(8.dp),
        vertical = 4.dp
    )
    // M3E 按压形状形变：保留调用方传入的圆角形状，同时使用对应高度的按下形状。
    val buttonShapes = ButtonDefaults.shapesFor(minButtonHeight).copy(shape = shape)
    val motion = MaterialTheme.motionScheme
    val content: @Composable () -> Unit = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                AnimatedContent(
                    targetState = icon,
                    transitionSpec = {
                        (fadeIn(animationSpec = motion.fastEffectsSpec<Float>()) +
                            scaleIn(animationSpec = motion.fastSpatialSpec<Float>(), initialScale = 0.7f))
                            .togetherWith(fadeOut(animationSpec = motion.fastEffectsSpec<Float>()))
                    },
                    label = "flowButtonIcon"
                ) { vec ->
                    Icon(
                        imageVector = vec,
                        contentDescription = iconContentDescription,
                        modifier = Modifier.size(iconSize)
                    )
                }
                if (text.isNotEmpty()) Spacer(Modifier.width(8.dp))
            }
            if (text.isNotEmpty()) {
                AnimatedContent(
                    targetState = text,
                    transitionSpec = {
                        (fadeIn(animationSpec = motion.fastEffectsSpec<Float>()) +
                            scaleIn(animationSpec = motion.fastSpatialSpec<Float>(), initialScale = 0.9f))
                            .togetherWith(fadeOut(animationSpec = motion.fastEffectsSpec<Float>()))
                    },
                    contentAlignment = Alignment.Center,
                    label = "flowButtonText"
                ) { label ->
                    Text(
                        text = label,
                        style = labelStyle,
                        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }
    }
    if (borderColor != null) {
        val transparentBg = bg == scheme.surface || bg == c.bg || bg == c.card
        OutlinedButton(
            onClick = onClick,
            shapes = buttonShapes,
            enabled = enabled,
            modifier = modifier.heightIn(min = minButtonHeight),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = if (transparentBg) Color.Transparent else bg,
                contentColor = fg
            ),
            border = BorderStroke(1.dp, borderColor),
            contentPadding = padding
        ) { content() }
    } else {
        Button(
            onClick = onClick,
            shapes = buttonShapes,
            enabled = enabled,
            modifier = modifier.heightIn(min = minButtonHeight),
            colors = ButtonDefaults.buttonColors(
                containerColor = bg,
                contentColor = fg
            ),
            contentPadding = padding
        ) { content() }
    }
}

/** 图标按钮（Expressive 重载：按下时圆角/形状弹簧形变）。 */
@Composable
fun FlowIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    content: @Composable () -> Unit
) {
    IconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        modifier = modifier,
        enabled = enabled,
        colors = colors,
        content = content
    )
}

/** 筛选芯片（Expressive 重载：按下/选中时圆角形变，保持原有 Flat 配色与边框）。 */
@Composable
fun FlowFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = FilterChipDefaults.shape
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        shapes = FilterChipDefaults.shapes(shape = shape, selectedShape = shape),
        modifier = modifier,
        enabled = enabled,
        colors = FilterChipDefaults.filterChipColors(),
        elevation = FilterChipDefaults.filterChipElevation(),
        border = FilterChipDefaults.filterChipBorder(enabled = enabled, selected = selected)
    )
}

/** 原生 Material 3 输入框（OutlinedTextField）：默认形状/透明容器遵循 M3，minHeight 仅放大以支持多行编辑区。 */
@Composable
fun FlowTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    minHeight: Dp = 56.dp,
    maxHeight: Dp? = null,
    fontSize: Int = 16,
    bg: Color = Color.Transparent,
    keyboardType: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    radius: Dp = 4.dp,
    leadingIcon: ImageVector? = null
) {
    val shape = when {
        radius <= 4.dp -> MaterialTheme.shapes.extraSmall
        radius <= 8.dp -> MaterialTheme.shapes.small
        radius <= 12.dp -> MaterialTheme.shapes.medium
        radius <= 16.dp -> MaterialTheme.shapes.large
        else -> MaterialTheme.shapes.extraLarge
    }
    val textStyle = if (fontSize <= 13) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
    val minFieldHeight = minHeight.coerceAtLeast(56.dp)
    val fieldHeightModifier = if (maxHeight != null) {
        Modifier.heightIn(min = minFieldHeight, max = maxHeight.coerceAtLeast(minFieldHeight))
    } else {
        Modifier.heightIn(min = minFieldHeight)
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth().then(fieldHeightModifier),
        singleLine = singleLine,
        shape = shape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = bg,
            unfocusedContainerColor = bg,
            disabledContainerColor = bg
        ),
        textStyle = textStyle,
        placeholder = if (placeholder.isNotEmpty()) {
            {
                Text(
                    placeholder,
                    style = textStyle,
                    maxLines = if (singleLine) 1 else 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else null,
        leadingIcon = if (leadingIcon != null) {
            { Icon(imageVector = leadingIcon, contentDescription = null, modifier = Modifier.size(24.dp)) }
        } else null,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None
    )
}

@Composable
fun FlowSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled
    )
}

@Composable
fun FlowDivider(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.outlineVariant) {
    HorizontalDivider(modifier = modifier, thickness = 1.dp, color = color)
}

@Composable
fun SmallLoading(color: Color = MaterialTheme.colorScheme.primary, size: Dp = 24.dp) {
    LoadingIndicator(
        modifier = Modifier.size(size.coerceIn(12.dp, 64.dp)),
        color = color
    )
}

/** 原生 Material 3 分段按钮（SingleChoiceSegmentedButtonRow）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlowSegmented(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (label, value) ->
            SegmentedButton(
                selected = selected == value,
                onClick = { onSelect(value) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                label = { Text(label, maxLines = 1) }
            )
        }
    }
}

@Composable
fun FlowDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissText: String? = null,
    danger: Boolean = false
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
        text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                shapes = ButtonDefaults.shapes(),
                colors = if (danger) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                else ButtonDefaults.textButtonColors()
            ) {
                Text(confirmText)
            }
        },
        dismissButton = if (dismissText != null) {
            { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(dismissText) } }
        } else null
    )
}

@Composable
fun InfoDialog(title: String, message: String, buttonText: String = t(R.string.components_got_it), onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
        text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(buttonText) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomSheetBox(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            content = content
        )
    }
}

/** 本地图片缩略图内存缓存：切回页面或重组时直接复用已解码位图，避免重复解码与 GC 抖动。 */
private object LocalBitmapCache : LruCache<String, Bitmap>(32 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
}

@Composable
fun rememberLocalBitmap(uri: String, maxSide: Int = 1600): Pair<Bitmap?, Boolean> {
    val key = "$uri|$maxSide"
    val state = produceState<Pair<Bitmap?, Boolean>>(
        initialValue = LocalBitmapCache.get(key)?.let { Pair(it, false) } ?: Pair(null, false),
        key1 = uri,
        key2 = maxSide
    ) {
        if (value.first != null) return@produceState
        val cached = LocalBitmapCache.get(key)
        if (cached != null) {
            value = Pair(cached, false)
            return@produceState
        }
        val path = uri.removePrefix("file://")
        val bmp = withContext(Dispatchers.IO) {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                val longest = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                if (longest > 0 && maxSide > 0) {
                    while (longest / sample > maxSide) sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(path, opts)
            } catch (e: Throwable) {
                null
            }
        }
        if (bmp != null) LocalBitmapCache.put(key, bmp)
        value = Pair(bmp, bmp == null)
    }
    return state.value
}

@Composable
fun FullScreenImagePreview(
    uri: String,
    onClose: () -> Unit,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null
) {
    val scheme = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val (bitmap, failed) = rememberLocalBitmap(uri, maxSide = 2400)
    val haptics = rememberFlowHaptics()
    var scale by remember(uri) { mutableFloatStateOf(1f) }
    var offset by remember(uri) { mutableStateOf(Offset.Zero) }
    var dragY by remember(uri) { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val dismissThreshold = with(density) { 120.dp.toPx() }
    val animatedDrag by animateFloatAsState(
        targetValue = dragY,
        animationSpec = motion.fastSpatialSpec(),
        label = "previewDrag"
    )
    val allowVerticalDrag by remember { derivedStateOf { scale <= 1.01f } }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                val alpha = (1f - (kotlin.math.abs(animatedDrag) / (dismissThreshold * 5f))).coerceIn(0.25f, 1f)
                drawRect(scheme.scrim.copy(alpha = alpha))
            }
            .then(
                if (allowVerticalDrag) {
                    Modifier.pointerInput(uri) {
                        detectVerticalDragGestures(
                            onDragStart = { haptics.threshold() },
                            onDragEnd = {
                                if (kotlin.math.abs(dragY) > dismissThreshold) onClose() else dragY = 0f
                            },
                            onDragCancel = { dragY = 0f }
                        ) { _, dragAmount -> dragY += dragAmount }
                    }
                } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        val zoomModifier = Modifier
            .fillMaxSize()
            .pointerInput(uri) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val next = (scale * zoom).coerceIn(1f, 4f)
                    scale = next
                    offset = if (next > 1f) offset + pan else Offset.Zero
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y + animatedDrag
            }
        val frameModifier = if (sharedTransitionScope != null && animatedVisibilityScope != null) {
            with(sharedTransitionScope) {
                zoomModifier.sharedElement(
                    sharedContentState = rememberSharedContentState(key = "preview-image-$uri"),
                    animatedVisibilityScope = animatedVisibilityScope,
                    boundsTransform = BoundsTransform { _, _ -> motion.defaultSpatialSpec() }
                )
            }
        } else zoomModifier
        Box(modifier = frameModifier, contentAlignment = Alignment.Center) {
            val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            } else if (failed) {
                Text(
                    t(R.string.components_image_file_is_missing_or_invalid_and_can),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White
                )
            } else {
                SmallLoading(color = Color.White, size = 28.dp)
            }
        }
        FlowIconButton(
            onClick = { haptics.tick(); onClose() },
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(16.dp),
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = scheme.scrim.copy(alpha = 0.6f),
                contentColor = Color.White
            )
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = t(R.string.components_close),
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

/** 笔记页音频播放进度状态：只在进度条小部件内读取，避免进度刷新导致整页笔记列表重组。 */
class AudioPlaybackProgress {
    var positionMs by mutableStateOf(0)
    var durationMs by mutableStateOf(0)
}

private fun formatAudioTime(ms: Long): String {
    val totalSeconds = Math.max(0L, ms) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    else String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
}

@Composable
private fun AudioProgressBar(progress: AudioPlaybackProgress, onSeek: (Int) -> Unit) {
    val c = flowColors()
    val duration = progress.durationMs.coerceAtLeast(0)
    val position = progress.positionMs.coerceIn(0, if (duration > 0) duration else Int.MAX_VALUE)
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val maxValue = if (duration > 0) duration.toFloat() else 1f
    val shownMs = if (dragging) dragValue.toInt() else position
    Column(modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 10.dp)) {
        Slider(
            value = (if (dragging) dragValue else position.toFloat()).coerceIn(0f, maxValue),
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
            valueRange = 0f..maxValue,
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

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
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
    // 用 derivedStateOf 收敛失效范围：只有被预览的那张卡片会随 previewImageUri 变化重组。
    val previewUri by vm.previewImageUri.collectAsState()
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
                    for (tag in note.tagList()) {
                        TagChip(tag, c.onAccentLight, c.accentLight, Modifier.padding(end = 6.dp, bottom = 6.dp))
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(
                    t(R.string.components_source) + com.flownote.learning.model.sanitizeSourceRef(note.sourceRef),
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
                        t(R.string.data_corrected) + " " + note.historyLines().size.toString() + " " + t(R.string.components_times),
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
                        for (line in note.historyLines()) {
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
