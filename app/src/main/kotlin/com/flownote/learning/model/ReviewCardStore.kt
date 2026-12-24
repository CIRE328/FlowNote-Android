package com.flownote.learning.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 复习卡片持久化仓库：
 * - 知识点卡：仅来自已核对/已修正入库笔记，按原子知识点持久化，正文未变时保持稳定 id 与原排期。
 * - 错题卡：仅由真实错误事件（复习时选择「需巩固」/再次出错）生成与升级，记录错因、累计错误次数；
 *   攻克后归档（resolved），再次出错自动恢复。
 */
object ReviewCardStore {
    const val KEY_CARDS = "review_cards_v1"
    const val KEY_DELETED_CARDS = "review_deleted_cards_v1"

    suspend fun loadAll(): List<ReviewCard> {
        val json = StorageService.getString(KEY_CARDS, "")
        return withContext(Dispatchers.Default) { parseAll(json) }
    }

    /**
     * 根据当前会话对账卡片仓库：
     * 1) 重建/更新已入库笔记的知识点卡；
     * 2) 保留仍然有效的错题卡并同步来源笔记最新正文；
     * 3) 移除已删除/撤销入库笔记对应的知识点卡与错题卡；
     * 4) 跳过用户单独删除且内容未变化的知识点卡。
     */
    suspend fun sync(sessions: List<StudySession>, now: Long = System.currentTimeMillis()): List<ReviewCard> {
        val prevJson = StorageService.getString(KEY_CARDS, "")
        val deletedJson = StorageService.getString(KEY_DELETED_CARDS, "")
        val stored = withContext(Dispatchers.Default) { parseAll(prevJson) }
        val deleted = withContext(Dispatchers.Default) { parseDeleted(deletedJson) }
        val reconciled = withContext(Dispatchers.Default) { reconcile(sessions, stored, deleted, now) }
        val nextJson = withContext(Dispatchers.Default) { toJsonString(reconciled) }
        if (nextJson != prevJson) {
            StorageService.putStringChecked(KEY_CARDS, nextJson)
        }
        return reconciled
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
                    if (old != null && old.kind == CardKind.REVIEW && old.createdAt > 0) {
                        generated.createdAt = old.createdAt
                    }
                    baseById[generated.id] = generated
                    val deletedHash = deleted[generated.id]
                    if (deletedHash == "*" || (deletedHash != null && deletedHash == generated.contentHash)) continue
                    knowledgeCards.add(generated)
                }
            }
        }
        val result = ArrayList<ReviewCard>(knowledgeCards)
        for (old in stored) {
            if (old.kind != CardKind.WRONG) continue
            val baseId = baseIdOfWrong(old.id)
            val base = baseById[baseId] ?: continue
            old.question = AIService.makeMistakeQuestion(base.question)
            old.answer = base.answer
            old.sourceNoteId = base.sourceNoteId
            old.sourceRef = base.sourceRef
            old.questionType = base.questionType
            old.contentHash = base.contentHash
            if (old.wrongCount <= 0) old.wrongCount = 1
            result.add(old)
        }
        return result
    }

    /** 单独删除某张卡片：知识点卡记录「id + 内容哈希」避免内容未变时被重新对账生成；错题卡直接移除。 */
    suspend fun removeCard(card: ReviewCard): Boolean {
        val prevCardsJson = StorageService.getString(KEY_CARDS, "")
        val stored = withContext(Dispatchers.Default) { parseAll(prevCardsJson) }
        val nextCardsJson = withContext(Dispatchers.Default) { toJsonString(stored.filter { it.id != card.id }) }
        if (!StorageService.putStringChecked(KEY_CARDS, nextCardsJson)) return false
        if (card.kind == CardKind.REVIEW) {
            val prevDeletedJson = StorageService.getString(KEY_DELETED_CARDS, "")
            val map = withContext(Dispatchers.Default) { parseDeleted(prevDeletedJson).toMutableMap() }
            val hash = card.contentHash
                .ifEmpty { stored.firstOrNull { it.id == card.id }?.contentHash.orEmpty() }
                .ifEmpty { "*" }
            map[card.id] = hash
            val nextDeletedJson = withContext(Dispatchers.Default) { deletedToJson(map) }
            if (!StorageService.putStringChecked(KEY_DELETED_CARDS, nextDeletedJson)) {
                StorageService.putStringChecked(KEY_CARDS, prevCardsJson)
                return false
            }
        }
        return true
    }

    private fun parseDeleted(json: String): Map<String, String> {
        if (json.isBlank()) return emptyMap()
        return try {
            val o = JSONObject(json)
            val map = LinkedHashMap<String, String>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = o.optString(k, "")
            }
            map
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun deletedToJson(map: Map<String, String>): String {
        val o = JSONObject()
        for ((k, v) in map) o.put(k, v)
        return o.toString()
    }

    /** 记录一次真实错误：知识点卡首次出错时创建错题卡，同一知识点再次出错时累计次数并恢复激活。 */
    suspend fun recordMistake(card: ReviewCard, reason: String, now: Long = System.currentTimeMillis()): ReviewCard? {
        val prevJson = StorageService.getString(KEY_CARDS, "")
        val stored = withContext(Dispatchers.Default) { parseAll(prevJson) }.toMutableList()
        val baseId = if (card.kind == CardKind.WRONG) baseIdOfWrong(card.id) else card.id
        val base = stored.firstOrNull { it.id == baseId && it.kind == CardKind.REVIEW }
            ?: if (card.kind == CardKind.REVIEW) card else card
        val wrongId = wrongIdFor(baseId)
        val existing = stored.firstOrNull { it.id == wrongId && it.kind == CardKind.WRONG }
        val wrong: ReviewCard
        if (existing != null) {
            existing.wrongCount = existing.wrongCount.coerceAtLeast(1) + 1
            existing.lastWrongAt = now
            existing.resolved = false
            if (reason.isNotBlank()) existing.errorReason = reason
            existing.question = AIService.makeMistakeQuestion(base.question)
            existing.answer = base.answer
            existing.sourceNoteId = base.sourceNoteId
            existing.sourceRef = base.sourceRef
            existing.questionType = base.questionType
            existing.contentHash = base.contentHash
            wrong = existing
        } else {
            wrong = ReviewCard(
                id = wrongId,
                question = AIService.makeMistakeQuestion(base.question),
                answer = base.answer,
                sourceNoteId = base.sourceNoteId,
                sourceRef = base.sourceRef
            ).apply {
                kind = CardKind.WRONG
                questionType = base.questionType
                contentHash = base.contentHash
                errorReason = reason
                wrongCount = 1
                resolved = false
                createdAt = now
                lastWrongAt = now
            }
            stored.add(wrong)
        }
        val nextJson = withContext(Dispatchers.Default) { toJsonString(stored) }
        if (!StorageService.putStringChecked(KEY_CARDS, nextJson)) return null
        return wrong
    }

    /** 攻克错题：归档错题卡（不再出现在错题列表和待复习统计中）。 */
    suspend fun resolveMistake(cardId: String, now: Long = System.currentTimeMillis()): ReviewCard? {
        val prevJson = StorageService.getString(KEY_CARDS, "")
        val stored = withContext(Dispatchers.Default) { parseAll(prevJson) }.toMutableList()
        val target = stored.firstOrNull { it.id == cardId && it.kind == CardKind.WRONG } ?: return null
        target.resolved = true
        target.lastWrongAt = if (target.lastWrongAt > 0) target.lastWrongAt else now
        val nextJson = withContext(Dispatchers.Default) { toJsonString(stored) }
        if (!StorageService.putStringChecked(KEY_CARDS, nextJson)) return null
        return target
    }

    fun wrongIdFor(cardId: String): String = "wrong-" + (if (cardId.startsWith("card-")) cardId.removePrefix("card-") else cardId)

    private fun baseIdOfWrong(wrongId: String): String =
        if (wrongId.startsWith("wrong-")) "card-" + wrongId.removePrefix("wrong-") else "card-$wrongId"

    fun parseAll(json: String): List<ReviewCard> {
        val result = ArrayList<ReviewCard>()
        if (json.isBlank()) return result
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val question = o.optString("question", "")
                val answer = o.optString("answer", "")
                if (id.isEmpty()) continue
                val card = ReviewCard(
                    id = id,
                    question = question,
                    answer = answer,
                    sourceNoteId = o.optString("sourceNoteId", ""),
                    sourceRef = o.optString("sourceRef", "")
                )
                card.kind = if (o.optString("kind", CardKind.REVIEW.value) == CardKind.WRONG.value) CardKind.WRONG else CardKind.REVIEW
                card.questionType = o.optString("questionType", "")
                card.errorReason = o.optString("errorReason", "")
                card.wrongCount = o.optInt("wrongCount", 0).coerceAtLeast(0)
                card.resolved = o.optBoolean("resolved", false)
                card.contentHash = o.optString("contentHash", "")
                card.createdAt = o.optLong("createdAt", 0L)
                card.lastWrongAt = o.optLong("lastWrongAt", 0L)
                result.add(card)
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return result
    }

    fun toJsonString(cards: List<ReviewCard>): String {
        val arr = JSONArray()
        for (c in cards) {
            val o = JSONObject()
            o.put("id", c.id)
            o.put("kind", c.kind.value)
            o.put("question", c.question)
            o.put("answer", c.answer)
            o.put("sourceNoteId", c.sourceNoteId)
            o.put("sourceRef", c.sourceRef)
            o.put("questionType", c.questionType)
            o.put("errorReason", c.errorReason)
            o.put("wrongCount", c.wrongCount)
            o.put("resolved", c.resolved)
            o.put("contentHash", c.contentHash)
            o.put("createdAt", c.createdAt)
            o.put("lastWrongAt", c.lastWrongAt)
            arr.put(o)
        }
        return arr.toString()
    }
}
