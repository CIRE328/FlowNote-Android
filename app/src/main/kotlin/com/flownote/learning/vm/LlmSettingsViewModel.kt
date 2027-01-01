package com.flownote.learning.vm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLMFeatureFlags
import com.flownote.learning.model.LLM_FEATURE_AUDIO_TRANSCRIBE
import com.flownote.learning.model.LLM_FEATURE_CAPTURE_TRANSLATE
import com.flownote.learning.model.LLM_FEATURE_DOUBT_DISCOVERY
import com.flownote.learning.model.LLM_FEATURE_GOAL_PLAN
import com.flownote.learning.model.LLM_FEATURE_MATERIAL_ORGANIZE
import com.flownote.learning.model.LLM_FEATURE_NOTE_OPTIMIZE
import com.flownote.learning.model.LLM_FEATURE_PROFILE_QA
import com.flownote.learning.model.t
import com.flownote.learning.ui.llmsettings.LlmSettingsAction
import com.flownote.learning.ui.llmsettings.LlmSettingsEvent
import com.flownote.learning.ui.llmsettings.LlmSettingsForm
import com.flownote.learning.ui.llmsettings.LlmSettingsUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 在线大模型 / 联网搜索设置屏 ViewModel：密钥与模型配置表单、连通性测试。
 *
 * 阶段 3 拆分自原 `FlowNoteViewModel` 的对应分段；全局状态通过 `app`（AppContainer.appState 单例）共享。
 */
class LlmSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = AppContainer.appState

    private val settingsUseCases = AppContainer.settingsUseCases

    // ───────────── 在线大模型 / 联网搜索设置屏（阶段 2 · 第二屏） ─────────────
    // 界面只发 LlmSettingsAction、只读 llmSettingsUiState；业务协程与用例调用全部在这里启动。
    // 草稿态（输入框文本、弹窗开关、展开项）留在 Composable，界面随 Action 带上表单快照。

    private val _llmSettingsUiState = MutableStateFlow(
        LlmSettingsUiState(defaultRssUrl = settingsUseCases.DEFAULT_RSS_URL)
    )

    /** 设置屏业务态快照：界面只订阅这一个流。 */
    val llmSettingsUiState: StateFlow<LlmSettingsUiState> = _llmSettingsUiState.asStateFlow()

    private val llmSettingsEventChannel = Channel<LlmSettingsEvent>(Channel.BUFFERED)

    /** 设置屏一次性事件（toast / 弹窗 / 草稿回写），由界面单次消费。 */
    val llmSettingsEvents: Flow<LlmSettingsEvent> = llmSettingsEventChannel.receiveAsFlow()

    /** 加载序号：数据版本变化触发新一轮加载时递增，用于丢弃过期结果（对应原实现 loadSeqRef）。 */
    private var llmSettingsSeq = 0

    /** 进入 / 离开界面各递增一次；离开后完成的异步结果不再写状态、不再回写草稿。 */
    private var llmSettingsEpoch = 0

    private var llmSettingsObserveJob: Job? = null

    /** 当前界面实例编号：新旧实例并存时，过期实例的 Leave 不会停掉新实例刚建立的订阅。 */
    private var llmSettingsInstanceId = 0L

    /** 用户是否动过开关：动过之后，重新加载不再覆盖开关值（对应原实现 userChangedToggles）。 */
    private var llmSettingsUserChangedToggles = false

    /** 功能开关键：用于把 [LLMFeatureFlags] 展开成界面可直接读取的键值表。 */
    private val llmSettingsFeatureKeys = listOf(
        LLM_FEATURE_CAPTURE_TRANSLATE,
        LLM_FEATURE_AUDIO_TRANSCRIBE,
        LLM_FEATURE_DOUBT_DISCOVERY,
        LLM_FEATURE_MATERIAL_ORGANIZE,
        LLM_FEATURE_GOAL_PLAN,
        LLM_FEATURE_PROFILE_QA,
        LLM_FEATURE_NOTE_OPTIMIZE
    )

    /** 设置屏统一入口：把用户意图翻译成用例调用。 */
    fun onAction(action: LlmSettingsAction) {
        when (action) {
            is LlmSettingsAction.Enter -> llmSettingsEnter(action.instanceId)
            is LlmSettingsAction.Leave -> llmSettingsLeave(action.instanceId)
            is LlmSettingsAction.SetLlmEnabled -> llmSettingsSetEnabled(action)
            is LlmSettingsAction.SetFeature -> llmSettingsSetFeature(action)
            is LlmSettingsAction.RestoreAllFeatures -> llmSettingsRestoreAllFeatures(action.form)
            is LlmSettingsAction.SaveConfig -> llmSettingsSaveConfig(action.form)
            is LlmSettingsAction.TestConnection -> llmSettingsTestConnection(action.form)
            LlmSettingsAction.ClearConfig -> llmSettingsClearConfig()
            is LlmSettingsAction.SaveSearchConfig -> llmSettingsSaveSearchConfig(action.form)
            is LlmSettingsAction.SetSearchEnabled -> llmSettingsSetSearchEnabled(action)
            is LlmSettingsAction.SetSearchCustomEnabled -> llmSettingsSetSearchCustomEnabled(action)
            is LlmSettingsAction.TestSearchConnection -> llmSettingsTestSearchConnection(action.form)
            LlmSettingsAction.ClearSearchConfig -> llmSettingsClearSearchConfig()
        }
    }

    /** 进入界面：回到一个全新状态，并在数据版本变化时重新加载配置。 */
    private fun llmSettingsEnter(instanceId: Long) {
        // 先取消旧订阅再重建（不用「已有订阅则 return」去重），避免动画窗口内旧实例的订阅残留。
        llmSettingsObserveJob?.cancel()
        llmSettingsObserveJob = null
        llmSettingsInstanceId = instanceId
        llmSettingsEpoch++
        llmSettingsSeq++
        llmSettingsUserChangedToggles = false
        _llmSettingsUiState.value = LlmSettingsUiState(defaultRssUrl = settingsUseCases.DEFAULT_RSS_URL)
        llmSettingsObserveJob = viewModelScope.launch {
            app.dataRev.collect { llmSettingsReload() }
        }
    }

    /** 离开界面：只有当前实例的离开才会停止订阅；之后完成的异步结果不再写状态、不再回写草稿（对应原实现协程随组合取消）。 */
    private fun llmSettingsLeave(instanceId: Long) {
        if (instanceId != llmSettingsInstanceId) return
        llmSettingsInstanceId = 0L
        llmSettingsEpoch++
        llmSettingsSeq++
        llmSettingsObserveJob?.cancel()
        llmSettingsObserveJob = null
    }

    /** 数据版本变化：与原实现一致，先清空结果态与「用户动过开关」标记，再重新加载。 */
    private suspend fun llmSettingsReload() {
        val epoch = llmSettingsEpoch
        _llmSettingsUiState.update {
            it.copy(
                resultText = "",
                resultOk = false,
                searchResultText = "",
                searchResultOk = false,
                testing = false,
                searchTesting = false
            )
        }
        llmSettingsUserChangedToggles = false
        llmSettingsSendIfActive(epoch, LlmSettingsEvent.LoadStarted)
        llmSettingsLoad()
    }

    /** 加载配置：调用顺序与原实现一致，每一步后都用序号丢弃过期结果。 */
    private suspend fun llmSettingsLoad() {
        val seq = ++llmSettingsSeq
        val epoch = llmSettingsEpoch
        val config = settingsUseCases.loadLlmConfig()
        if (seq != llmSettingsSeq) return
        val endpoint = settingsUseCases.webSearchEndpoint()
        if (seq != llmSettingsSeq) return
        val key = settingsUseCases.webSearchApiKey()
        if (seq != llmSettingsSeq) return
        val webEnabled = settingsUseCases.webSearchEnabled()
        if (seq != llmSettingsSeq) return
        val webCustom = settingsUseCases.webSearchCustomEnabled()
        if (seq != llmSettingsSeq) return
        val llmKeySaved = settingsUseCases.hasLlmApiKey()
        if (seq != llmSettingsSeq) return
        val webKeySaved = settingsUseCases.hasSearchApiKey()
        if (seq != llmSettingsSeq) return
        val secure = settingsUseCases.isSecureStorageAvailable()
        if (epoch != llmSettingsEpoch) return
        _llmSettingsUiState.update { state ->
            val next = if (llmSettingsUserChangedToggles) state else state.copy(
                llmEnabled = config.enabled,
                features = config.features,
                searchEnabled = webEnabled,
                searchCustomEnabled = webCustom
            )
            next.copy(
                featureValues = llmSettingsFeatureValues(next.features),
                apiKeySaved = llmKeySaved,
                searchKeySaved = webKeySaved,
                secureAvailable = secure,
                loaded = true
            )
        }
        llmSettingsSendIfActive(
            epoch,
            LlmSettingsEvent.ConfigLoaded(
                baseUrl = config.baseUrl,
                apiKey = config.apiKey,
                model = config.model,
                searchEndpoint = endpoint,
                searchKey = key
            )
        )
    }

    private fun llmSettingsFeatureValues(features: LLMFeatureFlags): Map<String, Boolean> =
        llmSettingsFeatureKeys.associateWith { key -> settingsUseCases.featureValue(features, key) }

    private fun llmSettingsToast(message: String) {
        llmSettingsEventChannel.trySend(LlmSettingsEvent.Toast(message))
    }

    /** 草稿回写与弹窗事件：只在界面仍处于本次进入期内投递，离开后的结果直接丢弃。 */
    private fun llmSettingsSendIfActive(epoch: Int, event: LlmSettingsEvent) {
        if (epoch == llmSettingsEpoch) llmSettingsEventChannel.trySend(event)
    }

    /** 用当前业务态 + 表单快照拼出待保存配置（temperature / maxTokens 沿用默认值）。 */
    private fun llmSettingsCurrentConfig(form: LlmSettingsForm): LLMConfig {
        val state = _llmSettingsUiState.value
        val base = settingsUseCases.defaultLlmConfig()
        return LLMConfig(
            enabled = state.llmEnabled,
            baseUrl = form.baseUrl.trim(),
            apiKey = form.apiKey.trim(),
            model = form.model.trim(),
            temperature = base.temperature,
            maxTokens = base.maxTokens,
            features = state.features
        )
    }

    /** 开关类操作后的自动保存：加载完成前不写、地址不合法或落盘失败时只提示。 */
    private suspend fun llmSettingsAutoSave(form: LlmSettingsForm): Boolean {
        if (!_llmSettingsUiState.value.loaded) return false
        val url = form.baseUrl.trim()
        if (url.isNotEmpty() && !settingsUseCases.isHttpsBaseUrl(url)) {
            llmSettingsToast(t(R.string.cloudllm_for_your_data_security_please_configure))
            return false
        }
        val saved = settingsUseCases.saveLlmConfig(llmSettingsCurrentConfig(form))
        if (!saved) {
            llmSettingsToast(t(R.string.apppanels_failed_to_save_settings_please_try))
            return false
        }
        return true
    }

    private fun llmSettingsSetEnabled(action: LlmSettingsAction.SetLlmEnabled) {
        _llmSettingsUiState.update { it.copy(llmEnabled = action.enabled) }
        llmSettingsUserChangedToggles = true
        viewModelScope.launch { llmSettingsAutoSave(action.form) }
    }

    private fun llmSettingsSetFeature(action: LlmSettingsAction.SetFeature) {
        val current = _llmSettingsUiState.value.features
        val next = current.withFeature(action.key, action.value)
        if (next == current) return
        _llmSettingsUiState.update { it.copy(features = next, featureValues = llmSettingsFeatureValues(next)) }
        llmSettingsUserChangedToggles = true
        viewModelScope.launch { llmSettingsAutoSave(action.form) }
    }

    private fun llmSettingsRestoreAllFeatures(form: LlmSettingsForm) {
        val next = settingsUseCases.defaultLlmFeatures()
        _llmSettingsUiState.update { it.copy(features = next, featureValues = llmSettingsFeatureValues(next)) }
        llmSettingsUserChangedToggles = true
        viewModelScope.launch {
            if (llmSettingsAutoSave(form)) llmSettingsToast(t(R.string.llmsettings_all_features_restored_to_on))
        }
    }

    private fun llmSettingsSaveConfig(form: LlmSettingsForm) {
        val epoch = llmSettingsEpoch
        viewModelScope.launch {
            val url = form.baseUrl.trim()
            if (url.isNotEmpty() && !settingsUseCases.isHttpsBaseUrl(url)) {
                if (epoch != llmSettingsEpoch) return@launch
                _llmSettingsUiState.update {
                    it.copy(resultOk = false, resultText = t(R.string.cloudllm_for_your_data_security_please_configure))
                }
                llmSettingsSendIfActive(epoch, LlmSettingsEvent.ShowHttpsDialog)
                return@launch
            }
            val saved = settingsUseCases.saveLlmConfig(llmSettingsCurrentConfig(form))
            if (!saved) {
                if (epoch != llmSettingsEpoch) return@launch
                val message = t(R.string.llmsettings_failed_to_save_key_please_retry)
                _llmSettingsUiState.update { it.copy(resultOk = false, resultText = message) }
                llmSettingsToast(message)
                return@launch
            }
            val keySaved = settingsUseCases.hasLlmApiKey()
            if (epoch != llmSettingsEpoch) return@launch
            _llmSettingsUiState.update { it.copy(apiKeySaved = keySaved) }
            llmSettingsToast(t(R.string.llmsettings_config_saved_locally))
        }
    }

    private fun llmSettingsTestConnection(form: LlmSettingsForm) {
        if (_llmSettingsUiState.value.testing) return
        val epoch = llmSettingsEpoch
        viewModelScope.launch {
            val config = llmSettingsCurrentConfig(form)
            if (config.baseUrl.isNotEmpty() && !settingsUseCases.isHttpsBaseUrl(config.baseUrl)) {
                if (epoch != llmSettingsEpoch) return@launch
                _llmSettingsUiState.update {
                    it.copy(resultOk = false, resultText = t(R.string.cloudllm_for_your_data_security_please_configure))
                }
                llmSettingsSendIfActive(epoch, LlmSettingsEvent.ShowHttpsDialog)
                return@launch
            }
            if (!settingsUseCases.isLlmConfigReady(config)) {
                if (epoch != llmSettingsEpoch) return@launch
                _llmSettingsUiState.update {
                    it.copy(resultOk = false, resultText = t(R.string.llmsettings_please_enable_it_and_fill_in_the_service))
                }
                return@launch
            }
            if (epoch != llmSettingsEpoch) return@launch
            _llmSettingsUiState.update { it.copy(testing = true, resultText = t(R.string.llmsettings_connecting)) }
            try {
                val result = settingsUseCases.testLlmConnection(config)
                if (epoch != llmSettingsEpoch) return@launch
                if (result.ok) {
                    val text = t(R.string.llmsettings_connection_successful) + result.latencyMs.toString() +
                        " ms）：" + result.content.take(40)
                    settingsUseCases.saveLlmConfig(llmSettingsCurrentConfig(form))
                    val keySaved = settingsUseCases.hasLlmApiKey()
                    if (epoch != llmSettingsEpoch) return@launch
                    _llmSettingsUiState.update { it.copy(resultOk = true, resultText = text, apiKeySaved = keySaved) }
                } else {
                    _llmSettingsUiState.update {
                        it.copy(resultOk = false, resultText = t(R.string.websearch_connection_failed) + result.error)
                    }
                }
            } catch (e: Exception) {
                if (epoch != llmSettingsEpoch) return@launch
                _llmSettingsUiState.update {
                    it.copy(resultOk = false, resultText = t(R.string.llmsettings_connection_test_failed_please_try_again))
                }
            } finally {
                if (epoch == llmSettingsEpoch) _llmSettingsUiState.update { it.copy(testing = false) }
            }
        }
    }

    private fun llmSettingsClearConfig() {
        val epoch = llmSettingsEpoch
        viewModelScope.launch {
            try {
                val cleared = settingsUseCases.clearLlmConfig()
                if (!cleared) {
                    llmSettingsToast(t(R.string.llmsettings_failed_to_clear_config_please_try_again))
                    return@launch
                }
                val base = settingsUseCases.defaultLlmConfig()
                if (epoch != llmSettingsEpoch) return@launch
                _llmSettingsUiState.update {
                    it.copy(
                        llmEnabled = false,
                        features = base.features,
                        featureValues = llmSettingsFeatureValues(base.features),
                        resultOk = false,
                        resultText = t(R.string.llmsettings_local_api_config_cleared),
                        apiKeySaved = false
                    )
                }
                llmSettingsUserChangedToggles = false
                llmSettingsSendIfActive(
                    epoch,
                    LlmSettingsEvent.LlmDraftReplaced(baseUrl = base.baseUrl, apiKey = "", model = base.model)
                )
                llmSettingsToast(t(R.string.llmsettings_api_config_cleared))
            } catch (e: Exception) {
                llmSettingsToast(t(R.string.llmsettings_failed_to_clear_config_please_try_again))
            }
        }
    }

    /**
     * 保存联网搜索设置。
     *
     * @param showHttpsDialog 地址不合法时是弹窗提示（手动保存）还是 toast（开关自动保存）
     */
    private suspend fun llmSettingsPersistSearch(
        form: LlmSettingsForm,
        showHttpsDialog: Boolean,
        epoch: Int
    ): Boolean {
        val state = _llmSettingsUiState.value
        val ep = form.searchEndpoint.trim()
        if (state.searchCustomEnabled && ep.isNotEmpty() && !settingsUseCases.isHttpsSearchEndpoint(ep)) {
            if (epoch != llmSettingsEpoch) return false
            val message = t(R.string.cloudllm_for_your_data_security_please_configure)
            _llmSettingsUiState.update { it.copy(searchResultOk = false, searchResultText = message) }
            if (showHttpsDialog) llmSettingsSendIfActive(epoch, LlmSettingsEvent.ShowHttpsDialog)
            else llmSettingsToast(message)
            return false
        }
        val ok = settingsUseCases.saveWebSearchSettings(
            state.searchEnabled, state.searchCustomEnabled,
            ep, form.searchKey
        )
        if (!ok) {
            if (epoch != llmSettingsEpoch) return false
            val message = t(R.string.llmsettings_failed_to_save_search_config_please)
            _llmSettingsUiState.update { it.copy(searchResultOk = false, searchResultText = message) }
            llmSettingsToast(message)
            return false
        }
        val keySaved = settingsUseCases.hasSearchApiKey()
        if (epoch != llmSettingsEpoch) return false
        _llmSettingsUiState.update { it.copy(searchKeySaved = keySaved) }
        llmSettingsSendIfActive(
            epoch,
            LlmSettingsEvent.SearchDraftReplaced(searchEndpoint = ep, searchKey = form.searchKey.trim())
        )
        return true
    }

    private fun llmSettingsSaveSearchConfig(form: LlmSettingsForm) {
        val epoch = llmSettingsEpoch
        viewModelScope.launch {
            if (llmSettingsPersistSearch(form, showHttpsDialog = true, epoch = epoch)) {
                llmSettingsToast(t(R.string.llmsettings_web_search_settings_saved))
            }
        }
    }

    private fun llmSettingsSetSearchEnabled(action: LlmSettingsAction.SetSearchEnabled) {
        val prev = _llmSettingsUiState.value.searchEnabled
        _llmSettingsUiState.update { it.copy(searchEnabled = action.enabled) }
        val epoch = llmSettingsEpoch
        viewModelScope.launch {
            if (!llmSettingsPersistSearch(action.form, showHttpsDialog = false, epoch = epoch)) {
                if (epoch == llmSettingsEpoch) _llmSettingsUiState.update { it.copy(searchEnabled = prev) }
            }
        }
    }

    private fun llmSettingsSetSearchCustomEnabled(action: LlmSettingsAction.SetSearchCustomEnabled) {
        val prev = _llmSettingsUiState.value.searchCustomEnabled
        _llmSettingsUiState.update { it.copy(searchCustomEnabled = action.enabled) }
        val epoch = llmSettingsEpoch
        viewModelScope.launch {
            if (!llmSettingsPersistSearch(action.form, showHttpsDialog = false, epoch = epoch)) {
                if (epoch == llmSettingsEpoch) _llmSettingsUiState.update { it.copy(searchCustomEnabled = prev) }
            }
        }
    }

    private fun llmSettingsClearSearchConfig() {
        val epoch = llmSettingsEpoch
        viewModelScope.launch {
            try {
                val cleared = settingsUseCases.clearWebSearchSettings()
                if (!cleared) {
                    llmSettingsToast(t(R.string.llmsettings_failed_to_clear_search_config_please))
                    return@launch
                }
                if (epoch != llmSettingsEpoch) return@launch
                val message = t(R.string.llmsettings_custom_search_configuration_cleared)
                _llmSettingsUiState.update {
                    it.copy(
                        searchCustomEnabled = false,
                        searchKeySaved = false,
                        searchResultOk = false,
                        searchResultText = message
                    )
                }
                llmSettingsSendIfActive(
                    epoch,
                    LlmSettingsEvent.SearchDraftReplaced(searchEndpoint = "", searchKey = "")
                )
                llmSettingsToast(message)
            } catch (e: Exception) {
                llmSettingsToast(t(R.string.llmsettings_failed_to_clear_search_config_please))
            }
        }
    }

    private fun llmSettingsTestSearchConnection(form: LlmSettingsForm) {
        if (_llmSettingsUiState.value.searchTesting) return
        val epoch = llmSettingsEpoch
        viewModelScope.launch {
            val customEnabled = _llmSettingsUiState.value.searchCustomEnabled
            val ep = form.searchEndpoint.trim()
            if (customEnabled && ep.isNotEmpty() && !settingsUseCases.isHttpsSearchEndpoint(ep)) {
                if (epoch != llmSettingsEpoch) return@launch
                _llmSettingsUiState.update {
                    it.copy(searchResultOk = false, searchResultText = t(R.string.cloudllm_for_your_data_security_please_configure))
                }
                llmSettingsSendIfActive(epoch, LlmSettingsEvent.ShowHttpsDialog)
                return@launch
            }
            if (epoch != llmSettingsEpoch) return@launch
            _llmSettingsUiState.update { it.copy(searchTesting = true, searchResultText = t(R.string.llmsettings_connecting)) }
            try {
                val result = settingsUseCases.testWebSearchConnection(customEnabled, ep, form.searchKey)
                if (epoch != llmSettingsEpoch) return@launch
                _llmSettingsUiState.update { it.copy(searchResultOk = result.ok, searchResultText = result.message) }
            } catch (e: Exception) {
                if (epoch != llmSettingsEpoch) return@launch
                _llmSettingsUiState.update {
                    it.copy(searchResultOk = false, searchResultText = t(R.string.llmsettings_connection_test_failed_please_try_again))
                }
            } finally {
                if (epoch == llmSettingsEpoch) _llmSettingsUiState.update { it.copy(searchTesting = false) }
            }
        }
    }
}
