package com.flownote.learning.model

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 接力配对码（RelayPairing）契约测试：格式校验、PBKDF2+HMAC 签名/验签、有效期语义。
 *
 * 只读现有实现，不修改被测代码。RelayPairing 是纯 JVM 逻辑（无 Android API），
 * 放在 androidTest 是为了与 RelayService 的包级验签一起在设备上跑一遍。
 *
 * 注意：RelayPairing 是全局单例且带可变状态，每个用例前后都 clear()。
 */
@RunWith(AndroidJUnit4::class)
class RelayPairingContractTest {

    private val payload = "v1|pkg-1|checksum"
    private val hexDigits = "0123456789abcdef"

    @Before
    fun setUp() {
        RelayPairing.clear()
    }

    @After
    fun tearDown() {
        RelayPairing.clear()
    }

    // ---------- 常量 ----------

    @Test
    fun constants_matchDocumentedContract() {
        assertEquals(6, RelayPairing.CODE_LENGTH)
        assertEquals(5, RelayPairing.MAX_ATTEMPTS)
        assertEquals(10L * 60 * 1000, RelayPairing.CODE_TTL_MS)
    }

    // ---------- isValidFormat ----------

    @Test
    fun isValidFormat_acceptsExactlySixAsciiDigits() {
        assertTrue(RelayPairing.isValidFormat("000000"))
        assertTrue(RelayPairing.isValidFormat("123456"))
        assertTrue(RelayPairing.isValidFormat("999999"))
    }

    @Test
    fun isValidFormat_rejectsWrongLength() {
        assertFalse(RelayPairing.isValidFormat(""))
        assertFalse(RelayPairing.isValidFormat("12345"))
        assertFalse(RelayPairing.isValidFormat("1234567"))
    }

    @Test
    fun isValidFormat_rejectsNonAsciiDigits() {
        assertFalse(RelayPairing.isValidFormat("12345a"))
        assertFalse(RelayPairing.isValidFormat("12 456"))
        assertFalse(RelayPairing.isValidFormat("-12345"))
        assertFalse(RelayPairing.isValidFormat("+12345"))
        // 全角数字 １２３４５６：实现按 '0'..'9' 判断，必须拒绝
        assertFalse(RelayPairing.isValidFormat("\uFF11\uFF12\uFF13\uFF14\uFF15\uFF16"))
    }

    // ---------- newCode / newSalt ----------

    @Test
    fun newCode_isAlwaysSixDigits() {
        repeat(20) {
            val code = RelayPairing.newCode()
            assertEquals(RelayPairing.CODE_LENGTH, code.length)
            assertTrue(RelayPairing.isValidFormat(code))
        }
    }

    @Test
    fun newCode_doesNotChangeCurrentCode() {
        val issuedAt = 1_700_000_000_000L
        val rotated = RelayPairing.rotate(issuedAt)

        RelayPairing.newCode()

        assertEquals(rotated, RelayPairing.current(issuedAt))
    }

    @Test
    fun newSalt_isLowercaseHexOfSixteenBytes() {
        val salt = RelayPairing.newSalt()
        assertEquals(32, salt.length)
        assertTrue(salt.all { it in hexDigits })
        assertNotEquals("两次生成的盐不应相同", salt, RelayPairing.newSalt())
    }

    // ---------- sign / verify ----------

    @Test
    fun sign_isDeterministicLowercaseHexHmac() {
        val salt = RelayPairing.newSalt()
        val tag = RelayPairing.sign("123456", salt, payload)

        assertEquals("HMAC-SHA256 输出 32 字节 = 64 位十六进制", 64, tag.length)
        assertTrue(tag.all { it in hexDigits })
        assertEquals(tag, RelayPairing.sign("123456", salt, payload))
    }

    @Test
    fun sign_differsForDifferentCodeSaltAndPayload() {
        val salt = RelayPairing.newSalt()
        val otherSalt = RelayPairing.newSalt()
        val tag = RelayPairing.sign("123456", salt, payload)

        assertNotEquals(tag, RelayPairing.sign("654321", salt, payload))
        assertNotEquals(tag, RelayPairing.sign("123456", otherSalt, payload))
        assertNotEquals(tag, RelayPairing.sign("123456", salt, payload + "x"))
    }

    @Test
    fun verify_acceptsMatchingCodeSaltPayloadAndTag() {
        val salt = RelayPairing.newSalt()
        val tag = RelayPairing.sign("123456", salt, payload)

        assertTrue(RelayPairing.verify("123456", salt, payload, tag))
    }

    @Test
    fun verify_rejectsWrongCode() {
        val salt = RelayPairing.newSalt()
        val tag = RelayPairing.sign("123456", salt, payload)

        assertFalse(RelayPairing.verify("654321", salt, payload, tag))
        assertFalse(RelayPairing.verify("123457", salt, payload, tag))
    }

    @Test
    fun verify_rejectsTamperedPayload() {
        val salt = RelayPairing.newSalt()
        val tag = RelayPairing.sign("123456", salt, payload)

        assertFalse(RelayPairing.verify("123456", salt, payload + "x", tag))
    }

    @Test
    fun verify_rejectsDifferentSalt() {
        val salt = RelayPairing.newSalt()
        val otherSalt = RelayPairing.newSalt()
        val tag = RelayPairing.sign("123456", salt, payload)

        assertFalse(RelayPairing.verify("123456", otherSalt, payload, tag))
    }

    @Test
    fun verify_rejectsTamperedTag() {
        val salt = RelayPairing.newSalt()
        val tag = RelayPairing.sign("123456", salt, payload)
        val tampered = if (tag.startsWith("0")) "1" + tag.substring(1) else "0" + tag.substring(1)

        assertNotEquals(tag, tampered)
        assertFalse(RelayPairing.verify("123456", salt, payload, tampered))
    }

    @Test
    fun verify_rejectsEmptyTag() {
        val salt = RelayPairing.newSalt()

        assertFalse(RelayPairing.verify("123456", salt, payload, ""))
    }

    @Test
    fun verify_rejectsMalformedCodeWithoutThrowing() {
        val salt = RelayPairing.newSalt()
        val tag = RelayPairing.sign("123456", salt, payload)

        assertFalse(RelayPairing.verify("12345", salt, payload, tag))
        assertFalse(RelayPairing.verify("abcdef", salt, payload, tag))
        assertFalse(RelayPairing.verify("", salt, payload, tag))
    }

    @Test
    fun verify_rejectsMalformedSaltWithoutThrowing() {
        // verify 内部捕获异常：盐非法时返回 false 而不是抛出
        assertFalse(RelayPairing.verify("123456", "abc", payload, "deadbeef"))
        assertFalse(RelayPairing.verify("123456", "zz", payload, "deadbeef"))
        assertFalse(RelayPairing.verify("123456", "", payload, "deadbeef"))
    }

    @Test
    fun sign_throwsOnMalformedSalt() {
        // sign 不捕获异常：require(salt.isNotEmpty()) 直接抛 IllegalArgumentException
        var thrown: Exception? = null
        try {
            RelayPairing.sign("123456", "abc", payload)
        } catch (e: Exception) {
            thrown = e
        }

        assertTrue(
            "非法盐应当抛 IllegalArgumentException，实际为 " + thrown,
            thrown is IllegalArgumentException
        )
    }

    // ---------- 有效期 ----------

    @Test
    fun rotate_current_isValidUntilTtlExpires() {
        val issuedAt = 1_700_000_000_000L
        val code = RelayPairing.rotate(issuedAt)

        assertTrue(RelayPairing.isValidFormat(code))
        assertEquals(code, RelayPairing.current(issuedAt))
        assertEquals(code, RelayPairing.current(issuedAt + RelayPairing.CODE_TTL_MS))
        assertNull(RelayPairing.current(issuedAt + RelayPairing.CODE_TTL_MS + 1))
        assertNull("now 早于签发时间视为无效", RelayPairing.current(issuedAt - 1))
    }

    @Test
    fun remainingMs_countsDownAndIsZeroWhenExpired() {
        val issuedAt = 1_700_000_000_000L
        RelayPairing.rotate(issuedAt)

        assertEquals(RelayPairing.CODE_TTL_MS, RelayPairing.remainingMs(issuedAt))
        assertEquals(
            RelayPairing.CODE_TTL_MS - 1_000L,
            RelayPairing.remainingMs(issuedAt + 1_000L)
        )
        assertEquals(0L, RelayPairing.remainingMs(issuedAt + RelayPairing.CODE_TTL_MS + 1))
    }

    @Test
    fun clear_invalidatesCurrentCode() {
        val issuedAt = 1_700_000_000_000L
        RelayPairing.rotate(issuedAt)

        RelayPairing.clear()

        assertNull(RelayPairing.current(issuedAt))
        assertEquals(0L, RelayPairing.remainingMs(issuedAt))
    }
}
