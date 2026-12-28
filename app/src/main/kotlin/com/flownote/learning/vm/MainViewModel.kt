package com.flownote.learning.vm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.data.StorageState
import com.flownote.learning.model.t
import com.flownote.learning.ui.main.MainAction
import com.flownote.learning.ui.main.MainEvent
import com.flownote.learning.ui.main.MainUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * 主界面 ViewModel：页签、接力页开关、外部接力包确认弹窗与全局提示。
 *
 * 阶段 3 拆分自原 `FlowNoteViewModel` 的对应分段；全局状态通过 `app`（AppContainer.appState 单例）共享。
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = AppContainer.appState

    private val relayUseCases = AppContainer.relayUseCases

    // ───────────── 主界面（阶段 2 · 第六屏） ─────────────
    // 界面只发 MainAction、只读 mainUiState；业务协程与用例调用全部在这里启动。
    // 草稿态（菜单 / FAB / 侧栏开关、接力弹窗输入）留在 Composable，不进状态。

    /** 当前页签（0 采集 / 1 笔记 / 2 资料 / 3 复习 / 4 画像）。 */
    private val _mainCurrentTab = MutableStateFlow(0)

    /** 接力页是否打开（打开时当前页固定为第 5 页）。 */
    private val _mainShowRelay = MutableStateFlow(false)

    private val _mainUiState = MutableStateFlow(mainSnapshot())

    /** 主界面业务态快照：界面只订阅这一个流。 */
    val mainUiState: StateFlow<MainUiState> = _mainUiState.asStateFlow()

    private val mainEventChannel = Channel<MainEvent>(Channel.BUFFERED)

    /** 主界面一次性事件（全局提示 / 接力配对码错误），由界面单次消费。 */
    val mainEvents: Flow<MainEvent> = mainEventChannel.receiveAsFlow()

    /** 当前界面实例编号：只有它自己的 Leave 才会真正停止订阅。 */
    private var mainInstanceId = 0L

    private var mainObserveJob: Job? = null

    /** 主界面统一入口：把用户意图翻译成用例调用。 */
    fun onAction(action: MainAction) {
        when (action) {
            is MainAction.Enter -> mainEnter(action.instanceId)
            is MainAction.Leave -> mainLeave(action.instanceId)
            is MainAction.SelectTab -> mainSelectTab(action.index)
            MainAction.OpenRelay -> _mainShowRelay.value = true
            MainAction.CloseRelay -> _mainShowRelay.value = false
            MainAction.ClosePreview -> app.setPreviewImageUri("")
            MainAction.ConsumeCapturePageRequest -> mainConsumeCapturePageRequest()
            MainAction.DismissStorageWarning -> app.dismissStorageWarning()
            MainAction.DismissRelayImport -> app.dismissPendingRelayImport()
            is MainAction.ConfirmRelayImport -> mainConfirmRelayImport(action.code)
        }
    }

    /**
     * 业务态快照：把界面原先直读的五个流与派生量收进一个不可变快照。
     *
     * 来源通道展示名的取值与原实现逐字一致：
     * AppContainer.relayUseCases.logChannelLabel(pending.channel).ifEmpty { t(R.string.main_external_source) }。
     */
    private fun mainSnapshot(): MainUiState {
        val pending = app.pendingRelayImport.value
        return MainUiState(
            currentTab = _mainCurrentTab.value,
            showRelay = _mainShowRelay.value,
            previewImageUri = app.previewImageUri.value,
            capturePageRequest = app.capturePageRequest.value,
            pendingRelayImport = pending,
            pendingRelaySourceLabel = if (pending != null) {
                relayUseCases.logChannelLabel(pending.channel).ifEmpty { t(R.string.main_external_source) }
            } else {
                ""
            },
            storageUnavailable = app.storageState.value == StorageState.UNAVAILABLE,
            storageWarningDismissed = app.storageWarningDismissed.value
        )
    }

    /**
     * 进入界面：先取消旧订阅再重建（不用「已有订阅则 return」去重），
     * 并立即同步一次快照，避免首帧显示默认值。
     *
     * 页签与接力页开关是本屏自己的业务态，留在快照里，不因重新进入而复位。
     */
    private fun mainEnter(instanceId: Long) {
        mainObserveJob?.cancel()
        mainObserveJob = null
        mainInstanceId = instanceId
        _mainUiState.value = mainSnapshot()
        mainObserveJob = viewModelScope.launch {
            merge<Any?>(
                _mainCurrentTab,
                _mainShowRelay,
                app.previewImageUri,
                app.capturePageRequest,
                app.pendingRelayImport,
                app.storageState,
                app.storageWarningDismissed,
                app.language,
                app.effectiveLanguage
            ).collect {
                _mainUiState.value = mainSnapshot()
            }
        }
    }

    /** 离开界面：只有当前实例的离开才会停止订阅。 */
    private fun mainLeave(instanceId: Long) {
        if (instanceId != mainInstanceId) return
        mainInstanceId = 0L
        mainObserveJob?.cancel()
        mainObserveJob = null
    }

    /** 切换页签：与原实现 selectTab 逐字一致（先切页签、关接力页，再按页签递增进入版本号）。 */
    private fun mainSelectTab(index: Int) {
        _mainCurrentTab.value = index
        _mainShowRelay.value = false
        if (index == 2) app.bumpLibraryEnterRev()
        if (index == 4) app.bumpProfileEnterRev()
    }

    /** 消费小组件 / 深链的「跳到采集页」信号：回到采集页、关闭接力页并清零信号。 */
    private fun mainConsumeCapturePageRequest() {
        _mainCurrentTab.value = 0
        _mainShowRelay.value = false
        app.consumeCapturePageRequest()
    }

    /**
     * 输入配对码确认导入：三分支与原实现逐字一致。
     *
     * 成功 / 被拒读的是「确认返回之后」的 relayStatus（与原实现 vm.relayStatus.value 相同）；
     * 配对码错误把剩余次数文案与它所属的待确认包一起作为事件投给界面，由界面回写草稿态。
     */
    private fun mainConfirmRelayImport(code: String) {
        val pending = app.pendingRelayImport.value
        viewModelScope.launch {
            when (val result = app.confirmPendingRelayImport(code)) {
                is RelayConfirmResult.Imported ->
                    mainEventChannel.trySend(
                        MainEvent.Snackbar(app.relayStatus.value.ifEmpty { t(R.string.main_relay_package_imported) })
                    )
                is RelayConfirmResult.WrongCode ->
                    if (pending != null) {
                        mainEventChannel.trySend(
                            MainEvent.RelayWrongCode(
                                pending = pending,
                                message = t(
                                    R.string.relaypairing_wrong_code_0_left,
                                    result.remainingAttempts.toString()
                                )
                            )
                        )
                    }
                RelayConfirmResult.Rejected ->
                    mainEventChannel.trySend(
                        MainEvent.Snackbar(app.relayStatus.value.ifEmpty { t(R.string.main_failed_to_import_relay_package) })
                    )
            }
        }
    }
}
