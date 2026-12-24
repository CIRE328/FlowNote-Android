package com.flownote.learning.model

import org.json.JSONObject

data class DoubtItem(
    var id: String = "",
    var noteId: String = "",
    var quote: String = "",
    var reason: String = "",
    var dimension: String = "",
    var suggestion: String = "",
    var accepted: Boolean = false,
    var adopted: Boolean = false
)

data class DoubtResult(
    var ok: Boolean = false,
    var items: List<DoubtItem> = emptyList(),
    var source: String = "",
    var citation: String = "",
    var usedDimensions: List<String> = emptyList(),
    var degraded: Boolean = false,
    var error: String = "",
    var cancelled: Boolean = false
)

private data class SentenceSpan(val text: String, val start: Int, val end: Int)

private data class ScoredCandidate(
    val quote: String,
    val start: Int,
    var score: Double,
    val reasons: MutableList<String>,
    var hasTerm: Boolean,
    var hasWeak: Boolean
)

private data class WeakTerm(val term: String, var lapses: Int, var lowEase: Boolean)

object DoubtDiscoveryService {
    private val UNCERTAIN_WORDS = listOf("好像", "大概", "可能", "似乎", "不确定", "??", "？", "约", "或许")
    private val QUESTION_WORDS = listOf("为什么", "怎么", "如何", "是否", "难道", "吗", "？", "?", "什么", "哪")
    private val CONTRAST_WORDS = listOf("但是", "然而", "不过", "可是", "其实", "实际上", "相反", "反而", "却", "只是", "问题是", "容易混淆", "注意")
    private val UNCERTAIN_WORDS_EN = listOf("maybe", "perhaps", "probably", "possibly", "might", "may be", "unsure", "not sure", "uncertain", "i think", "guess", "??", "?")
    private val QUESTION_WORDS_EN = listOf("why", "how", "what", "which", "whether", "is it", "are there", "could it", "should it", "?")
    private val CONTRAST_WORDS_EN = listOf("but", "however", "although", "though", "actually", "in fact", "on the other hand", "instead", "whereas", "note that", "careful", "easily confused", "it seems")
    private val ALL_UNCERTAIN_WORDS = UNCERTAIN_WORDS + UNCERTAIN_WORDS_EN
    private val ALL_QUESTION_WORDS = QUESTION_WORDS + QUESTION_WORDS_EN
    private val ALL_CONTRAST_WORDS = CONTRAST_WORDS + CONTRAST_WORDS_EN
    private const val TOP_N = 5

    suspend fun discover(
        note: NoteItem, sessions: List<StudySession>, config: LLMConfig, cancelKey: String = ""
    ): DoubtResult {
        val profile = ProfileSnapshotStore.resolve(sessions)
        val baseBundle = PromptBuilder.doubt(note.text, profile)
        val canCloud = LLMConfigService.isFeatureEnabled(config, LLM_FEATURE_DOUBT_DISCOVERY)
        if (!canCloud) {
            var reason = t("疑点发现的云端调用已在详细功能设置中关闭")
            if (!config.enabled) reason = t("云端大模型已关闭")
            else if (!LLMConfigService.ready(config)) reason = t("在线大模型尚未配置好")
            return localFallback(note, sessions, profile, baseBundle, reason)
        }
        val isCancelled = { cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey) }
        val search = WebSearchService.search(note.text.take(80), isCancelled)
        val webContext = WebSearchService.toContext(search)
        val bundle = if (webContext.isNotEmpty()) PromptBuilder.doubt(note.text, profile, webContext) else baseBundle
        val result = CloudLLMService.chat(bundle.messages, config, true, emptyList(), cancelKey)
        if (!result.ok) {
            if (result.cancelled || (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey))) {
                return DoubtResult(
                    ok = false, items = emptyList(), source = "", citation = "", usedDimensions = emptyList(),
                    degraded = false, error = t("请求已取消"), cancelled = true
                )
            }
            return localFallback(note, sessions, profile, baseBundle, result.error)
        }
        val outcome = parseOutcome(result.content, note)
        if (!outcome.valid) {
            return localFallback(note, sessions, profile, baseBundle, t("模型返回内容无法解析或无法定位到原文"))
        }
        val items = outcome.items
        return DoubtResult(
            ok = true, items = items, source = t("云端生成"), citation = bundle.citation,
            usedDimensions = bundle.usedDimensions, degraded = false,
            error = if (items.isEmpty()) t("模型未发现可定位到原文的疑点") else ""
        )
    }

    private data class ParseOutcome(val items: List<DoubtItem>, val valid: Boolean)

    fun parse(raw: String, note: NoteItem): List<DoubtItem> = parseOutcome(raw, note).items

    private fun parseOutcome(raw: String, note: NoteItem): ParseOutcome {
        val cleaned = cleanJson(raw)
        val payload = try {
            JSONObject(cleaned)
        } catch (e: Exception) {
            return ParseOutcome(emptyList(), false)
        }
        val rawItems = payload.optJSONArray("items") ?: return ParseOutcome(emptyList(), false)
        val result = ArrayList<DoubtItem>()
        var index = 0
        var considered = 0
        for (i in 0 until rawItems.length()) {
            if (result.size >= 3) break
            val rawItem = rawItems.optJSONObject(i) ?: continue
            considered++
            val quote = (rawItem.opt("quote") as? String)?.trim() ?: ""
            val reason = (rawItem.opt("reason") as? String)?.trim() ?: ""
            val suggestion = (rawItem.opt("suggestion") as? String)?.trim() ?: ""
            if (quote.length < 2 || !note.text.contains(quote)) continue
            if (reason.isEmpty()) continue
            var dim = (rawItem.opt("dimension") as? String)?.trim() ?: ""
            if (!ProfileDim.all().contains(dim)) dim = ProfileDim.WEAK
            index++
            result.add(
                DoubtItem(
                    id = "doubt-" + System.currentTimeMillis().toString() + "-" + index.toString(),
                    noteId = note.id,
                    quote = quote,
                    reason = reason,
                    dimension = dim,
                    suggestion = suggestion.ifEmpty { t("回到来源位置核对，或请老师同学确认。") }
                )
            )
        }
        // 模型声明了若干疑点但没有任何一条能通过原文逐字校验：视为解析/校验失败，交由端侧降级
        if (considered > 0 && result.isEmpty()) return ParseOutcome(emptyList(), false)
        return ParseOutcome(result, true)
    }

    private fun cleanJson(raw: String): String {
        var text = raw.trim()
        if (text.startsWith("```")) {
            val firstNewline = text.indexOf('\n')
            if (firstNewline >= 0) text = text.substring(firstNewline + 1)
            val fence = text.lastIndexOf("```")
            if (fence >= 0) text = text.substring(0, fence)
        }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start >= 0 && end > start) return text.substring(start, end + 1)
        return text.trim()
    }

    private fun splitSentences(text: String): List<SentenceSpan> {
        val spans = ArrayList<SentenceSpan>()
        val boundaries = "。！？；!?;\n."
        var start = 0
        for (i in text.indices) {
            if (boundaries.contains(text[i])) {
                pushSpan(spans, text, start, i + 1)
                start = i + 1
            }
        }
        if (start < text.length) pushSpan(spans, text, start, text.length)
        return spans
    }

    private fun pushSpan(spans: MutableList<SentenceSpan>, text: String, from: Int, to: Int) {
        var s = from
        var e = to
        while (s < e && text[s].isWhitespace()) s++
        while (e > s && text[e - 1].isWhitespace()) e--
        if (e - s < 2) return
        spans.add(SentenceSpan(text.substring(s, e), s, e))
    }

    private fun containsAny(text: String, words: List<String>): List<String> {
        val hits = ArrayList<String>()
        val lower = text.lowercase()
        for (w in words) {
            if ((text.contains(w) || lower.contains(w.lowercase())) && !hits.contains(w)) hits.add(w)
        }
        return hits
    }

    private fun extractTerms(note: NoteItem): List<String> {
        val terms = ArrayList<String>()
        for (term in NlpService.localTerms(note.text)) {
            if (!terms.contains(term)) terms.add(term)
        }
        for (tag in note.tagList()) {
            if (tag.contains("·")) continue
            if (!terms.contains(tag)) terms.add(tag)
        }
        if (terms.isEmpty()) {
            val matches = Regex("[\\u4e00-\\u9fff]{2,6}|[A-Za-z][A-Za-z0-9_-]{2,}").findAll(note.text)
            for (m in matches) {
                val v = m.value
                if (!terms.contains(v) && terms.size < 8) terms.add(v)
            }
        }
        return terms
    }

    private suspend fun localFallback(
        note: NoteItem, sessions: List<StudySession>, profile: LearnerProfile,
        bundle: PromptBundle, reason: String
    ): DoubtResult {
        val records = ConfirmedNoteStore.all()
        val termFreq = HashMap<String, Int>()
        var noteConfirmed = false
        for (r in records) {
            if (r.noteId == note.id) noteConfirmed = true
            if (r.tags.isEmpty()) continue
            for (raw in r.tags.split(";")) {
                val term = raw.trim()
                if (term.isEmpty() || term.contains("·")) continue
                termFreq[term] = (termFreq[term] ?: 0) + 1
            }
        }
        val schedules = ReviewScheduler.loadAll()
        val weakTerms = ArrayList<WeakTerm>()
        for (s in sessions) {
            for (n in s.notes) {
                val cardId = "card-" + n.id
                val sch = schedules[cardId] ?: continue
                if (sch.lapses <= 0 && sch.ease >= 2.2) continue
                for (tag in n.tagList()) {
                    if (tag.contains("·")) continue
                    val existing = weakTerms.firstOrNull { it.term == tag }
                    if (existing != null) {
                        existing.lapses += sch.lapses
                        existing.lowEase = existing.lowEase || sch.ease < 2.2
                    } else {
                        weakTerms.add(WeakTerm(tag, sch.lapses, sch.ease < 2.2))
                    }
                }
            }
        }
        val terms = extractTerms(note)
        val spans = splitSentences(note.text)
        val candidates = ArrayList<ScoredCandidate>()
        val lowConfidence = note.confidence < 0.75
        val doubtMarked = note.verify == VerifyState.DOUBT
        val corrected = note.hasHistory()
        val noteLevelReasons = ArrayList<String>()
        var noteLevelScore = 0.0
        if (lowConfidence) {
            noteLevelScore += 0.5
            noteLevelReasons.add(t("识别置信度 {0}% 低于 75%（+0.50）", note.confidencePercent().toString()))
        }
        if (doubtMarked) {
            noteLevelScore += 0.45
            noteLevelReasons.add(t("该条已标记为存疑/待确认（+0.45）"))
        }
        if (corrected) {
            noteLevelScore += 0.15
            noteLevelReasons.add(t("该条存在人工修正留痕（+0.15）"))
        }
        var bestSpanIndex = -1
        var bestSpanScore = -1.0
        for (i in spans.indices) {
            val span = spans[i]
            val reasons = ArrayList<String>()
            var score = 0.0
            var hasTerm = false
            var hasWeak = false
            val qHits = containsAny(span.text, ALL_QUESTION_WORDS)
            if (qHits.isNotEmpty()) {
                score += 0.45
                reasons.add(t("疑问词「{0}」（+0.45）", qHits[0]))
            }
            val cHits = containsAny(span.text, ALL_CONTRAST_WORDS)
            if (cHits.isNotEmpty()) {
                score += 0.35
                reasons.add(t("转折/提示词「{0}」（+0.35）", cHits[0]))
            }
            val uHits = containsAny(span.text, ALL_UNCERTAIN_WORDS)
            if (uHits.isNotEmpty()) {
                score += 0.30
                reasons.add(t("不确定表述「{0}」（+0.30）", uHits[0]))
            }
            for (term in terms) {
                if (!span.text.contains(term)) continue
                val freq = termFreq[term] ?: 0
                if (!noteConfirmed || freq <= 1) {
                    var add = 0.30
                    var why = t("术语「{0}」在已确认库出现 {1} 次", term, freq.toString())
                    if (!noteConfirmed) {
                        why += t("且本条尚未确认入库")
                        add += 0.10
                    }
                    score += add
                    reasons.add(why + "（+" + String.format(java.util.Locale.US, "%.2f", add) + "）")
                    hasTerm = true
                }
            }
            for (wt in weakTerms) {
                if (!span.text.contains(wt.term)) continue
                var add = 0.30
                var why = t("关联知识点「{0}」", wt.term)
                if (wt.lapses > 0) {
                    why += t("复习遗忘 {0} 次", wt.lapses.toString())
                    if (wt.lapses > 1) add += 0.10
                } else {
                    why += t("难度因子低于 2.2")
                }
                score += add
                reasons.add(why + "（+" + String.format(java.util.Locale.US, "%.2f", add) + "）")
                hasWeak = true
            }
            if (score > bestSpanScore) {
                bestSpanScore = score
                bestSpanIndex = i
            }
            if (score > 0) {
                candidates.add(ScoredCandidate(span.text, span.start, score, reasons, hasTerm, hasWeak))
            }
        }
        if (noteLevelScore > 0) {
            if (candidates.isNotEmpty() && bestSpanIndex >= 0) {
                val bestQuote = spans[bestSpanIndex].text
                val best = candidates.firstOrNull { it.quote == bestQuote }
                if (best != null) {
                    best.score += noteLevelScore
                    best.reasons.addAll(noteLevelReasons)
                }
            } else if (spans.isNotEmpty()) {
                val span = spans[0]
                candidates.add(
                    ScoredCandidate(span.text, span.start, noteLevelScore, ArrayList(noteLevelReasons), false, false)
                )
            }
        }
        val deduped = ArrayList<ScoredCandidate>()
        for (c in candidates) {
            val existing = deduped.firstOrNull { it.quote == c.quote }
            if (existing != null) {
                existing.score = Math.max(existing.score, c.score)
                for (r in c.reasons) if (!existing.reasons.contains(r)) existing.reasons.add(r)
                existing.hasTerm = existing.hasTerm || c.hasTerm
                existing.hasWeak = existing.hasWeak || c.hasWeak
            } else {
                deduped.add(c)
            }
        }
        deduped.sortWith(compareByDescending<ScoredCandidate> { it.score }.thenBy { it.start })
        val items = ArrayList<DoubtItem>()
        var index = 0
        for (c in deduped) {
            if (items.size >= TOP_N) break
            if (c.quote.length < 2 || !note.text.contains(c.quote)) continue
            index++
            val dim = when {
                c.hasWeak -> ProfileDim.MASTERY
                c.hasTerm -> ProfileDim.TERM
                else -> ProfileDim.WEAK
            }
            var suggestion = t("回到原文标注位置，结合教材/回放录音逐句核对。")
            if (c.hasWeak) suggestion = t("该知识点在复习中反复遗忘，建议回看原文后重做对应复习卡。")
            else if (c.hasTerm) suggestion = t("核对术语写法与含义，确认无误后再入库，避免错误进入画像。")
            items.add(
                DoubtItem(
                    id = "local-" + System.currentTimeMillis().toString() + "-" + index.toString(),
                    noteId = note.id,
                    quote = c.quote,
                    reason = t("命中信号：") + c.reasons.joinToString(t("；")) + t("；综合得分 ") +
                        String.format(java.util.Locale.US, "%.2f", c.score) + t("（端侧规则与学习统计）"),
                    dimension = dim,
                    suggestion = suggestion
                )
            )
        }
        val localDims = bundle.usedDimensions.toMutableList()
        if (!localDims.contains(ProfileDim.MASTERY)) localDims.add(ProfileDim.MASTERY)
        return DoubtResult(
            ok = true, items = items, source = t("端侧规则与学习统计"),
            citation = PromptBuilder.citation(localDims), usedDimensions = localDims, degraded = true,
            error = t("云端未参与：") + reason + t("。以下为端侧多信号加权结果（非 AI 语义推断），") +
                (if (items.isEmpty()) t("未命中可定位的疑点信号。") else t("请核对后逐条采纳或忽略。"))
        )
    }

    private suspend fun restoreAdoptStores(noteId: String, prevConfirmed: ConfirmedRecord?, prevMaterial: MaterialBackup?) {
        try {
            if (prevConfirmed != null) ConfirmedNoteStore.restore(prevConfirmed)
            else ConfirmedNoteStore.remove(noteId)
        } catch (e: Exception) {
        }
        if (prevMaterial != null) {
            try {
                MaterialStore.restoreSnapshot(noteId, prevMaterial)
            } catch (e: Exception) {
            }
        }
    }

    suspend fun apply(item: DoubtItem, adopt: Boolean, sessions: List<StudySession>): Boolean {
        var target: NoteItem? = null
        for (session in sessions) {
            for (note in session.notes) {
                if (note.id == item.noteId) {
                    target = note
                    break
                }
            }
            if (target != null) break
        }
        val note = target ?: return false
        val prevVerify = note.verify
        val prevDoubtAdopted = note.doubtAdopted
        val prevHistory = note.editHistory
        var prevConfirmed: ConfirmedRecord? = null
        var prevMaterial: MaterialBackup? = null
        var removedConfirmed = false
        var removedMaterial = false
        if (adopt) {
            if (note.verify == VerifyState.CONFIRMED || note.verify == VerifyState.CORRECTED) {
                prevConfirmed = ConfirmedNoteStore.get(note.id)
                prevMaterial = MaterialStore.snapshot(note.id)
                val confirmedRemoved = ConfirmedNoteStore.remove(note.id)
                if (!confirmedRemoved) {
                    restoreAdoptStores(note.id, prevConfirmed, prevMaterial)
                    return false
                }
                removedConfirmed = true
                val materialRemoved = MaterialStore.remove(note.id)
                if (!materialRemoved) {
                    restoreAdoptStores(note.id, prevConfirmed, prevMaterial)
                    return false
                }
                removedMaterial = true
            }
            note.verify = VerifyState.DOUBT
            note.doubtAdopted = true
            val line = t("【AI 疑点 · 用户采纳】") + "\"" + item.quote + "\" → " + item.reason
            note.editHistory = if (note.editHistory.isNotEmpty()) note.editHistory + "\n" + line else line
            val saved = StorageService.saveSessionsChecked(sessions)
            if (!saved) {
                note.verify = prevVerify
                note.doubtAdopted = prevDoubtAdopted
                note.editHistory = prevHistory
                if (removedConfirmed || removedMaterial) {
                    restoreAdoptStores(note.id, prevConfirmed, prevMaterial)
                }
                return false
            }
        }
        val feedbackOk = LearnerProfileStore.recordFeedback(item.dimension, adopt)
        if (!feedbackOk) {
            if (adopt) {
                note.verify = prevVerify
                note.doubtAdopted = prevDoubtAdopted
                note.editHistory = prevHistory
                if (removedConfirmed || removedMaterial) {
                    restoreAdoptStores(note.id, prevConfirmed, prevMaterial)
                }
                StorageService.saveSessionsChecked(sessions)
            }
            return false
        }
        return true
    }
}
