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
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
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
import com.flownote.learning.model.StorageService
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
    "", "phone", "tablet", "pc", "default", "2in1" -> t("设备")
    else -> value
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RelayScreen(onGoReview: () -> Unit) {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val sessions = AppState.sessions
    val activeId = AppState.activeId
    val rev = AppState.rev
    val lang = AppState.language
    val continueDevice = AppState.continueDevice
    val relayStatus = AppState.relayStatus
    val localName = remember { AppState.localDeviceName() }

    val currentSession: StudySession = sessions.firstOrNull { it.id == activeId }
        ?: sessions.firstOrNull()
        ?: StudySession("", t("本机暂无会话"), "", 0, "")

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
            "p2p" -> t("Wi-Fi 直连")
            "wifi" -> t("同一 Wi-Fi 局域网")
            "bt" -> t("蓝牙")
            else -> t("NFC")
        }
        toast(t("当前正在使用「{0}」通道，请先结束该通道后再选择其他通道", label))
        return true
    }

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val allGranted = result.isEmpty() || result.values.all { it }
        val action = pendingAction
        pendingAction = null
        if (allGranted) action?.invoke() else toast(t("未获得所需权限"))
    }

    fun runWithPermissions(permissions: Array<String>, action: () -> Unit) {
        // Android 12/12L 的 Wi-Fi 扫描与 Wi-Fi Direct 发现依赖系统定位服务开启
        if (Build.VERSION.SDK_INT <= 32 &&
            permissions.any { it == Manifest.permission.ACCESS_FINE_LOCATION } &&
            !areLocationServicesEnabled(context)
        ) {
            toast(t("请先开启系统定位服务以搜索附近的 Wi-Fi 设备"))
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
            t("接力包 {0} 条 · {1}B（超出 100KB：Wi-Fi 直连/局域网、蓝牙、本机、系统分享与 JSON 文件可传完整内容；NFC 仅传会话索引）", pkg.noteCount.toString(), pkg.byteSize.toString())
        } else {
            t("接力包 {0} 条 · {1}B（占 100KB 的 {2}%）", pkg.noteCount.toString(), pkg.byteSize.toString(), percent.toString())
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
            nfcStatus = t("NFC 已关闭")
        }
    }

    fun handleNfcIncoming(incoming: String) {
        AppState.scope.launch {
            val ok = AppState.applyIncomingRelayJson(incoming, RelayChannel.NFC)
            if (ok) {
                nfcStatus = AppState.relayStatus.ifEmpty { t("NFC 已读取接力包") }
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
                AppState.scope.launch { finishNfcWrite(msg) }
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
        if (AppState.sessions.isEmpty()) {
            toast(t("本机暂无会话，无法发起接力"))
            return null
        }
        val active = AppState.sessions.firstOrNull { it.id == AppState.activeId } ?: AppState.sessions.firstOrNull()
        val baseSessions = AppState.sessions
        val activeIdSnapshot = AppState.activeId
        val (currentJson, currentChecksum) = withContext(Dispatchers.Default) {
            val json = if (active != null) StorageService.encodeSessions(listOf(active)) else "[]"
            json to RelayService.checksumOf(json)
        }
        val existing = RelayService.loadPackage()
        if (existing != null && existing.sessionId == (active?.id ?: "") && existing.checksum == currentChecksum) {
            return existing
        }
        // 当前会话内容已变化或旧包过期：在后台重新打包，避免主线程编码大 JSON。
        val pkg = withContext(Dispatchers.Default) { RelayService.build(baseSessions, activeIdSnapshot) }
        if (!RelayService.savePackage(pkg)) {
            toast(t("发起接力失败，请稍后重试"))
            return null
        }
        refreshPackageInfo()
        return pkg
    }

    // JSON 文件导出 / 导入
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            AppState.scope.launch {
                try {
                    val pkg = RelayService.loadPackage() ?: ensureRelayPackage() ?: return@launch
                    val text = RelayService.toJson(pkg)
                    withContext(Dispatchers.IO) {
                        val out = context.contentResolver.openOutputStream(uri)
                            ?: throw IllegalStateException(t("无法打开输出流"))
                        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    }
                    toast(t("已导出接力包 JSON 文件"))
                    RelayService.appendLog(
                        RelayLogItem(
                            RelayService.formatTime(System.currentTimeMillis()), localName, t("文件"),
                            RelayLogMode.SEND, pkg.noteCount, pkg.byteSize, RelayLogResult.PACKED, RelayChannel.FILE
                        )
                    )
                    refreshLogs()
                } catch (e: Exception) {
                    toast(t("导出失败：") + (e.message ?: ""))
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            AppState.scope.launch {
                try {
                    val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.flownote.learning.model.DeviceService.readUriTextLimited(
                            context, uri.toString(), 2 * 1024 * 1024
                        )
                    }
                    if (text.isNullOrBlank()) {
                        toast(t("读取文件失败"))
                        return@launch
                    }
                    val ok = AppState.applyIncomingRelayJson(text, RelayChannel.FILE)
                    refreshLogs()
                    refreshPackageInfo()
                    toast(
                        if (ok) AppState.relayStatus.ifEmpty { t("已从 JSON 文件恢复接力包") }
                        else t("导入失败：") + t("接力包数据异常，无法恢复，请重新发起接力")
                    )
                } catch (e: Exception) {
                    toast(t("导入失败：") + (e.message ?: ""))
                }
            }
        }
    }

    LaunchedEffect(rev, AppState.dataRev, AppState.relayStatus) {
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
        if (AppState.sessions.isEmpty()) {
            toast(t("本机暂无会话，无法发起接力"))
            return
        }
        relayBusy = true
        AppState.scope.launch {
            try {
                val baseSessions = AppState.sessions
                val activeIdSnapshot = AppState.activeId
                val pkg = withContext(Dispatchers.Default) { RelayService.build(baseSessions, activeIdSnapshot) }
                val saved = RelayService.savePackage(pkg)
                if (!saved) {
                    toast(t("发起接力失败，请稍后重试"))
                    return@launch
                }
                val status = if (pkg.trimmed) {
                    t("已打包（本机可接收）；笔记超 100KB：Wi-Fi 直连/局域网、蓝牙、本机、系统分享与 JSON 文件可传完整内容；NFC 仅传会话索引")
                } else {
                    t("接力包已生成；NFC 载荷超过 16KB 时会自动降级为仅会话索引")
                }
                AppState.updateRelayStatus(status)
                AppState.updateContinueDevice("")
                RelayService.appendLog(
                    RelayLogItem(
                        RelayService.formatTime(System.currentTimeMillis()), localName, t("其他设备"),
                        RelayLogMode.SEND, pkg.noteCount, pkg.byteSize,
                        if (pkg.trimmed) RelayLogResult.TRIMMED else RelayLogResult.PACKED, RelayChannel.LOCAL
                    )
                )
                refreshLogs()
                refreshPackageInfo()
            } catch (e: Exception) {
                toast(t("发起接力失败，请稍后重试"))
            } finally {
                relayBusy = false
            }
        }
    }

    fun receiveRelay() {
        if (relayBusy) return
        relayBusy = true
        AppState.scope.launch {
            try {
                val pkg = RelayService.loadPackage()
                if (pkg == null) {
                    toast(t("请先发起接力，或接力包已过期"))
                    return@launch
                }
                var restoredOk = false
                var packageCleared = true
                var syncOk = true
                var saveFailed = false
                try {
                    AppState.withRelayLock {
                        val restored = withContext(Dispatchers.Default) { RelayService.restoreSessions(pkg) }
                        if (restored != null && restored.isNotEmpty()) {
                            val baseSessions = AppState.sessions
                            val merged = withContext(Dispatchers.Default) {
                                RelayService.mergeSessions(baseSessions, restored, localName)
                            }
                            val saved = StorageService.saveSessionsChecked(merged)
                            if (!saved) {
                                saveFailed = true
                            } else {
                                AppState.updateSessions(merged)
                                syncOk = ConfirmedNoteStore.syncFromSessions(merged)
                                packageCleared = StorageService.putStringChecked(KEY_RELAY_PACKAGE, "")
                                restoredOk = true
                            }
                        }
                    }
                } catch (e: Exception) {
                    toast(t("接力包数据异常，无法恢复，请重新发起接力"))
                    return@launch
                }
                if (saveFailed) {
                    AppState.updateRelayStatus(t("接收失败：保存到本机失败，请稍后重试"))
                    toast(t("接收失败：保存到本机失败，请稍后重试"))
                    return@launch
                }
                if (RelayService.hasSession(AppState.sessions, pkg.sessionId)) AppState.updateActiveId(pkg.sessionId)
                if (pkg.scrollOffset > 0) AppState.applyPendingScroll(pkg.scrollOffset.toInt())
                AppState.updateContinueDevice(t("已在{0}接续", localName))
                val status = when {
                    restoredOk && packageCleared && !syncOk -> t("已恢复笔记，但确认库同步失败，请在笔记页重新确认")
                    restoredOk && packageCleared -> t("已恢复 ") + pkg.noteCount + t(" 条笔记")
                    restoredOk -> t("已恢复 {0} 条笔记，但接力包清除失败，请重新发起接力", pkg.noteCount.toString())
                    else -> t("仅恢复会话标识（接力包未携带完整笔记）")
                }
                AppState.updateRelayStatus(status)
                RelayService.appendLog(
                    RelayLogItem(
                        RelayService.formatTime(System.currentTimeMillis()), t("本机"), localName,
                        RelayLogMode.RECEIVE, pkg.noteCount, pkg.byteSize,
                        if (restoredOk) RelayLogResult.RESTORED else RelayLogResult.ID_ONLY, RelayChannel.LOCAL
                    )
                )
                refreshLogs()
                refreshPackageInfo()
                AppState.refreshReviewWidget()
                toast(status)
            } catch (e: Exception) {
                toast(t("接收接力失败，请稍后重试"))
            } finally {
                relayBusy = false
            }
        }
    }

    fun shareRelay() {
        AppState.scope.launch {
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
                context.startActivity(Intent.createChooser(send, t("分享接力包")))
            } catch (e: Exception) {
                toast(t("发起接力失败，请稍后重试"))
            }
        }
    }

    fun exportJson() {
        AppState.scope.launch {
            val pkg = ensureRelayPackage() ?: return@launch
            try {
                exportLauncher.launch("flownote_relay_" + System.currentTimeMillis() + ".json")
            } catch (e: Exception) {
                toast(t("导出失败：") + (e.message ?: ""))
            }
        }
    }

    // ===== Wi-Fi 直连（Wi-Fi Direct）=====
    fun startP2pHost() {
        if (blockIfOtherChannel("p2p")) return
        if (p2pHosting || p2pSearching || p2pSendingAddr.isNotEmpty()) return
        p2pSupported = WifiDirectRelayChannel.isSupported(context)
        if (!p2pSupported) {
            toast(t("当前设备不支持 Wi-Fi 直连"))
            return
        }
        if (!WifiDirectRelayChannel.isWifiEnabled(context)) {
            toast(t("Wi-Fi 未开启，请先连接同一 Wi-Fi 或开启热点"))
            return
        }
        runWithPermissions(wifiRelayPermissions()) {
            p2pHosting = true
            channelStatus = t("正在接收…")
            p2pHostJob?.cancel()
            p2pHostJob = AppState.scope.launch {
                try {
                    val res = WifiDirectRelayChannel.hostAndReceive(context, 120000) { status ->
                        AppState.scope.launch { channelStatus = status }
                    }
                    p2pHosting = false
                    channelStatus = res.message
                    if (res.ok) {
                        val ok = AppState.applyIncomingRelayJson(res.payload, RelayChannel.WIFI, res.peer)
                        refreshLogs()
                        refreshPackageInfo()
                        toast(if (ok) AppState.relayStatus.ifEmpty { res.message } else t("接力包数据异常，无法恢复，请重新发起接力"))
                    } else if (res.message.isNotBlank() && !res.message.contains(t("已取消"))) {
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
            toast(t("当前设备不支持 Wi-Fi 直连"))
            return
        }
        if (!WifiDirectRelayChannel.isWifiEnabled(context)) {
            toast(t("Wi-Fi 未开启，请先连接同一 Wi-Fi 或开启热点"))
            return
        }
        runWithPermissions(wifiRelayPermissions()) {
            p2pSearching = true
            p2pPeers = emptyList()
            channelStatus = t("正在搜索附近设备…")
            AppState.scope.launch {
                val peers = WifiDirectRelayChannel.discoverPeers(context, 8000)
                p2pPeers = peers
                p2pSearching = false
                channelStatus = if (peers.isEmpty()) t("未发现可用的 Wi-Fi 直连设备")
                else t("已发现 {0} 台设备，点击发送", peers.size.toString())
                if (peers.isEmpty()) toast(t("未发现可用的 Wi-Fi 直连设备"))
            }
        }
    }

    fun sendP2p(peer: P2pPeer) {
        if (blockIfOtherChannel("p2p")) return
        if (p2pSendingAddr.isNotEmpty() || p2pHosting || p2pSearching) return
        if (!WifiDirectRelayChannel.isWifiEnabled(context)) {
            toast(t("Wi-Fi 未开启，请先连接同一 Wi-Fi 或开启热点"))
            return
        }
        runWithPermissions(wifiRelayPermissions()) {
            AppState.scope.launch {
                p2pSendingAddr = peer.address
                channelStatus = t("正在发送…")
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
            channelStatus = t("正在接收…")
            wifiHostJob?.cancel()
            wifiHostJob = AppState.scope.launch {
                try {
                    val res = WifiRelayChannel.hostAndReceive(context, 120000) { status ->
                        AppState.scope.launch { channelStatus = status }
                    }
                    wifiHosting = false
                    channelStatus = res.message
                    if (res.ok) {
                        val ok = AppState.applyIncomingRelayJson(res.payload, RelayChannel.WIFI, res.peer)
                        refreshLogs()
                        refreshPackageInfo()
                        toast(if (ok) AppState.relayStatus.ifEmpty { res.message } else t("接力包数据异常，无法恢复，请重新发起接力"))
                    } else if (res.message.isNotBlank() && !res.message.contains(t("已取消"))) {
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
            channelStatus = t("正在搜索同一 Wi-Fi 下的主机…")
            AppState.scope.launch {
                val peers = WifiRelayChannel.discoverHosts(context, 6000)
                wifiPeers = peers
                wifiSearching = false
                channelStatus = if (peers.isEmpty()) t("未发现可用的 Wi-Fi 主机")
                else t("已发现 {0} 台主机，点击发送", peers.size.toString())
                if (peers.isEmpty()) toast(t("未发现可用的 Wi-Fi 主机"))
            }
        }
    }

    fun sendWifi(peer: WifiPeer) {
        if (blockIfOtherChannel("wifi")) return
        if (wifiSending || wifiHosting || wifiSearching) return
        runWithPermissions(wifiRelayPermissions()) {
            AppState.scope.launch {
                wifiSending = true
                channelStatus = t("正在通过 Wi-Fi 发送…")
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
            channelStatus = t("正在接收…")
            btReceiveJob?.cancel()
            btReceiveJob = AppState.scope.launch {
                try {
                    val res = BluetoothRelayChannel.listenAndReceive(context, 120000) { status ->
                        AppState.scope.launch { channelStatus = status }
                    }
                    btReceiving = false
                    channelStatus = res.message
                    if (res.ok) {
                        val ok = AppState.applyIncomingRelayJson(res.payload, RelayChannel.BLUETOOTH, res.peer)
                        refreshLogs()
                        refreshPackageInfo()
                        toast(if (ok) AppState.relayStatus.ifEmpty { res.message } else t("接力包数据异常，无法恢复，请重新发起接力"))
                    } else if (res.message.isNotBlank() && !res.message.contains(t("已取消"))) {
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
            AppState.scope.launch {
                btSendingAddr = peer.address
                channelStatus = t("正在通过蓝牙发送…")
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
            toast(t("页面上下文不可用，请重试"))
            return
        }
        if (nfcOn) {
            NfcRelayChannel.disableReader(activity)
            NfcRelayChannel.disableHce()
            nfcOn = false
            nfcWriting = false
            nfcPendingMessage = null
            nfcStatus = t("NFC 已关闭")
            return
        }
        if (blockIfOtherChannel("nfc")) return
        nfcSupported = NfcRelayChannel.isSupported(context)
        nfcEnabled = NfcRelayChannel.isEnabled(context)
        if (!nfcSupported) {
            toast(t("当前设备不支持 NFC"))
            return
        }
        if (!nfcEnabled) {
            toast(t("NFC 未开启，请在系统设置中开启 NFC"))
            return
        }
        nfcStarting = true
        AppState.scope.launch {
            try {
                val pkg = ensureRelayPackage()
                if (pkg == null) {
                    toast(t("请先发起接力，再开启 NFC 碰一碰"))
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
                    nfcStatus = if (truncated) t("NFC 仅传递会话索引（完整内容请用 Wi-Fi / 蓝牙 / 分享）")
                    else t("NFC 碰一碰已就绪：两台设备背靠背贴合即可传递接力包")
                } else {
                    NfcRelayChannel.disableHce()
                    toast(t("当前设备不支持 NFC"))
                }
            } finally {
                nfcStarting = false
            }
        }
    }

    fun writeNfcTag() {
        val activity = context.findActivity()
        if (activity == null) {
            toast(t("页面上下文不可用，请重试"))
            return
        }
        if (blockIfOtherChannel("nfc")) return
        nfcSupported = NfcRelayChannel.isSupported(context)
        nfcEnabled = NfcRelayChannel.isEnabled(context)
        if (!nfcSupported) {
            toast(t("当前设备不支持 NFC"))
            return
        }
        if (!nfcEnabled) {
            toast(t("NFC 未开启，请在系统设置中开启 NFC"))
            return
        }
        AppState.scope.launch {
            val pkg = ensureRelayPackage() ?: return@launch
            val payload = NfcRelayChannel.payloadForPackage(pkg)
            val message = NfcRelayChannel.buildNdefMessage(payload)
            if (message == null) {
                toast(t("NFC 仅传递会话索引（完整内容请用 Wi-Fi / 蓝牙 / 分享）"))
                return@launch
            }
            // 写入标签前先关闭 HCE 载荷，避免 UI 已进入写标签状态但旧载荷仍可被读取。
            NfcRelayChannel.disableHce()
            nfcPendingMessage = message
            val ok = NfcRelayChannel.enableWriter(activity, message) { _, msg ->
                AppState.scope.launch { finishNfcWrite(msg) }
            }
            if (ok) {
                nfcWriting = true
                nfcOn = false
                nfcStatus = t("正在等待写入 NFC 标签…")
            } else {
                nfcPendingMessage = null
                toast(t("当前设备不支持 NFC"))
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
                        if (currentSession.course.isNotEmpty()) currentSession.course else t("当前会话"),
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
                    Text(t("笔记 ") + currentSession.noteCount(), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    Text(" · ", style = MaterialTheme.typography.bodySmall, color = c.textHint)
                    Text(t("存疑 ") + currentSession.doubtCount(), style = MaterialTheme.typography.bodySmall, color = c.warning)
                }
                Text(
                    t("源自笔记所选内容"),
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
                Text(t("多通道接力"), style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = c.text)
                Text(
                    t("选择或搜索附近设备，不区分手机/平板/电脑"),
                    style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp)
                )
                Text(
                    t("接收端先开启，发送端再搜索并点击发送"),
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
                            t("Wi-Fi 直连（无需路由器）"), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    if (!p2pSupported) {
                        Text(t("当前设备不支持 Wi-Fi 直连"), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            val p2pBusy = p2pHosting || p2pSearching || p2pSendingAddr.isNotEmpty() || otherChannelActive("p2p")
                            FlowButton(
                                t("Wi-Fi 直连接收"), { startP2pHost() }, modifier = Modifier.weight(1f),
                                height = 42.dp, fontSize = 11, enabled = !p2pBusy,
                                bg = if (p2pHosting) c.primaryLight else c.card,
                                fg = if (p2pHosting) c.primary else c.textSecondary, borderColor = c.divider
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowButton(
                                t("Wi-Fi 直连发送"), { discoverP2p() }, modifier = Modifier.weight(1f),
                                height = 42.dp, fontSize = 11, enabled = !p2pBusy,
                                bg = c.primaryLight, fg = c.onPrimaryLight
                            )
                        }
                        if (p2pHosting || p2pSearching) {
                            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SmallLoading(size = 16.dp)
                                    Text(
                                        if (p2pHosting) t("等待中…") else t("正在搜索…"),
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
                                    if (p2pSendingAddr == peer.address) t("正在发送…") else t("发送"),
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
                        TagChip(t("Wi-Fi"), c.onPrimaryLight, c.primaryLight)
                        Text(
                            t("同一 Wi-Fi 局域网"), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        val wifiBusy = wifiHosting || wifiSearching || wifiSending || otherChannelActive("wifi")
                        FlowButton(
                            t("Wi-Fi 接收（本机作主机）"), { startWifiHost() }, modifier = Modifier.weight(1f),
                            height = 42.dp, fontSize = 11, enabled = !wifiBusy,
                            bg = if (wifiHosting) c.primaryLight else c.card,
                            fg = if (wifiHosting) c.primary else c.textSecondary, borderColor = c.divider
                        )
                        Spacer(Modifier.width(8.dp))
                        FlowButton(
                            t("Wi-Fi 发送（发现主机）"), { discoverWifi() }, modifier = Modifier.weight(1f),
                            height = 42.dp, fontSize = 11, enabled = !wifiBusy,
                            bg = c.primaryLight, fg = c.onPrimaryLight
                        )
                    }
                    if (wifiHosting || wifiSearching || wifiSending) {
                        Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SmallLoading(size = 16.dp)
                                Text(
                                    if (wifiHosting) t("等待中…") else if (wifiSearching) t("正在搜索…") else t("正在发送…"),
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
                                t("发送"), { sendWifi(peer) }, height = 34.dp, fontSize = 11,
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
                        TagChip(t("蓝牙"), c.onPrimaryLight, c.primaryLight)
                        Text(
                            t("已配对设备直传"), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    if (!btSupported) {
                        Text(t("当前设备不支持蓝牙"), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp))
                    } else if (!btEnabled) {
                        Text(t("蓝牙未开启，请先开启蓝牙"), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        if (btLocalName.isNotEmpty()) {
                            Text(t("本机蓝牙名称：{0}", btLocalName), style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            FlowButton(
                                t("蓝牙接收（等待连接）"), { startBtReceive() }, modifier = Modifier.weight(1f),
                                height = 42.dp, fontSize = 11, enabled = !btReceiving && !otherChannelActive("bt"),
                                bg = if (btReceiving) c.primaryLight else c.card,
                                fg = if (btReceiving) c.primary else c.textSecondary, borderColor = c.divider
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowButton(
                                t("刷新设备"), { runWithPermissions(bluetoothRelayPermissions()) { refreshBluetoothInfo() } },
                                modifier = Modifier.weight(1f), height = 42.dp, fontSize = 11,
                                enabled = !otherChannelActive("bt"),
                                bg = c.primaryLight, fg = c.onPrimaryLight
                            )
                        }
                        if (btReceiving) {
                            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SmallLoading(size = 16.dp)
                                    Text(t("等待中…"), style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(start = 8.dp))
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
                                t("未发现已配对的蓝牙设备，请先在系统蓝牙设置中配对"),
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
                                        if (btSendingAddr == device.address) t("正在发送…") else t("发送"),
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
                            t("碰一碰 / 标签"), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    if (!nfcSupported) {
                        Text(t("当前设备不支持 NFC"), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp))
                    } else if (!nfcEnabled) {
                        Text(t("NFC 未开启，请在系统设置中开启 NFC"), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            FlowButton(
                                if (nfcOn) t("关闭 NFC 碰一碰") else t("开启 NFC 碰一碰"), { toggleNfc() },
                                modifier = Modifier.weight(1f), height = 42.dp, fontSize = 11,
                                bg = if (nfcOn) c.primary else c.card, fg = if (nfcOn) c.onPrimary else c.textSecondary,
                                borderColor = if (nfcOn) c.primary else c.divider,
                                enabled = !otherChannelActive("nfc")
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowButton(
                                if (nfcWriting) t("正在等待写入 NFC 标签…") else t("写入 NFC 标签"), { writeNfcTag() },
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
                        t("通道") + "：" + channelStatus,
                        style = MaterialTheme.typography.bodySmall, color = c.accent, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            // 分享 / 导出 / 导入（自动打包当前会话）
            FlowButton(
                t("分享接力包"), { shareRelay() }, modifier = Modifier.fillMaxWidth(), height = 44.dp, fontSize = 13, bold = true,
                bg = c.card, fg = c.primary, borderColor = c.divider, icon = Icons.Rounded.Share, iconSize = 16.dp
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                FlowButton(
                    t("导出 JSON 文件"), { exportJson() }, modifier = Modifier.weight(1f), height = 44.dp, fontSize = 13, bold = true,
                    bg = c.primaryLight, fg = c.onPrimaryLight, icon = Icons.Rounded.Upload, iconSize = 16.dp
                )
                Spacer(Modifier.width(8.dp))
                FlowButton(
                    t("导入 JSON 文件"), { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier.weight(1f), height = 44.dp, fontSize = 13, bold = true,
                    bg = c.accentLight, fg = c.onAccentLight, icon = Icons.Rounded.Download, iconSize = 16.dp
                )
            }
            Spacer(Modifier.height(12.dp))

            if (logs.isNotEmpty()) {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Text(t("接力记录"), style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.weight(1f))
                        if (logs.size > 3) {
                            FlowButton(
                                if (showAllLogs) t("收起") else t("全部 ") + logs.size + t(" 条"),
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
                                            onClickLabel = t("查看接力记录"),
                                            onLongClickLabel = t("删除接力记录"),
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
                                            " · " + item.noteCount + t(" 条") + " · " + item.byteSize + "B",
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
                            t("长按记录可删除，不影响已传输数据"),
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
            title = t("删除接力记录"),
            message = t("仅删除这条记录，不会影响笔记与已传输数据。确定删除吗？"),
            confirmText = t("删除"),
            onConfirm = {
                logDeleteTarget = null
                val index = logs.indexOf(target)
                if (index >= 0) {
                    AppState.scope.launch {
                        val ok = RelayService.removeLogAt(index)
                        refreshLogs()
                        toast(if (ok) t("接力记录已删除") else t("删除失败，请重试"))
                    }
                }
            },
            onDismiss = { logDeleteTarget = null },
            dismissText = t("取消"),
            danger = true
        )
    }
}
