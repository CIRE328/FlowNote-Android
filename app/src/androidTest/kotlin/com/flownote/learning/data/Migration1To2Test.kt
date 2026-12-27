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
 * 1 → 2 迁移契约测试。
 *
 * v2 相对 v1 的唯一结构变化是 notes 上新增 (sessionId, sortOrder) 复合索引
 * （见 MIGRATION_1_2 与 Entities.kt 的 indices）。迁移必须：
 * 1. 保留既有会话与笔记数据（不得丢行）；
 * 2. 迁移后 notes 上存在 index_notes_sessionId_sortOrder；
 * 3. 迁移后的库结构通过 Room 的 schema 校验（runMigrationsAndValidate 内部会校验）。
 *
 * v1 的 schema 由 HEAD（version = 1）导出为 app/schemas/.../1.json，并通过 androidTest assets 提供。
 */
@RunWith(AndroidJUnit4::class)
class Migration1To2Test {

    private val dbName = "migration-1-2-test.db"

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
    fun migrate1To2_keepsRowsAndAddsCompositeIndex() {
        helper.createDatabase(dbName, 1).apply {
            execSQL(
                "INSERT INTO sessions (id, title, course, createdAt, device, scene, sortOrder) " +
                    "VALUES ('s1', 't', 'c', 1, 'd', 'sc', 0)"
            )
            execSQL(
                "INSERT INTO notes (sessionId, id, sortOrder, text, originalText, source, sourceRef, " +
                    "timestamp, confidence, verify, mediaUri, mediaType, editHistory, tags, doubtAdopted, " +
                    "createdAt, placeholder) " +
                    "VALUES ('s1', 'n1', 0, 'a', 'a', 's', '', 1, 1.0, 'v', '', '', '', '', 0, 1, 0)"
            )
            execSQL(
                "INSERT INTO notes (sessionId, id, sortOrder, text, originalText, source, sourceRef, " +
                    "timestamp, confidence, verify, mediaUri, mediaType, editHistory, tags, doubtAdopted, " +
                    "createdAt, placeholder) " +
                    "VALUES ('s1', 'n2', 5, 'b', 'b', 's', '', 2, 0.5, 'v', '', '', '', '', 0, 2, 0)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(dbName, 2, true, FlowNoteDatabase.MIGRATION_1_2)

        db.query("SELECT COUNT(*) FROM sessions").use { c ->
            c.moveToFirst()
            assertEquals(1, c.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM notes").use { c ->
            c.moveToFirst()
            assertEquals(2, c.getInt(0))
        }

        var found = false
        db.query("PRAGMA index_list(`notes`)").use { c ->
            val nameIdx = c.getColumnIndexOrThrow("name")
            while (c.moveToNext()) {
                if (c.getString(nameIdx) == "index_notes_sessionId_sortOrder") found = true
            }
        }
        assertTrue("迁移后 notes 上应存在 (sessionId, sortOrder) 复合索引", found)

        db.close()
    }
}
