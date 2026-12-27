package com.flownote.learning.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * SessionDao（sessions + notes）真实 Room 契约测试。
 *
 * 覆盖：ORDER BY (sortOrder, 主键) 排序语义、外键 ON DELETE CASCADE、
 * @Upsert / INSERT OR REPLACE 冲突语义、外键约束拒绝孤儿行、复合主键下的按行删除。
 */
@RunWith(AndroidJUnit4::class)
class SessionDaoContractTest {

    private lateinit var db: FlowNoteDatabase
    private lateinit var dao: SessionDao

    @Before
    fun setUp() {
        db = RoomTestSupport.newDatabase()
        dao = db.sessionDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun keyOf(sessionId: String, noteId: String): String = sessionId + "/" + noteId

    @Test
    fun allSessions_ordersBySortOrderThenId() {
        runBlocking {
            dao.upsertSessions(
                listOf(
                    RoomTestSupport.session("s-b", sortOrder = 1),
                    RoomTestSupport.session("s-a", sortOrder = 1),
                    RoomTestSupport.session("s-c", sortOrder = 0)
                )
            )
            assertEquals(listOf("s-c", "s-a", "s-b"), dao.allSessions().map { it.id })
        }
    }

    @Test
    fun allNotes_ordersBySessionIdThenSortOrder() {
        runBlocking {
            dao.upsertSessions(
                listOf(RoomTestSupport.session("s1"), RoomTestSupport.session("s2"))
            )
            dao.upsertNotes(
                listOf(
                    RoomTestSupport.note("s2", "n1", sortOrder = 0),
                    RoomTestSupport.note("s1", "n2", sortOrder = 1),
                    RoomTestSupport.note("s1", "n1", sortOrder = 0),
                    RoomTestSupport.note("s2", "n2", sortOrder = 1)
                )
            )
            assertEquals(
                listOf("s1/n1", "s1/n2", "s2/n1", "s2/n2"),
                dao.allNotes().map { keyOf(it.sessionId, it.id) }
            )
        }
    }

    @Test
    fun noteById_returnsMatchingRowOrNull() {
        runBlocking {
            dao.upsertSessions(listOf(RoomTestSupport.session("s1")))
            dao.upsertNotes(listOf(RoomTestSupport.note("s1", "n1", text = "hello")))

            val found = dao.noteById("n1")
            assertNotNull("noteById 应能按 id 查到刚写入的行", found)
            assertEquals("s1", found!!.sessionId)
            assertEquals("hello", found.text)
            assertNull(dao.noteById("missing"))
        }
    }

    @Test
    fun sessionCount_countsSessionsOnly() {
        runBlocking {
            assertEquals(0, dao.sessionCount())
            dao.upsertSessions(
                listOf(RoomTestSupport.session("s1"), RoomTestSupport.session("s2"))
            )
            assertEquals(2, dao.sessionCount())

            dao.upsertNotes(
                listOf(
                    RoomTestSupport.note("s1", "n1"),
                    RoomTestSupport.note("s1", "n2")
                )
            )
            assertEquals("sessionCount 只统计 sessions 表", 2, dao.sessionCount())
        }
    }

    @Test
    fun deleteSessions_cascadesToItsNotesOnly() {
        runBlocking {
            dao.upsertSessions(
                listOf(RoomTestSupport.session("s1"), RoomTestSupport.session("s2"))
            )
            dao.upsertNotes(
                listOf(
                    RoomTestSupport.note("s1", "n1"),
                    RoomTestSupport.note("s1", "n2"),
                    RoomTestSupport.note("s2", "n3")
                )
            )

            dao.deleteSessions(listOf("s1"))

            assertEquals(listOf("s2"), dao.allSessions().map { it.id })
            assertEquals(
                "删除会话必须级联删除它的笔记，且不影响其他会话",
                listOf("s2/n3"),
                dao.allNotes().map { keyOf(it.sessionId, it.id) }
            )
        }
    }

    @Test
    fun deleteSessions_acceptsMultipleIds() {
        runBlocking {
            dao.upsertSessions(
                listOf(
                    RoomTestSupport.session("s1"),
                    RoomTestSupport.session("s2"),
                    RoomTestSupport.session("s3")
                )
            )
            dao.upsertNotes(
                listOf(
                    RoomTestSupport.note("s1", "n1"),
                    RoomTestSupport.note("s2", "n2"),
                    RoomTestSupport.note("s3", "n3")
                )
            )

            dao.deleteSessions(listOf("s1", "s3"))

            assertEquals(listOf("s2"), dao.allSessions().map { it.id })
            assertEquals(listOf("s2/n2"), dao.allNotes().map { keyOf(it.sessionId, it.id) })
        }
    }

    @Test
    fun clearSessions_cascadesToAllNotes() {
        runBlocking {
            dao.upsertSessions(
                listOf(RoomTestSupport.session("s1"), RoomTestSupport.session("s2"))
            )
            dao.upsertNotes(
                listOf(
                    RoomTestSupport.note("s1", "n1"),
                    RoomTestSupport.note("s2", "n2")
                )
            )

            dao.clearSessions()

            assertEquals(0, dao.sessionCount())
            assertTrue("清空 sessions 会级联清空 notes", dao.allNotes().isEmpty())
        }
    }

    @Test
    fun clearNotes_keepsSessions() {
        runBlocking {
            dao.upsertSessions(listOf(RoomTestSupport.session("s1")))
            dao.upsertNotes(listOf(RoomTestSupport.note("s1", "n1")))

            dao.clearNotes()

            assertTrue(dao.allNotes().isEmpty())
            assertEquals(1, dao.sessionCount())
        }
    }

    @Test
    fun upsertSessions_replaceOverwritesAllColumns() {
        runBlocking {
            dao.upsertSessions(
                listOf(RoomTestSupport.session("s1", sortOrder = 0, title = "old", course = "old"))
            )
            dao.upsertSessions(
                listOf(RoomTestSupport.session("s1", sortOrder = 7, title = "new", course = "math"))
            )

            val rows = dao.allSessions()
            assertEquals(1, rows.size)
            assertEquals("new", rows[0].title)
            assertEquals("math", rows[0].course)
            assertEquals(7, rows[0].sortOrder)
        }
    }

    /**
     * 回归防线：upsertSessions 必须用 @Upsert（冲突时 UPDATE）。
     * 早先的 INSERT OR REPLACE 会先删除同主键旧行，父行删除触发 notes 的 ON DELETE CASCADE，
     * 使「只改会话标题 / 顺序」连带删掉该会话下未变化的笔记（真实数据丢失）。
     * app/src/test 下的 InMemoryStorageBackend 用 Map 覆盖写入，不具备该行为，
     * 因此只有对着真实 Room 的仪器测试能守住这条约束。
     */
    @Test
    fun upsertSessions_updatesRowWithoutCascadingChildNotes() {
        runBlocking {
            dao.upsertSessions(listOf(RoomTestSupport.session("s1", sortOrder = 0)))
            dao.upsertNotes(
                listOf(
                    RoomTestSupport.note("s1", "n1"),
                    RoomTestSupport.note("s1", "n2")
                )
            )
            assertEquals(2, dao.allNotes().size)

            dao.upsertSessions(listOf(RoomTestSupport.session("s1", sortOrder = 1, title = "renamed")))

            assertEquals(1, dao.sessionCount())
            assertEquals("renamed", dao.allSessions()[0].title)
            assertEquals(
                "更新会话行不得级联删除子表笔记（@Upsert 冲突时走 UPDATE，不触发 ON DELETE CASCADE）",
                2,
                dao.allNotes().size
            )
        }
    }

    @Test
    fun upsertNotes_replaceOverwritesRowWithoutDuplicating() {
        runBlocking {
            dao.upsertSessions(listOf(RoomTestSupport.session("s1")))
            dao.upsertNotes(listOf(RoomTestSupport.note("s1", "n1", sortOrder = 0, text = "old")))
            dao.upsertNotes(listOf(RoomTestSupport.note("s1", "n1", sortOrder = 3, text = "new")))

            val rows = dao.allNotes()
            assertEquals(1, rows.size)
            assertEquals("new", rows[0].text)
            assertEquals(3, rows[0].sortOrder)
        }
    }

    @Test
    fun upsertNotes_allowsSameNoteIdInDifferentSessions() {
        runBlocking {
            dao.upsertSessions(
                listOf(RoomTestSupport.session("s1"), RoomTestSupport.session("s2"))
            )
            dao.upsertNotes(
                listOf(
                    RoomTestSupport.note("s1", "shared"),
                    RoomTestSupport.note("s2", "shared")
                )
            )

            assertEquals(2, dao.allNotes().size)
            assertEquals(
                listOf("s1/shared", "s2/shared"),
                dao.allNotes().map { keyOf(it.sessionId, it.id) }
            )
        }
    }

    @Test
    fun upsertNotes_withUnknownSessionId_isRejectedByForeignKey() {
        runBlocking {
            dao.upsertSessions(listOf(RoomTestSupport.session("s1")))

            var failure: Exception? = null
            try {
                dao.upsertNotes(listOf(RoomTestSupport.note("ghost", "n1")))
            } catch (e: Exception) {
                failure = e
            }

            assertNotNull("外键约束未生效：sessionId 不存在时插入必须失败", failure)
            assertTrue(dao.allNotes().isEmpty())
        }
    }

    @Test
    fun deleteNote_onlyRemovesTheGivenSessionAndNote() {
        runBlocking {
            dao.upsertSessions(
                listOf(RoomTestSupport.session("s1"), RoomTestSupport.session("s2"))
            )
            dao.upsertNotes(
                listOf(
                    RoomTestSupport.note("s1", "n1"),
                    RoomTestSupport.note("s1", "n2"),
                    RoomTestSupport.note("s2", "n1")
                )
            )

            dao.deleteNote("s1", "n1")

            assertEquals(
                "复合主键 (sessionId, id)：只删除指定会话下的指定笔记",
                listOf("s1/n2", "s2/n1"),
                dao.allNotes().map { keyOf(it.sessionId, it.id) }
            )
        }
    }
}
