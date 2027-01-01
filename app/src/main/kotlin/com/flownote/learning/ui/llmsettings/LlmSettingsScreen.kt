package com.flownote.learning.ui.llmsettings

import com.flownote.learning.di.AppContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.ui.rememberToast
import com.flownote.learning.vm.LlmSettingsViewModel
import java.util.concurrent.atomic.AtomicLong

/** 草稿字段名：与原实现 dirtyFields 的键保持一致。 */
internal const val FIELD_BASE_URL = "baseUrl"
internal const val FIELD_API_KEY = "apiKey"
internal const val FIELD_MODEL = "model"
internal const val FIELD_SEARCH_ENDPOINT = "searchEndpoint"
internal const val FIELD_SEARCH_KEY = "searchKey"

/** 界面实例编号：宿主页面切换动画窗口内新旧实例并存时，用它区分「谁才是当前实例」。 */
private val llmSettingsInstanceIds = AtomicLong(0L)

/**
 * 设置屏草稿态：输入框文本、展开项、弹窗开关、脏字段标记。
 *
 * 留在 Composable 层（不进 [LlmSettingsUiState]），由 [rememberLlmSettingsDraftState] 用 rememberSaveable 持有，
 * 旋转 / 配置变化后仍保留——这是相对原实现（remember）的有意行为改善。
 */
@Stable
class LlmSettingsDraftState(
    baseUrl: String = "",
    apiKey: String = "",
    model: String = "",
    searchEndpoint: String = "",
    searchKey: String = "",
    detailOpen: Boolean = false,
    httpsDialog: Boolean = false,
    clearApiConfirm: Boolean = false,
    clearSearchConfirm: Boolean = false,
    dirtyFields: Set<String> = emptySet()
) {
    var baseUrl by mutableStateOf(baseUrl)
    var apiKey by mutableStateOf(apiKey)
    var model by mutableStateOf(model)
    var searchEndpoint by mutableStateOf(searchEndpoint)
    var searchKey by mutableStateOf(searchKey)
    var detailOpen by mutableStateOf(detailOpen)
    var httpsDialog by mutableStateOf(httpsDialog)
    var clearApiConfirm by mutableStateOf(clearApiConfirm)
    var clearSearchConfirm by mutableStateOf(clearSearchConfirm)

    /** 用户改动过的字段：重新加载配置时不被已保存值覆盖。 */
    var dirtyFields by mutableStateOf(dirtyFields)

    fun markDirty(field: String) {
        if (!dirtyFields.contains(field)) dirtyFields = dirtyFields + field
    }

    fun clearDirty() {
        dirtyFields = emptySet()
    }

    /** 点击瞬间的表单快照，交给 Action 带给 ViewModel。 */
    fun form(): LlmSettingsForm = LlmSettingsForm(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        searchEndpoint = searchEndpoint,
        searchKey = searchKey
    )
}

private val LlmSettingsDraftSaver: Saver<LlmSettingsDraftState, Any> = listSaver<LlmSettingsDraftState, Any>(
    save = {
        listOf(
            it.baseUrl, it.apiKey, it.model, it.searchEndpoint, it.searchKey,
            it.detailOpen, it.httpsDialog, it.clearApiConfirm, it.clearSearchConfirm,
            it.dirtyFields.toList()
        )
    },
    restore = {
        LlmSettingsDraftState(
            baseUrl = it[0] as String,
            apiKey = it[1] as String,
            model = it[2] as String,
            searchEndpoint = it[3] as String,
            searchKey = it[4] as String,
            detailOpen = it[5] as Boolean,
            httpsDialog = it[6] as Boolean,
            clearApiConfirm = it[7] as Boolean,
            clearSearchConfirm = it[8] as Boolean,
            dirtyFields = (it[9] as List<*>).map { field -> field as String }.toSet()
        )
    }
)

@Composable
fun rememberLlmSettingsDraftState(): LlmSettingsDraftState =
    rememberSaveable(saver = LlmSettingsDraftSaver) { LlmSettingsDraftState() }

/**
 * 设置屏有状态入口：只做状态订阅、把用户操作转成 [LlmSettingsAction] 交给 ViewModel。
 *
 * 业务判断与业务协程都在 ViewModel 里；这里只负责把一次性事件落到草稿态与 toast。
 */
@Composable
fun LlmSettingsScreen() {
    val vm: LlmSettingsViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val state by vm.llmSettingsUiState.collectAsStateWithLifecycle()
    val toast = rememberToast()
    val draft = rememberLlmSettingsDraftState()
    val instanceId = remember { llmSettingsInstanceIds.incrementAndGet() }

    val onAction: (LlmSettingsAction) -> Unit = { vm.onAction(it) }

    LaunchedEffect(Unit) { vm.onAction(LlmSettingsAction.Enter(instanceId)) }

    DisposableEffect(Unit) {
        onDispose { vm.onAction(LlmSettingsAction.Leave(instanceId)) }
    }

    LaunchedEffect(Unit) {
        vm.llmSettingsEvents.collect { event ->
            when (event) {
                is LlmSettingsEvent.Toast -> toast(event.message)
                LlmSettingsEvent.LoadStarted -> draft.clearDirty()
                is LlmSettingsEvent.ConfigLoaded -> {
                    if (!draft.dirtyFields.contains(FIELD_BASE_URL)) draft.baseUrl = event.baseUrl
                    if (!draft.dirtyFields.contains(FIELD_API_KEY)) draft.apiKey = event.apiKey
                    if (!draft.dirtyFields.contains(FIELD_MODEL)) draft.model = event.model
                    if (!draft.dirtyFields.contains(FIELD_SEARCH_ENDPOINT)) draft.searchEndpoint = event.searchEndpoint
                    if (!draft.dirtyFields.contains(FIELD_SEARCH_KEY)) draft.searchKey = event.searchKey
                }
                LlmSettingsEvent.ShowHttpsDialog -> draft.httpsDialog = true
                is LlmSettingsEvent.LlmDraftReplaced -> {
                    draft.baseUrl = event.baseUrl
                    draft.apiKey = event.apiKey
                    draft.model = event.model
                }
                is LlmSettingsEvent.SearchDraftReplaced -> {
                    draft.searchEndpoint = event.searchEndpoint
                    draft.searchKey = event.searchKey
                }
            }
        }
    }

    LlmSettingsContent(
        state = state,
        draft = draft,
        onAction = onAction
    )
}
