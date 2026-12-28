package com.flownote.learning.ui.relay

import android.content.Context

/**
 * 接力屏用户意图：界面只发出 Action，业务协程与用例调用全部由 ViewModel 启动。
 */
sealed interface RelayAction {

    /** 界面进入组合：开始订阅会话 / 数据版本 / 接力状态变化，刷新日志与包信息，并启动配对码轮换。 */
    data object Enter : RelayAction

    /** 界面离开组合：停止订阅与配对码轮换。 */
    data object Leave : RelayAction

    /** 重新生成临时配对码。 */
    data object RotatePairingCode : RelayAction

    /**
     * 收到的接力包载荷（来自 Wi-Fi Direct / Wi-Fi 局域网 / 蓝牙 / NFC 任一通道）。
     *
     * @param payload 通道收到的原始密文信封或明文包
     * @param channel [com.flownote.learning.model.RelayChannel] 通道标识
     * @param peer 对端设备名（可空）
     */
    data class IncomingPayload(val payload: String, val channel: String, val peer: String) : RelayAction

    /** 系统分享面板发送接力包（自动打包当前会话）。 */
    data class SharePackage(val context: Context) : RelayAction

    /** 请求导出 JSON：打包成功后由 ViewModel 发出 [RelayEvent.LaunchExport] 由界面拉起系统文件选择器。 */
    data object RequestExport : RelayAction

    /** 系统文件选择器返回目标 URI 后写入 JSON 文件并记日志。 */
    data class ExportToUri(val context: Context, val uri: String) : RelayAction

    /** 从 JSON 文件导入接力包（content URI 字符串）。 */
    data class ImportUri(val context: Context, val uri: String) : RelayAction

    /** 删除一条接力日志（按当前日志列表下标）。 */
    data class DeleteLog(val index: Int) : RelayAction

    /** 通道发送成功后记录一条发送日志（由界面层通道编排在传输成功后发出）。 */
    data class AppendSendLog(
        val peer: String,
        val noteCount: Int,
        val byteSize: Int,
        val channel: String
    ) : RelayAction
}
