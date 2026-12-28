package com.flownote.learning.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 2 → 3 迁移契约测试。
 *
 * v3 相对 v2：新增 meta 表；confirmed_notes 重建并加 (sessionId, noteId) → notes 复合外键；
 * plans 重建并加 goalId → goals 外键。迁移里用 DROP TABLE + ALTER RENAME 重建表，
 * 并用 EXISTS 过滤历史孤儿行，是本批最容易出错的一段，必须有测试兜底：
 * 1. 合法行保留，孤儿 confirmed / plan 被过滤（否则外键校验会让迁移整体失败）；
 * 2. meta 表可读写；
 * 3. 迁移后的结构与 3.json 一致（runMigrationsAndValidate 内部会做 Room schema 校验）；
 * 4. 外键真生效：删除 note / goal 时级联删除。
 *
 * 同一份 SQL 与孤儿/级联语义还会由仓库内的 tools/verify_migration.py 在 CI 的 sqlite 上直接执行
 * （从源码提取 SQL、不依赖设备）；本测试负责在真实 Room 连接上验证迁移装配与 schema 校验。
 */
@RunWith(AndroidJUnit4::class)
class Migration2To3Test {

    private val dbName = "migration-2-3-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        FlowNoteDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @After
    fun tearDown() {
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(dbName)
    }

    @Test
    fun migrate2To3_keepsValidRows_filtersOrphans_andAddsMeta() {
        helper.createDatabase(dbName, 2).apply {
            execSQL(
                "INSERT INTO sessions (id, title, course, createdAt, device, scene, sortOrder) " +
                    "VALUES ('s1', 't', 'c', 1, 'd', 'sc', 0)"
            )
            execSQL(
                "INSERT INTO notes (sessionId, id, sortOrder, text, originalText, source, sourceRef, " +
                    "timestamp, confidence, verify, mediaUri, mediaType, editHistory, tags, doubtAdopted, " +
                    "createdAt, placeholder) " +
                    "VALUES ('s1', 'n1', 0, 'a', 'a', 's', '', 1, 1.0, 'confirmed', '', '', '', '', 0, 1, 0)"
            )
            // 合法确认记录 + 孤儿确认记录（对应笔记已不存在）
            execSQL(
                "INSERT INTO confirmed_notes (noteId, sessionId, course, scene, source, tags, confidence, " +
                    "corrected, hadDoubt, createdAt, confirmedAt, textExcerpt, sortOrder) " +
                    "VALUES ('n1', 's1', 'c', 'sc', 's', '', 1.0, 0, 0, 1, 2, 'a', 0)"
            )
            execSQL(
                "INSERT INTO confirmed_notes (noteId, sessionId, course, scene, source, tags, confidence, " +
                    "corrected, hadDoubt, createdAt, confirmedAt, textExcerpt, sortOrder) " +
                    "VALUES ('orphan', 's-missing', 'c', 'sc', 's', '', 1.0, 0, 0, 1, 2, 'b', 1)"
            )
            execSQL(
                "INSERT INTO goals (id, title, course, scene, period, minutesPerPeriod, note, createdAt, " +
                    "done, sortOrder) VALUES ('g1', 'g', 'c', 'sc', 'week', 30, '', 1, 0, 0)"
            )
            // 合法计划 + 孤儿计划（对应目标已不存在）
            execSQL(
                "INSERT INTO plans (id, goalId, goalTitle, content, generatedAt, source, degraded, citation, " +
                    "usedDimensions, webUsed, dailyPlans, sortOrder) " +
                    "VALUES ('p1', 'g1', 'g', 'x', 5, 'llm', 0, '', '[]', 0, '[]', 0)"
            )
            execSQL(
                "INSERT INTO plans (id, goalId, goalTitle, content, generatedAt, source, degraded, citation, " +
                    "usedDimensions, webUsed, dailyPlans, sortOrder) " +
                    "VALUES ('p-orphan', 'g-missing', 'g', 'x', 5, 'llm', 0, '', '[]', 0, '[]', 1)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(dbName, 3, true, FlowNoteDatabase.MIGRATION_2_3)

        fun count(sql: String): Int = db.query(sql).use { c ->
            c.moveToFirst()
            c.getInt(0)
        }

        assertEquals("合法确认记录应保留", 1, count("SELECT COUNT(*) FROM confirmed_notes"))
        assertEquals(
            "笔记已不存在的确认记录应被过滤",
            0,
            count("SELECT COUNT(*) FROM confirmed_notes WHERE noteId = 'orphan'")
        )
        assertEquals("合法计划应保留", 1, count("SELECT COUNT(*) FROM plans"))
        assertEquals("目标已不存在的计划应被过滤", 0, count("SELECT COUNT(*) FROM plans WHERE id = 'p-orphan'"))

        db.execSQL("INSERT INTO meta (`key`, `value`) VALUES ('relay_imported_package_ids', 'pkg-1')")
        assertEquals(
            "meta 表应可写入并读回",
            1,
            count("SELECT COUNT(*) FROM meta WHERE `key` = 'relay_imported_package_ids'")
        )

        // 外键必须真的生效：MigrationTestHelper 的连接未必默认开启外键，先显式打开并确认
        db.execSQL("PRAGMA foreign_keys = ON")
        val foreignKeysOn = db.query("PRAGMA foreign_keys").use { c ->
            c.moveToFirst()
            c.getInt(0) == 1
        }
        assertTrue("外键约束未能开启，无法验证级联删除", foreignKeysOn)

        db.execSQL("DELETE FROM notes WHERE sessionId = 's1' AND id = 'n1'")
        assertEquals("删除笔记应级联删除确认记录", 0, count("SELECT COUNT(*) FROM confirmed_notes"))
        db.execSQL("DELETE FROM goals WHERE id = 'g1'")
        assertEquals("删除目标应级联删除计划", 0, count("SELECT COUNT(*) FROM plans"))

        db.close()
    }
}