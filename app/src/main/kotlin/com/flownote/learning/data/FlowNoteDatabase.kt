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
        DeletedCardEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class FlowNoteDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun confirmedDao(): ConfirmedDao
    abstract fun materialDao(): MaterialDao
    abstract fun goalDao(): GoalDao
    abstract fun reviewCardDao(): ReviewCardDao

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

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)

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

    /** 在一个数据库事务内执行；失败时整体回滚。 */
    suspend fun <T> transaction(block: suspend () -> T): T
}

internal class RoomStorageBackend(private val db: FlowNoteDatabase) : StorageBackend {
    override val sessionDao: SessionDao get() = db.sessionDao()
    override val confirmedDao: ConfirmedDao get() = db.confirmedDao()
    override val materialDao: MaterialDao get() = db.materialDao()
    override val goalDao: GoalDao get() = db.goalDao()
    override val reviewCardDao: ReviewCardDao get() = db.reviewCardDao()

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
