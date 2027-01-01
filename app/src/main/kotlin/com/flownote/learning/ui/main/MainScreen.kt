package com.flownote.learning.ui.main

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
import com.flownote.learning.ui.SnackbarManager
import com.flownote.learning.ui.rememberFlowHaptics
import com.flownote.learning.vm.MainViewModel
import com.flownote.learning.vm.PendingRelayImport
import java.util.concurrent.atomic.AtomicLong

/**
 * 主界面草稿态：更多菜单开关、快捷采集 FAB 展开、二级页类型（设置 / 入门 / 功能说明 / 关于），以及接力弹窗的配对码输入与错误提示。
 *
 * 留在 Composable 层（不进 [MainUiState]），由 [rememberMainDraftState] 用 rememberSaveable 持有：
 * 前三项在旋转 / 配置变化后仍保留——这是相对原实现（remember）的有意行为改善。
 *
 * 接力弹窗的输入与错误提示**不进 Saver**：它们绑定在具体的待确认包上（原实现是 remember(pending)），
 * 包换新时必须整体作废，而包本身不是可保存类型；保持「旋转后随弹窗一起清空」与原实现一致。
 */
@Stable
class MainDraftState(
    menuOpen: Boolean = false,
    captureFabOpen: Boolean = false,
    panelType: String? = null,
    showHandwriting: Boolean = false
) {
    var menuOpen by mutableStateOf(menuOpen)
    var captureFabOpen by mutableStateOf(captureFabOpen)
    var panelType by mutableStateOf(panelType)
    var showHandwriting by mutableStateOf(showHandwriting)

    /** 当前手写画板是否已有笔迹；由手写页回写，供返回按钮判断是否需要二次确认。 */
    var handwritingHasInk by mutableStateOf(false)

    /** 接力弹窗输入与错误提示所属的待确认包：包换新时旧输入整体作废（等价于原实现 remember(pending)）。 */
    private var relayOwner by mutableStateOf<PendingRelayImport?>(null)
    private var relayCodeText by mutableStateOf("")
    private var relayCodeErrorText by mutableStateOf("")

    fun relayCode(pending: PendingRelayImport): String = if (relayOwner == pending) relayCodeText else ""

    fun relayCodeError(pending: PendingRelayImport): String = if (relayOwner == pending) relayCodeErrorText else ""

    /** 输入配对码：只保留数字且最多 6 位，同时清空错误提示（与原实现 onValueChange 逐字一致）。 */
    fun setRelayCode(pending: PendingRelayImport, next: String) {
        relayOwner = pending
        relayCodeText = next.filter { it.isDigit() }.take(6)
        relayCodeErrorText = ""
    }

    /** 展示配对码错误提示（异步结果回写草稿态）。 */
    fun setRelayCodeError(pending: PendingRelayImport, message: String) {
        relayOwner = pending
        relayCodeErrorText = message
    }
}

// panelType 用空串表示 null：保存列表里不放可空值，避免 Bundle / canBeSaved 的可空元素问题。
private val MainDraftSaver: Saver<MainDraftState, Any> = listSaver<MainDraftState, Any>(
    save = { listOf(it.menuOpen, it.captureFabOpen, it.panelType ?: "", it.showHandwriting) },
    restore = {
        MainDraftState(
            menuOpen = it[0] as Boolean,
            captureFabOpen = it[1] as Boolean,
            panelType = (it[2] as String).ifEmpty { null },
            showHandwriting = it[3] as Boolean
        )
    }
)

@Composable
fun rememberMainDraftState(): MainDraftState =
    rememberSaveable(saver = MainDraftSaver) { MainDraftState() }

/** 界面实例编号：配置变化等场景下新旧实例并存时，用它区分「谁才是当前实例」。 */
private val mainInstanceIds = AtomicLong(0L)

/**
 * 主界面有状态入口：只做状态订阅、把用户操作转成 [MainAction] 交给 ViewModel。
 *
 * 业务判断与业务协程都在 ViewModel 里；这里保留的只有界面层职责：
 * 触感反馈与一次性事件落地（全局提示、接力弹窗的错误提示回写）。
 *
 * 对外入口名字与无参签名保持不变（MainActivity 直接调用）。
 */
@Composable
fun MainScreen() {
    val vm: MainViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val state by vm.mainUiState.collectAsStateWithLifecycle()
    val haptics = rememberFlowHaptics()
    val draft = rememberMainDraftState()
    val instanceId = remember { mainInstanceIds.incrementAndGet() }

    LaunchedEffect(Unit) { vm.onAction(MainAction.Enter(instanceId)) }

    DisposableEffect(Unit) {
        onDispose { vm.onAction(MainAction.Leave(instanceId)) }
    }

    LaunchedEffect(Unit) {
        vm.mainEvents.collect { event ->
            when (event) {
                is MainEvent.Snackbar -> SnackbarManager.show(event.message)
                is MainEvent.RelayWrongCode ->
                    // 过期守卫：弹窗已关闭或已换成另一个待确认包时丢弃，不写进新弹窗
                    // （原实现写入的是被 remember(pending) 丢弃的旧状态对象，效果一致）。
                    if (vm.mainUiState.value.pendingRelayImport == event.pending) {
                        draft.setRelayCodeError(event.pending, event.message)
                    }
            }
        }
    }

    MainContent(
        state = state,
        draft = draft,
        onAction = { action -> vm.onAction(action) },
        onTick = { haptics.tick() }
    )
}
