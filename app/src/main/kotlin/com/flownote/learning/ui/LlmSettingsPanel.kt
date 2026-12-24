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

private data class FeatureItem(val key: String, val title: String, val desc: String)

private val FEATURE_ITEMS = listOf(
    FeatureItem("captureTranslate", "采集后自动翻译", "关闭后不再自动生成译文笔记（无本地翻译替代）"),
    FeatureItem("audioTranscribe", "音频云端转写", "关闭后仅使用端侧离线语音识别"),
    FeatureItem("doubtDiscovery", "疑点发现", "关闭后改用端侧规则与学习统计（无深层语义追问）"),
    FeatureItem("materialOrganize", "资料整理与摘要", "关闭后改用端侧关键词聚簇与抽取式摘要（无外文摘要）"),
    FeatureItem("goalPlan", "目标与学习计划", "关闭后改用本地排期算法（按时长、复习与画像分配）"),
    FeatureItem("profileQA", "画像问答与技能编排", "关闭后无法发起自由问答与端云工具调用"),
    FeatureItem("noteOptimize", "笔记 AI 优化", "关闭后笔记页无法使用云端 AI 优化笔记")
)

@Composable
fun LlmSettingsPanel() {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val lang = AppState.language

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

    LaunchedEffect(AppState.dataRev) {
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
            toast(t("为了你的数据安全请配置服务地址为以https://开头"))
            return false
        }
        val saved = LLMConfigService.save(current())
        if (!saved) {
            toast(t("设置保存失败，请重试"))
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
        AppState.scope.launch { autoSave() }
    }

    fun enabledFeatureCount(): Int = FEATURE_ITEMS.count { LLMConfigService.featureValue(features, it.key) }

    fun saveConfig() {
        AppState.scope.launch {
            val url = baseUrl.trim()
            if (url.isNotEmpty() && !LLMConfigService.isHttpsBaseUrl(url)) {
                resultOk = false
                resultText = t("为了你的数据安全请配置服务地址为以https://开头")
                httpsDialog = true
                return@launch
            }
            val saved = LLMConfigService.save(current())
            if (!saved) {
                resultOk = false
                resultText = t("密钥保存失败，请重试")
                toast(t("密钥保存失败，请重试"))
                return@launch
            }
            apiKeySaved = SecretStore.has(SECRET_ALIAS_LLM_KEY)
            toast(t("配置已保存到本机"))
        }
    }

    fun testConnection() {
        if (testing) return
        AppState.scope.launch {
            val config = current()
            if (config.baseUrl.isNotEmpty() && !LLMConfigService.isHttpsBaseUrl(config.baseUrl)) {
                resultOk = false
                resultText = t("为了你的数据安全请配置服务地址为以https://开头")
                httpsDialog = true
                return@launch
            }
            if (!LLMConfigService.ready(config)) {
                resultOk = false
                resultText = t("请先开启，并填写服务地址、API Key 与模型名")
                return@launch
            }
            testing = true
            resultText = t("正在连接…")
            try {
                val result = CloudLLMService.testConnection(config)
                resultOk = result.ok
                if (result.ok) {
                    resultText = t("连接成功（") + result.latencyMs.toString() + " ms）：" + result.content.take(40)
                    LLMConfigService.save(current())
                    apiKeySaved = SecretStore.has(SECRET_ALIAS_LLM_KEY)
                } else {
                    resultOk = false
                    resultText = t("连接失败：") + result.error
                }
            } catch (e: Exception) {
                resultOk = false
                resultText = t("连接测试失败，请重试")
            } finally {
                testing = false
            }
        }
    }

    fun doClearConfig() {
        AppState.scope.launch {
            try {
                val cleared = LLMConfigService.clear()
                if (!cleared) {
                    toast(t("清除配置失败，请重试"))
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
                resultText = t("已清除本机 API 配置")
                apiKeySaved = false
                toast(t("已清除 API 配置"))
            } catch (e: Exception) {
                toast(t("清除配置失败，请重试"))
            }
        }
    }

    suspend fun persistSearchSettings(showHttpsDialog: Boolean): Boolean {
        val ep = searchEndpoint.trim()
        if (searchCustomEnabled && ep.isNotEmpty() && !WebSearchService.isHttpsEndpoint(ep)) {
            searchResultOk = false
            searchResultText = t("为了你的数据安全请配置服务地址为以https://开头")
            if (showHttpsDialog) httpsDialog = true else toast(t("为了你的数据安全请配置服务地址为以https://开头"))
            return false
        }
        val ok = WebSearchService.saveSettings(
            searchEnabled, searchCustomEnabled,
            ep, searchKey
        )
        if (!ok) {
            searchResultOk = false
            searchResultText = t("检索配置保存失败，请重试")
            toast(t("检索配置保存失败，请重试"))
            return false
        }
        searchEndpoint = ep
        searchKey = searchKey.trim()
        searchKeySaved = SecretStore.has(SECRET_ALIAS_SEARCH_KEY)
        return true
    }

    fun saveSearchConfig() {
        AppState.scope.launch {
            if (persistSearchSettings(true)) {
                toast(t("联网搜索设置已保存"))
            }
        }
    }

    fun setSearchEnabled(next: Boolean) {
        val prev = searchEnabled
        searchEnabled = next
        AppState.scope.launch {
            if (!persistSearchSettings(false)) {
                searchEnabled = prev
            }
        }
    }

    fun setSearchCustomEnabled(next: Boolean) {
        val prev = searchCustomEnabled
        searchCustomEnabled = next
        AppState.scope.launch {
            if (!persistSearchSettings(false)) {
                searchCustomEnabled = prev
            }
        }
    }

    fun doClearSearchConfig() {
        AppState.scope.launch {
            try {
                val cleared = WebSearchService.clear()
                if (!cleared) {
                    toast(t("清除检索配置失败，请重试"))
                    return@launch
                }
                searchCustomEnabled = false
                searchEndpoint = ""
                searchKey = ""
                searchKeySaved = false
                searchResultOk = false
                searchResultText = t("已清除自定义检索配置")
                toast(t("已清除自定义检索配置"))
            } catch (e: Exception) {
                toast(t("清除检索配置失败，请重试"))
            }
        }
    }

    fun testSearchConnection() {
        if (searchTesting) return
        AppState.scope.launch {
            val ep = searchEndpoint.trim()
            if (searchCustomEnabled && ep.isNotEmpty() && !WebSearchService.isHttpsEndpoint(ep)) {
                searchResultOk = false
                searchResultText = t("为了你的数据安全请配置服务地址为以https://开头")
                httpsDialog = true
                return@launch
            }
            searchTesting = true
            searchResultText = t("正在连接…")
            try {
                val result = WebSearchService.testConnection(searchCustomEnabled, ep, searchKey)
                searchResultOk = result.ok
                searchResultText = result.message
            } catch (e: Exception) {
                searchResultOk = false
                searchResultText = t("连接测试失败，请重试")
            } finally {
                searchTesting = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(t("在线大模型"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(t("启用云端大模型"), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(t("关闭后不会发出任何云端请求"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp))
            }
            FlowSwitch(llmEnabled, {
                llmEnabled = it
                userChangedToggles = true
                AppState.scope.launch { autoSave() }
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
                        onClickLabel = if (detailOpen) t("收起") else t("展开")
                    ) { detailOpen = !detailOpen }
                    .semantics { stateDescription = if (detailOpen) t("已展开") else t("已折叠") }
                    .padding(horizontal = 16.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(t("详细功能设置"), style = MaterialTheme.typography.bodyMedium, color = c.text)
                    Text(
                        t("精细控制 {0} 个调用在线大模型的功能", FEATURE_ITEMS.size.toString()),
                        style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Text(
                    if (llmEnabled) t("已开启 ") + enabledFeatureCount() + "/" + FEATURE_ITEMS.size + t(" 项") else t("总开关未开启"),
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
                        Text(t("总开关未开启"), style = MaterialTheme.typography.bodySmall, color = c.warning, modifier = Modifier.padding(start = 6.dp))
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                    FlowButton(
                        t("恢复全开"),
                        {
                            features = LLMConfigService.defaultFeatures()
                            userChangedToggles = true
                            AppState.scope.launch {
                                if (autoSave()) toast(t("已恢复全部功能为开启"))
                            }
                        },
                        modifier = Modifier.padding(end = 16.dp), height = 32.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                        enabled = llmEnabled
                    )
                }
                for ((index, item) in FEATURE_ITEMS.withIndex()) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(t(item.title), style = MaterialTheme.typography.bodyMedium, color = if (llmEnabled) c.text else c.textHint, modifier = Modifier.weight(1f))
                            FlowSwitch(
                                LLMConfigService.featureValue(features, item.key),
                                { isOn ->
                                    if (isOn != LLMConfigService.featureValue(features, item.key)) setFeature(item.key, isOn)
                                },
                                enabled = llmEnabled
                            )
                        }
                        Text(t(item.desc), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (index < FEATURE_ITEMS.size - 1) FlowDivider(Modifier.padding(start = 16.dp))
                }
                Spacer(Modifier.height(4.dp))
                }
            }
        }

        Text(t("服务地址 Base URL"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
        StateScoped({ baseUrl }) { value ->
            FlowTextField(value, { baseUrl = it; markDirty("baseUrl") }, placeholder = t("请输入服务地址"), minHeight = 40.dp, fontSize = 14)
        }
        Text(t("示例：https://api.deepseek.com"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))

        Text("API Key", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
        StateScoped({ apiKey }) { value ->
            FlowTextField(value, { apiKey = it; markDirty("apiKey") }, placeholder = t("请输入API Key"), minHeight = 40.dp, fontSize = 14, password = true)
        }
        Text(t("示例：sk-..."), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
        Text(
            t("密钥状态：") + (if (apiKeySaved) t("已通过系统安全存储加密保存") else t("尚未保存")),
            style = MaterialTheme.typography.labelSmall,
            color = if (apiKeySaved) c.success else c.textHint,
            modifier = Modifier.padding(top = 2.dp)
        )
        if (!secureAvailable) {
            Text(
                t("当前设备系统安全存储不可用，密钥可能无法安全保存"),
                style = MaterialTheme.typography.labelSmall, color = c.warning,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Spacer(Modifier.height(12.dp))

        Text(t("模型名"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
        StateScoped({ model }) { value ->
            FlowTextField(value, { model = it; markDirty("model") }, placeholder = t("请输入模型名"), minHeight = 40.dp, fontSize = 14)
        }
        Text(t("示例：deepseek-flash"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))

        Text(
            t("兼容 OpenAI /chat/completions 协议的服务商均可接入；地址可填到 /v1 或完整接口路径。"),
            style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 16.dp)
        )

        Row(modifier = Modifier.fillMaxWidth()) {
            FlowButton(t("保存配置"), { saveConfig() }, modifier = Modifier.weight(1f), height = 38.dp)
            Spacer(Modifier.width(8.dp))
            FlowButton(
                if (testing) t("连接中…") else t("测试连接"), { testConnection() },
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
            t("清除 API 配置"), { clearApiConfirm = true }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            height = 38.dp, bg = c.dangerLight, fg = c.onDangerLight
        )

        FlowDivider(Modifier.padding(vertical = 16.dp))

        Text(t("联网检索"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(t("启用联网搜索"), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(
                    t("关闭后不发起联网搜索请求"),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                )
            }
            FlowSwitch(searchEnabled, { setSearchEnabled(it) })
        }
        Text(t("默认必应 RSS 地址"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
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
                Text(t("使用自定义检索端点"), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(
                    t("自定义端点失败时不会回退必应 RSS"),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                )
            }
            FlowSwitch(searchCustomEnabled, { setSearchCustomEnabled(it) })
        }
        if (searchCustomEnabled) {
            Text(t("自定义端点"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
            StateScoped({ searchEndpoint }) { value ->
                FlowTextField(value, { searchEndpoint = it; markDirty("searchEndpoint") }, placeholder = t("请输入检索端点"), minHeight = 40.dp, fontSize = 14)
            }
            Text(t("示例：https://your-search-endpoint/search"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))

            Text(t("API Key（可选）"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
            StateScoped({ searchKey }) { value ->
                FlowTextField(value, { searchKey = it; markDirty("searchKey") }, placeholder = t("请输入API Key"), minHeight = 40.dp, fontSize = 14, password = true)
            }
            Text(t("示例：Bearer Key"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
            Text(
                t("密钥状态：") + (if (searchKeySaved) t("已通过系统安全存储加密保存") else t("尚未保存")),
                style = MaterialTheme.typography.labelSmall,
                color = if (searchKeySaved) c.success else c.textHint,
                modifier = Modifier.padding(top = 2.dp, bottom = 16.dp)
            )
        } else {
            Spacer(Modifier.height(8.dp))
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            FlowButton(t("保存检索设置"), { saveSearchConfig() }, modifier = Modifier.weight(1f), height = 38.dp)
            Spacer(Modifier.width(8.dp))
            FlowButton(
                if (searchTesting) t("连接中…") else t("测试连接"), { testSearchConnection() },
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
                t("清除自定义检索配置"), { clearSearchConfirm = true }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                height = 38.dp, bg = c.dangerLight, fg = c.onDangerLight
            )
        }
    }

    if (httpsDialog) {
        InfoDialog(
            title = t("服务地址协议不安全"),
            message = t("为了你的数据安全请配置服务地址为以https://开头"),
            buttonText = t("我知道了"),
            onDismiss = { httpsDialog = false }
        )
    }
    if (clearApiConfirm) {
        FlowDialog(
            title = t("清除 API 配置"),
            message = t("将清除本机保存的服务地址、API Key、模型名与功能开关设置，确定清除吗？"),
            confirmText = t("清除"),
            onConfirm = { clearApiConfirm = false; doClearConfig() },
            onDismiss = { clearApiConfirm = false },
            dismissText = t("取消"),
            danger = true
        )
    }
    if (clearSearchConfirm) {
        FlowDialog(
            title = t("清除自定义检索配置"),
            message = t("清除后自定义检索端点与密钥将被移除，必应 RSS 仍可正常使用，确定清除吗？"),
            confirmText = t("清除"),
            onConfirm = { clearSearchConfirm = false; doClearSearchConfig() },
            onDismiss = { clearSearchConfirm = false },
            dismissText = t("取消"),
            danger = true
        )
    }
}
