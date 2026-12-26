@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.flownote.learning.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.R
import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.LLMFeatureFlags
import com.flownote.learning.model.SECRET_ALIAS_LLM_KEY
import com.flownote.learning.model.SECRET_ALIAS_SEARCH_KEY
import com.flownote.learning.model.SecretStore
import com.flownote.learning.model.WebSearchService
import com.flownote.learning.model.t
import kotlinx.coroutines.launch

private data class FeatureItem(val key: String, val titleRes: Int, val descRes: Int)

private val FEATURE_ITEMS = listOf(
    FeatureItem("captureTranslate", R.string.llmsettings_auto_translate_after_capture, R.string.llmsettings_when_off_translation_notes_are_no_longer),
    FeatureItem("audioTranscribe", R.string.llmsettings_cloud_audio_transcription, R.string.llmsettings_when_off_only_on_device_offline_speech_r),
    FeatureItem("doubtDiscovery", R.string.llmsettings_doubt_discovery, R.string.llmsettings_when_off_on_device_rules_learning_statis),
    FeatureItem("materialOrganize", R.string.llmsettings_material_organizing_summary, R.string.llmsettings_when_off_on_device_keyword_clustering_ex),
    FeatureItem("goalPlan", R.string.llmsettings_goals_study_plans, R.string.llmsettings_when_off_the_local_scheduling_algorithm),
    FeatureItem("profileQA", R.string.llmsettings_profile_q_a_skill_orchestration, R.string.llmsettings_when_off_free_form_q_a_and_cloud_device),
    FeatureItem("noteOptimize", R.string.llmsettings_ai_note_optimization, R.string.llmsettings_when_off_cloud_ai_note_optimization_is_u)
)

@Composable
fun LlmSettingsPanel() {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val vm: FlowNoteViewModel = viewModel()
    val dataRev by vm.dataRev.collectAsState()

    var llmEnabled by remember { mutableStateOf(false) }
    var baseUrl by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf("") }
    var resultOk by remember { mutableStateOf(false) }
    var detailOpen by remember { mutableStateOf(false) }
    var features by remember { mutableStateOf(LLMFeatureFlags()) }
    var searchEnabled by remember { mutableStateOf(true) }
    var searchCustomEnabled by remember { mutableStateOf(false) }
    var searchEndpoint by remember { mutableStateOf("") }
    var searchKey by remember { mutableStateOf("") }
    var searchTesting by remember { mutableStateOf(false) }
    var searchResultText by remember { mutableStateOf("") }
    var searchResultOk by remember { mutableStateOf(false) }
    var apiKeySaved by remember { mutableStateOf(false) }
    var searchKeySaved by remember { mutableStateOf(false) }
    var secureAvailable by remember { mutableStateOf(false) }
    var httpsDialog by remember { mutableStateOf(false) }
    var clearApiConfirm by remember { mutableStateOf(false) }
    var clearSearchConfirm by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }

    val loadSeqRef = remember { intArrayOf(0) }
    var userChangedToggles by remember { mutableStateOf(false) }
    val dirtyFields = remember { mutableSetOf<String>() }

    fun markDirty(field: String) {
        dirtyFields.add(field)
    }

    suspend fun loadConfig() {
        val seq = ++loadSeqRef[0]
        val config = LLMConfigService.load()
        if (seq != loadSeqRef[0]) return
        val endpoint = WebSearchService.endpoint()
        if (seq != loadSeqRef[0]) return
        val key = WebSearchService.apiKey()
        if (seq != loadSeqRef[0]) return
        val webEnabled = WebSearchService.enabled()
        if (seq != loadSeqRef[0]) return
        val webCustom = WebSearchService.customEnabled()
        if (seq != loadSeqRef[0]) return
        val llmKeySaved = SecretStore.has(SECRET_ALIAS_LLM_KEY)
        if (seq != loadSeqRef[0]) return
        val webKeySaved = SecretStore.has(SECRET_ALIAS_SEARCH_KEY)
        if (seq != loadSeqRef[0]) return
        if (!dirtyFields.contains("baseUrl")) baseUrl = config.baseUrl
        if (!dirtyFields.contains("apiKey")) apiKey = config.apiKey
        if (!dirtyFields.contains("model")) model = config.model
        if (!dirtyFields.contains("searchEndpoint")) searchEndpoint = endpoint
        if (!dirtyFields.contains("searchKey")) searchKey = key
        if (!userChangedToggles) {
            llmEnabled = config.enabled
            features = config.features.copyFlags()
            searchEnabled = webEnabled
            searchCustomEnabled = webCustom
        }
        apiKeySaved = llmKeySaved
        searchKeySaved = webKeySaved
        secureAvailable = SecretStore.isSecureStorageAvailable()
        loaded = true
    }

    LaunchedEffect(dataRev) {
        userChangedToggles = false
        dirtyFields.clear()
        resultText = ""
        resultOk = false
        searchResultText = ""
        searchResultOk = false
        testing = false
        searchTesting = false
        loadConfig()
    }

    fun current(): LLMConfig {
        val base = LLMConfigService.defaultConfig()
        return LLMConfig(
            enabled = llmEnabled, baseUrl = baseUrl.trim(), apiKey = apiKey.trim(), model = model.trim(),
            temperature = base.temperature, maxTokens = base.maxTokens, features = features.copyFlags()
        )
    }

    suspend fun autoSave(): Boolean {
        if (!loaded) return false
        val url = baseUrl.trim()
        if (url.isNotEmpty() && !LLMConfigService.isHttpsBaseUrl(url)) {
            toast(t(R.string.cloudllm_for_your_data_security_please_configure))
            return false
        }
        val saved = LLMConfigService.save(current())
        if (!saved) {
            toast(t(R.string.apppanels_failed_to_save_settings_please_try_again))
            return false
        }
        return true
    }

    fun setFeature(key: String, value: Boolean) {
        val next = features.copyFlags()
        when (key) {
            "captureTranslate" -> next.captureTranslate = value
            "audioTranscribe" -> next.audioTranscribe = value
            "doubtDiscovery" -> next.doubtDiscovery = value
            "materialOrganize" -> next.materialOrganize = value
            "goalPlan" -> next.goalPlan = value
            "profileQA" -> next.profileQA = value
            "noteOptimize" -> next.noteOptimize = value
            else -> return
        }
        features = next
        userChangedToggles = true
        vm.viewModelScope.launch { autoSave() }
    }

    fun enabledFeatureCount(): Int = FEATURE_ITEMS.count { LLMConfigService.featureValue(features, it.key) }

    fun saveConfig() {
        vm.viewModelScope.launch {
            val url = baseUrl.trim()
            if (url.isNotEmpty() && !LLMConfigService.isHttpsBaseUrl(url)) {
                resultOk = false
                resultText = t(R.string.cloudllm_for_your_data_security_please_configure)
                httpsDialog = true
                return@launch
            }
            val saved = LLMConfigService.save(current())
            if (!saved) {
                resultOk = false
                resultText = t(R.string.llmsettings_failed_to_save_key_please_retry)
                toast(t(R.string.llmsettings_failed_to_save_key_please_retry))
                return@launch
            }
            apiKeySaved = SecretStore.has(SECRET_ALIAS_LLM_KEY)
            toast(t(R.string.llmsettings_config_saved_locally))
        }
    }

    fun testConnection() {
        if (testing) return
        vm.viewModelScope.launch {
            val config = current()
            if (config.baseUrl.isNotEmpty() && !LLMConfigService.isHttpsBaseUrl(config.baseUrl)) {
                resultOk = false
                resultText = t(R.string.cloudllm_for_your_data_security_please_configure)
                httpsDialog = true
                return@launch
            }
            if (!LLMConfigService.ready(config)) {
                resultOk = false
                resultText = t(R.string.llmsettings_please_enable_it_and_fill_in_the_service)
                return@launch
            }
            testing = true
            resultText = t(R.string.llmsettings_connecting)
            try {
                val result = CloudLLMService.testConnection(config)
                resultOk = result.ok
                if (result.ok) {
                    resultText = t(R.string.llmsettings_connection_successful) + result.latencyMs.toString() + " ms）：" + result.content.take(40)
                    LLMConfigService.save(current())
                    apiKeySaved = SecretStore.has(SECRET_ALIAS_LLM_KEY)
                } else {
                    resultOk = false
                    resultText = t(R.string.websearch_connection_failed) + result.error
                }
            } catch (e: Exception) {
                resultOk = false
                resultText = t(R.string.llmsettings_connection_test_failed_please_try_again)
            } finally {
                testing = false
            }
        }
    }

    fun doClearConfig() {
        vm.viewModelScope.launch {
            try {
                val cleared = LLMConfigService.clear()
                if (!cleared) {
                    toast(t(R.string.llmsettings_failed_to_clear_config_please_try_again))
                    return@launch
                }
                val base = LLMConfigService.defaultConfig()
                llmEnabled = false
                baseUrl = base.baseUrl
                apiKey = ""
                model = base.model
                features = base.features
                userChangedToggles = false
                resultOk = false
                resultText = t(R.string.llmsettings_local_api_config_cleared)
                apiKeySaved = false
                toast(t(R.string.llmsettings_api_config_cleared))
            } catch (e: Exception) {
                toast(t(R.string.llmsettings_failed_to_clear_config_please_try_again))
            }
        }
    }

    suspend fun persistSearchSettings(showHttpsDialog: Boolean): Boolean {
        val ep = searchEndpoint.trim()
        if (searchCustomEnabled && ep.isNotEmpty() && !WebSearchService.isHttpsEndpoint(ep)) {
            searchResultOk = false
            searchResultText = t(R.string.cloudllm_for_your_data_security_please_configure)
            if (showHttpsDialog) httpsDialog = true else toast(t(R.string.cloudllm_for_your_data_security_please_configure))
            return false
        }
        val ok = WebSearchService.saveSettings(
            searchEnabled, searchCustomEnabled,
            ep, searchKey
        )
        if (!ok) {
            searchResultOk = false
            searchResultText = t(R.string.llmsettings_failed_to_save_search_config_please_retr)
            toast(t(R.string.llmsettings_failed_to_save_search_config_please_retr))
            return false
        }
        searchEndpoint = ep
        searchKey = searchKey.trim()
        searchKeySaved = SecretStore.has(SECRET_ALIAS_SEARCH_KEY)
        return true
    }

    fun saveSearchConfig() {
        vm.viewModelScope.launch {
            if (persistSearchSettings(true)) {
                toast(t(R.string.llmsettings_web_search_settings_saved))
            }
        }
    }

    fun setSearchEnabled(next: Boolean) {
        val prev = searchEnabled
        searchEnabled = next
        vm.viewModelScope.launch {
            if (!persistSearchSettings(false)) {
                searchEnabled = prev
            }
        }
    }

    fun setSearchCustomEnabled(next: Boolean) {
        val prev = searchCustomEnabled
        searchCustomEnabled = next
        vm.viewModelScope.launch {
            if (!persistSearchSettings(false)) {
                searchCustomEnabled = prev
            }
        }
    }

    fun doClearSearchConfig() {
        vm.viewModelScope.launch {
            try {
                val cleared = WebSearchService.clear()
                if (!cleared) {
                    toast(t(R.string.llmsettings_failed_to_clear_search_config_please_try))
                    return@launch
                }
                searchCustomEnabled = false
                searchEndpoint = ""
                searchKey = ""
                searchKeySaved = false
                searchResultOk = false
                searchResultText = t(R.string.llmsettings_custom_search_configuration_cleared)
                toast(t(R.string.llmsettings_custom_search_configuration_cleared))
            } catch (e: Exception) {
                toast(t(R.string.llmsettings_failed_to_clear_search_config_please_try))
            }
        }
    }

    fun testSearchConnection() {
        if (searchTesting) return
        vm.viewModelScope.launch {
            val ep = searchEndpoint.trim()
            if (searchCustomEnabled && ep.isNotEmpty() && !WebSearchService.isHttpsEndpoint(ep)) {
                searchResultOk = false
                searchResultText = t(R.string.cloudllm_for_your_data_security_please_configure)
                httpsDialog = true
                return@launch
            }
            searchTesting = true
            searchResultText = t(R.string.llmsettings_connecting)
            try {
                val result = WebSearchService.testConnection(searchCustomEnabled, ep, searchKey)
                searchResultOk = result.ok
                searchResultText = result.message
            } catch (e: Exception) {
                searchResultOk = false
                searchResultText = t(R.string.llmsettings_connection_test_failed_please_try_again)
            } finally {
                searchTesting = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(t(R.string.llmsettings_online_llm), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(t(R.string.llmsettings_enable_cloud_llm), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(t(R.string.llmsettings_when_off_no_cloud_requests_are_sent), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp))
            }
            FlowSwitch(llmEnabled, {
                llmEnabled = it
                userChangedToggles = true
                vm.viewModelScope.launch { autoSave() }
            })
        }

        // 详细功能设置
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
                    ) { detailOpen = !detailOpen }
                    .semantics { stateDescription = if (detailOpen) t(R.string.apppanels_expanded) else t(R.string.apppanels_collapsed) }
                    .padding(horizontal = 16.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(t(R.string.llmsettings_detailed_feature_settings), style = MaterialTheme.typography.bodyMedium, color = c.text)
                    Text(
                        t(R.string.llmsettings_fine_grained_control_for_0_features_that, FEATURE_ITEMS.size.toString()),
                        style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Text(
                    if (llmEnabled) t(R.string.llmsettings_enabled) + enabledFeatureCount() + "/" + FEATURE_ITEMS.size + t(R.string.llmsettings_items) else t(R.string.llmsettings_master_switch_is_off),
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
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                    FlowButton(
                        t(R.string.llmsettings_restore_all_on),
                        {
                            features = LLMConfigService.defaultFeatures()
                            userChangedToggles = true
                            vm.viewModelScope.launch {
                                if (autoSave()) toast(t(R.string.llmsettings_all_features_restored_to_on))
                            }
                        },
                        modifier = Modifier.padding(end = 16.dp), height = 32.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                        enabled = llmEnabled
                    )
                }
                for ((index, item) in FEATURE_ITEMS.withIndex()) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(t(item.titleRes), style = MaterialTheme.typography.bodyMedium, color = if (llmEnabled) c.text else c.textHint, modifier = Modifier.weight(1f))
                            FlowSwitch(
                                LLMConfigService.featureValue(features, item.key),
                                { isOn ->
                                    if (isOn != LLMConfigService.featureValue(features, item.key)) setFeature(item.key, isOn)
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

        Text(t(R.string.llmsettings_service_base_url), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
        StateScoped({ baseUrl }) { value ->
            FlowTextField(value, { baseUrl = it; markDirty("baseUrl") }, placeholder = t(R.string.llmsettings_please_enter_the_service_url), minHeight = 40.dp, fontSize = 14)
        }
        Text(t(R.string.llmsettings_example_https_api_deepseek_com), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))

        Text("API Key", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
        StateScoped({ apiKey }) { value ->
            FlowTextField(value, { apiKey = it; markDirty("apiKey") }, placeholder = t(R.string.llmsettings_please_enter_the_api_key), minHeight = 40.dp, fontSize = 14, password = true)
        }
        Text(t(R.string.llmsettings_example_sk), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
        Text(
            t(R.string.llmsettings_key_status) + (if (apiKeySaved) t(R.string.llmsettings_saved_securely_with_system_secure_storag) else t(R.string.llmsettings_not_saved_yet)),
            style = MaterialTheme.typography.labelSmall,
            color = if (apiKeySaved) c.success else c.textHint,
            modifier = Modifier.padding(top = 2.dp)
        )
        if (!secureAvailable) {
            Text(
                t(R.string.llmsettings_system_secure_storage_is_unavailable_on),
                style = MaterialTheme.typography.labelSmall, color = c.warning,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Spacer(Modifier.height(12.dp))

        Text(t(R.string.llmsettings_model_name), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
        StateScoped({ model }) { value ->
            FlowTextField(value, { model = it; markDirty("model") }, placeholder = t(R.string.llmsettings_please_enter_the_model_name), minHeight = 40.dp, fontSize = 14)
        }
        Text(t(R.string.llmsettings_example_deepseek_flash), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))

        Text(
            t(R.string.llmsettings_any_provider_compatible_with_the_openai),
            style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 16.dp)
        )

        Row(modifier = Modifier.fillMaxWidth()) {
            FlowButton(t(R.string.llmsettings_save_config), { saveConfig() }, modifier = Modifier.weight(1f), height = 38.dp)
            Spacer(Modifier.width(8.dp))
            FlowButton(
                if (testing) t(R.string.llmsettings_connecting_2) else t(R.string.llmsettings_test_connection), { testConnection() },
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
            t(R.string.llmsettings_clear_api_config), { clearApiConfirm = true }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            height = 38.dp, bg = c.dangerLight, fg = c.onDangerLight
        )

        FlowDivider(Modifier.padding(vertical = 16.dp))

        Text(t(R.string.llmsettings_web_search), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(t(R.string.llmsettings_enable_web_search), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(
                    t(R.string.llmsettings_when_off_no_web_search_requests_are_sent),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                )
            }
            FlowSwitch(searchEnabled, { setSearchEnabled(it) })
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
                WebSearchService.DEFAULT_RSS_URL,
                style = MaterialTheme.typography.bodyMedium,
                color = c.textSecondary
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(t(R.string.llmsettings_use_custom_search_endpoint), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(
                    t(R.string.llmsettings_custom_endpoint_failures_do_not_fall_bac),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                )
            }
            FlowSwitch(searchCustomEnabled, { setSearchCustomEnabled(it) })
        }
        if (searchCustomEnabled) {
            Text(t(R.string.llmsettings_custom_endpoint), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
            StateScoped({ searchEndpoint }) { value ->
                FlowTextField(value, { searchEndpoint = it; markDirty("searchEndpoint") }, placeholder = t(R.string.llmsettings_please_enter_the_search_endpoint), minHeight = 40.dp, fontSize = 14)
            }
            Text(t(R.string.llmsettings_example_https_your_search_endpoint_searc), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))

            Text(t(R.string.llmsettings_api_key_optional), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
            StateScoped({ searchKey }) { value ->
                FlowTextField(value, { searchKey = it; markDirty("searchKey") }, placeholder = t(R.string.llmsettings_please_enter_the_api_key), minHeight = 40.dp, fontSize = 14, password = true)
            }
            Text(t(R.string.llmsettings_example_bearer_key), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
            Text(
                t(R.string.llmsettings_key_status) + (if (searchKeySaved) t(R.string.llmsettings_saved_securely_with_system_secure_storag) else t(R.string.llmsettings_not_saved_yet)),
                style = MaterialTheme.typography.labelSmall,
                color = if (searchKeySaved) c.success else c.textHint,
                modifier = Modifier.padding(top = 2.dp, bottom = 16.dp)
            )
        } else {
            Spacer(Modifier.height(8.dp))
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            FlowButton(t(R.string.llmsettings_save_search_settings), { saveSearchConfig() }, modifier = Modifier.weight(1f), height = 38.dp)
            Spacer(Modifier.width(8.dp))
            FlowButton(
                if (searchTesting) t(R.string.llmsettings_connecting_2) else t(R.string.llmsettings_test_connection), { testSearchConnection() },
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
                t(R.string.llmsettings_clear_custom_search_config), { clearSearchConfirm = true }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                height = 38.dp, bg = c.dangerLight, fg = c.onDangerLight
            )
        }
    }

    if (httpsDialog) {
        InfoDialog(
            title = t(R.string.llmsettings_insecure_service_url_protocol),
            message = t(R.string.cloudllm_for_your_data_security_please_configure),
            buttonText = t(R.string.llmsettings_got_it),
            onDismiss = { httpsDialog = false }
        )
    }
    if (clearApiConfirm) {
        FlowDialog(
            title = t(R.string.llmsettings_clear_api_config),
            message = t(R.string.llmsettings_this_will_clear_the_locally_saved_servic),
            confirmText = t(R.string.handwriting_clear),
            onConfirm = { clearApiConfirm = false; doClearConfig() },
            onDismiss = { clearApiConfirm = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }
    if (clearSearchConfirm) {
        FlowDialog(
            title = t(R.string.llmsettings_clear_custom_search_config),
            message = t(R.string.llmsettings_this_removes_the_custom_search_endpoint),
            confirmText = t(R.string.handwriting_clear),
            onConfirm = { clearSearchConfirm = false; doClearSearchConfig() },
            onDismiss = { clearSearchConfirm = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }
}
