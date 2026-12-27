package com.flownote.learning.model

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 接力配对码：发送端生成临时 6 位数字码并当面/口头告知接收端，
 * 接收端必须输入同一码才能验证并合并接力包。
 *
 * 签名方式：PBKDF2-HMAC-SHA256(code, salt) 派生密钥 → HMAC-SHA256(包元数据 + 内容校验和)。
 * - 每个包带独立随机盐，避免同一配对码下的签名可复用。
 * - 慢哈希提高离线穷举 10^6 个配对码的成本（6 位码本身熵有限，这是配对码方案的固有上限）。
 * - 配对码只在发送端内存中保留 [CODE_TTL_MS]，过期即失效，需要重新生成。
 */
object RelayPairing {
    const val CODE_LENGTH = 6
    const val CODE_TTL_MS: Long = 10L * 60 * 1000
    /** 接收端单个接力包允许的配对码试错次数，超过即作废。 */
    const val MAX_ATTEMPTS = 5

    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val PBKDF2_ITERATIONS = 100_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16

    private val random = SecureRandom()

    @Volatile
    private var currentCode: String = ""

    @Volatile
    private var issuedAt: Long = 0L

    /** 生成一个新的 6 位配对码（不改变当前生效的码）。 */
    fun newCode(): String {
        val value = random.nextInt(1_000_000)
        return value.toString().padStart(CODE_LENGTH, '0')
    }

    fun isValidFormat(code: String): Boolean =
        code.length == CODE_LENGTH && code.all { it in '0'..'9' }

    /** 当前生效的配对码；未生成或已过期返回 null。 */
    fun current(now: Long = System.currentTimeMillis()): String? {
        val code = currentCode
        if (code.isEmpty()) return null
        if (now - issuedAt < 0 || now - issuedAt > CODE_TTL_MS) return null
        return code
    }

    /** 当前配对码剩余有效时间（毫秒）；无有效码返回 0。 */
    fun remainingMs(now: Long = System.currentTimeMillis()): Long {
        if (current(now) == null) return 0L
        return (CODE_TTL_MS - (now - issuedAt)).coerceAtLeast(0L)
    }

    /** 重新生成并启用一个新的配对码。 */
    fun rotate(now: Long = System.currentTimeMillis()): String {
        val code = newCode()
        currentCode = code
        issuedAt = now
        return code
    }

    fun clear() {
        currentCode = ""
        issuedAt = 0L
    }

    fun newSalt(): String {
        val bytes = ByteArray(SALT_BYTES)
        random.nextBytes(bytes)
        return toHex(bytes)
    }

    /** 计算配对码签名（十六进制）。 */
    fun sign(code: String, saltHex: String, payload: String): String {
        val key = deriveKey(code, saltHex)
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(key, HMAC_ALGORITHM))
        return toHex(mac.doFinal(payload.toByteArray(Charsets.UTF_8)))
    }

    /** 恒定时间比较，避免通过响应时间逐位猜测签名。 */
    fun verify(code: String, saltHex: String, payload: String, tagHex: String): Boolean {
        if (!isValidFormat(code) || tagHex.isEmpty()) return false
        val expected = try {
            sign(code, saltHex, payload)
        } catch (e: Exception) {
            return false
        }
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            tagHex.toByteArray(Charsets.UTF_8)
        )
    }

    private fun deriveKey(code: String, saltHex: String): ByteArray {
        val salt = fromHex(saltHex)
        require(salt.isNotEmpty()) { "invalid salt" }
        val spec = PBEKeySpec(code.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun toHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = digits[v ushr 4]
            chars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(chars)
    }

    private fun fromHex(text: String): ByteArray {
        if (text.isEmpty() || text.length % 2 != 0) return ByteArray(0)
        val out = ByteArray(text.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(text[i * 2], 16)
            val lo = Character.digit(text[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return ByteArray(0)
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
