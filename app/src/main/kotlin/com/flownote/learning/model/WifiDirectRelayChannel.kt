package com.flownote.learning.model

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.flownote.learning.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

data class P2pPeer(val name: String, val address: String, val status: Int)

/**
 * Wi-Fi 直连接力通道（Android 原生 WifiP2pManager / Wi-Fi Direct）：
 * 不依赖路由器或同一局域网，任意两台安装本应用的 Android 设备即可直连传输。
 *  - 接收端：createGroup 成为群组所有者（Group Owner），在固定端口启动 TCP 服务等待连接；
 *  - 发送端：discoverPeers 搜索附近设备 → connect 加入对端群组 → 通过群主地址 + TCP 发送接力包。
 * 载荷采用 4 字节长度前缀分帧（与局域网/蓝牙通道一致）。
 */
object WifiDirectRelayChannel {
    const val PORT = 45999
    private const val FEATURE_WIFI_DIRECT = "android.hardware.wifi.direct"

    private fun manager(context: Context): WifiP2pManager? {
        return try {
            context.applicationContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        } catch (e: Exception) {
            null
        }
    }

    fun isSupported(context: Context): Boolean {
        return try {
            manager(context) != null && context.applicationContext.packageManager.hasSystemFeature(FEATURE_WIFI_DIRECT)
        } catch (e: Exception) {
            false
        }
    }

    fun isWifiEnabled(context: Context): Boolean {
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            wm?.isWifiEnabled == true
        } catch (e: Exception) {
            true
        }
    }

    private fun hasPermission(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                ContextCompat.checkSelfPermission(
                    context, "android.permission.NEARBY_WIFI_DEVICES"
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun registerReceiver(context: Context, receiver: BroadcastReceiver) {
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(
            context.applicationContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private fun noopListener(): WifiP2pManager.ActionListener = object : WifiP2pManager.ActionListener {
        override fun onSuccess() {}
        override fun onFailure(reason: Int) {}
    }

    @Volatile
    private var activeServer: ServerSocket? = null

    /** 页面销毁/切换时主动关闭固定端口监听，避免旧任务占用 45999 导致再次进入失败或静默接收。 */
    fun cancelHost() {
        try {
            activeServer?.close()
        } catch (ignored: Exception) {
            FlowLog.w("WifiDirectRelayChannel", "swallowed exception", ignored)
        }

        activeServer = null
    }

    private suspend fun suspendP2p(block: ((Boolean) -> Unit) -> Unit): Boolean =
        suspendCancellableCoroutine { cont ->
            try {
                block { ok -> if (cont.isActive) cont.resume(ok) }
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(false)
            }
        }

    @SuppressLint("MissingPermission")
    private suspend fun requestGroupInfo(
        mgr: WifiP2pManager,
        ch: WifiP2pManager.Channel
    ): WifiP2pGroup? = withTimeoutOrNull(2.seconds) {
        suspendCancellableCoroutine<WifiP2pGroup?> { cont ->
            try {
                mgr.requestGroupInfo(ch) { info ->
                    if (cont.isActive) cont.resume(info)
                }
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun hostAndReceive(
        context: Context,
        timeoutMs: Long = 120000,
        onStatus: (String) -> Unit = {}
    ): RelayChannelResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val mgr = manager(appContext)
            ?: return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_wi_fi_direct_is_not_supported_on_this))
        if (!appContext.packageManager.hasSystemFeature(FEATURE_WIFI_DIRECT)) {
            return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_wi_fi_direct_is_not_supported_on_this))
        }
        if (!isWifiEnabled(appContext)) {
            return@withContext RelayChannelResult(false, t(R.string.relaychannel_wi_fi_is_off_connect_to_the_same_wi))
        }
        if (!hasPermission(appContext)) {
            return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_nearby_devices_permission_not_granted))
        }
        var channel: WifiP2pManager.Channel? = null
        var receiver: BroadcastReceiver? = null
        var server: ServerSocket? = null
        try {
            channel = mgr.initialize(appContext, Looper.getMainLooper(), null)
                ?: return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_wi_fi_direct_initialization_failed))
            val ch = channel
            server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(PORT))
            }
            activeServer = server
            server.soTimeout = timeoutMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            // 先注册广播再创建群组，避免设备快速连接时错过连接变化广播
            val connected = CompletableDeferred<WifiP2pInfo>()
            val rcv = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (intent.action == WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION) {
                        mgr.requestConnectionInfo(ch) { info ->
                            if (info != null && info.groupFormed && info.isGroupOwner && !connected.isCompleted) {
                                connected.complete(info)
                            }
                        }
                    }
                }
            }
            receiver = rcv
            registerReceiver(appContext, rcv)
            // 仅在确实存在旧群组时才移除：无群组时调用 removeGroup 可能触发 P2P 状态忙，导致紧接着的 createGroup 失败
            val existingGroup = requestGroupInfo(mgr, ch)
            if (existingGroup != null) {
                withTimeoutOrNull(3.seconds) {
                    suspendP2p { cb ->
                        mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() { cb(true) }
                            override fun onFailure(reason: Int) { cb(false) }
                        })
                    }
                }
                delay(400.milliseconds)
            }
            onStatus(t(R.string.wifidirectrelay_creating_wi_fi_direct_group))
            var created = false
            val retryDelays = longArrayOf(600L, 1200L, 2000L)
            for (attempt in 0..retryDelays.size) {
                created = withTimeoutOrNull(10.seconds) {
                    suspendP2p { cb ->
                        mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() { cb(true) }
                            override fun onFailure(reason: Int) {
                                FlowLog.w("WifiDirectRelayChannel", "WifiP2p createGroup failed: reason=$reason attempt=$attempt")
                                cb(false)
                            }
                        })
                    }
                } ?: false
                if (created) break
                if (attempt < retryDelays.size) {
                    delay(retryDelays[attempt].milliseconds)
                }
            }
            if (!created) {
                return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_failed_to_create_wi_fi_direct_group))
            }
            onStatus(t(R.string.wifidirectrelay_wi_fi_direct_ready_select_this_device))
            val info = withTimeoutOrNull(timeoutMs.milliseconds) { connected.await() }
            if (info == null) {
                return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_timed_out_waiting_for_a_wi_fi_direct))
            }
            onStatus(t(R.string.wifidirectrelay_a_device_joined_receiving_relay_package))
            val socket: Socket = try {
                server.accept()
            } catch (e: SocketTimeoutException) {
                return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_timed_out_waiting_for_wi_fi_direct))
            } catch (e: Exception) {
                return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_wi_fi_direct_receive_cancelled_or_failed) + (e.message ?: ""))
            }
            socket.use { s ->
                s.soTimeout = 15000
                val framed = readFramedText(s.getInputStream())
                // 传输层只接受密文信封：明文帧一律拒绝，杜绝「解不开就按明文处理」的回退路径。
                // 接收端此刻没有配对码，解封在导入确认（用户输入配对码）时完成。
                val payload = if (framed != null && RelayCrypto.isEnvelope(framed)) framed else null
                if (payload == null) {
                    try {
                        s.getOutputStream().write("ERR\n".toByteArray(Charsets.UTF_8))
                        s.getOutputStream().flush()
                    } catch (e: Exception) {
                        FlowLog.w("WifiDirectRelayChannel", "swallowed exception", e)
                    }

                    return@use RelayChannelResult(false, t(R.string.relaychannel_relay_data_was_incomplete_or_malformed), peer = s.inetAddress?.hostAddress ?: "")
                }
                try {
                    s.getOutputStream().write("OK\n".toByteArray(Charsets.UTF_8))
                    s.getOutputStream().flush()
                } catch (e: Exception) {
                    FlowLog.w("WifiDirectRelayChannel", "swallowed exception", e)
                }

                val peer = s.inetAddress?.hostAddress ?: ""
                RelayChannelResult(true, t(R.string.wifidirectrelay_relay_package_received_via_wi_fi_direct), payload = payload, peer = peer)
            }
        } catch (e: SecurityException) {
            RelayChannelResult(false, t(R.string.wifidirectrelay_nearby_devices_permission_not_granted))
        } catch (e: Exception) {
            RelayChannelResult(false, t(R.string.wifidirectrelay_wi_fi_direct_receive_failed) + (e.message ?: ""))
        } finally {
            try {
                if (receiver != null) appContext.unregisterReceiver(receiver)
            } catch (e: Exception) {
                FlowLog.w("WifiDirectRelayChannel", "swallowed exception", e)
            }

            if (activeServer === server) activeServer = null
            try {
                server?.close()
            } catch (e: Exception) {
                FlowLog.w("WifiDirectRelayChannel", "swallowed exception", e)
            }

            try {
                if (channel != null) mgr.removeGroup(channel, noopListener())
            } catch (e: Exception) {
                FlowLog.w("WifiDirectRelayChannel", "swallowed exception", e)
            }

        }
    }

    @SuppressLint("MissingPermission")
    suspend fun discoverPeers(context: Context, timeoutMs: Long = 8000): List<P2pPeer> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val mgr = manager(appContext) ?: return@withContext emptyList()
        if (!appContext.packageManager.hasSystemFeature(FEATURE_WIFI_DIRECT)) return@withContext emptyList()
        if (!hasPermission(appContext)) return@withContext emptyList()
        var channel: WifiP2pManager.Channel? = null
        var receiver: BroadcastReceiver? = null
        var chRef: WifiP2pManager.Channel? = null
        try {
            channel = mgr.initialize(appContext, Looper.getMainLooper(), null) ?: return@withContext emptyList()
            val ch = channel
            chRef = ch
            val found = LinkedHashMap<String, WifiP2pDevice>()
            val rcv = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (intent.action == WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION) {
                        mgr.requestPeers(ch) { list ->
                            if (list != null) {
                                synchronized(found) {
                                    for (d in list.deviceList) found[d.deviceAddress] = d
                                }
                            }
                        }
                    }
                }
            }
            receiver = rcv
            registerReceiver(appContext, rcv)
            mgr.discoverPeers(ch, noopListener())
            delay(timeoutMs.milliseconds)
            val list = synchronized(found) { found.values.toList() }
            list.filter { it.status != WifiP2pDevice.UNAVAILABLE }
                .map { P2pPeer(it.deviceName.ifEmpty { it.deviceAddress }, it.deviceAddress, it.status) }
        } catch (e: Exception) {
            emptyList()
        } finally {
            try {
                val ch = chRef
                if (ch != null) mgr.stopPeerDiscovery(ch, noopListener())
            } catch (e: Exception) {
                FlowLog.w("WifiDirectRelayChannel", "swallowed exception", e)
            }

            try {
                if (receiver != null) appContext.unregisterReceiver(receiver)
            } catch (e: Exception) {
                FlowLog.w("WifiDirectRelayChannel", "swallowed exception", e)
            }

        }
    }

    @SuppressLint("MissingPermission")
    suspend fun connectAndSend(
        context: Context,
        peerAddress: String,
        peerName: String,
        payload: String,
        code: String,
        timeoutMs: Long = 30000
    ): RelayChannelResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val mgr = manager(appContext)
            ?: return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_wi_fi_direct_is_not_supported_on_this))
        if (!appContext.packageManager.hasSystemFeature(FEATURE_WIFI_DIRECT)) {
            return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_wi_fi_direct_is_not_supported_on_this))
        }
        if (!isWifiEnabled(appContext)) {
            return@withContext RelayChannelResult(false, t(R.string.relaychannel_wi_fi_is_off_connect_to_the_same_wi))
        }
        if (!hasPermission(appContext)) {
            return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_nearby_devices_permission_not_granted))
        }
        var channel: WifiP2pManager.Channel? = null
        var receiver: BroadcastReceiver? = null
        try {
            channel = mgr.initialize(appContext, Looper.getMainLooper(), null)
                ?: return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_wi_fi_direct_initialization_failed))
            val ch = channel
            val connected = CompletableDeferred<WifiP2pInfo>()
            val rcv = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (intent.action == WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION) {
                        mgr.requestConnectionInfo(ch) { info ->
                            if (info != null && info.groupFormed && !connected.isCompleted) {
                                connected.complete(info)
                            }
                        }
                    }
                }
            }
            receiver = rcv
            registerReceiver(appContext, rcv)
            // 清理可能残留的旧群组，避免 connect 因 BUSY 失败
            withTimeoutOrNull(2.seconds) {
                suspendP2p { cb ->
                    mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() { cb(true) }
                        override fun onFailure(reason: Int) { cb(false) }
                    })
                }
            }
            delay(150.milliseconds)
            val config = WifiP2pConfig().apply {
                deviceAddress = peerAddress
                groupOwnerIntent = 0
            }
            val connectOk = withTimeoutOrNull(12.seconds) {
                suspendP2p { cb ->
                    mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() { cb(true) }
                        override fun onFailure(reason: Int) { cb(false) }
                    })
                }
            } ?: false
            if (!connectOk) {
                return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_failed_to_connect_via_wi_fi_direct))
            }
            val info = withTimeoutOrNull(timeoutMs.milliseconds) { connected.await() }
                ?: return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_timed_out_establishing_wi_fi_direct))
            if (info.isGroupOwner) {
                return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_this_device_became_the_wi_fi_direct))
            }
            val host = info.groupOwnerAddress?.hostAddress
                ?: return@withContext RelayChannelResult(false, t(R.string.wifidirectrelay_unable_to_get_wi_fi_direct_host_address))
            // 写出前必须先密封：配对码不可用或加密失败都直接失败，绝不写出明文载荷。
            val sealed = RelayCrypto.sealOrNull(code, payload)
                ?: return@withContext RelayChannelResult(
                    false,
                    t(R.string.wifidirectrelay_wi_fi_direct_send_failed) + t(R.string.app_relay_package_data_is_corrupted_and),
                    peer = peerName.ifEmpty { peerAddress }
                )
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, PORT), 15000)
                socket.soTimeout = 15000
                val ack = withSocketDeadline(socket, 15000L) {
                    writeFramedText(socket.getOutputStream(), sealed)
                    readAckLine(socket.getInputStream()) ?: ""
                } ?: ""
                val name = peerName.ifEmpty { peerAddress }
                if (ack == "OK") {
                    RelayChannelResult(true, t(R.string.wifidirectrelay_sent_via_wi_fi_direct), peer = name)
                } else {
                    RelayChannelResult(false, t(R.string.wifidirectrelay_wi_fi_direct_send_failed) + t(R.string.relaychannel_peer_did_not_confirm_receipt), peer = name)
                }
            }
        } catch (e: SecurityException) {
            RelayChannelResult(false, t(R.string.wifidirectrelay_nearby_devices_permission_not_granted))
        } catch (e: Exception) {
            RelayChannelResult(false, t(R.string.wifidirectrelay_wi_fi_direct_send_failed) + (e.message ?: ""))
        } finally {
            try {
                if (receiver != null) appContext.unregisterReceiver(receiver)
            } catch (e: Exception) {
                FlowLog.w("WifiDirectRelayChannel", "swallowed exception", e)
            }

            try {
                if (channel != null) mgr.removeGroup(channel, noopListener())
            } catch (e: Exception) {
                FlowLog.w("WifiDirectRelayChannel", "swallowed exception", e)
            }

        }
    }
}
