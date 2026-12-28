package com.flownote.learning.model

import com.flownote.learning.R
import com.flownote.learning.data.ConfirmedDao
import com.flownote.learning.data.ConfirmedEntity
import com.flownote.learning.data.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class ConfirmedRecord(
    val noteId: String = "",
    val sessionId: String = "",
    val course: String = "",
    val scene: String = "",
    val source: String = "",
    val tags: String = "",
    val confidence: Double = 0.0,
    val corrected: Boolean = false,
    val hadDoubt: Boolean = false,
    val createdAt: Long = 0,
    val confirmedAt: Long = 0,
    val textExcerpt: String = ""
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("noteId", noteId)
        put("sessionId", sessionId)
        put("course", course)
        put("scene", scene)
        put("source", source)
        put("tags", tags)
        put("confidence", confidence)
        put("corrected", corrected)
        put("hadDoubt", hadDoubt)
        put("createdAt", createdAt)
        put("confirmedAt", confirmedAt)
        put("textExcerpt", textExcerpt)
    }

    companion object {
        fun fromJson(o: JsonObject): ConfirmedRecord = ConfirmedRecord(
            noteId = o.string("noteId"),
            sessionId = o.string("sessionId"),
            course = o.string("course"),
            scene = o.string("scene"),
            source = o.string("source"),
            tags = o.string("tags"),
            confidence = o.double("confidence", 0.0),
            corrected = o.boolean("corrected", false),
            hadDoubt = o.boolean("hadDoubt", false),
            createdAt = o.long("createdAt", 0),
            confirmedAt = o.long("confirmedAt", 0),
            textExcerpt = o.string("textExcerpt")
        )
    }
}

/**
 * 确认库（已入库笔记登记）：按行存入 Room，写入只落变化的行。
 * 版本号与行数据在同一事务内写入 meta 表，供画像快照判断是否重建；任一步失败整体回滚。
 */
object ConfirmedNoteStore {
    private const val TAG = "ConfirmedNoteStore"
    private const val EXCERPT_MAX = 60
    private val mutex = Mutex()

    /**
     * 读取全部确认记录；存储不可用或读取失败时返回 null。
     * 删除、入库、对账等写路径必须用这个接口，不能把读取失败当成「确认库为空」。
     */
    suspend fun allOrNull(): List<ConfirmedRecord>? {
        val backend = Storage.backend() ?: return null
        return try {
            // 行读取后的对象映射放到 IO 线程，避免调用方在主线程上做全量转换。
            withContext(Dispatchers.IO) { backend.confirmedDao.all().map { it.toRecord() } }
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取确认库失败", e)
            null
        }
    }

    suspend fun all(): List<ConfirmedRecord> = allOrNull() ?: emptyList()

    suspend fun has(noteId: String): Boolean = get(noteId) != null

    suspend fun get(noteId: String): ConfirmedRecord? {
        val backend = Storage.backend() ?: return null
        return try {
            withContext(Dispatchers.IO) { backend.confirmedDao.byId(noteId)?.toRecord() }
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取确认记录失败", e)
            null
        }
    }

    suspend fun put(note: NoteItem, sessionId: String, course: String, scene: String, sessionCreatedAt: Long): Boolean {
        val record = buildRecord(note, sessionId, course, scene, sessionCreatedAt, System.currentTimeMillis())
        return restore(record)
    }

    /** 写入（或覆盖）一条确认记录，保持原有顺序；不存在时追加到末尾。读全表与差异比对都在 IO 线程。 */
    suspend fun restore(record: ConfirmedRecord): Boolean = withContext(Dispatchers.IO) { mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prev = try {
            backend.confirmedDao.all()
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取确认库失败", e)
            return@withLock false
        }
        val existing = prev.firstOrNull { it.noteId == record.noteId }
        val next = if (existing != null) {
            prev.map { if (it.noteId == record.noteId) record.toEntity(existing.sortOrder) else it }
        } else {
            prev + record.toEntity(prev.size)
        }
        return@withLock commit(backend.confirmedDao, prev, next)
    } }

    suspend fun remove(noteId: String): Boolean = withContext(Dispatchers.IO) { mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prev = try {
            backend.confirmedDao.all()
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取确认库失败", e)
            return@withLock false
        }
        val next = prev.filter { it.noteId != noteId }
        if (next.size == prev.size) return@withLock true
        return@withLock commit(backend.confirmedDao, prev, next)
    } }

    suspend fun clear(): Boolean = withContext(Dispatchers.IO) { mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prev = try {
            backend.confirmedDao.all()
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取确认库失败", e)
            return@withLock false
        }
        if (prev.isEmpty()) return@withLock true
        return@withLock commit(backend.confirmedDao, prev, emptyList())
    } }

    /** 整体替换确认库内容（数据重置与回滚用）。 */
    internal suspend fun replaceAll(records: List<ConfirmedRecord>): Boolean = withContext(Dispatchers.IO) { mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prev = try {
            backend.confirmedDao.all()
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取确认库失败", e)
            return@withLock false
        }
        val next = records.mapIndexed { index, record -> record.toEntity(index) }
        return@withLock try {
            backend.transaction {
                applyDiff(backend.confirmedDao, prev, next)
                StoreMeta.bumpVersionInTransaction(backend, StoreMeta.KEY_CONFIRMED_VERSION)
            }
            true
        } catch (e: Exception) {
            FlowLog.e(TAG, "迁移确认库失败", e)
            false
        }
    } }

    /**
     * 以会话中的确认状态为准对账确认库：补齐缺失记录、更新内容变化记录、移除不再处于已确认/已修正状态的记录。
     * 记录顺序按会话与笔记顺序；随后对所有已确认记录对账/补齐资料库镜像。
     */
    suspend fun syncFromSessions(sessions: List<StudySession>): Boolean = withContext(Dispatchers.IO) {
        var allOk = true
        mutex.withLock {
            val backend = Storage.backend() ?: return@withLock
            val prev = try {
                backend.confirmedDao.all()
            } catch (e: Exception) {
                FlowLog.e(TAG, "读取确认库失败", e)
                allOk = false
                return@withLock
            }
            val existingMap = prev.associateBy { it.noteId }
            val next = ArrayList<ConfirmedEntity>()
            val confirmedPairs = ArrayList<Pair<NoteItem, StudySession>>()
            val seen = HashSet<String>()
            for (session in sessions) {
                for (note in session.notes) {
                    val inDbState = note.verify == VerifyState.CONFIRMED || note.verify == VerifyState.CORRECTED
                    if (!inDbState || !seen.add(note.id)) continue
                    val rebuilt = buildRecord(note, session.id, session.course, session.scene, session.createdAt, System.currentTimeMillis())
                    val old = existingMap[note.id]
                    if (old != null) {
                        val oldRecord = old.toRecord()
                        val unchanged = oldRecord.sessionId == rebuilt.sessionId && oldRecord.course == rebuilt.course &&
                            oldRecord.scene == rebuilt.scene && oldRecord.source == rebuilt.source &&
                            oldRecord.tags == rebuilt.tags && oldRecord.confidence == rebuilt.confidence &&
                            oldRecord.corrected == rebuilt.corrected && oldRecord.hadDoubt == rebuilt.hadDoubt &&
                            oldRecord.createdAt == rebuilt.createdAt && oldRecord.textExcerpt == rebuilt.textExcerpt
                        val record = if (unchanged) oldRecord else rebuilt.copy(confirmedAt = oldRecord.confirmedAt)
                        next.add(record.toEntity(next.size))
                    } else {
                        next.add(rebuilt.toEntity(next.size))
                    }
                    confirmedPairs.add(note to session)
                }
            }
            val changed = prev.size != next.size || prev.map { it.noteId } != next.map { it.noteId } ||
                next.any { existingMap[it.noteId] != it }
            if (changed && !commit(backend.confirmedDao, prev, next)) {
                allOk = false
                return@withLock
            }
            // 对所有已确认记录对账/补齐镜像：不仅处理新增记录，也同步接力修正后的旧记录与缺字段镜像。
            for ((note, session) in confirmedPairs) {
                if (!MaterialStore.ensureFromNote(note, session.course, session.scene, session.createdAt, session.id)) allOk = false
            }
        }
        allOk
    }

    suspend fun version(): Int {
        val backend = Storage.backend() ?: return 0
        return try {
            withContext(Dispatchers.IO) { StoreMeta.version(backend, StoreMeta.KEY_CONFIRMED_VERSION) }
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取确认库版本号失败", e)
            0
        }
    }

    /** 在同一个事务内写入差异并递增版本号；任一步失败整体回滚并返回 false。 */
    private suspend fun commit(dao: ConfirmedDao, prev: List<ConfirmedEntity>, next: List<ConfirmedEntity>): Boolean {
        val backend = Storage.backend() ?: return false
        return try {
            backend.transaction {
                applyDiff(dao, prev, next)
                StoreMeta.bumpVersionInTransaction(backend, StoreMeta.KEY_CONFIRMED_VERSION)
            }
            true
        } catch (e: Exception) {
            FlowLog.e(TAG, "写入确认库失败", e)
            false
        }
    }

    private suspend fun applyDiff(dao: ConfirmedDao, from: List<ConfirmedEntity>, to: List<ConfirmedEntity>) {
        val fromById = from.associateBy { it.noteId }
        val toIds = to.map { it.noteId }.toSet()
        val removed = from.filter { it.noteId !in toIds }.map { it.noteId }
        if (removed.isNotEmpty()) dao.deleteByIds(removed)
        val changed = to.filter { fromById[it.noteId] != it }
        if (changed.isNotEmpty()) dao.upsertAll(changed)
    }

    private fun buildRecord(
        note: NoteItem, sessionId: String, course: String, scene: String, sessionCreatedAt: Long, confirmedAt: Long
    ): ConfirmedRecord {
        val excerpt = if (note.text.length > EXCERPT_MAX) note.text.take(EXCERPT_MAX) else note.text
        val absoluteCreated = note.absoluteCreatedAt(sessionCreatedAt).takeIf { it > 0 } ?: confirmedAt
        return ConfirmedRecord(
            noteId = note.id,
            sessionId = sessionId,
            course = if (course.trim().isNotEmpty()) course.trim() else t(R.string.confirmednote_untitled_course),
            scene = if (scene == StudyScene.AFTER_CLASS) StudyScene.AFTER_CLASS else StudyScene.IN_CLASS,
            source = note.source.value,
            tags = note.tags,
            confidence = note.confidence,
            corrected = note.hasHistory(),
            hadDoubt = note.verify == VerifyState.DOUBT || note.doubtAdopted,
            createdAt = absoluteCreated,
            confirmedAt = confirmedAt,
            textExcerpt = excerpt
        )
    }

    private fun ConfirmedRecord.toEntity(sortOrder: Int): ConfirmedEntity = ConfirmedEntity(
        noteId = noteId,
        sessionId = sessionId,
        course = course,
        scene = scene,
        source = source,
        tags = tags,
        confidence = confidence,
        corrected = corrected,
        hadDoubt = hadDoubt,
        createdAt = createdAt,
        confirmedAt = confirmedAt,
        textExcerpt = textExcerpt,
        sortOrder = sortOrder
    )

    private fun ConfirmedEntity.toRecord(): ConfirmedRecord = ConfirmedRecord(
        noteId = noteId,
        sessionId = sessionId,
        course = course,
        scene = scene,
        source = source,
        tags = tags,
        confidence = confidence,
        corrected = corrected,
        hadDoubt = hadDoubt,
        createdAt = createdAt,
        confirmedAt = confirmedAt,
        textExcerpt = textExcerpt
    )
}
