@file:SuppressLint("RestrictedApi")

package com.flownote.learning.ui

import android.annotation.SuppressLint
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.SchemeTonalSpot
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** 颜色选择器使用的 RGB/HSL/对比度工具；自定义方案由 Material Color Utilities HCT 生成。 */
object ColorUtils {
    fun rgbToHsl(argb: Int): FloatArray {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val l = (maxC + minC) / 2f
        val d = maxC - minC
        val h: Float
        val s: Float
        if (d == 0f) {
            h = 0f
            s = 0f
        } else {
            s = if (l > 0.5f) d / (2f - maxC - minC) else d / (maxC + minC)
            h = when (maxC) {
                r -> ((g - b) / d + (if (g < b) 6f else 0f))
                g -> ((b - r) / d + 2f)
                else -> ((r - g) / d + 4f)
            } * 60f
        }
        return floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
    }

    fun hslToArgb(h: Float, s: Float, l: Float): Int {
        val hh = (((h % 360f) + 360f) % 360f) / 360f
        val ss = s.coerceIn(0f, 1f)
        val ll = l.coerceIn(0f, 1f)
        if (ss == 0f) {
            val v = (ll * 255f + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val q = if (ll < 0.5f) ll * (1f + ss) else ll + ss - ll * ss
        val p = 2f * ll - q
        fun hue2rgb(t0: Float): Float {
            var t = t0
            if (t < 0f) t += 1f
            if (t > 1f) t -= 1f
            return when {
                t < 1f / 6f -> p + (q - p) * 6f * t
                t < 1f / 2f -> q
                t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
                else -> p
            }
        }
        val r = (hue2rgb(hh + 1f / 3f) * 255f + 0.5f).toInt().coerceIn(0, 255)
        val g = (hue2rgb(hh) * 255f + 0.5f).toInt().coerceIn(0, 255)
        val b = (hue2rgb(hh - 1f / 3f) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun mixArgb(a: Int, b: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val ar = (a shr 16) and 0xFF
        val ag = (a shr 8) and 0xFF
        val ab = a and 0xFF
        val br = (b shr 16) and 0xFF
        val bg = (b shr 8) and 0xFF
        val bb = b and 0xFF
        val r = (ar + (br - ar) * t + 0.5f).toInt().coerceIn(0, 255)
        val g = (ag + (bg - ag) * t + 0.5f).toInt().coerceIn(0, 255)
        val bl = (ab + (bb - ab) * t + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }

    fun luminance(argb: Int): Float {
        fun channel(c: Int): Float {
            val v = c / 255f
            return if (v <= 0.03928f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
        }
        val r = channel((argb shr 16) and 0xFF)
        val g = channel((argb shr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    fun shiftHue(argb: Int, delta: Float): Int {
        val hsl = rgbToHsl(argb)
        return hslToArgb(hsl[0] + delta, hsl[1], hsl[2])
    }

    fun darken(argb: Int, amount: Float): Int {
        val hsl = rgbToHsl(argb)
        return hslToArgb(hsl[0], hsl[1], (hsl[2] - amount).coerceIn(0f, 1f))
    }

    fun lighten(argb: Int, amount: Float): Int {
        val hsl = rgbToHsl(argb)
        return hslToArgb(hsl[0], hsl[1], (hsl[2] + amount).coerceIn(0f, 1f))
    }

    fun contrastOn(argb: Int): Int = if (luminance(argb) > 0.42f) 0xFF1B1B1F.toInt() else 0xFFFFFFFF.toInt()

    fun hexString(argb: Int): String = String.format("#%06X", argb and 0xFFFFFF)

    fun parseHex(text: String): Int? {
        val cleaned = text.trim().removePrefix("#")
        if (cleaned.length != 6) return null
        val v = cleaned.toLongOrNull(16) ?: return null
        return (0xFF000000L or v).toInt()
    }
}

/**
 * 由种子色通过 Material Color Utilities 的 HCT 色调板与 M3 基线 TonalSpot 方案生成完整 ColorScheme。
 *
 * 注意：此处【有意】使用 SchemeTonalSpot，而不是 SchemeExpressive。
 * SchemeExpressive 会按 M3E 规范把主色色相旋转 +240°（secondary/tertiary 也按区间旋转），
 * 导致用户选择蓝色等种子色时，实际生成的主色/容器色会变成绿/粉等完全不同的色系；
 * 自定义取色要求“所见即所得”，因此必须保留种子色相。
 * 这是有意为之，后续 UI 审查请勿改回 SchemeExpressive。
 */
@SuppressLint("RestrictedApi")
fun generateMaterialScheme(seed: Int, dark: Boolean): ColorScheme {
    val source = Hct.fromInt(seed)
    val s = SchemeTonalSpot(source, dark, 0.0)
    return if (!dark) {
        lightColorScheme(
            primary = Color(s.primary), onPrimary = Color(s.onPrimary),
            primaryContainer = Color(s.primaryContainer), onPrimaryContainer = Color(s.onPrimaryContainer),
            inversePrimary = Color(s.inversePrimary),
            secondary = Color(s.secondary), onSecondary = Color(s.onSecondary),
            secondaryContainer = Color(s.secondaryContainer), onSecondaryContainer = Color(s.onSecondaryContainer),
            tertiary = Color(s.tertiary), onTertiary = Color(s.onTertiary),
            tertiaryContainer = Color(s.tertiaryContainer), onTertiaryContainer = Color(s.onTertiaryContainer),
            background = Color(s.background), onBackground = Color(s.onBackground),
            surface = Color(s.surface), onSurface = Color(s.onSurface),
            surfaceVariant = Color(s.surfaceVariant), onSurfaceVariant = Color(s.onSurfaceVariant),
            surfaceTint = Color(s.surfaceTint), inverseSurface = Color(s.inverseSurface),
            inverseOnSurface = Color(s.inverseOnSurface),
            error = Color(s.error), onError = Color(s.onError),
            errorContainer = Color(s.errorContainer), onErrorContainer = Color(s.onErrorContainer),
            outline = Color(s.outline), outlineVariant = Color(s.outlineVariant),
            scrim = Color(s.scrim), surfaceBright = Color(s.surfaceBright), surfaceDim = Color(s.surfaceDim),
            surfaceContainerLowest = Color(s.surfaceContainerLowest),
            surfaceContainerLow = Color(s.surfaceContainerLow),
            surfaceContainer = Color(s.surfaceContainer),
            surfaceContainerHigh = Color(s.surfaceContainerHigh),
            surfaceContainerHighest = Color(s.surfaceContainerHighest),
            primaryFixed = Color(s.primaryFixed), primaryFixedDim = Color(s.primaryFixedDim),
            onPrimaryFixed = Color(s.onPrimaryFixed), onPrimaryFixedVariant = Color(s.onPrimaryFixedVariant),
            secondaryFixed = Color(s.secondaryFixed), secondaryFixedDim = Color(s.secondaryFixedDim),
            onSecondaryFixed = Color(s.onSecondaryFixed), onSecondaryFixedVariant = Color(s.onSecondaryFixedVariant),
            tertiaryFixed = Color(s.tertiaryFixed), tertiaryFixedDim = Color(s.tertiaryFixedDim),
            onTertiaryFixed = Color(s.onTertiaryFixed), onTertiaryFixedVariant = Color(s.onTertiaryFixedVariant)
        )
    } else {
        darkColorScheme(
            primary = Color(s.primary), onPrimary = Color(s.onPrimary),
            primaryContainer = Color(s.primaryContainer), onPrimaryContainer = Color(s.onPrimaryContainer),
            inversePrimary = Color(s.inversePrimary),
            secondary = Color(s.secondary), onSecondary = Color(s.onSecondary),
            secondaryContainer = Color(s.secondaryContainer), onSecondaryContainer = Color(s.onSecondaryContainer),
            tertiary = Color(s.tertiary), onTertiary = Color(s.onTertiary),
            tertiaryContainer = Color(s.tertiaryContainer), onTertiaryContainer = Color(s.onTertiaryContainer),
            background = Color(s.background), onBackground = Color(s.onBackground),
            surface = Color(s.surface), onSurface = Color(s.onSurface),
            surfaceVariant = Color(s.surfaceVariant), onSurfaceVariant = Color(s.onSurfaceVariant),
            surfaceTint = Color(s.surfaceTint), inverseSurface = Color(s.inverseSurface),
            inverseOnSurface = Color(s.inverseOnSurface),
            error = Color(s.error), onError = Color(s.onError),
            errorContainer = Color(s.errorContainer), onErrorContainer = Color(s.onErrorContainer),
            outline = Color(s.outline), outlineVariant = Color(s.outlineVariant),
            scrim = Color(s.scrim), surfaceBright = Color(s.surfaceBright), surfaceDim = Color(s.surfaceDim),
            surfaceContainerLowest = Color(s.surfaceContainerLowest),
            surfaceContainerLow = Color(s.surfaceContainerLow),
            surfaceContainer = Color(s.surfaceContainer),
            surfaceContainerHigh = Color(s.surfaceContainerHigh),
            surfaceContainerHighest = Color(s.surfaceContainerHighest),
            primaryFixed = Color(s.primaryFixed), primaryFixedDim = Color(s.primaryFixedDim),
            onPrimaryFixed = Color(s.onPrimaryFixed), onPrimaryFixedVariant = Color(s.onPrimaryFixedVariant),
            secondaryFixed = Color(s.secondaryFixed), secondaryFixedDim = Color(s.secondaryFixedDim),
            onSecondaryFixed = Color(s.onSecondaryFixed), onSecondaryFixedVariant = Color(s.onSecondaryFixedVariant),
            tertiaryFixed = Color(s.tertiaryFixed), tertiaryFixedDim = Color(s.tertiaryFixedDim),
            onTertiaryFixed = Color(s.onTertiaryFixed), onTertiaryFixedVariant = Color(s.onTertiaryFixedVariant)
        )
    }
}

/** 把 Material 3 ColorScheme 映射到应用语义色板，全部使用成对的 container/onContainer 角色。 */
fun FlowColors.Companion.fromScheme(scheme: ColorScheme, dark: Boolean): FlowColors {
    return FlowColors(
        primary = scheme.primary,
        primaryDark = scheme.primary,
        primaryLight = scheme.primaryContainer,
        accent = scheme.tertiary,
        accentLight = scheme.tertiaryContainer,
        // M3 无独立 warning/success 角色：warning 复用 error 配对，success 复用 secondary 配对，避免与 accent 完全同色。
        warning = scheme.error,
        warningLight = scheme.errorContainer,
        danger = scheme.error,
        dangerLight = scheme.errorContainer,
        success = scheme.secondary,
        successLight = scheme.secondaryContainer,
        text = scheme.onSurface,
        textSecondary = scheme.onSurfaceVariant,
        textHint = scheme.onSurfaceVariant,
        divider = scheme.outlineVariant,
        bg = scheme.surface,
        card = scheme.surfaceContainerHighest,
        inputBg = scheme.surfaceContainerHighest,
        onPrimary = scheme.onPrimary,
        onPrimaryLight = scheme.onPrimaryContainer,
        onAccent = scheme.onTertiary,
        onAccentLight = scheme.onTertiaryContainer,
        onWarning = scheme.onError,
        onWarningLight = scheme.onErrorContainer,
        onDanger = scheme.onError,
        onDangerLight = scheme.onErrorContainer,
        onSuccess = scheme.onSecondary,
        onSuccessLight = scheme.onSecondaryContainer,
        mask = scheme.scrim.copy(alpha = 0.66f),
        overlay = scheme.scrim.copy(alpha = if (dark) 0.8f else 0.6f)
    )
}
