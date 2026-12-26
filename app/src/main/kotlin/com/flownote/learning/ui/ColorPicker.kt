@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.flownote.learning.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flownote.learning.R
import com.flownote.learning.model.ColorSchemeService
import com.flownote.learning.model.t

/** 自定义取色的预设色板（定义在数据层，首个同时作为默认种子色）。 */
val MATERIAL_PRESET_COLORS: List<Int> = ColorSchemeService.PRESET_COLORS

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPickerDialog(
    initialColor: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val c = flowColors()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val initialHsl = remember(initialColor) { ColorUtils.rgbToHsl(initialColor) }
    var hue by remember { mutableFloatStateOf(initialHsl[0]) }
    // 保留用户初始颜色的真实饱和度，未调整直接确认时不能改变颜色。
    var sat by remember { mutableFloatStateOf(initialHsl[1].coerceIn(0f, 1f)) }
    var light by remember { mutableFloatStateOf(initialHsl[2].coerceIn(0f, 1f)) }
    val current = ColorUtils.hslToArgb(hue, sat, light)
    val animatedCurrent by animateColorAsState(
        targetValue = Color(current),
        animationSpec = motion.fastEffectsSpec(),
        label = "pickerCurrentColor"
    )
    val hueState = rememberSliderState(hue, 0, 0f..360f)
    val satState = rememberSliderState(sat, 0, 0f..1f)
    val lightState = rememberSliderState(light, 0, 0f..1f)
    LaunchedEffect(hue) { if (hueState.value != hue) hueState.value = hue }
    LaunchedEffect(sat) { if (satState.value != sat) satState.value = sat }
    LaunchedEffect(light) { if (lightState.value != light) lightState.value = light }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(R.string.apppanels_pick_a_color), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(animatedCurrent)
                            .border(2.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(t(R.string.apppanels_current_color), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(ColorUtils.hexString(current), style = MaterialTheme.typography.titleMedium)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(t(R.string.apppanels_presets), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(modifier = Modifier.fillMaxWidth().padding(top = 6.dp).selectableGroup()) {
                    for (preset in MATERIAL_PRESET_COLORS) {
                        val selected = (preset and 0xFFFFFF) == (current and 0xFFFFFF)
                        val hex = ColorUtils.hexString(preset)
                        val interaction = remember { MutableInteractionSource() }
                        val borderWidth by animateDpAsState(
                            targetValue = if (selected) 3.dp else 1.dp,
                            animationSpec = motion.fastEffectsSpec(),
                            label = "pickerPresetBorder"
                        )
                        Box(
                            modifier = Modifier
                                .padding(end = 4.dp, bottom = 4.dp)
                                .size(48.dp)
                                .pressScale(interaction, pressedScale = 0.88f)
                                .clip(CircleShape)
                                .selectable(
                                    selected = selected,
                                    interactionSource = interaction,
                                    indication = LocalIndication.current,
                                    role = Role.RadioButton
                                ) {
                                    haptics.tick()
                                    val hsl = ColorUtils.rgbToHsl(preset)
                                    hue = hsl[0]
                                    sat = hsl[1]
                                    light = hsl[2]
                                }
                                .semantics { contentDescription = hex },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(preset))
                                    .border(
                                        borderWidth,
                                        if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                                        CircleShape
                                    )
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("${t(R.string.color_hue)}  ${hue.toInt()}°", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(
                    state = hueState,
                    modifier = Modifier.semantics { contentDescription = t(R.string.color_hue) },
                    onValueChange = { hueState.value = it; hue = it }
                )
                Text("${t(R.string.color_saturation)}  ${(sat * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(
                    state = satState,
                    modifier = Modifier.semantics { contentDescription = t(R.string.color_saturation) },
                    onValueChange = { satState.value = it; sat = it }
                )
                Text("${t(R.string.color_lightness)}  ${(light * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(
                    state = lightState,
                    modifier = Modifier.semantics { contentDescription = t(R.string.color_lightness) },
                    onValueChange = { lightState.value = it; light = it }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { haptics.confirm(); onConfirm(current) }, shapes = ButtonDefaults.shapes()) { Text(t(R.string.apppanels_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(t(R.string.apppanels_cancel)) }
        }
    )
}
