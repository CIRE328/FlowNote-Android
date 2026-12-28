package com.flownote.learning.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider

/**
 * androidTest 共用工具：真实 Room 内存库 + 实体构造工厂。
 *
 * 刻意不复用 app/src/test 下的 InMemoryStorageBackend：
 * 这里的断言全部针对 Room 生成的真实 SQL（ORDER BY、外键 ON DELETE CASCADE、
 * INSERT OR REPLACE、事务回滚），用来暴露内存实现与真实库之间的语义差异。
 */
object RoomTestSupport {

    /**
     * 每个测试用例一个独立的内存库。
     * [allowMainThreadQueries] 只是防御性放开（插桩测试默认跑在插桩线程，不在主线程）。
     */
    fun newDatabase(): FlowNoteDatabase {
        val context: Context = ApplicationProvider.getApplicationContext()
        return Room.inMemoryDatabaseBuilder(context, FlowNoteDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    fun session(
        id: String,
        sortOrder: Int = 0,
        title: String = "title-$id",
        course: String = "course",
        createdAt: Long = 1_000L,
        device: String = "device",
        scene: String = "in_class"
    ): SessionEntity = SessionEntity(
        id = id,
        title = title,
        course = course,
        createdAt = createdAt,
        device = device,
        scene = scene,
        sortOrder = sortOrder
    )

    fun note(
        sessionId: String,
        id: String,
        sortOrder: Int = 0,
        text: String = "text-$id",
        originalText: String = text,
        source: String = "manual",
        sourceRef: String = "",
        timestamp: Long = 2_000L,
        confidence: Double = 0.5,
        verify: String = "unchecked",
        mediaUri: String = "",
        mediaType: String = "none",
        editHistory: String = "",
        tags: String = "",
        doubtAdopted: Boolean = false,
        createdAt: Long = 3_000L,
        placeholder: Boolean = false
    ): NoteEntity = NoteEntity(
        sessionId = sessionId,
        id = id,
        sortOrder = sortOrder,
        text = text,
        originalText = originalText,
        source = source,
        sourceRef = sourceRef,
        timestamp = timestamp,
        confidence = confidence,
        verify = verify,
        mediaUri = mediaUri,
        mediaType = mediaType,
        editHistory = editHistory,
        tags = tags,
        doubtAdopted = doubtAdopted,
        createdAt = createdAt,
        placeholder = placeholder
    )

    fun confirmed(
        noteId: String,
        sessionId: String = "s1",
        sortOrder: Int = 0,
        textExcerpt: String = "excerpt-$noteId",
        confidence: Double = 0.9,
        corrected: Boolean = false,
        hadDoubt: Boolean = false,
        createdAt: Long = 4_000L,
        confirmedAt: Long = 5_000L
    ): ConfirmedEntity = ConfirmedEntity(
        noteId = noteId,
        sessionId = sessionId,
        course = "course",
        scene = "in_class",
        source = "manual",
        tags = "",
        confidence = confidence,
        corrected = corrected,
        hadDoubt = hadDoubt,
        createdAt = createdAt,
        confirmedAt = confirmedAt,
        textExcerpt = textExcerpt,
        sortOrder = sortOrder
    )

    fun material(
        id: String,
        sortOrder: Int = 0,
        title: String = "title-$id"
    ): MaterialEntity = MaterialEntity(
        id = id,
        title = title,
        content = "content",
        course = "course",
        scene = "in_class",
        lang = "zh",
        origin = "manual",
        category = "cat",
        summary = "summary",
        mediaUri = "",
        createdAt = 6_000L,
        mirrorNoteId = "",
        fileUri = "",
        fileName = "",
        sortOrder = sortOrder
    )

    /** rowId 默认 0：Room 生成 `nullif(?, 0)`，由 SQLite 自增分配。 */
    fun category(
        name: String,
        sortOrder: Int = 0,
        itemIds: String = "[]",
        reason: String = "reason",
        rowId: Long = 0L
    ): MaterialCategoryEntity = MaterialCategoryEntity(
        rowId = rowId,
        name = name,
        itemIds = itemIds,
        reason = reason,
        sortOrder = sortOrder
    )

    fun goal(
        id: String,
        sortOrder: Int = 0,
        title: String = "title-$id",
        done: Boolean = false
    ): GoalEntity = GoalEntity(
        id = id,
        title = title,
        course = "course",
        scene = "in_class",
        period = "weekly",
        minutesPerPeriod = 60,
        note = "",
        createdAt = 7_000L,
        done = done,
        sortOrder = sortOrder
    )

    fun plan(
        id: String,
        goalId: String = "g1",
        sortOrder: Int = 0,
        content: String = "content-$id"
    ): PlanEntity = PlanEntity(
        id = id,
        goalId = goalId,
        goalTitle = "goal",
        content = content,
        generatedAt = 8_000L,
        source = "ai",
        degraded = false,
        citation = "",
        usedDimensions = "[]",
        webUsed = false,
        dailyPlans = "[]",
        sortOrder = sortOrder
    )

    fun card(
        id: String,
        sortOrder: Int = 0,
        sourceNoteId: String = "n1",
        question: String = "question-$id"
    ): ReviewCardEntity = ReviewCardEntity(
        id = id,
        question = question,
        answer = "answer",
        sourceNoteId = sourceNoteId,
        sourceRef = "",
        kind = "recall",
        questionType = "short",
        errorReason = "",
        wrongCount = 0,
        resolved = false,
        contentHash = "hash-$id",
        createdAt = 9_000L,
        lastWrongAt = 0L,
        sortOrder = sortOrder
    )

    fun deletedCard(id: String, contentHash: String = "hash-$id"): DeletedCardEntity =
        DeletedCardEntity(id = id, contentHash = contentHash)

    /**
     * 为需要 (sessionId, noteId) 外键的从表（confirmed_notes / materials / review_cards）准备父行：
     * 先插入会话，再插入属于该会话的笔记。外键 NOT NULL 的列（confirmed_notes.sessionId 等）缺父行会直接报错。
     */
    suspend fun seedSessionWithNotes(db: FlowNoteDatabase, sessionId: String, vararg noteIds: String) {
        db.sessionDao().upsertSessions(listOf(session(sessionId)))
        if (noteIds.isNotEmpty()) {
            db.sessionDao().upsertNotes(noteIds.map { note(sessionId, it) })
        }
    }
}
