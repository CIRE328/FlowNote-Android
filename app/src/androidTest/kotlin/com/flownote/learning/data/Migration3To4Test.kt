package com.flownote.learning.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 3 → 4 迁移契约测试。
 *
 * v4 给 materials / review_cards 增加可空 sessionId，并挂 (sessionId, id)/(sessionId, sourceNoteId)
 * → notes(sessionId, id) 的级联外键。迁移必须：
 * 1. 镜像资料/卡片的 sessionId 从 notes 回填；
 * 2. 父行已不存在的孤儿行被过滤（否则外键校验会让迁移失败），
 *    手工资料与 sourceNoteId 为空的卡片保留且 sessionId 为 NULL；
 * 3. 结构与 4.json 一致（runMigrationsAndValidate 校验）；
 * 4. 删除 note 时镜像资料与卡片级联删除，手工数据保留。
 */
@RunWith(AndroidJUnit4::class)
class Migration3To4Test {

    private val dbName = "migration-3-4-test.db"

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
    fun migrate3To4_backfillsSessionIdFiltersOrphansAndCascades() {
        helper.createDatabase(dbName, 3).apply {
            execSQL(
                "INSERT INTO sessions (id, title, course, createdAt, device, scene, sortOrder) " +
                    "VALUES ('s1', 't', 'c', 1, 'd', 'sc', 0)"
            )
            execSQL(
                "INSERT INTO sessions (id, title, course, createdAt, device, scene, sortOrder) " +
                    "VALUES ('s2', 't2', 'c', 1, 'd', 'sc', 1)"
            )
            execSQL(
                "INSERT INTO notes (sessionId, id, sortOrder, text, originalText, source, sourceRef, " +
                    "timestamp, confidence, verify, mediaUri, mediaType, editHistory, tags, doubtAdopted, " +
                    "createdAt, placeholder) " +
                    "VALUES ('s1', 'n1', 0, 'a', 'a', 's', '', 1, 1.0, 'confirmed', '', '', '', '', 0, 1, 0)"
            )
            // 跨会话重复 id：回填不能任取一行，应放弃外键（sessionId = NULL）而不是写错导致迁移失败
            execSQL(
                "INSERT INTO notes (sessionId, id, sortOrder, text, originalText, source, sourceRef, " +
                    "timestamp, confidence, verify, mediaUri, mediaType, editHistory, tags, doubtAdopted, " +
                    "createdAt, placeholder) " +
                    "VALUES ('s1', 'dup', 1, 'd1', 'd1', 's', '', 1, 1.0, 'confirmed', '', '', '', '', 0, 1, 0)"
            )
            execSQL(
                "INSERT INTO notes (sessionId, id, sortOrder, text, originalText, source, sourceRef, " +
                    "timestamp, confidence, verify, mediaUri, mediaType, editHistory, tags, doubtAdopted, " +
                    "createdAt, placeholder) " +
                    "VALUES ('s2', 'dup', 0, 'd2', 'd2', 's', '', 1, 1.0, 'confirmed', '', '', '', '', 0, 1, 0)"
            )
            val materialCols = "(id, title, content, course, scene, lang, origin, category, summary, " +
                "mediaUri, createdAt, mirrorNoteId, fileUri, fileName, sortOrder)"
            // 合法镜像（note 存在）
            execSQL(
                "INSERT INTO materials $materialCols VALUES ('n1', '镜像', '正文', 'c', 'in', 'zh', 'ocr', " +
                    "'', '', '', 1, 'n1', '', '', 0)"
            )
            // 孤儿镜像（note 不存在）
            execSQL(
                "INSERT INTO materials $materialCols VALUES ('orphan-mat', '孤儿', '正文', 'c', 'in', 'zh', " +
                    "'ocr', '', '', '', 1, 'missing-note', '', '', 1)"
            )
            // 手工资料（无 note）
            execSQL(
                "INSERT INTO materials $materialCols VALUES ('mat-1', '手工', '正文', 'c', 'in', 'zh', 'paste', " +
                    "'', '', '', 1, '', '', '', 2)"
            )
            // 重复 note id 的镜像资料：无法确定归属会话，回填后 sessionId 应为 NULL
            execSQL(
                "INSERT INTO materials $materialCols VALUES ('dup', '重复', '正文', 'c', 'in', 'zh', 'ocr', " +
                    "'', '', '', 1, 'dup', '', '', 3)"
            )
            val cardCols = "(id, question, answer, sourceNoteId, sourceRef, kind, questionType, errorReason, " +
                "wrongCount, resolved, contentHash, createdAt, lastWrongAt, sortOrder)"
            execSQL(
                "INSERT INTO review_cards $cardCols VALUES ('card-n1', 'q', 'a', 'n1', '', 'review', '', '', " +
                    "0, 0, '', 1, 2, 0)"
            )
            execSQL(
                "INSERT INTO review_cards $cardCols VALUES ('card-orphan', 'q', 'a', 'missing-note', '', " +
                    "'review', '', '', 0, 0, '', 1, 2, 1)"
            )
            execSQL(
                "INSERT INTO review_cards $cardCols VALUES ('card-empty', 'q', 'a', '', '', 'review', '', '', " +
                    "0, 0, '', 1, 2, 2)"
            )
            execSQL(
                "INSERT INTO review_cards $cardCols VALUES ('card-dup', 'q', 'a', 'dup', '', 'review', '', '', " +
                    "0, 0, '', 1, 2, 3)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(dbName, 4, true, FlowNoteDatabase.MIGRATION_3_4)

        fun count(sql: String): Int = db.query(sql).use { c ->
            c.moveToFirst()
            c.getInt(0)
        }

        fun text(sql: String): String? = db.query(sql).use { c ->
            if (!c.moveToFirst() || c.isNull(0)) null else c.getString(0)
        }

        assertEquals("合法镜像 + 手工 + 重复 id 行应保留", 3, count("SELECT COUNT(*) FROM materials"))
        assertEquals("重复 note id 的镜像资料不应被删", 1, count("SELECT COUNT(*) FROM materials WHERE id = 'dup'"))
        assertNull("重复 note id 不能猜 sessionId", text("SELECT sessionId FROM materials WHERE id = 'dup'"))
        assertEquals("孤儿镜像应过滤", 0, count("SELECT COUNT(*) FROM materials WHERE id = 'orphan-mat'"))
        assertEquals("镜像 sessionId 应回填", "s1", text("SELECT sessionId FROM materials WHERE id = 'n1'"))
        assertNull("手工资料 sessionId 应为 NULL", text("SELECT sessionId FROM materials WHERE id = 'mat-1'"))

        assertEquals("合法卡片 + 空来源 + 重复 id 行应保留", 3, count("SELECT COUNT(*) FROM review_cards"))
        assertEquals("重复 note id 的卡片不应被删", 1, count("SELECT COUNT(*) FROM review_cards WHERE id = 'card-dup'"))
        assertNull("重复 note id 的卡片不能猜 sessionId", text("SELECT sessionId FROM review_cards WHERE id = 'card-dup'"))
        assertEquals("孤儿卡片应过滤", 0, count("SELECT COUNT(*) FROM review_cards WHERE id = 'card-orphan'"))
        assertEquals("卡片 sessionId 应回填", "s1", text("SELECT sessionId FROM review_cards WHERE id = 'card-n1'"))
        assertNull("空来源卡片 sessionId 应为 NULL", text("SELECT sessionId FROM review_cards WHERE id = 'card-empty'"))
        assertEquals(
            "孤儿资料计数应持久化到 meta（发布包无 logcat 时唯一可查证据）",
            "1",
            text("SELECT value FROM meta WHERE key = 'migration_3_4_orphan_materials'")
        )
        assertEquals(
            "孤儿卡片计数应持久化到 meta",
            "1",
            text("SELECT value FROM meta WHERE key = 'migration_3_4_orphan_cards'")
        )

        db.execSQL("PRAGMA foreign_keys = ON")
        val foreignKeysOn = db.query("PRAGMA foreign_keys").use { c ->
            c.moveToFirst()
            c.getInt(0) == 1
        }
        assertTrue("外键约束未能开启，无法验证级联", foreignKeysOn)

        db.execSQL("DELETE FROM notes WHERE sessionId = 's1' AND id = 'n1'")
        assertEquals("镜像资料应随 note 级联删除", 0, count("SELECT COUNT(*) FROM materials WHERE id = 'n1'"))
        assertEquals("卡片应随 note 级联删除", 0, count("SELECT COUNT(*) FROM review_cards WHERE id = 'card-n1'"))
        assertEquals("手工资料应保留", 1, count("SELECT COUNT(*) FROM materials WHERE id = 'mat-1'"))
        assertEquals("重复 id 镜像资料应保留（无外键）", 1, count("SELECT COUNT(*) FROM materials WHERE id = 'dup'"))
        assertEquals("空来源卡片应保留", 1, count("SELECT COUNT(*) FROM review_cards WHERE id = 'card-empty'"))
        assertEquals("重复 id 卡片应保留（无外键）", 1, count("SELECT COUNT(*) FROM review_cards WHERE id = 'card-dup'"))

        db.close()
    }
}