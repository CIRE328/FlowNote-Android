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
 * 其余四个 DAO（confirmed / material / goal / review card）真实 Room 契约测试。
 *
 * 重点：排序口径、REPLACE 覆盖语义、自增主键（material_categories.rowId）、
 * 外键级联（plans.goalId → goals(id) ON DELETE CASCADE：删除目标会级联删除其计划）。
 *
 * 注意：confirmed_notes / plans 的父键列非空且有外键约束，插入前必须先由
 * [RoomTestSupport.seedSessionWithNotes] 或 goal 行准备好父记录。
 */
@RunWith(AndroidJUnit4::class)
class StorageDaosContractTest {

    private lateinit var db: FlowNoteDatabase

    @Before
    fun setUp() {
        db = RoomTestSupport.newDatabase()
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ---------- ConfirmedDao ----------

    @Test
    fun confirmedAll_ordersBySortOrderThenNoteId() {
        runBlocking {
            RoomTestSupport.seedSessionWithNotes(db, "s1", "n-a", "n-b", "n-c")
            val dao = db.confirmedDao()
            dao.upsertAll(
                listOf(
                    RoomTestSupport.confirmed("n-b", sortOrder = 1),
                    RoomTestSupport.confirmed("n-a", sortOrder = 1),
                    RoomTestSupport.confirmed("n-c", sortOrder = 0)
                )
            )

            assertEquals(listOf("n-c", "n-a", "n-b"), dao.all().map { it.noteId })
            assertEquals(3, dao.count())
        }
    }

    @Test
    fun confirmedById_andReplaceOverwritesColumns() {
        runBlocking {
            RoomTestSupport.seedSessionWithNotes(db, "s1", "n1")
            val dao = db.confirmedDao()
            dao.upsertAll(
                listOf(
                    RoomTestSupport.confirmed("n1", textExcerpt = "old", confidence = 0.1)
                )
            )
            dao.upsertAll(
                listOf(
                    RoomTestSupport.confirmed(
                        "n1",
                        textExcerpt = "new",
                        confidence = 0.9,
                        corrected = true
                    )
                )
            )

            assertEquals("REPLACE 不得新增行", 1, dao.count())
            val row = dao.byId("n1")
            assertNotNull(row)
            assertEquals("new", row!!.textExcerpt)
            assertEquals(0.9, row.confidence, 0.0001)
            assertTrue(row.corrected)
            assertNull(dao.byId("missing"))
        }
    }

    @Test
    fun confirmedDeleteByIds_andClear() {
        runBlocking {
            RoomTestSupport.seedSessionWithNotes(db, "s1", "n1", "n2", "n3")
            val dao = db.confirmedDao()
            dao.upsertAll(
                listOf(
                    RoomTestSupport.confirmed("n1"),
                    RoomTestSupport.confirmed("n2"),
                    RoomTestSupport.confirmed("n3")
                )
            )

            dao.deleteByIds(listOf("n1", "n3"))
            assertEquals(listOf("n2"), dao.all().map { it.noteId })

            dao.clear()
            assertEquals(0, dao.count())
            assertTrue(dao.all().isEmpty())
        }
    }

    // ---------- MaterialDao ----------

    @Test
    fun materialItems_orderBySortOrderThenId() {
        runBlocking {
            val dao = db.materialDao()
            dao.upsertItems(
                listOf(
                    RoomTestSupport.material("m-b", sortOrder = 1),
                    RoomTestSupport.material("m-a", sortOrder = 1),
                    RoomTestSupport.material("m-c", sortOrder = 0)
                )
            )

            assertEquals(listOf("m-c", "m-a", "m-b"), dao.allItems().map { it.id })
            assertEquals(3, dao.itemCount())
        }
    }

    @Test
    fun materialItems_replaceDeleteAndClear() {
        runBlocking {
            val dao = db.materialDao()
            dao.upsertItems(
                listOf(
                    RoomTestSupport.material("m1", title = "old"),
                    RoomTestSupport.material("m2")
                )
            )
            dao.upsertItems(listOf(RoomTestSupport.material("m1", title = "new")))

            assertEquals(2, dao.itemCount())
            assertEquals("new", dao.allItems().first { it.id == "m1" }.title)

            dao.deleteItems(listOf("m1"))
            assertEquals(listOf("m2"), dao.allItems().map { it.id })

            dao.clearItems()
            assertEquals(0, dao.itemCount())
        }
    }

    @Test
    fun materialCategories_autoGenerateRowIdAndOrderBySortOrderThenRowId() {
        runBlocking {
            val dao = db.materialDao()
            dao.insertCategories(
                listOf(
                    RoomTestSupport.category("b", sortOrder = 1),
                    RoomTestSupport.category("a", sortOrder = 1),
                    RoomTestSupport.category("c", sortOrder = 0)
                )
            )

            val rows = dao.allCategories()
            // sortOrder 相同的行按自增 rowId 排序，即插入顺序（b 先于 a），而不是按名称。
            assertEquals(listOf("c", "b", "a"), rows.map { it.name })
            assertEquals(3, rows.map { it.rowId }.toSet().size)
            assertTrue("rowId 默认 0 时由 SQLite 自增分配", rows.all { it.rowId > 0L })
        }
    }

    @Test
    fun materialCategories_replaceByExplicitRowId() {
        runBlocking {
            val dao = db.materialDao()
            dao.insertCategories(listOf(RoomTestSupport.category("first")))
            val rowId = dao.allCategories().single().rowId

            dao.insertCategories(listOf(RoomTestSupport.category("renamed", rowId = rowId)))

            val rows = dao.allCategories()
            assertEquals(1, rows.size)
            assertEquals(rowId, rows[0].rowId)
            assertEquals("renamed", rows[0].name)

            dao.clearCategories()
            assertTrue(dao.allCategories().isEmpty())
        }
    }

    // ---------- GoalDao ----------

    @Test
    fun goalsAndPlans_orderBySortOrderThenId() {
        runBlocking {
            val dao = db.goalDao()
            dao.upsertGoals(
                listOf(
                    RoomTestSupport.goal("g-b", sortOrder = 1),
                    RoomTestSupport.goal("g-a", sortOrder = 1),
                    RoomTestSupport.goal("g-c", sortOrder = 0)
                )
            )
            dao.upsertPlans(
                listOf(
                    RoomTestSupport.plan("p-b", goalId = "g-b", sortOrder = 1),
                    RoomTestSupport.plan("p-a", goalId = "g-a", sortOrder = 1),
                    RoomTestSupport.plan("p-c", goalId = "g-c", sortOrder = 0)
                )
            )

            assertEquals(listOf("g-c", "g-a", "g-b"), dao.allGoals().map { it.id })
            assertEquals(listOf("p-c", "p-a", "p-b"), dao.allPlans().map { it.id })
        }
    }

    @Test
    fun goals_replaceOverwritesColumns() {
        runBlocking {
            val dao = db.goalDao()
            dao.upsertGoals(listOf(RoomTestSupport.goal("g1", title = "old", done = false)))
            dao.upsertGoals(listOf(RoomTestSupport.goal("g1", title = "new", done = true)))

            val rows = dao.allGoals()
            assertEquals(1, rows.size)
            assertEquals("new", rows[0].title)
            assertTrue(rows[0].done)
        }
    }

    @Test
    fun deleteGoals_cascadesToPlans() {
        runBlocking {
            val dao = db.goalDao()
            dao.upsertGoals(listOf(RoomTestSupport.goal("g1")))
            dao.upsertPlans(listOf(RoomTestSupport.plan("p1", goalId = "g1")))

            dao.deleteGoals(listOf("g1"))

            assertTrue(dao.allGoals().isEmpty())
            assertTrue(
                "plans.goalId 外键 ON DELETE CASCADE：删除目标会级联删除其计划",
                dao.allPlans().isEmpty()
            )

            dao.clearPlans()
            assertTrue(dao.allPlans().isEmpty())
        }
    }

    @Test
    fun deletePlans_removesOnlyGivenIds() {
        runBlocking {
            val dao = db.goalDao()
            dao.upsertGoals(listOf(RoomTestSupport.goal("g1")))
            dao.upsertPlans(
                listOf(
                    RoomTestSupport.plan("p1"),
                    RoomTestSupport.plan("p2"),
                    RoomTestSupport.plan("p3")
                )
            )

            dao.deletePlans(listOf("p1", "p3"))

            assertEquals(listOf("p2"), dao.allPlans().map { it.id })
        }
    }

    // ---------- ReviewCardDao ----------

    @Test
    fun reviewCards_orderBySortOrderThenId() {
        runBlocking {
            val dao = db.reviewCardDao()
            dao.upsertCards(
                listOf(
                    RoomTestSupport.card("c-b", sortOrder = 1),
                    RoomTestSupport.card("c-a", sortOrder = 1),
                    RoomTestSupport.card("c-c", sortOrder = 0)
                )
            )

            assertEquals(listOf("c-c", "c-a", "c-b"), dao.allCards().map { it.id })
        }
    }

    @Test
    fun reviewCards_replaceOverwritesColumns() {
        runBlocking {
            val dao = db.reviewCardDao()
            dao.upsertCards(listOf(RoomTestSupport.card("c1", question = "old")))
            dao.upsertCards(listOf(RoomTestSupport.card("c1", question = "new")))

            val rows = dao.allCards()
            assertEquals(1, rows.size)
            assertEquals("new", rows[0].question)
        }
    }

    @Test
    fun reviewCards_allowDuplicateSourceNoteId() {
        runBlocking {
            val dao = db.reviewCardDao()
            dao.upsertCards(
                listOf(
                    RoomTestSupport.card("c1", sourceNoteId = "n1"),
                    RoomTestSupport.card("c2", sourceNoteId = "n1")
                )
            )

            assertEquals("sourceNoteId 只是普通索引，不是唯一约束", 2, dao.allCards().size)
        }
    }

    @Test
    fun reviewCards_deleteAndClear() {
        runBlocking {
            val dao = db.reviewCardDao()
            dao.upsertCards(
                listOf(
                    RoomTestSupport.card("c1"),
                    RoomTestSupport.card("c2"),
                    RoomTestSupport.card("c3")
                )
            )

            dao.deleteCards(listOf("c1", "c3"))
            assertEquals(listOf("c2"), dao.allCards().map { it.id })

            dao.clearCards()
            assertTrue(dao.allCards().isEmpty())
        }
    }

    @Test
    fun deletedCards_roundTripAndClear() {
        runBlocking {
            val dao = db.reviewCardDao()
            dao.upsertDeleted(
                listOf(
                    RoomTestSupport.deletedCard("c1"),
                    RoomTestSupport.deletedCard("c2")
                )
            )

            // allDeleted 的 SQL 没有 ORDER BY，只断言集合内容，不断言顺序。
            val rows = dao.allDeleted()
            assertEquals(2, rows.size)
            assertEquals(setOf("c1", "c2"), rows.map { it.id }.toSet())

            dao.upsertDeleted(listOf(RoomTestSupport.deletedCard("c1", contentHash = "hash-updated")))
            assertEquals(2, dao.allDeleted().size)
            assertEquals(
                "hash-updated",
                dao.allDeleted().first { it.id == "c1" }.contentHash
            )

            dao.clearDeleted()
            assertTrue(dao.allDeleted().isEmpty())
        }
    }
}
