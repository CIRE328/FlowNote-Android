@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.flownote.learning.ui

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ClipData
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.flownote.learning.R
import com.flownote.learning.model.BluetoothRelayChannel
import com.flownote.learning.model.BtPeer
import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.KEY_RELAY_PACKAGE
import com.flownote.learning.model.NfcRelayChannel
import com.flownote.learning.model.P2pPeer
import com.flownote.learning.model.RelayChannel
import com.flownote.learning.model.RelayLogItem
import com.flownote.learning.model.RelayLogMode
import com.flownote.learning.model.RelayLogResult
import com.flownote.learning.model.RelayPackage
import com.flownote.learning.model.RelayService
import com.flownote.learning.model.RELAY_LIMIT_BYTES
import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.WifiDirectRelayChannel
import com.flownote.learning.model.WifiPeer
import com.flownote.learning.model.WifiRelayChannel
import com.flownote.learning.model.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    Manifest.permission.BLUETOOTH_CONNECT,
    Manifest.permission.BLUETOOTH_SCAN,
    Manifest.permission.BLUETOOTH_ADVERTISE
)

private fun displayDevice(value: String): String = when (value) {
    "", "phone", "tablet", "pc", "default", "2in1" -> t(R.string.relay_device)
    else -> value
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RelayScreen(onGoReview: () -> Unit) {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val vm: FlowNoteViewModel = viewModel()
    val sessions by vm.sessions.collectAsState()
    val activeId by vm.activeId.collectAsState()
    val rev by vm.rev.collectAsState()
    val dataRev by vm.dataRev.collectAsState()
    val continueDevice by vm.continueDevice.collectAsState()
    val relayStatus by vm.relayStatus.collectAsState()
    val localName = remember { vm.localDeviceName() }

    val currentSession: StudySession = sessions.firstOrNull { it.id == activeId }
        ?: sessions.firstOrNull()
        ?: StudySession("", t(R.string.relay_no_sessions_on_this_device), "", 0, "")

    var logs by remember { mutableStateOf<List<RelayLogItem>>(emptyList()) }
    var packageInfo by remember { mutableStateOf("") }
    var showAllLogs by remember { mutableStateOf(false) }
    var relayBusy by remember { mutableStateOf(false) }
    var logDeleteTarget by remember { mutableStateOf<RelayLogItem?>(null) }

    // ===== 多通道状态 =====
    var channelStatus by remember { mutableStateOf("") }

    // Wi-Fi 直连（Wi-Fi Direct / WifiP2pManager）
    var p2pSupported by remember { mutableStateOf(WifiDirectRelayChannel.isSupported(context)) }
    var p2pHosting by remember { mutableStateOf(false) }
    var p2pSearching by remember { mutableStateOf(false) }
    var p2pSendingAddr by remember { mutableStateOf("") }
    var p2pPeers by remember { mutableStateOf<List<P2pPeer>>(emptyList()) }

    // 同一 Wi-Fi 局域网（NsdManager + TCP）
    var wifiHosting by remember { mutableStateOf(false) }
    var wifiSearching by remember { mutableStateOf(false) }
    var wifiSending by remember { mutableStateOf(false) }
    var wifiPeers by remember { mutableStateOf<List<WifiPeer>>(emptyList()) }

    // 蓝牙（RFCOMM）
    var btDevices by remember { mutableStateOf<List<BtPeer>>(emptyList()) }
    var btReceiving by remember { mutableStateOf(false) }
    var btSendingAddr by remember { mutableStateOf("") }
    var btLocalName by remember { mutableStateOf("") }
    var btSupported by remember { mutableStateOf(BluetoothRelayChannel.isSupported(context)) }
    var btEnabled by remember { mutableStateOf(BluetoothRelayChannel.isEnabled(context)) }

    // NFC（HCE + ReaderMode + NDEF）
    var nfcOn by remember { mutableStateOf(false) }
    var nfcWriting by remember { mutableStateOf(false) }
    var nfcStarting by remember { mutableStateOf(false) }
    var nfcStatus by remember { mutableStateOf("") }
    var nfcSupported by remember { mutableStateOf(NfcRelayChannel.isSupported(context)) }
    var nfcEnabled by remember { mutableStateOf(NfcRelayChannel.isEnabled(context)) }
    var nfcPendingMessage by remember { mutableStateOf<NdefMessage?>(null) }

    // 页面级接收任务句柄：离开接力页时主动取消并关闭监听，避免旧任务占用固定端口或静默接收。
    var p2pHostJob by remember { mutableStateOf<Job?>(null) }
    var wifiHostJob by remember { mutableStateOf<Job?>(null) }
    var btReceiveJob by remember { mutableStateOf<Job?>(null) }

    // 四通道互斥：任意一个通道处于选中/接收/搜索/发送/NFC 就绪状态时，其他三个通道不可点击。
    fun currentRelayChannel(): String = when {
        p2pHosting || p2pSearching || p2pSendingAddr.isNotEmpty() -> "p2p"
        wifiHosting || wifiSearching || wifiSending -> "wifi"
        btReceiving || btSendingAddr.isNotEmpty() -> "bt"
        nfcOn || nfcWriting || nfcStarting -> "nfc"
        else -> ""
    }

    fun blockIfOtherChannel(channel: String): Boolean {
        val active = currentRelayChannel()
        if (active.isEmpty() || active == channel) return false
        val label = when (active) {
            "p2p" -> t(R.string.relay_wi_fi_direct)
            "wifi" -> t(R.string.relay_same_wi_fi_lan)
            "bt" -> t(R.string.relay_bluetooth)
            else -> t(R.string.relay_nfc)
        }
        toast(t(R.string.relay_channel_0_is_in_use_finish_it_before_sel, label))
        return true
    }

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
            toast(t(R.string.relay_turn_on_system_location_services_to_disc))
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

    suspend fun refreshLogs() {
        logs = RelayService.loadLogs()
    }

    suspend fun refreshPackageInfo() {
        val pkg = RelayService.loadPackage()
        if (pkg == null) {
            packageInfo = ""
            return
        }
        val percent = Math.round(pkg.byteSize.toDouble() / RELAY_LIMIT_BYTES * 100)
        packageInfo = if (pkg.trimmed) {
            t(R.string.relay_relay_package_0_notes_1_b_over_100kb_ful, pkg.noteCount.toString(), pkg.byteSize.toString())
        } else {
            t(R.string.relay_relay_package_0_notes_1_b_2_of_100kb, pkg.noteCount.toString(), pkg.byteSize.toString(), percent.toString())
        }
    }

    fun refreshBluetoothInfo() {
        try {
            val supported = BluetoothRelayChannel.isSupported(context)
            btSupported = supported
            val enabled = supported && BluetoothRelayChannel.isEnabled(context)
            btEnabled = enabled
            if (!enabled) {
                btLocalName = ""
                btDevices = emptyList()
                return
            }
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                btLocalName = ""
                btDevices = emptyList()
                return
            }
            btLocalName = BluetoothRelayChannel.localName(context)
            btDevices = BluetoothRelayChannel.bondedDevices(context)
        } catch (e: Exception) {
            btLocalName = ""
            btDevices = emptyList()
        }
    }

    fun refreshChannelState() {
        p2pSupported = WifiDirectRelayChannel.isSupported(context)
        refreshBluetoothInfo()
        val supported = NfcRelayChannel.isSupported(context)
        val enabled = NfcRelayChannel.isEnabled(context)
        nfcSupported = supported
        nfcEnabled = enabled
        if (nfcOn && !enabled) {
            val activity = context.findActivity()
            if (activity != null) NfcRelayChannel.disableReader(activity)
            NfcRelayChannel.disableHce()
            nfcOn = false
            nfcWriting = false
            nfcPendingMessage = null
            nfcStatus = t(R.string.relay_nfc_disabled)
        }
    }

    fun handleNfcIncoming(incoming: String) {
        vm.viewModelScope.launch {
            val ok = vm.applyIncomingRelayJson(incoming, RelayChannel.NFC)
            if (ok) {
                nfcStatus = vm.relayStatus.value.ifEmpty { t(R.string.relay_relay_package_read_via_nfc) }
                toast(nfcStatus)
                refreshLogs()
                refreshPackageInfo()
            }
        }
    }

    fun finishNfcWrite(msg: String) {
        nfcWriting = false
        nfcPendingMessage = null
        nfcOn = false
        nfcStatus = msg
        toast(msg)
    }

    fun rearmNfcModes() {
        val activity = context.findActivity() ?: return
        if (!NfcRelayChannel.isSupported(context) || !NfcRelayChannel.isEnabled(context)) return
        if (nfcWriting) {
            val pending = nfcPendingMessage ?: return
            val ok = NfcRelayChannel.enableWriter(activity, pending) { _, msg ->
                vm.viewModelScope.launch { finishNfcWrite(msg) }
            }
            if (!ok) {
                nfcWriting = false
                nfcPendingMessage = null
            }
        } else if (nfcOn) {
            NfcRelayChannel.enableReader(activity) { incoming -> handleNfcIncoming(incoming) }
        }
    }

    suspend fun ensureRelayPackage(): RelayPackage? {
        if (vm.sessions.value.isEmpty()) {
            toast(t(R.string.relay_no_sessions_on_this_device_cannot_send_r))
            return null
        }
        val active = vm.sessions.value.firstOrNull { it.id == vm.activeId.value } ?: vm.sessions.value.firstOrNull()
        val baseSessions = vm.sessions.value
        val activeIdSnapshot = vm.activeId.value
        val (currentJson, currentChecksum) = withContext(Dispatchers.Default) {
            val json = if (active != null) SessionStore.encode(listOf(active)) else "[]"
            json to RelayService.checksumOf(json)
        }
        val existing = RelayService.loadPackage()
        if (existing != null && existing.sessionId == (active?.id ?: "") && existing.checksum == currentChecksum) {
            return existing
        }
        // 当前会话内容已变化或旧包过期：在后台重新打包，避免主线程编码大 JSON。
        val pkg = withContext(Dispatchers.Default) { RelayService.build(baseSessions, activeIdSnapshot, vm.notesOffset.toLong()) }
        if (!RelayService.savePackage(pkg)) {
            toast(t(R.string.relay_failed_to_start_relay_please_try_again_l))
            return null
        }
        refreshPackageInfo()
        return pkg
    }

    // JSON 文件导出 / 导入
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            vm.viewModelScope.launch {
                try {
                    val pkg = RelayService.loadPackage() ?: ensureRelayPackage() ?: return@launch
                    val text = RelayService.toJson(pkg)
                    withContext(Dispatchers.IO) {
                        val out = context.contentResolver.openOutputStream(uri)
                            ?: throw IllegalStateException(t(R.string.relay_unable_to_open_output_stream))
                        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    }
                    toast(t(R.string.relay_relay_package_exported_as_json))
                    RelayService.appendLog(
                        RelayLogItem(
                            RelayService.formatTime(System.currentTimeMillis()), localName, t(R.string.relay_file),
                            RelayLogMode.SEND, pkg.noteCount, pkg.byteSize, RelayLogResult.PACKED, RelayChannel.FILE
                        )
                    )
                    refreshLogs()
                } catch (e: Exception) {
                    toast(t(R.string.relay_export_failed) + (e.message ?: ""))
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.viewModelScope.launch {
                try {
                    val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.flownote.learning.model.DeviceService.readUriTextLimited(
                            context, uri.toString(), 2 * 1024 * 1024
                        )
                    }
                    if (text.isNullOrBlank()) {
                        toast(t(R.string.aicapability_failed_to_read_file))
                        return@launch
                    }
                    val ok = vm.applyIncomingRelayJson(text, RelayChannel.FILE)
                    refreshLogs()
                    refreshPackageInfo()
                    toast(
                        if (ok) vm.relayStatus.value.ifEmpty { t(R.string.relay_relay_package_restored_from_the_json_fil) }
                        else t(R.string.relay_import_failed) + t(R.string.app_relay_package_data_is_corrupted_and_cann)
                    )
                } catch (e: Exception) {
                    toast(t(R.string.relay_import_failed) + (e.message ?: ""))
                }
            }
        }
    }

    LaunchedEffect(rev, dataRev, relayStatus) {
        refreshLogs()
        refreshPackageInfo()
    }

    LaunchedEffect(Unit) {
        refreshChannelState()
    }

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
        }
        onDispose {
            lifecycle.removeObserver(observer)
            try {
                context.unregisterReceiver(channelReceiver)
            } catch (e: Exception) {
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
        }
    }

    fun startRelay() {
        if (relayBusy) return
        if (vm.sessions.value.isEmpty()) {
            toast(t(R.string.relay_no_sessions_on_this_device_cannot_send_r))
            return
        }
        relayBusy = true
        vm.viewModelScope.launch {
            try {
                val baseSessions = vm.sessions.value
                val activeIdSnapshot = vm.activeId.value
                val pkg = withContext(Dispatchers.Default) { RelayService.build(baseSessions, activeIdSnapshot, vm.notesOffset.toLong()) }
                val saved = RelayService.savePackage(pkg)
                if (!saved) {
                    toast(t(R.string.relay_failed_to_start_relay_please_try_again_l))
                    return@launch
                }
                val status = if (pkg.trimmed) {
                    t(R.string.relay_packed_receivable_locally_notes_over_100)
                } else {
                    t(R.string.relay_relay_package_ready_it_falls_back_to_the)
                }
                vm.updateRelayStatus(status)
                vm.updateContinueDevice("")
                RelayService.appendLog(
                    RelayLogItem(
                        RelayService.formatTime(System.currentTimeMillis()), localName, t(R.string.app_other_device),
                        RelayLogMode.SEND, pkg.noteCount, pkg.byteSize,
                        if (pkg.trimmed) RelayLogResult.TRIMMED else RelayLogResult.PACKED, RelayChannel.LOCAL
                    )
                )
                refreshLogs()
                refreshPackageInfo()
            } catch (e: Exception) {
                toast(t(R.string.relay_failed_to_start_relay_please_try_again_l))
            } finally {
                relayBusy = false
            }
        }
    }

    fun receiveRelay() {
        if (relayBusy) return
        relayBusy = true
        vm.viewModelScope.launch {
            try {
                val pkg = RelayService.loadPackage()
                if (pkg == null) {
                    toast(t(R.string.relay_send_a_relay_first_or_the_relay_package))
                    return@launch
                }
                var restoredOk = false
                var packageCleared = true
                var syncOk = true
                var saveFailed = false
                try {
                    vm.withRelayLock {
                        val restored = withContext(Dispatchers.Default) { RelayService.restoreSessions(pkg) }
                        if (restored != null && restored.isNotEmpty()) {
                            val baseSessions = vm.sessions.value
                            val merged = withContext(Dispatchers.Default) {
                                RelayService.mergeSessions(baseSessions, restored, localName)
                            }
                            val saved = SessionStore.save(merged)
                            if (!saved) {
                                saveFailed = true
                            } else {
                                vm.updateSessions(merged)
                                syncOk = ConfirmedNoteStore.syncFromSessions(merged)
                                packageCleared = SettingsStore.putString(KEY_RELAY_PACKAGE, "")
                                restoredOk = true
                            }
                        }
                    }
                } catch (e: Exception) {
                    toast(t(R.string.app_relay_package_data_is_corrupted_and_cann))
                    return@launch
                }
                if (saveFailed) {
                    vm.updateRelayStatus(t(R.string.app_receive_failed_failed_to_save_locally_pl))
                    toast(t(R.string.app_receive_failed_failed_to_save_locally_pl))
                    return@launch
                }
                if (RelayService.hasSession(vm.sessions.value, pkg.sessionId)) vm.updateActiveId(pkg.sessionId)
                if (pkg.scrollOffset > 0) vm.applyPendingScroll(pkg.scrollOffset.toInt())
                vm.updateContinueDevice(t(R.string.app_continued_on_0, localName))
                val status = when {
                    restoredOk && packageCleared && !syncOk -> t(R.string.app_notes_restored_but_syncing_the_confirmed)
                    restoredOk && packageCleared -> t(R.string.relay_restored_2) + pkg.noteCount + t(R.string.capture_notes)
                    restoredOk -> t(R.string.relay_restored_0_notes_but_failed_to_clear_the, pkg.noteCount.toString())
                    else -> t(R.string.relay_only_session_id_restored_relay_package_h)
                }
                vm.updateRelayStatus(status)
                RelayService.appendLog(
                    RelayLogItem(
                        RelayService.formatTime(System.currentTimeMillis()), t(R.string.relay_this_device), localName,
                        RelayLogMode.RECEIVE, pkg.noteCount, pkg.byteSize,
                        if (restoredOk) RelayLogResult.RESTORED else RelayLogResult.ID_ONLY, RelayChannel.LOCAL
                    )
                )
                refreshLogs()
                refreshPackageInfo()
                vm.refreshReviewWidget()
                toast(status)
            } catch (e: Exception) {
                toast(t(R.string.relay_failed_to_receive_relay_please_try_again))
            } finally {
                relayBusy = false
            }
        }
    }

    fun shareRelay() {
        vm.viewModelScope.launch {
            val pkg = ensureRelayPackage() ?: return@launch
            try {
                val json = RelayService.toJson(pkg)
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
                toast(t(R.string.relay_failed_to_start_relay_please_try_again_l))
            }
        }
    }

    fun exportJson() {
        vm.viewModelScope.launch {
            val pkg = ensureRelayPackage() ?: return@launch
            try {
                exportLauncher.launch("flownote_relay_" + System.currentTimeMillis() + ".json")
            } catch (e: Exception) {
                toast(t(R.string.relay_export_failed) + (e.message ?: ""))
            }
        }
    }

    // ===== Wi-Fi 直连（Wi-Fi Direct）=====
    fun startP2pHost() {
        if (blockIfOtherChannel("p2p")) return
        if (p2pHosting || p2pSearching || p2pSendingAddr.isNotEmpty()) return
        p2pSupported = WifiDirectRelayChannel.isSupported(context)
        if (!p2pSupported) {
            toast(t(R.string.wifidirectrelay_wi_fi_direct_is_not_supported_on_this_de))
            return
        }
        if (!WifiDirectRelayChannel.isWifiEnabled(context)) {
            toast(t(R.string.relaychannel_wi_fi_is_off_connect_to_the_same_wi_fi_o))
            return
        }
        runWithPermissions(wifiRelayPermissions()) {
            p2pHosting = true
            channelStatus = t(R.string.relay_receiving)
            p2pHostJob?.cancel()
            p2pHostJob = vm.viewModelScope.launch {
                try {
                    val res = WifiDirectRelayChannel.hostAndReceive(context, 120000) { status ->
                        vm.viewModelScope.launch { channelStatus = status }
                    }
                    p2pHosting = false
                    channelStatus = res.message
                    if (res.ok) {
                        val ok = vm.applyIncomingRelayJson(res.payload, RelayChannel.WIFI, res.peer)
                        refreshLogs()
                        refreshPackageInfo()
                        toast(if (ok) vm.relayStatus.value.ifEmpty { res.message } else t(R.string.app_relay_package_data_is_corrupted_and_cann))
                    } else if (res.message.isNotBlank() && !res.message.contains(t(R.string.relay_cancelled))) {
                        toast(res.message)
                    }
                } finally {
                    p2pHosting = false
                }
            }
        }
    }

    fun discoverP2p() {
        if (blockIfOtherChannel("p2p")) return
        if (p2pSearching || p2pHosting || p2pSendingAddr.isNotEmpty()) return
        p2pSupported = WifiDirectRelayChannel.isSupported(context)
        if (!p2pSupported) {
            toast(t(R.string.wifidirectrelay_wi_fi_direct_is_not_supported_on_this_de))
            return
        }
        if (!WifiDirectRelayChannel.isWifiEnabled(context)) {
            toast(t(R.string.relaychannel_wi_fi_is_off_connect_to_the_same_wi_fi_o))
            return
        }
        runWithPermissions(wifiRelayPermissions()) {
            p2pSearching = true
            p2pPeers = emptyList()
            channelStatus = t(R.string.relay_searching_for_nearby_devices)
            vm.viewModelScope.launch {
                val peers = WifiDirectRelayChannel.discoverPeers(context, 8000)
                p2pPeers = peers
                p2pSearching = false
                channelStatus = if (peers.isEmpty()) t(R.string.relay_no_wi_fi_direct_devices_found)
                else t(R.string.relay_found_0_devices_tap_to_send, peers.size.toString())
                if (peers.isEmpty()) toast(t(R.string.relay_no_wi_fi_direct_devices_found))
            }
        }
    }

    fun sendP2p(peer: P2pPeer) {
        if (blockIfOtherChannel("p2p")) return
        if (p2pSendingAddr.isNotEmpty() || p2pHosting || p2pSearching) return
        if (!WifiDirectRelayChannel.isWifiEnabled(context)) {
            toast(t(R.string.relaychannel_wi_fi_is_off_connect_to_the_same_wi_fi_o))
            return
        }
        runWithPermissions(wifiRelayPermissions()) {
            vm.viewModelScope.launch {
                p2pSendingAddr = peer.address
                channelStatus = t(R.string.relay_sending)
                try {
                    val pkg = ensureRelayPackage() ?: return@launch
                    val res = WifiDirectRelayChannel.connectAndSend(context, peer.address, peer.name, RelayService.toJson(pkg))
                    channelStatus = res.message
                    toast(res.message)
                    if (res.ok) {
                        RelayService.appendLog(
                            RelayLogItem(
                                RelayService.formatTime(System.currentTimeMillis()), localName,
                                res.peer.ifEmpty { peer.name }, RelayLogMode.SEND, pkg.noteCount, pkg.byteSize,
                                RelayLogResult.PACKED, RelayChannel.WIFI
                            )
                        )
                        refreshLogs()
                    }
                } finally {
                    p2pSendingAddr = ""
                }
            }
        }
    }

    // ===== 同一 Wi-Fi 局域网（NSD + TCP）=====
    fun startWifiHost() {
        if (blockIfOtherChannel("wifi")) return
        if (wifiHosting || wifiSearching || wifiSending) return
        runWithPermissions(wifiRelayPermissions()) {
            wifiHosting = true
            channelStatus = t(R.string.relay_receiving)
            wifiHostJob?.cancel()
            wifiHostJob = vm.viewModelScope.launch {
                try {
                    val res = WifiRelayChannel.hostAndReceive(context, 120000) { status ->
                        vm.viewModelScope.launch { channelStatus = status }
                    }
                    wifiHosting = false
                    channelStatus = res.message
                    if (res.ok) {
                        val ok = vm.applyIncomingRelayJson(res.payload, RelayChannel.WIFI, res.peer)
                        refreshLogs()
                        refreshPackageInfo()
                        toast(if (ok) vm.relayStatus.value.ifEmpty { res.message } else t(R.string.app_relay_package_data_is_corrupted_and_cann))
                    } else if (res.message.isNotBlank() && !res.message.contains(t(R.string.relay_cancelled))) {
                        toast(res.message)
                    }
                } finally {
                    wifiHosting = false
                }
            }
        }
    }

    fun discoverWifi() {
        if (blockIfOtherChannel("wifi")) return
        if (wifiSearching || wifiHosting || wifiSending) return
        runWithPermissions(wifiRelayPermissions()) {
            wifiSearching = true
            wifiPeers = emptyList()
            channelStatus = t(R.string.relay_searching_for_hosts_on_the_same_wi_fi)
            vm.viewModelScope.launch {
                val peers = WifiRelayChannel.discoverHosts(context, 6000)
                wifiPeers = peers
                wifiSearching = false
                channelStatus = if (peers.isEmpty()) t(R.string.relay_no_wi_fi_host_found)
                else t(R.string.relay_found_0_hosts_tap_to_send, peers.size.toString())
                if (peers.isEmpty()) toast(t(R.string.relay_no_wi_fi_host_found))
            }
        }
    }

    fun sendWifi(peer: WifiPeer) {
        if (blockIfOtherChannel("wifi")) return
        if (wifiSending || wifiHosting || wifiSearching) return
        runWithPermissions(wifiRelayPermissions()) {
            vm.viewModelScope.launch {
                wifiSending = true
                channelStatus = t(R.string.relay_sending_via_wi_fi)
                try {
                    val pkg = ensureRelayPackage() ?: return@launch
                    val res = WifiRelayChannel.sendTo(context, peer, RelayService.toJson(pkg))
                    channelStatus = res.message
                    toast(res.message)
                    if (res.ok) {
                        RelayService.appendLog(
                            RelayLogItem(
                                RelayService.formatTime(System.currentTimeMillis()), localName, peer.name,
                                RelayLogMode.SEND, pkg.noteCount, pkg.byteSize, RelayLogResult.PACKED, RelayChannel.WIFI
                            )
                        )
                        refreshLogs()
                    }
                } finally {
                    wifiSending = false
                }
            }
        }
    }

    // ===== 蓝牙（RFCOMM）=====
    fun startBtReceive() {
        if (blockIfOtherChannel("bt")) return
        if (btReceiving) return
        runWithPermissions(bluetoothRelayPermissions()) {
            btReceiving = true
            channelStatus = t(R.string.relay_receiving)
            btReceiveJob?.cancel()
            btReceiveJob = vm.viewModelScope.launch {
                try {
                    val res = BluetoothRelayChannel.listenAndReceive(context, 120000) { status ->
                        vm.viewModelScope.launch { channelStatus = status }
                    }
                    btReceiving = false
                    channelStatus = res.message
                    if (res.ok) {
                        val ok = vm.applyIncomingRelayJson(res.payload, RelayChannel.BLUETOOTH, res.peer)
                        refreshLogs()
                        refreshPackageInfo()
                        toast(if (ok) vm.relayStatus.value.ifEmpty { res.message } else t(R.string.app_relay_package_data_is_corrupted_and_cann))
                    } else if (res.message.isNotBlank() && !res.message.contains(t(R.string.relay_cancelled))) {
                        toast(res.message)
                    }
                } finally {
                    btReceiving = false
                }
            }
        }
    }

    fun sendBt(peer: BtPeer) {
        if (blockIfOtherChannel("bt")) return
        if (btSendingAddr.isNotEmpty()) return
        runWithPermissions(bluetoothRelayPermissions()) {
            vm.viewModelScope.launch {
                btSendingAddr = peer.address
                channelStatus = t(R.string.relay_sending_via_bluetooth)
                try {
                    val pkg = ensureRelayPackage() ?: return@launch
                    val res = BluetoothRelayChannel.connectAndSend(context, peer.address, RelayService.toJson(pkg))
                    channelStatus = res.message
                    toast(res.message)
                    if (res.ok) {
                        RelayService.appendLog(
                            RelayLogItem(
                                RelayService.formatTime(System.currentTimeMillis()), localName,
                                res.peer.ifEmpty { peer.name }, RelayLogMode.SEND, pkg.noteCount, pkg.byteSize,
                                RelayLogResult.PACKED, RelayChannel.BLUETOOTH
                            )
                        )
                        refreshLogs()
                    }
                } finally {
                    btSendingAddr = ""
                }
            }
        }
    }

    // ===== NFC（HCE + ReaderMode / NDEF 标签）=====
    fun toggleNfc() {
        val activity = context.findActivity()
        if (activity == null) {
            toast(t(R.string.relay_page_context_unavailable_please_try_agai))
            return
        }
        if (nfcOn) {
            NfcRelayChannel.disableReader(activity)
            NfcRelayChannel.disableHce()
            nfcOn = false
            nfcWriting = false
            nfcPendingMessage = null
            nfcStatus = t(R.string.relay_nfc_disabled)
            return
        }
        if (blockIfOtherChannel("nfc")) return
        nfcSupported = NfcRelayChannel.isSupported(context)
        nfcEnabled = NfcRelayChannel.isEnabled(context)
        if (!nfcSupported) {
            toast(t(R.string.relay_nfc_is_not_supported_on_this_device))
            return
        }
        if (!nfcEnabled) {
            toast(t(R.string.relay_nfc_is_off_enable_nfc_in_system_settings))
            return
        }
        nfcStarting = true
        vm.viewModelScope.launch {
            try {
                val pkg = ensureRelayPackage()
                if (pkg == null) {
                    toast(t(R.string.relay_start_a_relay_first_then_enable_nfc_tap))
                    return@launch
                }
                val full = RelayService.toJson(pkg)
                val payload = NfcRelayChannel.payloadForPackage(pkg)
                val truncated = RelayService.byteSize(payload) < RelayService.byteSize(full)
                NfcRelayChannel.enableHce(payload)
                val readerOk = NfcRelayChannel.enableReader(activity) { incoming -> handleNfcIncoming(incoming) }
                if (readerOk) {
                    nfcOn = true
                    nfcWriting = false
                    nfcStatus = if (truncated) t(R.string.relay_nfc_carries_session_index_only_use_wi_fi)
                    else t(R.string.relay_nfc_tap_is_ready_hold_two_devices_back_t)
                } else {
                    NfcRelayChannel.disableHce()
                    toast(t(R.string.relay_nfc_is_not_supported_on_this_device))
                }
            } finally {
                nfcStarting = false
            }
        }
    }

    fun writeNfcTag() {
        val activity = context.findActivity()
        if (activity == null) {
            toast(t(R.string.relay_page_context_unavailable_please_try_agai))
            return
        }
        if (blockIfOtherChannel("nfc")) return
        nfcSupported = NfcRelayChannel.isSupported(context)
        nfcEnabled = NfcRelayChannel.isEnabled(context)
        if (!nfcSupported) {
            toast(t(R.string.relay_nfc_is_not_supported_on_this_device))
            return
        }
        if (!nfcEnabled) {
            toast(t(R.string.relay_nfc_is_off_enable_nfc_in_system_settings))
            return
        }
        vm.viewModelScope.launch {
            val pkg = ensureRelayPackage() ?: return@launch
            val payload = NfcRelayChannel.payloadForPackage(pkg)
            val message = NfcRelayChannel.buildNdefMessage(payload)
            if (message == null) {
                toast(t(R.string.relay_nfc_carries_session_index_only_use_wi_fi))
                return@launch
            }
            // 写入标签前先关闭 HCE 载荷，避免 UI 已进入写标签状态但旧载荷仍可被读取。
            NfcRelayChannel.disableHce()
            nfcPendingMessage = message
            val ok = NfcRelayChannel.enableWriter(activity, message) { _, msg ->
                vm.viewModelScope.launch { finishNfcWrite(msg) }
            }
            if (ok) {
                nfcWriting = true
                nfcOn = false
                nfcStatus = t(R.string.relay_waiting_for_an_nfc_tag_to_write)
            } else {
                nfcPendingMessage = null
                toast(t(R.string.relay_nfc_is_not_supported_on_this_device))
            }
        }
    }

    val activeRelayChannel = when {
        p2pHosting || p2pSearching || p2pSendingAddr.isNotEmpty() -> "p2p"
        wifiHosting || wifiSearching || wifiSending -> "wifi"
        btReceiving || btSendingAddr.isNotEmpty() -> "bt"
        nfcOn || nfcWriting || nfcStarting -> "nfc"
        else -> ""
    }
    fun otherChannelActive(channel: String): Boolean = activeRelayChannel.isNotEmpty() && activeRelayChannel != channel

    Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = screenTopPadding(), bottom = screenBottomPadding())
        ) {
            // 当前任务卡
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    TagChip(
                        if (currentSession.course.isNotEmpty()) currentSession.course else t(R.string.relay_current_session),
                        c.primary, c.primaryLight, Modifier.padding(end = 8.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    if (continueDevice.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = c.success,
                            modifier = Modifier.padding(end = 4.dp).width(14.dp).height(14.dp)
                        )
                        Text(continueDevice, style = MaterialTheme.typography.labelSmall, color = c.success)
                    }
                }
                Text(currentSession.title, style = MaterialTheme.typography.titleLarge, color = c.text, modifier = Modifier.fillMaxWidth())
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(t(R.string.relay_notes) + currentSession.noteCount(), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    Text(" · ", style = MaterialTheme.typography.bodySmall, color = c.textHint)
                    Text(t(R.string.relay_doubts) + currentSession.doubtCount(), style = MaterialTheme.typography.bodySmall, color = c.warning)
                }
                Text(
                    t(R.string.relay_from_the_content_selected_in_notes),
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textHint,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                )
            }
            Spacer(Modifier.height(12.dp))

            AnimatedVisibility(
                visible = continueDevice.isNotEmpty() || relayStatus.isNotEmpty() || packageInfo.isNotEmpty(),
                enter = expandVertically(animationSpec = MaterialTheme.motionScheme.fastSpatialSpec()) +
                    fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.fastSpatialSpec()) +
                    fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased).background(c.primaryLight).padding(14.dp)
                    ) {
                        if (relayStatus.isNotEmpty()) {
                            Text(relayStatus, style = MaterialTheme.typography.bodyMedium, color = c.primary, modifier = Modifier.fillMaxWidth())
                        }
                        if (packageInfo.isNotEmpty()) {
                            Text(packageInfo, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                    }
                }
            }

            // ===== 多通道接力（直接替换原来的发起/接收按钮）=====
            CardBox {
                Text(t(R.string.relay_multi_channel_relay), style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = c.text)
                Text(
                    t(R.string.relay_pick_or_discover_nearby_devices_phone_ta),
                    style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp)
                )
                Text(
                    t(R.string.relay_start_receiving_first_then_discover_and),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                )

                // Wi-Fi 直连（Wi-Fi Direct）
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased).background(c.inputBg).padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TagChip("Wi-Fi Direct", c.onPrimary, c.primary)
                        Text(
                            t(R.string.relay_wi_fi_direct_no_router_needed), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    if (!p2pSupported) {
                        Text(t(R.string.wifidirectrelay_wi_fi_direct_is_not_supported_on_this_de), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            val p2pBusy = p2pHosting || p2pSearching || p2pSendingAddr.isNotEmpty() || otherChannelActive("p2p")
                            FlowButton(
                                t(R.string.relay_wi_fi_direct_receive), { startP2pHost() }, modifier = Modifier.weight(1f),
                                height = 42.dp, fontSize = 11, enabled = !p2pBusy,
                                bg = if (p2pHosting) c.primaryLight else c.card,
                                fg = if (p2pHosting) c.primary else c.textSecondary, borderColor = c.divider
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowButton(
                                t(R.string.relay_wi_fi_direct_send), { discoverP2p() }, modifier = Modifier.weight(1f),
                                height = 42.dp, fontSize = 11, enabled = !p2pBusy,
                                bg = c.primaryLight, fg = c.onPrimaryLight
                            )
                        }
                        if (p2pHosting || p2pSearching) {
                            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SmallLoading(size = 16.dp)
                                    Text(
                                        if (p2pHosting) t(R.string.relay_waiting) else t(R.string.relay_searching),
                                        style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(start = 8.dp)
                                    )
                                }
                                FlowWavyProgress(
                                    progress = null,
                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                    color = c.primary,
                                    trackColor = c.card
                                )
                            }
                        }
                        AnimatedPlacementColumn(items = p2pPeers, keyOf = { it.address }) { peer ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(peer.name, style = MaterialTheme.typography.bodySmall, color = c.text)
                                    Text(peer.address, style = MaterialTheme.typography.labelSmall, color = c.textHint)
                                }
                                FlowButton(
                                    if (p2pSendingAddr == peer.address) t(R.string.relay_sending) else t(R.string.relay_send),
                                    { sendP2p(peer) }, height = 34.dp, fontSize = 11,
                                    enabled = p2pSendingAddr.isEmpty() && !p2pHosting && !p2pSearching && !otherChannelActive("p2p")
                                )
                            }
                        }
                    }
                }

                // 同一 Wi-Fi 局域网（NSD + TCP）
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased).background(c.inputBg).padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TagChip(t(R.string.relay_wi_fi), c.onPrimaryLight, c.primaryLight)
                        Text(
                            t(R.string.relay_same_wi_fi_lan), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        val wifiBusy = wifiHosting || wifiSearching || wifiSending || otherChannelActive("wifi")
                        FlowButton(
                            t(R.string.relay_wi_fi_receive_host), { startWifiHost() }, modifier = Modifier.weight(1f),
                            height = 42.dp, fontSize = 11, enabled = !wifiBusy,
                            bg = if (wifiHosting) c.primaryLight else c.card,
                            fg = if (wifiHosting) c.primary else c.textSecondary, borderColor = c.divider
                        )
                        Spacer(Modifier.width(8.dp))
                        FlowButton(
                            t(R.string.relay_wi_fi_send_discover_host), { discoverWifi() }, modifier = Modifier.weight(1f),
                            height = 42.dp, fontSize = 11, enabled = !wifiBusy,
                            bg = c.primaryLight, fg = c.onPrimaryLight
                        )
                    }
                    if (wifiHosting || wifiSearching || wifiSending) {
                        Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SmallLoading(size = 16.dp)
                                Text(
                                    if (wifiHosting) t(R.string.relay_waiting) else if (wifiSearching) t(R.string.relay_searching) else t(R.string.relay_sending),
                                    style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                            FlowWavyProgress(
                                progress = null,
                                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                color = c.primary,
                                trackColor = c.card
                            )
                        }
                    }
                    AnimatedPlacementColumn(items = wifiPeers, keyOf = { it.host + ":" + it.port }) { peer ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(peer.name, style = MaterialTheme.typography.bodySmall, color = c.text)
                                Text(peer.host + ":" + peer.port, style = MaterialTheme.typography.labelSmall, color = c.textHint)
                            }
                            FlowButton(
                                t(R.string.relay_send), { sendWifi(peer) }, height = 34.dp, fontSize = 11,
                                enabled = !wifiSending && !wifiHosting && !wifiSearching && !otherChannelActive("wifi")
                            )
                        }
                    }
                }

                // 蓝牙（RFCOMM）
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased).background(c.inputBg).padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TagChip(t(R.string.relay_bluetooth), c.onPrimaryLight, c.primaryLight)
                        Text(
                            t(R.string.relay_paired_devices_direct), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    if (!btSupported) {
                        Text(t(R.string.relaychannel_bluetooth_is_not_supported_on_this_devic), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp))
                    } else if (!btEnabled) {
                        Text(t(R.string.relaychannel_bluetooth_is_off_enable_bluetooth_first), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        if (btLocalName.isNotEmpty()) {
                            Text(t(R.string.relay_local_bluetooth_name_0, btLocalName), style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            FlowButton(
                                t(R.string.relay_bluetooth_receive_wait), { startBtReceive() }, modifier = Modifier.weight(1f),
                                height = 42.dp, fontSize = 11, enabled = !btReceiving && !otherChannelActive("bt"),
                                bg = if (btReceiving) c.primaryLight else c.card,
                                fg = if (btReceiving) c.primary else c.textSecondary, borderColor = c.divider
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowButton(
                                t(R.string.relay_refresh_devices), { runWithPermissions(bluetoothRelayPermissions()) { refreshBluetoothInfo() } },
                                modifier = Modifier.weight(1f), height = 42.dp, fontSize = 11,
                                enabled = !otherChannelActive("bt"),
                                bg = c.primaryLight, fg = c.onPrimaryLight
                            )
                        }
                        if (btReceiving) {
                            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SmallLoading(size = 16.dp)
                                    Text(t(R.string.relay_waiting), style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(start = 8.dp))
                                }
                                FlowWavyProgress(
                                    progress = null,
                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                    color = c.primary,
                                    trackColor = c.card
                                )
                            }
                        }
                        if (btDevices.isEmpty()) {
                            Text(
                                t(R.string.relay_no_paired_bluetooth_devices_pair_them_in),
                                style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp)
                            )
                        } else {
                            AnimatedPlacementColumn(items = btDevices, keyOf = { it.address }) { device ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(device.name, style = MaterialTheme.typography.bodySmall, color = c.text)
                                        Text(device.address, style = MaterialTheme.typography.labelSmall, color = c.textHint)
                                    }
                                    FlowButton(
                                        if (btSendingAddr == device.address) t(R.string.relay_sending) else t(R.string.relay_send),
                                        { sendBt(device) }, height = 34.dp, fontSize = 11,
                                        enabled = btSendingAddr.isEmpty() && !otherChannelActive("bt")
                                    )
                                }
                            }
                        }
                    }
                }

                // NFC（HCE + ReaderMode + NDEF 标签）
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased).background(c.inputBg).padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TagChip("NFC", c.onPrimaryLight, c.primaryLight)
                        Text(
                            t(R.string.relay_tap_tags), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    if (!nfcSupported) {
                        Text(t(R.string.relay_nfc_is_not_supported_on_this_device), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp))
                    } else if (!nfcEnabled) {
                        Text(t(R.string.relay_nfc_is_off_enable_nfc_in_system_settings), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            FlowButton(
                                if (nfcOn) t(R.string.relay_disable_nfc_tap) else t(R.string.relay_enable_nfc_tap), { toggleNfc() },
                                modifier = Modifier.weight(1f), height = 42.dp, fontSize = 11,
                                bg = if (nfcOn) c.primary else c.card, fg = if (nfcOn) c.onPrimary else c.textSecondary,
                                borderColor = if (nfcOn) c.primary else c.divider,
                                enabled = !otherChannelActive("nfc")
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowButton(
                                if (nfcWriting) t(R.string.relay_waiting_for_an_nfc_tag_to_write) else t(R.string.relay_write_nfc_tag), { writeNfcTag() },
                                modifier = Modifier.weight(1f), height = 42.dp, fontSize = 11,
                                bg = c.primaryLight, fg = c.onPrimaryLight,
                                enabled = !nfcWriting && !otherChannelActive("nfc")
                            )
                        }
                    }
                    if (nfcStatus.isNotEmpty()) {
                        Text(nfcStatus, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 8.dp))
                    }
                    if (nfcWriting) {
                        FlowWavyProgress(
                            progress = null,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            color = c.primary,
                            trackColor = c.card
                        )
                    }
                }

                if (channelStatus.isNotEmpty()) {
                    Text(
                        t(R.string.relay_channel) + "：" + channelStatus,
                        style = MaterialTheme.typography.bodySmall, color = c.accent, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            // 分享 / 导出 / 导入（自动打包当前会话）
            FlowButton(
                t(R.string.relay_share_relay_package), { shareRelay() }, modifier = Modifier.fillMaxWidth(), height = 44.dp, fontSize = 13, bold = true,
                bg = c.card, fg = c.primary, borderColor = c.divider, icon = Icons.Rounded.Share, iconSize = 16.dp
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                FlowButton(
                    t(R.string.relay_export_json_file), { exportJson() }, modifier = Modifier.weight(1f), height = 44.dp, fontSize = 13, bold = true,
                    bg = c.primaryLight, fg = c.onPrimaryLight, icon = Icons.Rounded.Upload, iconSize = 16.dp
                )
                Spacer(Modifier.width(8.dp))
                FlowButton(
                    t(R.string.relay_import_json_file), { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier.weight(1f), height = 44.dp, fontSize = 13, bold = true,
                    bg = c.accentLight, fg = c.onAccentLight, icon = Icons.Rounded.Download, iconSize = 16.dp
                )
            }
            Spacer(Modifier.height(12.dp))

            if (logs.isNotEmpty()) {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Text(t(R.string.relay_relay_history), style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.weight(1f))
                        if (logs.size > 3) {
                            FlowButton(
                                if (showAllLogs) t(R.string.apppanels_collapse) else t(R.string.relay_all) + logs.size + t(R.string.edgeskill_items),
                                { showAllLogs = !showAllLogs }, bg = c.primaryLight, fg = c.onPrimaryLight,
                                height = 32.dp, horizontalPadding = 10.dp
                            )
                        }
                    }
                    for ((index, item) in logs.withIndex()) {
                        AnimatedVisibility(
                            visible = showAllLogs || index < 3,
                            enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                                fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                            exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                                fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
                        ) {
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .combinedClickable(
                                            onClick = {},
                                            onLongClick = { logDeleteTarget = item },
                                            onClickLabel = t(R.string.relay_view_relay_log),
                                            onLongClickLabel = t(R.string.relay_delete_relay_log),
                                            role = androidx.compose.ui.semantics.Role.Button
                                        )
                                        .padding(vertical = 7.dp)
                                ) {
                                    TagChip(
                                        RelayService.logModeLabel(item.mode),
                                        if (RelayService.isReceiveLog(item.mode)) c.onPrimary else c.onAccent,
                                        if (RelayService.isReceiveLog(item.mode)) c.primary else c.accent
                                    )
                                    if (item.channel != RelayChannel.LOCAL) {
                                        TagChip(
                                            RelayService.logChannelLabel(item.channel), c.onAccentLight, c.accentLight,
                                            Modifier.padding(start = 6.dp)
                                        )
                                    }
                                    Text(
                                        displayDevice(item.from) + " → " + displayDevice(item.to) +
                                            " · " + item.noteCount + t(R.string.edgeskill_items) + " · " + item.byteSize + "B",
                                        style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(start = 8.dp).weight(1f)
                                    )
                                    Text(item.time, style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(start = 6.dp))
                                }
                                FlowDivider(color = c.divider.copy(alpha = 0.5f))
                            }
                        }
                    }
                    if (logs.isNotEmpty()) {
                        Text(
                            t(R.string.relay_long_press_an_entry_to_delete_it_transfe),
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textHint,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                        )
                    }
                }
            }
        }
    }

    logDeleteTarget?.let { target ->
        FlowDialog(
            title = t(R.string.relay_delete_relay_log),
            message = t(R.string.relay_this_only_deletes_this_log_entry_and_wil),
            confirmText = t(R.string.capture_delete),
            onConfirm = {
                logDeleteTarget = null
                val index = logs.indexOf(target)
                if (index >= 0) {
                    vm.viewModelScope.launch {
                        val ok = RelayService.removeLogAt(index)
                        refreshLogs()
                        toast(if (ok) t(R.string.relay_relay_log_deleted) else t(R.string.relay_delete_failed_please_try_again))
                    }
                }
            },
            onDismiss = { logDeleteTarget = null },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }
}
