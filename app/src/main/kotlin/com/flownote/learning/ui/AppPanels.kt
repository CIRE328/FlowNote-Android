@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.flownote.learning.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.R
import com.flownote.learning.model.ColorSchemeService
import com.flownote.learning.model.DataResetService
import com.flownote.learning.model.HapticService
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LANG_EN
import com.flownote.learning.model.LANG_ZH
import com.flownote.learning.model.ThemeModeService
import com.flownote.learning.model.normalizeLanguage
import com.flownote.learning.model.t
import kotlinx.coroutines.launch

private const val APP_VERSION = "1.7.0"

@Composable
fun TipsPanel() {
    val c = flowColors()
    val steps = listOf(
        Triple("1", R.string.capture_capture, R.string.apppanels_on_the_capture_page_choose_or_create_a_s),
        Triple("2", R.string.components_save_to_library, R.string.apppanels_on_the_notes_page_tap_save_to_library_fo),
        Triple("3", R.string.review_review, R.string.apppanels_knowledge_cards_are_generated_on_the_rev),
        Triple("4", R.string.main_profile, R.string.apppanels_view_the_8_dimension_pie_chart_on_the_pr),
        Triple("5", R.string.main_materials_goals, R.string.apppanels_add_or_import_materials_on_the_materials),
        Triple("6", R.string.apppanels_integration, R.string.apppanels_fill_in_the_service_url_key_and_model_na)
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(t(R.string.apppanels_getting_started), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))
        for ((no, titleRes, descRes) in steps) {
            Row(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier.size(24.dp).clip(MaterialTheme.shapes.small).background(c.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(no, style = MaterialTheme.typography.titleSmall, color = c.onPrimary)
                }
                Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(t(titleRes), style = MaterialTheme.typography.bodyMedium, color = c.text)
                    Text(t(descRes), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        Text(
            t(R.string.apppanels_note_recognition_results_come_from_on_de) +
                t(R.string.apppanels_cloud_answers_doubts_organizing_results) +
                t(R.string.apppanels_no_network_requests_are_made_when_the_cl),
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPanel() {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val vm: FlowNoteViewModel = viewModel()
    val lang by vm.language.collectAsState()
    val sessions by vm.sessions.collectAsState()
    val themeMode by vm.themeMode.collectAsState()
    val colorMode by vm.colorMode.collectAsState()
    val seedColor by vm.seedColor.collectAsState()
    val hapticEnabled by vm.hapticEnabled.collectAsState()

    var confirmClearAll by remember { mutableStateOf(false) }
    var confirmClearLearning by remember { mutableStateOf(false) }
    var showColorPicker by remember { mutableStateOf(false) }

    val totalNotes = sessions.sumOf { it.notes.size }
    val correctedCount = sessions.sumOf { s -> s.notes.count { it.hasHistory() } }
    val doubtCount = sessions.sumOf { it.doubtCount() }

    fun chooseTheme(mode: String) {
        val normalized = ThemeModeService.parse(mode)
        val prev = vm.themeMode.value
        vm.updateThemeMode(normalized)
        vm.viewModelScope.launch {
            val saved = ThemeModeService.save(normalized)
            if (!saved) {
                vm.updateThemeMode(prev)
                toast(t(R.string.apppanels_failed_to_save_settings_please_try_again))
            } else {
                vm.refreshReviewWidget()
            }
        }
    }

    fun chooseLanguage(value: String) {
        val next = normalizeLanguage(value)
        if (next == vm.language.value) return
        I18nService.apply(next)
        vm.updateLanguage(next)
        vm.refreshReviewWidget()
    }

    fun chooseHaptic(enabled: Boolean) {
        val prev = vm.hapticEnabled.value
        if (prev == enabled) return
        vm.updateHapticEnabled(enabled)
        // 打开时立刻给一次触感确认；关闭时调用会被 FlowHaptics 总开关拦截。
        if (enabled) haptics.toggle()
        vm.viewModelScope.launch {
            val saved = HapticService.save(enabled)
            if (!saved) {
                vm.updateHapticEnabled(prev)
                toast(t(R.string.apppanels_failed_to_save_settings_please_try_again))
            }
        }
    }

    fun chooseColorMode(mode: String) {
        vm.viewModelScope.launch {
            val saved = vm.updateColorMode(mode)
            if (!saved) {
                toast(t(R.string.apppanels_failed_to_save_color_settings_please_ret))
                return@launch
            }
        }
    }

    fun chooseSeed(color: Int) {
        vm.viewModelScope.launch {
            val saved = vm.updateSeedColor(color)
            if (!saved) {
                toast(t(R.string.apppanels_failed_to_save_color_settings_please_ret))
                return@launch
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(t(R.string.apppanels_settings), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))

        LlmSettingsPanel()

        FlowDivider(Modifier.padding(vertical = 16.dp))

        // 外观
        Text(t(R.string.apppanels_appearance), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 4.dp))
        Text(t(R.string.apppanels_follows_the_system_by_default_you_can_al), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 12.dp))
        FlowSegmented(
            options = listOf(
                t(R.string.apppanels_system) to ThemeModeService.SYSTEM,
                t(R.string.apppanels_light) to ThemeModeService.LIGHT,
                t(R.string.apppanels_dark) to ThemeModeService.DARK
            ),
            selected = themeMode,
            onSelect = { chooseTheme(it) }
        )

        // Material You 取色方式：默认莫奈取色，可选自定义颜色
        Spacer(Modifier.height(16.dp))
        Text(t(R.string.apppanels_color_source), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(bottom = 8.dp))
        FlowSegmented(
            options = listOf(
                t(R.string.apppanels_monet_colors) to ColorSchemeService.MODE_MONET,
                t(R.string.apppanels_custom_color) to ColorSchemeService.MODE_CUSTOM
            ),
            selected = colorMode,
            onSelect = { chooseColorMode(it) }
        )
        Text(
            if (colorMode == ColorSchemeService.MODE_CUSTOM) t(R.string.apppanels_pick_a_primary_color_from_presets_or_hue)
            else t(R.string.apppanels_follow_wallpaper_dynamic_colors_by_defau),
            style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp)
        )
        AnimatedVisibility(
            visible = colorMode == ColorSchemeService.MODE_CUSTOM,
            enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                fadeIn(animationSpec = motion.fastEffectsSpec()),
            exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                fadeOut(animationSpec = motion.fastEffectsSpec())
        ) {
            Column {
                Spacer(Modifier.height(10.dp))
                Text(t(R.string.apppanels_presets), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.fillMaxWidth())
                FlowRow(modifier = Modifier.fillMaxWidth().padding(top = 4.dp).selectableGroup()) {
                    for (preset in MATERIAL_PRESET_COLORS) {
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
                                ) { haptics.tick(); chooseSeed(preset) }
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
                        t(R.string.apppanels_pick_a_color), { showColorPicker = true }, height = 34.dp,
                        bg = c.primaryLight, fg = c.onPrimaryLight, fontSize = 12
                    )
                }
            }
        }

        FlowDivider(Modifier.padding(vertical = 16.dp))

        // 触感反馈：上层统一控制 FlowHaptics 是否执行震动
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(t(R.string.apppanels_haptic_feedback), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(
                    t(R.string.apppanels_provide_subtle_vibration_for_button_taps),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                )
            }
            FlowSwitch(hapticEnabled, { chooseHaptic(it) })
        }

        FlowDivider(Modifier.padding(vertical = 16.dp))

        // 语言
        Text(t(R.string.apppanels_language), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 4.dp))
        Text(t(R.string.apppanels_choose_the_display_language), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 12.dp))
        FlowSegmented(
            options = listOf(t(R.string.material_chinese) to LANG_ZH, t(R.string.apppanels_english) to LANG_EN),
            selected = lang,
            onSelect = { chooseLanguage(it) }
        )

        FlowDivider(Modifier.padding(vertical = 16.dp))

        // 使用统计
        Text(t(R.string.apppanels_usage_stats), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 8.dp))
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            SettingStat(t(R.string.apppanels_sessions), sessions.size, Modifier.weight(1f))
            SettingStat(t(R.string.apppanels_notes), totalNotes, Modifier.weight(1f))
            SettingStat(t(R.string.data_corrected), correctedCount, Modifier.weight(1f))
            SettingStat(t(R.string.apppanels_doubts), doubtCount, Modifier.weight(1f))
        }

        FlowDivider(Modifier.padding(vertical = 16.dp))

        // 数据管理
        Text(t(R.string.apppanels_data_management), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 4.dp))
        Text(
            t(R.string.apppanels_both_clearing_options_only_affect_this_d),
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 12.dp)
        )
        FlowButton(
            t(R.string.apppanels_clear_all_information), { confirmClearAll = true }, modifier = Modifier.fillMaxWidth(), height = 42.dp,
            bg = c.danger, fg = c.onDanger, fontSize = 12
        )
        Text(
            t(R.string.apppanels_clears_all_local_data_notes_confirmed_re) +
                t(R.string.apppanels_material_library_goals_plans_cloud_searc),
            style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp)
        )
        FlowButton(
            t(R.string.apppanels_delete_notes_relay_review_progress), { confirmClearLearning = true }, modifier = Modifier.fillMaxWidth(), height = 42.dp,
            bg = c.card, fg = c.danger, borderColor = c.danger, fontSize = 12
        )
        Text(
            t(R.string.apppanels_only_learning_process_data_is_deleted_ma),
            style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
        )
    }

    if (confirmClearAll) {
        FlowDialog(
            title = t(R.string.apppanels_clear_all_information),
            message = t(R.string.apppanels_this_will_clear_all_local_data_all_notes) +
                t(R.string.apppanels_learner_profile_snapshots_material_libra) +
                t(R.string.apppanels_the_app_will_restart_automatically_after),
            confirmText = t(R.string.apppanels_confirm_clear),
            onConfirm = {
                confirmClearAll = false
                vm.viewModelScope.launch {
                    val ok = DataResetService.clearAllInformation(context)
                    if (ok) {
                        vm.updateThemeMode(ThemeModeService.SYSTEM)
                        vm.resetRuntimeState()
                        vm.restartApp(context)
                    } else {
                        toast(t(R.string.apppanels_clear_failed_please_retry_later))
                    }
                }
            },
            onDismiss = { confirmClearAll = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }

    if (confirmClearLearning) {
        FlowDialog(
            title = t(R.string.apppanels_delete_notes_relay_review_progress),
            message = t(R.string.apppanels_this_will_delete_all_local_notes_includi) +
                t(R.string.apppanels_the_material_library_goals_plans_profile),
            confirmText = t(R.string.apppanels_confirm_delete),
            onConfirm = {
                confirmClearLearning = false
                vm.viewModelScope.launch {
                    val ok = DataResetService.clearLearningData(context)
                    if (ok) {
                        vm.resetRuntimeState()
                        toast(t(R.string.apppanels_notes_relay_and_review_progress_deleted))
                    } else {
                        toast(t(R.string.apppanels_delete_failed_please_retry_later))
                    }
                }
            },
            onDismiss = { confirmClearLearning = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }

    if (showColorPicker) {
        ColorPickerDialog(
            initialColor = seedColor,
            onConfirm = { color ->
                showColorPicker = false
                chooseSeed(color)
            },
            onDismiss = { showColorPicker = false }
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val c = flowColors()
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.width(80.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.weight(1f))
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

private data class HelpTopic(val key: String, val title: String, val body: String)

@Composable
fun HelpPanel() {
    val c = flowColors()
    val haptics = rememberFlowHaptics()
    var openKey by remember { mutableStateOf("") }
    val topics = listOf(
        HelpTopic(
            "capture", t(R.string.apppanels_capture_recognition),
            t(R.string.apppanels_before_capturing_choose_or_create_a_stud) + "\n\n" +
                t(R.string.apppanels_photo_recognition_gallery_images_and_han) + "\n\n" +
                t(R.string.apppanels_with_translate_after_capture_on_the_clou)
        ),
        HelpTopic(
            "notes", t(R.string.apppanels_notes_confirmation),
            t(R.string.apppanels_each_note_shows_its_creation_time_to_the) + "\n\n" +
                t(R.string.apppanels_a_note_counts_toward_your_profile_and_en) + "\n\n" +
                t(R.string.apppanels_every_note_has_an_ai_optimize_note_butto)
        ),
        HelpTopic(
            "relay", t(R.string.apppanels_cross_device_relay),
            t(R.string.apppanels_cross_device_relay_packs_the_current_ses) + "\n\n" +
                t(R.string.apppanels_it_supports_wi_fi_direct_the_same_wi_fi) + "\n\n" +
                t(R.string.apppanels_relay_logs_are_shown_to_the_minute_long)
        ),
        HelpTopic(
            "review", t(R.string.apppanels_review_spaced_repetition),
            t(R.string.apppanels_knowledge_cards_come_only_from_confirmed) + "\n\n" +
                t(R.string.apppanels_marking_mastered_schedules_the_next_revi)
        ),
        HelpTopic(
            "profile", t(R.string.apppanels_profile_planning_q_a),
            t(R.string.apppanels_the_profile_is_computed_on_this_device_f) + "\n\n" +
                t(R.string.apppanels_the_profile_is_stored_locally_as_a_snaps)
        ),
        HelpTopic(
            "doubt", t(R.string.apppanels_doubt_discovery),
            t(R.string.apppanels_tap_find_doubts_with_profile_on_a_note_t) + "\n\n" +
                t(R.string.apppanels_when_web_search_is_on_public_web_referen)
        ),
        HelpTopic(
            "material", t(R.string.apppanels_material_organizing),
            t(R.string.apppanels_the_library_supports_pasting_text_and_im) + "\n\n" +
                t(R.string.apppanels_only_materials_you_add_import_manually_a) + "\n\n" +
                t(R.string.apppanels_tap_classify_materials_and_the_cloud_llm)
        ),
        HelpTopic(
            "goal", t(R.string.apppanels_goals_plans),
            t(R.string.apppanels_add_periodic_goals_under_goals_plans_on)
        ),
        HelpTopic(
            "llm", t(R.string.apppanels_online_llm_skill_orchestration),
            t(R.string.apppanels_fill_in_an_openai_compatible_service_url) + "\n\n" +
                t(R.string.apppanels_your_api_key_is_encrypted_by_android_key) + "\n\n" +
                t(R.string.apppanels_profile_q_a_supports_on_device_skill_ass)
        ),
        HelpTopic(
            "ai", t(R.string.apppanels_ai_sources_data_notes),
            t(R.string.apppanels_on_device_capabilities_preferred_locally) + "\n\n" +
                t(R.string.apppanels_cloud_capabilities_requires_your_own_api) + "\n\n" +
                t(R.string.apppanels_web_search_uses_bing_rss_by_default_and) + "\n\n" +
                t(R.string.apppanels_data_clearing_in_settings_only_affects_t)
        )
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(t(R.string.apppanels_features), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))
        Column(modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(c.card)) {
            for ((index, item) in topics.withIndex()) {
                val open = openKey == item.key
                val rotation by animateFloatAsState(
                    targetValue = if (open) 180f else 0f,
                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                    label = "helpArrow"
                )
                val rowInteraction = remember { MutableInteractionSource() }
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScale(rowInteraction, pressedScale = 0.98f)
                            .heightIn(min = 56.dp)
                            .clickable(
                                interactionSource = rowInteraction,
                                indication = LocalIndication.current,
                                role = Role.Button,
                                onClickLabel = if (open) t(R.string.apppanels_collapse) else t(R.string.apppanels_expand)
                            ) {
                                haptics.tick()
                                openKey = if (openKey == item.key) "" else item.key
                            }
                            .semantics { stateDescription = if (open) t(R.string.apppanels_expanded) else t(R.string.apppanels_collapsed) }
                            .padding(horizontal = 16.dp)
                    ) {
                        Text(item.title, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                        Icon(
                            imageVector = Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = c.textHint,
                            modifier = Modifier.size(20.dp).rotate(rotation)
                        )
                    }
                    AnimatedVisibility(
                        visible = open,
                        enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                            fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                        exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                            fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
                    ) {
                        Text(
                            item.body, style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                        )
                    }
                    if (index < topics.size - 1) FlowDivider(Modifier.padding(start = 16.dp))
                }
            }
        }
    }
}

@Composable
fun AboutPanel() {
    val c = flowColors()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(t(R.string.apppanels_about), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))
        Text(t(R.string.apppanels_relay_style_ai_learning_flow), style = MaterialTheme.typography.titleLarge, color = c.primary)
        Text(t(R.string.apppanels_flownote_learning_that_never_stops_acros), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
        AboutRow(t(R.string.apppanels_version), APP_VERSION)
        AboutRow(
            t(R.string.apppanels_core_capabilities),
            t(R.string.apppanels_ocr_speech_tts_and_handwriting_cross_dev)
        )
        FlowDivider(Modifier.padding(vertical = 16.dp))
        Text(
            t(R.string.apppanels_entry_for_the_20th_national_college_stud),
            style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
    }
}

@Composable
private fun AboutRow(label: String, value: String) {
    val c = flowColors()
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.width(80.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.weight(1f))
    }
}
