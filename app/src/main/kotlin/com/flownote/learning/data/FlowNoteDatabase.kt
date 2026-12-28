package com.flownote.learning.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.flownote.learning.model.FlowLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Database(
    entities = [
        SessionEntity::class,
        NoteEntity::class,
        ConfirmedEntity::class,
        MaterialEntity::class,
        MaterialCategoryEntity::class,
        GoalEntity::class,
        PlanEntity::class,
        ReviewCardEntity::class,
        DeletedCardEntity::class,
        MetaEntity::class
    ],
    version = 4,
    exportSchema = true
)
abstract class FlowNoteDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun confirmedDao(): ConfirmedDao
    abstract fun materialDao(): MaterialDao
    abstract fun goalDao(): GoalDao
    abstract fun reviewCardDao(): ReviewCardDao
    abstract fun metaDao(): MetaDao

    companion object {
        const val DB_NAME = "flownote.db"

        /**
         * 版本 1 → 2：为 notes 增加 (sessionId, sortOrder) 复合索引，
         * 与 SessionDao.allNotes() 的排序一致，避免整表扫描后排序。
         *
         * 后续每次修改实体都必须：把 version +1，并在这里追加一个 Migration，
         * 保持从任意历史版本到最新版本的连续迁移链（1→2、2→3 …），
         * 否则旧库会在首次查询时抛出结构不一致异常。
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_notes_sessionId_sortOrder` " +
                        "ON `notes` (`sessionId`, `sortOrder`)"
                )
            }
        }

        /**
         * 版本 2 → 3：
         * 1) 新增 meta 表，版本号与接力防重放列表改存 Room，与业务行同事务提交；
         * 2) confirmed_notes 增加指向 notes(sessionId, id) 的级联外键；
         * 3) plans 增加指向 goals(id) 的级联外键。
         *
         * 加外键需要重建表（SQLite 不支持 ALTER TABLE ADD CONSTRAINT）。重建时用 EXISTS 过滤掉
         * 历史遗留的孤儿行，否则外键校验会让迁移整体失败。
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `meta` (`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`))"
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `confirmed_notes_new` (" +
                        "`noteId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `course` TEXT NOT NULL, " +
                        "`scene` TEXT NOT NULL, `source` TEXT NOT NULL, `tags` TEXT NOT NULL, " +
                        "`confidence` REAL NOT NULL, `corrected` INTEGER NOT NULL, `hadDoubt` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `confirmedAt` INTEGER NOT NULL, `textExcerpt` TEXT NOT NULL, " +
                        "`sortOrder` INTEGER NOT NULL, PRIMARY KEY(`noteId`), " +
                        "FOREIGN KEY(`sessionId`, `noteId`) REFERENCES `notes`(`sessionId`, `id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "INSERT INTO `confirmed_notes_new` (`noteId`, `sessionId`, `course`, `scene`, `source`, `tags`, " +
                        "`confidence`, `corrected`, `hadDoubt`, `createdAt`, `confirmedAt`, `textExcerpt`, `sortOrder`) " +
                        "SELECT c.`noteId`, c.`sessionId`, c.`course`, c.`scene`, c.`source`, c.`tags`, " +
                        "c.`confidence`, c.`corrected`, c.`hadDoubt`, c.`createdAt`, c.`confirmedAt`, c.`textExcerpt`, c.`sortOrder` " +
                        "FROM `confirmed_notes` AS c WHERE EXISTS (" +
                        "SELECT 1 FROM `notes` AS n WHERE n.`sessionId` = c.`sessionId` AND n.`id` = c.`noteId`)"
                )
                db.execSQL("DROP TABLE `confirmed_notes`")
                db.execSQL("ALTER TABLE `confirmed_notes_new` RENAME TO `confirmed_notes`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_confirmed_notes_sessionId_noteId` " +
                        "ON `confirmed_notes` (`sessionId`, `noteId`)"
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `plans_new` (" +
                        "`id` TEXT NOT NULL, `goalId` TEXT NOT NULL, `goalTitle` TEXT NOT NULL, " +
                        "`content` TEXT NOT NULL, `generatedAt` INTEGER NOT NULL, `source` TEXT NOT NULL, " +
                        "`degraded` INTEGER NOT NULL, `citation` TEXT NOT NULL, `usedDimensions` TEXT NOT NULL, " +
                        "`webUsed` INTEGER NOT NULL, `dailyPlans` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`), FOREIGN KEY(`goalId`) REFERENCES `goals`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "INSERT INTO `plans_new` (`id`, `goalId`, `goalTitle`, `content`, `generatedAt`, `source`, " +
                        "`degraded`, `citation`, `usedDimensions`, `webUsed`, `dailyPlans`, `sortOrder`) " +
                        "SELECT p.`id`, p.`goalId`, p.`goalTitle`, p.`content`, p.`generatedAt`, p.`source`, " +
                        "p.`degraded`, p.`citation`, p.`usedDimensions`, p.`webUsed`, p.`dailyPlans`, p.`sortOrder` " +
                        "FROM `plans` AS p WHERE EXISTS (SELECT 1 FROM `goals` AS g WHERE g.`id` = p.`goalId`)"
                )
                db.execSQL("DROP TABLE `plans`")
                db.execSQL("ALTER TABLE `plans_new` RENAME TO `plans`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_plans_goalId` ON `plans` (`goalId`)")
            }
        }

        /**
         * 版本 3 → 4：materials / review_cards 增加可空 sessionId，并挂指向 notes(sessionId, id)
         * 的级联外键。镜像资料与卡片按 note 派生：sessionId 从 notes 回填，找不到父行的孤儿行过滤掉；
         * 手工资料 sourceNoteId/mirrorNoteId 为空，sessionId 保持 NULL，外键不校验。
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `materials_new` (" +
                        "`id` TEXT NOT NULL, `title` TEXT NOT NULL, `content` TEXT NOT NULL, " +
                        "`course` TEXT NOT NULL, `scene` TEXT NOT NULL, `lang` TEXT NOT NULL, " +
                        "`origin` TEXT NOT NULL, `category` TEXT NOT NULL, `summary` TEXT NOT NULL, " +
                        "`mediaUri` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `mirrorNoteId` TEXT NOT NULL, " +
                        "`fileUri` TEXT NOT NULL, `fileName` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                        "`sessionId` TEXT, PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`sessionId`, `id`) REFERENCES `notes`(`sessionId`, `id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "INSERT INTO `materials_new` (`id`, `title`, `content`, `course`, `scene`, `lang`, " +
                        "`origin`, `category`, `summary`, `mediaUri`, `createdAt`, `mirrorNoteId`, `fileUri`, " +
                        "`fileName`, `sortOrder`, `sessionId`) " +
                        "SELECT m.`id`, m.`title`, m.`content`, m.`course`, m.`scene`, m.`lang`, m.`origin`, " +
                        "m.`category`, m.`summary`, m.`mediaUri`, m.`createdAt`, m.`mirrorNoteId`, m.`fileUri`, " +
                        "m.`fileName`, m.`sortOrder`, " +
                        "CASE WHEN m.`mirrorNoteId` <> '' AND " +
                        "(SELECT COUNT(*) FROM `notes` AS n WHERE n.`id` = m.`id`) = 1 " +
                        "THEN (SELECT n.`sessionId` FROM `notes` AS n WHERE n.`id` = m.`id`) ELSE NULL END " +
                        "FROM `materials` AS m WHERE m.`mirrorNoteId` = '' " +
                        "OR EXISTS (SELECT 1 FROM `notes` AS n WHERE n.`id` = m.`id`)"
                )
                // 孤儿镜像资料会被丢弃，记录数量方便升级后排查“资料少了几条”
                val orphanMaterialCount = db.query(
                    "SELECT COUNT(*) FROM `materials` WHERE `mirrorNoteId` <> '' AND " +
                        "NOT EXISTS (SELECT 1 FROM `notes` AS n WHERE n.`id` = `materials`.`id`)"
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                if (orphanMaterialCount > 0) {
                    FlowLog.w("FlowNoteDatabase", "3→4 迁移：过滤孤儿镜像资料 $orphanMaterialCount 条", null)
                }
                // 发布包不写 logcat、进程内缓冲重启即丢：计数必须落在 meta 表，升级后才能复查
                db.execSQL(
                    "INSERT OR REPLACE INTO `meta` (`key`, `value`) VALUES ('migration_3_4_orphan_materials', '" +
                        orphanMaterialCount + "')"
                )
                db.execSQL("DROP TABLE `materials`")
                db.execSQL("ALTER TABLE `materials_new` RENAME TO `materials`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_materials_sessionId_id` ON `materials` (`sessionId`, `id`)"
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `review_cards_new` (" +
                        "`id` TEXT NOT NULL, `question` TEXT NOT NULL, `answer` TEXT NOT NULL, " +
                        "`sourceNoteId` TEXT NOT NULL, `sourceRef` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                        "`questionType` TEXT NOT NULL, `errorReason` TEXT NOT NULL, `wrongCount` INTEGER NOT NULL, " +
                        "`resolved` INTEGER NOT NULL, `contentHash` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`lastWrongAt` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `sessionId` TEXT, " +
                        "PRIMARY KEY(`id`), FOREIGN KEY(`sessionId`, `sourceNoteId`) " +
                        "REFERENCES `notes`(`sessionId`, `id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "INSERT INTO `review_cards_new` (`id`, `question`, `answer`, `sourceNoteId`, `sourceRef`, " +
                        "`kind`, `questionType`, `errorReason`, `wrongCount`, `resolved`, `contentHash`, " +
                        "`createdAt`, `lastWrongAt`, `sortOrder`, `sessionId`) " +
                        "SELECT c.`id`, c.`question`, c.`answer`, c.`sourceNoteId`, c.`sourceRef`, c.`kind`, " +
                        "c.`questionType`, c.`errorReason`, c.`wrongCount`, c.`resolved`, c.`contentHash`, " +
                        "c.`createdAt`, c.`lastWrongAt`, c.`sortOrder`, " +
                        "CASE WHEN c.`sourceNoteId` <> '' AND " +
                        "(SELECT COUNT(*) FROM `notes` AS n WHERE n.`id` = c.`sourceNoteId`) = 1 " +
                        "THEN (SELECT n.`sessionId` FROM `notes` AS n WHERE n.`id` = c.`sourceNoteId`) ELSE NULL END " +
                        "FROM `review_cards` AS c WHERE c.`sourceNoteId` = '' " +
                        "OR EXISTS (SELECT 1 FROM `notes` AS n WHERE n.`id` = c.`sourceNoteId`)"
                )
                // 孤儿卡片同样会被丢弃，记录数量便于排查“错题卡/掌握度丢失”
                val orphanCardCount = db.query(
                    "SELECT COUNT(*) FROM `review_cards` WHERE `sourceNoteId` <> '' AND " +
                        "NOT EXISTS (SELECT 1 FROM `notes` AS n WHERE n.`id` = `review_cards`.`sourceNoteId`)"
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                if (orphanCardCount > 0) {
                    FlowLog.w("FlowNoteDatabase", "3→4 迁移：过滤孤儿复习卡片 $orphanCardCount 条", null)
                }
                db.execSQL(
                    "INSERT OR REPLACE INTO `meta` (`key`, `value`) VALUES ('migration_3_4_orphan_cards', '" +
                        orphanCardCount + "')"
                )
                db.execSQL("DROP TABLE `review_cards`")
                db.execSQL("ALTER TABLE `review_cards_new` RENAME TO `review_cards`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_review_cards_sessionId_sourceNoteId` " +
                        "ON `review_cards` (`sessionId`, `sourceNoteId`)"
                )
            }
        }

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)

        @Volatile
        private var instance: FlowNoteDatabase? = null

        fun getInstance(context: Context): FlowNoteDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    FlowNoteDatabase::class.java,
                    DB_NAME
                ).addMigrations(*MIGRATIONS).build().also { instance = it }
            }
    }
}

/**
 * 存储后端抽象：生产实现基于 Room，单元测试注入内存实现。
 * 与 [com.flownote.learning.model.SettingsStore] 的 SettingsBackend 思路一致。
 */
internal interface StorageBackend {
    val sessionDao: SessionDao
    val confirmedDao: ConfirmedDao
    val materialDao: MaterialDao
    val goalDao: GoalDao
    val reviewCardDao: ReviewCardDao
    val metaDao: MetaDao

    /** 在一个数据库事务内执行；失败时整体回滚。 */
    suspend fun <T> transaction(block: suspend () -> T): T
}

internal class RoomStorageBackend(private val db: FlowNoteDatabase) : StorageBackend {
    override val sessionDao: SessionDao get() = db.sessionDao()
    override val confirmedDao: ConfirmedDao get() = db.confirmedDao()
    override val materialDao: MaterialDao get() = db.materialDao()
    override val goalDao: GoalDao get() = db.goalDao()
    override val reviewCardDao: ReviewCardDao get() = db.reviewCardDao()
    override val metaDao: MetaDao get() = db.metaDao()

    override suspend fun <T> transaction(block: suspend () -> T): T = db.withTransaction { block() }
}

/** 本地存储状态：供界面提示「存储不可用」，避免读取失败时表现为数据被清空。 */
enum class StorageState {
    INITIALIZING,
    READY,
    UNAVAILABLE
}

/**
 * 存储入口：应用启动时在后台初始化 Room。
 * 各 Store 通过 [backend] 取得 DAO；未初始化或存储不可用时返回 null，由调用方如实返回失败。
 */
internal object Storage {
    private const val TAG = "Storage"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ready = CompletableDeferred<Unit>()

    @Volatile
    private var backend: StorageBackend? = null

    @Volatile
    private var started = false

    private val _state = MutableStateFlow(StorageState.INITIALIZING)
    val state: StateFlow<StorageState> = _state.asStateFlow()

    fun init(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            try {
                val db = FlowNoteDatabase.getInstance(app)
                backend = RoomStorageBackend(db)
                _state.value = StorageState.READY
            } catch (e: Exception) {
                FlowLog.e(TAG, "初始化 Room 失败", e)
                _state.value = StorageState.UNAVAILABLE
            }
            ready.complete(Unit)
        }
    }

    /** 单元测试注入内存后端；传入 null 表示存储不可用。 */
    internal fun useBackend(backend: StorageBackend?) {
        this.backend = backend
        _state.value = if (backend == null) StorageState.UNAVAILABLE else StorageState.READY
        ready.complete(Unit)
    }

    suspend fun backend(): StorageBackend? {
        ready.await()
        return backend
    }
}
