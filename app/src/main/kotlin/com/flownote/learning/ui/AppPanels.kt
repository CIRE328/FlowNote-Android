package com.flownote.learning.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.t

private const val APP_VERSION = "1.8.0"

@Composable
fun TipsPanel() {
    val c = flowColors()
    val steps = listOf(
        Triple("1", R.string.capture_capture, R.string.apppanels_on_the_capture_page_choose_or_create),
        Triple("2", R.string.components_save_to_library, R.string.apppanels_on_the_notes_page_tap_save_to_library),
        Triple("3", R.string.review_review, R.string.apppanels_knowledge_cards_are_generated_on_the),
        Triple("4", R.string.main_profile, R.string.apppanels_view_the_dimension_pie_chart_on_the),
        Triple("5", R.string.main_materials_goals, R.string.apppanels_add_or_import_materials_on_the_materials),
        Triple("6", R.string.apppanels_integration, R.string.apppanels_fill_in_the_service_url_key_and_model)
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
            t(R.string.apppanels_note_recognition_results_come_from) +
                t(R.string.apppanels_cloud_answers_doubts_organizing_results) +
                t(R.string.apppanels_no_network_requests_are_made_when_the),
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
        )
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
            t(R.string.apppanels_before_capturing_choose_or_create_a) + "\n\n" +
                t(R.string.apppanels_photo_recognition_gallery_images_and) + "\n\n" +
                t(R.string.apppanels_with_translate_after_capture_on_the)
        ),
        HelpTopic(
            "notes", t(R.string.apppanels_notes_confirmation),
            t(R.string.apppanels_each_note_shows_its_creation_time_to) + "\n\n" +
                t(R.string.apppanels_a_note_counts_toward_your_profile_and) + "\n\n" +
                t(R.string.apppanels_every_note_has_an_ai_optimize_note)
        ),
        HelpTopic(
            "relay", t(R.string.apppanels_cross_device_relay),
            t(R.string.apppanels_cross_device_relay_packs_the_current) + "\n\n" +
                t(R.string.apppanels_it_supports_wi_fi_direct_the_same_wi) + "\n\n" +
                t(R.string.apppanels_relay_logs_are_shown_to_the_minute)
        ),
        HelpTopic(
            "review", t(R.string.apppanels_review_spaced_repetition),
            t(R.string.apppanels_knowledge_cards_come_only_from_confirmed) + "\n\n" +
                t(R.string.apppanels_marking_mastered_schedules_the_next)
        ),
        HelpTopic(
            "profile", t(R.string.apppanels_profile_planning_q_a),
            t(R.string.apppanels_the_profile_is_computed_on_this_device) + "\n\n" +
                t(R.string.apppanels_the_profile_is_stored_locally_as_a)
        ),
        HelpTopic(
            "doubt", t(R.string.apppanels_doubt_discovery),
            t(R.string.apppanels_tap_find_doubts_with_profile_on_a_note) + "\n\n" +
                t(R.string.apppanels_when_web_search_is_on_public_web)
        ),
        HelpTopic(
            "material", t(R.string.apppanels_material_organizing),
            t(R.string.apppanels_the_library_supports_pasting_text_and) + "\n\n" +
                t(R.string.apppanels_only_materials_you_add_import_manually) + "\n\n" +
                t(R.string.apppanels_tap_classify_materials_and_the_cloud)
        ),
        HelpTopic(
            "goal", t(R.string.apppanels_goals_plans),
            t(R.string.apppanels_add_periodic_goals_under_goals_plans)
        ),
        HelpTopic(
            "llm", t(R.string.apppanels_online_llm_skill_orchestration),
            t(R.string.apppanels_fill_in_an_openai_compatible_service) + "\n\n" +
                t(R.string.apppanels_your_api_key_is_encrypted_by_android) + "\n\n" +
                t(R.string.apppanels_profile_q_a_supports_on_device_skill)
        ),
        HelpTopic(
            "ai", t(R.string.apppanels_ai_sources_data_notes),
            t(R.string.apppanels_on_device_capabilities_preferred_locally) + "\n\n" +
                t(R.string.apppanels_cloud_capabilities_requires_your_own) + "\n\n" +
                t(R.string.apppanels_web_search_uses_bing_rss_by_default) + "\n\n" +
                t(R.string.apppanels_data_clearing_in_settings_only_affects)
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
        Text(t(R.string.apppanels_flownote_learning_that_never_stops), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
        AboutRow(t(R.string.apppanels_version), APP_VERSION)
        AboutRow(
            t(R.string.apppanels_core_capabilities),
            t(R.string.apppanels_ocr_speech_tts_and_handwriting_cross)
        )
        FlowDivider(Modifier.padding(vertical = 16.dp))
        Text(
            t(R.string.apppanels_entry_for_the_20th_national_college),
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
