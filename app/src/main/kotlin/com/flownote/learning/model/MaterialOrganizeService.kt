package com.flownote.learning.model

import com.flownote.learning.R
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.math.sqrt

private data class DocVec(
    val index: Int,
    val item: MaterialItem,
    val tokens: List<String>,
    val weights: Map<String, Double>,
    val keywords: List<String>,
    val norm: Double
)

private data class KeyWeight(val key: String, val weight: Double)

private data class SentenceScore(val text: String, val index: Int, val score: Double)

object MaterialOrganizeService {
    private const val KEY_TOP_N = 5
    private const val CLUSTER_COSINE = 0.20
    private const val CLUSTER_JACCARD = 0.30
    private const val DUP_COSINE = 0.68
    private const val DUP_JACCARD = 0.60

    private fun maxCategoryNameLength(): Int = if (LanguageDirective.useChineseBase()) 10 else 40

    suspend fun organize(
        materials: List<MaterialItem>, sessions: List<StudySession>,
        config: LLMConfig, cancelKey: String = ""
    ): OrganizeResult {
        val empty = emptyOrganizeResult()
        if (materials.isEmpty()) {
            return empty.copy(error = t(R.string.materialorganize_the_library_is_empty_add_materials))
        }
        val profile = ProfileSnapshotStore.resolve(sessions)
        val dims = listOf(ProfileDim.VARK, ProfileDim.COURSE, ProfileDim.TERM, ProfileDim.SCENE, ProfileDim.MATERIAL)
        val citation = PromptBuilder.citation(dims)
        val materialsText = describeMaterials(materials)
        val canCloud = LLMConfigService.isFeatureEnabled(config, LLM_FEATURE_MATERIAL_ORGANIZE)
        if (!canCloud) {
            var reason = t(R.string.materialorganize_cloud_call_for_material_organizing)
            if (!config.enabled) reason = t(R.string.doubtdiscovery_cloud_llm_is_off)
            else if (!LLMConfigService.ready(config)) reason = t(R.string.doubtdiscovery_online_llm_is_not_configured_yet)
            return localFallback(materials, profile, citation, dims, reason, "")
        }
        val query = buildQuery(materials, profile)
        val isCancelled = { cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey) }
        val search = WebSearchService.search(query, isCancelled)
        if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
            return emptyOrganizeResult().copy(
                error = t(R.string.cloudllm_request_cancelled),
                cancelled = true
            )
        }
        val webContext = WebSearchService.toContext(search)
        val bundle = PromptBuilder.organize(materialsText, webContext, profile)
        val result = CloudLLMService.chat(bundle.messages, config, true, emptyList(), cancelKey)
        if (cancelKey.isNotEmpty() &&
            (CloudLLMService.isCancelled(cancelKey) || result.cancelled ||
                (!result.ok && result.error == t(R.string.cloudllm_request_cancelled)))
        ) {
            return emptyOrganizeResult().copy(
                error = t(R.string.cloudllm_request_cancelled),
                cancelled = true
            )
        }
        if (!result.ok) {
            return localFallback(materials, profile, citation, dims, result.error, search.reason)
        }
        val parsed = parse(result.content, materials, citation, bundle.usedDimensions)
        if (!parsed.ok) {
            return localFallback(materials, profile, citation, dims, t(R.string.materialorganize_model_response_could_not_be_parsed), search.reason)
        }
        val validCategorized = parsed.categories.count { !MaterialBuiltinCategory.isUncategorized(it.name) && it.itemIds.isNotEmpty() }
        if (validCategorized == 0 && materials.isNotEmpty()) {
            return localFallback(materials, profile, citation, dims, t(R.string.materialorganize_model_response_could_not_be_parsed), search.reason)
        }
        // 归因以模型返回的 webUsed/sources 为准，并限定为本次实际检索命中的来源，避免“检索成功=已引用”。
        val modelUsedWeb = parseModelWebUsed(result.content)
        val modelSources = parseModelSources(result.content)
        val knownSources = HashMap<String, String>()
        for (hit in search.hits) {
            val title = hit.title.trim()
            val url = hit.url.trim()
            if (title.isNotEmpty()) knownSources[title] = title
            if (url.isNotEmpty()) knownSources[url] = if (title.isNotEmpty()) title else url
        }
        val webUsed = modelUsedWeb && search.ok && search.hits.isNotEmpty()
        val webSources = ArrayList<String>()
        if (webUsed) {
            for (s in modelSources) {
                val normalized = knownSources[s]
                if (normalized != null && !webSources.contains(normalized)) webSources.add(normalized)
            }
        }
        return parsed.copy(webUsed = webUsed, webSources = webSources)
    }

    private fun parseModelWebUsed(raw: String): Boolean =
        parseJsonObject(cleanJson(raw))?.boolean("webUsed", false) ?: false

    private fun parseModelSources(raw: String): List<String> {
        val arr = parseJsonObject(cleanJson(raw))?.array("sources") ?: return emptyList()
        val out = ArrayList<String>()
        for (s in arr.strings()) {
            val trimmed = s.trim()
            if (trimmed.isNotEmpty()) out.add(trimmed)
        }
        return out
    }

    private fun describeMaterials(materials: List<MaterialItem>): String = buildString {
        val zh = LanguageDirective.useChineseBase()
        var i = 0
        for (m in materials) {
            i++
            if (i > 20) {
                append(if (zh) "…（其余资料已省略以控制长度）\n" else "…(remaining materials omitted to control length)\n")
                break
            }
            val excerpt = if (m.content.length > 80) m.content.take(80) else m.content
            val lang = MaterialLang.label(m.lang)
            if (zh) {
                append("- id=").append(m.id).append(" | 标题：").append(m.title)
                    .append(" | 课程：").append(if (m.course.isNotEmpty()) m.course else "未填")
                    .append(" | 场景：").append(if (m.scene == "after_class") "课下" else "课堂")
                    .append(" | 语言：").append(lang)
                    .append(" | 摘录：").append(excerpt).append("\n")
            } else {
                append("- id=").append(m.id).append(" | title: ").append(m.title)
                    .append(" | course: ").append(if (m.course.isNotEmpty()) m.course else "not set")
                    .append(" | scene: ").append(if (m.scene == "after_class") "after class" else "in class")
                    .append(" | language: ").append(lang)
                    .append(" | excerpt: ").append(excerpt).append("\n")
            }
        }
    }

    private fun buildQuery(materials: List<MaterialItem>, profile: LearnerProfile): String {
        val parts = ArrayList<String>()
        for (m in materials) {
            if (parts.size >= 4) break
            if (m.title.isNotEmpty()) parts.add(m.title)
        }
        for (d in profile.dimensions) {
            if (d.key == ProfileDim.COURSE && d.slices.isNotEmpty()) {
                parts.add(d.slices[0].label)
                break
            }
        }
        return parts.joinToString(" ")
    }

    fun parse(raw: String, materials: List<MaterialItem>, citation: String, dims: List<String>): OrganizeResult {
        val cleaned = cleanJson(raw)
        val payload = parseJsonObject(cleaned)
        if (payload == null) {
            return fillUncategorized(
                emptyOrganizeResult().copy(
                    ok = false,
                    degraded = true,
                    source = t(R.string.materialorganize_on_device_keyword_clustering_extractive),
                    error = t(R.string.materialorganize_model_response_is_not_valid_json_fell)
                ),
                materials
            )
        }
        val categories = ArrayList<MaterialCategory>()
        val foreignNotes = ArrayList<String>()
        val knownIds = materials.map { it.id }
        val used = ArrayList<String>()
        var count = 0
        for (c in payload.array("categories")?.objects().orEmpty()) {
            if (count >= 6) break
            val name = c.stringStrictOrNull("name")?.trim() ?: ""
            if (name.isEmpty()) continue
            val ids = ArrayList<String>()
            for (id in c.array("itemIds")?.strings().orEmpty()) {
                if (knownIds.contains(id) && !used.contains(id) && !ids.contains(id)) {
                    ids.add(id)
                    used.add(id)
                }
            }
            if (ids.isEmpty()) continue
            val reason = c.stringStrictOrNull("reason")?.trim() ?: ""
            val maxNameLen = maxCategoryNameLength()
            categories.add(
                MaterialCategory(
                    name = if (name.length > maxNameLen) name.take(maxNameLen) else name,
                    itemIds = ids,
                    reason = reason.ifEmpty { t(R.string.materialorganize_organized_by_cloud_according_to_profile) }
                )
            )
            count++
        }
        val rawForeign = payload.array("foreign")
        if (rawForeign != null) {
            val foreignAllowed = materials.filter { MaterialLang.isForeign(it.lang) }.map { it.id }.toSet()
            val seenForeign = HashSet<String>()
            for (f in rawForeign.objects()) {
                if (foreignNotes.size >= 6) break
                val id = f.stringStrictOrNull("itemId") ?: continue
                // 仅接受确实标记为外文的资料，且同一资料只生成一次摘要。
                if (!knownIds.contains(id) || id !in foreignAllowed || !seenForeign.add(id)) continue
                val zh = f.stringStrictOrNull("zhSummary")?.trim() ?: ""
                if (zh.isEmpty()) continue
                var line = t(R.string.materialorganize_foreign_material_summary_cloud_generated) + id + t(R.string.punct_colon) + (if (zh.length > 160) zh.take(160) else zh)
                val rawTerms = f.array("terms")
                if (rawTerms != null) {
                    val pairs = ArrayList<String>()
                    var termIdx = 0
                    for (term in rawTerms.objects()) {
                        if (termIdx >= 3) break
                        val en = term.stringStrictOrNull("en")?.trim() ?: ""
                        val cn = term.stringStrictOrNull("zh")?.trim() ?: ""
                        if (en.isNotEmpty() && cn.isNotEmpty()) {
                            pairs.add("$en → $cn")
                            termIdx++
                        }
                    }
                    if (pairs.isNotEmpty()) line += "\n" + t(R.string.materialorganize_terminology) + pairs.joinToString(t(R.string.doubtdiscovery_k370f31))
                }
                foreignNotes.add(line)
            }
        }
        return fillUncategorized(
            emptyOrganizeResult().copy(
                ok = true,
                source = t(R.string.doubtdiscovery_cloud_generated),
                citation = citation,
                usedDimensions = dims,
                categories = categories,
                foreignNotes = foreignNotes
            ),
            materials
        )
    }

    private fun fillUncategorized(result: OrganizeResult, materials: List<MaterialItem>): OrganizeResult {
        val used = HashSet<String>()
        for (c in result.categories) used.addAll(c.itemIds)
        val rest = materials.map { it.id }.filter { !used.contains(it) }
        if (rest.isEmpty()) return result
        return result.copy(
            categories = result.categories + MaterialCategory(
                name = MaterialBuiltinCategory.UNCATEGORIZED,
                itemIds = rest,
                reason = t(R.string.materialorganize_model_did_not_categorize_it_or_returned)
            )
        )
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

    private fun termCounts(tokens: List<String>): Map<String, Int> {
        val counts = LinkedHashMap<String, Int>()
        for (t in tokens) counts[t] = (counts[t] ?: 0) + 1
        return counts
    }

    private fun buildDocVecs(materials: List<MaterialItem>, tokensList: List<List<String>>): List<DocVec> {
        val n = materials.size
        val df = HashMap<String, Int>()
        val countsList = ArrayList<Map<String, Int>>()
        for (i in 0 until n) {
            val counts = termCounts(tokensList[i])
            countsList.add(counts)
            for (key in counts.keys) df[key] = (df[key] ?: 0) + 1
        }
        val docs = ArrayList<DocVec>()
        for (i in 0 until n) {
            val tokens = tokensList[i]
            val total = if (tokens.isNotEmpty()) tokens.size else 1
            val counts = countsList[i]
            val weights = LinkedHashMap<String, Double>()
            val pairs = ArrayList<KeyWeight>()
            var normSq = 0.0
            for ((key, count) in counts) {
                val d = df[key] ?: 1
                val idf = ln((n + 1).toDouble() / (d + 1)) + 1
                val tf = count.toDouble() / total
                val w = tf * idf
                weights[key] = w
                normSq += w * w
                pairs.add(KeyWeight(key, w))
            }
            pairs.sortWith(compareByDescending<KeyWeight> { it.weight }.thenBy { it.key.length })
            val keywords = pairs.take(KEY_TOP_N).map { it.key }
            docs.add(DocVec(i, materials[i], tokens, weights, keywords, sqrt(normSq)))
        }
        return docs
    }

    private fun cosine(a: DocVec, b: DocVec): Double {
        if (a.norm <= 0 || b.norm <= 0) return 0.0
        var dot = 0.0
        for ((key, aw) in a.weights) {
            val bw = b.weights[key]
            if (bw != null) dot += aw * bw
        }
        return dot / (a.norm * b.norm)
    }

    private fun jaccard(a: DocVec, b: DocVec): Double {
        if (a.tokens.isEmpty() || b.tokens.isEmpty()) return 0.0
        val setA = a.tokens.toSet()
        val setB = b.tokens.toSet()
        val inter = setA.count { setB.contains(it) }
        val union = setA.size + setB.size - inter
        return if (union > 0) inter.toDouble() / union else 0.0
    }

    private fun findRoot(parent: IntArray, x: Int): Int {
        var cur = x
        while (parent[cur] != cur) {
            parent[cur] = parent[parent[cur]]
            cur = parent[cur]
        }
        return cur
    }

    private fun union(parent: IntArray, a: Int, b: Int) {
        val ra = findRoot(parent, a)
        val rb = findRoot(parent, b)
        if (ra != rb) parent[rb] = ra
    }

    private fun clusterKeyword(docs: List<DocVec>, members: List<Int>): String {
        val sum = HashMap<String, Double>()
        for (idx in members) {
            for ((key, w) in docs[idx].weights) sum[key] = (sum[key] ?: 0.0) + w
        }
        val pairs = sum.map { KeyWeight(it.key, it.value) }
            .sortedWith(compareByDescending<KeyWeight> { it.weight }.thenBy { it.key.length })
        return pairs.firstOrNull()?.key ?: ""
    }

    private fun splitSentences(text: String): List<String> {
        val result = ArrayList<String>()
        val boundaries = "。！？；!?;\n"
        var start = 0
        for (i in text.indices) {
            if (boundaries.contains(text[i])) {
                val seg = text.substring(start, i + 1).trim()
                if (seg.length >= 2) result.add(seg)
                start = i + 1
            }
        }
        val tail = text.substring(start).trim()
        if (tail.length >= 2) result.add(tail)
        return result
    }

    private fun extractiveSummary(doc: DocVec): String {
        val content = doc.item.content.trim()
        if (content.length < 120) return ""
        val sentences = splitSentences(content)
        if (sentences.isEmpty()) return ""
        val scored = ArrayList<SentenceScore>()
        for (i in sentences.indices) {
            val s = sentences[i]
            val lower = s.lowercase()
            var kwScore = 0.0
            for ((key, w) in doc.weights) {
                if (lower.contains(key.lowercase())) kwScore += w
            }
            var score = kwScore
            if (i == 0) score += kwScore * 0.30 + 0.10
            if (i == sentences.size - 1) score += kwScore * 0.15 + 0.05
            scored.add(SentenceScore(s, i, score))
        }
        val sorted = scored.sortedWith(compareByDescending<SentenceScore> { it.score }.thenBy { it.index })
        val want = if (sentences.size >= 3) 3 else sentences.size
        val picked = sorted.take(want).sortedBy { it.index }
        return picked.joinToString("") { it.text }
    }

    private suspend fun localFallback(
        materials: List<MaterialItem>, profile: LearnerProfile, citation: String,
        dims: List<String>, reason: String, webReason: String
    ): OrganizeResult {
        val categories = ArrayList<MaterialCategory>()
        val duplicateHints = ArrayList<String>()
        val summaries = ArrayList<String>()
        val foreignNotes = ArrayList<String>()
        val tokensList = ArrayList<List<String>>()
        var nlpUsed = false
        for (m in materials) {
            val tr = NlpService.tokens(m.title + " " + m.content)
            if (tr.ok) nlpUsed = true
            tokensList.add(tr.tokens)
        }
        val docs = buildDocVecs(materials, tokensList)
        val n = docs.size
        val parent = IntArray(n) { it }
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val cos = cosine(docs[i], docs[j])
                val jac = jaccard(docs[i], docs[j])
                if (cos >= CLUSTER_COSINE || jac >= CLUSTER_JACCARD) union(parent, i, j)
            }
        }
        val groupMap = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until n) {
            val root = findRoot(parent, i)
            groupMap.getOrPut(root) { ArrayList() }.add(i)
        }
        val groups = groupMap.values.sortedByDescending { it.size }

        val usedNames = ArrayList<String>()
        val overflowIds = ArrayList<String>()
        for (members in groups) {
            val ids = members.map { docs[it].item.id }
            val validIds = ArrayList<String>()
            for (id in ids) if (materials.any { it.id == id }) validIds.add(id)
            if (validIds.isEmpty()) continue
            if (categories.size >= 6) {
                overflowIds.addAll(validIds)
                continue
            }
            val kw = clusterKeyword(docs, members)
            var baseName = kw
            if (baseName.isEmpty()) {
                val first = docs[members[0]].item
                baseName = if (first.course.trim().isNotEmpty()) first.course.trim() else t(R.string.materialorganize_material_topic)
            }
            val maxCatLen = maxCategoryNameLength()
            var name = if (baseName.length > maxCatLen) baseName.take(maxCatLen) else baseName
            var suffix = 2
            while (usedNames.contains(name)) {
                val tail = "·" + suffix.toString()
                val keep = maxOf(1, maxCatLen - tail.length)
                name = (if (baseName.length > keep) baseName.take(keep) else baseName) + tail
                suffix++
            }
            usedNames.add(name)
            val kwPrefix = t(R.string.materialorganize_on_device_keyword_clustering_keywords)
            val kwJoin = docs[members[0]].keywords.joinToString(t(R.string.edgeskill_k641e74))
            var catReason = kwPrefix + (if (kwJoin.isNotEmpty()) kwJoin else t(R.string.edgeskill_none)) + closingPunctuationFor(kwPrefix)
            catReason = if (members.size > 1) {
                catReason + t(R.string.materialorganize_materials_in_cluster_with_tf_idf_cosine,
                    members.size.toString(), CLUSTER_COSINE.toString(), CLUSTER_JACCARD.toString()
                )
            } else {
                catReason + t(R.string.materialorganize_no_similar_materials_found_forming)
            }
            categories.add(MaterialCategory(name, validIds, catReason))
        }
        val otherName = MaterialBuiltinCategory.OTHER
        if (overflowIds.isNotEmpty()) {
            val existingIndex = categories.indexOfFirst { it.name == otherName }
            var merged = false
            if (existingIndex >= 0) {
                val existing = categories[existingIndex]
                categories[existingIndex] = existing.copy(
                    itemIds = existing.itemIds + overflowIds.filter { !existing.itemIds.contains(it) }
                )
                merged = true
            }
            if (!merged && categories.size < 6) {
                categories.add(
                    MaterialCategory(
                        otherName, overflowIds,
                        t(R.string.materialorganize_exceeds_the_category_limit_merged_into)
                    )
                )
                merged = true
            }
            if (!merged && categories.isNotEmpty()) {
                val lastIndex = categories.size - 1
                val last = categories[lastIndex]
                categories[lastIndex] = last.copy(
                    itemIds = last.itemIds + overflowIds.filter { !last.itemIds.contains(it) },
                    reason = last.reason + t(R.string.materialorganize_additional_materials_over_the_limit)
                )
            }
        }

        for (i in 0 until n) {
            if (duplicateHints.size >= 6) break
            for (j in i + 1 until n) {
                if (duplicateHints.size >= 6) break
                val cos = cosine(docs[i], docs[j])
                val jac = jaccard(docs[i], docs[j])
                val sameTitle = docs[i].item.title.trim().isNotEmpty() &&
                    docs[i].item.title.trim() == docs[j].item.title.trim()
                if (sameTitle || cos >= DUP_COSINE || jac >= DUP_JACCARD) {
                    val pct = (maxOf(cos, jac) * 100).roundToLong()
                    val a = docs[i].item
                    val b = docs[j].item
                    duplicateHints.add(
                        t(R.string.materialorganize_suspected_duplicate) +
                            (if (a.title.length > 14) a.title.take(14) + "…" else a.title) + t(R.string.materialorganize_and) +
                            (if (b.title.length > 14) b.title.take(14) + "…" else b.title) +
                            t(R.string.materialorganize_similarity_about) + pct.toString() + "%" +
                            (if (sameTitle) t(R.string.materialorganize_same_title) else "") + t(R.string.materialorganize_please_check_whether_they_are_duplicates)
                    )
                }
            }
        }

        for (d in docs) {
            if (summaries.size >= 8) break
            val summary = extractiveSummary(d)
            if (summary.isNotEmpty()) {
                val title = if (d.item.title.length > 16) d.item.title.take(16) + "…" else d.item.title
                val sumPrefix = t(R.string.materialorganize_long_text_extractive_summary)
                summaries.add(sumPrefix + title + closingPunctuationFor(sumPrefix) + summary)
            }
        }

        val foreignIds = materials.filter { MaterialLang.isForeign(it.lang) }.map { it.id }
        if (foreignIds.isNotEmpty()) {
            foreignNotes.add(
                t(R.string.materialorganize_detected_foreign_materials_id_on_device,
                    foreignIds.size.toString(), foreignIds.joinToString(t(R.string.edgeskill_k641e74))
                )
            )
        }
        return fillUncategorized(
            emptyOrganizeResult().copy(
                ok = true,
                source = t(R.string.materialorganize_on_device_keyword_clustering_extractive),
                degraded = true,
                citation = citation,
                usedDimensions = dims,
                webUsed = false,
                categories = categories,
                duplicateHints = duplicateHints,
                summaries = summaries,
                foreignNotes = foreignNotes,
                error = t(R.string.doubtdiscovery_cloud_not_involved) + reason + t(R.string.materialorganize_the_following_use_on_device) +
                    (if (nlpUsed) t(R.string.materialorganize_model_tokenization) else t(R.string.materialorganize_rule_based_tokenization_with_stop_word)) +
                    t(R.string.materialorganize_u0020plus_tf_idf_keyword_clustering)
            ),
            materials
        )
    }
}
