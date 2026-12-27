package com.flownote.learning.model

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 接力传输层加密与对端证明（仅用 javax.crypto / java.security，无第三方依赖）。
 *
 * 密文信封（文本，便于复用现有「4 字节长度前缀 + UTF-8 文本」帧格式）：
 * [ENVELOPE_PREFIX] + Base64( 版本字节 | 16 字节随机 salt | 12 字节随机 IV | AES-GCM 密文+128bit tag )
 *
 * - 密钥：PBKDF2WithHmacSHA256(配对码, salt, 100000 次, 256 bit)，每个信封独立随机 salt。
 * - 封装：AES/GCM/NoPadding，12 字节随机 IV，128 bit 认证标签，AAD 绑定协议上下文。
 * - 解封：任何失败（不是本协议前缀、Base64 非法、长度不足、版本不符、GCM tag 校验失败、
 *   配对码格式非法）一律返回 null；GCM 在 tag 校验通过前不会输出任何明文，因此不存在「部分明文」。
 * - 严禁明文回退：[open] 失败就是失败，调用方不得再按明文处理；接收边界用 [isEnvelope]
 *   判定载荷必须是密文，明文帧在通道层直接拒绝。
 */
object RelayCrypto {
    /** 密文信封固定前缀：接收边界据此判定「这是密文」，明文载荷一律拒绝。 */
    const val ENVELOPE_PREFIX = "FNR1."

    private const val VERSION: Byte = 1
    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val AES_ALGORITHM = "AES"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val PBKDF2_ITERATIONS = 100_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val HEADER_BYTES = 1 + SALT_BYTES + IV_BYTES
    private const val MIN_ENVELOPE_CHARS = 64
    private const val MAX_ENVELOPE_CHARS = 8 * 1024 * 1024
    private const val AUTH_DOMAIN = "flownote-relay-auth|"
    private const val HEX_DIGITS = "0123456789abcdef"

    /** AAD：把密文绑定到本协议上下文，避免同一密钥下跨协议复用。 */
    private val aad: ByteArray = "flownote-relay-v1".toByteArray(Charsets.UTF_8)

    private val random = SecureRandom()

    /** 载荷是否为本协议密封的密文信封（只做前缀判定，不做任何解密）。 */
    fun isEnvelope(text: String): Boolean = text.startsWith(ENVELOPE_PREFIX)

    /**
     * 用配对码把明文封装成密文信封。
     * 参数非法（配对码不是 6 位数字、明文为空）或底层加密失败时抛出异常；
     * 通道层请用 [sealOrNull]，避免把异常带到协程外。
     */
    fun seal(code: String, plaintext: String): String {
        require(RelayPairing.isValidFormat(code)) { "invalid pairing code" }
        require(plaintext.isNotEmpty()) { "empty relay payload" }
        val salt = ByteArray(SALT_BYTES)
        random.nextBytes(salt)
        val iv = ByteArray(IV_BYTES)
        random.nextBytes(iv)
        val key = deriveKey(code, salt)
        val body: ByteArray = try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, AES_ALGORITHM), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        } finally {
            key.fill(0)
        }
        val out = ByteArray(HEADER_BYTES + body.size)
        out[0] = VERSION
        System.arraycopy(salt, 0, out, 1, SALT_BYTES)
        System.arraycopy(iv, 0, out, 1 + SALT_BYTES, IV_BYTES)
        System.arraycopy(body, 0, out, HEADER_BYTES, body.size)
        return ENVELOPE_PREFIX + Base64.getEncoder().encodeToString(out)
    }

    /** [seal] 的不抛异常版本：失败返回 null，调用方必须把 null 当作发送失败处理。 */
    fun sealOrNull(code: String, plaintext: String): String? = try {
        seal(code, plaintext)
    } catch (e: Exception) {
        null
    }

    /**
     * 用配对码解封密文信封；任何失败都返回 null（绝不抛异常、绝不返回部分明文）。
     * 解封失败只能当作失败处理，禁止回退为按明文解析。
     */
    fun open(code: String, envelope: String): String? {
        if (!RelayPairing.isValidFormat(code)) return null
        if (!isEnvelope(envelope)) return null
        if (envelope.length < MIN_ENVELOPE_CHARS || envelope.length > MAX_ENVELOPE_CHARS) return null
        return try {
            val raw = Base64.getDecoder().decode(envelope.substring(ENVELOPE_PREFIX.length))
            if (raw.size <= HEADER_BYTES) return null
            if (raw[0] != VERSION) return null
            val salt = raw.copyOfRange(1, 1 + SALT_BYTES)
            val iv = raw.copyOfRange(1 + SALT_BYTES, HEADER_BYTES)
            val body = raw.copyOfRange(HEADER_BYTES, raw.size)
            val key = deriveKey(code, salt)
            try {
                val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, AES_ALGORITHM), GCMParameterSpec(TAG_BITS, iv))
                cipher.updateAAD(aad)
                // GCM tag 校验失败时 doFinal 抛异常，不会产生任何明文输出
                String(cipher.doFinal(body), Charsets.UTF_8)
            } finally {
                key.fill(0)
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 载荷指纹（SHA-256 十六进制）：用于把配对码试错次数绑定到具体载荷。 */
    fun fingerprint(text: String): String = try {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_DIGITS[v ushr 4])
            sb.append(HEX_DIGITS[v and 0x0F])
        }
        sb.toString()
    } catch (e: Exception) {
        // SHA-256 在 Android 上必然可用；极端兜底也要保持确定性，避免计数键为空
        "fallback:" + text.length + ":" + text.hashCode()
    }

    /** 生成一次性挑战值（对端证明用）。 */
    fun newChallenge(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /**
     * 对端证明：HMAC-SHA256(PBKDF2(配对码, salt=挑战值), 协议域 + 挑战值)，十六进制。
     * 只有持有同一配对码的一端才能算出正确证明。
     */
    fun prove(code: String, challenge: String): String {
        require(RelayPairing.isValidFormat(code)) { "invalid pairing code" }
        require(challenge.isNotEmpty()) { "empty challenge" }
        val key = deriveKey(code, challenge.toByteArray(Charsets.UTF_8))
        return try {
            val mac = Mac.getInstance(HMAC_ALGORITHM)
            mac.init(SecretKeySpec(key, HMAC_ALGORITHM))
            toHex(mac.doFinal((AUTH_DOMAIN + challenge).toByteArray(Charsets.UTF_8)))
        } finally {
            key.fill(0)
        }
    }

    /** 恒定时间校验对端证明；配对码错误或证明被篡改返回 false。 */
    fun verifyProof(code: String, challenge: String, proof: String): Boolean {
        if (proof.isEmpty() || challenge.isEmpty()) return false
        val expected = try {
            prove(code, challenge)
        } catch (e: Exception) {
            return false
        }
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            proof.toByteArray(Charsets.UTF_8)
        )
    }

    private fun deriveKey(code: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(code.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun toHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = HEX_DIGITS[v ushr 4]
            chars[i * 2 + 1] = HEX_DIGITS[v and 0x0F]
        }
        return String(chars)
    }
}
