package com.flownote.learning.model

import android.nfc.cardemulation.HostApduService
import android.os.Bundle

/**
 * NFC HCE 发送端（Android 原生 HostApduService）：
 * 通过自定义 AID 模拟 ISO-DEP 智能卡，把接力包以分片 APDU 形式提供给另一台设备的读卡器模式读取。
 * 协议：SELECT AID(F04C4F574E4F5445) → 取长度(INS=0x00) → 按偏移分片读取(INS=0x01, P1P2=offset, 每片≤200B)。
 * 载荷必须是 [RelayCrypto] 密封后的密文信封：未密封或已清空时对取长度/分片读取一律回 0x6985，
 * 没有配对码的读卡器拿到的只是无意义密文。
 */
class FlowNoteHceService : HostApduService() {

    override fun processCommandApdu(apdu: ByteArray?, extras: Bundle?): ByteArray {
        if (apdu == null || apdu.size < 4) return sw(0x6F00)
        val ins = apdu[1].toInt() and 0xFF
        return when (ins) {
            // SELECT：只接受本应用的 AID，其它 AID 一律拒绝，避免被任意读卡器当作万能卡探测。
            0xA4 -> {
                val lc = if (apdu.size > 4) apdu[4].toInt() and 0xFF else 0
                val aid = if (lc > 0 && apdu.size >= 5 + lc) apdu.copyOfRange(5, 5 + lc) else ByteArray(0)
                if (aid.contentEquals(AID)) sw(0x9000) else sw(0x6A82)
            }
            0x00 -> {
                val data = activeSealedBytes()
                if (data.isEmpty()) return sw(0x6985)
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
                val data = activeSealedBytes()
                if (data.isEmpty()) return sw(0x6985)
                val offset = ((apdu[2].toInt() and 0xFF) shl 8) or (apdu[3].toInt() and 0xFF)
                if (offset >= data.size) {
                    sw(0x9000)
                } else {
                    val chunk = minOf(200, data.size - offset)
                    val out = ByteArray(chunk + 2)
                    data.copyInto(out, 0, offset, offset + chunk)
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

        /** 只对外提供密文信封：未密封（明文）或已清空的载荷一律视为无可用数据。 */
        private fun activeSealedBytes(): ByteArray =
            if (RelayCrypto.isEnvelope(activePayload)) activeBytes else ByteArray(0)

        private fun hexToBytes(hex: String): ByteArray {
            val out = ByteArray(hex.length / 2)
            for (i in out.indices) {
                out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            return out
        }
    }
}
