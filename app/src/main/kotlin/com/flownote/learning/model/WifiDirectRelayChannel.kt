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
    ): WifiP2pGroup? = withTimeoutOrNull(2000) {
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
            ?: return@withContext RelayChannelResult(false, t("当前设备不支持 Wi-Fi 直连"))
        if (!appContext.packageManager.hasSystemFeature(FEATURE_WIFI_DIRECT)) {
            return@withContext RelayChannelResult(false, t("当前设备不支持 Wi-Fi 直连"))
        }
        if (!isWifiEnabled(appContext)) {
            return@withContext RelayChannelResult(false, t("Wi-Fi 未开启，请先连接同一 Wi-Fi 或开启热点"))
        }
        if (!hasPermission(appContext)) {
            return@withContext RelayChannelResult(false, t("未获得附近设备权限"))
        }
        var channel: WifiP2pManager.Channel? = null
        var receiver: BroadcastReceiver? = null
        var server: ServerSocket? = null
        try {
            channel = mgr.initialize(appContext, Looper.getMainLooper(), null)
                ?: return@withContext RelayChannelResult(false, t("Wi-Fi 直连初始化失败"))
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
                withTimeoutOrNull(3000) {
                    suspendP2p { cb ->
                        mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() { cb(true) }
                            override fun onFailure(reason: Int) { cb(false) }
                        })
                    }
                }
                delay(400)
            }
            onStatus(t("正在创建 Wi-Fi 直连群组…"))
            var created = false
            val retryDelays = longArrayOf(600L, 1200L, 2000L)
            for (attempt in 0..retryDelays.size) {
                created = withTimeoutOrNull(10000) {
                    suspendP2p { cb ->
                        mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() { cb(true) }
                            override fun onFailure(reason: Int) {
                                android.util.Log.w("FlowNote", "WifiP2p createGroup failed: reason=$reason attempt=$attempt")
                                cb(false)
                            }
                        })
                    }
                } ?: false
                if (created) break
                if (attempt < retryDelays.size) {
                    delay(retryDelays[attempt])
                }
            }
            if (!created) {
                return@withContext RelayChannelResult(false, t("创建 Wi-Fi 直连群组失败"))
            }
            onStatus(t("Wi-Fi 直连已开启：请在对端设备选择本机发送"))
            val info = withTimeoutOrNull(timeoutMs) { connected.await() }
            if (info == null) {
                return@withContext RelayChannelResult(false, t("等待 Wi-Fi 直连设备超时"))
            }
            onStatus(t("已有设备加入，正在接收接力包…"))
            val socket: Socket = try {
                server.accept()
            } catch (e: SocketTimeoutException) {
                return@withContext RelayChannelResult(false, t("等待 Wi-Fi 直连数据超时"))
            } catch (e: Exception) {
                return@withContext RelayChannelResult(false, t("Wi-Fi 直连接收已取消或失败：") + (e.message ?: ""))
            }
            socket.use { s ->
                s.soTimeout = 15000
                val payload = readFramedText(s.getInputStream())
                if (payload == null) {
                    try {
                        s.getOutputStream().write("ERR\n".toByteArray(Charsets.UTF_8))
                        s.getOutputStream().flush()
                    } catch (e: Exception) {
                    }
                    return@use RelayChannelResult(false, t("接力数据接收不完整或格式异常"), peer = s.inetAddress?.hostAddress ?: "")
                }
                try {
                    s.getOutputStream().write("OK\n".toByteArray(Charsets.UTF_8))
                    s.getOutputStream().flush()
                } catch (e: Exception) {
                }
                val peer = s.inetAddress?.hostAddress ?: ""
                RelayChannelResult(true, t("已通过 Wi-Fi 直连接收接力包"), payload = payload, peer = peer)
            }
        } catch (e: SecurityException) {
            RelayChannelResult(false, t("未获得附近设备权限"))
        } catch (e: Exception) {
            RelayChannelResult(false, t("Wi-Fi 直连接收失败：") + (e.message ?: ""))
        } finally {
            try {
                if (receiver != null) appContext.unregisterReceiver(receiver)
            } catch (e: Exception) {
            }
            if (activeServer === server) activeServer = null
            try {
                server?.close()
            } catch (e: Exception) {
            }
            try {
                if (channel != null) mgr.removeGroup(channel, noopListener())
            } catch (e: Exception) {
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
            delay(timeoutMs)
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
            }
            try {
                if (receiver != null) appContext.unregisterReceiver(receiver)
            } catch (e: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun connectAndSend(
        context: Context,
        peerAddress: String,
        peerName: String,
        payload: String,
        timeoutMs: Long = 30000
    ): RelayChannelResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val mgr = manager(appContext)
            ?: return@withContext RelayChannelResult(false, t("当前设备不支持 Wi-Fi 直连"))
        if (!appContext.packageManager.hasSystemFeature(FEATURE_WIFI_DIRECT)) {
            return@withContext RelayChannelResult(false, t("当前设备不支持 Wi-Fi 直连"))
        }
        if (!isWifiEnabled(appContext)) {
            return@withContext RelayChannelResult(false, t("Wi-Fi 未开启，请先连接同一 Wi-Fi 或开启热点"))
        }
        if (!hasPermission(appContext)) {
            return@withContext RelayChannelResult(false, t("未获得附近设备权限"))
        }
        var channel: WifiP2pManager.Channel? = null
        var receiver: BroadcastReceiver? = null
        try {
            channel = mgr.initialize(appContext, Looper.getMainLooper(), null)
                ?: return@withContext RelayChannelResult(false, t("Wi-Fi 直连初始化失败"))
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
            withTimeoutOrNull(2000) {
                suspendP2p { cb ->
                    mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() { cb(true) }
                        override fun onFailure(reason: Int) { cb(false) }
                    })
                }
            }
            delay(150)
            val config = WifiP2pConfig().apply {
                deviceAddress = peerAddress
                groupOwnerIntent = 0
            }
            val connectOk = withTimeoutOrNull(12000) {
                suspendP2p { cb ->
                    mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() { cb(true) }
                        override fun onFailure(reason: Int) { cb(false) }
                    })
                }
            } ?: false
            if (!connectOk) {
                return@withContext RelayChannelResult(false, t("发起 Wi-Fi 直连失败，请确认对端已开启接收"))
            }
            val info = withTimeoutOrNull(timeoutMs) { connected.await() }
                ?: return@withContext RelayChannelResult(false, t("等待 Wi-Fi 直连建立超时"))
            if (info.isGroupOwner) {
                return@withContext RelayChannelResult(false, t("本机成为 Wi-Fi 直连群主，无法作为发送端，请在对端设备发起接收"))
            }
            val host = info.groupOwnerAddress?.hostAddress
                ?: return@withContext RelayChannelResult(false, t("无法获取 Wi-Fi 直连主机地址"))
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, PORT), 15000)
                socket.soTimeout = 15000
                val ack = withSocketDeadline(socket, 15000L) {
                    writeFramedText(socket.getOutputStream(), payload)
                    readAckLine(socket.getInputStream()) ?: ""
                } ?: ""
                val name = peerName.ifEmpty { peerAddress }
                if (ack == "OK") {
                    RelayChannelResult(true, t("已通过 Wi-Fi 直连发送"), peer = name)
                } else {
                    RelayChannelResult(false, t("Wi-Fi 直连发送失败：") + t("对端未确认接收"), peer = name)
                }
            }
        } catch (e: SecurityException) {
            RelayChannelResult(false, t("未获得附近设备权限"))
        } catch (e: Exception) {
            RelayChannelResult(false, t("Wi-Fi 直连发送失败：") + (e.message ?: ""))
        } finally {
            try {
                if (receiver != null) appContext.unregisterReceiver(receiver)
            } catch (e: Exception) {
            }
            try {
                if (channel != null) mgr.removeGroup(channel, noopListener())
            } catch (e: Exception) {
            }
        }
    }
}
