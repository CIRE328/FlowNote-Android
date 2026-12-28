package com.flownote.learning.ui.relay

import androidx.compose.runtime.Immutable
import com.flownote.learning.model.RelayLogItem

/**
 * 接力屏业务态快照：日志、当前包信息与临时配对码。
 *
 * 设备通道状态（Wi-Fi Direct / Wi-Fi 局域网 / 蓝牙 / NFC 的开关、搜索、发送与对端列表）
 * 由界面层的平台编排持有（[RelayChannelState]），不进这里——通道回调直接来自系统 API 且带 Activity 生命周期。
 */
@Immutable
data class RelayUiState(
    /** 最近接力记录（倒序由存储层决定）。 */
    val logs: List<RelayLogItem> = emptyList(),
    /** 当前会话接力包的大小与条数说明（空表示没有可发送的会话）。 */
    val packageInfo: String = "",
    /** 当前临时配对码（空表示已过期，需要重新生成）。 */
    val pairingCode: String = "",
    /** 配对码剩余有效分钟数（向上取整）。 */
    val pairingRemainingMin: Long = 0L
)

/**
 * 接力屏一次性事件：由 ViewModel 发出、界面单次消费。
 */
sealed interface RelayEvent {

    /** 弹出提示。 */
    data class Toast(val message: String) : RelayEvent

    /** 拉起系统「另存为」文件选择器（导出 JSON）。 */
    data class LaunchExport(val fileName: String) : RelayEvent
}
