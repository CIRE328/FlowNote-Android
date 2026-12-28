package com.flownote.learning

import com.flownote.learning.data.ConfirmedDao
import com.flownote.learning.data.ConfirmedEntity
import com.flownote.learning.data.DeletedCardEntity
import com.flownote.learning.data.GoalDao
import com.flownote.learning.data.GoalEntity
import com.flownote.learning.data.MaterialCategoryEntity
import com.flownote.learning.data.MaterialDao
import com.flownote.learning.data.MaterialEntity
import com.flownote.learning.data.MetaDao
import com.flownote.learning.data.MetaEntity
import com.flownote.learning.data.NoteEntity
import com.flownote.learning.data.PlanEntity
import com.flownote.learning.data.ReviewCardDao
import com.flownote.learning.data.ReviewCardEntity
import com.flownote.learning.data.SessionDao
import com.flownote.learning.data.SessionEntity
import com.flownote.learning.data.StorageBackend

/**
 * 单元测试用内存存储后端：语义对齐 Room DAO 的行为——
 * 读取按 (sortOrder, 主键) 排序、删除会话级联删除笔记、事务失败整体回滚。
 */
class InMemoryStorageBackend : StorageBackend {

    private var sessionRows = LinkedHashMap<String, SessionEntity>()
    private var noteRows = LinkedHashMap<String, NoteEntity>()
    private var confirmedRows = LinkedHashMap<String, ConfirmedEntity>()
    private var materialRows = LinkedHashMap<String, MaterialEntity>()
    private var categoryRows = LinkedHashMap<Long, MaterialCategoryEntity>()
    private var categorySeq = 0L
    private var goalRows = LinkedHashMap<String, GoalEntity>()
    private var planRows = LinkedHashMap<String, PlanEntity>()
    private var cardRows = LinkedHashMap<String, ReviewCardEntity>()
    private var deletedRows = LinkedHashMap<String, DeletedCardEntity>()
    private var metaRows = LinkedHashMap<String, MetaEntity>()

    override val sessionDao: SessionDao = object : SessionDao {
        override suspend fun allSessions(): List<SessionEntity> =
            sessionRows.values.sortedWith(compareBy({ it.sortOrder }, { it.id }))

        override suspend fun allNotes(): List<NoteEntity> =
            noteRows.values.sortedWith(compareBy({ it.sessionId }, { it.sortOrder }))

        override suspend fun noteById(noteId: String): NoteEntity? =
            noteRows.values.firstOrNull { it.id == noteId }

        override suspend fun sessionCount(): Int = sessionRows.size

        override suspend fun upsertSessions(list: List<SessionEntity>) {
            for (row in list) sessionRows[row.id] = row
        }

        override suspend fun upsertNotes(list: List<NoteEntity>) {
            for (row in list) noteRows[row.sessionId + "\u0000" + row.id] = row
        }

        override suspend fun deleteSessions(ids: List<String>) {
            val targets = ids.toSet()
            sessionRows.keys.removeAll(targets)
            noteRows.entries.removeAll { it.value.sessionId in targets }
        }

        override suspend fun deleteNote(sessionId: String, noteId: String) {
            noteRows.remove(sessionId + "\u0000" + noteId)
        }

        override suspend fun clearSessions() {
            sessionRows.clear()
        }

        override suspend fun clearNotes() {
            noteRows.clear()
        }
    }

    override val confirmedDao: ConfirmedDao = object : ConfirmedDao {
        override suspend fun all(): List<ConfirmedEntity> =
            confirmedRows.values.sortedWith(compareBy({ it.sortOrder }, { it.noteId }))

        override suspend fun byId(noteId: String): ConfirmedEntity? = confirmedRows[noteId]

        override suspend fun count(): Int = confirmedRows.size

        override suspend fun upsertAll(list: List<ConfirmedEntity>) {
            for (row in list) confirmedRows[row.noteId] = row
        }

        override suspend fun deleteByIds(ids: List<String>) {
            for (id in ids) confirmedRows.remove(id)
        }

        override suspend fun clear() {
            confirmedRows.clear()
        }
    }

    override val materialDao: MaterialDao = object : MaterialDao {
        override suspend fun allItems(): List<MaterialEntity> =
            materialRows.values.sortedWith(compareBy({ it.sortOrder }, { it.id }))

        override suspend fun allCategories(): List<MaterialCategoryEntity> =
            categoryRows.values.sortedWith(compareBy({ it.sortOrder }, { it.rowId }))

        override suspend fun itemCount(): Int = materialRows.size

        override suspend fun upsertItems(list: List<MaterialEntity>) {
            for (row in list) materialRows[row.id] = row
        }

        override suspend fun insertCategories(list: List<MaterialCategoryEntity>) {
            for (row in list) {
                val id = if (row.rowId == 0L) ++categorySeq else row.rowId
                categoryRows[id] = row.copy(rowId = id)
            }
        }

        override suspend fun deleteItems(ids: List<String>) {
            for (id in ids) materialRows.remove(id)
        }

        override suspend fun clearItems() {
            materialRows.clear()
        }

        override suspend fun clearCategories() {
            categoryRows.clear()
        }
    }

    override val goalDao: GoalDao = object : GoalDao {
        override suspend fun allGoals(): List<GoalEntity> =
            goalRows.values.sortedWith(compareBy({ it.sortOrder }, { it.id }))

        override suspend fun allPlans(): List<PlanEntity> =
            planRows.values.sortedWith(compareBy({ it.sortOrder }, { it.id }))

        override suspend fun upsertGoals(list: List<GoalEntity>) {
            for (row in list) goalRows[row.id] = row
        }

        override suspend fun upsertPlans(list: List<PlanEntity>) {
            for (row in list) planRows[row.id] = row
        }

        override suspend fun deleteGoals(ids: List<String>) {
            for (id in ids) goalRows.remove(id)
        }

        override suspend fun deletePlans(ids: List<String>) {
            for (id in ids) planRows.remove(id)
        }

        override suspend fun clearPlans() {
            planRows.clear()
        }
    }

    override val reviewCardDao: ReviewCardDao = object : ReviewCardDao {
        override suspend fun allCards(): List<ReviewCardEntity> =
            cardRows.values.sortedWith(compareBy({ it.sortOrder }, { it.id }))

        override suspend fun allDeleted(): List<DeletedCardEntity> = deletedRows.values.toList()

        override suspend fun upsertCards(list: List<ReviewCardEntity>) {
            for (row in list) cardRows[row.id] = row
        }

        override suspend fun upsertDeleted(list: List<DeletedCardEntity>) {
            for (row in list) deletedRows[row.id] = row
        }

        override suspend fun deleteCards(ids: List<String>) {
            for (id in ids) cardRows.remove(id)
        }

        override suspend fun clearCards() {
            cardRows.clear()
        }

        override suspend fun clearDeleted() {
            deletedRows.clear()
        }
    }

    override val metaDao: MetaDao = object : MetaDao {
        override suspend fun get(key: String): String? = metaRows[key]?.value

        override suspend fun put(row: MetaEntity) {
            metaRows[row.key] = row
        }

        override suspend fun remove(key: String) {
            metaRows.remove(key)
        }

        override suspend fun clear() {
            metaRows.clear()
        }
    }

    private class Snapshot(
        val sessions: LinkedHashMap<String, SessionEntity>,
        val notes: LinkedHashMap<String, NoteEntity>,
        val confirmed: LinkedHashMap<String, ConfirmedEntity>,
        val materials: LinkedHashMap<String, MaterialEntity>,
        val categories: LinkedHashMap<Long, MaterialCategoryEntity>,
        val categorySeq: Long,
        val goals: LinkedHashMap<String, GoalEntity>,
        val plans: LinkedHashMap<String, PlanEntity>,
        val cards: LinkedHashMap<String, ReviewCardEntity>,
        val deleted: LinkedHashMap<String, DeletedCardEntity>,
        val meta: LinkedHashMap<String, MetaEntity>
    )

    private fun snapshot(): Snapshot = Snapshot(
        LinkedHashMap(sessionRows), LinkedHashMap(noteRows), LinkedHashMap(confirmedRows),
        LinkedHashMap(materialRows), LinkedHashMap(categoryRows), categorySeq,
        LinkedHashMap(goalRows), LinkedHashMap(planRows), LinkedHashMap(cardRows), LinkedHashMap(deletedRows),
        LinkedHashMap(metaRows)
    )

    private fun restore(s: Snapshot) {
        sessionRows = s.sessions
        noteRows = s.notes
        confirmedRows = s.confirmed
        materialRows = s.materials
        categoryRows = s.categories
        categorySeq = s.categorySeq
        goalRows = s.goals
        planRows = s.plans
        cardRows = s.cards
        deletedRows = s.deleted
        metaRows = s.meta
    }

    override suspend fun <T> transaction(block: suspend () -> T): T {
        val snapshot = snapshot()
        return try {
            block()
        } catch (e: Throwable) {
            restore(snapshot)
            throw e
        }
    }
}
