package com.flownote.learning.model

import com.flownote.learning.R

object AIService {
    /**
     * 静默补齐术语标签：只处理还没有标签的笔记，最多分析 30 条。
     * 返回补齐后的新列表（原列表不变），未补齐的笔记原样返回。
     */
    suspend fun enrichTags(notes: List<NoteItem>, referenceTimestamp: Long? = null): List<NoteItem> {
        val result = ArrayList<NoteItem>(notes.size)
        var attempted = 0
        var stopped = false
        for (note in notes) {
            if (stopped || note.hasTags() || attempted >= 30) {
                result.add(note)
                continue
            }
            attempted++
            val analysis = NlpService.analyze(note.text, referenceTimestamp)
            if (!analysis.ok) {
                result.add(note)
                if (!NlpService.isAvailable()) stopped = true
                continue
            }
            val terms = analysis.terms
            result.add(if (terms.isNotEmpty()) note.copy(tags = terms.joinToString(TAG_SEP)) else note)
        }
        return result
    }

    /** 只有已核对 / 已修正（入库）的笔记才会生成知识点卡；待确认与未核对笔记不生成卡片。 */
    fun isKnowledgeEligible(note: NoteItem): Boolean =
        note.verify == VerifyState.CONFIRMED || note.verify == VerifyState.CORRECTED

    /** 从已入库笔记生成知识点卡（错题卡由真实错误事件单独生成，见 ReviewCardStore）。 */
    fun generateReviewCards(notes: List<NoteItem>): List<ReviewCard> {
        val map = LinkedHashMap<String, ReviewCard>()
        for (note in notes) {
            for (card in generateKnowledgeCards(note)) map[card.id] = card
        }
        return map.values.toList()
    }

    /**
     * 将一条已入库笔记拆成 1～N 张原子知识点卡（按句子/分号/换行拆分，最多 4 张），
     * 并按知识点类型生成题型：定义解释、过程说明、对比辨析、术语挖空、复述解释。
     */
    fun generateKnowledgeCards(note: NoteItem, now: Long = System.currentTimeMillis()): List<ReviewCard> {
        if (!isKnowledgeEligible(note)) return emptyList()
        val fullText = note.text.trim()
        if (fullText.isEmpty()) return emptyList()
        val points = splitPoints(fullText)
        val multi = points.size > 1
        val result = ArrayList<ReviewCard>()
        for ((index, point) in points.withIndex()) {
            val id = if (index == 0) "card-${note.id}" else "card-${note.id}-${index + 1}"
            val spec = makeQuestion(point, note, multi)
            val card = ReviewCard(
                id = id,
                question = spec.first,
                answer = if (multi) point else fullText,
                sourceNoteId = note.id,
                sourceRef = note.sourceRef,
                kind = CardKind.REVIEW,
                questionType = spec.second,
                contentHash = RelayService.checksumOf(point + "|" + note.tags),
                createdAt = now
            )
            result.add(card)
        }
        return result
    }

    /** 错题重练题目：在原子知识点题目基础上加上错题重练标识，由错题卡记录错误次数与错因。 */
    fun makeMistakeQuestion(baseQuestion: String): String = t(R.string.ai_mistake_redo) + baseQuestion

    private fun splitPoints(text: String): List<String> {
        val parts = ArrayList<String>()
        val sb = StringBuilder()
        for (ch in text) {
            sb.append(ch)
            if (ch == '。' || ch == '！' || ch == '？' || ch == '；' || ch == '!' || ch == '?' || ch == ';' || ch == '\n') {
                val p = sb.toString().trim()
                if (p.isNotEmpty()) parts.add(p)
                sb.setLength(0)
            }
        }
        val tail = sb.toString().trim()
        if (tail.isNotEmpty()) parts.add(tail)
        if (parts.isEmpty()) return listOf(text)
        val merged = ArrayList<String>()
        for (p in parts) {
            if (p.length < 6 && merged.isNotEmpty()) {
                merged[merged.size - 1] = merged[merged.size - 1] + p
            } else {
                merged.add(p)
            }
        }
        if (merged.size <= 1) return listOf(text)
        if (merged.size > 4) {
            val head = merged.take(3)
            val rest = merged.drop(3).joinToString("")
            return head + rest
        }
        return merged
    }

    private fun makeQuestion(point: String, note: NoteItem, multi: Boolean): Pair<String, String> {
        val allTerms = ArrayList<String>()
        for (tag in note.tagList()) {
            if (!tag.contains("·") && !allTerms.contains(tag) && allTerms.size < 3) allTerms.add(tag)
        }
        val terms = if (multi) allTerms.filter { point.contains(it, ignoreCase = true) }.take(3) else allTerms
        if (terms.size >= 2) {
            val cloze = makeCloze(point, terms)
            if (cloze.isNotEmpty()) return cloze to "cloze"
            return t(R.string.ai_please_compare_the_meaning_role_and, terms[0], terms[1]) to "compare"
        }
        if (terms.size == 1) {
            val term = terms[0]
            return when {
                isDefinitionSentence(point) -> t(R.string.ai_please_explain_the_meaning_of_0, term) to "definition"
                isProcessSentence(point) -> t(R.string.ai_briefly_describe_the_steps_or_process, term) to "process"
                else -> t(R.string.ai_please_explain_the_role_of_in_this, term) to "function"
            }
        }
        return fallbackQuestion(point) to "fallback"
    }

    private fun isProcessSentence(text: String): Boolean {
        val lower = text.lowercase()
        val zh = listOf("步骤", "过程", "流程", "算法", "公式", "方程", "方法", "首先", "然后", "接着", "最后", "遍历", "更新", "实现")
        if (zh.any { text.contains(it) }) return true
        val en = listOf("step", "process", "algorithm", "formula", "method", "procedure", "update", "iterate")
        return en.any { lower.contains(it) }
    }

    private fun isDefinitionSentence(text: String): Boolean {
        val lower = text.lowercase()
        return text.contains("是指") || text.contains("定义") ||
            lower.contains("refers to") || lower.contains("is defined as") ||
            lower.contains("defined as") || lower.contains(" means ") ||
            lower.contains("definition")
    }

    private fun stripDefinitionMarker(text: String): String {
        var out = text.replace("是指", "")
        val lower = out.lowercase()
        val markers = listOf(" refers to", " is defined as", " defined as", " means")
        for (marker in markers) {
            val pos = lower.indexOf(marker)
            if (pos >= 0) {
                val start = pos.coerceIn(0, out.length)
                val end = (pos + marker.length).coerceIn(start, out.length)
                out = out.substring(0, start) + out.substring(end)
                break
            }
        }
        return out.trim()
    }

    private fun makeCloze(text: String, terms: List<String>): String {
        val ordered = terms.sortedByDescending { it.length }
        var blanked = text
        var replaced = 0
        for (term in ordered) {
            val pos = blanked.indexOf(term, ignoreCase = true)
            if (pos >= 0) {
                val end = (pos + term.length).coerceAtMost(blanked.length)
                blanked = blanked.substring(0, pos) + "「____」" + blanked.substring(end)
                replaced++
                if (replaced >= 2) break
            }
        }
        if (replaced < 2) return ""
        if (blanked.length > 120) blanked = blanked.take(120) + "…"
        return t(R.string.ai_please_fill_in_the_missing_terms_in) + blanked
    }

    private fun fallbackQuestion(text: String): String {
        var first = text
        val separators = listOf("。", "，", "；", ".", ",", ";", " ", "\n")
        for (sep in separators) {
            val pos = text.indexOf(sep)
            if (pos > 4) {
                first = text.substring(0, pos)
                break
            }
        }
        if (isDefinitionSentence(first)) {
            return t(R.string.ai_please_briefly_describe_the_meaning_of_0, stripDefinitionMarker(first))
        }
        return t(R.string.ai_please_retell_and_explain) + first
    }
}
