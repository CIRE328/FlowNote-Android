package com.flownote.learning.ui.llmsettings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.t
import com.flownote.learning.ui.FlowButton
import com.flownote.learning.ui.FlowDialog
import com.flownote.learning.ui.FlowDivider
import com.flownote.learning.ui.FlowSwitch
import com.flownote.learning.ui.FlowTextField
import com.flownote.learning.ui.FlowWavyProgress
import com.flownote.learning.ui.InfoDialog
import com.flownote.learning.ui.StateScoped
import com.flownote.learning.ui.flowColors

private data class FeatureItem(val key: String, val titleRes: Int, val descRes: Int)

private val FEATURE_ITEMS = listOf(
    FeatureItem("captureTranslate", R.string.llmsettings_auto_translate_after_capture, R.string.llmsettings_when_off_translation_notes_are_no_longer),
    FeatureItem("audioTranscribe", R.string.llmsettings_cloud_audio_transcription, R.string.llmsettings_when_off_only_on_device_offline_speech),
    FeatureItem("doubtDiscovery", R.string.llmsettings_doubt_discovery, R.string.llmsettings_when_off_on_device_rules_learning),
    FeatureItem("materialOrganize", R.string.llmsettings_material_organizing_summary, R.string.llmsettings_when_off_on_device_keyword_clustering),
    FeatureItem("goalPlan", R.string.llmsettings_goals_study_plans, R.string.llmsettings_when_off_the_local_scheduling_algorithm),
    FeatureItem("profileQA", R.string.llmsettings_profile_q_a_skill_orchestration, R.string.llmsettings_when_off_free_form_q_a_and_cloud_device),
    FeatureItem("noteOptimize", R.string.llmsettings_ai_note_optimization, R.string.llmsettings_when_off_cloud_ai_note_optimization)
)

/**
 * 设置屏无状态内容：只接收 [LlmSettingsUiState]、草稿态容器与 Action 回调。
 *
 * 不持有视图模型引用、不调存储 / 服务、不起业务协程；所有可变输入都来自参数。
 * 草稿态（输入框文本、展开项、弹窗开关）由 [LlmSettingsDraftState] 传入，这里只读值并回写。
 */
@Composable
fun LlmSettingsContent(
    state: LlmSettingsUiState,
    draft: LlmSettingsDraftState,
    onAction: (LlmSettingsAction) -> Unit
) {
    val c = flowColors()

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(t(R.string.llmsettings_online_llm), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 8.dp))

        LlmMasterSwitchRow(
            llmEnabled = state.llmEnabled,
            onToggle = { onAction(LlmSettingsAction.SetLlmEnabled(it, draft.form())) }
        )

        // 详细功能设置
        LlmFeatureDetailCard(
            llmEnabled = state.llmEnabled,
            featureValues = state.featureValues,
            detailOpen = draft.detailOpen,
            onToggleDetail = { draft.detailOpen = !draft.detailOpen },
            onRestoreAll = { onAction(LlmSettingsAction.RestoreAllFeatures(draft.form())) },
            onSetFeature = { key, value -> onAction(LlmSettingsAction.SetFeature(key, value, draft.form())) }
        )

        LlmConfigFields(
            draft = draft,
            apiKeySaved = state.apiKeySaved,
            secureAvailable = state.secureAvailable
        )

        LlmConfigActions(
            testing = state.testing,
            resultText = state.resultText,
            resultOk = state.resultOk,
            onSave = { onAction(LlmSettingsAction.SaveConfig(draft.form())) },
            onTest = { onAction(LlmSettingsAction.TestConnection(draft.form())) },
            onRequestClear = { draft.clearApiConfirm = true }
        )

        FlowDivider(Modifier.padding(vertical = 16.dp))

        WebSearchSection(
            searchEnabled = state.searchEnabled,
            searchCustomEnabled = state.searchCustomEnabled,
            defaultRssUrl = state.defaultRssUrl,
            searchKeySaved = state.searchKeySaved,
            draft = draft,
            onToggleEnabled = { onAction(LlmSettingsAction.SetSearchEnabled(it, draft.form())) },
            onToggleCustomEnabled = { onAction(LlmSettingsAction.SetSearchCustomEnabled(it, draft.form())) }
        )

        WebSearchActions(
            searchCustomEnabled = state.searchCustomEnabled,
            searchTesting = state.searchTesting,
            searchResultText = state.searchResultText,
            searchResultOk = state.searchResultOk,
            onSave = { onAction(LlmSettingsAction.SaveSearchConfig(draft.form())) },
            onTest = { onAction(LlmSettingsAction.TestSearchConnection(draft.form())) },
            onRequestClear = { draft.clearSearchConfirm = true }
        )
    }

    LlmSettingsDialogs(draft = draft, onAction = onAction)
}

/** 在线大模型总开关行。 */
@Composable
private fun LlmMasterSwitchRow(
    llmEnabled: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val c = flowColors()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(t(R.string.llmsettings_enable_cloud_llm), style = MaterialTheme.typography.bodyMedium, color = c.text)
            Text(t(R.string.llmsettings_when_off_no_cloud_requests_are_sent), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp))
        }
        FlowSwitch(llmEnabled, { onToggle(it) })
    }
}

/** 详细功能设置卡片：可展开的七个功能开关 + 全部恢复为开启。 */
@Composable
private fun LlmFeatureDetailCard(
    llmEnabled: Boolean,
    featureValues: Map<String, Boolean>,
    detailOpen: Boolean,
    onToggleDetail: () -> Unit,
    onRestoreAll: () -> Unit,
    onSetFeature: (String, Boolean) -> Unit
) {
    val c = flowColors()
    val enabledFeatureCount = FEATURE_ITEMS.count { featureValues[it.key] == true }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(c.card)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (detailOpen) t(R.string.apppanels_collapse) else t(R.string.apppanels_expand)
                ) { onToggleDetail() }
                .semantics { stateDescription = if (detailOpen) t(R.string.apppanels_expanded) else t(R.string.apppanels_collapsed) }
                .padding(horizontal = 16.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(t(R.string.llmsettings_detailed_feature_settings), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(
                    t(R.string.llmsettings_fine_grained_control_for_features_that, FEATURE_ITEMS.size.toString()),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                )
            }
            Text(
                if (llmEnabled) t(R.string.llmsettings_enabled) + enabledFeatureCount + "/" + FEATURE_ITEMS.size + t(R.string.llmsettings_items) else t(R.string.llmsettings_master_switch_is_off),
                style = MaterialTheme.typography.bodySmall, color = if (llmEnabled) c.primary else c.textHint, modifier = Modifier.padding(end = 8.dp)
            )
            val detailRotation by animateFloatAsState(
                targetValue = if (detailOpen) 180f else 0f,
                animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                label = "llmDetailArrow"
            )
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = c.textHint,
                modifier = Modifier.size(20.dp).rotate(detailRotation)
            )
        }
        AnimatedVisibility(
            visible = detailOpen,
            enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
            exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                FlowDivider(Modifier.padding(start = 16.dp))
                if (!llmEnabled) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(12.dp).clip(MaterialTheme.shapes.small).background(c.warningLight)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = c.warning,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(t(R.string.llmsettings_master_switch_is_off), style = MaterialTheme.typography.bodySmall, color = c.warning, modifier = Modifier.padding(start = 6.dp))
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.End) {
                    FlowButton(
                        t(R.string.llmsettings_restore_all_on),
                        { onRestoreAll() },
                        modifier = Modifier.padding(end = 16.dp), height = 32.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                        enabled = llmEnabled
                    )
                }
                for ((index, item) in FEATURE_ITEMS.withIndex()) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(t(item.titleRes), style = MaterialTheme.typography.bodyMedium, color = if (llmEnabled) c.text else c.textHint, modifier = Modifier.weight(1f))
                            FlowSwitch(
                                featureValues[item.key] == true,
                                { isOn ->
                                    if (isOn != (featureValues[item.key] == true)) onSetFeature(item.key, isOn)
                                },
                                enabled = llmEnabled
                            )
                        }
                        Text(t(item.descRes), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (index < FEATURE_ITEMS.size - 1) FlowDivider(Modifier.padding(start = 16.dp))
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

/** 服务地址 / API Key / 模型名输入区：全部绑定草稿态，并显示密钥与安全存储状态。 */
@Composable
private fun LlmConfigFields(
    draft: LlmSettingsDraftState,
    apiKeySaved: Boolean,
    secureAvailable: Boolean
) {
    val c = flowColors()
    Text(t(R.string.llmsettings_service_base_url), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
    StateScoped({ draft.baseUrl }) { value ->
        FlowTextField(value, { draft.baseUrl = it; draft.markDirty(FIELD_BASE_URL) }, placeholder = t(R.string.llmsettings_please_enter_the_service_url), minHeight = 40.dp, fontSize = 14)
    }
    Text(t(R.string.llmsettings_example_https_api_deepseek_com), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))

    Text("API Key", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
    StateScoped({ draft.apiKey }) { value ->
        FlowTextField(value, { draft.apiKey = it; draft.markDirty(FIELD_API_KEY) }, placeholder = t(R.string.llmsettings_please_enter_the_api_key), minHeight = 40.dp, fontSize = 14, password = true)
    }
    Text(t(R.string.llmsettings_example_sk), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
    Text(
        t(R.string.llmsettings_key_status) + (if (apiKeySaved) t(R.string.llmsettings_saved_securely_with_system_secure) else t(R.string.llmsettings_not_saved_yet)),
        style = MaterialTheme.typography.labelSmall,
        color = if (apiKeySaved) c.success else c.textHint,
        modifier = Modifier.padding(top = 2.dp)
    )
    if (!secureAvailable) {
        Text(
            t(R.string.llmsettings_system_secure_storage_is_unavailable),
            style = MaterialTheme.typography.labelSmall, color = c.warning,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
    Spacer(Modifier.height(12.dp))

    Text(t(R.string.llmsettings_model_name), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
    StateScoped({ draft.model }) { value ->
        FlowTextField(value, { draft.model = it; draft.markDirty(FIELD_MODEL) }, placeholder = t(R.string.llmsettings_please_enter_the_model_name), minHeight = 40.dp, fontSize = 14)
    }
    Text(t(R.string.llmsettings_example_deepseek_flash), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))

    Text(
        t(R.string.llmsettings_any_provider_compatible_with_the_openai),
        style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 16.dp)
    )
}

/** 在线大模型操作区：保存 / 测试连接、测试进度、结果文案、清除配置入口。 */
@Composable
private fun LlmConfigActions(
    testing: Boolean,
    resultText: String,
    resultOk: Boolean,
    onSave: () -> Unit,
    onTest: () -> Unit,
    onRequestClear: () -> Unit
) {
    val c = flowColors()
    Row(modifier = Modifier.fillMaxWidth()) {
        FlowButton(t(R.string.llmsettings_save_config), { onSave() }, modifier = Modifier.weight(1f), height = 38.dp)
        Spacer(Modifier.width(8.dp))
        FlowButton(
            if (testing) t(R.string.llmsettings_connecting_2) else t(R.string.llmsettings_test_connection), { onTest() },
            modifier = Modifier.weight(1f), height = 38.dp, bg = c.primaryLight, fg = c.onPrimaryLight, enabled = !testing
        )
    }
    AnimatedVisibility(
        visible = testing,
        enter = fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
        exit = fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
    ) {
        FlowWavyProgress(
            progress = null,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            color = c.primary,
            trackColor = c.card
        )
    }
    if (resultText.isNotEmpty()) {
        Text(
            resultText, style = MaterialTheme.typography.bodySmall, color = if (resultOk) c.success else c.danger,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
        )
    }
    FlowButton(
        t(R.string.llmsettings_clear_api_config), { onRequestClear() }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        height = 38.dp, bg = c.dangerLight, fg = c.onDangerLight
    )
}

/** 联网搜索设置区：总开关、默认检索地址、自定义端点与密钥输入。 */
@Composable
private fun WebSearchSection(
    searchEnabled: Boolean,
    searchCustomEnabled: Boolean,
    defaultRssUrl: String,
    searchKeySaved: Boolean,
    draft: LlmSettingsDraftState,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleCustomEnabled: (Boolean) -> Unit
) {
    val c = flowColors()
    Text(t(R.string.llmsettings_web_search), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 8.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(t(R.string.llmsettings_enable_web_search), style = MaterialTheme.typography.bodyMedium, color = c.text)
            Text(
                t(R.string.llmsettings_when_off_no_web_search_requests_are),
                style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
            )
        }
        FlowSwitch(searchEnabled, { onToggleEnabled(it) })
    }
    Text(t(R.string.llmsettings_default_bing_rss_url), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(c.inputBg)
            .border(1.dp, c.divider, MaterialTheme.shapes.small)
            .padding(horizontal = 12.dp, vertical = 11.dp)
    ) {
        Text(
            defaultRssUrl,
            style = MaterialTheme.typography.bodyMedium,
            color = c.textSecondary
        )
    }
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(t(R.string.llmsettings_use_custom_search_endpoint), style = MaterialTheme.typography.bodyMedium, color = c.text)
            Text(
                t(R.string.llmsettings_custom_endpoint_failures_do_not_fall),
                style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
            )
        }
        FlowSwitch(searchCustomEnabled, { onToggleCustomEnabled(it) })
    }
    if (searchCustomEnabled) {
        Text(t(R.string.llmsettings_custom_endpoint), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
        StateScoped({ draft.searchEndpoint }) { value ->
            FlowTextField(value, { draft.searchEndpoint = it; draft.markDirty(FIELD_SEARCH_ENDPOINT) }, placeholder = t(R.string.llmsettings_please_enter_the_search_endpoint), minHeight = 40.dp, fontSize = 14)
        }
        Text(t(R.string.llmsettings_example_https_your_search_endpoint), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))

        Text(t(R.string.llmsettings_api_key_optional), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
        StateScoped({ draft.searchKey }) { value ->
            FlowTextField(value, { draft.searchKey = it; draft.markDirty(FIELD_SEARCH_KEY) }, placeholder = t(R.string.llmsettings_please_enter_the_api_key), minHeight = 40.dp, fontSize = 14, password = true)
        }
        Text(t(R.string.llmsettings_example_bearer_key), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
        Text(
            t(R.string.llmsettings_key_status) + (if (searchKeySaved) t(R.string.llmsettings_saved_securely_with_system_secure) else t(R.string.llmsettings_not_saved_yet)),
            style = MaterialTheme.typography.labelSmall,
            color = if (searchKeySaved) c.success else c.textHint,
            modifier = Modifier.padding(top = 2.dp, bottom = 16.dp)
        )
    } else {
        Spacer(Modifier.height(8.dp))
    }
}

/** 联网搜索操作区：保存 / 测试连接、测试进度、结果文案、清除自定义配置入口。 */
@Composable
private fun WebSearchActions(
    searchCustomEnabled: Boolean,
    searchTesting: Boolean,
    searchResultText: String,
    searchResultOk: Boolean,
    onSave: () -> Unit,
    onTest: () -> Unit,
    onRequestClear: () -> Unit
) {
    val c = flowColors()
    Row(modifier = Modifier.fillMaxWidth()) {
        FlowButton(t(R.string.llmsettings_save_search_settings), { onSave() }, modifier = Modifier.weight(1f), height = 38.dp)
        Spacer(Modifier.width(8.dp))
        FlowButton(
            if (searchTesting) t(R.string.llmsettings_connecting_2) else t(R.string.llmsettings_test_connection), { onTest() },
            modifier = Modifier.weight(1f), height = 38.dp, bg = c.primaryLight, fg = c.onPrimaryLight, enabled = !searchTesting
        )
    }
    AnimatedVisibility(
        visible = searchTesting,
        enter = fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
        exit = fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
    ) {
        FlowWavyProgress(
            progress = null,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            color = c.primary,
            trackColor = c.card
        )
    }
    if (searchResultText.isNotEmpty()) {
        Text(
            searchResultText, style = MaterialTheme.typography.bodySmall, color = if (searchResultOk) c.success else c.danger,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
        )
    }
    if (searchCustomEnabled) {
        FlowButton(
            t(R.string.llmsettings_clear_custom_search_config), { onRequestClear() }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            height = 38.dp, bg = c.dangerLight, fg = c.onDangerLight
        )
    }
}

/** 三个弹窗：https 提示、清除在线大模型配置确认、清除自定义搜索配置确认。 */
@Composable
private fun LlmSettingsDialogs(
    draft: LlmSettingsDraftState,
    onAction: (LlmSettingsAction) -> Unit
) {
    if (draft.httpsDialog) {
        InfoDialog(
            title = t(R.string.llmsettings_insecure_service_url_protocol),
            message = t(R.string.cloudllm_for_your_data_security_please_configure),
            buttonText = t(R.string.llmsettings_got_it),
            onDismiss = { draft.httpsDialog = false }
        )
    }
    if (draft.clearApiConfirm) {
        FlowDialog(
            title = t(R.string.llmsettings_clear_api_config),
            message = t(R.string.llmsettings_this_will_clear_the_locally_saved),
            confirmText = t(R.string.handwriting_clear),
            onConfirm = { draft.clearApiConfirm = false; onAction(LlmSettingsAction.ClearConfig) },
            onDismiss = { draft.clearApiConfirm = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }
    if (draft.clearSearchConfirm) {
        FlowDialog(
            title = t(R.string.llmsettings_clear_custom_search_config),
            message = t(R.string.llmsettings_this_removes_the_custom_search_endpoint),
            confirmText = t(R.string.handwriting_clear),
            onConfirm = { draft.clearSearchConfirm = false; onAction(LlmSettingsAction.ClearSearchConfig) },
            onDismiss = { draft.clearSearchConfirm = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun LlmSettingsContentPreview() {
    MaterialTheme {
        LlmSettingsContent(
            state = LlmSettingsUiState(
                llmEnabled = true,
                featureValues = FEATURE_ITEMS.associate { it.key to true },
                searchEnabled = true,
                searchCustomEnabled = true,
                resultText = "连接成功（128 ms）：你好",
                resultOk = true,
                searchResultText = "连接失败：timeout",
                searchResultOk = false,
                apiKeySaved = true,
                searchKeySaved = false,
                secureAvailable = true,
                loaded = true,
                defaultRssUrl = "https://www.bing.com/search?q=%s&format=rss"
            ),
            draft = rememberLlmSettingsDraftState(),
            onAction = {}
        )
    }
}
