package com.flownote.learning.vm

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.RelayChannel
import com.flownote.learning.model.RelayLogItem
import com.flownote.learning.model.RelayLogMode
import com.flownote.learning.model.RelayLogResult
import com.flownote.learning.model.RelayPackage
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.t
import com.flownote.learning.ui.relay.RelayAction
import com.flownote.learning.ui.relay.RelayEvent
import com.flownote.learning.ui.relay.RelayUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToLong

/**
 * 接力屏 ViewModel：打包 / 签名、分享 / 导出 / 导入、日志与配对码轮换。
 *
 * 阶段 3 拆分自原 `FlowNoteViewModel` 的对应分段；全局状态通过 `app`（AppContainer.appState 单例）共享。
 */
class RelayViewModel(application: Application) : AndroidViewModel(application) {
    private val app = AppContainer.appState

    private val mediaUseCases = AppContainer.mediaUseCases
    private val relayUseCases = AppContainer.relayUseCases

    // ───────────── 接力屏（阶段 2 · 第九屏） ─────────────
    // 界面只发 RelayAction、只读 relayUiState；打包 / 导出 / 导入 / 日志 / 配对码全部在这里。
    // 设备通道（Wi-Fi Direct / Wi-Fi 局域网 / 蓝牙 / NFC）的平台编排仍在界面层，它依赖 Activity 与系统回调。

    private val _relayUiState = MutableStateFlow(RelayUiState())

    /** 接力屏业务态快照：日志、包信息与临时配对码。 */
    val relayUiState: StateFlow<RelayUiState> = _relayUiState.asStateFlow()

    private val relayEventChannel = Channel<RelayEvent>(Channel.BUFFERED)

    /** 接力屏一次性事件（toast / 拉起导出文件选择器），由界面单次消费。 */
    val relayEvents: Flow<RelayEvent> = relayEventChannel.receiveAsFlow()

    private var relayEpoch = 0
    private var relayObserveJob: Job? = null
    private var relayPairingJob: Job? = null

    /** 接力屏统一入口：把用户意图翻译成用例调用。 */
    fun onAction(action: RelayAction) {
        when (action) {
            RelayAction.Enter -> relayEnter()
            RelayAction.Leave -> relayLeave()
            RelayAction.RotatePairingCode -> relayRotatePairingCode()
            is RelayAction.IncomingPayload -> relayIncomingPayload(action.payload, action.channel, action.peer)
            is RelayAction.SharePackage -> relayShare(action.context)
            RelayAction.RequestExport -> relayRequestExport()
            is RelayAction.ExportToUri -> relayExportToUri(action.context, action.uri)
            is RelayAction.ImportUri -> relayImportUri(action.context, action.uri)
            is RelayAction.DeleteLog -> relayDeleteLog(action.index)
            is RelayAction.AppendSendLog ->
                relayAppendSendLog(action.peer, action.noteCount, action.byteSize, action.channel)
        }
    }

    /** 通道发送成功后记录一条发送日志并刷新列表。 */
    private fun relayAppendSendLog(peer: String, noteCount: Int, byteSize: Int, channel: String) {
        viewModelScope.launch {
            relayUseCases.appendLog(
                RelayLogItem(
                    relayUseCases.formatTime(System.currentTimeMillis()), app.localDeviceName(), peer,
                    RelayLogMode.SEND, noteCount, byteSize, RelayLogResult.PACKED, channel
                )
            )
            relayRefreshLogs()
        }
    }

    private fun relaySend(epoch: Int, event: RelayEvent) {
        if (epoch == relayEpoch) relayEventChannel.trySend(event)
    }

    /** 进入界面：订阅会话 / 数据版本 / 接力状态变化刷新日志与包信息，并启动配对码轮换。 */
    private fun relayEnter() {
        relayEpoch++
        val epoch = relayEpoch
        relayObserveJob?.cancel()
        relayObserveJob = viewModelScope.launch {
            combine(app.sessions, app.dataRev, app.relayStatus) { _, _, _ -> Unit }.collect {
                if (epoch != relayEpoch) return@collect
                relayRefreshLogs()
                relayRefreshPackageInfo()
            }
        }
        relayPairingJob?.cancel()
        relayPairingJob = viewModelScope.launch {
            if (relayUseCases.currentPairingCode() == null) relayUseCases.rotatePairingCode()
            while (true) {
                relayRefreshPairing()
                delay(15_000)
            }
        }
    }

    /** 离开界面：停止订阅与配对码轮换。 */
    private fun relayLeave() {
        relayEpoch++
        relayObserveJob?.cancel()
        relayObserveJob = null
        relayPairingJob?.cancel()
        relayPairingJob = null
    }

    private fun relayRefreshPairing() {
        val code = relayUseCases.currentPairingCode()
        _relayUiState.update {
            it.copy(
                pairingCode = code ?: "",
                pairingRemainingMin = if (code == null) 0L else relayUseCases.pairingRemainingMs() / 60000L + 1
            )
        }
    }

    /** 重新生成临时配对码。 */
    private fun relayRotatePairingCode() {
        relayUseCases.rotatePairingCode()
        relayRefreshPairing()
    }

    private suspend fun relayRefreshLogs() {
        _relayUiState.update { it.copy(logs = relayUseCases.loadLogs()) }
    }

    private suspend fun relayRefreshPackageInfo() {
        val pkg = relayUseCases.loadPackage()
        if (pkg == null) {
            _relayUiState.update { it.copy(packageInfo = "") }
            return
        }
        val percent = (pkg.byteSize.toDouble() / relayUseCases.limitBytes * 100).roundToLong()
        val info = if (pkg.trimmed) {
            t(R.string.relay_relay_package_notes_b_over_100kb_full, pkg.noteCount.toString(), pkg.byteSize.toString())
        } else {
            t(
                R.string.relay_relay_package_0_notes_1_b_2_of_100kb,
                pkg.noteCount.toString(), pkg.byteSize.toString(), percent.toString()
            )
        }
        _relayUiState.update { it.copy(packageInfo = info) }
    }

    /**
     * 确保当前会话已有按最新配对码签名的接力包：
     * 会话内容、配对码或旧包过期时在后台重新打包并签名；失败返回 null 并提示。
     */
    private suspend fun relayEnsurePackage(): RelayPackage? {
        val list = app.sessions.value
        if (list.isEmpty()) {
            relayEventChannel.trySend(RelayEvent.Toast(t(R.string.relay_no_sessions_on_this_device_cannot_send)))
            return null
        }
        val code = relayUseCases.currentPairingCode()
        if (code == null) {
            relayEventChannel.trySend(RelayEvent.Toast(t(R.string.relaypairing_code_expired_regenerate)))
            return null
        }
        val active = list.firstOrNull { it.id == app.activeId.value } ?: list.firstOrNull()
        val activeIdSnapshot = app.activeId.value
        val (currentJson, currentChecksum) = withContext(Dispatchers.Default) {
            val json = if (active != null) relayUseCases.encodeSessions(listOf(active)) else "[]"
            json to relayUseCases.checksumOf(json)
        }
        val existing = relayUseCases.loadPackage()
        if (existing != null &&
            existing.sessionId == (active?.id ?: "") &&
            existing.checksum == currentChecksum &&
            withContext(Dispatchers.Default) { relayUseCases.verifyAuth(existing, code) }
        ) {
            return existing
        }
        // 当前会话内容已变化、配对码已轮换或旧包过期：在后台重新打包并用当前配对码签名。
        val pkg = withContext(Dispatchers.Default) {
            relayUseCases.sign(relayUseCases.build(list, activeIdSnapshot, app.notesOffset.toLong()), code)
        }
        if (!relayUseCases.savePackage(pkg)) {
            relayEventChannel.trySend(RelayEvent.Toast(t(R.string.relay_failed_to_start_relay_please_try_again)))
            return null
        }
        relayRefreshPackageInfo()
        return pkg
    }

    /**
     * 供界面层的通道发送流程（Wi-Fi Direct / Wi-Fi 局域网 / 蓝牙 / NFC）在挂起调用中使用：
     * 确保当前会话已按最新配对码打包并签名，失败返回 null。
     */
    suspend fun prepareRelayPackage(): RelayPackage? = relayEnsurePackage()

    /** 系统分享面板发送接力包。 */
    private fun relayShare(context: Context) {
        viewModelScope.launch {
            val pkg = relayEnsurePackage() ?: return@launch
            try {
                val json = relayUseCases.toJson(pkg)
                val file = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "relay")
                    if (!dir.exists()) dir.mkdirs()
                    dir.listFiles()?.forEach { if (it.isFile) it.delete() }
                    val out = File(dir, "flownote_relay_" + System.currentTimeMillis() + ".json")
                    out.writeText(json, Charsets.UTF_8)
                    out
                }
                val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_SUBJECT, "FlowNote Relay")
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri("FlowNote Relay", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(send, t(R.string.relay_share_relay_package)))
            } catch (e: Exception) {
                relayEventChannel.trySend(RelayEvent.Toast(t(R.string.relay_failed_to_start_relay_please_try_again)))
            }
        }
    }

    /** 请求导出：打包成功后通知界面拉起系统「另存为」。 */
    private fun relayRequestExport() {
        viewModelScope.launch {
            relayEnsurePackage() ?: return@launch
            relayEventChannel.trySend(
                RelayEvent.LaunchExport("flownote_relay_" + System.currentTimeMillis() + ".json")
            )
        }
    }

    /** 写出导出的 JSON 文件并记录发送日志。 */
    private fun relayExportToUri(context: Context, uri: String) {
        viewModelScope.launch {
            try {
                val pkg = relayEnsurePackage() ?: return@launch
                val text = relayUseCases.toJson(pkg)
                withContext(Dispatchers.IO) {
                    val out = context.contentResolver.openOutputStream(Uri.parse(uri))
                        ?: throw IllegalStateException(t(R.string.relay_unable_to_open_output_stream))
                    out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
                relayEventChannel.trySend(RelayEvent.Toast(t(R.string.relay_relay_package_exported_as_json)))
                relayUseCases.appendLog(
                    RelayLogItem(
                        relayUseCases.formatTime(System.currentTimeMillis()), app.localDeviceName(), t(R.string.relay_file),
                        RelayLogMode.SEND, pkg.noteCount, pkg.byteSize, RelayLogResult.PACKED, RelayChannel.FILE
                    )
                )
                relayRefreshLogs()
            } catch (e: Exception) {
                relayEventChannel.trySend(RelayEvent.Toast(t(R.string.relay_export_failed) + (e.message ?: "")))
            }
        }
    }

    /** 从 JSON 文件导入接力包：读取文本后入队待确认。 */
    private fun relayImportUri(context: Context, uri: String) {
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    mediaUseCases.readUriTextLimited(context, uri, 2 * 1024 * 1024)
                }
                if (text.isNullOrBlank()) {
                    relayEventChannel.trySend(RelayEvent.Toast(t(R.string.aicapability_failed_to_read_file)))
                    return@launch
                }
                val ok = app.queueIncomingRelay(text, RelayChannel.FILE)
                relayRefreshLogs()
                relayRefreshPackageInfo()
                relayEventChannel.trySend(
                    RelayEvent.Toast(
                        if (ok) t(R.string.relaypairing_received_enter_code_to_import)
                        else app.relayStatus.value.ifEmpty {
                            t(R.string.relay_import_failed) + t(R.string.app_relay_package_data_is_corrupted_and)
                        }
                    )
                )
            } catch (e: Exception) {
                relayEventChannel.trySend(RelayEvent.Toast(t(R.string.relay_import_failed) + (e.message ?: "")))
            }
        }
    }

    /** 收到通道载荷：入队待确认，刷新日志与包信息。 */
    private fun relayIncomingPayload(payload: String, channel: String, peer: String) {
        viewModelScope.launch {
            val ok = app.queueIncomingRelay(payload, channel, peer)
            relayRefreshLogs()
            relayRefreshPackageInfo()
            relayEventChannel.trySend(
                RelayEvent.Toast(
                    if (ok) t(R.string.relaypairing_received_enter_code_to_import)
                    else app.relayStatus.value.ifEmpty { t(R.string.app_relay_package_data_is_corrupted_and) }
                )
            )
        }
    }

    /** 删除一条接力日志。 */
    private fun relayDeleteLog(index: Int) {
        viewModelScope.launch {
            val ok = relayUseCases.removeLogAt(index)
            relayRefreshLogs()
            relayEventChannel.trySend(
                RelayEvent.Toast(
                    if (ok) t(R.string.relay_relay_log_deleted) else t(R.string.relay_delete_failed_please_try_again)
                )
            )
        }
    }

    // ── 由界面读取的全局状态委托 ──
    val sessions: StateFlow<List<StudySession>> get() = app.sessions
    val activeId: StateFlow<String> get() = app.activeId
    val continueDevice: StateFlow<String> get() = app.continueDevice
    val relayStatus: StateFlow<String> get() = app.relayStatus

    /** 供界面层的 NFC 通道编排入队待确认包（NFC 回调需要同步读取入队结果）。 */
    suspend fun queueIncomingRelay(raw: String?, channel: String = RelayChannel.LOCAL, peerName: String = ""): Boolean =
        app.queueIncomingRelay(raw, channel, peerName)
}
