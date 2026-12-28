package com.flownote.learning

import com.flownote.learning.data.Storage
import com.flownote.learning.domain.MediaUseCases
import com.flownote.learning.domain.RelayUseCases
import com.flownote.learning.domain.SessionRepository
import com.flownote.learning.domain.SettingsUseCases
import com.flownote.learning.model.ColorSchemeService
import com.flownote.learning.model.DeviceService
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LANG_ZH
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.LLMFeatureFlags
import com.flownote.learning.model.LLM_FEATURE_AUDIO_TRANSCRIBE
import com.flownote.learning.model.LLM_FEATURE_CAPTURE_TRANSLATE
import com.flownote.learning.model.LLM_FEATURE_DOUBT_DISCOVERY
import com.flownote.learning.model.LLM_FEATURE_GOAL_PLAN
import com.flownote.learning.model.LLM_FEATURE_MATERIAL_ORGANIZE
import com.flownote.learning.model.LLM_FEATURE_NOTE_OPTIMIZE
import com.flownote.learning.model.LLM_FEATURE_PROFILE_QA
import com.flownote.learning.model.RELAY_LIMIT_BYTES
import com.flownote.learning.model.RELAY_PACKAGE_MAX_AGE_MS
import com.flownote.learning.model.RelayCrypto
import com.flownote.learning.model.RelayLogItem
import com.flownote.learning.model.RelayLogMode
import com.flownote.learning.model.RelayLogResult
import com.flownote.learning.model.RelayPairing
import com.flownote.learning.model.RelayService
import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.ThemeModeService
import com.flownote.learning.model.WebSearchService
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 设置 / 接力 / 媒体三个用例的纯 JVM 单测：
 * 纯函数（归一化、https 校验、指纹、信封判定、扩展名、id 生成）与常量重导出，
 * 以及只依赖内存后端的设置键、接力包与防重放/试错计数编排。
 *
 * 不涉及 Context / 文件系统 / 网络的用例方法才在这里覆盖。
 */
class DomainSettingsRelayMediaTest {

    @Before
    fun setUp() {
        SettingsStore.clearBackend()
        Storage.useBackend(InMemoryStorageBackend())
        I18nService.setTestProvider { resId, args -> DomainTestStrings.provide(resId, args) }
        I18nService.setTestLanguage(LANG_ZH)
        RelayPairing.clear()
    }

    @After
    fun tearDown() {
        I18nService.setTestProvider(null)
        I18nService.setTestLanguage(null)
        SettingsStore.clearBackend()
        Storage.useBackend(InMemoryStorageBackend())
        RelayPairing.clear()
    }

    private fun settings(): SettingsUseCases = SettingsUseCases(SessionRepository())

    private fun relay(): RelayUseCases = RelayUseCases(SessionRepository())

    // ------------------------------------------------------------------ 设置：纯函数

    @Test
    fun settings_parseThemeMode_keepsOnlySystemLightDark() {
        val useCases = settings()
        assertEquals(useCases.LIGHT, useCases.parseThemeMode("light"))
        assertEquals(useCases.DARK, useCases.parseThemeMode("dark"))
        assertEquals(useCases.SYSTEM, useCases.parseThemeMode("system"))
        // 未知值 / 空值 / 大小写不一致一律回落 system（比较区分大小写）
        assertEquals(useCases.SYSTEM, useCases.parseThemeMode(""))
        assertEquals(useCases.SYSTEM, useCases.parseThemeMode("auto"))
        assertEquals(useCases.SYSTEM, useCases.parseThemeMode("LIGHT"))
        assertEquals(ThemeModeService.parse("dark"), useCases.parseThemeMode("dark"))
    }

    @Test
    fun settings_normalizeColorMode_keepsOnlyMonetAndCustom() {
        val useCases = settings()
        assertEquals(useCases.MODE_CUSTOM, useCases.normalizeColorMode("custom"))
        assertEquals(useCases.MODE_MONET, useCases.normalizeColorMode("monet"))
        assertEquals(useCases.MODE_MONET, useCases.normalizeColorMode(""))
        assertEquals(useCases.MODE_MONET, useCases.normalizeColorMode("CUSTOM"))
        assertEquals(useCases.MODE_MONET, useCases.normalizeColorMode("dynamic"))
        assertEquals(ColorSchemeService.normalizeMode("custom"), useCases.normalizeColorMode("custom"))
    }

    @Test
    fun settings_httpsChecks_rejectNonHttpsAndHostlessUrls() {
        val useCases = settings()
        for (check in listOf<(String) -> Boolean>({ useCases.isHttpsBaseUrl(it) }, { useCases.isHttpsSearchEndpoint(it) })) {
            assertTrue(check("https://api.example.com/v1"))
            assertTrue(check("  https://api.example.com/v1  "))
            assertTrue(check("HTTPS://API.EXAMPLE.COM"))
            assertFalse(check("http://api.example.com"))
            assertFalse(check("https://"))
            assertFalse(check("api.example.com"))
            assertFalse(check("ftp://api.example.com"))
            assertFalse(check("https://exa mple.com"))
            assertFalse(check(""))
        }
        assertTrue(useCases.DEFAULT_RSS_URL.startsWith("https://"))
        assertTrue(useCases.isHttpsSearchEndpoint(useCases.DEFAULT_RSS_URL))
    }

    @Test
    fun settings_featureValue_matchesUnderlyingServiceAndUnknownKeyIsFalse() {
        val useCases = settings()
        val flags = LLMFeatureFlags()
        val keys = listOf(
            LLM_FEATURE_CAPTURE_TRANSLATE,
            LLM_FEATURE_AUDIO_TRANSCRIBE,
            LLM_FEATURE_DOUBT_DISCOVERY,
            LLM_FEATURE_MATERIAL_ORGANIZE,
            LLM_FEATURE_GOAL_PLAN,
            LLM_FEATURE_PROFILE_QA,
            LLM_FEATURE_NOTE_OPTIMIZE
        )
        for (key in keys) {
            assertTrue(key, useCases.featureValue(flags, key))
            assertEquals(LLMConfigService.featureValue(flags, key), useCases.featureValue(flags, key))
        }
        assertFalse(useCases.featureValue(flags, "unknownFeature"))
        val off = flags.withFeature(LLM_FEATURE_GOAL_PLAN, false)
        assertFalse(useCases.featureValue(off, LLM_FEATURE_GOAL_PLAN))
        assertTrue(useCases.featureValue(off, LLM_FEATURE_CAPTURE_TRANSLATE))
    }

    @Test
    fun settings_reexportedConstants_matchUnderlyingServices() {
        val useCases = settings()
        assertEquals(ThemeModeService.SYSTEM, useCases.SYSTEM)
        assertEquals(ThemeModeService.LIGHT, useCases.LIGHT)
        assertEquals(ThemeModeService.DARK, useCases.DARK)
        assertEquals(ColorSchemeService.MODE_MONET, useCases.MODE_MONET)
        assertEquals(ColorSchemeService.MODE_CUSTOM, useCases.MODE_CUSTOM)
        assertEquals(ColorSchemeService.PRESET_COLORS, useCases.PRESET_COLORS)
        assertEquals(ColorSchemeService.DEFAULT_SEED_COLOR, useCases.DEFAULT_SEED_COLOR)
        assertEquals(useCases.PRESET_COLORS[0], useCases.DEFAULT_SEED_COLOR)
        assertEquals(WebSearchService.DEFAULT_RSS_URL, useCases.DEFAULT_RSS_URL)
        assertEquals(LLMConfigService.defaultConfig(), useCases.defaultLlmConfig())
        assertEquals(LLMConfigService.defaultFeatures(), useCases.defaultLlmFeatures())
        assertTrue(useCases.defaultLlmFeatures().captureTranslate)
    }

    @Test
    fun settings_isLlmConfigReady_requiresEnabledHttpsKeyAndModel() {
        val useCases = settings()
        val ready = LLMConfig(enabled = true, baseUrl = "https://api.example.com", apiKey = "k", model = "m")
        assertTrue(useCases.isLlmConfigReady(ready))
        assertFalse(useCases.isLlmConfigReady(ready.copy(enabled = false)))
        assertFalse(useCases.isLlmConfigReady(ready.copy(baseUrl = "http://api.example.com")))
        assertFalse(useCases.isLlmConfigReady(ready.copy(baseUrl = "")))
        assertFalse(useCases.isLlmConfigReady(ready.copy(apiKey = "")))
        assertFalse(useCases.isLlmConfigReady(ready.copy(model = "")))
        assertFalse(useCases.isLlmConfigReady(LLMConfig()))
    }

    // ------------------------------------------------------------------ 设置：内存后端编排

    @Test
    fun settings_themeAndColorMode_roundTripThroughSettingsStore() = runBlocking<Unit> {
        SettingsStore.useBackend(InMemorySettingsBackend())
        val useCases = settings()
        assertEquals(useCases.SYSTEM, useCases.loadThemeMode())
        assertTrue(useCases.saveThemeMode("dark"))
        assertEquals(useCases.DARK, useCases.loadThemeMode())
        // 非法值按归一化结果落盘
        assertTrue(useCases.saveThemeMode("  weird  "))
        assertEquals(useCases.SYSTEM, useCases.loadThemeMode())

        assertEquals(useCases.MODE_MONET, useCases.loadColorMode())
        assertTrue(useCases.saveColorMode("custom"))
        assertEquals(useCases.MODE_CUSTOM, useCases.loadColorMode())
        assertTrue(useCases.saveColorMode("bogus"))
        assertEquals(useCases.MODE_MONET, useCases.loadColorMode())

        assertEquals(useCases.DEFAULT_SEED_COLOR, useCases.loadSeedColor())
        val seed = 0xFF00897B.toInt()
        assertTrue(useCases.saveSeedColor(seed))
        assertEquals(seed, useCases.loadSeedColor())
    }

    @Test
    fun settings_getPutSetting_reportsWriteFailureHonestly() = runBlocking<Unit> {
        SettingsStore.useBackend(InMemorySettingsBackend())
        val useCases = settings()
        assertEquals("", useCases.getSetting("domain_test_key"))
        assertEquals("fallback", useCases.getSetting("domain_test_key", "fallback"))
        assertTrue(useCases.putSetting("domain_test_key", "v"))
        assertEquals("v", useCases.getSetting("domain_test_key"))

        SettingsStore.useBackend(UnavailableSettingsBackend())
        assertFalse(useCases.putSetting("domain_test_key", "v2"))
        assertEquals("fallback", useCases.getSetting("domain_test_key", "fallback"))
        // 联网搜索开关读取失败时回落默认关闭
        assertFalse(useCases.webSearchEnabled())
        assertFalse(useCases.webSearchCustomEnabled())
        assertEquals("", useCases.webSearchEndpoint())
    }

    // ------------------------------------------------------------------ 接力：纯函数

    @Test
    fun relay_protocolConstants_matchUnderlyingValues() {
        val useCases = relay()
        assertEquals(RELAY_LIMIT_BYTES, useCases.limitBytes)
        assertEquals(100 * 1024, useCases.limitBytes)
        assertEquals(RELAY_PACKAGE_MAX_AGE_MS, useCases.packageMaxAgeMs)
        assertEquals(7L * 24 * 3600 * 1000, useCases.packageMaxAgeMs)
        assertEquals(RelayPairing.MAX_ATTEMPTS, useCases.maxPairingAttempts)
        assertEquals(5, useCases.maxPairingAttempts)
    }

    @Test
    fun relay_isEnvelope_onlyAcceptsSealedPrefixAndOpensWithCode() {
        val useCases = relay()
        val payload = "relay-payload-1"
        val sealed = RelayCrypto.seal("123456", payload)
        assertTrue(useCases.isEnvelope(sealed))
        assertEquals(payload, useCases.openEnvelope("123456", sealed))
        // 配对码错误 / 格式非法 / 明文载荷一律失败，且不回退为明文
        assertNull(useCases.openEnvelope("654321", sealed))
        assertNull(useCases.openEnvelope("12345", sealed))
        assertFalse(useCases.isEnvelope("{\"packageId\":\"p1\"}"))
        assertFalse(useCases.isEnvelope("fnr1.abc"))
        assertFalse(useCases.isEnvelope(""))
        assertNull(useCases.openEnvelope("123456", "明文载荷"))
    }

    @Test
    fun relay_fingerprint_isStableAndDistinguishesPayloads() {
        val useCases = relay()
        val first = useCases.fingerprint("同一段载荷")
        assertEquals(first, useCases.fingerprint("同一段载荷"))
        assertEquals(64, first.length)
        assertTrue(first.all { it in "0123456789abcdef" })
        assertNotEquals(first, useCases.fingerprint("另一段载荷"))
        assertEquals(64, useCases.fingerprint("").length)
        assertEquals(RelayCrypto.fingerprint("同一段载荷"), first)
    }

    @Test
    fun relay_fromJson_rejectsIllegalJsonAndKeepsValidPackage() {
        val useCases = relay()
        assertNull(useCases.fromJson("not-json"))
        assertNull(useCases.fromJson(""))
        assertNull(useCases.fromJson("{}"))
        assertNull(useCases.fromJson("[1,2,3]"))

        val pkg = useCases.build(TestData.createDemoSessions(), "test-session-A")
        val round = useCases.fromJson(useCases.toJson(pkg))
        assertNotNull(round)
        assertEquals(pkg.packageId, round!!.packageId)
        assertEquals(pkg.checksum, round.checksum)
        assertEquals(pkg.sessionId, round.sessionId)
        assertEquals(pkg.noteCount, round.noteCount)
        assertEquals(pkg.createdAt, round.createdAt)

        // 协议版本不符 / 缺少 createdAt 一律拒绝
        assertNull(useCases.fromJson(useCases.toJson(pkg.copy(version = 2))))
        assertNull(useCases.fromJson(useCases.toJson(pkg.copy(createdAt = 0))))
    }

    @Test
    fun relay_hasAuth_requiresSaltAndSignature() {
        val useCases = relay()
        val unsigned = useCases.build(TestData.createDemoSessions(), "test-session-A")
        assertFalse(useCases.hasAuth(unsigned))
        assertFalse(useCases.verifyAuth(unsigned, "123456"))

        val signed = useCases.sign(unsigned, "123456")
        assertTrue(useCases.hasAuth(signed))
        assertTrue(useCases.verifyAuth(signed, "123456"))
        assertFalse(useCases.verifyAuth(signed, "654321"))
        assertFalse(useCases.hasAuth(signed.copy(auth = "")))
        assertFalse(useCases.hasAuth(signed.copy(authSalt = "")))

        val round = useCases.fromJson(useCases.toJson(signed))
        assertNotNull(round)
        assertTrue(useCases.verifyAuth(round!!, "123456"))
    }

    @Test
    fun relay_hasSession_matchesByIdAndRejectsEmptyId() {
        val useCases = relay()
        val sessions = TestData.createDemoSessions()
        assertTrue(useCases.hasSession(sessions, "test-session-A"))
        assertFalse(useCases.hasSession(sessions, "missing-session"))
        assertFalse(useCases.hasSession(sessions, ""))
        assertFalse(useCases.hasSession(emptyList(), "test-session-A"))
    }

    @Test
    fun relay_encodeSessions_roundTripsThroughSessionStore() {
        val useCases = relay()
        val sessions = TestData.createDemoSessions()
        val json = useCases.encodeSessions(sessions)
        assertEquals(SessionStore.encode(sessions), json)
        val decoded = SessionStore.decode(json)
        assertEquals(sessions.size, decoded.size)
        assertEquals(sessions.map { it.id }, decoded.map { it.id })
        assertEquals(sessions.sumOf { it.notes.size }, decoded.sumOf { it.notes.size })
        assertEquals("[]", useCases.encodeSessions(emptyList()))

        // 指纹与字节数同样只是透传
        assertEquals(RelayService.checksumOf(json), useCases.checksumOf(json))
        assertEquals(8, useCases.checksumOf(json).length)
        assertEquals(6, useCases.byteSize("中文"))
        assertEquals(RelayService.byteSize("中文"), useCases.byteSize("中文"))
    }

    @Test
    fun relay_restoreSessions_rejectsTamperedPackage() {
        val useCases = relay()
        val pkg = useCases.build(TestData.createDemoSessions(), "test-session-A")
        val restored = useCases.restoreSessions(pkg)
        assertNotNull(restored)
        assertEquals(1, restored!!.size)
        assertEquals("test-session-A", restored[0].id)

        val tampered = pkg.copy(sessionsJson = pkg.sessionsJson.replace("二叉树", "被篡改"))
        assertNull(useCases.restoreSessions(tampered))
    }

    @Test
    fun relay_pairingCode_rotatesAndClears() {
        val useCases = relay()
        assertNull(useCases.currentPairingCode())
        assertEquals(0L, useCases.pairingRemainingMs())

        val code = useCases.rotatePairingCode()
        assertEquals(6, code.length)
        assertTrue(RelayPairing.isValidFormat(code))
        assertEquals(code, useCases.currentPairingCode())
        assertTrue(useCases.pairingRemainingMs() > 0L)

        RelayPairing.clear()
        assertNull(useCases.currentPairingCode())
        assertEquals(0L, useCases.pairingRemainingMs())
    }

    // ------------------------------------------------------------------ 接力：内存后端编排

    @Test
    fun relay_packageImportMarksAndAttempts_runOnMemoryBackends() = runBlocking<Unit> {
        SettingsStore.useBackend(InMemorySettingsBackend())
        Storage.useBackend(InMemoryStorageBackend())
        val useCases = relay()
        val sessions = TestData.createDemoSessions()

        // 最近一次发出的包：保存后可读回
        val pkg = useCases.build(sessions, "test-session-A")
        assertTrue(useCases.savePackage(pkg))
        val loaded = useCases.loadPackage()
        assertNotNull(loaded)
        assertEquals(pkg.packageId, loaded!!.packageId)
        // 超过有效期的包读取时返回 null
        val expired = pkg.copy(createdAt = System.currentTimeMillis() - useCases.packageMaxAgeMs - 1_000L)
        assertTrue(useCases.savePackage(expired))
        assertNull(useCases.loadPackage())

        // 防重放标记
        assertFalse(useCases.isImported("pkg-1"))
        assertTrue(useCases.markImported("pkg-1"))
        assertTrue(useCases.isImported("pkg-1"))
        assertFalse(useCases.isImported(""))
        assertFalse(useCases.markImported(""))

        // 配对码试错计数按载荷指纹绑定
        val fp = useCases.fingerprint("payload")
        assertEquals(0, useCases.failedAttempts(fp))
        assertEquals(1, useCases.recordFailedAttempt(fp))
        assertEquals(2, useCases.recordFailedAttempt(fp))
        assertEquals(2, useCases.failedAttempts(fp))
        assertEquals(0, useCases.failedAttempts(""))
        assertEquals(0, useCases.recordFailedAttempt(""))

        // 接力日志：新的在前，只删一条记录
        assertTrue(useCases.loadLogs().isEmpty())
        assertTrue(useCases.appendLog(RelayLogItem(time = "t1", mode = RelayLogMode.SEND, result = RelayLogResult.PACKED)))
        assertTrue(useCases.appendLog(RelayLogItem(time = "t2", mode = RelayLogMode.RECEIVE, result = RelayLogResult.RESTORED)))
        val logs = useCases.loadLogs()
        assertEquals(2, logs.size)
        assertEquals("t2", logs[0].time)
        assertTrue(useCases.isReceiveLog(logs[0].mode))
        assertFalse(useCases.isReceiveLog(logs[1].mode))
        assertTrue(useCases.removeLogAt(0))
        assertEquals(1, useCases.loadLogs().size)
        assertEquals("t1", useCases.loadLogs()[0].time)
        assertFalse(useCases.removeLogAt(5))
        assertFalse(useCases.removeLogAt(-1))

        // 合并落库与「已导入」标记同一事务
        assertTrue(useCases.saveMergedSessions(sessions, "pkg-merge"))
        assertTrue(useCases.isImported("pkg-merge"))
        assertEquals(sessions.size, SessionStore.load().size)
        assertTrue(useCases.syncConfirmedFromSessions(sessions))
    }

    // ------------------------------------------------------------------ 媒体：纯函数

    @Test
    fun media_fileSuffix_handlesMissingTrailingAndUpperCaseExtensions() {
        val media = MediaUseCases()
        assertEquals("pdf", media.fileSuffix("notes.pdf"))
        assertEquals("pdf", media.fileSuffix("NOTES.PDF"))
        assertEquals("gz", media.fileSuffix("archive.tar.gz"))
        assertEquals("", media.fileSuffix("noext"))
        assertEquals("", media.fileSuffix("trailing."))
        assertEquals("", media.fileSuffix(""))
        assertEquals("", media.fileSuffix(".."))
        // 以点开头的文件名整体被当成扩展名
        assertEquals("hidden", media.fileSuffix(".hidden"))
        assertEquals(DeviceService.fileSuffix("a.b.PDF"), media.fileSuffix("a.b.PDF"))
    }

    @Test
    fun media_newId_keepsPrefixAndIsUnique() {
        val media = MediaUseCases()
        val first = media.newId("img_")
        val second = media.newId("img_")
        assertTrue(first.startsWith("img_"))
        assertTrue(second.startsWith("img_"))
        assertTrue(first.length > "img_".length)
        assertTrue(first.contains("-"))
        assertNotEquals(first, second)
        assertTrue(media.newId("").isNotEmpty())
        assertEquals(DeviceService.newId("x").length, media.newId("x").length)
    }

    @Test
    fun media_importLimits_matchDeviceServiceConstants() {
        val media = MediaUseCases()
        assertEquals(DeviceService.DEFAULT_IMPORT_MAX_BYTES, media.defaultImportMaxBytes)
        assertEquals(32L * 1024 * 1024, media.defaultImportMaxBytes)
        assertEquals(DeviceService.MAX_MEDIA_IMPORT_BYTES, media.maxMediaImportBytes)
        assertEquals(128L * 1024 * 1024, media.maxMediaImportBytes)
        assertTrue(media.maxMediaImportBytes > media.defaultImportMaxBytes)
    }
}
