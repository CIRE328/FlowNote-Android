package com.flownote.learning.model

import android.nfc.cardemulation.HostApduService
import android.os.Bundle

/**
 * NFC HCE 发送端（Android 原生 HostApduService）：
 * 通过自定义 AID 模拟 ISO-DEP 智能卡，把接力包 JSON 以分片 APDU 形式提供给另一台设备的读卡器模式读取。
 * 协议：SELECT AID(F04C4F574E4F5445) → 取长度(INS=0x00) → 按偏移分片读取(INS=0x01, P1P2=offset, 每片≤200B)。
 */
class FlowNoteHceService : HostApduService() {

    override fun processCommandApdu(apdu: ByteArray?, extras: Bundle?): ByteArray {
        if (apdu == null || apdu.size < 4) return sw(0x6F00)
        val ins = apdu[1].toInt() and 0xFF
        return when (ins) {
            0xA4 -> sw(0x9000)
            0x00 -> {
                val data = activeBytes
                val out = ByteArray(6)
                out[0] = ((data.size shr 24) and 0xFF).toByte()
                out[1] = ((data.size shr 16) and 0xFF).toByte()
                out[2] = ((data.size shr 8) and 0xFF).toByte()
                out[3] = (data.size and 0xFF).toByte()
                out[4] = 0x90.toByte()
                out[5] = 0x00
                out
            }
            0x01 -> {
                val data = activeBytes
                val offset = ((apdu[2].toInt() and 0xFF) shl 8) or (apdu[3].toInt() and 0xFF)
                if (offset >= data.size) {
                    sw(0x9000)
                } else {
                    val chunk = Math.min(200, data.size - offset)
                    val out = ByteArray(chunk + 2)
                    System.arraycopy(data, offset, out, 0, chunk)
                    out[chunk] = 0x90.toByte()
                    out[chunk + 1] = 0x00
                    out
                }
            }
            else -> sw(0x6D00)
        }
    }

    override fun onDeactivated(reason: Int) {
        // 一次读取会话结束即清除载荷，避免锁屏/退后台后仍被外部读卡器读取；需再次碰一碰时由页面重新开启。
        activePayload = ""
    }

    private fun sw(code: Int): ByteArray = byteArrayOf(((code shr 8) and 0xFF).toByte(), (code and 0xFF).toByte())

    companion object {
        const val AID_HEX = "F04C4F574E4F5445"
        val AID: ByteArray = hexToBytes(AID_HEX)

        @Volatile
        var activePayload: String = ""
            set(value) {
                field = value
                activeBytes = value.toByteArray(Charsets.UTF_8)
            }

        @Volatile
        private var activeBytes: ByteArray = ByteArray(0)

        private fun hexToBytes(hex: String): ByteArray {
            val out = ByteArray(hex.length / 2)
            for (i in out.indices) {
                out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            return out
        }
    }
}
