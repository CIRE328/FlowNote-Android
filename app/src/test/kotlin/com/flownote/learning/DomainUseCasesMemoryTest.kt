package com.flownote.learning

import com.flownote.learning.data.Storage
import com.flownote.learning.domain.CaptureUseCases
import com.flownote.learning.domain.GoalUseCases
import com.flownote.learning.domain.MaterialUseCases
import com.flownote.learning.domain.NoteOpResult
import com.flownote.learning.domain.NoteUseCases
import com.flownote.learning.domain.ProfileUseCases
import com.flownote.learning.domain.ReviewUseCases
import com.flownote.learning.domain.SessionRepository
import com.flownote.learning.model.CardKind
import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.GoalPeriod
import com.flownote.learning.model.GoalStore
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LANG_ZH
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLM_FEATURE_AUDIO_TRANSCRIBE
import com.flownote.learning.model.LLM_FEATURE_CAPTURE_TRANSLATE
import com.flownote.learning.model.LLM_FEATURE_NOTE_OPTIMIZE
import com.flownote.learning.model.LLM_FEATURE_PROFILE_QA
import com.flownote.learning.model.MaterialCategory
import com.flownote.learning.model.MaterialItem
import com.flownote.learning.model.MaterialLang
import com.flownote.learning.model.MaterialStore
import com.flownote.learning.model.MediaMetadataResult
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.ProfileDim
import com.flownote.learning.model.ReviewCard
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.StudyGoal
import com.flownote.learning.model.StudyPlan
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.VerifyState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 复习 / 目标 / 资料库 / 采集 / 画像 / 笔记用例的纯 JVM 单测。
 *
 * 只覆盖「内存后端下能跑通」的编排与纯函数；需要 Context、真实文件系统或网络的方法不在这里。
 */
class DomainUseCasesMemoryTest {

    @Before
    fun setUp() {
        SettingsStore.clearBackend()
        Storage.useBackend(InMemoryStorageBackend())
        SettingsStore.useBackend(InMemorySettingsBackend())
        I18nService.setTestProvider { resId, args -> DomainTestStrings.provide(resId, args) }
        I18nService.setTestLanguage(LANG_ZH)
    }

    @After
    fun tearDown() {
        I18nService.setTestProvider(null)
        I18nService.setTestLanguage(null)
        SettingsStore.clearBackend()
        Storage.useBackend(InMemoryStorageBackend())
    }

    private fun confirmedSession(): StudySession = StudySession(
        "s1", "会话", "课程", 1_700_000_000_000L, "test",
        notes = listOf(
            NoteItem("k1", "二叉树是指每个节点最多有两个子节点的树结构。", NoteSource.OCR, "板书", 0, 0.95, tags = "二叉树", verify = VerifyState.CONFIRMED),
            NoteItem("d1", "待确认笔记不会生成卡片。", NoteSource.OCR, "板书", 0, 0.5, verify = VerifyState.DOUBT)
        )
    )

    // ------------------------------------------------------------------ 复习

    @Test
    fun review_syncCardsRecordMistakeResolveMistakeAndRemoveCard() = runBlocking<Unit> {
        val editor = SessionRepository()
        val useCases = ReviewUseCases(editor)
        val session = confirmedSession()
        editor.publishSessions(listOf(session))

        // 不传会话时取 editor.currentSessions
        val synced = useCases.syncCards()
        assertEquals(1, synced.size)
        val base = synced[0]
        assertEquals("card-k1", base.id)
        assertEquals(CardKind.REVIEW, base.kind)
        assertTrue(base.contentHash.isNotEmpty())
        // 显式传入与默认口径结果一致
        assertEquals(synced.map { it.id }, useCases.syncCards(listOf(session)).map { it.id })

        // 首次出错生成错题卡
        val wrong1 = useCases.recordMistake(base, "需巩固时未答出", 2000L)
        assertNotNull(wrong1)
        assertEquals("wrong-k1", wrong1!!.id)
        assertEquals(CardKind.WRONG, wrong1.kind)
        assertEquals(1, wrong1.wrongCount)
        assertEquals("需巩固时未答出", wrong1.errorReason)

        // 再次出错累计次数，不新增卡片
        val wrong2 = useCases.recordMistake(base, "再次未答出", 3000L)
        assertNotNull(wrong2)
        assertEquals("wrong-k1", wrong2!!.id)
        assertEquals(2, wrong2.wrongCount)
        assertEquals("再次未答出", wrong2.errorReason)

        // 攻克后归档；不存在的错题卡返回 null
        val resolved = useCases.resolveMistake("wrong-k1", 4000L)
        assertNotNull(resolved)
        assertTrue(resolved!!.resolved)
        assertNull(useCases.resolveMistake("missing-card", 4000L))

        // 对账保留归档状态
        val afterSync = useCases.syncCards(listOf(session))
        assertTrue(afterSync.first { it.id == "wrong-k1" }.resolved)

        // 再次出错自动恢复激活
        val revived = useCases.recordMistake(base, "又错了", 5000L)
        assertNotNull(revived)
        assertFalse(revived!!.resolved)
        assertEquals(3, revived.wrongCount)

        // 单独删除知识点卡后，内容未变时不会被重新对账生成
        assertTrue(useCases.removeCard(base))
        val afterRemove = useCases.syncCards(listOf(session))
        assertTrue(afterRemove.none { it.id == "card-k1" })
        assertTrue(afterRemove.any { it.id == "wrong-k1" })
    }

    @Test
    fun review_settingsKeys_roundTripAndReportFailure() = runBlocking<Unit> {
        val useCases = ReviewUseCases(SessionRepository())
        assertEquals("", useCases.getSetting("review_domain_test_key"))
        assertEquals("3", useCases.getSetting("review_domain_test_key", "3"))
        assertTrue(useCases.putSetting("review_domain_test_key", "1"))
        assertEquals("1", useCases.getSetting("review_domain_test_key"))

        SettingsStore.useBackend(UnavailableSettingsBackend())
        assertFalse(useCases.putSetting("review_domain_test_key", "2"))
        assertEquals("3", useCases.getSetting("review_domain_test_key", "3"))
    }

    // ------------------------------------------------------------------ 目标

    @Test
    fun goal_addUpdateRemoveGoalsAndCascadePlans() = runBlocking<Unit> {
        val useCases = GoalUseCases(SessionRepository())
        assertTrue(useCases.goals().isEmpty())
        assertTrue(useCases.plans().isEmpty())

        val goal = StudyGoal(
            id = "g1", title = "高数", course = "数学", scene = "all",
            period = GoalPeriod.WEEKLY, minutesPerPeriod = 140, createdAt = 1
        )
        assertTrue(useCases.addGoal(goal))
        val goals = useCases.goals()
        assertEquals(1, goals.size)
        assertEquals("g1", goals[0].id)
        assertEquals(140, goals[0].minutesPerPeriod)
        assertFalse(goals[0].done)

        // 更新完成状态；不存在的目标更新失败
        assertTrue(useCases.updateGoal(goal.copy(done = true)))
        assertTrue(useCases.goals()[0].done)
        assertFalse(useCases.updateGoal(goal.copy(id = "missing-goal")))

        // 计划由存储层写入（用例层只提供读取与删除）
        assertTrue(GoalStore.addPlan(StudyPlan(id = "p1", goalId = "g1", goalTitle = "高数", content = "a", generatedAt = 10)))
        assertTrue(GoalStore.addPlan(StudyPlan(id = "p2", goalId = "g1", goalTitle = "高数", content = "b", generatedAt = 20)))
        assertEquals(2, useCases.plans().size)

        assertTrue(useCases.removePlan("p1"))
        assertFalse(useCases.removePlan("p1"))
        assertFalse(useCases.removePlan("missing-plan"))
        assertEquals(listOf("p2"), useCases.plans().map { it.id })

        // 删除目标连同其计划历史
        assertTrue(useCases.removeGoal("g1"))
        assertTrue(useCases.goals().isEmpty())
        assertTrue(useCases.plans().isEmpty())
    }

    @Test
    fun goal_buildDailyPlans_honoursDaysParameter() {
        val useCases = GoalUseCases(SessionRepository())
        val goal = StudyGoal(
            id = "g1", title = "高数", course = "数学", scene = "all",
            period = GoalPeriod.WEEKLY, minutesPerPeriod = 140, createdAt = 1
        )
        val now = 1_700_000_000_000L
        val week = useCases.buildDailyPlans(goal, "1. 课堂笔记整理\n2. 错题重做\n", now)
        assertEquals(7, week.size)
        assertTrue(week.all { it.startMillis > 0L && it.endMillis > it.startMillis && it.date.isNotEmpty() && it.content.isNotEmpty() })

        val three = useCases.buildDailyPlans(goal, "1. 课堂笔记整理\n", now, days = 3)
        assertEquals(3, three.size)
        assertTrue(three[0].startMillis < three[1].startMillis)
        assertTrue(useCases.buildDailyPlans(goal, "1. 课堂笔记整理\n", now, days = 0).isEmpty())
    }

    // ------------------------------------------------------------------ 资料库

    @Test
    fun material_addUpdateRemoveAndSnapshotRollback() = runBlocking<Unit> {
        val useCases = MaterialUseCases(SessionRepository())
        assertNotNull(useCases.allMaterialsOrNull())
        assertTrue(useCases.allMaterials().isEmpty())

        val item = MaterialItem(
            id = "m1", title = "讲义", content = "线性代数",
            course = "高数", scene = StudyScene.AFTER_CLASS, lang = MaterialLang.ZH
        )
        assertTrue(useCases.addMaterial(item))
        assertEquals(1, useCases.allMaterials().size)

        val updated = item.copy(content = "线性代数（修订）")
        assertTrue(useCases.updateMaterial(updated))
        assertEquals("线性代数（修订）", useCases.allMaterials().first { it.id == "m1" }.content)
        // 不存在的资料更新失败
        assertFalse(useCases.updateMaterial(item.copy(id = "missing-material")))

        // 分类：空分类列表直接返回 false
        assertFalse(useCases.applyMaterialCategories(emptyList()))
        assertTrue(useCases.applyMaterialCategories(listOf(MaterialCategory(name = "重点", itemIds = listOf("m1"), reason = "r"))))
        assertEquals("重点", useCases.allMaterials().first { it.id == "m1" }.category)

        // 拍快照 → 破坏 → 回滚
        val backup = useCases.snapshotMaterial("m1")
        assertNotNull(backup.item)
        assertEquals("重点", backup.item!!.category)
        assertEquals(1, backup.categories.size)

        assertTrue(useCases.updateMaterial(updated.copy(content = "被改坏", category = "")))
        assertTrue(useCases.applyMaterialCategories(listOf(MaterialCategory(name = "其他资料", itemIds = listOf("m1")))))
        assertEquals("被改坏", useCases.allMaterials().first { it.id == "m1" }.content)
        assertEquals("其他资料", MaterialStore.categories()[0].name)

        assertTrue(useCases.restoreMaterialSnapshot("m1", backup))
        val restored = useCases.allMaterials().first { it.id == "m1" }
        assertEquals("线性代数（修订）", restored.content)
        assertEquals("重点", restored.category)
        val restoredCats = MaterialStore.categories()
        assertEquals(1, restoredCats.size)
        assertEquals("重点", restoredCats[0].name)
        assertEquals(listOf("m1"), restoredCats[0].itemIds)

        assertTrue(useCases.removeMaterial("m1"))
        assertTrue(useCases.allMaterials().isEmpty())
    }

    @Test
    fun material_confirmedRecordsCrudAndMirrorEnsure() = runBlocking<Unit> {
        val useCases = MaterialUseCases(SessionRepository())
        val note = NoteItem("n1", "定积分是求和的极限", NoteSource.OCR, "板书", 0, 0.95, tags = "定积分", verify = VerifyState.CONFIRMED)

        assertTrue(useCases.putConfirmedRecord(note, "s1", "高数", StudyScene.IN_CLASS, 1_700_000_000_000L))
        val record = useCases.confirmedRecord("n1")
        assertNotNull(record)
        assertEquals("s1", record!!.sessionId)
        assertEquals("高数", record.course)
        assertNull(useCases.confirmedRecord("missing-note"))
        assertEquals(1, useCases.allConfirmedOrNull()!!.size)
        assertEquals(1, useCases.allConfirmed().size)

        // 覆盖写回保持原有顺序
        assertTrue(useCases.restoreConfirmedRecord(record.copy(course = "线代")))
        assertEquals("线代", useCases.confirmedRecord("n1")!!.course)
        assertEquals(1, useCases.allConfirmed().size)

        assertTrue(useCases.removeConfirmedRecord("n1"))
        assertNull(useCases.confirmedRecord("n1"))

        // 镜像资料：写入一次、重复调用幂等、缺少 sessionId 时拒绝
        val mirrorNote = NoteItem("n2", "光合作用是植物利用光能合成有机物的过程。", NoteSource.OCR, "板书", 0, 0.95, verify = VerifyState.CONFIRMED)
        assertTrue(useCases.ensureMaterialFromNote(mirrorNote, "生物", StudyScene.IN_CLASS, 1_700_000_000_000L, "s1"))
        val mirror = useCases.allMaterials().first { it.id == "n2" }
        assertEquals("n2", mirror.mirrorNoteId)
        assertEquals("s1", mirror.sessionId)
        assertTrue(useCases.ensureMaterialFromNote(mirrorNote, "生物", StudyScene.IN_CLASS, 1_700_000_000_000L, "s1"))
        assertEquals(1, useCases.allMaterials().count { it.id == "n2" })
        assertFalse(useCases.ensureMaterialFromNote(mirrorNote, "生物", StudyScene.IN_CLASS, 1_700_000_000_000L, ""))
    }

    @Test
    fun useCases_degradeHonestlyWhenStorageUnavailable() = runBlocking<Unit> {
        val editor = SessionRepository()
        val material = MaterialUseCases(editor)
        val review = ReviewUseCases(editor)
        val goal = GoalUseCases(editor)
        val capture = CaptureUseCases(editor)

        Storage.useBackend(null)
        // 读取：区分「读不到」与「为空」
        assertNull(material.allMaterialsOrNull())
        assertTrue(material.allMaterials().isEmpty())
        assertNull(material.allConfirmedOrNull())
        assertTrue(material.allConfirmed().isEmpty())
        assertNull(capture.allMaterialsOrNull())
        assertTrue(goal.goals().isEmpty())
        assertTrue(goal.plans().isEmpty())
        // 写入：如实返回失败 / null / 空
        assertFalse(material.addMaterial(MaterialItem(id = "m1")))
        assertNull(material.confirmedRecord("n1"))
        assertTrue(review.syncCards(emptyList()).isEmpty())
        assertNull(
            review.recordMistake(
                ReviewCard(id = "card-x", question = "q", answer = "a", sourceNoteId = "n", sourceRef = "r"),
                "reason",
                1L
            )
        )
        assertNull(review.resolveMistake("wrong-x", 1L))
        assertFalse(goal.addGoal(StudyGoal(id = "g1")))
        assertFalse(goal.removeGoal("g1"))
        assertFalse(goal.removePlan("p1"))

        Storage.useBackend(InMemoryStorageBackend())
        assertNotNull(material.allMaterialsOrNull())
    }

    // ------------------------------------------------------------------ 采集

    @Test
    fun capture_llmReadinessFeatureFlagsAndMediaSummary() = runBlocking<Unit> {
        val useCases = CaptureUseCases(SessionRepository())
        assertEquals(LLM_FEATURE_CAPTURE_TRANSLATE, useCases.LLM_FEATURE_CAPTURE_TRANSLATE)
        assertEquals(LLM_FEATURE_AUDIO_TRANSCRIBE, useCases.LLM_FEATURE_AUDIO_TRANSCRIBE)

        val ready = LLMConfig(enabled = true, baseUrl = "https://api.example.com", apiKey = "k", model = "m")
        assertTrue(useCases.isLlmReady(ready))
        assertFalse(useCases.isLlmReady(LLMConfig()))
        assertTrue(useCases.isLlmFeatureEnabled(ready, LLM_FEATURE_CAPTURE_TRANSLATE))
        assertFalse(
            useCases.isLlmFeatureEnabled(
                ready.copy(features = ready.features.withFeature(LLM_FEATURE_CAPTURE_TRANSLATE, false)),
                LLM_FEATURE_CAPTURE_TRANSLATE
            )
        )
        assertFalse(useCases.isLlmFeatureEnabled(ready.copy(enabled = false), LLM_FEATURE_AUDIO_TRANSCRIBE))
        assertFalse(useCases.isLlmFeatureEnabled(ready, "unknownFeature"))

        val meta = MediaMetadataResult(
            success = true, title = "讲座", duration = "01:30",
            mimeType = "audio/mp4", sampleRate = "44100", trackCount = "2"
        )
        val text = useCases.summarizeMedia(meta, "lecture.mp4")
        assertTrue(text.contains("lecture.mp4"))
        assertTrue(text.contains("讲座"))
        assertTrue(text.contains("01:30"))
        assertTrue(text.contains("audio/mp4"))
        assertTrue(text.contains("44100"))
        assertEquals(6, text.lines().size)

        // 空字段不产生空行
        val minimal = useCases.summarizeMedia(MediaMetadataResult(success = true), "empty.mp4")
        assertEquals(1, minimal.lines().size)
        assertTrue(minimal.contains("empty.mp4"))

        // 记住「不支持音频转写」只清进程内缓存，不写盘也不抛异常
        useCases.markAudioUnsupported(ready, "detail")

        assertNotNull(useCases.allMaterialsOrNull())
    }

    // ------------------------------------------------------------------ 画像

    @Test
    fun profile_overrideFeedbackAndReset() = runBlocking<Unit> {
        val editor = SessionRepository()
        val useCases = ProfileUseCases(editor)
        val session = StudySession(
            "s1", "会话", "课程", 1_700_000_000_000L, "test",
            notes = (1..3).map { i ->
                NoteItem("n" + i, "语音内容 " + i, NoteSource.AUDIO, "录音", i * 1000L, 0.9, verify = VerifyState.CONFIRMED)
            }
        )
        editor.publishSessions(listOf(session))
        assertTrue(ConfirmedNoteStore.syncFromSessions(listOf(session)))

        // 默认取 editor.currentSessions
        val base = useCases.refreshProfile()
        assertEquals("", base.varkOverride)
        assertEquals(1, base.sessionCount)
        assertEquals(3, base.confirmedNoteCount)
        assertTrue(base.dimensions.isNotEmpty())

        assertTrue(useCases.saveVarkOverride("V"))
        assertEquals("V", useCases.refreshProfile().varkOverride)
        assertTrue(useCases.clearVarkOverride())
        assertEquals("", useCases.refreshProfile().varkOverride)

        assertTrue(useCases.applyFeedback(listOf(ProfileDim.VARK), true))
        assertEquals(1, useCases.refreshProfile().feedback[ProfileDim.VARK])
        assertTrue(useCases.resetProfile())
        assertEquals("", useCases.resolveProfile().varkOverride)

        val ready = LLMConfig(enabled = true, baseUrl = "https://api.example.com", apiKey = "k", model = "m")
        assertTrue(useCases.isLlmReady(ready))
        assertTrue(useCases.isFeatureEnabled(ready, LLM_FEATURE_PROFILE_QA))
        assertFalse(useCases.isFeatureEnabled(ready.copy(enabled = false), LLM_FEATURE_PROFILE_QA))
        assertFalse(useCases.isFeatureEnabled(ready, "unknownFeature"))
    }

    // ------------------------------------------------------------------ 笔记（阶段 1 扩展部分）

    @Test
    fun note_correctionOnlyConfirmAndRollback() = runBlocking<Unit> {
        val editor = SessionRepository()
        val useCases = NoteUseCases(editor)
        val session = StudySession(
            "s1", "会话", "高数", 1_700_000_000_000L, "test",
            notes = listOf(
                NoteItem("n1", "定积分是求和的极限", NoteSource.OCR, "板书", 0, 0.9, tags = "定积分"),
                NoteItem("n2", "光合作用是植物利用光能合成有机物的过程。", NoteSource.OCR, "板书", 0, 0.9, tags = "光合作用")
            )
        )
        editor.publishSessions(listOf(session))

        // 空正文被拒绝；不存在的笔记按 OK 返回（无事可做）
        assertEquals(NoteOpResult.EMPTY_TEXT, useCases.saveCorrectionOnly("n1", session, "   "))
        assertEquals(NoteOpResult.OK, useCases.saveCorrectionOnly("missing", session, "x"))

        // 仅修正：不入库，保持未核对
        assertEquals(NoteOpResult.OK, useCases.saveCorrectionOnly("n1", session, "  修正后的正文  "))
        val corrected = editor.currentSessions[0].notes.first { it.id == "n1" }
        assertEquals("修正后的正文", corrected.text)
        assertTrue(corrected.hasHistory())
        assertEquals(VerifyState.UNCHECKED, corrected.verify)
        assertTrue(useCases.confirmedNoteIds().isEmpty())

        // 入库后再走「仅修正」被拒绝
        assertEquals(NoteOpResult.OK, useCases.confirm(corrected, editor.currentSessions[0]))
        val confirmed = editor.currentSessions[0].notes.first { it.id == "n1" }
        // 有修正历史的笔记入库后记为 CORRECTED（保留「曾修正」留痕），无修正历史才是 CONFIRMED
        assertEquals(VerifyState.CORRECTED, confirmed.verify)
        assertEquals(NoteOpResult.LOCKED_IN_DB, useCases.saveCorrectionOnly("n1", editor.currentSessions[0], "再改一次"))
        assertTrue(useCases.confirmedNoteIds().contains("n1"))

        // 回滚：确认库与资料库恢复到操作前快照
        val prevConfirmed = ConfirmedNoteStore.get("n1")
        assertNotNull(prevConfirmed)
        val prevMaterial = MaterialStore.snapshot("n1")
        assertTrue(ConfirmedNoteStore.remove("n1"))
        assertTrue(MaterialStore.remove("n1"))
        assertNull(ConfirmedNoteStore.get("n1"))
        assertTrue(MaterialStore.all().none { it.id == "n1" })

        useCases.restoreConfirmedAndMaterial("n1", prevConfirmed, prevMaterial)
        assertNotNull(ConfirmedNoteStore.get("n1"))
        assertEquals(prevConfirmed!!.course, ConfirmedNoteStore.get("n1")!!.course)
        assertTrue(MaterialStore.all().any { it.id == "n1" })
    }

    @Test
    fun note_mediaUsageAndLlmFlags() = runBlocking<Unit> {
        val editor = SessionRepository()
        val useCases = NoteUseCases(editor)
        val base = StudySession(
            "s1", "会话", "高数", 1_700_000_000_000L, "test",
            notes = listOf(NoteItem("n2", "带媒体的笔记", NoteSource.OCR, "板书", 0, 0.9, tags = "媒体"))
        )
        editor.publishSessions(listOf(base.replaceNote(base.notes[0].copy(mediaUri = "file://a.jpg"))))

        assertTrue(useCases.isMediaUsedByOthers("file://a.jpg", "other-note"))
        assertFalse(useCases.isMediaUsedByOthers("file://a.jpg", "n2"))
        assertFalse(useCases.isMediaUsedByOthers("file://missing.jpg", "n2"))

        val ready = LLMConfig(enabled = true, baseUrl = "https://api.example.com", apiKey = "k", model = "m")
        assertTrue(useCases.isLlmReady(ready))
        assertFalse(useCases.isLlmReady(LLMConfig()))
        assertTrue(useCases.isNoteOptimizeEnabled(ready))
        assertTrue(useCases.isAudioTranscribeEnabled(ready))
        val optimizeOff = ready.copy(features = ready.features.withFeature(LLM_FEATURE_NOTE_OPTIMIZE, false))
        assertFalse(useCases.isNoteOptimizeEnabled(optimizeOff))
        assertTrue(useCases.isAudioTranscribeEnabled(optimizeOff))
    }
}
