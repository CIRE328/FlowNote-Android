package com.flownote.learning.model

import org.json.JSONObject
import java.util.Locale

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

    private fun maxCategoryNameLength(): Int = if (currentLanguage() == LANG_EN) 40 else 10

    suspend fun organize(
        materials: List<MaterialItem>, sessions: List<StudySession>,
        config: LLMConfig, cancelKey: String = ""
    ): OrganizeResult {
        val empty = emptyOrganizeResult()
        if (materials.isEmpty()) {
            empty.error = t("资料库为空，请先添加资料")
            return empty
        }
        val profile = ProfileSnapshotStore.resolve(sessions)
        val dims = listOf(ProfileDim.VARK, ProfileDim.COURSE, ProfileDim.TERM, ProfileDim.SCENE, ProfileDim.MATERIAL)
        val citation = PromptBuilder.citation(dims)
        val materialsText = describeMaterials(materials)
        val canCloud = LLMConfigService.isFeatureEnabled(config, LLM_FEATURE_MATERIAL_ORGANIZE)
        if (!canCloud) {
            var reason = t("资料整理的云端调用已在详细功能设置中关闭")
            if (!config.enabled) reason = t("云端大模型已关闭")
            else if (!LLMConfigService.ready(config)) reason = t("在线大模型尚未配置好")
            return localFallback(materials, profile, citation, dims, reason, "")
        }
        val query = buildQuery(materials, profile)
        val isCancelled = { cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey) }
        val search = WebSearchService.search(query, isCancelled)
        if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
            val canceled = emptyOrganizeResult()
            canceled.error = t("请求已取消")
            canceled.cancelled = true
            return canceled
        }
        val webContext = WebSearchService.toContext(search)
        val bundle = PromptBuilder.organize(materialsText, webContext, profile)
        val result = CloudLLMService.chat(bundle.messages, config, true, emptyList(), cancelKey)
        if (cancelKey.isNotEmpty() &&
            (CloudLLMService.isCancelled(cancelKey) || result.cancelled ||
                (!result.ok && result.error == t("请求已取消")))
        ) {
            val canceled = emptyOrganizeResult()
            canceled.error = t("请求已取消")
            canceled.cancelled = true
            return canceled
        }
        if (!result.ok) {
            return localFallback(materials, profile, citation, dims, result.error, search.reason)
        }
        val parsed = parse(result.content, materials, citation, bundle.usedDimensions)
        if (!parsed.ok) {
            return localFallback(materials, profile, citation, dims, t("模型返回内容无法解析"), search.reason)
        }
        val validCategorized = parsed.categories.count { it.name != "未分类" && it.itemIds.isNotEmpty() }
        if (validCategorized == 0 && materials.isNotEmpty()) {
            return localFallback(materials, profile, citation, dims, t("模型返回内容无法解析"), search.reason)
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
        parsed.webUsed = modelUsedWeb && search.ok && search.hits.isNotEmpty()
        parsed.webSources = ArrayList()
        if (parsed.webUsed) {
            for (s in modelSources) {
                val normalized = knownSources[s]
                if (normalized != null && !parsed.webSources.contains(normalized)) parsed.webSources.add(normalized)
            }
        }
        return parsed
    }

    private fun parseModelWebUsed(raw: String): Boolean {
        return try {
            JSONObject(cleanJson(raw)).optBoolean("webUsed", false)
        } catch (e: Exception) {
            false
        }
    }

    private fun parseModelSources(raw: String): List<String> {
        return try {
            val arr = JSONObject(cleanJson(raw)).optJSONArray("sources") ?: return emptyList()
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val s = (arr.opt(i) as? String)?.trim() ?: continue
                if (s.isNotEmpty()) out.add(s)
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun describeMaterials(materials: List<MaterialItem>): String {
        val sb = StringBuilder()
        var i = 0
        for (m in materials) {
            i++
            if (i > 20) {
                sb.append("…（其余资料已省略以控制长度）\n")
                break
            }
            val excerpt = if (m.content.length > 80) m.content.take(80) else m.content
            val lang = MaterialLang.label(m.lang)
            sb.append("- id=").append(m.id).append(" | 标题：").append(m.title)
                .append(" | 课程：").append(if (m.course.isNotEmpty()) m.course else "未填")
                .append(" | 场景：").append(if (m.scene == "after_class") "课下" else "课堂")
                .append(" | 语言：").append(lang)
                .append(" | 摘录：").append(excerpt).append("\n")
        }
        return sb.toString()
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
        val result = emptyOrganizeResult()
        result.ok = true
        result.source = t("云端生成")
        result.citation = citation
        result.usedDimensions = dims
        val cleaned = cleanJson(raw)
        val payload = try {
            JSONObject(cleaned)
        } catch (e: Exception) {
            result.ok = false
            result.degraded = true
            result.source = t("端侧关键词聚簇/抽取式摘要")
            result.error = t("模型返回不是合法 JSON，已改用端侧规则分类")
            return fillUncategorized(result, materials)
        }
        val knownIds = materials.map { it.id }
        val used = ArrayList<String>()
        val rawCats = payload.optJSONArray("categories")
        if (rawCats != null) {
            var count = 0
            for (i in 0 until rawCats.length()) {
                if (count >= 6) break
                val c = rawCats.optJSONObject(i) ?: continue
                val name = (c.opt("name") as? String)?.trim() ?: ""
                if (name.isEmpty()) continue
                val ids = ArrayList<String>()
                val rawIds = c.optJSONArray("itemIds")
                if (rawIds != null) {
                    for (j in 0 until rawIds.length()) {
                        val id = rawIds.opt(j) as? String ?: continue
                        if (knownIds.contains(id) && !used.contains(id) && !ids.contains(id)) {
                            ids.add(id)
                            used.add(id)
                        }
                    }
                }
                if (ids.isEmpty()) continue
                val reason = (c.opt("reason") as? String)?.trim() ?: ""
                val maxNameLen = maxCategoryNameLength()
                result.categories.add(
                    MaterialCategory(
                        name = if (name.length > maxNameLen) name.take(maxNameLen) else name,
                        itemIds = ids,
                        reason = reason.ifEmpty { t("云端按画像偏好归类") }
                    )
                )
                count++
            }
        }
        val rawForeign = payload.optJSONArray("foreign")
        if (rawForeign != null) {
            val foreignAllowed = materials.filter { it.lang == MaterialLang.EN || it.lang == MaterialLang.OTHER }.map { it.id }.toSet()
            val seenForeign = HashSet<String>()
            for (i in 0 until rawForeign.length()) {
                if (result.foreignNotes.size >= 6) break
                val f = rawForeign.optJSONObject(i) ?: continue
                val id = f.opt("itemId") as? String ?: continue
                // 仅接受确实标记为外文的资料，且同一资料只生成一次摘要。
                if (!knownIds.contains(id) || id !in foreignAllowed || !seenForeign.add(id)) continue
                val zh = (f.opt("zhSummary") as? String)?.trim() ?: ""
                if (zh.isEmpty()) continue
                var line = t("【外文资料摘要 · 云端生成】") + id + "：" + (if (zh.length > 160) zh.take(160) else zh)
                val rawTerms = f.optJSONArray("terms")
                if (rawTerms != null) {
                    val pairs = ArrayList<String>()
                    var termIdx = 0
                    for (j in 0 until rawTerms.length()) {
                        if (termIdx >= 3) break
                        val term = rawTerms.optJSONObject(j) ?: continue
                        val en = (term.opt("en") as? String)?.trim() ?: ""
                        val cn = (term.opt("zh") as? String)?.trim() ?: ""
                        if (en.isNotEmpty() && cn.isNotEmpty()) {
                            pairs.add("$en → $cn")
                            termIdx++
                        }
                    }
                    if (pairs.isNotEmpty()) line += "\n" + t("术语对照：") + pairs.joinToString(t("；"))
                }
                result.foreignNotes.add(line)
            }
        }
        return fillUncategorized(result, materials)
    }

    private fun fillUncategorized(result: OrganizeResult, materials: List<MaterialItem>): OrganizeResult {
        val used = ArrayList<String>()
        for (c in result.categories) used.addAll(c.itemIds)
        val rest = ArrayList<String>()
        for (m in materials) if (!used.contains(m.id)) rest.add(m.id)
        if (rest.isNotEmpty()) {
            result.categories.add(
                MaterialCategory(
                    name = "未分类",
                    itemIds = rest,
                    reason = t("模型未归类或返回了无效 id，由本机兜底归入「未分类」")
                )
            )
        }
        return result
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
                val idf = Math.log((n + 1).toDouble() / (d + 1)) + 1
                val tf = count.toDouble() / total
                val w = tf * idf
                weights[key] = w
                normSq += w * w
                pairs.add(KeyWeight(key, w))
            }
            pairs.sortWith(compareByDescending<KeyWeight> { it.weight }.thenBy { it.key.length })
            val keywords = pairs.take(KEY_TOP_N).map { it.key }
            docs.add(DocVec(i, materials[i], tokens, weights, keywords, Math.sqrt(normSq)))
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
        val result = emptyOrganizeResult()
        result.ok = true
        result.source = t("端侧关键词聚簇/抽取式摘要")
        result.degraded = true
        result.citation = citation
        result.usedDimensions = dims
        result.webUsed = false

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
            if (result.categories.size >= 6) {
                overflowIds.addAll(validIds)
                continue
            }
            val kw = clusterKeyword(docs, members)
            var baseName = kw
            if (baseName.isEmpty()) {
                val first = docs[members[0]].item
                baseName = if (first.course.trim().isNotEmpty()) first.course.trim() else t("资料主题")
            }
            val maxCatLen = maxCategoryNameLength()
            var name = if (baseName.length > maxCatLen) baseName.take(maxCatLen) else baseName
            var suffix = 2
            while (usedNames.contains(name)) {
                val tail = "·" + suffix.toString()
                val keep = Math.max(1, maxCatLen - tail.length)
                name = (if (baseName.length > keep) baseName.take(keep) else baseName) + tail
                suffix++
            }
            usedNames.add(name)
            val kwJoin = docs[members[0]].keywords.joinToString("、")
            var catReason = t("端侧关键词聚簇：关键词「") + (if (kwJoin.isNotEmpty()) kwJoin else t("无")) + "」"
            catReason = if (members.size > 1) {
                catReason + t(
                    "；簇内 {0} 份资料 TF-IDF 余弦≥{1} 或 Jaccard≥{2}",
                    members.size.toString(), CLUSTER_COSINE.toString(), CLUSTER_JACCARD.toString()
                )
            } else {
                catReason + t("；未发现相似资料，单独成类")
            }
            result.categories.add(MaterialCategory(name, validIds, catReason))
        }
        val otherName = t("其他资料")
        if (overflowIds.isNotEmpty()) {
            var merged = false
            for (c in result.categories) {
                if (c.name == otherName || c.name == "其他资料") {
                    for (id in overflowIds) if (!c.itemIds.contains(id)) c.itemIds.add(id)
                    merged = true
                    break
                }
            }
            if (!merged && result.categories.size < 6) {
                result.categories.add(
                    MaterialCategory(
                        otherName, overflowIds,
                        t("超出 6 个分类上限，按端侧聚簇结果并入「其他资料」")
                    )
                )
                merged = true
            }
            if (!merged && result.categories.isNotEmpty()) {
                val last = result.categories.last()
                for (id in overflowIds) if (!last.itemIds.contains(id)) last.itemIds.add(id)
                last.reason = last.reason + t("；另有超出上限的资料并入本类")
            }
        }

        for (i in 0 until n) {
            if (result.duplicateHints.size >= 6) break
            for (j in i + 1 until n) {
                if (result.duplicateHints.size >= 6) break
                val cos = cosine(docs[i], docs[j])
                val jac = jaccard(docs[i], docs[j])
                val sameTitle = docs[i].item.title.trim().isNotEmpty() &&
                    docs[i].item.title.trim() == docs[j].item.title.trim()
                if (sameTitle || cos >= DUP_COSINE || jac >= DUP_JACCARD) {
                    val pct = Math.round(Math.max(cos, jac) * 100)
                    val a = docs[i].item
                    val b = docs[j].item
                    result.duplicateHints.add(
                        t("疑似重复资料：「") +
                            (if (a.title.length > 14) a.title.take(14) + "…" else a.title) + t("」与「") +
                            (if (b.title.length > 14) b.title.take(14) + "…" else b.title) +
                            t("」相似度约 ") + pct.toString() + "%" +
                            (if (sameTitle) t("（标题相同）") else "") + t("，建议核对是否重复。")
                    )
                }
            }
        }

        for (d in docs) {
            if (result.summaries.size >= 8) break
            val summary = extractiveSummary(d)
            if (summary.isNotEmpty()) {
                val title = if (d.item.title.length > 16) d.item.title.take(16) + "…" else d.item.title
                result.summaries.add(t("【长文本抽取式摘要 · ") + title + "】" + summary)
            }
        }

        val foreignIds = materials.filter { it.lang == MaterialLang.EN || it.lang == MaterialLang.OTHER }.map { it.id }
        if (foreignIds.isNotEmpty()) {
            result.foreignNotes.add(
                t(
                    "检测到 {0} 份外文资料（id：{1}）。端侧不具备翻译能力，未生成中文译文；已提供端侧关键词与抽取式摘要，开启云端后可得到中文摘要与术语对照。",
                    foreignIds.size.toString(), foreignIds.joinToString("、")
                )
            )
        }
        result.error = t("云端未参与：") + reason + t("。以下为端侧") +
            (if (nlpUsed) t("模型分词") else t("规则切词与停用词过滤")) +
            t(" + TF-IDF 关键词聚簇与抽取式摘要，非生成式 AI 归纳。")
        return fillUncategorized(result, materials)
    }
}
