package com.flownote.learning.model

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.NfcManager
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import androidx.core.content.ContextCompat
import com.flownote.learning.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

data class RelayChannelResult(
    val ok: Boolean,
    val message: String,
    val payload: String = "",
    val peer: String = ""
)

data class WifiPeer(val name: String, val host: String, val port: Int)

private fun readFullyBytes(input: InputStream, length: Int): ByteArray? {
    val buf = ByteArray(length)
    var off = 0
    while (off < length) {
        val n = input.read(buf, off, length - off)
        if (n < 0) return null
        off += n
    }
    return buf
}

/** 4 字节大端长度前缀 + UTF-8 载荷，避免依赖半关闭 EOF；帧非法/不完整时返回 null。 */
internal fun readFramedText(input: InputStream): String? {
    val header = readFullyBytes(input, 4) ?: return null
    val len = ByteBuffer.wrap(header).int
    if (len <= 0 || len > 4 * 1024 * 1024) return null
    val body = readFullyBytes(input, len) ?: return null
    return String(body, Charsets.UTF_8)
}

internal fun writeFramedText(out: OutputStream, payload: String) {
    val bytes = payload.toByteArray(Charsets.UTF_8)
    if (bytes.isEmpty() || bytes.size > 4 * 1024 * 1024) throw IllegalArgumentException("relay payload exceeds frame limit")
    out.write(ByteBuffer.allocate(4).putInt(bytes.size).array())
    out.write(bytes)
    out.flush()
}

/** 读取有长度上限的单行 ACK，避免异常对端发送无换行超长流导致内存持续增长。 */
internal fun readAckLine(input: InputStream, maxBytes: Int = 64): String? {
    val out = java.io.ByteArrayOutputStream()
    while (true) {
        val b = input.read()
        if (b < 0) return if (out.size() == 0) null else String(out.toByteArray(), Charsets.UTF_8)
        if (b == '\n'.code) return String(out.toByteArray(), Charsets.UTF_8).trimEnd('\r')
        if (b != '\r'.code) {
            if (out.size() >= maxBytes) return null
            out.write(b)
        }
    }
}

/** 为可能阻塞的 Socket 写/读确认增加看门狗：超时主动关闭 Socket，解除无限阻塞。 */
internal suspend fun <T> withSocketDeadline(socket: Socket, timeoutMs: Long, block: () -> T): T? = coroutineScope {
    val closer = launch {
        delay(timeoutMs.milliseconds)
        try {
            socket.close()
        } catch (ignored: Exception) {
            FlowLog.w("RelayChannelService", "swallowed exception", ignored)
        }

    }
    try {
        withTimeoutOrNull((timeoutMs + 1000L).milliseconds) {
            runInterruptible(Dispatchers.IO) { block() }
        }
    } catch (e: Exception) {
        null
    } finally {
        closer.cancel()
    }
}

data class BtPeer(val name: String, val address: String)

/**
 * Wi-Fi 局域网接力通道（Android 原生 NsdManager 服务发现 + TCP Socket 传输）。
 * 主机端在已连接的 Wi-Fi/热点局域网内注册 `_flownote._tcp.` 服务并等待连接；
 * 客户端发现主机后发送接力包 JSON 并等待确认。无需外网、不经过云端。
 */
object WifiRelayChannel {
    const val SERVICE_TYPE = "_flownote._tcp."
    private val resolveMutex = Mutex()

    @Volatile
    private var activeServer: ServerSocket? = null

    /** 用 NetworkCallback 跟踪当前存在的 Wi-Fi/以太网网络，替代已弃用的 allNetworks 轮询。 */
    private val wifiLikeNetworks: MutableSet<Network> = Collections.newSetFromMap(ConcurrentHashMap())

    @Volatile
    private var networkTrackingStarted = false

    /** 注册一次即可：回调把当前 Wi-Fi/以太网网络同步进集合，进程内长期有效。 */
    fun startNetworkTracking(context: Context) {
        if (networkTrackingStarted) return
        synchronized(this) {
            if (networkTrackingStarted) return
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .setIncludeOtherUidNetworks(true)
                .build()
            try {
                cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        wifiLikeNetworks.add(network)
                    }

                    override fun onLost(network: Network) {
                        wifiLikeNetworks.remove(network)
                    }
                })
                networkTrackingStarted = true
            } catch (e: Exception) {
                FlowLog.w("RelayChannelService", "swallowed exception", e)
            }

        }
    }

    /** 页面销毁/切换时主动关闭监听 Socket，避免旧接收任务继续占用端口并静默接收。 */
    fun cancelHost() {
        try {
            activeServer?.close()
        } catch (ignored: Exception) {
            FlowLog.w("RelayChannelService", "swallowed exception", ignored)
        }

        activeServer = null
    }

    fun isWifiAvailable(context: Context): Boolean {
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            fun isWifiLike(caps: NetworkCapabilities?): Boolean =
                caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            val active = cm.activeNetwork
            if (active != null && isWifiLike(cm.getNetworkCapabilities(active))) return true
            // 移动数据可能作为默认网络，但本机仍连接着 Wi-Fi；用 NetworkCallback 跟踪到的网络集合避免误判为“无 Wi-Fi”。
            startNetworkTracking(context)
            wifiLikeNetworks.isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    fun isWifiEnabled(context: Context): Boolean {
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            wm?.isWifiEnabled == true || isWifiAvailable(context)
        } catch (e: Exception) {
            isWifiAvailable(context)
        }
    }

    /** mDNS/NSD 依赖组播接收，需持有 MulticastLock 才不会被 Wi-Fi 芯片过滤；需要 CHANGE_WIFI_MULTICAST_STATE 权限。 */
    @SuppressLint("WakelockTimeout")
    private fun acquireMulticastLock(context: Context): WifiManager.MulticastLock? {
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
            val lock = wm.createMulticastLock("flownote-nsd")
            lock.setReferenceCounted(false)
            lock.acquire()
            lock
        } catch (e: Exception) {
            null
        }
    }

    private fun releaseMulticastLock(lock: WifiManager.MulticastLock?) {
        try {
            if (lock?.isHeld == true) lock.release()
        } catch (e: Exception) {
            FlowLog.w("RelayChannelService", "swallowed exception", e)
        }

    }

    suspend fun hostAndReceive(
        context: Context,
        timeoutMs: Long = 120000,
        onStatus: (String) -> Unit = {}
    ): RelayChannelResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (!isWifiEnabled(appContext)) {
            return@withContext RelayChannelResult(false, t(R.string.relaychannel_wi_fi_is_off_connect_to_the_same_wi))
        }
        var server: ServerSocket? = null
        var nsdManager: NsdManager? = null
        var regListener: NsdManager.RegistrationListener? = null
        var multicastLock: WifiManager.MulticastLock? = null
        try {
            multicastLock = acquireMulticastLock(appContext)
            server = ServerSocket(0)
            activeServer = server
            val port = server.localPort
            val serviceName = "FlowNote-" + (Build.MODEL ?: "Android").take(12)
            nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
                ?: return@withContext RelayChannelResult(false, t(R.string.relaychannel_this_device_does_not_support_lan_service))
            val info = NsdServiceInfo().apply {
                this.serviceName = serviceName
                this.serviceType = SERVICE_TYPE
                this.port = port
            }
            val registered = CompletableDeferred<Boolean>()
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                    if (!registered.isCompleted) registered.complete(true)
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    if (!registered.isCompleted) registered.complete(false)
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            }
            regListener = listener
            val registeredOk = try {
                nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
                withTimeoutOrNull(4.seconds) { registered.await() } ?: false
            } catch (e: Exception) {
                false
            }
            if (!registeredOk) {
                return@withContext RelayChannelResult(false, t(R.string.relaychannel_failed_to_register_the_lan_service))
            }
            onStatus(t(R.string.relaychannel_waiting_for_nearby_flownote_devices, port.toString()))
            server.soTimeout = timeoutMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val socket: Socket = try {
                server.accept()
            } catch (e: SocketTimeoutException) {
                return@withContext RelayChannelResult(false, t(R.string.relaychannel_wi_fi_receive_timed_out))
            } catch (e: Exception) {
                return@withContext RelayChannelResult(false, t(R.string.relaychannel_wi_fi_receive_cancelled_or_failed) + (e.message ?: ""))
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
                        FlowLog.w("RelayChannelService", "swallowed exception", e)
                    }

                    return@use RelayChannelResult(
                        false, t(R.string.relaychannel_relay_data_was_incomplete_or_malformed),
                        peer = s.inetAddress?.hostAddress ?: ""
                    )
                }
                try {
                    s.getOutputStream().write("OK\n".toByteArray(Charsets.UTF_8))
                    s.getOutputStream().flush()
                } catch (e: Exception) {
                    FlowLog.w("RelayChannelService", "swallowed exception", e)
                }

                RelayChannelResult(
                    true, t(R.string.relaychannel_relay_package_received_via_wi_fi),
                    payload = payload, peer = s.inetAddress?.hostAddress ?: ""
                )
            }
        } catch (e: Exception) {
            RelayChannelResult(false, t(R.string.relaychannel_wi_fi_receive_failed) + (e.message ?: ""))
        } finally {
            try {
                if (nsdManager != null && regListener != null) nsdManager.unregisterService(regListener)
            } catch (e: Exception) {
                FlowLog.w("RelayChannelService", "swallowed exception", e)
            }

            releaseMulticastLock(multicastLock)
            if (activeServer === server) activeServer = null
            try {
                server?.close()
            } catch (e: Exception) {
                FlowLog.w("RelayChannelService", "swallowed exception", e)
            }

        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveService(nsd: NsdManager, service: NsdServiceInfo): WifiPeer? {
        return suspendCancellableCoroutine { cont ->
            try {
                nsd.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        try {
                            val host = if (Build.VERSION.SDK_INT >= 34) {
                                serviceInfo.hostAddresses.firstOrNull()?.hostAddress
                                    ?: serviceInfo.host?.hostAddress ?: ""
                            } else {
                                serviceInfo.host?.hostAddress ?: ""
                            }
                            if (host.isNotEmpty() && cont.isActive) {
                                cont.resume(
                                    WifiPeer(
                                        serviceInfo.serviceName ?: "FlowNote",
                                        host, serviceInfo.port
                                    )
                                )
                            } else if (cont.isActive) {
                                cont.resume(null)
                            }
                        } catch (e: Exception) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                })
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    suspend fun discoverHosts(context: Context, timeoutMs: Long = 6000): List<WifiPeer> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (!isWifiAvailable(appContext)) return@withContext emptyList()
        val nsd = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return@withContext emptyList()
        val found = ConcurrentHashMap<String, WifiPeer>()
        val jobs = java.util.concurrent.CopyOnWriteArrayList<kotlinx.coroutines.Job>()
        var multicastLock: WifiManager.MulticastLock? = null
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                val type = service.serviceType ?: return
                if (!type.contains("_flownote._tcp")) return
                jobs.add(
                    launch {
                        resolveMutex.withLock {
                            val peer = withTimeoutOrNull(2500.milliseconds) { resolveService(nsd, service) }
                            if (peer != null) found[peer.name + "@" + peer.host] = peer
                        }
                    }
                )
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val lostName = service.serviceName ?: return
                for (key in found.keys.toList()) {
                    val peer = found[key] ?: continue
                    if (peer.name == lostName) found.remove(key)
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                try {
                    nsd.stopServiceDiscovery(this)
                } catch (e: Exception) {
                    FlowLog.w("RelayChannelService", "swallowed exception", e)
                }

            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        try {
            multicastLock = acquireMulticastLock(appContext)
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            delay(timeoutMs.milliseconds)
        } catch (e: Exception) {
            FlowLog.w("RelayChannelService", "swallowed exception", e)
        }

finally {
            try {
                nsd.stopServiceDiscovery(listener)
            } catch (e: Exception) {
                FlowLog.w("RelayChannelService", "swallowed exception", e)
            }

            releaseMulticastLock(multicastLock)
        }
        // 等待已启动的解析协程在各自超时内完成后再返回结果
        for (job in jobs) {
            try {
                job.join()
            } catch (e: Exception) {
                FlowLog.w("RelayChannelService", "swallowed exception", e)
            }

        }
        found.values.toList()
    }

    suspend fun sendTo(
        context: Context,
        peer: WifiPeer,
        payload: String,
        code: String,
        timeoutMs: Int = 15000
    ): RelayChannelResult =
        withContext(Dispatchers.IO) {
            // 写出前必须先密封：配对码不可用或加密失败都直接失败，绝不写出明文载荷。
            val sealed = RelayCrypto.sealOrNull(code, payload)
                ?: return@withContext RelayChannelResult(
                    false,
                    t(R.string.relaychannel_wi_fi_send_failed) + t(R.string.app_relay_package_data_is_corrupted_and),
                    peer = peer.name
                )
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(peer.host, peer.port), timeoutMs)
                    socket.soTimeout = timeoutMs
                    val ack = withSocketDeadline(socket, timeoutMs.toLong()) {
                        writeFramedText(socket.getOutputStream(), sealed)
                        readAckLine(socket.getInputStream()) ?: ""
                    } ?: ""
                    if (ack == "OK") {
                        RelayChannelResult(true, t(R.string.relaychannel_sent_via_wi_fi_to) + peer.name, peer = peer.name)
                    } else {
                        RelayChannelResult(false, t(R.string.relaychannel_wi_fi_send_failed) + t(R.string.relaychannel_peer_did_not_confirm_receipt), peer = peer.name)
                    }
                }
            } catch (e: Exception) {
                RelayChannelResult(false, t(R.string.relaychannel_wi_fi_send_failed) + (e.message ?: ""))
            }
        }
}

/**
 * 蓝牙经典 RFCOMM 接力通道（Android 原生 BluetoothAdapter / BluetoothSocket）。
 * 接收端使用 listenUsingRfcommWithServiceRecord 等待已配对设备连接；发送端向已配对设备发起 RFCOMM 连接。
 */
object BluetoothRelayChannel {
    private val SERVICE_UUID: UUID = UUID.fromString("8f0e7c1a-4b1e-4f5a-9d3c-6a2b7e8f9a10")
    private const val SDP_NAME = "FlowNoteRelay"

    @Volatile
    private var activeServerSocket: BluetoothServerSocket? = null

    /** 页面销毁/切换时主动关闭 RFCOMM 监听，避免旧任务阻塞并长期占用。 */
    fun cancelReceive() {
        try {
            activeServerSocket?.close()
        } catch (ignored: Exception) {
            FlowLog.w("RelayChannelService", "swallowed exception", ignored)
        }

        activeServerSocket = null
    }

    private fun hasBtConnect(context: Context): Boolean = try {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) {
        false
    }

    /** 蓝牙 Socket 没有 soTimeout，用协程超时并在超时后主动关闭 Socket 解除阻塞。 */
    private suspend fun <T> withTimeoutAndClose(socket: BluetoothSocket, timeoutMs: Long, block: () -> T): T? = coroutineScope {
        val closer = launch {
            delay(timeoutMs.milliseconds)
            try {
                socket.close()
            } catch (ignored: Exception) {
                FlowLog.w("RelayChannelService", "swallowed exception", ignored)
            }

        }
        try {
            withTimeoutOrNull(timeoutMs.milliseconds) { runInterruptible(Dispatchers.IO) { block() } }
        } catch (e: Exception) {
            null
        } finally {
            closer.cancel()
        }
    }

    private fun adapter(context: Context): BluetoothAdapter? {
        return try {
            (context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        } catch (e: Exception) {
            null
        }
    }

    fun isSupported(context: Context): Boolean = adapter(context) != null

    fun isEnabled(context: Context): Boolean {
        return try {
            adapter(context)?.isEnabled == true
        } catch (e: Exception) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun localName(context: Context): String {
        if (!hasBtConnect(context)) return ""
        return try {
            adapter(context)?.name ?: Build.MODEL ?: "Android"
        } catch (e: SecurityException) {
            ""
        } catch (e: Exception) {
            ""
        }
    }

    @SuppressLint("MissingPermission")
    fun bondedDevices(context: Context): List<BtPeer> {
        if (!hasBtConnect(context)) return emptyList()
        return try {
            adapter(context)?.bondedDevices?.map { BtPeer(it.name ?: it.address, it.address) } ?: emptyList()
        } catch (e: SecurityException) {
            emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    suspend fun listenAndReceive(
        context: Context,
        timeoutMs: Long = 120000,
        onStatus: (String) -> Unit = {}
    ): RelayChannelResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val bt = adapter(appContext)
            ?: return@withContext RelayChannelResult(false, t(R.string.relaychannel_bluetooth_is_not_supported_on_this))
        if (!isEnabled(appContext)) return@withContext RelayChannelResult(false, t(R.string.relaychannel_bluetooth_is_off_enable_bluetooth_first))
        var server: BluetoothServerSocket? = null
        try {
            server = bt.listenUsingRfcommWithServiceRecord(SDP_NAME, SERVICE_UUID)
            activeServerSocket = server
            val name = localName(appContext)
            onStatus(t(R.string.relaychannel_waiting_for_a_paired_bluetooth_device, name))
            val accepted: BluetoothServerSocket = server
            var timedOut = false
            val closer = launch {
                delay(timeoutMs.milliseconds)
                timedOut = true
                try {
                    accepted.close()
                } catch (ignored: Exception) {
                    FlowLog.w("RelayChannelService", "swallowed exception", ignored)
                }

            }
            val socket: BluetoothSocket? = try {
                runInterruptible(Dispatchers.IO) { accepted.accept() }
            } catch (e: Exception) {
                null
            } finally {
                closer.cancel()
            }
            if (socket == null) {
                return@withContext RelayChannelResult(
                    false,
                    if (timedOut) t(R.string.relaychannel_bluetooth_receive_timed_out) else t(R.string.relaychannel_bluetooth_receive_cancelled_or_failed)
                )
            }
            socket.use { s ->
                val framed = withTimeoutAndClose(s, 15000) { readFramedText(s.inputStream) }
                // 传输层只接受密文信封：明文帧一律拒绝。
                val payload = if (framed != null && RelayCrypto.isEnvelope(framed)) framed else null
                if (payload == null) {
                    return@withContext RelayChannelResult(false, t(R.string.relaychannel_bluetooth_receive_failed) + t(R.string.relaychannel_relay_data_was_incomplete_or_malformed))
                }
                try {
                    s.outputStream.write("OK\n".toByteArray(Charsets.UTF_8))
                    s.outputStream.flush()
                } catch (e: Exception) {
                    FlowLog.w("RelayChannelService", "swallowed exception", e)
                }

                val peer = try {
                    s.remoteDevice?.name ?: s.remoteDevice?.address ?: ""
                } catch (e: Exception) {
                    ""
                }
                RelayChannelResult(true, t(R.string.relaychannel_relay_package_received_via_bluetooth), payload = payload, peer = peer)
            }
        } catch (e: SecurityException) {
            RelayChannelResult(false, t(R.string.relaychannel_bluetooth_permission_not_granted_allow))
        } catch (e: Exception) {
            RelayChannelResult(false, t(R.string.relaychannel_bluetooth_receive_failed) + (e.message ?: ""))
        } finally {
            if (activeServerSocket === server) activeServerSocket = null
            try {
                server?.close()
            } catch (e: Exception) {
                FlowLog.w("RelayChannelService", "swallowed exception", e)
            }

        }
    }

    suspend fun connectAndSend(
        context: Context,
        address: String,
        payload: String,
        code: String,
        timeoutMs: Long = 20000
    ): RelayChannelResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val bt = adapter(appContext)
            ?: return@withContext RelayChannelResult(false, t(R.string.relaychannel_bluetooth_is_not_supported_on_this))
        if (!isEnabled(appContext)) return@withContext RelayChannelResult(false, t(R.string.relaychannel_bluetooth_is_off_enable_bluetooth_first))
        // 写出前必须先密封：配对码不可用或加密失败都直接失败，绝不写出明文载荷。
        val sealed = RelayCrypto.sealOrNull(code, payload)
            ?: return@withContext RelayChannelResult(
                false,
                t(R.string.relaychannel_bluetooth_send_failed) + t(R.string.app_relay_package_data_is_corrupted_and),
                peer = address
            )
        try {
            val device = bt.getRemoteDevice(address)
            try {
                if (bt.isDiscovering) bt.cancelDiscovery()
            } catch (e: Exception) {
                FlowLog.w("RelayChannelService", "swallowed exception", e)
            }

            val socket = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
            try {
                var timedOut = false
                val connectCloser = launch {
                    delay(timeoutMs.milliseconds)
                    timedOut = true
                    try {
                        socket.close()
                    } catch (ignored: Exception) {
                        FlowLog.w("RelayChannelService", "swallowed exception", ignored)
                    }

                }
                val connected = try {
                    runInterruptible(Dispatchers.IO) { socket.connect() }
                    true
                } catch (e: Exception) {
                    false
                } finally {
                    connectCloser.cancel()
                }
                if (!connected && !socket.isConnected) {
                    try {
                        socket.close()
                    } catch (e: Exception) {
                        FlowLog.w("RelayChannelService", "swallowed exception", e)
                    }

                    return@withContext RelayChannelResult(
                        false,
                        if (timedOut) t(R.string.relaychannel_bluetooth_connection_timed_out_make) else t(R.string.relaychannel_bluetooth_connection_failed_make_sure)
                    )
                }
                socket.use { s ->
                    val ack = withTimeoutAndClose(s, timeoutMs) {
                        writeFramedText(s.outputStream, sealed)
                        readAckLine(s.inputStream) ?: ""
                    }
                    val peerName = try {
                        if (hasBtConnect(appContext)) device.name ?: address else address
                    } catch (e: Exception) {
                        address
                    }
                    if (ack == null) {
                        RelayChannelResult(false, t(R.string.relaychannel_bluetooth_send_failed) + t(R.string.relaychannel_timed_out_waiting_for_the_peer_to), peer = peerName)
                    } else if (ack == "OK") {
                        RelayChannelResult(true, t(R.string.relaychannel_sent_via_bluetooth_to) + peerName, peer = peerName)
                    } else {
                        RelayChannelResult(false, t(R.string.relaychannel_bluetooth_send_failed) + t(R.string.relaychannel_peer_did_not_confirm_receipt), peer = peerName)
                    }
                }
            } catch (e: Exception) {
                try {
                    socket.close()
                } catch (ignored: Exception) {
                    FlowLog.w("RelayChannelService", "swallowed exception", ignored)
                }

                throw e
            }
        } catch (e: SecurityException) {
            RelayChannelResult(false, t(R.string.relaychannel_bluetooth_permission_not_granted_allow))
        } catch (e: Exception) {
            RelayChannelResult(false, t(R.string.relaychannel_bluetooth_send_failed) + (e.message ?: ""))
        }
    }

}

/**
 * NFC 接力通道（Android 原生 NfcAdapter）：
 *  - 发送：HCE（HostApduService）模拟 ISO-DEP 卡片，由对端读卡器模式分片读取；或把接力包写入 NFC 标签；
 *  - 接收：enableReaderMode 读取 NDEF 标签 / 对端 HCE 卡片，或通过 ACTION_NDEF_DISCOVERED 拉起应用接收；
 *  - NDEF 载荷超过 16KB 时自动降级为仅会话索引（完整内容请使用 Wi-Fi/蓝牙/系统分享）。
 */
object NfcRelayChannel {
    const val MIME_TYPE = "application/vnd.flownote.relay"
    const val MAX_PAYLOAD_BYTES = 16 * 1024

    private fun adapter(context: Context): NfcAdapter? {
        return try {
            val manager = context.applicationContext.getSystemService(Context.NFC_SERVICE) as? NfcManager
            manager?.defaultAdapter
        } catch (e: Exception) {
            null
        }
    }

    fun isSupported(context: Context): Boolean = adapter(context) != null

    fun isEnabled(context: Context): Boolean {
        return try {
            adapter(context)?.isEnabled == true
        } catch (e: Exception) {
            false
        }
    }

    fun buildNdefMessage(json: String): NdefMessage? {
        // 标签上只允许写密文信封，避免明文笔记落到实体标签上。
        if (!RelayCrypto.isEnvelope(json)) return null
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty() || bytes.size > MAX_PAYLOAD_BYTES) return null
        val record = NdefRecord(
            NdefRecord.TNF_MIME_MEDIA,
            MIME_TYPE.toByteArray(Charsets.US_ASCII),
            ByteArray(0),
            bytes
        )
        return NdefMessage(arrayOf(record))
    }

    /** 根据载荷大小选择完整接力包或仅索引包（完整包超过 16KB 时强制降级为仅会话索引）。 */
    fun payloadForPackage(pkg: RelayPackage): String {
        val full = RelayService.toJson(pkg)
        return if (RelayService.byteSize(full) <= MAX_PAYLOAD_BYTES) full else RelayService.toIndexJson(pkg)
    }

    /** 发送端统一封装：按 16KB 上限选择完整包/索引包，再用配对码密封成密文；超限或加密失败返回 null。 */
    fun sealedPayloadForPackage(pkg: RelayPackage, code: String): String? {
        val full = RelayService.toJson(pkg)
        val index = RelayService.toIndexJson(pkg)
        val candidates = if (RelayService.byteSize(full) <= MAX_PAYLOAD_BYTES) listOf(full, index) else listOf(index)
        for (json in candidates) {
            val sealed = RelayCrypto.sealOrNull(code, json) ?: return null
            if (RelayService.byteSize(sealed) <= MAX_PAYLOAD_BYTES) return sealed
        }
        return null
    }

    fun parseNdefMessage(message: NdefMessage?): String? {
        if (message == null) return null
        // 只接受 FlowNote 自己写入的 MIME 记录，避免任意 NDEF 文本载荷被当作接力包自动解析。
        for (record in message.records) {
            val mime = String(record.type ?: ByteArray(0), Charsets.US_ASCII)
            if (record.tnf == NdefRecord.TNF_MIME_MEDIA && mime == MIME_TYPE) {
                return String(record.payload ?: ByteArray(0), Charsets.UTF_8)
            }
        }
        return null
    }

    /** 发送端：通过 HCE（HostApduService）把接力包暴露给另一台设备的 NFC 读卡器模式读取；只暴露密文。 */
    fun enableHce(payload: String, code: String): Boolean {
        return try {
            val sealed = RelayCrypto.sealOrNull(code, payload) ?: return false
            FlowNoteHceService.activePayload = sealed
            true
        } catch (e: Exception) {
            false
        }
    }

    fun disableHce() {
        FlowNoteHceService.activePayload = ""
    }

    private fun readerFlags(): Int =
        NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V

    fun enableReader(activity: Activity, onPayload: (String) -> Unit): Boolean {
        return try {
            val nfc = adapter(activity) ?: return false
            nfc.enableReaderMode(activity, { tag ->
                try {
                    var payload: String? = null
                    val ndef = Ndef.get(tag)
                    if (ndef != null) {
                        try {
                            ndef.connect()
                            val msg = ndef.ndefMessage
                            payload = parseNdefMessage(msg)
                        } catch (e: Exception) {
                            FlowLog.w("RelayChannelService", "swallowed exception", e)
                        }

finally {
                            try {
                                ndef.close()
                            } catch (ignored: Exception) {
                                FlowLog.w("RelayChannelService", "swallowed exception", ignored)
                            }

                        }
                    }
                    if (payload.isNullOrEmpty()) payload = readHce(tag)
                    if (!payload.isNullOrEmpty()) onPayload(payload)
                } catch (e: Exception) {
                    FlowLog.w("RelayChannelService", "swallowed exception", e)
                }

            }, readerFlags(), null)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun endsWith9000(resp: ByteArray?): Boolean {
        if (resp == null || resp.size < 2) return false
        return (resp[resp.size - 2].toInt() and 0xFF) == 0x90 && (resp[resp.size - 1].toInt() and 0xFF) == 0x00
    }

    /** 读取对端 FlowNote HCE 发送的接力包（自定义 AID 分片 APDU 协议）。 */
    private fun readHce(tag: Tag): String? {
        return try {
            val iso = IsoDep.get(tag) ?: return null
            iso.connect()
            try {
                val aid = FlowNoteHceService.AID
                val select = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, aid.size.toByte()) + aid
                if (!endsWith9000(iso.transceive(select))) return null
                val lenResp = iso.transceive(byteArrayOf(0x80.toByte(), 0x00, 0x00, 0x00, 0x00))
                if (!endsWith9000(lenResp) || lenResp.size < 6) return null
                val total = ((lenResp[0].toInt() and 0xFF) shl 24) or
                    ((lenResp[1].toInt() and 0xFF) shl 16) or
                    ((lenResp[2].toInt() and 0xFF) shl 8) or
                    (lenResp[3].toInt() and 0xFF)
                // 分片协议偏移为 16 位（P1P2），载荷必须小于 65536 字节；应用层保证 NFC 载荷 ≤ 16KB
                if (total <= 0 || total > 60 * 1024) return null
                val out = ByteArrayOutputStream()
                var offset = 0
                while (offset < total) {
                    val cmd = byteArrayOf(
                        0x80.toByte(), 0x01,
                        ((offset shr 8) and 0xFF).toByte(),
                        (offset and 0xFF).toByte(),
                        0x00
                    )
                    val resp = iso.transceive(cmd)
                    if (!endsWith9000(resp) || resp.size <= 2) break
                    out.write(resp, 0, resp.size - 2)
                    offset += resp.size - 2
                }
                // HCE 侧只提供密文信封；读到的不是密文一律视为读取失败。
                val text = if (out.size() == total) String(out.toByteArray(), Charsets.UTF_8) else ""
                if (RelayCrypto.isEnvelope(text)) text else null
            } finally {
                try {
                    iso.close()
                } catch (e: Exception) {
                    FlowLog.w("RelayChannelService", "swallowed exception", e)
                }

            }
        } catch (e: Exception) {
            null
        }
    }

    fun disableReader(activity: Activity) {
        try {
            adapter(activity)?.disableReaderMode(activity)
        } catch (e: Exception) {
            FlowLog.w("RelayChannelService", "swallowed exception", e)
        }

    }

    /** 写入 NFC 标签模式：读取模式回调中把接力包 NDEF 写入标签（支持已格式化与可格式化标签）。 */
    fun enableWriter(activity: Activity, message: NdefMessage, onResult: (Boolean, String) -> Unit): Boolean {
        return try {
            val nfc = adapter(activity) ?: return false
            nfc.enableReaderMode(activity, { tag: Tag ->
                val ok = writeTag(tag, message)
                disableReader(activity)
                onResult(ok, if (ok) t(R.string.relaychannel_nfc_tag_written) else t(R.string.relaychannel_failed_to_write_nfc_tag))
            }, readerFlags(), null)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun writeTag(tag: Tag, message: NdefMessage): Boolean {
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            try {
                ndef.connect()
                if (!ndef.isWritable) return false
                ndef.writeNdefMessage(message)
                return true
            } catch (e: Exception) {
                return false
            } finally {
                try {
                    ndef.close()
                } catch (ignored: Exception) {
                    FlowLog.w("RelayChannelService", "swallowed exception", ignored)
                }

            }
        }
        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            try {
                formatable.connect()
                formatable.format(message)
                return true
            } catch (e: Exception) {
                return false
            } finally {
                try {
                    formatable.close()
                } catch (ignored: Exception) {
                    FlowLog.w("RelayChannelService", "swallowed exception", ignored)
                }

            }
        }
        return false
    }
}
