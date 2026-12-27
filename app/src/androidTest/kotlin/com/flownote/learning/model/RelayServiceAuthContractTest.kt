package com.flownote.learning.model

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 接力包配对码签名（RelayService.sign / hasAuth / verifyAuth / authPayload）契约测试。
 *
 * 只读现有实现，不修改被测代码。覆盖：
 * - 未签名包一律拒绝；
 * - 正确配对码验签通过、错误配对码验签失败；
 * - authPayload 覆盖的字段被篡改后签名失效；
 * - authPayload 之外的字段（note / trimmed / sessionsJson）变化不改变签名；
 * - 签名可随 JSON 线格式往返。
 */
@RunWith(AndroidJUnit4::class)
class RelayServiceAuthContractTest {

    private val code = "123456"

    private fun packageFor(
        sessionsJson: String = "[]",
        checksum: String = RelayService.checksumOf(sessionsJson)
    ): RelayPackage = RelayPackage(
        packageId = "pkg-1",
        createdAt = 1_700_000_000_000L,
        sessionId = "s1",
        sessionTitle = "title",
        course = "course",
        noteCount = 2,
        doubtCount = 1,
        sessionsJson = sessionsJson,
        byteSize = 128,
        scrollOffset = 0L,
        distributedSessionId = "dist-1",
        checksum = checksum
    )

    @Test
    fun unsignedPackage_isRejected() {
        val pkg = packageFor()

        assertFalse(RelayService.hasAuth(pkg))
        assertFalse("未签名包必须拒绝", RelayService.verifyAuth(pkg, code))
    }

    @Test
    fun sign_thenVerifyAuth_succeedsForCorrectCodeOnly() {
        val signed = RelayService.sign(packageFor(), code)

        assertTrue(RelayService.hasAuth(signed))
        assertEquals("盐为 16 字节十六进制", 32, signed.authSalt.length)
        assertEquals("签名为 HMAC-SHA256 十六进制", 64, signed.auth.length)
        assertTrue(RelayService.verifyAuth(signed, code))
        assertFalse(RelayService.verifyAuth(signed, "654321"))
        assertFalse(RelayService.verifyAuth(signed, "12345"))
    }

    @Test
    fun sign_usesFreshSaltPerCall() {
        val pkg = packageFor()
        val first = RelayService.sign(pkg, code)
        val second = RelayService.sign(pkg, code)

        assertNotEquals("每个包独立随机盐", first.authSalt, second.authSalt)
        assertNotEquals(first.auth, second.auth)
        assertTrue(RelayService.verifyAuth(first, code))
        assertTrue(RelayService.verifyAuth(second, code))
    }

    @Test
    fun verifyAuth_rejectsTamperedSignedFields() {
        val signed = RelayService.sign(packageFor(), code)

        assertFalse(RelayService.verifyAuth(signed.copy(checksum = "tampered"), code))
        assertFalse(RelayService.verifyAuth(signed.copy(noteCount = signed.noteCount + 1), code))
        assertFalse(RelayService.verifyAuth(signed.copy(sessionId = "other"), code))
        assertFalse(RelayService.verifyAuth(signed.copy(createdAt = signed.createdAt + 1), code))
        assertFalse(RelayService.verifyAuth(signed.copy(packageId = "pkg-2"), code))
        assertFalse(RelayService.verifyAuth(signed.copy(course = "other"), code))
    }

    @Test
    fun verifyAuth_ignoresFieldsOutsideAuthPayload() {
        // authPayload 不含 note / trimmed / sessionsJson：这三项变化不改变签名。
        // 内容被替换的防护由 fromJson 的 checksum 校验承担。
        val signed = RelayService.sign(packageFor(), code)

        assertTrue(RelayService.verifyAuth(signed.copy(note = "补充说明"), code))
        assertTrue(RelayService.verifyAuth(signed.copy(trimmed = true), code))
        assertTrue(RelayService.verifyAuth(signed.copy(sessionsJson = "[{}]"), code))
    }

    @Test
    fun authPayload_ignoresMutableFieldsButTracksSignedOnes() {
        val pkg = packageFor()
        val payload = RelayService.authPayload(pkg)

        assertEquals(
            payload,
            RelayService.authPayload(pkg.copy(note = "x", trimmed = true, sessionsJson = "abc"))
        )
        assertNotEquals(payload, RelayService.authPayload(pkg.copy(checksum = "other")))
        assertNotEquals(payload, RelayService.authPayload(pkg.copy(sessionId = "other")))
        assertNotEquals(payload, RelayService.authPayload(pkg.copy(scrollOffset = 1L)))
    }

    @Test
    fun verifyAuth_rejectsStrippedSignature() {
        val signed = RelayService.sign(packageFor(), code)

        assertFalse(RelayService.hasAuth(signed.copy(auth = "")))
        assertFalse(RelayService.verifyAuth(signed.copy(auth = ""), code))
        assertFalse(RelayService.hasAuth(signed.copy(authSalt = "")))
        assertFalse(RelayService.verifyAuth(signed.copy(authSalt = ""), code))
    }

    @Test
    fun signedPackage_survivesJsonRoundTrip() {
        val signed = RelayService.sign(packageFor(), code)
        val json = RelayService.toJson(signed)

        val parsed = RelayService.fromJson(json)

        assertNotNull("带签名的包应当能解析回来", parsed)
        assertEquals(signed.authSalt, parsed!!.authSalt)
        assertEquals(signed.auth, parsed.auth)
        assertTrue(RelayService.hasAuth(parsed))
        assertTrue(RelayService.verifyAuth(parsed, code))
        assertFalse(RelayService.verifyAuth(parsed, "654321"))
    }

    @Test
    fun fromJson_rejectsTamperedSessionsJson() {
        val signed = RelayService.sign(packageFor(), code)
        // 内容被替换但保留原 checksum：fromJson 必须因校验和不匹配而拒绝
        val tamperedJson = RelayService.toJson(signed.copy(sessionsJson = "[{}]"))

        assertNull("篡改内容后必须解析失败", RelayService.fromJson(tamperedJson))
        // 对照：未篡改的包仍可解析
        assertNotNull(RelayService.fromJson(RelayService.toJson(signed)))
    }
}
