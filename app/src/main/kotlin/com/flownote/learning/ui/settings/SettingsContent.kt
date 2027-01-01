package com.flownote.learning.ui.settings

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.LANG_FOLLOW_SYSTEM
import com.flownote.learning.model.LANG_ZH
import com.flownote.learning.model.LanguageOption
import com.flownote.learning.model.t
import com.flownote.learning.ui.AnimatedNumber
import com.flownote.learning.ui.ColorPickerDialog
import com.flownote.learning.ui.ColorUtils
import com.flownote.learning.ui.FlowButton
import com.flownote.learning.ui.FlowDialog
import com.flownote.learning.ui.FlowDivider
import com.flownote.learning.ui.FlowLanguageDropdown
import com.flownote.learning.ui.FlowScrollableColumn
import com.flownote.learning.ui.FlowSegmented
import com.flownote.learning.ui.FlowSwitch
import com.flownote.learning.ui.flowColors
import com.flownote.learning.ui.pressScale
import com.flownote.learning.ui.screenBottomPadding
import com.flownote.learning.ui.screenTopPadding

/**
 * 设置面板无状态内容：只接收 [SettingsUiState]、草稿态容器与回调。
 *
 * 不持有视图模型引用、不调存储 / 服务、不起业务协程；所有可变输入都来自参数。
 * 草稿态（两个清库确认弹窗开关、取色器开关）由 [SettingsDraftState] 传入，这里只读值并回写。
 *
 * [llmSettings] 是「在线大模型 / 联网搜索」子屏的插槽：它自己有状态入口
 * （[com.flownote.learning.ui.llmsettings.LlmSettingsScreen]），不能在这里直接调用，
 * 由有状态入口以插槽形式传入，位置与原实现一致（标题之后、外观设置之前）。
 */
@Composable
fun SettingsContent(
    state: SettingsUiState,
    draft: SettingsDraftState,
    onAction: (SettingsAction) -> Unit,
    onPickPresetColor: (Int) -> Unit,
    onChooseHaptic: (Boolean) -> Unit,
    llmSettings: @Composable () -> Unit
) {
    val c = flowColors()
    val context = LocalContext.current

    FlowScrollableColumn(
        modifier = Modifier.fillMaxSize().background(c.bg),
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp,
            top = screenTopPadding(), bottom = screenBottomPadding()
        )
    ) {
        llmSettings()

        FlowDivider(Modifier.padding(vertical = 16.dp))

        SettingsAppearanceSection(
            state = state,
            onChooseTheme = { onAction(SettingsAction.ChooseTheme(it)) },
            onChooseColorMode = { onAction(SettingsAction.ChooseColorMode(it)) },
            onPickPresetColor = onPickPresetColor,
            onRequestColorPicker = { draft.showColorPicker = true }
        )

        FlowDivider(Modifier.padding(vertical = 16.dp))

        SettingsHapticSection(
            hapticEnabled = state.hapticEnabled,
            onChooseHaptic = onChooseHaptic
        )

        FlowDivider(Modifier.padding(vertical = 16.dp))

        SettingsLanguageSection(
            language = state.language,
            languages = state.languages,
            languageIncomplete = state.languageIncomplete,
            onChooseLanguage = { onAction(SettingsAction.ChooseLanguage(it)) }
        )

        FlowDivider(Modifier.padding(vertical = 16.dp))

        SettingsStatsSection(
            sessionCount = state.sessionCount,
            noteCount = state.noteCount,
            correctedCount = state.correctedCount,
            doubtCount = state.doubtCount
        )

        FlowDivider(Modifier.padding(vertical = 16.dp))

        SettingsDataManagementSection(
            onRequestClearAll = { draft.confirmClearAll = true },
            onRequestClearLearning = { draft.confirmClearLearning = true }
        )
    }

    SettingsDialogs(
        seedColor = state.seedColor,
        draft = draft,
        context = context,
        onAction = onAction
    )
}

/** 外观：主题模式分段 + 取色方式分段 + 自定义色板（仅自定义模式展开）。 */
@Composable
private fun SettingsAppearanceSection(
    state: SettingsUiState,
    onChooseTheme: (String) -> Unit,
    onChooseColorMode: (String) -> Unit,
    onPickPresetColor: (Int) -> Unit,
    onRequestColorPicker: () -> Unit
) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme

    // 外观
    Text(t(R.string.apppanels_appearance), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 4.dp))
    Text(t(R.string.apppanels_follows_the_system_by_default_you_can), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 12.dp))
    FlowSegmented(
        options = listOf(
            t(R.string.apppanels_system) to state.themeSystem,
            t(R.string.apppanels_light) to state.themeLight,
            t(R.string.apppanels_dark) to state.themeDark
        ),
        selected = state.themeMode,
        onSelect = onChooseTheme
    )

    // Material You 取色方式：默认莫奈取色，可选自定义颜色
    Spacer(Modifier.height(16.dp))
    Text(t(R.string.apppanels_color_source), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(bottom = 8.dp))
    FlowSegmented(
        options = listOf(
            t(R.string.apppanels_monet_colors) to state.colorModeMonet,
            t(R.string.apppanels_custom_color) to state.colorModeCustom
        ),
        selected = state.colorMode,
        onSelect = onChooseColorMode
    )
    Text(
        if (state.colorMode == state.colorModeCustom) t(R.string.apppanels_pick_a_primary_color_from_presets_or)
        else t(R.string.apppanels_follow_wallpaper_dynamic_colors_by),
        style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp)
    )
    AnimatedVisibility(
        visible = state.colorMode == state.colorModeCustom,
        enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
            fadeIn(animationSpec = motion.fastEffectsSpec()),
        exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
            fadeOut(animationSpec = motion.fastEffectsSpec())
    ) {
        Column {
            Spacer(Modifier.height(10.dp))
            Text(t(R.string.apppanels_presets), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.fillMaxWidth())
            SettingsPresetColors(
                presets = state.presetColors,
                seedColor = state.seedColor,
                onPickPresetColor = onPickPresetColor
            )
            Spacer(Modifier.height(4.dp))
            SettingsCurrentColorRow(
                seedColor = state.seedColor,
                onRequestColorPicker = onRequestColorPicker
            )
        }
    }
}

/** 预设色板：48dp 触控目标 + 32dp 色块，带单选 / 色值语义。 */
@Composable
private fun SettingsPresetColors(
    presets: List<Int>,
    seedColor: Int,
    onPickPresetColor: (Int) -> Unit
) {
    val motion = MaterialTheme.motionScheme
    FlowRow(modifier = Modifier.fillMaxWidth().padding(top = 4.dp).selectableGroup()) {
        for (preset in presets) {
            val selected = (preset and 0xFFFFFF) == (seedColor and 0xFFFFFF)
            val hex = ColorUtils.hexString(preset)
            val interaction = remember { MutableInteractionSource() }
            val borderWidth by animateDpAsState(
                targetValue = if (selected) 3.dp else 1.dp,
                animationSpec = motion.fastEffectsSpec(),
                label = "presetBorder"
            )
            // 48dp 触控目标 + 32dp 色块，符合 M3 最小可点击目标要求，并提供单选/色值语义
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .pressScale(interaction, pressedScale = 0.88f)
                    .clip(CircleShape)
                    .selectable(
                        selected = selected,
                        interactionSource = interaction,
                        indication = LocalIndication.current,
                        role = Role.RadioButton
                    ) { onPickPresetColor(preset) }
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
}

/** 当前颜色行：色块 + 色值 + 「取色」按钮（打开自定义取色器）。 */
@Composable
private fun SettingsCurrentColorRow(
    seedColor: Int,
    onRequestColorPicker: () -> Unit
) {
    val c = flowColors()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color(seedColor))
                .border(1.dp, c.divider, CircleShape)
        )
        Column(modifier = Modifier.padding(start = 10.dp).weight(1f)) {
            Text(t(R.string.apppanels_current_color), style = MaterialTheme.typography.labelSmall, color = c.textHint)
            Text(ColorUtils.hexString(seedColor), style = MaterialTheme.typography.bodyMedium, color = c.text)
        }
        FlowButton(
            t(R.string.apppanels_pick_a_color), onRequestColorPicker, height = 34.dp,
            bg = c.primaryLight, fg = c.onPrimaryLight, fontSize = 12
        )
    }
}

/** 触感反馈：上层统一控制 FlowHaptics 是否执行震动。 */
@Composable
private fun SettingsHapticSection(
    hapticEnabled: Boolean,
    onChooseHaptic: (Boolean) -> Unit
) {
    val c = flowColors()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(t(R.string.apppanels_haptic_feedback), style = MaterialTheme.typography.bodyMedium, color = c.text)
            Text(
                t(R.string.apppanels_provide_subtle_vibration_for_button),
                style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
            )
        }
        FlowSwitch(hapticEnabled, { onChooseHaptic(it) })
    }
}

/** 语言：下拉选择器（顶部固定「跟随设备语言」）；翻译不完善时复用本区块既有说明文字位提示。 */
@Composable
private fun SettingsLanguageSection(
    language: String,
    languages: List<LanguageOption>,
    languageIncomplete: Boolean,
    onChooseLanguage: (String) -> Unit
) {
    val c = flowColors()
    val followLabel = t(R.string.language_follow_system)
    val options = listOf(LanguageOption(LANG_FOLLOW_SYSTEM, followLabel)) + languages
    val selectedLabel = options.firstOrNull { it.tag == language }?.label ?: language.ifEmpty { followLabel }
    Text(t(R.string.apppanels_language), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 4.dp))
    Text(
        if (languageIncomplete) t(R.string.apppanels_language_incomplete_notice)
        else t(R.string.apppanels_choose_the_display_language),
        style = MaterialTheme.typography.bodySmall,
        color = c.textSecondary,
        modifier = Modifier.padding(bottom = 12.dp)
    )
    FlowLanguageDropdown(
        options = options,
        selectedTag = language,
        selectedLabel = selectedLabel,
        onSelect = onChooseLanguage,
        searchHint = t(R.string.language_search_hint),
        noResultText = t(R.string.language_no_results),
        incompleteBadge = t(R.string.language_incomplete_badge)
    )
}

/** 使用统计：会话 / 笔记 / 已修订 / 疑问四项。 */
@Composable
private fun SettingsStatsSection(
    sessionCount: Int,
    noteCount: Int,
    correctedCount: Int,
    doubtCount: Int
) {
    val c = flowColors()
    Text(t(R.string.apppanels_usage_stats), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 8.dp))
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        SettingStat(t(R.string.apppanels_sessions), sessionCount, Modifier.weight(1f))
        SettingStat(t(R.string.apppanels_notes), noteCount, Modifier.weight(1f))
        SettingStat(t(R.string.data_corrected), correctedCount, Modifier.weight(1f))
        SettingStat(t(R.string.apppanels_doubts), doubtCount, Modifier.weight(1f))
    }
}

@Composable
private fun SettingStat(label: String, value: Int, modifier: Modifier) {
    val c = flowColors()
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedNumber(value = value, style = MaterialTheme.typography.titleLarge, color = c.primary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp))
    }
}

/** 数据管理：两个清库入口按钮与说明文案（只负责打开确认弹窗）。 */
@Composable
private fun SettingsDataManagementSection(
    onRequestClearAll: () -> Unit,
    onRequestClearLearning: () -> Unit
) {
    val c = flowColors()
    Text(t(R.string.apppanels_data_management), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 4.dp))
    Text(
        t(R.string.apppanels_both_clearing_options_only_affect_this),
        style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 12.dp)
    )
    FlowButton(
        t(R.string.apppanels_clear_all_information), onRequestClearAll, modifier = Modifier.fillMaxWidth(), height = 42.dp,
        bg = c.danger, fg = c.onDanger, fontSize = 12
    )
    Text(
        t(R.string.apppanels_clears_all_local_data_notes_confirmed) +
            t(R.string.apppanels_material_library_goals_plans_cloud),
        style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp)
    )
    FlowButton(
        t(R.string.apppanels_delete_notes_relay_review_progress), onRequestClearLearning, modifier = Modifier.fillMaxWidth(), height = 42.dp,
        bg = c.card, fg = c.danger, borderColor = c.danger, fontSize = 12
    )
    Text(
        t(R.string.apppanels_only_learning_process_data_is_deleted),
        style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    )
}

/**
 * 三个弹窗：清除所有信息确认、删除学习过程数据确认、自定义取色器。
 *
 * 清库两条路径只负责「关弹窗 + 发 Action」，参数与后续动作（主题复位 / 运行时状态重置 / 重启 / 提示分支）
 * 全部在 ViewModel 里按原实现顺序执行；这里不改顺序、不加重试、不吞异常。
 */
@Composable
private fun SettingsDialogs(
    seedColor: Int,
    draft: SettingsDraftState,
    context: Context,
    onAction: (SettingsAction) -> Unit
) {
    if (draft.confirmClearAll) {
        FlowDialog(
            title = t(R.string.apppanels_clear_all_information),
            message = t(R.string.apppanels_this_will_clear_all_local_data_all) +
                t(R.string.apppanels_learner_profile_snapshots_material) +
                t(R.string.apppanels_the_app_will_restart_automatically),
            confirmText = t(R.string.apppanels_confirm_clear),
            onConfirm = {
                draft.confirmClearAll = false
                onAction(SettingsAction.ClearAllInformation(context))
            },
            onDismiss = { draft.confirmClearAll = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }

    if (draft.confirmClearLearning) {
        FlowDialog(
            title = t(R.string.apppanels_delete_notes_relay_review_progress),
            message = t(R.string.apppanels_this_will_delete_all_local_notes) +
                t(R.string.apppanels_the_material_library_goals_plans_profile),
            confirmText = t(R.string.apppanels_confirm_delete),
            onConfirm = {
                draft.confirmClearLearning = false
                onAction(SettingsAction.ClearLearningData(context))
            },
            onDismiss = { draft.confirmClearLearning = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }

    if (draft.showColorPicker) {
        ColorPickerDialog(
            initialColor = seedColor,
            onConfirm = { color ->
                draft.showColorPicker = false
                onAction(SettingsAction.ChooseSeedColor(color))
            },
            onDismiss = { draft.showColorPicker = false }
        )
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun SettingsContentPreview() {
    MaterialTheme {
        SettingsContent(
            state = SettingsUiState(
                language = LANG_ZH,
                themeMode = "system",
                colorMode = "custom",
                seedColor = 0xFF6750A4.toInt(),
                hapticEnabled = true,
                sessionCount = 3,
                noteCount = 42,
                correctedCount = 7,
                doubtCount = 2,
                themeSystem = "system",
                themeLight = "light",
                themeDark = "dark",
                colorModeMonet = "monet",
                colorModeCustom = "custom",
                presetColors = listOf(0xFF6750A4.toInt(), 0xFF006874.toInt(), 0xFF984061.toInt())
            ),
            draft = rememberSettingsDraftState(),
            onAction = {},
            onPickPresetColor = {},
            onChooseHaptic = {},
            llmSettings = {}
        )
    }
}
