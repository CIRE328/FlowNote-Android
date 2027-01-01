package com.flownote.learning

import com.flownote.learning.data.Storage
import com.flownote.learning.domain.NoteOpResult
import com.flownote.learning.domain.NoteUseCases
import com.flownote.learning.domain.SessionEditor
import com.flownote.learning.domain.SessionUseCases
import com.flownote.learning.model.AIService
import com.flownote.learning.model.CardKind
import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.DataResetService
import com.flownote.learning.model.DoubtDiscoveryService
import com.flownote.learning.model.GoalPlanService
import com.flownote.learning.model.GoalPeriod
import com.flownote.learning.model.GoalStore
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.currentLanguage
import com.flownote.learning.model.readBodyLimited
import com.flownote.learning.model.LANG_EN
import com.flownote.learning.model.LANG_ZH
import java.io.File
import java.util.Locale
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.LearnerProfile
import com.flownote.learning.model.LearnerProfileStore
import com.flownote.learning.model.MaterialItem
import com.flownote.learning.model.MaterialLang
import com.flownote.learning.model.MaterialStore
import com.flownote.learning.model.ProfileDim
import com.flownote.learning.model.PromptDimensionKeywords
import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.StudyGoal
import com.flownote.learning.model.StudyPlan
import com.flownote.learning.model.NlpService
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.PromptBuilder
import com.flownote.learning.model.ProfileEngine
import com.flownote.learning.model.RelayLogMode
import com.flownote.learning.model.RelayLogResult
import com.flownote.learning.model.RelayPackage
import com.flownote.learning.model.RelayPairing
import com.flownote.learning.model.RelayService
import com.flownote.learning.model.ReviewCardStore
import com.flownote.learning.model.ReviewSchedule
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.SceneUtil
import com.flownote.learning.model.SkillCall
import com.flownote.learning.model.SkillContext
import com.flownote.learning.model.SkillExecutor
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.HapticService
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.WebSearchService
import com.flownote.learning.model.closingPunctuationFor
import com.flownote.learning.model.formatElapsedMinutes
import com.flownote.learning.model.parseJsonObject
import com.flownote.learning.model.t
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 纯 JVM 单元测试没有 Android Resources：直接读两份 strings.xml，并按 R.string 字段名把资源 id 反查成键。 */
private object TestStringResources {
    private val moduleDir: File by lazy {
        var dir = File(System.getProperty("user.dir"))
        while (dir.parentFile != null &&
            !File(dir, "src/main/res/values/strings.xml").exists() &&
            !File(dir, "app/src/main/res/values/strings.xml").exists()
        ) dir = dir.parentFile
        if (File(dir, "src/main/res/values/strings.xml").exists()) dir else File(dir, "app")
    }

    // 默认 values/ 已迁为英文回退，简体中文位于 values-zh-rCN/。
    val zh: Map<String, String> by lazy { parse(File(moduleDir, "src/main/res/values-zh-rCN/strings.xml")) }
    val en: Map<String, String> by lazy { parse(File(moduleDir, "src/main/res/values-en/strings.xml")) }

    /** 代码里通过 R.string.xxx 引用的全部键。 */
    val usedKeys: Set<String> by lazy {
        val re = Regex("R\\.string\\.([A-Za-z0-9_]+)")
        val keys = LinkedHashSet<String>()
        File(moduleDir, "src/main/kotlin").walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            re.findAll(file.readText(Charsets.UTF_8)).forEach { keys.add(it.groupValues[1]) }
        }
        keys
    }

    private val idToKey: Map<Int, String> by lazy {
        val map = HashMap<Int, String>()
        for (field in R.string::class.java.fields) map[field.getInt(null)] = field.name
        map
    }

    fun provide(resId: Int, args: Array<out String>): String {
        val key = idToKey[resId] ?: error("未知的字符串资源 id=$resId")
        // 简体中文读 zh，其余语言按 D1 回退英文。
        val table = if (currentLanguage() == LANG_ZH) zh else en
        val raw = table[key] ?: en[key] ?: error("缺少字符串：$key")
        return if (args.isEmpty()) raw else raw.format(Locale.US, *args)
    }

    fun placeholders(value: String): List<String> =
        Regex("%(\\d+)\\$[sd]").findAll(value).map { it.groupValues[1] }.sorted().toList()

    private fun parse(file: File): Map<String, String> {
        val re = Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
        return re.findAll(file.readText(Charsets.UTF_8)).associate { it.groupValues[1] to unescape(it.groupValues[2]) }
    }

    private fun unescape(raw: String): String {
        var s = raw.trim()
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length - 1)
        s = s.replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        s = Regex("\\\\u([0-9a-fA-F]{4})").replace(s) { it.groupValues[1].toInt(16).toChar().toString() }
        return s.replace("\\n", "\n").replace("\\t", "\t").replace("\\'", "'").replace("\\\"", "\"")
    }
}

class TestSuiteTest {
    @Before
    fun setUp() {
        SettingsStore.clearBackend()
        Storage.useBackend(InMemoryStorageBackend())
        I18nService.setTestProvider { resId, args -> TestStringResources.provide(resId, args) }
        I18nService.setTestLanguage(LANG_ZH)
    }

    @After
    fun tearDown() {
        I18nService.setTestProvider(null)
        I18nService.setTestLanguage(null)
        SettingsStore.clearBackend()
    }

    /** 每个用例使用独立的内存后端。 */
    private fun useFreshStore() {
        SettingsStore.useBackend(InMemorySettingsBackend())
        Storage.useBackend(InMemoryStorageBackend())
    }

    /** 存储不可用：读取回落默认值、写入如实返回 false。 */
    private fun useBrokenStore() {
        SettingsStore.useBackend(UnavailableSettingsBackend())
        Storage.useBackend(null)
    }

    private fun findNote(sessions: List<StudySession>, noteId: String): NoteItem? {
        for (s in sessions) for (n in s.notes) if (n.id == noteId) return n
        return null
    }

    private fun makePromptProfile(): LearnerProfile = LearnerProfile(
        generatedAt = 0, sessionCount = 1, noteCount = 0, dimensions = emptyList(),
        varkOverride = "", feedback = emptyMap(), sampleEnough = false,
        summary = "empty profile", confirmedNoteCount = 0, materialCount = 0, compact = ""
    )

    @Test
    fun test1_fixture() {
        val sessions = TestData.createDemoSessions()
        assertEquals(4, sessions.size)
        var totalNotes = 0
        var inClass = 0
        var afterClass = 0
        var audio = 0
        var ocr = 0
        var handwriting = 0
        var doubt = 0
        var corrected = 0
        val ids = ArrayList<String>()
        for (s in sessions) {
            totalNotes += s.notes.size
            if (s.scene == StudyScene.IN_CLASS) inClass += s.notes.size
            else if (s.scene == StudyScene.AFTER_CLASS) afterClass += s.notes.size
            for (n in s.notes) {
                assertFalse("笔记 ID 重复", ids.contains(n.id))
                ids.add(n.id)
                when (n.source) {
                    NoteSource.AUDIO -> audio++
                    NoteSource.OCR -> ocr++
                    NoteSource.HANDWRITING -> handwriting++
                    else -> {}
                }
                if (n.verify == VerifyState.DOUBT) doubt++
                if (n.verify == VerifyState.CORRECTED) corrected++
                assertTrue("笔记缺少预置术语标签", n.tagList().isNotEmpty())
                assertTrue("置信度越界", n.confidence in 0.0..1.0)
            }
        }
        assertEquals(14, totalNotes)
        assertEquals(8, inClass)
        assertEquals(6, afterClass)
        assertEquals(4, audio)
        assertEquals(6, ocr)
        assertEquals(4, handwriting)
        assertEquals(3, doubt)
        assertEquals(1, corrected)
        val b4 = findNote(sessions, "B4")
        assertTrue(b4 != null && b4.hasHistory() && b4.text.contains("O(1)"))
        val a5 = findNote(sessions, "A5")
        assertEquals(VerifyState.UNCHECKED, a5?.verify)
    }

    @Test
    fun test2_noteState() {
        val low = NoteItem("n1", "低置信度内容", NoteSource.OCR, "板书", 0, 0.70)
        assertEquals(VerifyState.DOUBT, low.verify)
        val base = NoteItem("n2", "正常置信度内容", NoteSource.OCR, "板书", 0, 0.75)
        assertEquals(VerifyState.UNCHECKED, base.verify)
        val ok = base.applyCorrection("修正后的内容")
        assertEquals("修正后的内容", ok.text)
        assertEquals("正常置信度内容", ok.originalText)
        assertEquals(VerifyState.CORRECTED, ok.verify)
        assertEquals(1, ok.historyLines().size)
        // 重复提交相同修正不追加留痕
        assertEquals(1, ok.applyCorrection("修正后的内容").historyLines().size)
        assertEquals(StudyScene.IN_CLASS, SceneUtil.normalize("__bad__"))
        assertEquals(StudyScene.AFTER_CLASS, SceneUtil.normalize(StudyScene.AFTER_CLASS))
        val tags = NoteItem("n3", "x", NoteSource.AUDIO, "录音", 0, 0.9, tags = " ; 二叉树 ;; 遍历 ")
        assertEquals(2, tags.tagList().size)
        assertEquals("二叉树", tags.tagList()[0])
        assertEquals("遍历", tags.tagList()[1])
        val session = TestData.createEmptySession()
        assertTrue(session.id.isNotEmpty() && session.notes.isEmpty())
    }

    @Test
    fun test3_serialization() {
        val original = TestData.createDemoSessions().map { session ->
            session.mapNotes { note ->
                if (note.id == "A1") note.copy(mediaUri = "file://sandbox/a1.jpg", doubtAdopted = true) else note
            }
        }
        val encoded = SessionStore.encode(original)
        val decoded = SessionStore.decode(encoded)
        assertEquals(4, decoded.size)
        assertEquals(14, decoded.sumOf { it.notes.size })
        val dA1 = findNote(decoded, "A1")
        assertEquals("file://sandbox/a1.jpg", dA1?.mediaUri)
        assertTrue(dA1?.doubtAdopted == true)
        assertTrue(dA1?.tags?.contains("二叉树") == true)
        val dB4 = findNote(decoded, "B4")
        assertEquals(VerifyState.CORRECTED, dB4?.verify)
        assertTrue(dB4?.hasHistory() == true)
        assertEquals(StudyScene.AFTER_CLASS, decoded[1].scene)

        val dirty = "[{\"id\":123},{\"id\":\"ok\",\"title\":\"标题\",\"scene\":\"bad\"," +
            "\"notes\":[null,{\"id\":\"n1\",\"text\":5,\"source\":\"unknown\",\"confidence\":9,\"tags\":7}]}]"
        val parsed = SessionStore.decode(dirty)
        assertEquals(1, parsed.size)
        assertEquals(StudyScene.IN_CLASS, parsed[0].scene)
        assertEquals(1, parsed[0].notes.size)
        val n = parsed[0].notes[0]
        assertEquals("", n.text)
        assertEquals("", n.tags)
        assertEquals(VerifyState.UNCHECKED, n.verify)
        assertEquals(0.95, n.confidence, 0.0001)
    }

    @Test
    fun test4_checksumAndBytes() {
        val h1 = RelayService.checksumOf("abc")
        val h2 = RelayService.checksumOf("abc")
        val h3 = RelayService.checksumOf("abd")
        assertEquals(8, h1.length)
        assertEquals(h1, h2)
        assertTrue(h1 != h3)
        assertEquals(3, RelayService.byteSize("abc"))
        assertEquals(6, RelayService.byteSize("中文"))
    }

    @Test
    fun test5_relayPackage() {
        val sessions = TestData.createDemoSessions()
        val pkg = RelayService.build(sessions, "test-session-A")
        assertFalse(pkg.trimmed)
        assertEquals("test-session-A", pkg.sessionId)
        assertEquals(5, pkg.noteCount)
        assertEquals(8, pkg.checksum.length)
        assertTrue(pkg.byteSize > 0)
        val restored = RelayService.restoreSessions(pkg)
        assertNotNull(restored)
        assertEquals(1, restored!!.size)
        assertEquals("test-session-A", restored[0].id)
        assertEquals(5, restored[0].notes.size)
        val roundTrip = RelayService.fromJson(RelayService.toJson(pkg))
        assertNotNull(roundTrip)
        assertEquals(pkg.sessionId, roundTrip?.sessionId)
        assertEquals(pkg.checksum, roundTrip?.checksum)

        val tampered = pkg.copy(
            sessionsJson = pkg.sessionsJson.replace("二叉树", "被篡改"),
            checksum = pkg.checksum
        )
        assertNull(RelayService.restoreSessions(tampered))
        assertNull(RelayService.fromJson(RelayService.toJson(tampered)))

        val big = listOf(TestData.createOversizedSession())
        val bigPkg = RelayService.build(big, "test-session-over")
        assertTrue(bigPkg.trimmed)
        val wantJson = RelayService.toWantJson(bigPkg)
        val wantPkg = RelayService.fromJson(wantJson)
        assertNotNull(wantPkg)
        assertEquals(0, wantPkg?.sessionsJson?.length)
        // 索引包保留内容指纹（checksum），供配对码签名覆盖；完整包与索引包的签名因此一致。
        assertEquals(bigPkg.checksum, wantPkg?.checksum)
        assertNull(RelayService.restoreSessions(wantPkg!!))
        val bigFull = RelayService.fromJson(RelayService.toJson(bigPkg))
        assertNotNull(bigFull)
        val bigRestored = RelayService.restoreSessions(bigFull!!)
        assertNotNull(bigRestored)
        assertEquals(320, bigRestored!![0].notes.size)
        assertNull(RelayService.fromJson("not-json"))
        assertNull(RelayService.fromJson("{}"))
        assertNull(RelayService.decodeSessions("not-json"))
        assertNull(RelayService.decodeSessions(""))
    }

    @Test
    fun test5c_relayPairingCode() {
        val sessions = TestData.createDemoSessions()
        val unsigned = RelayService.build(sessions, "test-session-A")
        // 未签名的包（老版本 / 被剥离签名）不能通过校验。
        assertFalse(RelayService.hasAuth(unsigned))
        assertFalse(RelayService.verifyAuth(unsigned, "123456"))

        val code = "123456"
        val signed = RelayService.sign(unsigned, code)
        assertTrue(RelayService.hasAuth(signed))
        assertTrue(RelayService.verifyAuth(signed, code))
        // 配对码错误、格式非法都必须失败。
        assertFalse(RelayService.verifyAuth(signed, "654321"))
        assertFalse(RelayService.verifyAuth(signed, "12345"))
        assertFalse(RelayService.verifyAuth(signed, "12345a"))
        assertFalse(RelayService.verifyAuth(signed, ""))

        // 签名随包序列化往返后仍然有效。
        val roundTrip = RelayService.fromJson(RelayService.toJson(signed))
        assertNotNull(roundTrip)
        assertTrue(RelayService.verifyAuth(roundTrip!!, code))

        // 正文被替换且攻击者重算了 checksum（指纹本身可伪造）→ 配对码签名失效。
        val swappedJson = signed.sessionsJson.replace("二叉树", "被篡改")
        assertFalse(swappedJson == signed.sessionsJson)
        val tampered = signed.copy(sessionsJson = swappedJson, checksum = RelayService.checksumOf(swappedJson))
        assertFalse(RelayService.verifyAuth(tampered, code))
        // 正文被替换但未重算 checksum：签名仍覆盖原指纹，接收端在解析/恢复阶段拒绝。
        assertNull(RelayService.restoreSessions(signed.copy(sessionsJson = swappedJson)))
        // 元数据被改动 → 签名失效。
        assertFalse(RelayService.verifyAuth(signed.copy(noteCount = signed.noteCount + 1), code))

        // 索引包（去掉正文）仍可用同一配对码验签。
        val indexPkg = RelayService.fromJson(RelayService.toIndexJson(signed))
        assertNotNull(indexPkg)
        assertEquals(0, indexPkg!!.sessionsJson.length)
        assertTrue(RelayService.verifyAuth(indexPkg, code))

        // 配对码有效期与格式。
        assertTrue(RelayPairing.isValidFormat(code))
        assertFalse(RelayPairing.isValidFormat("12345"))
        assertFalse(RelayPairing.isValidFormat("1234567"))
        assertEquals(6, RelayPairing.newCode().length)
        assertTrue(RelayPairing.isValidFormat(RelayPairing.newCode()))
        val issuedAt = 1_000_000L
        val rotated = RelayPairing.rotate(issuedAt)
        assertEquals(rotated, RelayPairing.current(issuedAt + 1_000))
        assertNull(RelayPairing.current(issuedAt + RelayPairing.CODE_TTL_MS + 1))
        assertEquals(0L, RelayPairing.remainingMs(issuedAt + RelayPairing.CODE_TTL_MS + 1))
        assertTrue(RelayPairing.remainingMs(issuedAt + 1_000) > 0)
        RelayPairing.clear()
        assertNull(RelayPairing.current(issuedAt + 1_000))
    }

    @Test
    fun test5d_httpBodyIsSizeLimited() {
        val body = "0123456789".repeat(1000)
        assertEquals(body, readBodyLimited(body.byteInputStream(), 20_000))
        // 超过上限时截断，不会把整个响应读进内存。
        assertEquals(100, readBodyLimited(body.byteInputStream(), 100).length)
        assertEquals("", readBodyLimited(null))
    }

    @Test
    fun test5b_mergeProtectsLocalConfirmed() {
        val local = StudySession("s1", "本地", "课程", 1, "本机", notes = listOf(
            NoteItem("c", "本地已确认内容", NoteSource.OCR, "板书", 0, 0.9, verify = VerifyState.CONFIRMED)
        ))
        val incoming = StudySession("s1", "远端", "课程", 1, "远端", notes = listOf(
            NoteItem("c", "远端待确认内容", NoteSource.OCR, "板书", 0, 0.9, verify = VerifyState.DOUBT)
        ))
        val merged = RelayService.mergeSessions(listOf(local), listOf(incoming), "本机")
        val mergedNote = merged[0].notes.first { it.id == "c" }
        assertEquals(VerifyState.CONFIRMED, mergedNote.verify)
        assertEquals("本地已确认内容", mergedNote.text)
        // 远端修正留痕更长时应覆盖本地
        val incomingCorrected = StudySession("s1", "远端", "课程", 1, "远端", notes = listOf(
            NoteItem("c", "远端已修正内容", NoteSource.OCR, "板书", 0, 0.9, verify = VerifyState.CORRECTED, editHistory = "旧→新")
        ))
        val merged2 = RelayService.mergeSessions(listOf(local), listOf(incomingCorrected), "本机")
        assertEquals("远端已修正内容", merged2[0].notes.first { it.id == "c" }.text)
    }

    @Test
    fun test6_mergeSessions() {
        val local = StudySession("s1", "本地会话", "数据结构", 1000, "平板", notes = listOf(
            NoteItem("x", "本地已确认内容", NoteSource.OCR, "板书", 0, 0.9, verify = VerifyState.CONFIRMED),
            NoteItem("l1", "本地独有笔记", NoteSource.AUDIO, "录音", 0, 0.9)
        ))

        val incoming = StudySession("s1", "远端会话", "数据结构", 1000, "手机", scene = StudyScene.AFTER_CLASS, notes = listOf(
            NoteItem("x", "远端未确认内容", NoteSource.OCR, "板书", 0, 0.9),
            NoteItem("y", "远端已确认内容", NoteSource.OCR, "板书", 0, 0.9, verify = VerifyState.CONFIRMED)
        ))
        val incomingOnly = StudySession("s2", "远端新会话", "机器学习导论", 2000, "手机", notes = listOf(
            NoteItem("z", "远端独有笔记", NoteSource.OCR, "板书", 0, 0.9)
        ))

        val merged = RelayService.mergeSessions(listOf(local), listOf(incoming, incomingOnly), "本机")
        assertEquals(2, merged.size)
        val s1 = merged[0]
        assertEquals(3, s1.notes.size)
        val mx = findNote(listOf(s1), "x")
        assertEquals(VerifyState.CONFIRMED, mx?.verify)
        assertEquals("本地已确认内容", mx?.text)
        assertEquals(VerifyState.CONFIRMED, findNote(listOf(s1), "y")?.verify)
        assertNotNull(findNote(listOf(s1), "l1"))
        assertEquals("本机", merged[1].device)
    }

    @Test
    fun test7_reviewCards() {
        val sessions = TestData.createDemoSessions()
        val allNotes = sessions.flatMap { it.notes }
        val cards = AIService.generateReviewCards(allNotes)
        // 新规则：待确认（DOUBT）与未核对笔记不生成卡片；示例数据仅 B4 已修正入库，生成知识点卡（不再是错题卡）。
        assertEquals(1, cards.size)
        assertEquals("card-B4", cards[0].id)
        assertEquals(CardKind.REVIEW, cards[0].kind)
        assertTrue(cards[0].question.isNotEmpty() && cards[0].answer.isNotEmpty())
        val confirmed = NoteItem("c1", "二叉树是指每个节点最多有两个子节点的树结构。", NoteSource.OCR, "板书 #1", 0, 0.95, tags = "二叉树", verify = VerifyState.CONFIRMED)
        val reviewCards = AIService.generateReviewCards(listOf(confirmed))
        assertEquals(1, reviewCards.size)
        assertEquals(CardKind.REVIEW, reviewCards[0].kind)
        assertTrue(reviewCards[0].question.contains("二叉树"))

        val multi = NoteItem("c2", "二叉树包含前序遍历与中序遍历两种常见方式。", NoteSource.OCR, "板书 #2", 0, 0.95, tags = "二叉树;前序遍历;中序遍历", verify = VerifyState.CONFIRMED)
        val multiCards = AIService.generateReviewCards(listOf(multi))
        assertEquals(1, multiCards.size)
        assertEquals(CardKind.REVIEW, multiCards[0].kind)
        assertTrue(multiCards[0].question.isNotEmpty())

        // 多句笔记按原子知识点拆成多张知识点卡，id 稳定递增。
        val longNote = NoteItem("c3", "梯度下降沿负梯度更新参数。学习率太大会震荡。学习率太小收敛慢。", NoteSource.AUDIO, "录音", 0, 0.95, tags = "梯度下降;学习率", verify = VerifyState.CONFIRMED)
        val atomic = AIService.generateKnowledgeCards(longNote)
        assertEquals(3, atomic.size)
        assertEquals("card-c3", atomic[0].id)
        assertEquals("card-c3-2", atomic[1].id)
        assertEquals("card-c3-3", atomic[2].id)
        assertTrue(atomic.all { it.kind == CardKind.REVIEW && it.question.isNotEmpty() && it.answer.isNotEmpty() })
    }

    @Test
    fun test24_reviewCardStoreMistakeLifecycle() = runBlocking {
        useFreshStore()
        val session = StudySession("s1", "会话", "课程", 1_700_000_000_000L, "test", notes = listOf(
            NoteItem("k1", "二叉树是指每个节点最多有两个子节点的树结构。", NoteSource.OCR, "板书", 0, 0.95, tags = "二叉树", verify = VerifyState.CONFIRMED),
            NoteItem("d1", "待确认笔记不会生成卡片。", NoteSource.OCR, "板书", 0, 0.5, verify = VerifyState.DOUBT)
        ))
        val sessions = listOf(session)

        val synced = ReviewCardStore.sync(sessions, 1000L)
        assertEquals(1, synced.size)
        val base = synced[0]
        assertEquals("card-k1", base.id)
        assertEquals(CardKind.REVIEW, base.kind)
        assertTrue(base.contentHash.isNotEmpty())

        // 首次错误事件（需巩固/答错）生成错题卡，不把待确认笔记变成错题卡。
        val wrong1 = ReviewCardStore.recordMistake(base, "需巩固时未答出", 2000L)
        assertNotNull(wrong1)
        assertEquals("wrong-k1", wrong1!!.id)
        assertEquals(CardKind.WRONG, wrong1.kind)
        assertEquals(1, wrong1.wrongCount)
        assertEquals("需巩固时未答出", wrong1.errorReason)
        assertTrue(wrong1.question.contains("错题重练"))
        assertEquals(base.answer, wrong1.answer)

        // 再次出错：同一知识点错题卡累计次数，不新增重复卡片。
        val wrong2 = ReviewCardStore.recordMistake(base, "错题再次未答出", 3000L)
        assertNotNull(wrong2)
        assertEquals("wrong-k1", wrong2!!.id)
        assertEquals(2, wrong2.wrongCount)
        assertEquals("错题再次未答出", wrong2.errorReason)
        val afterWrong = ReviewCardStore.loadAll()
        assertEquals(2, afterWrong.size)

        // 攻克后归档；sync 仍保留归档记录，再次出错会自动恢复激活。
        val resolved = ReviewCardStore.resolveMistake("wrong-k1", 4000L)
        assertNotNull(resolved)
        assertTrue(resolved!!.resolved)
        val syncedAgain = ReviewCardStore.sync(sessions, 5000L)
        val archivedWrong = syncedAgain.first { it.id == "wrong-k1" }
        assertTrue(archivedWrong.resolved)
        val revived = ReviewCardStore.recordMistake(base, "错题再次未答出", 6000L)
        assertNotNull(revived)
        assertFalse(revived!!.resolved)
        assertEquals(3, revived.wrongCount)

        // 笔记被移出/撤销入库后，对应知识点卡与错题卡一并清理。
        val withoutK1 = session.copy(notes = session.notes.filter { it.id != "k1" })
        val afterRemove = ReviewCardStore.sync(listOf(withoutK1), 7000L)
        assertTrue(afterRemove.none { it.id == "card-k1" || it.id == "wrong-k1" })
    }

    @Test
    fun test8_weights() {
        val high = mapOf("vark" to 20, "course" to -20)
        assertEquals(2.0, LearnerProfileStore.weightOf(high, "vark"), 0.0001)
        assertEquals(0.5, LearnerProfileStore.weightOf(high, "course"), 0.0001)
        assertEquals(1.3, LearnerProfileStore.weightOf(mapOf("term" to 3), "term"), 0.0001)
        assertEquals(1.0, LearnerProfileStore.weightOf(emptyMap(), "weak"), 0.0001)
    }

    @Test
    fun test9_edgeSkills() = runBlocking {
        val ctx = SkillContext(TestData.createDemoSessions(), "test-session-A")
        val r1 = SkillExecutor.execute(SkillCall("call-1", "not_exists", "{}"), ctx)
        assertFalse(r1.ok)
        assertTrue(r1.content.contains("未知技能"))
        val r2 = SkillExecutor.execute(SkillCall("call-2", "edge_nlp_terms", "{}"), ctx)
        assertFalse(r2.ok)
        assertTrue(r2.content.contains("text"))
        val r3 = SkillExecutor.execute(SkillCall("call-3", "edge_nlp_terms", "{\"text\":123}"), ctx)
        assertFalse(r3.ok)
        val r4 = SkillExecutor.execute(SkillCall("call-4", "edge_ocr", "{}"), ctx)
        assertFalse(r4.ok)
        val r5 = SkillExecutor.execute(SkillCall("call-5", "edge_ocr", "not-json"), ctx)
        assertFalse(r5.ok)
        val longText = "字".repeat(2001)
        val r6 = SkillExecutor.execute(SkillCall("call-6", "edge_read_aloud", "{\"text\":\"$longText\"}"), ctx)
        assertFalse(r6.ok)
        assertTrue(r6.content.contains("2000"))
        val stats = SkillCall("call-7", "edge_note_stats", "{}")
        val r7 = SkillExecutor.execute(stats, ctx)
        assertTrue(r7.ok)
        assertTrue(r7.content.contains("【测试数据集】"))
        val r8 = SkillExecutor.execute(stats, SkillContext(emptyList(), ""))
        assertFalse(r8.ok)
    }

    @Test
    fun test10_i18nResources() {
        val zh = TestStringResources.zh
        val en = TestStringResources.en
        val missing = TestStringResources.usedKeys.filter { !zh.containsKey(it) || !en.containsKey(it) }
        assertTrue("代码引用的键缺少中文或英文：$missing", missing.isEmpty())
        assertEquals("中英键集合不一致", zh.keys.sorted(), en.keys.sorted())
        val placeholderMismatch = zh.keys.filter {
            TestStringResources.placeholders(zh.getValue(it)) != TestStringResources.placeholders(en.getValue(it))
        }
        assertTrue("中英占位符不一致：$placeholderMismatch", placeholderMismatch.isEmpty())

        assertEquals("取消", t(R.string.apppanels_cancel))
        I18nService.setTestLanguage(LANG_EN)
        assertEquals("Cancel", t(R.string.apppanels_cancel))
        assertEquals("2 d 3 h 4 min", t(R.string.data_s_0_d_1_h_2_min, "2", "3", "4"))
        assertTrue(t(R.string.ai_please_briefly_describe_the_meaning_of_0, "A$&B").contains("A$&B"))
        I18nService.setTestLanguage(LANG_ZH)

        assertEquals(t(R.string.relay_send_relay), RelayService.logModeLabel(RelayLogMode.SEND))
        assertEquals(t(R.string.relay_receive_relay), RelayService.logModeLabel(RelayLogMode.RECEIVE))
        assertTrue(RelayService.isReceiveLog(RelayLogMode.RECEIVE))
        assertFalse(RelayService.isReceiveLog(RelayLogMode.SEND))
        assertEquals(t(R.string.relay_over_limit_cross_device_sync), RelayService.logResultLabel(RelayLogResult.TRIMMED))
        assertEquals(t(R.string.relay_restored), RelayService.logResultLabel(RelayLogResult.RESTORED))
        assertEquals(t(R.string.relay_id_only), RelayService.logResultLabel(RelayLogResult.ID_ONLY))
    }

    @Test
    fun test11_elapsedFormat() {
        assertEquals("0分钟", formatElapsedMinutes(0))
        assertEquals("0分钟", formatElapsedMinutes(-1000))
        assertEquals("59分钟", formatElapsedMinutes(59 * 60000L + 59999))
        assertEquals("1小时0分钟", formatElapsedMinutes(60 * 60000L))
        assertEquals("2小时3分钟", formatElapsedMinutes(2 * 3600000L + 3 * 60000L))
        assertEquals("23小时59分钟", formatElapsedMinutes(23 * 3600000L + 59 * 60000L))
        assertEquals("1天0小时1分钟", formatElapsedMinutes(24 * 3600000L + 60000L))
        assertEquals("1天1小时3分钟", formatElapsedMinutes(25 * 3600000L + 3 * 60000L))
        I18nService.setTestLanguage(LANG_EN)
        assertEquals("1 h 30 min", formatElapsedMinutes(90 * 60000L))
        assertEquals("1 d 0 h 5 min", formatElapsedMinutes(24 * 3600000L + 5 * 60000L))
        assertEquals("30 min", formatElapsedMinutes(30 * 60000L))
    }

    @Test
    fun test12_englishPrompts() {
        val profile = makePromptProfile()
        I18nService.setTestLanguage(LANG_EN)
        val planEn = PromptBuilder.plan("How should I study?", profile)
        val planSystemEn = planEn.messages[0].content
        assertTrue(planSystemEn.contains("Respond in English"))
        assertFalse(planSystemEn.contains("用中文"))
        assertTrue(planSystemEn.contains("In Class") && planSystemEn.contains("After Class"))
        val doubtEn = PromptBuilder.doubt("Attention is all you need.", profile)
        assertTrue(doubtEn.messages[0].content.contains("Strictly output a JSON object"))
        assertTrue(doubtEn.messages[1].content.contains("NOTE_START"))
        val organizeEn = PromptBuilder.organize("id=1 | title: test", "", profile)
        assertTrue(organizeEn.messages[0].content.contains("in English"))
        assertTrue(organizeEn.messages[0].content.contains("MATERIAL_START"))
        assertTrue(organizeEn.messages[1].content.contains("output JSON only"))
        val goalEn = PromptBuilder.goalPlan("Weekly plan", profile)
        assertTrue(goalEn.messages[0].content.contains("periodic learning goal"))
        assertTrue(goalEn.messages[1].content.contains("Goal: Weekly plan"))
        val compactEn = ProfileEngine.compact(profile)
        assertTrue(compactEn.contains("[Learner Profile"))
        assertFalse(compactEn.contains("学习者画像"))

        I18nService.setTestLanguage(LANG_ZH)
        val planZh = PromptBuilder.plan("我该怎么复习？", profile)
        assertTrue(planZh.messages[0].content.contains("用中文"))
        val doubtZh = PromptBuilder.doubt("二叉树是指每个节点最多有两个子节点的树结构。", profile)
        assertTrue(doubtZh.messages[0].content.contains("严格输出 JSON"))
        val organizeZh = PromptBuilder.organize("id=1 | 标题：测试", "", profile)
        assertTrue(organizeZh.messages[0].content.contains("分类名用中文"))
        val goalZh = PromptBuilder.goalPlan("每周复习", profile)
        assertTrue(goalZh.messages[0].content.contains("定期学习目标"))
        assertTrue(ProfileEngine.compact(profile).contains("【学习者画像"))
    }

    @Test
    fun test13_englishRules() = runBlocking {
        I18nService.setTestLanguage(LANG_EN)
        val defined = NoteItem("en-1", "A binary tree is defined as a tree structure where each node has at most two children.", NoteSource.OCR, "board #1", 0, 0.95, tags = "binary tree", verify = VerifyState.CONFIRMED)
        val cards = AIService.generateReviewCards(listOf(defined))
        assertEquals(1, cards.size)
        assertTrue(cards[0].question.lowercase().contains("binary tree"))
        assertTrue(cards[0].question.lowercase().contains("explain"))
        val fallbackNote = NoteItem("en-2", "Photosynthesis refers to the process by which plants convert light into chemical energy. It occurs in chloroplasts.", NoteSource.AUDIO, "audio", 0, 0.95, verify = VerifyState.CONFIRMED)
        val fallbackCards = AIService.generateReviewCards(listOf(fallbackNote))
        assertEquals(1, fallbackCards.size)
        assertTrue(fallbackCards[0].question.lowercase().contains("photosynthesis"))
        assertTrue(fallbackCards[0].question.lowercase().contains("briefly describe"))

        val tokenResult = NlpService.tokens("The quick brown fox and the lazy dog")
        assertTrue(tokenResult.tokens.contains("quick") && tokenResult.tokens.contains("fox"))
        assertFalse(tokenResult.tokens.contains("the") || tokenResult.tokens.contains("and"))

        val config = LLMConfigService.defaultConfig()
        val enNote = NoteItem("en-3", "Gradient descent is simple, but I think the learning rate might be too large? Not sure.", NoteSource.OCR, "board #2", 0, 0.9)
        val doubt = DoubtDiscoveryService.discover(enNote, emptyList(), config)
        assertTrue(doubt.ok && doubt.items.isNotEmpty())
        val reason = doubt.items[0].reason
        assertTrue(enNote.text.contains(doubt.items[0].quote))
        assertTrue(reason.contains("Question word") || reason.contains("Contrast") || reason.contains("Uncertain"))
    }

    @Test
    fun test14_storageFailureHonesty() = runBlocking {
        assertEquals("[]", SessionStore.encode(emptyList()))
        assertEquals(0, SessionStore.decode("[]").size)
        assertEquals(0, SessionStore.decode("{}").size)
        useBrokenStore()
        try {
            assertFalse(SettingsStore.putString("__flownote_test_key__", "1"))
            assertFalse(SessionStore.save(emptyList()))
            assertFalse(DataResetService.clearLearningData())
            val testNote = NoteItem("t-fail", "写入失败测试", NoteSource.AUDIO, "录音", 0, 0.9)
            assertFalse(ConfirmedNoteStore.put(testNote, "s", "课程", "in_class", 0))
            assertFalse(ConfirmedNoteStore.remove("t-fail"))
            assertFalse(MaterialStore.remove("t-fail"))
            assertFalse(MaterialStore.clear())
            assertFalse(MaterialStore.applyCategories(emptyList()))
            assertFalse(GoalStore.removeGoal("missing-goal"))
            assertFalse(GoalStore.clearPlans())
            val emptySchedules = emptyMap<String, ReviewSchedule>()
            assertFalse(ReviewScheduler.saveAll(emptySchedules))
            assertFalse(ReviewScheduler.clear())
            assertFalse(LearnerProfileStore.recordFeedback("vark", true))
            assertFalse(LearnerProfileStore.saveOverrideWithVersion("visual"))
            assertFalse(LearnerProfileStore.reset())
            assertFalse(LLMConfigService.clear())
            assertFalse(WebSearchService.clear())
            assertFalse(RelayService.savePackage(RelayPackage()))
        } finally {
            useFreshStore()
        }
    }

    @Test
    fun test16_nlpFallbackSkipsUnsupportedChars() {
        // 英文 / emoji / 韩文 / 全角字符混合文本：必须正常结束，不能因游标停滞而死循环
        val tokens = NlpService.fallbackTokens("二叉树😀한글ＡＢＣ quick fox")
        assertTrue(tokens.contains("quick"))
        assertTrue(tokens.contains("fox"))
        assertTrue(tokens.contains("二叉"))
        assertFalse(tokens.contains("😀"))
    }

    @Test
    fun test15_reviewSchedulerAlgo() {
        val DAY_MS = 24L * 60 * 60 * 1000
        val HOUR_MS = 60L * 60 * 1000
        val now = 1000000L
        val empty = ReviewScheduler.emptySchedule("card-1")
        assertEquals(0, empty.repetitions)
        assertEquals(0, empty.intervalDays)
        assertEquals(0, empty.lapses)
        assertEquals(2.5, empty.ease, 0.0001)
        assertTrue(ReviewScheduler.isDue(empty.dueAt, now))
        assertTrue(ReviewScheduler.isDue(now - 1, now))
        assertFalse(ReviewScheduler.isDue(now + 1, now))
        val first = ReviewScheduler.grade("card-1", null, 4, now)
        assertEquals(1, first.repetitions)
        assertEquals(1, first.intervalDays)
        assertEquals(2.5, first.ease, 0.0001)
        assertEquals(now + DAY_MS, first.dueAt)
        assertEquals(0, first.lapses)
        val second = ReviewScheduler.grade("card-1", first, 4, now)
        assertEquals(2, second.repetitions)
        assertEquals(3, second.intervalDays)
        assertEquals(2.5, second.ease, 0.0001)
        assertEquals(now + 3 * DAY_MS, second.dueAt)
        val third = ReviewScheduler.grade("card-1", second, 4, now)
        assertEquals(3, third.repetitions)
        assertEquals(8, third.intervalDays)
        assertEquals(2.5, third.ease, 0.0001)
        assertEquals(now + 8 * DAY_MS, third.dueAt)
        val strong = ReviewScheduler.grade("card-1", third, 5, now)
        assertEquals(2.6, strong.ease, 0.0001)
        val weak = ReviewScheduler.grade("card-1", third, 3, now)
        assertEquals(2.36, weak.ease, 0.0001)
        val lapse = ReviewScheduler.grade("card-1", third, 2, now)
        assertEquals(0, lapse.repetitions)
        assertEquals(0, lapse.intervalDays)
        assertEquals(1, lapse.lapses)
        assertEquals(2.3, lapse.ease, 0.0001)
        assertEquals(now + HOUR_MS, lapse.dueAt)
        val low = ReviewScheduler.emptySchedule("card-2").copy(ease = 1.4)
        val floored = ReviewScheduler.grade("card-2", low, 2, now)
        assertEquals(1.3, floored.ease, 0.0001)
    }

    @Test
    fun test18_profileDoesNotDoubleCountNoteMirrors() = runBlocking {
        useFreshStore()
        var session = StudySession(
            "s1", "积分", "高数", 1_700_000_000_000L, "test",
            scene = StudyScene.AFTER_CLASS,
            notes = (1..3).map { i ->
                NoteItem("n$i", "定积分定义与性质 $i", NoteSource.OCR, "板书", i * 1000L, 0.9, verify = VerifyState.CONFIRMED)
            }
        )
        val sessions = listOf(session)
        assertTrue(ConfirmedNoteStore.syncFromSessions(sessions))
        assertTrue(
            MaterialStore.add(
                MaterialItem(
                    id = "upload-1", title = "上传资料", content = "线性代数讲义",
                    course = "高数", scene = StudyScene.AFTER_CLASS, lang = MaterialLang.ZH
                )
            )
        )
        val profile = ProfileEngine.build(sessions)!!
        assertEquals(3, profile.confirmedNoteCount)
        // 三条已确认笔记的镜像是内部镜像，不应算作“上传资料”。
        assertEquals(1, profile.materialCount)
        val scene = profile.dimensions.first { it.key == ProfileDim.SCENE }
        assertEquals(4, scene.slices.sumOf { it.count })
        val material = profile.dimensions.first { it.key == ProfileDim.MATERIAL }
        assertEquals(1, material.slices.sumOf { it.count })

        // 旧笔记镜像同步更新，且同步调用不能遗漏 sessionCreatedAt/语种。
        session = session.updateNote("n1") { it.copy(text = "修正后的定积分定义", verify = VerifyState.CORRECTED) }
        assertTrue(ConfirmedNoteStore.syncFromSessions(listOf(session)))
        val mirror = MaterialStore.all().first { it.id == "n1" }
        assertEquals("修正后的定积分定义", mirror.content)
        assertEquals("n1", mirror.mirrorNoteId)
        assertEquals(MaterialLang.ZH, mirror.lang)
    }

    @Test
    fun test19_reviewStatePurgeAndStaleMasteryFiltered() = runBlocking {
        useFreshStore()
        SettingsStore.putString("review_mastery", "{\"card-gone\":3,\"card-keep\":1}")
        SettingsStore.putString("review_counts_v1", "{\"card-gone\":4,\"card-keep\":2}")
        ReviewScheduler.saveAll(
            mapOf(
                "card-gone" to ReviewScheduler.emptySchedule("card-gone"),
                "card-keep" to ReviewScheduler.emptySchedule("card-keep")
            )
        )
        val session = StudySession("s1", "会话", "课程", 1_700_000_000_000L, "test", notes = listOf(
            NoteItem("keep", "保留笔记", NoteSource.OCR, "板书", 0, 0.9, verify = VerifyState.CONFIRMED)
        ))
        val profile = ProfileEngine.build(listOf(session))!!
        val mastery = profile.dimensions.first { it.key == ProfileDim.MASTERY }
        // 已不存在的 card-gone 不应再计入画像掌握度。
        assertEquals(1, mastery.slices.sumOf { it.count })

        assertTrue(ReviewScheduler.purgeNoteStates(listOf("gone", "keep")))
        val masteryJson = SettingsStore.getString("review_mastery", "")
        val countsJson = SettingsStore.getString("review_counts_v1", "")
        assertFalse(masteryJson.contains("card-gone"))
        assertFalse(masteryJson.contains("card-keep"))
        assertFalse(countsJson.contains("card-gone"))
        assertFalse(countsJson.contains("card-keep"))
        assertTrue(ReviewScheduler.loadAll().isEmpty())
    }

    @Test
    fun test25_varkCalibrationActuallyChangesProfileAndRestores() = runBlocking {
        useFreshStore()
        // 三条已确认记录全部来自语音/录音（默认推断为听觉型 A）。
        val session = StudySession("s1", "会话", "课程", 1_700_000_000_000L, "test", notes = (1..3).map { i ->
            NoteItem("n$i", "语音内容 $i", NoteSource.AUDIO, "录音", i * 1000L, 0.9, verify = VerifyState.CONFIRMED)
        })
        assertTrue(ConfirmedNoteStore.syncFromSessions(listOf(session)))

        val defaultProfile = ProfileEngine.build(listOf(session))!!
        val defaultVark = defaultProfile.dimensions.first { it.key == ProfileDim.VARK }
        assertEquals(t(R.string.profile_auditory_a), defaultVark.slices[0].label)
        assertEquals(1.0, defaultVark.slices[0].ratio, 0.0001)

        // 校准为视觉型 V：必须真正改写主导偏向与切片占比，而不仅是调换顺序。
        assertTrue(LearnerProfileStore.saveOverrideWithVersion("V"))
        val calibrated = ProfileEngine.build(listOf(session))!!
        assertEquals("V", calibrated.varkOverride)
        val calibratedVark = calibrated.dimensions.first { it.key == ProfileDim.VARK }
        assertEquals(1, calibratedVark.slices.size)
        assertEquals(t(R.string.profile_visual_v), calibratedVark.slices[0].label)
        assertEquals(1.0, calibratedVark.slices[0].ratio, 0.0001)
        assertEquals(3, calibratedVark.slices[0].count)
        assertFalse(calibratedVark.inferred)
        assertTrue(calibratedVark.evidence.contains(t(R.string.profile_auditory_a)))
        assertTrue(calibrated.summary.contains(t(R.string.profile_visual_v)))
        assertTrue(calibrated.compact.contains(t(R.string.profile_compact_user_vark, t(R.string.profile_visual_v))))
        assertTrue(calibrated.compact.contains(t(R.string.profile_visual_v)))

        // 恢复到默认推断来源：清除校准但保留反馈权重，恢复原始统计结果。
        assertTrue(LearnerProfileStore.applyFeedback(listOf(ProfileDim.VARK), true))
        assertTrue(LearnerProfileStore.clearOverrideWithVersion())
        val restored = ProfileEngine.build(listOf(session))!!
        assertEquals("", restored.varkOverride)
        val restoredVark = restored.dimensions.first { it.key == ProfileDim.VARK }
        assertEquals(t(R.string.profile_auditory_a), restoredVark.slices[0].label)
        assertTrue(restoredVark.inferred)
        assertEquals(1.1, restoredVark.weight, 0.0001)
        assertEquals(1, restored.feedback[ProfileDim.VARK])
    }

    @Test
    fun test30_i18nPunctuationFollowsResourceAndLocalizedDimensionKeywords() {
        assertEquals(")", closingPunctuationFor("Existing sessions ("))
        assertEquals("）", closingPunctuationFor("已有会话（"))
        assertEquals("」", closingPunctuationFor("关键词「"))
        assertEquals("\"", closingPunctuationFor("keywords \""))
        assertEquals("“", closingPunctuationFor("Schlüsselwörter „"))
        assertEquals("]", closingPunctuationFor("[Summary · "))

        val jaKeywords = PromptDimensionKeywords.forTag("ja")
        assertTrue(jaKeywords.isNotEmpty())
        assertTrue(jaKeywords[ProfileDim.TIME].orEmpty().isNotEmpty())
        val question = jaKeywords.getValue(ProfileDim.TIME).first()
        I18nService.setTestLanguage("ja-JP")
        val picked = PromptBuilder.pickDimensions(question, makePromptProfile())
        assertTrue(picked.contains(ProfileDim.TIME))
        assertTrue(picked.size < ProfileDim.all().size)
        assertEquals(jaKeywords, PromptDimensionKeywords.forTag("ja-JP"))
    }

    @Test
    fun test20_goalPlanCannotBeAddedForMissingGoal() = runBlocking {
        useFreshStore()
        val plan = StudyPlan(id = "p1", goalId = "missing-goal", goalTitle = "x", content = "y")
        assertFalse(GoalStore.addPlan(plan))
        assertTrue(GoalStore.plans().isEmpty())
    }

    @Test
    fun test22_relayPackageRejectsMissingCreatedAt() {
        val sessions = TestData.createDemoSessions()
        val pkg = RelayService.build(sessions, "test-session-A")
        assertNotNull(RelayService.fromJson(RelayService.toJson(pkg)))
        assertNull(RelayService.fromJson(RelayService.toJson(pkg.copy(createdAt = 0))))
    }

    @Test
    fun test28_goalPlanBuildsDailyPlansAndPersists() {
        val goal = StudyGoal(
            id = "g1", title = "高数", course = "数学", scene = "all",
            period = GoalPeriod.WEEKLY, minutesPerPeriod = 140, createdAt = 1
        )
        val now = 1_700_000_000_000L
        val plans = GoalPlanService.buildDailyPlans(goal, "1. 课堂笔记整理\n2. 错题重做\n", now)
        assertEquals(7, plans.size)
        assertTrue(plans.all { it.startMillis > 0L && it.endMillis > it.startMillis && it.date.isNotEmpty() && it.content.isNotEmpty() })
        assertTrue(plans[0].startMillis < plans[1].startMillis)
        val plan = StudyPlan(id = "p1", goalId = "g1", goalTitle = "高数", content = "existing", generatedAt = now, dailyPlans = plans)
        val restored = StudyPlan.fromJson(parseJsonObject(plan.toJson().toString())!!)
        assertEquals("existing", restored.content)
        assertEquals(7, restored.dailyPlans.size)
        assertEquals(plans[0].date, restored.dailyPlans[0].date)
        assertEquals(plans[0].content, restored.dailyPlans[0].content)
    }

    @Test
    fun test27_deleteReviewCardPersistsAndRevivesWhenContentChanges() = runBlocking {
        useFreshStore()
        var session = StudySession("s1", "会话", "课程", 1_700_000_000_000L, "test", notes = listOf(
            NoteItem("k2", "光合作用是植物利用光能合成有机物的过程。", NoteSource.OCR, "板书", 0, 0.95, tags = "光合作用", verify = VerifyState.CONFIRMED)
        ))
        var sessions = listOf(session)
        val synced = ReviewCardStore.sync(sessions, 1000L)
        assertEquals(1, synced.size)
        val card = synced[0]
        assertTrue(ReviewCardStore.removeCard(card))
        assertTrue(ReviewCardStore.loadAll().isEmpty())

        // 内容未变化时，重新对账不会复活已删除的知识点卡。
        val resynced = ReviewCardStore.sync(sessions, 2000L)
        assertTrue(resynced.none { it.id == card.id })

        // 清理单卡复习进度（掌握度 + 排期）。
        assertTrue(SettingsStore.putString("review_mastery", "{\"card-k2\":3}"))
        assertTrue(ReviewScheduler.saveAll(mapOf("card-k2" to ReviewScheduler.emptySchedule("card-k2"))))
        assertTrue(ReviewScheduler.purgeCardIds(listOf("card-k2")))
        assertEquals("", SettingsStore.getString("review_mastery", ""))
        assertTrue(ReviewScheduler.loadAll().isEmpty())

        // 笔记正文变化后生成新的内容哈希，卡片可重新生成。
        session = session.updateNote("k2") {
            it.copy(text = "细胞呼吸是细胞分解有机物释放能量的过程。", tags = "细胞呼吸")
        }
        sessions = listOf(session)
        val updated = ReviewCardStore.sync(sessions, 3000L)
        assertTrue(updated.any { it.id == card.id })
    }

    @Test
    fun test26_removeSinglePlanKeepsGoalAndOtherPlans() = runBlocking {
        useFreshStore()
        val goal = StudyGoal(id = "g1", title = "目标", course = "数学", scene = "all", createdAt = 1)
        assertTrue(GoalStore.addGoal(goal))
        assertTrue(GoalStore.addPlan(StudyPlan(id = "p1", goalId = "g1", goalTitle = "目标", content = "a", generatedAt = 10)))
        assertTrue(GoalStore.addPlan(StudyPlan(id = "p2", goalId = "g1", goalTitle = "目标", content = "b", generatedAt = 20)))
        assertTrue(GoalStore.removePlan("p1"))
        assertFalse(GoalStore.removePlan("missing"))
        val remaining = GoalStore.plans()
        assertEquals(1, remaining.size)
        assertEquals("p2", remaining[0].id)
        assertEquals(1, GoalStore.goals().size)
    }

    @Test
    fun test23_hapticFeedbackToggleDefaultPersistenceAndFailure() = runBlocking {
        useFreshStore()
        assertTrue(HapticService.load())
        assertTrue(HapticService.save(false))
        assertFalse(HapticService.load())
        useBrokenStore()
        try {
            assertFalse(HapticService.save(true))
            // 存储不可写时读取回落默认值，不会谎报上一次写入的结果
            assertTrue(HapticService.load())
        } finally {
            useFreshStore()
        }
        assertTrue(HapticService.save(true))
        assertTrue(HapticService.load())
    }

    @Test
    fun test28_noteUseCasesConfirmUpdateRevokeDelete() = runBlocking {
        useFreshStore()
        val session = StudySession(
            "s1", "会话", "高数", 1_700_000_000_000L, "test", notes = listOf(
                NoteItem("n1", "定积分是求和的极限", NoteSource.OCR, "板书", 0, 0.5, verify = VerifyState.DOUBT)
            )
        )
        assertTrue(SessionStore.save(listOf(session)))
        val editor = TestSessionEditor(listOf(session))
        val useCases = NoteUseCases(editor)

        // 录音笔记无转写文字：拒绝入库并给出明确结果
        assertEquals(
            NoteOpResult.NEED_TRANSCRIBE,
            useCases.confirm(NoteItem("r1", "   ", NoteSource.RECORDING, "录音", 0, 0.9), session)
        )

        // 确认入库：写确认库 + 资料库镜像 + 笔记状态
        assertEquals(NoteOpResult.OK, useCases.confirm(session.notes[0], session))
        assertTrue(ConfirmedNoteStore.has("n1"))
        val confirmedNote = editor.currentSessions[0].notes[0]
        assertEquals(VerifyState.CONFIRMED, confirmedNote.verify)
        assertEquals("定积分是求和的极限", MaterialStore.all().first { it.id == "n1" }.content)

        // 重复确认不重复写，直接返回已确认
        assertEquals(NoteOpResult.ALREADY_CONFIRMED, useCases.confirm(confirmedNote, editor.currentSessions[0]))

        // 已入库笔记改正文：确认库与资料库镜像同步更新
        assertEquals(NoteOpResult.OK, useCases.updateText("n1", editor.currentSessions[0], "修正后的正文"))
        val corrected = editor.currentSessions[0].notes[0]
        assertEquals(VerifyState.CORRECTED, corrected.verify)
        assertEquals("修正后的正文", corrected.text)
        assertEquals("修正后的正文", MaterialStore.all().first { it.id == "n1" }.content)

        // 撤销入库：退回未核对，移除确认库记录与资料库镜像
        assertEquals(NoteOpResult.OK, useCases.revoke(corrected))
        assertEquals(VerifyState.UNCHECKED, editor.currentSessions[0].notes[0].verify)
        assertFalse(ConfirmedNoteStore.has("n1"))
        assertTrue(MaterialStore.all().none { it.id == "n1" })

        // 删除笔记
        assertEquals(NoteOpResult.OK, useCases.delete(editor.currentSessions[0].notes[0], editor.currentSessions[0]))
        assertTrue(editor.currentSessions[0].notes.isEmpty())
    }

    @Test
    fun test29_sessionUseCasesCreateUpdateDeleteCascade() = runBlocking {
        useFreshStore()
        val editor = TestSessionEditor(emptyList())
        val useCases = SessionUseCases(editor)

        val created = useCases.create("  数学复习 ", "高数", StudyScene.AFTER_CLASS, "test", now = 1_700_000_000_000L)
        assertNotNull(created)
        assertEquals("数学复习", created!!.title)
        assertEquals(StudyScene.AFTER_CLASS, created.scene)
        assertEquals(1, editor.currentSessions.size)
        assertTrue(SessionStore.load().any { it.id == created.id })

        assertTrue(useCases.update(created.id, "改名", "线代", StudyScene.IN_CLASS))
        assertEquals("改名", editor.currentSessions[0].title)
        assertFalse(useCases.update("missing", "x", "y", StudyScene.IN_CLASS))

        // 带已确认笔记的会话：删除时级联清理确认库与资料库镜像
        val note = NoteItem("n2", "光合作用是植物利用光能合成有机物的过程。", NoteSource.OCR, "板书", 0, 0.9, verify = VerifyState.CONFIRMED)
        val target = editor.currentSessions[0].copy(notes = listOf(note))
        assertTrue(editor.commitSessions { listOf(target) })
        assertTrue(ConfirmedNoteStore.syncFromSessions(listOf(target)))
        assertTrue(ConfirmedNoteStore.has("n2"))
        assertTrue(MaterialStore.all().any { it.id == "n2" })

        val deletion = useCases.delete(target)
        assertTrue(deletion.ok)
        assertTrue(deletion.sessions.isEmpty())
        assertTrue(editor.currentSessions.isEmpty())
        assertFalse(ConfirmedNoteStore.has("n2"))
        assertTrue(MaterialStore.all().none { it.id == "n2" })
    }

}

/** 测试用会话状态持有者：沿用生产口径（先落库再更新内存快照）。 */
private class TestSessionEditor(initial: List<StudySession>) : SessionEditor {
    private var current: List<StudySession> = initial

    override val currentSessions: List<StudySession> get() = current

    override suspend fun commitSessions(transform: (List<StudySession>) -> List<StudySession>): Boolean {
        val next = transform(current)
        if (!SessionStore.save(next)) return false
        current = next
        return true
    }

    override fun publishSessions(sessions: List<StudySession>) {
        current = sessions
    }
}
