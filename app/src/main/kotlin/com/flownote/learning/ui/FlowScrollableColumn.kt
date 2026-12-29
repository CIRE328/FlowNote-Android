package com.flownote.learning.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * 带右侧滚动条的垂直滚动 Column。
 *
 * 仅当内容高度超出容器且处于滚动/惯性滚动时显示滚动条，停止滚动后淡出；
 * 滚动条以覆盖层绘制，不影响调用方原有内容排版。
 */
@Composable
fun FlowScrollableColumn(
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val scrolling by remember(scrollState) {
        derivedStateOf { scrollState.maxValue > 0 && scrollState.isScrollInProgress }
    }
    val indicatorAlpha by animateFloatAsState(
        targetValue = if (scrolling) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "flowScrollbarAlpha"
    )
    val indicatorColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(contentPadding),
            content = content
        )
        Canvas(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(6.dp)
                .padding(horizontal = 1.dp)
                .graphicsLayer { alpha = indicatorAlpha }
        ) {
            drawFlowScrollbar(scrollState, indicatorColor)
        }
    }
}

private fun DrawScope.drawFlowScrollbar(scrollState: ScrollState, color: Color) {
    val max = scrollState.maxValue
    val viewport = size.height
    if (max <= 0 || viewport <= 0f) return
    val total = viewport + max
    val minThumb = 24.dp.toPx().coerceAtMost(viewport)
    val thumbHeight = (viewport * viewport / total).coerceIn(minThumb, viewport)
    val top = (viewport - thumbHeight) * (scrollState.value.toFloat() / max)
    drawRoundRect(
        color = color,
        topLeft = Offset(0f, top),
        size = Size(size.width, thumbHeight),
        cornerRadius = CornerRadius(size.width / 2f, size.width / 2f)
    )
}
