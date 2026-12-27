package com.flownote.learning.data

import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真实 Room 事务契约测试（RoomDatabase.withTransaction）。
 *
 * 覆盖：成功提交、块内抛异常整体回滚、外键失败连带回滚、返回值透传。
 * 注意这里直接用 db.withTransaction，不经过 internal 的 RoomStorageBackend。
 */
@RunWith(AndroidJUnit4::class)
class RoomTransactionContractTest {

    private lateinit var db: FlowNoteDatabase

    @Before
    fun setUp() {
        db = RoomTestSupport.newDatabase()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun withTransaction_commitsAllWritesOnSuccess() {
        runBlocking {
            val dao = db.sessionDao()
            db.withTransaction {
                dao.upsertSessions(listOf(RoomTestSupport.session("s1")))
                dao.upsertNotes(
                    listOf(
                        RoomTestSupport.note("s1", "n1"),
                        RoomTestSupport.note("s1", "n2")
                    )
                )
            }

            assertEquals(1, dao.sessionCount())
            assertEquals(2, dao.allNotes().size)
        }
    }

    @Test
    fun withTransaction_returnsBlockResult() {
        runBlocking {
            val count = db.withTransaction {
                val dao = db.sessionDao()
                dao.upsertSessions(listOf(RoomTestSupport.session("s1")))
                dao.sessionCount()
            }

            assertEquals(1, count)
        }
    }

    @Test
    fun withTransaction_rollsBackEverythingWhenBlockThrows() {
        runBlocking {
            val dao = db.sessionDao()
            dao.upsertSessions(listOf(RoomTestSupport.session("keep")))

            val boom = IllegalStateException("boom")
            var caught: Exception? = null
            try {
                db.withTransaction {
                    dao.upsertSessions(
                        listOf(
                            RoomTestSupport.session("s1"),
                            RoomTestSupport.session("s2")
                        )
                    )
                    dao.upsertNotes(listOf(RoomTestSupport.note("s1", "n1")))
                    throw boom
                }
            } catch (e: Exception) {
                caught = e
            }

            assertSame("withTransaction 必须原样抛出块内异常", boom, caught)
            assertEquals(listOf("keep"), dao.allSessions().map { it.id })
            assertTrue("事务内写入必须全部回滚", dao.allNotes().isEmpty())
        }
    }

    @Test
    fun withTransaction_rollsBackWhenForeignKeyFails() {
        runBlocking {
            val dao = db.sessionDao()

            var caught: Exception? = null
            try {
                db.withTransaction {
                    dao.upsertSessions(listOf(RoomTestSupport.session("s1")))
                    dao.upsertNotes(listOf(RoomTestSupport.note("ghost", "n1")))
                }
            } catch (e: Exception) {
                caught = e
            }

            assertNotNull("外键失败应当让整个事务失败", caught)
            assertEquals("同一事务内先写入的会话也必须回滚", 0, dao.sessionCount())
            assertTrue(dao.allNotes().isEmpty())
        }
    }

    @Test
    fun withTransaction_rollsBackReplaceCascadeInsideTransaction() {
        runBlocking {
            val dao = db.sessionDao()
            dao.upsertSessions(listOf(RoomTestSupport.session("s1")))
            dao.upsertNotes(listOf(RoomTestSupport.note("s1", "n1")))

            var caught: Exception? = null
            try {
                db.withTransaction {
                    // 触发 REPLACE 级联删除
                    dao.upsertSessions(listOf(RoomTestSupport.session("s1", sortOrder = 5)))
                    throw IllegalStateException("boom")
                }
            } catch (e: Exception) {
                caught = e
            }

            assertNotNull(caught)
            assertEquals(1, dao.sessionCount())
            assertEquals(0, dao.allSessions()[0].sortOrder)
            assertEquals(
                "回滚后被级联删除的笔记必须恢复",
                listOf("s1/n1"),
                dao.allNotes().map { it.sessionId + "/" + it.id }
            )
        }
    }
}
