package com.flownote.learning.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.model.ColorSchemeService

data class FlowColors(
    val primary: Color,
    val primaryDark: Color,
    val primaryLight: Color,
    val accent: Color,
    val accentLight: Color,
    val warning: Color,
    val warningLight: Color,
    val danger: Color,
    val dangerLight: Color,
    val success: Color,
    val successLight: Color,
    val text: Color,
    val textSecondary: Color,
    val textHint: Color,
    val divider: Color,
    val bg: Color,
    val card: Color,
    val inputBg: Color,
    val onPrimary: Color,
    val onPrimaryLight: Color,
    val onAccent: Color,
    val onAccentLight: Color,
    val onWarning: Color,
    val onWarningLight: Color,
    val onDanger: Color,
    val onDangerLight: Color,
    val onSuccess: Color,
    val onSuccessLight: Color,
    val mask: Color,
    val overlay: Color
) {
    companion object
}

/**
 * 浅色模式采用“深背景 + 浅色前景框”的反转层次：交换 surface 与 surfaceContainerHighest，
 * 使页面背景使用较深的 surfaceContainerHighest，卡片与各前景框使用较浅的 surface。
 * 深色模式保持标准 M3 Expressive 层次不变。
 */
private fun ColorScheme.invertLightSurfaces(): ColorScheme = copy(
    surface = surfaceContainerHighest,
    surfaceContainerHighest = surface
)

/** 回退色板：直接由 Material 3 基线明暗配色映射；实际配色始终由 FlowNoteTheme 注入（默认莫奈动态取色）。 */
val LightFlowColors: FlowColors = FlowColors.fromScheme(lightColorScheme().invertLightSurfaces(), false)
val DarkFlowColors: FlowColors = FlowColors.fromScheme(darkColorScheme(), true)

val LocalFlowColors = staticCompositionLocalOf { LightFlowColors }

@Composable
fun flowColors(): FlowColors = LocalFlowColors.current

@Composable
fun isDarkFlow(): Boolean {
    val vm: FlowNoteViewModel = viewModel()
    val mode by vm.themeMode.collectAsState()
    return when (mode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
}

/**
 * Material 3 Expressive 主题：直接使用 MaterialExpressiveTheme 的原生 Shapes / Typography 默认值，
 * 仅注入配色（默认莫奈动态取色，可选自定义种子色）与 MotionScheme.expressive()。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FlowNoteTheme(content: @Composable () -> Unit) {
    val dark = isDarkFlow()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val vm: FlowNoteViewModel = viewModel()
    val colorMode by vm.colorMode.collectAsState()
    val seedColor by vm.seedColor.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestColorMode by rememberUpdatedState(colorMode)
    var dynamicColorRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val lifecycle = lifecycleOwner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            // 壁纸变化后系统动态色资源会更新；回到前台时让莫奈配色缓存失效并重新读取。
            if (event == Lifecycle.Event.ON_RESUME && latestColorMode != ColorSchemeService.MODE_CUSTOM) {
                dynamicColorRevision++
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val scheme = remember(dark, colorMode, seedColor, configuration, dynamicColorRevision) {
        val raw = when {
            colorMode == ColorSchemeService.MODE_CUSTOM -> generateMaterialScheme(seedColor, dark)
            dark -> dynamicDarkColorScheme(context)
            else -> dynamicLightColorScheme(context)
        }
        if (dark) raw else raw.invertLightSurfaces()
    }
    val c = remember(scheme, dark) { FlowColors.fromScheme(scheme, dark) }
    CompositionLocalProvider(LocalFlowColors provides c) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            content = content
        )
    }
}
