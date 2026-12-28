package com.flownote.learning.ui.relay

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.BluetoothRelayChannel
import com.flownote.learning.model.BtPeer
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.NfcRelayChannel
import com.flownote.learning.model.P2pPeer
import com.flownote.learning.model.RelayChannel
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.WifiDirectRelayChannel
import com.flownote.learning.model.WifiPeer
import com.flownote.learning.model.WifiRelayChannel
import com.flownote.learning.model.t
import com.flownote.learning.ui.rememberToast
import com.flownote.learning.vm.RelayViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/** Wi-Fi 局域网 / Wi-Fi Direct 运行时权限（按通道独立申请，互不阻塞）。 */
private fun wifiRelayPermissions(): Array<String> {
    return if (Build.VERSION.SDK_INT >= 33) {
        arrayOf("android.permission.NEARBY_WIFI_DEVICES")
    } else {
        // Android 12/12L 请求 FINE 必须同时请求 COARSE，否则系统会忽略权限请求。
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
}

private fun areLocationServicesEnabled(context: Context): Boolean {
    return try {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
        lm?.isLocationEnabled ?: true
    } catch (e: Exception) {
        true
    }
}

/** 蓝牙通道运行时权限（按通道独立申请，互不阻塞）。 */
private fun bluetoothRelayPermissions(): Array<String> = arrayOf(
    Manifest.permission.BLUETOOTH_CONNECT
)

/**
 * 接力屏有状态入口：订阅 [RelayViewModel.relayUiState]，把业务操作转成 [RelayAction]。
 *
 * 业务判断与业务协程（打包 / 导出 / 导入 / 日志 / 配对码）都在 ViewModel 里；
 * 设备通道（Wi-Fi Direct / Wi-Fi 局域网 / 蓝牙 / NFC）的平台编排留在本层：
 * 它依赖 Activity、系统广播与运行时权限回调，状态放在 [RelayChannelState]。
 */
@Composable
fun RelayScreen(onGoReview: () -> Unit) {
    val context = LocalContext.current
    val toast = rememberToast()
    val vm: RelayViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val state by vm.relayUiState.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val activeId by vm.activeId.collectAsStateWithLifecycle()
    val continueDevice by vm.continueDevice.collectAsStateWithLifecycle()
    val relayStatus by vm.relayStatus.collectAsStateWithLifecycle()

    val channels = remember { RelayChannelState() }
    val draft = remember { RelayDraftState() }
    val uiScope = rememberCoroutineScope()
    val onAction: (RelayAction) -> Unit = { vm.onAction(it) }

    val currentSession: StudySession = sessions.firstOrNull { it.id == activeId }
        ?: sessions.firstOrNull()
        ?: StudySession("", t(R.string.relay_no_sessions_on_this_device), "", 0, "")

    // 页面级接收任务句柄：离开接力页时主动取消并关闭监听，避免旧任务占用固定端口或静默接收。
    var p2pHostJob by remember { mutableStateOf<Job?>(null) }
    var wifiHostJob by remember { mutableStateOf<Job?>(null) }
    var btReceiveJob by remember { mutableStateOf<Job?>(null) }
    var nfcPendingMessage by remember { mutableStateOf<NdefMessage?>(null) }

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val allGranted = result.isEmpty() || result.values.all { it }
        val action = pendingAction
        pendingAction = null
        if (allGranted) action?.invoke() else toast(t(R.string.relay_required_permissions_not_granted))
    }

    fun runWithPermissions(permissions: Array<String>, action: () -> Unit) {
        // Android 12/12L 的 Wi-Fi 扫描与 Wi-Fi Direct 发现依赖系统定位服务开启
        if (Build.VERSION.SDK_INT <= 32 &&
            permissions.any { it == Manifest.permission.ACCESS_FINE_LOCATION } &&
            !areLocationServicesEnabled(context)
        ) {
            toast(t(R.string.relay_turn_on_system_location_services_to))
            return
        }
        val missing = permissions.distinct().filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            action()
        } else {
            pendingAction = action
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    fun blockIfOtherChannel(channel: String): Boolean {
        val active = channels.activeChannel
        if (active.isEmpty() || active == channel) return false
        val label = when (active) {
            "p2p" -> t(R.string.relay_wi_fi_direct)
            "wifi" -> t(R.string.relay_same_wi_fi_lan)
            "bt" -> t(R.string.relay_bluetooth)
            else -> t(R.string.relay_nfc)
        }
        toast(t(R.string.relay_channel_is_in_use_finish_it_before, label))
        return true
    }

    fun refreshBluetoothInfo() {
        try {
            val supported = BluetoothRelayChannel.isSupported(context)
            channels.btSupported = supported
            val enabled = supported && BluetoothRelayChannel.isEnabled(context)
            channels.btEnabled = enabled
            if (!enabled) {
                channels.btLocalName = ""
                channels.btDevices = emptyList()
                return
            }
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                channels.btLocalName = ""
                channels.btDevices = emptyList()
                return
            }
            channels.btLocalName = BluetoothRelayChannel.localName(context)
            channels.btDevices = BluetoothRelayChannel.bondedDevices(context)
        } catch (e: Exception) {
            channels.btLocalName = ""
            channels.btDevices = emptyList()
        }
    }

    fun refreshChannelState() {
        channels.p2pSupported = WifiDirectRelayChannel.isSupported(context)
        refreshBluetoothInfo()
        val supported = NfcRelayChannel.isSupported(context)
        val enabled = NfcRelayChannel.isEnabled(context)
        channels.nfcSupported = supported
        channels.nfcEnabled = enabled
        if (channels.nfcOn && !enabled) {
            val activity = context.findActivity()
            if (activity != null) NfcRelayChannel.disableReader(activity)
            NfcRelayChannel.disableHce()
            channels.nfcOn = false
            channels.nfcWriting = false
            nfcPendingMessage = null
            channels.nfcStatus = t(R.string.relay_nfc_disabled)
        }
    }

    fun handleNfcIncoming(incoming: String) {
        uiScope.launch {
            val ok = vm.queueIncomingRelay(incoming, RelayChannel.NFC)
            if (ok) {
                channels.nfcStatus = t(R.string.relaypairing_received_enter_code_to_import)
                toast(channels.nfcStatus)
            } else {
                channels.nfcStatus = vm.relayStatus.value.ifEmpty { t(R.string.app_relay_package_data_is_corrupted_and) }
                toast(channels.nfcStatus)
            }
        }
    }

    fun finishNfcWrite(msg: String) {
        channels.nfcWriting = false
        nfcPendingMessage = null
        channels.nfcOn = false
        channels.nfcStatus = msg
        toast(msg)
    }

    fun rearmNfcModes() {
        val activity = context.findActivity() ?: return
        if (!NfcRelayChannel.isSupported(context) || !NfcRelayChannel.isEnabled(context)) return
        if (channels.nfcWriting) {
            val pending = nfcPendingMessage ?: return
            val ok = NfcRelayChannel.enableWriter(activity, pending) { _, msg ->
                uiScope.launch { finishNfcWrite(msg) }
            }
            if (!ok) {
                channels.nfcWriting = false
                nfcPendingMessage = null
            }
        } else if (channels.nfcOn) {
            NfcRelayChannel.enableReader(activity) { incoming -> handleNfcIncoming(incoming) }
        }
    }

    // JSON 文件导出 / 导入
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) onAction(RelayAction.ExportToUri(context, uri.toString()))
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onAction(RelayAction.ImportUri(context, uri.toString()))
    }

    // 进入界面：业务侧（日志 / 包信息 / 配对码）由 ViewModel 订阅；这里只做一次性事件与通道初始化。
    LaunchedEffect(Unit) { onAction(RelayAction.Enter) }

    LaunchedEffect(Unit) {
        vm.relayEvents.collect { event ->
            when (event) {
                is RelayEvent.Toast -> toast(event.message)
                is RelayEvent.LaunchExport -> {
                    try {
                        exportLauncher.launch(event.fileName)
                    } catch (e: Exception) {
                        toast(t(R.string.relay_export_failed) + (e.message ?: ""))
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) { refreshChannelState() }

    // 系统设置（NFC / 蓝牙 / Wi-Fi）或页面重新回到前台时自动刷新通道状态，无需重启应用
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val lifecycle = lifecycleOwner.lifecycle
        fun onScreenResume() {
            refreshChannelState()
            rearmNfcModes()
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) onScreenResume()
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) onScreenResume()
        val channelReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothAdapter.ACTION_STATE_CHANGED,
                    BluetoothDevice.ACTION_BOND_STATE_CHANGED,
                    NfcAdapter.ACTION_ADAPTER_STATE_CHANGED,
                    WifiManager.WIFI_STATE_CHANGED_ACTION -> refreshChannelState()
                }
            }
        }
        val channelFilter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        try {
            ContextCompat.registerReceiver(context, channelReceiver, channelFilter, ContextCompat.RECEIVER_EXPORTED)
        } catch (e: Exception) {
            FlowLog.w("RelayScreen", "swallowed exception", e)
        }

        onDispose {
            lifecycle.removeObserver(observer)
            try {
                context.unregisterReceiver(channelReceiver)
            } catch (e: Exception) {
                FlowLog.w("RelayScreen", "swallowed exception", e)
            }

            val activity = context.findActivity()
            if (activity != null) NfcRelayChannel.disableReader(activity)
            NfcRelayChannel.disableHce()
            p2pHostJob?.cancel()
            wifiHostJob?.cancel()
            btReceiveJob?.cancel()
            WifiDirectRelayChannel.cancelHost()
            WifiRelayChannel.cancelHost()
            BluetoothRelayChannel.cancelReceive()
            onAction(RelayAction.Leave)
        }
    }

    // ===== Wi-Fi 直连（Wi-Fi Direct）=====
    fun startP2pHost() {
        if (blockIfOtherChannel("p2p")) return
        if (channels.p2pHosting || channels.p2pSearching || channels.p2pSendingAddr.isNotEmpty()) return
        channels.p2pSupported = WifiDirectRelayChannel.isSupported(context)
        if (!channels.p2pSupported) {
            toast(t(R.string.wifidirectrelay_wi_fi_direct_is_not_supported_on_this))
            return
        }
        if (!WifiDirectRelayChannel.isWifiEnabled(context)) {
            toast(t(R.string.relaychannel_wi_fi_is_off_connect_to_the_same_wi))
            return
        }
        runWithPermissions(wifiRelayPermissions()) {
            channels.p2pHosting = true
            channels.channelStatus = t(R.string.relay_receiving)
            p2pHostJob?.cancel()
            p2pHostJob = uiScope.launch {
                try {
                    val res = WifiDirectRelayChannel.hostAndReceive(context, 120000) { status ->
                        uiScope.launch { channels.channelStatus = status }
                    }
                    channels.p2pHosting = false
                    channels.channelStatus = res.message
                    if (res.ok) {
                        onAction(RelayAction.IncomingPayload(res.payload, RelayChannel.WIFI, res.peer))
                    } else if (res.message.isNotBlank() && !res.message.contains(t(R.string.relay_cancelled))) {
                        toast(res.message)
                    }
                } finally {
                    channels.p2pHosting = false
                }
            }
        }
    }

    fun discoverP2p() {
        if (blockIfOtherChannel("p2p")) return
        if (channels.p2pSearching || channels.p2pHosting || channels.p2pSendingAddr.isNotEmpty()) return
        channels.p2pSupported = WifiDirectRelayChannel.isSupported(context)
        if (!channels.p2pSupported) {
            toast(t(R.string.wifidirectrelay_wi_fi_direct_is_not_supported_on_this))
            return
        }
        if (!WifiDirectRelayChannel.isWifiEnabled(context)) {
            toast(t(R.string.relaychannel_wi_fi_is_off_connect_to_the_same_wi))
            return
        }
        runWithPermissions(wifiRelayPermissions()) {
            channels.p2pSearching = true
            channels.p2pPeers = emptyList()
            channels.channelStatus = t(R.string.relay_searching_for_nearby_devices)
            uiScope.launch {
                val peers = WifiDirectRelayChannel.discoverPeers(context, 8000)
                channels.p2pPeers = peers
                channels.p2pSearching = false
                channels.channelStatus = if (peers.isEmpty()) t(R.string.relay_no_wi_fi_direct_devices_found)
                else t(R.string.relay_found_0_devices_tap_to_send, peers.size.toString())
                if (peers.isEmpty()) toast(t(R.string.relay_no_wi_fi_direct_devices_found))
            }
        }
    }

    fun sendP2p(peer: P2pPeer) {
        if (blockIfOtherChannel("p2p")) return
        if (channels.p2pSendingAddr.isNotEmpty() || channels.p2pHosting || channels.p2pSearching) return
        if (!WifiDirectRelayChannel.isWifiEnabled(context)) {
            toast(t(R.string.relaychannel_wi_fi_is_off_connect_to_the_same_wi))
            return
        }
        runWithPermissions(wifiRelayPermissions()) {
            uiScope.launch {
                channels.p2pSendingAddr = peer.address
                channels.channelStatus = t(R.string.relay_sending)
                try {
                    val pkg = vm.prepareRelayPackage() ?: return@launch
                    // 传输层需要配对码做密封；拿不到当前配对码就不发送
                    val code = AppContainer.relayUseCases.currentPairingCode()
                    if (code == null) {
                        toast(t(R.string.relaypairing_code_expired_regenerate))
                        return@launch
                    }
                    val res = WifiDirectRelayChannel.connectAndSend(
                        context, peer.address, peer.name, AppContainer.relayUseCases.toJson(pkg), code
                    )
                    channels.channelStatus = res.message
                    toast(res.message)
                    if (res.ok) {
                        onAction(
                            RelayAction.AppendSendLog(
                                peer = res.peer.ifEmpty { peer.name },
                                noteCount = pkg.noteCount,
                                byteSize = pkg.byteSize,
                                channel = RelayChannel.WIFI
                            )
                        )
                    }
                } finally {
                    channels.p2pSendingAddr = ""
                }
            }
        }
    }

    // ===== 同一 Wi-Fi 局域网（NSD + TCP）=====
    fun startWifiHost() {
        if (blockIfOtherChannel("wifi")) return
        if (channels.wifiHosting || channels.wifiSearching || channels.wifiSending) return
        runWithPermissions(wifiRelayPermissions()) {
            channels.wifiHosting = true
            channels.channelStatus = t(R.string.relay_receiving)
            wifiHostJob?.cancel()
            wifiHostJob = uiScope.launch {
                try {
                    val res = WifiRelayChannel.hostAndReceive(context, 120000) { status ->
                        uiScope.launch { channels.channelStatus = status }
                    }
                    channels.wifiHosting = false
                    channels.channelStatus = res.message
                    if (res.ok) {
                        onAction(RelayAction.IncomingPayload(res.payload, RelayChannel.WIFI, res.peer))
                    } else if (res.message.isNotBlank() && !res.message.contains(t(R.string.relay_cancelled))) {
                        toast(res.message)
                    }
                } finally {
                    channels.wifiHosting = false
                }
            }
        }
    }

    fun discoverWifi() {
        if (blockIfOtherChannel("wifi")) return
        if (channels.wifiSearching || channels.wifiHosting || channels.wifiSending) return
        runWithPermissions(wifiRelayPermissions()) {
            channels.wifiSearching = true
            channels.wifiPeers = emptyList()
            channels.channelStatus = t(R.string.relay_searching_for_hosts_on_the_same_wi_fi)
            uiScope.launch {
                val peers = WifiRelayChannel.discoverHosts(context, 6000)
                channels.wifiPeers = peers
                channels.wifiSearching = false
                channels.channelStatus = if (peers.isEmpty()) t(R.string.relay_no_wi_fi_host_found)
                else t(R.string.relay_found_0_hosts_tap_to_send, peers.size.toString())
                if (peers.isEmpty()) toast(t(R.string.relay_no_wi_fi_host_found))
            }
        }
    }

    fun sendWifi(peer: WifiPeer) {
        if (blockIfOtherChannel("wifi")) return
        if (channels.wifiSending || channels.wifiHosting || channels.wifiSearching) return
        runWithPermissions(wifiRelayPermissions()) {
            uiScope.launch {
                channels.wifiSending = true
                channels.channelStatus = t(R.string.relay_sending_via_wi_fi)
                try {
                    val pkg = vm.prepareRelayPackage() ?: return@launch
                    // 传输层需要配对码做密封；拿不到当前配对码就不发送
                    val code = AppContainer.relayUseCases.currentPairingCode()
                    if (code == null) {
                        toast(t(R.string.relaypairing_code_expired_regenerate))
                        return@launch
                    }
                    val res = WifiRelayChannel.sendTo(context, peer, AppContainer.relayUseCases.toJson(pkg), code)
                    channels.channelStatus = res.message
                    toast(res.message)
                    if (res.ok) {
                        onAction(
                            RelayAction.AppendSendLog(
                                peer = peer.name,
                                noteCount = pkg.noteCount,
                                byteSize = pkg.byteSize,
                                channel = RelayChannel.WIFI
                            )
                        )
                    }
                } finally {
                    channels.wifiSending = false
                }
            }
        }
    }

    // ===== 蓝牙（RFCOMM）=====
    fun startBtReceive() {
        if (blockIfOtherChannel("bt")) return
        if (channels.btReceiving) return
        runWithPermissions(bluetoothRelayPermissions()) {
            channels.btReceiving = true
            channels.channelStatus = t(R.string.relay_receiving)
            btReceiveJob?.cancel()
            btReceiveJob = uiScope.launch {
                try {
                    val res = BluetoothRelayChannel.listenAndReceive(context, 120000) { status ->
                        uiScope.launch { channels.channelStatus = status }
                    }
                    channels.btReceiving = false
                    channels.channelStatus = res.message
                    if (res.ok) {
                        onAction(RelayAction.IncomingPayload(res.payload, RelayChannel.BLUETOOTH, res.peer))
                    } else if (res.message.isNotBlank() && !res.message.contains(t(R.string.relay_cancelled))) {
                        toast(res.message)
                    }
                } finally {
                    channels.btReceiving = false
                }
            }
        }
    }

    fun sendBt(peer: BtPeer) {
        if (blockIfOtherChannel("bt")) return
        if (channels.btSendingAddr.isNotEmpty()) return
        runWithPermissions(bluetoothRelayPermissions()) {
            uiScope.launch {
                channels.btSendingAddr = peer.address
                channels.channelStatus = t(R.string.relay_sending_via_bluetooth)
                try {
                    val pkg = vm.prepareRelayPackage() ?: return@launch
                    // 传输层需要配对码做密封；拿不到当前配对码就不发送
                    val code = AppContainer.relayUseCases.currentPairingCode()
                    if (code == null) {
                        toast(t(R.string.relaypairing_code_expired_regenerate))
                        return@launch
                    }
                    val res = BluetoothRelayChannel.connectAndSend(
                        context, peer.address, AppContainer.relayUseCases.toJson(pkg), code
                    )
                    channels.channelStatus = res.message
                    toast(res.message)
                    if (res.ok) {
                        onAction(
                            RelayAction.AppendSendLog(
                                peer = res.peer.ifEmpty { peer.name },
                                noteCount = pkg.noteCount,
                                byteSize = pkg.byteSize,
                                channel = RelayChannel.BLUETOOTH
                            )
                        )
                    }
                } finally {
                    channels.btSendingAddr = ""
                }
            }
        }
    }

    // ===== NFC（HCE + ReaderMode / NDEF 标签）=====
    fun toggleNfc() {
        val activity = context.findActivity()
        if (activity == null) {
            toast(t(R.string.relay_page_context_unavailable_please_try))
            return
        }
        if (channels.nfcOn) {
            NfcRelayChannel.disableReader(activity)
            NfcRelayChannel.disableHce()
            channels.nfcOn = false
            channels.nfcWriting = false
            nfcPendingMessage = null
            channels.nfcStatus = t(R.string.relay_nfc_disabled)
            return
        }
        if (blockIfOtherChannel("nfc")) return
        channels.nfcSupported = NfcRelayChannel.isSupported(context)
        channels.nfcEnabled = NfcRelayChannel.isEnabled(context)
        if (!channels.nfcSupported) {
            toast(t(R.string.relay_nfc_is_not_supported_on_this_device))
            return
        }
        if (!channels.nfcEnabled) {
            toast(t(R.string.relay_nfc_is_off_enable_nfc_in_system_settings))
            return
        }
        channels.nfcStarting = true
        uiScope.launch {
            try {
                val pkg = vm.prepareRelayPackage()
                if (pkg == null) {
                    toast(t(R.string.relay_start_a_relay_first_then_enable_nfc))
                    return@launch
                }
                val code = AppContainer.relayUseCases.currentPairingCode()
                if (code == null) {
                    toast(t(R.string.relaypairing_code_expired_regenerate))
                    return@launch
                }
                val full = AppContainer.relayUseCases.toJson(pkg)
                val payload = NfcRelayChannel.payloadForPackage(pkg)
                val truncated = AppContainer.relayUseCases.byteSize(payload) < AppContainer.relayUseCases.byteSize(full)
                // HCE 只暴露密文：密封失败就不启用，避免明文载荷被读卡器读走
                if (!NfcRelayChannel.enableHce(payload, code)) {
                    NfcRelayChannel.disableHce()
                    toast(t(R.string.relay_failed_to_start_relay_please_try_again))
                    return@launch
                }
                val readerOk = NfcRelayChannel.enableReader(activity) { incoming -> handleNfcIncoming(incoming) }
                if (readerOk) {
                    channels.nfcOn = true
                    channels.nfcWriting = false
                    channels.nfcStatus = if (truncated) t(R.string.relay_nfc_carries_session_index_only_use)
                    else t(R.string.relay_nfc_tap_is_ready_hold_two_devices_back)
                } else {
                    NfcRelayChannel.disableHce()
                    toast(t(R.string.relay_nfc_is_not_supported_on_this_device))
                }
            } finally {
                channels.nfcStarting = false
            }
        }
    }

    fun writeNfcTag() {
        val activity = context.findActivity()
        if (activity == null) {
            toast(t(R.string.relay_page_context_unavailable_please_try))
            return
        }
        if (blockIfOtherChannel("nfc")) return
        channels.nfcSupported = NfcRelayChannel.isSupported(context)
        channels.nfcEnabled = NfcRelayChannel.isEnabled(context)
        if (!channels.nfcSupported) {
            toast(t(R.string.relay_nfc_is_not_supported_on_this_device))
            return
        }
        if (!channels.nfcEnabled) {
            toast(t(R.string.relay_nfc_is_off_enable_nfc_in_system_settings))
            return
        }
        uiScope.launch {
            val pkg = vm.prepareRelayPackage() ?: return@launch
            val code = AppContainer.relayUseCases.currentPairingCode()
            if (code == null) {
                toast(t(R.string.relaypairing_code_expired_regenerate))
                return@launch
            }
            // 标签上只写密文信封：没有配对码的人拿到标签也读不到笔记内容
            val payload = NfcRelayChannel.sealedPayloadForPackage(pkg, code)
            val message = if (payload == null) null else NfcRelayChannel.buildNdefMessage(payload)
            if (message == null) {
                toast(t(R.string.relay_nfc_carries_session_index_only_use))
                return@launch
            }
            // 写入标签前先关闭 HCE 载荷，避免 UI 已进入写标签状态但旧载荷仍可被读取。
            NfcRelayChannel.disableHce()
            nfcPendingMessage = message
            val ok = NfcRelayChannel.enableWriter(activity, message) { _, msg ->
                uiScope.launch { finishNfcWrite(msg) }
            }
            if (ok) {
                channels.nfcWriting = true
                channels.nfcOn = false
                channels.nfcStatus = t(R.string.relay_waiting_for_an_nfc_tag_to_write)
            } else {
                nfcPendingMessage = null
                toast(t(R.string.relay_nfc_is_not_supported_on_this_device))
            }
        }
    }

    RelayContent(
        state = state,
        channels = channels,
        draft = draft,
        currentSession = currentSession,
        continueDevice = continueDevice,
        relayStatus = relayStatus,
        onAction = onAction,
        onShare = { onAction(RelayAction.SharePackage(context)) },
        onExport = { onAction(RelayAction.RequestExport) },
        onImport = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
        onRotatePairing = { onAction(RelayAction.RotatePairingCode) },
        onStartP2pHost = { startP2pHost() },
        onDiscoverP2p = { discoverP2p() },
        onSendP2p = { sendP2p(it) },
        onStartWifiHost = { startWifiHost() },
        onDiscoverWifi = { discoverWifi() },
        onSendWifi = { sendWifi(it) },
        onStartBtReceive = { startBtReceive() },
        onRefreshBt = { runWithPermissions(bluetoothRelayPermissions()) { refreshBluetoothInfo() } },
        onSendBt = { sendBt(it) },
        onToggleNfc = { toggleNfc() },
        onWriteNfcTag = { writeNfcTag() }
    )
}
