package com.flownote.learning.ui.main

import androidx.compose.runtime.Immutable
import com.flownote.learning.vm.PendingRelayImport

/**
 * 主界面业务态快照：只放由 ViewModel 持有的业务数据与跳转信号。
 *
 * 草稿态（更多菜单开关、快捷采集 FAB 展开、侧栏面板类型、接力弹窗的配对码输入与错误提示）
 * 留在 Composable 层（[MainDraftState]），不进这里；
 * 高频瞬态（预测性返回手势进度、顶栏折叠滚动行为、键盘可见性派生量、预览图退出动画用的最后一次 uri）
 * 保持原位，不进这里。
 */
@Immutable
data class MainUiState(
    /** 当前页签：0 采集 / 1 笔记 / 2 资料 / 3 复习 / 4 画像（对应原实现 currentTab）。 */
    val currentTab: Int = 0,
    /** 接力页是否打开；打开时当前页固定为第 5 页（对应原实现 showRelay）。 */
    val showRelay: Boolean = false,
    /** 图片全屏预览的 uri；为空表示预览已关闭（对应原实现 vm.previewImageUri）。 */
    val previewImageUri: String = "",
    /** 桌面小组件 / 深链触发的「跳到采集页」信号（对应原实现 vm.capturePageRequest）。 */
    val capturePageRequest: Int = 0,
    /** 待用户确认的接力包；为 null 时弹窗关闭（对应原实现 vm.pendingRelayImport）。 */
    val pendingRelayImport: PendingRelayImport? = null,
    /**
     * 接力包来源通道的展示名（已按当前语言取好，为空时回落到「外部来源」）。
     *
     * 由 ViewModel 从用例层读出后放进快照，界面不再直接访问 `AppContainer.relayUseCases`
     * （与 SettingsUiState.presetColors 同一做法）；取值与原实现逐字一致。
     */
    val pendingRelaySourceLabel: String = "",
    /** 本地存储是否不可用（对应原实现 vm.storageState == StorageState.UNAVAILABLE）。 */
    val storageUnavailable: Boolean = false,
    /** 存储不可用告警是否已被用户关闭（对应原实现 vm.storageWarningDismissed）。 */
    val storageWarningDismissed: Boolean = false
)

/**
 * 主界面一次性事件：由 ViewModel 发出、界面单次消费，不塞进 [MainUiState]。
 *
 * 投递策略：不做「离开界面即丢弃」的期次判断——事件写入 [kotlinx.coroutines.channels.Channel]（BUFFERED）后
 * 一直保留到被消费；主界面是根界面，正常情况下不会离开组合。
 *
 * 接力配对码错误要回写草稿态（弹窗里的错误提示），因此事件带上「它属于哪个待确认包」，
 * 界面据此丢弃过期值：弹窗已关闭或已换成另一个包时直接丢弃，
 * 与原实现「写入已被 remember(pending) 丢弃的旧状态对象」的效果一致。
 */
sealed interface MainEvent {

    /** 弹出提示（走全局 SnackbarManager，与原实现 SnackbarManager.show 一致）。 */
    data class Snackbar(val message: String) : MainEvent

    /** 接力配对码错误：弹窗保持打开并提示剩余次数。 */
    data class RelayWrongCode(val pending: PendingRelayImport, val message: String) : MainEvent
}
