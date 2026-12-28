package com.flownote.learning

import com.flownote.learning.data.Storage
import com.flownote.learning.domain.SessionRepository
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LANG_ZH
import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.StudySession
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [SessionRepository] 的纯 JVM 单测：只验证「持久化成功才替换内存态」这一条契约，
 * 以及 publishSessions / updateSessions / updateActiveId / reset / loadFromStore 的内存语义。
 *
 * 持久化走注入的内存后端，不触碰真实文件系统与 Android Context。
 */
class DomainSessionRepositoryTest {

    @Before
    fun setUp() {
        SettingsStore.clearBackend()
        Storage.useBackend(InMemoryStorageBackend())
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

    private fun session(id: String, title: String = "会话-" + id): StudySession =
        StudySession(id, title, "课程", 1_700_000_000_000L, "test")

    @Test
    fun commitSessions_persistsThenReplacesMemoryState() = runBlocking<Unit> {
        val repo = SessionRepository()
        assertTrue(repo.currentSessions.isEmpty())
        assertEquals("", repo.activeId.value)

        var seenSize = -1
        val ok = repo.commitSessions { current -> seenSize = current.size; current + session("s1") }
        assertTrue(ok)
        // 变换基于提交前的内存快照
        assertEquals(0, seenSize)
        assertEquals(listOf("s1"), repo.currentSessions.map { it.id })
        assertEquals(listOf("s1"), repo.sessions.value.map { it.id })
        // 落库与内存态一致
        assertEquals(listOf("s1"), SessionStore.load().map { it.id })

        // 第二次提交基于上一次的结果
        assertTrue(repo.commitSessions { it + session("s2") })
        assertEquals(listOf("s1", "s2"), repo.currentSessions.map { it.id })
        assertEquals(listOf("s1", "s2"), SessionStore.load().map { it.id })
    }

    @Test
    fun commitSessions_dropsSessionsMissingFromNewSnapshot() = runBlocking<Unit> {
        val repo = SessionRepository()
        assertTrue(repo.commitSessions { listOf(session("s1"), session("s2")) })
        assertTrue(repo.commitSessions { current -> current.filter { it.id != "s1" } })
        assertEquals(listOf("s2"), repo.currentSessions.map { it.id })
        // 持久化层同步删除，不再残留旧会话
        assertEquals(listOf("s2"), SessionStore.load().map { it.id })
    }

    @Test
    fun commitSessions_returnsFalseAndKeepsStateWhenPersistFails() = runBlocking<Unit> {
        // 本测试要验证「失败提交不污染持久化层」，因此必须复用同一个后端实例：
        // 换一个新的内存后端会把失败前写入的数据一并丢掉，断言就失去意义。
        val backend = InMemoryStorageBackend()
        Storage.useBackend(backend)
        val repo = SessionRepository()
        assertTrue(repo.commitSessions { it + session("s1") })
        val before = repo.currentSessions

        // 存储不可用：SessionStore.save 返回 false
        Storage.useBackend(null)
        val ok = repo.commitSessions { it + session("s2") }
        assertFalse(ok)
        // 内存态与持久化层都没有被这次失败提交污染
        assertEquals(listOf("s1"), repo.currentSessions.map { it.id })
        assertSame(before, repo.currentSessions)
        assertEquals(listOf("s1"), repo.sessions.value.map { it.id })

        Storage.useBackend(backend)
        assertEquals(listOf("s1"), SessionStore.load().map { it.id })
    }

    @Test
    fun commitSessions_returnsFalseOnEmptyRepositoryWhenPersistFails() = runBlocking<Unit> {
        val repo = SessionRepository()
        Storage.useBackend(null)
        assertFalse(repo.commitSessions { it + session("s1") })
        assertTrue(repo.currentSessions.isEmpty())
        Storage.useBackend(InMemoryStorageBackend())
        assertTrue(SessionStore.load().isEmpty())
    }

    @Test
    fun commitSessions_returnsTrueWithoutPersistingWhenTransformReturnsSameInstance() = runBlocking<Unit> {
        val repo = SessionRepository()
        val list = listOf(session("s1"))
        repo.publishSessions(list)

        // 存储不可用：若真的去落库就会失败，返回 true 说明走的是「同一实例」短路分支
        Storage.useBackend(null)
        assertTrue(repo.commitSessions { it })
        assertSame(list, repo.currentSessions)

        Storage.useBackend(InMemoryStorageBackend())
        assertTrue(SessionStore.load().isEmpty())
    }

    @Test
    fun commitSessions_equalButNewListStillPersists() = runBlocking<Unit> {
        val repo = SessionRepository()
        val list = listOf(session("s1"))
        repo.publishSessions(list)

        // 内容相等但不是同一实例：不做短路，必须真的落库
        Storage.useBackend(null)
        assertFalse(repo.commitSessions { it.toList() })

        Storage.useBackend(InMemoryStorageBackend())
        assertTrue(repo.commitSessions { it.toList() })
        assertEquals(listOf("s1"), SessionStore.load().map { it.id })
    }

    @Test
    fun publishAndUpdateSessions_replaceMemoryOnly() = runBlocking<Unit> {
        val repo = SessionRepository()
        val first = listOf(session("a"))
        repo.publishSessions(first)
        assertSame(first, repo.currentSessions)
        // publish / update 只换内存快照，不落库（调用方自行完成持久化）
        assertTrue(SessionStore.load().isEmpty())

        val second = listOf(session("b"), session("c"))
        repo.updateSessions(second)
        assertSame(second, repo.currentSessions)
        assertEquals(listOf("b", "c"), repo.sessions.value.map { it.id })
        assertTrue(SessionStore.load().isEmpty())

        repo.updateActiveId("b")
        assertEquals("b", repo.activeId.value)

        repo.reset()
        assertTrue(repo.currentSessions.isEmpty())
        assertTrue(repo.sessions.value.isEmpty())
        assertEquals("", repo.activeId.value)
    }

    @Test
    fun loadFromStore_readsPersistedSnapshotAndDegradesToEmptyOnFailure() = runBlocking<Unit> {
        val repo = SessionRepository()
        assertTrue(SessionStore.save(listOf(session("p1"), session("p2"))))
        assertEquals(listOf("p1", "p2"), repo.loadFromStore().map { it.id })
        // 读取持久化层不改内存态
        assertTrue(repo.currentSessions.isEmpty())

        Storage.useBackend(null)
        // 读取失败退化为空列表：调用方无法区分「确实为空」与「读不到」
        assertTrue(repo.loadFromStore().isEmpty())
        Storage.useBackend(InMemoryStorageBackend())
    }
}
