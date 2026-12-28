package com.flownote.learning.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY sortOrder ASC, id ASC")
    suspend fun allSessions(): List<SessionEntity>

    @Query("SELECT * FROM notes ORDER BY sessionId ASC, sortOrder ASC")
    suspend fun allNotes(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE id = :noteId LIMIT 1")
    suspend fun noteById(noteId: String): NoteEntity?

    @Query("SELECT COUNT(*) FROM sessions")
    suspend fun sessionCount(): Int

    /**
     * 必须用 @Upsert（主键冲突时走 UPDATE）而不是 INSERT OR REPLACE：
     * REPLACE 会先删除同主键旧行，从而触发 notes 的 ON DELETE CASCADE，
     * 导致「只改会话标题 / 顺序」连带删掉该会话下未变化的笔记。
     */
    @Upsert
    suspend fun upsertSessions(list: List<SessionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNotes(list: List<NoteEntity>)

    @Query("DELETE FROM sessions WHERE id IN (:ids)")
    suspend fun deleteSessions(ids: List<String>)

    @Query("DELETE FROM notes WHERE sessionId = :sessionId AND id = :noteId")
    suspend fun deleteNote(sessionId: String, noteId: String)

    @Query("DELETE FROM sessions")
    suspend fun clearSessions()

    @Query("DELETE FROM notes")
    suspend fun clearNotes()
}

@Dao
interface ConfirmedDao {
    @Query("SELECT * FROM confirmed_notes ORDER BY sortOrder ASC, noteId ASC")
    suspend fun all(): List<ConfirmedEntity>

    @Query("SELECT * FROM confirmed_notes WHERE noteId = :noteId LIMIT 1")
    suspend fun byId(noteId: String): ConfirmedEntity?

    @Query("SELECT COUNT(*) FROM confirmed_notes")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(list: List<ConfirmedEntity>)

    @Query("DELETE FROM confirmed_notes WHERE noteId IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM confirmed_notes")
    suspend fun clear()
}

@Dao
interface MaterialDao {
    @Query("SELECT * FROM materials ORDER BY sortOrder ASC, id ASC")
    suspend fun allItems(): List<MaterialEntity>

    @Query("SELECT * FROM material_categories ORDER BY sortOrder ASC, rowId ASC")
    suspend fun allCategories(): List<MaterialCategoryEntity>

    @Query("SELECT COUNT(*) FROM materials")
    suspend fun itemCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItems(list: List<MaterialEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(list: List<MaterialCategoryEntity>)

    @Query("DELETE FROM materials WHERE id IN (:ids)")
    suspend fun deleteItems(ids: List<String>)

    @Query("DELETE FROM materials")
    suspend fun clearItems()

    @Query("DELETE FROM material_categories")
    suspend fun clearCategories()
}

@Dao
interface GoalDao {
    @Query("SELECT * FROM goals ORDER BY sortOrder ASC, id ASC")
    suspend fun allGoals(): List<GoalEntity>

    @Query("SELECT * FROM plans ORDER BY sortOrder ASC, id ASC")
    suspend fun allPlans(): List<PlanEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGoals(list: List<GoalEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlans(list: List<PlanEntity>)

    @Query("DELETE FROM goals WHERE id IN (:ids)")
    suspend fun deleteGoals(ids: List<String>)

    @Query("DELETE FROM plans WHERE id IN (:ids)")
    suspend fun deletePlans(ids: List<String>)

    @Query("DELETE FROM plans")
    suspend fun clearPlans()
}

/**
 * 元数据表：版本号与接力防重放列表。
 * 与业务表在同一数据库内，可在调用方的同一个事务里读写，避免跨库双写不一致。
 */
@Dao
interface MetaDao {
    @Query("SELECT `value` FROM meta WHERE `key` = :key LIMIT 1")
    suspend fun get(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: MetaEntity)

    @Query("DELETE FROM meta WHERE `key` = :key")
    suspend fun remove(key: String)

    @Query("DELETE FROM meta")
    suspend fun clear()
}

@Dao
interface ReviewCardDao {
    @Query("SELECT * FROM review_cards ORDER BY sortOrder ASC, id ASC")
    suspend fun allCards(): List<ReviewCardEntity>

    @Query("SELECT * FROM deleted_cards")
    suspend fun allDeleted(): List<DeletedCardEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCards(list: List<ReviewCardEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDeleted(list: List<DeletedCardEntity>)

    @Query("DELETE FROM review_cards WHERE id IN (:ids)")
    suspend fun deleteCards(ids: List<String>)

    @Query("DELETE FROM review_cards")
    suspend fun clearCards()

    @Query("DELETE FROM deleted_cards")
    suspend fun clearDeleted()
}
