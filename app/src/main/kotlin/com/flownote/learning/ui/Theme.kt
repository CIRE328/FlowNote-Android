package com.flownote.learning.ui

import com.flownote.learning.vm.AppViewModel

import android.app.WallpaperManager
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.di.AppContainer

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

/**
 * 莫奈动态配色的“输入指纹”：壁纸主色 + 系统强调色。
 * 回到前台时只有指纹真的变化（换了壁纸 / 系统调色板变化）才让配色缓存失效，
 * 避免每次 ON_RESUME 都重算整张 ColorScheme。
 * 读不到（接口返回 null 或抛异常）时返回 null，调用方按“无法确认”处理，保持原有失效行为。
 */
private fun dynamicColorFingerprint(context: Context): IntArray? {
    return try {
        val colors = WallpaperManager.getInstance(context)
            .getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: return null
        val res = context.resources
        fun systemColor(name: String): Int {
            val id = res.getIdentifier(name, "color", "android")
            return if (id != 0) {
                try {
                    context.getColor(id)
                } catch (e: Throwable) {
                    0
                }
            } else 0
        }
        intArrayOf(
            colors.primaryColor.toArgb(),
            // secondaryColor / tertiaryColor 在 Android 27+ 是可空字段，取不到时按 0 参与指纹
            colors.secondaryColor?.toArgb() ?: 0,
            colors.tertiaryColor?.toArgb() ?: 0,
            systemColor("system_accent1_500"),
            systemColor("system_accent2_500"),
            systemColor("system_accent3_500")
        )
    } catch (e: Throwable) {
        null
    }
}

val LocalFlowColors = staticCompositionLocalOf { LightFlowColors }

@Composable
fun flowColors(): FlowColors = LocalFlowColors.current

@Composable
fun isDarkFlow(): Boolean {
    val vm: AppViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val mode by vm.themeMode.collectAsStateWithLifecycle()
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
@Composable
fun FlowNoteTheme(content: @Composable () -> Unit) {
    val dark = isDarkFlow()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val vm: AppViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val colorMode by vm.colorMode.collectAsStateWithLifecycle()
    val seedColor by vm.seedColor.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestColorMode by rememberUpdatedState(colorMode)
    var dynamicColorRevision by remember { mutableIntStateOf(0) }
    // 只在生命周期回调里读写，不在组合中读取，因此不会触发重组。
    val lastFingerprint = remember { mutableStateOf<IntArray?>(null) }
    val scope = rememberCoroutineScope()
    DisposableEffect(lifecycleOwner, context) {
        val lifecycle = lifecycleOwner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            // 壁纸变化后系统动态色资源会更新；回到前台时先比对动态配色输入指纹，
            // 只有指纹真的变化（或读不到指纹）才让配色缓存失效并重新读取。
            if (event == Lifecycle.Event.ON_RESUME && latestColorMode != AppContainer.settingsUseCases.MODE_CUSTOM) {
                // getWallpaperColors 是同步 binder 调用，放到 IO 线程，避免每次回到前台阻塞主线程；
                // 指纹比较与状态写入仍在主线程，行为与原来一致。
                scope.launch {
                    val next = withContext(Dispatchers.IO) { dynamicColorFingerprint(context) }
                    val previous = lastFingerprint.value
                    if (next == null || previous == null || !next.contentEquals(previous)) {
                        lastFingerprint.value = next ?: previous
                        dynamicColorRevision++
                    }
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val scheme = remember(dark, colorMode, seedColor, configuration, dynamicColorRevision) {
        val raw = when {
            colorMode == AppContainer.settingsUseCases.MODE_CUSTOM -> generateMaterialScheme(seedColor, dark)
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
