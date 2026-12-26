package com.flownote.learning.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import com.flownote.learning.model.FlowLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
    version = 1,
    exportSchema = false
)
abstract class FlowNoteDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun confirmedDao(): ConfirmedDao
    abstract fun materialDao(): MaterialDao
    abstract fun goalDao(): GoalDao
    abstract fun reviewCardDao(): ReviewCardDao

    companion object {
        const val DB_NAME = "flownote.db"

        @Volatile
        private var instance: FlowNoteDatabase? = null

        fun getInstance(context: Context): FlowNoteDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    FlowNoteDatabase::class.java,
                    DB_NAME
                ).build().also { instance = it }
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

    fun init(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            try {
                val db = FlowNoteDatabase.getInstance(app)
                backend = RoomStorageBackend(db)
            } catch (e: Exception) {
                FlowLog.e(TAG, "初始化 Room 失败", e)
            }
            ready.complete(Unit)
        }
    }

    /** 单元测试注入内存后端；传入 null 表示存储不可用。 */
    internal fun useBackend(backend: StorageBackend?) {
        this.backend = backend
        ready.complete(Unit)
    }

    suspend fun backend(): StorageBackend? {
        ready.await()
        return backend
    }
}
