package com.flownote.learning.ui

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.flownote.learning.R

/**
 * 带 Android 原生滚动条的垂直滚动 Column。
 *
 * 滚动条由系统 View 的滚动条绘制逻辑（`computeVerticalScroll*` + `awakenScrollBars`）负责，
 * 仅在内容超出容器且处于滚动/惯性滚动时显示，停止滚动后按系统默认节奏淡出。
 */
@Composable
fun FlowScrollableColumn(
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(contentPadding),
            content = content
        )
        NativeVerticalScrollbar(scrollState)
    }
}

private data class ScrollbarMetrics(
    val offset: Int,
    val range: Int,
    val extent: Int,
    val active: Boolean
)

/**
 * 在任意 Box 右侧叠加 Android 原生滚动条。
 *
 * 通过 [ScrollableState.scrollIndicatorState] 读取当前滚动偏移 / 内容高度 / 视口高度，
 * 驱动原生 View 的滚动条绘制；覆盖层不拦截触摸，滚动与点击仍由底层 Compose 处理。
 */
@Composable
fun BoxScope.NativeVerticalScrollbar(
    scrollState: ScrollableState,
    modifier: Modifier = Modifier
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val viewHolder = remember(scrollState) { arrayOfNulls<NativeScrollbarView>(1) }
    val overlayModifier = modifier
        .align(Alignment.CenterEnd)
        .fillMaxHeight()
        .width(12.dp)
    LaunchedEffect(scrollState, dark) {
        snapshotFlow {
            val indicator = scrollState.scrollIndicatorState
            ScrollbarMetrics(
                offset = indicator?.scrollOffset ?: 0,
                range = indicator?.contentSize ?: 0,
                extent = indicator?.viewportSize ?: 0,
                active = scrollState.isScrollInProgress
            )
        }.collect { metrics ->
            viewHolder[0]?.applyMetrics(metrics.offset, metrics.range, metrics.extent, metrics.active)
        }
    }
    key(dark) {
        AndroidView(
            factory = { ctx ->
                val themed = ContextThemeWrapper(
                    ctx,
                    if (dark) R.style.Theme_FlowNote_ScrollbarDark else R.style.Theme_FlowNote_ScrollbarLight
                )
                NativeScrollbarView(themed).also { view -> viewHolder[0] = view }
            },
            modifier = overlayModifier,
            onRelease = { viewHolder[0] = null }
        )
    }
}

/**
 * 仅用于显示 Android 原生滚动条的透明 ScrollView 代理：内部子 View 高度对齐 Compose 内容高度，
 * 通过 scrollTo 同步滚动偏移，不消费任何触摸事件。
 */
private class NativeScrollbarView(context: Context) : ScrollView(context) {
    private val spacer = View(context)
    private var appliedContentHeight = -1

    init {
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = false
        isScrollbarFadingEnabled = true
        scrollBarStyle = SCROLLBARS_INSIDE_OVERLAY
        isFocusable = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        overScrollMode = OVER_SCROLL_NEVER
        isFillViewport = true
        addView(spacer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun applyMetrics(scrollOffset: Int, contentSize: Int, viewportSize: Int, active: Boolean) {
        if (contentSize > 0 && appliedContentHeight != contentSize) {
            appliedContentHeight = contentSize
            // ScrollView 以 UNSPECIFIED 测量子 View，plain View 的 LayoutParams.height 不生效，
            // 需通过 minimumHeight 撑出完整内容高度，原生滚动条才能按内容比例计算滑块。
            spacer.minimumHeight = contentSize
        }
        if (contentSize > viewportSize && viewportSize > 0) {
            scrollTo(0, scrollOffset)
            if (active) awakenScrollBars()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent?): Boolean = false
    override fun onInterceptTouchEvent(event: MotionEvent?): Boolean = false
    override fun onTouchEvent(event: MotionEvent?): Boolean = false
}
