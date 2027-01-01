package com.flownote.learning.ui

import com.flownote.learning.di.AppContainer
import com.flownote.learning.vm.AppViewModel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateBounds
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import com.flownote.learning.R
import com.flownote.learning.model.LanguageOption
import com.flownote.learning.model.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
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

    /**
     * 最新消息队列（CONFLATED：新消息覆盖尚未消费的旧消息）。
     * 只投递不消费：展示由宿主界面在组合期内收集，避免常驻一个永不取消的全局协程作用域。
     */
    private val pending = Channel<String>(Channel.CONFLATED)
    val messages: Flow<String> = pending.receiveAsFlow()

    fun show(message: String) {
        pending.trySend(message)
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
    val vm: AppViewModel = viewModel(factory = AppContainer.viewModelFactory)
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

/**
 * 列表项布局变化动画：不依赖 LazyColumn，也能让 Column 内增删/重排后的剩余项平滑移动。
 *
 * 为什么保持非惰性实现（不要改成 LazyColumn）：
 *  - 现有 7 处调用点里有 6 处位于 `Column(Modifier.verticalScroll(...))` 内部（DoubtPanel / MaterialPanel /
 *    NotesScreen / RelayScreen 的 3 处），外层竖向可滚动会给子节点 Infinity 的最大高度约束，
 *    在其中嵌套 LazyColumn 会直接抛 IllegalStateException（"Vertically scrollable component was measured
 *    with an infinity maximum height constraints"），除非额外给固定高度，那会改变现有版面。
 *  - 稳定 key 已经由 `key(keyOf(item))` 提供；`contentType` 是 LazyList 专属概念，非惰性 Column 用不上。
 */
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
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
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
    val c = flowColors()
    Card(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (animateSize) Modifier.animateContentSize(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
                ) else Modifier
            ),
        shape = CardDefaults.shape,
        colors = CardDefaults.cardColors(containerColor = c.card, contentColor = c.text),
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
    // 视觉高度按调用方传入的 height 生效（不再统一 coerceAtLeast(40.dp)）；
    // 触控区域由 TouchTargetBox 在按钮上下补透明条撑到至少 48dp，不改变按钮自身的布局高度。
    val visualHeight = height
    val padding = PaddingValues(
        horizontal = if (text.isEmpty()) 10.dp else horizontalPadding.coerceAtLeast(8.dp),
        vertical = 4.dp
    )
    // M3E 按压形状形变：保留调用方传入的圆角形状，同时使用对应高度的按下形状。
    val buttonShapes = ButtonDefaults.shapesFor(visualHeight).copy(shape = shape)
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
    TouchTargetBox(
        minTouch = FlowButtonMinTouchTarget,
        enabled = enabled,
        onClick = onClick,
        modifier = modifier
    ) {
        if (borderColor != null) {
            val transparentBg = bg == scheme.surface || bg == c.bg || bg == c.card
            OutlinedButton(
                onClick = onClick,
                shapes = buttonShapes,
                enabled = enabled,
                modifier = Modifier.heightIn(min = visualHeight),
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
                modifier = Modifier.heightIn(min = visualHeight),
                colors = ButtonDefaults.buttonColors(
                    containerColor = bg,
                    contentColor = fg
                ),
                contentPadding = padding
            ) { content() }
        }
    }
}

/** 触控目标下限：按钮视觉高度按调用方参数，触控/点击区域不小于 48dp。 */
private val FlowButtonMinTouchTarget = 48.dp

/**
 * 把内容的触控区域撑到至少 [minTouch] 高，但不改变内容自身的布局尺寸：
 * 上下两条透明条被放置在内容之外（可超出本节点报告的高度），只接收按钮上下留白处的点击；
 * 透明条不与按钮本体重叠，因此不会与按钮自身的点击/按压反馈重复触发。
 */
@Composable
private fun TouchTargetBox(
    minTouch: Dp,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val minTouchPx = with(density) { minTouch.roundToPx() }
    val currentOnClick by rememberUpdatedState(onClick)
    Layout(
        modifier = modifier,
        content = {
            Spacer(
                modifier = Modifier.pointerInput(enabled) {
                    detectTapGestures(onTap = { if (enabled) currentOnClick() })
                }
            )
            Spacer(
                modifier = Modifier.pointerInput(enabled) {
                    detectTapGestures(onTap = { if (enabled) currentOnClick() })
                }
            )
            content()
        }
    ) { measurables, constraints ->
        val button = measurables[2].measure(constraints)
        val extra = (maxOf(button.height, minTouchPx) - button.height).coerceAtLeast(0)
        val stripHeight = (extra + 1) / 2
        val top = measurables[0].measure(Constraints.fixed(button.width, stripHeight))
        val bottom = measurables[1].measure(Constraints.fixed(button.width, stripHeight))
        layout(button.width, button.height) {
            top.place(0, -stripHeight)
            bottom.place(0, button.height)
            button.place(0, 0)
        }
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
    CircularProgressIndicator(
        modifier = Modifier.size(size.coerceIn(12.dp, 64.dp)),
        color = color
    )
}

/** 原生 Material 3 分段按钮（SingleChoiceSegmentedButtonRow）。 */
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

/**
 * 语言下拉选择器（仅用于设置页「界面显示语言」与采集页「实时语音转写语言」两处）。
 *
 * 下拉内可搜索；翻译不完善的语言项标注 [incompleteBadge]；tag 为空串的项为「跟随设备语言」，
 * 搜索时固定保留在首位。所有选项由 ViewModel 通过 UiState 传入，本组件不读取 I18nService。
 */
@Composable
fun FlowLanguageDropdown(
    options: List<LanguageOption>,
    selectedTag: String,
    selectedLabel: String,
    onSelect: (String) -> Unit,
    searchHint: String,
    noResultText: String,
    incompleteBadge: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val c = flowColors()
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(expanded) { if (!expanded) query = "" }
    Box(modifier = modifier) {
        FlowButton(
            text = selectedLabel,
            onClick = { if (enabled) expanded = true },
            modifier = Modifier.fillMaxWidth(),
            bg = c.card,
            fg = c.text,
            height = 44.dp,
            enabled = enabled,
            borderColor = c.divider,
            horizontalPadding = 12.dp,
            icon = Icons.Rounded.KeyboardArrowDown,
            iconSize = 18.dp
        )
        DropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            val filtered = remember(options, query) {
                val q = query.trim()
                if (q.isEmpty()) options else options.filterIndexed { index, opt ->
                    (index == 0 && opt.tag.isEmpty()) ||
                        opt.label.contains(q, ignoreCase = true) ||
                        opt.localizedLabel.contains(q, ignoreCase = true) ||
                        opt.tag.contains(q, ignoreCase = true)
                }
            }
            val hasList = filtered.isNotEmpty()
            val groupCount = if (hasList) 2 else 1
            // 与切换会话菜单一致：搜索框与语言列表拆成前/后两个 DropdownMenuGroup（无结果时合并为一个独立分组），
            // 列表项直接放进分组，不再额外套 8dp 内边距，使菜单项到不透明底的边界距离与会话菜单一致。
            DropdownMenuGroup(
                shapes = MenuDefaults.groupShape(0, groupCount),
                modifier = Modifier.width(300.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    FlowTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = searchHint,
                        singleLine = true,
                        minHeight = 40.dp,
                        fontSize = 12,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (!hasList) {
                    Text(
                        noResultText,
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textHint,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            if (hasList) {
                DropdownMenuGroup(
                    shapes = MenuDefaults.groupShape(1, groupCount),
                    modifier = Modifier.width(300.dp)
                ) {
                    // 用 FlowScrollableColumn（verticalScroll + Column）而非 LazyColumn：
                    // DropdownMenuPopup 会查询内容固有高度，LazyColumn（SubcomposeLayout）不支持固有测量；
                    // 列表超出最大高度并在滚动时显示右侧滚动条。
                    FlowScrollableColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)
                    ) {
                        filtered.forEachIndexed { index, opt ->
                            SelectableDropdownMenuItem(
                                selected = opt.tag == selectedTag,
                                onClick = {
                                    expanded = false
                                    onSelect(opt.tag)
                                },
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                opt.label,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (opt.localizedLabel.isNotBlank()) {
                                                Text(
                                                    opt.localizedLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = c.textHint,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(top = 1.dp)
                                                )
                                            }
                                        }
                                        if (opt.incomplete) {
                                            Text(
                                                incompleteBadge,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = c.textHint,
                                                maxLines = 1,
                                                modifier = Modifier.padding(start = 8.dp)
                                            )
                                        }
                                    }
                                },
                                shapes = MenuDefaults.itemShape(index, filtered.size),
                                selectedLeadingIcon = { Icon(Icons.Rounded.Check, contentDescription = null) }
                            )
                        }
                    }
                }
            }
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

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun BottomSheetBox(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val state = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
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

/** 系统内存吃紧时清空缩略图缓存（由 Application.onTrimMemory 触发），位图会在下次显示时按需重新解码。 */
fun trimLocalBitmapCache() {
    LocalBitmapCache.evictAll()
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
                    t(R.string.components_image_file_is_missing_or_invalid_and),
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
