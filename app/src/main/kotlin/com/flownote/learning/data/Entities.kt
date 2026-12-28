package com.flownote.learning.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room 实体：与 model 层的不可变领域模型一一对应。
 * 列表顺序统一用 sortOrder 字段保存。
 */

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val course: String,
    val createdAt: Long,
    val device: String,
    val scene: String,
    val sortOrder: Int
)

@Entity(
    tableName = "notes",
    primaryKeys = ["sessionId", "id"],
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sessionId"), Index("id"), Index(value = ["sessionId", "sortOrder"])]
)
data class NoteEntity(
    val sessionId: String,
    val id: String,
    val sortOrder: Int,
    val text: String,
    val originalText: String,
    val source: String,
    val sourceRef: String,
    val timestamp: Long,
    val confidence: Double,
    val verify: String,
    val mediaUri: String,
    val mediaType: String,
    val editHistory: String,
    val tags: String,
    val doubtAdopted: Boolean,
    val createdAt: Long,
    val placeholder: Boolean = false
)

@Entity(
    tableName = "confirmed_notes",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["sessionId", "id"],
            childColumns = ["sessionId", "noteId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["sessionId", "noteId"])]
)
data class ConfirmedEntity(
    @PrimaryKey val noteId: String,
    val sessionId: String,
    val course: String,
    val scene: String,
    val source: String,
    val tags: String,
    val confidence: Double,
    val corrected: Boolean,
    val hadDoubt: Boolean,
    val createdAt: Long,
    val confirmedAt: Long,
    val textExcerpt: String,
    val sortOrder: Int
)

@Entity(
    tableName = "materials",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["sessionId", "id"],
            childColumns = ["sessionId", "id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["sessionId", "id"])]
)
data class MaterialEntity(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val course: String,
    val scene: String,
    val lang: String,
    val origin: String,
    val category: String,
    val summary: String,
    val mediaUri: String,
    val createdAt: Long,
    val mirrorNoteId: String,
    val fileUri: String,
    val fileName: String,
    val sortOrder: Int,
    /**
     * 所属会话；手工添加的资料为 null（外键不校验），已入库笔记的镜像为 note 的 sessionId。
     * 与 id 组成 (sessionId, id) → notes(sessionId, id) 的级联外键。
     */
    val sessionId: String? = null
)

@Entity(tableName = "material_categories")
data class MaterialCategoryEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val name: String,
    /** 分类下的资料 id 列表，JSON 数组字符串（保持顺序）。 */
    val itemIds: String,
    val reason: String,
    val sortOrder: Int
)

@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey val id: String,
    val title: String,
    val course: String,
    val scene: String,
    val period: String,
    val minutesPerPeriod: Int,
    val note: String,
    val createdAt: Long,
    val done: Boolean,
    val sortOrder: Int
)

@Entity(
    tableName = "plans",
    foreignKeys = [
        ForeignKey(
            entity = GoalEntity::class,
            parentColumns = ["id"],
            childColumns = ["goalId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("goalId")]
)
data class PlanEntity(
    @PrimaryKey val id: String,
    val goalId: String,
    val goalTitle: String,
    val content: String,
    val generatedAt: Long,
    val source: String,
    val degraded: Boolean,
    val citation: String,
    /** 引用的画像维度，JSON 数组字符串。 */
    val usedDimensions: String,
    val webUsed: Boolean,
    /** 每日计划，JSON 数组字符串（结构小且只在生成时整体替换）。 */
    val dailyPlans: String,
    val sortOrder: Int
)

@Entity(
    tableName = "review_cards",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["sessionId", "id"],
            childColumns = ["sessionId", "sourceNoteId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["sessionId", "sourceNoteId"])]
)
data class ReviewCardEntity(
    @PrimaryKey val id: String,
    val question: String,
    val answer: String,
    val sourceNoteId: String,
    val sourceRef: String,
    val kind: String,
    val questionType: String,
    val errorReason: String,
    val wrongCount: Int,
    val resolved: Boolean,
    val contentHash: String,
    val createdAt: Long,
    val lastWrongAt: Long,
    val sortOrder: Int,
    /** 来源笔记所属会话；(sessionId, sourceNoteId) → notes(sessionId, id) 级联外键。 */
    val sessionId: String? = null
)

@Entity(tableName = "deleted_cards")
data class DeletedCardEntity(
    @PrimaryKey val id: String,
    val contentHash: String
)

/**
 * 库内元数据：版本号、接力防重放列表等需要与业务行同事务写入的小键值。
 * 放在 Room 而不是 DataStore，才能与数据变更一起提交或一起回滚。
 */
@Entity(tableName = "meta")
data class MetaEntity(
    @PrimaryKey val key: String,
    val value: String
)
