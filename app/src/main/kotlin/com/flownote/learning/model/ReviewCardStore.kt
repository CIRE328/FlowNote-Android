package com.flownote.learning.model

import com.flownote.learning.data.DeletedCardEntity
import com.flownote.learning.data.ReviewCardEntity
import com.flownote.learning.data.Storage
import com.flownote.learning.data.StorageBackend
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 复习卡片仓库（Room）：
 * - 知识点卡：仅来自已核对/已修正入库笔记，按原子知识点持久化，正文未变时保持稳定 id 与原排期。
 * - 错题卡：仅由真实错误事件（复习时选择「需巩固」/再次出错）生成与升级，记录错因、累计错误次数；
 *   攻克后归档（resolved），再次出错自动恢复。
 * - 单独删除的知识点卡记录「id + 内容哈希」，避免内容未变时被重新对账生成。
 */
object ReviewCardStore {
    private const val TAG = "ReviewCardStore"

    /**
     * 串行化所有「读全表 → 改 → 写」路径。
     * 调用方来自界面、widget 刷新、闹钟/开机广播等多个协程，不加锁会互相覆盖
     * （对账可能丢掉刚记录的错题，或把已删除的卡片重新生成）。
     */
    private val mutex = Mutex()

    /** 读取全部卡片；存储不可用或读取失败时返回 null，供需要区分「空」与「读不到」的调用方使用。 */
    suspend fun loadAllOrNull(): List<ReviewCard>? {
        val backend = Storage.backend() ?: return null
        return try {
            backend.reviewCardDao.allCards().map { it.toCard() }
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取复习卡片失败", e)
            null
        }
    }

    suspend fun loadAll(): List<ReviewCard> = loadAllOrNull() ?: emptyList()

    /**
     * 根据当前会话对账卡片仓库：
     * 1) 重建/更新已入库笔记的知识点卡；
     * 2) 保留仍然有效的错题卡并同步来源笔记最新正文；
     * 3) 移除已删除/撤销入库笔记对应的知识点卡与错题卡；
     * 4) 跳过用户单独删除且内容未变化的知识点卡。
     */
    suspend fun sync(sessions: List<StudySession>, now: Long = System.currentTimeMillis()): List<ReviewCard> {
        val backend = Storage.backend() ?: return emptyList()
        return mutex.withLock {
            try {
                val prevRows = backend.reviewCardDao.allCards()
                val deleted = backend.reviewCardDao.allDeleted().associate { it.id to it.contentHash }
                val reconciled = reconcile(sessions, prevRows.map { it.toCard() }, deleted, now)
                val nextRows = reconciled.mapIndexed { index, card -> card.toEntity(index) }
                if (nextRows != prevRows) {
                    backend.transaction { writeCards(backend, prevRows, nextRows) }
                }
                reconciled
            } catch (e: Exception) {
                FlowLog.e(TAG, "对账复习卡片失败", e)
                emptyList()
            }
        }
    }

    private fun reconcile(
        sessions: List<StudySession>,
        stored: List<ReviewCard>,
        deleted: Map<String, String>,
        now: Long
    ): List<ReviewCard> {
        val existingById = stored.associateBy { it.id }
        val seenNoteIds = HashSet<String>()
        val knowledgeCards = ArrayList<ReviewCard>()
        val baseById = HashMap<String, ReviewCard>()
        for (session in sessions) {
            for (note in session.notes) {
                if (!AIService.isKnowledgeEligible(note)) continue
                if (!seenNoteIds.add(note.id)) continue
                for (generated in AIService.generateKnowledgeCards(note, now)) {
                    val old = existingById[generated.id]
                    val card = if (old != null && old.kind == CardKind.REVIEW && old.createdAt > 0) {
                        generated.copy(createdAt = old.createdAt, sessionId = session.id)
                    } else {
                        generated.copy(sessionId = session.id)
                    }
                    baseById[card.id] = card
                    val deletedHash = deleted[card.id]
                    if (deletedHash == "*" || (deletedHash != null && deletedHash == card.contentHash)) continue
                    knowledgeCards.add(card)
                }
            }
        }
        val result = ArrayList<ReviewCard>(knowledgeCards)
        for (old in stored) {
            if (old.kind != CardKind.WRONG) continue
            val baseId = baseIdOfWrong(old.id)
            val base = baseById[baseId] ?: continue
            result.add(
                old.copy(
                    question = AIService.makeMistakeQuestion(base.question),
                    answer = base.answer,
                    sourceNoteId = base.sourceNoteId,
                    sourceRef = base.sourceRef,
                    questionType = base.questionType,
                    contentHash = base.contentHash,
                    sessionId = base.sessionId,
                    wrongCount = if (old.wrongCount <= 0) 1 else old.wrongCount
                )
            )
        }
        return result
    }

    /** 单独删除某张卡片：知识点卡记录「id + 内容哈希」避免内容未变时被重新对账生成；错题卡直接移除。 */
    suspend fun removeCard(card: ReviewCard): Boolean {
        val backend = Storage.backend() ?: return false
        return mutex.withLock {
            try {
                backend.transaction {
                    val stored = backend.reviewCardDao.allCards()
                    val hash = card.contentHash
                        .ifEmpty { stored.firstOrNull { it.id == card.id }?.contentHash.orEmpty() }
                        .ifEmpty { "*" }
                    backend.reviewCardDao.deleteCards(listOf(card.id))
                    if (card.kind == CardKind.REVIEW) {
                        backend.reviewCardDao.upsertDeleted(listOf(DeletedCardEntity(card.id, hash)))
                    }
                }
                true
            } catch (e: Exception) {
                FlowLog.e(TAG, "删除复习卡片失败", e)
                false
            }
        }
    }

    /** 记录一次真实错误：知识点卡首次出错时创建错题卡，同一知识点再次出错时累计次数并恢复激活。 */
    suspend fun recordMistake(card: ReviewCard, reason: String, now: Long = System.currentTimeMillis()): ReviewCard? {
        val backend = Storage.backend() ?: return null
        return mutex.withLock {
            try {
            val prevRows = backend.reviewCardDao.allCards()
            val stored = prevRows.map { it.toCard() }
            val baseId = if (card.kind == CardKind.WRONG) baseIdOfWrong(card.id) else card.id
            val base = stored.firstOrNull { it.id == baseId && it.kind == CardKind.REVIEW } ?: card
            val wrongId = wrongIdFor(baseId)
            val existing = stored.firstOrNull { it.id == wrongId && it.kind == CardKind.WRONG }
            val wrong: ReviewCard
            val next: List<ReviewCard>
            if (existing != null) {
                wrong = existing.copy(
                    wrongCount = existing.wrongCount.coerceAtLeast(1) + 1,
                    lastWrongAt = now,
                    resolved = false,
                    errorReason = if (reason.isNotBlank()) reason else existing.errorReason,
                    question = AIService.makeMistakeQuestion(base.question),
                    answer = base.answer,
                    sourceNoteId = base.sourceNoteId,
                    sourceRef = base.sourceRef,
                    questionType = base.questionType,
                    contentHash = base.contentHash,
                    sessionId = base.sessionId
                )
                next = stored.map { if (it.id == wrong.id) wrong else it }
            } else {
                wrong = ReviewCard(
                    id = wrongId,
                    question = AIService.makeMistakeQuestion(base.question),
                    answer = base.answer,
                    sourceNoteId = base.sourceNoteId,
                    sourceRef = base.sourceRef,
                    sessionId = base.sessionId,
                    kind = CardKind.WRONG,
                    questionType = base.questionType,
                    contentHash = base.contentHash,
                    errorReason = reason,
                    wrongCount = 1,
                    resolved = false,
                    createdAt = now,
                    lastWrongAt = now
                )
                next = stored + wrong
            }
            val nextRows = next.mapIndexed { index, c -> c.toEntity(index) }
            backend.transaction { writeCards(backend, prevRows, nextRows) }
            wrong
            } catch (e: Exception) {
                FlowLog.e(TAG, "记录错题失败", e)
                null
            }
        }
    }

    /** 攻克错题：归档错题卡（不再出现在错题列表和待复习统计中）。 */
    suspend fun resolveMistake(cardId: String, now: Long = System.currentTimeMillis()): ReviewCard? {
        val backend = Storage.backend() ?: return null
        return mutex.withLock {
            try {
                val prevRows = backend.reviewCardDao.allCards()
                val target = prevRows.firstOrNull { it.id == cardId && it.kind == CardKind.WRONG.value }?.toCard()
                    ?: return@withLock null
                val resolved = target.copy(
                    resolved = true,
                    lastWrongAt = if (target.lastWrongAt > 0) target.lastWrongAt else now
                )
                val nextRows = prevRows.map { if (it.id == cardId) resolved.toEntity(it.sortOrder) else it }
                backend.transaction { writeCards(backend, prevRows, nextRows) }
                resolved
            } catch (e: Exception) {
                FlowLog.e(TAG, "归档错题失败", e)
                null
            }
        }
    }

    /** 整体替换卡片与已删除记录（数据重置与回滚用）。 */
    internal suspend fun replaceAll(cards: List<ReviewCard>, deleted: Map<String, String>): Boolean {
        val backend = Storage.backend() ?: return false
        return mutex.withLock {
            try {
                val prevRows = backend.reviewCardDao.allCards()
                val nextRows = cards.mapIndexed { index, card -> card.toEntity(index) }
                backend.transaction {
                    writeCards(backend, prevRows, nextRows)
                    backend.reviewCardDao.clearDeleted()
                    val deletedRows = deleted.map { (id, hash) -> DeletedCardEntity(id, hash) }
                    if (deletedRows.isNotEmpty()) backend.reviewCardDao.upsertDeleted(deletedRows)
                }
                true
            } catch (e: Exception) {
                FlowLog.e(TAG, "替换复习卡片失败", e)
                false
            }
        }
    }

    /** 已删除卡片记录（快照回滚用）。 */
    internal suspend fun deletedAll(): Map<String, String> {
        val backend = Storage.backend() ?: return emptyMap()
        return try {
            backend.reviewCardDao.allDeleted().associate { it.id to it.contentHash }
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取已删除卡片失败", e)
            emptyMap()
        }
    }

    /** 清空卡片与已删除记录（数据重置用）。 */
    internal suspend fun clearAll(): Boolean = replaceAll(emptyList(), emptyMap())

    fun wrongIdFor(cardId: String): String = "wrong-" + (if (cardId.startsWith("card-")) cardId.removePrefix("card-") else cardId)

    private fun baseIdOfWrong(wrongId: String): String =
        if (wrongId.startsWith("wrong-")) "card-" + wrongId.removePrefix("wrong-") else "card-$wrongId"

    private suspend fun writeCards(
        backend: StorageBackend,
        from: List<ReviewCardEntity>,
        to: List<ReviewCardEntity>
    ) {
        val dao = backend.reviewCardDao
        val fromById = from.associateBy { it.id }
        val toIds = to.map { it.id }.toSet()
        val removed = from.filter { it.id !in toIds }.map { it.id }
        if (removed.isNotEmpty()) dao.deleteCards(removed)
        val changed = to.filter { fromById[it.id] != it }
        if (changed.isNotEmpty()) dao.upsertCards(changed)
    }

    private fun ReviewCard.toEntity(sortOrder: Int): ReviewCardEntity = ReviewCardEntity(
        id = id,
        sessionId = sessionId.ifEmpty { null },
        question = question,
        answer = answer,
        sourceNoteId = sourceNoteId,
        sourceRef = sourceRef,
        kind = kind.value,
        questionType = questionType,
        errorReason = errorReason,
        wrongCount = wrongCount,
        resolved = resolved,
        contentHash = contentHash,
        createdAt = createdAt,
        lastWrongAt = lastWrongAt,
        sortOrder = sortOrder
    )

    private fun ReviewCardEntity.toCard(): ReviewCard = ReviewCard(
        id = id,
        sessionId = sessionId.orEmpty(),
        question = question,
        answer = answer,
        sourceNoteId = sourceNoteId,
        sourceRef = sourceRef,
        kind = if (kind == CardKind.WRONG.value) CardKind.WRONG else CardKind.REVIEW,
        questionType = questionType,
        errorReason = errorReason,
        wrongCount = wrongCount,
        resolved = resolved,
        contentHash = contentHash,
        createdAt = createdAt,
        lastWrongAt = lastWrongAt
    )
}
