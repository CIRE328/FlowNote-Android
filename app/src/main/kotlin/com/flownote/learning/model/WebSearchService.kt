package com.flownote.learning.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class WebSearchHit(val title: String, val url: String, val snippet: String)

data class WebSearchOutcome(
    val ok: Boolean,
    val hits: List<WebSearchHit>,
    val reason: String,
    val endpoint: String
)

data class WebSearchTestResult(val ok: Boolean, val latencyMs: Long, val message: String)

/**
 * 联网检索：默认使用必应 RSS（无需 Key，可修改 RSS 地址），可在设置中开关联网搜索，
 * 也可选择启用自定义 GET 端点与 API Key。关闭联网搜索时不会发起任何网络请求。
 */
object WebSearchService {
    const val DEFAULT_RSS_URL: String = "https://cn.bing.com/search?format=rss&q="
    private const val KEY_ENDPOINT = "flownote_search_endpoint"
    private const val KEY_ENABLED = "flownote_search_enabled"
    private const val KEY_CUSTOM_ENABLED = "flownote_search_custom_enabled"
    private const val MAX_HITS = 4
    private val writeMutex = Mutex()

    suspend fun enabled(): Boolean = StorageService.getString(KEY_ENABLED, "true").trim() != "false"

    suspend fun customEnabled(): Boolean = StorageService.getString(KEY_CUSTOM_ENABLED, "false").trim() == "true"

    /** 默认必应 RSS 地址固定展示、不可修改。 */
    fun rssUrl(): String = DEFAULT_RSS_URL

    suspend fun endpoint(): String = StorageService.getString(KEY_ENDPOINT, "").trim()

    suspend fun apiKey(): String = SecretStore.get(SECRET_ALIAS_SEARCH_KEY).trim()

    fun isHttpsEndpoint(endpoint: String): Boolean {
        val trimmed = endpoint.trim()
        if (!trimmed.lowercase().startsWith("https://")) return false
        return try {
            val uri = java.net.URI(trimmed)
            uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty()
        } catch (e: Exception) {
            false
        }
    }

    suspend fun configure(endpoint: String, apiKey: String): Boolean {
        var ok = false
        writeMutex.withLock { ok = doConfigure(endpoint, apiKey) }
        return ok
    }

    private suspend fun doConfigure(endpoint: String, apiKey: String): Boolean {
        val ep = endpoint.trim()
        if (ep.isNotEmpty() && !isHttpsEndpoint(ep)) return false
        val previousKey = SecretStore.readForRollback(SECRET_ALIAS_SEARCH_KEY)
        val previousEndpoint = StorageService.getString(KEY_ENDPOINT, "")
        val keyOk = SecretStore.put(SECRET_ALIAS_SEARCH_KEY, apiKey.trim())
        if (!keyOk) return false
        val saved = StorageService.putStringChecked(KEY_ENDPOINT, ep)
        if (!saved) {
            if (previousKey.known) SecretStore.put(SECRET_ALIAS_SEARCH_KEY, previousKey.value)
            StorageService.putStringChecked(KEY_ENDPOINT, previousEndpoint)
            return false
        }
        return true
    }

    /** 保存联网搜索开关与自定义端点配置（写入失败会尽量回滚）。 */
    suspend fun saveSettings(
        enabled: Boolean,
        customEnabled: Boolean,
        endpoint: String,
        apiKey: String
    ): Boolean {
        var ok = false
        writeMutex.withLock {
            val ep = endpoint.trim()
            if (customEnabled && ep.isNotEmpty() && !isHttpsEndpoint(ep)) return@withLock
            val prevEnabled = StorageService.getString(KEY_ENABLED, "true")
            val prevCustom = StorageService.getString(KEY_CUSTOM_ENABLED, "false")
            val prevEndpoint = StorageService.getString(KEY_ENDPOINT, "")
            if (!StorageService.putStringChecked(KEY_ENABLED, if (enabled) "true" else "false")) return@withLock
            if (!StorageService.putStringChecked(KEY_CUSTOM_ENABLED, if (customEnabled) "true" else "false")) {
                StorageService.putStringChecked(KEY_ENABLED, prevEnabled)
                return@withLock
            }
            if (!StorageService.putStringChecked(KEY_ENDPOINT, ep)) {
                StorageService.putStringChecked(KEY_ENABLED, prevEnabled)
                StorageService.putStringChecked(KEY_CUSTOM_ENABLED, prevCustom)
                return@withLock
            }
            if (!SecretStore.put(SECRET_ALIAS_SEARCH_KEY, apiKey.trim())) {
                StorageService.putStringChecked(KEY_ENABLED, prevEnabled)
                StorageService.putStringChecked(KEY_CUSTOM_ENABLED, prevCustom)
                StorageService.putStringChecked(KEY_ENDPOINT, prevEndpoint)
                return@withLock
            }
            ok = true
        }
        return ok
    }

    suspend fun clear(): Boolean {
        var ok = false
        writeMutex.withLock {
            val prevCustom = StorageService.getString(KEY_CUSTOM_ENABLED, "false")
            val endpointCleared = StorageService.putStringChecked(KEY_ENDPOINT, "")
            if (!endpointCleared) return@withLock
            val customCleared = StorageService.putStringChecked(KEY_CUSTOM_ENABLED, "false")
            if (!customCleared) {
                StorageService.putStringChecked(KEY_CUSTOM_ENABLED, prevCustom)
                return@withLock
            }
            ok = SecretStore.remove(SECRET_ALIAS_SEARCH_KEY)
        }
        return ok
    }

    fun toContext(outcome: WebSearchOutcome): String {
        if (!outcome.ok || outcome.hits.isEmpty()) return ""
        val sb = StringBuilder()
        var i = 0
        for (hit in outcome.hits) {
            i++
            val snippet = if (hit.snippet.length > 160) hit.snippet.take(160) else hit.snippet
            sb.append("[").append(i).append("] ").append(hit.title)
            if (hit.url.isNotEmpty()) sb.append("（").append(hit.url).append("）")
            if (snippet.isNotEmpty()) sb.append("：").append(snippet)
            sb.append("\n")
        }
        return sb.toString()
    }

    suspend fun testConnection(
        customEnabled: Boolean,
        endpoint: String,
        apiKey: String
    ): WebSearchTestResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val ep = endpoint.trim()
        val key = apiKey.trim()
        val rss = DEFAULT_RSS_URL
        if (customEnabled && ep.isNotEmpty() && !isHttpsEndpoint(ep)) {
            return@withContext WebSearchTestResult(false, 0, t("为了你的数据安全请配置服务地址为以https://开头"))
        }
        val probe = "FlowNote"
        val outcome = try {
            if (customEnabled && ep.isNotEmpty()) customSearch(probe, ep, key) else rssSearch(probe, rss)
        } catch (e: Exception) {
            WebSearchOutcome(false, emptyList(), t("检索失败：") + (e.message ?: t("未知错误")), ep)
        }
        val latency = System.currentTimeMillis() - started
        if (outcome.ok) {
            WebSearchTestResult(
                true, latency,
                (if (customEnabled && ep.isNotEmpty()) t("自定义端点连接成功") else t("必应 RSS 搜索可用")) +
                    "（" + latency.toString() + t(" ms，命中 ") + outcome.hits.size.toString() + t(" 条）")
            )
        } else {
            WebSearchTestResult(false, latency, t("连接失败：") + outcome.reason)
        }
    }

    suspend fun search(query: String, shouldCancel: (() -> Boolean)? = null): WebSearchOutcome = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext WebSearchOutcome(false, emptyList(), t("检索关键词为空"), "")
        if (!enabled()) {
            return@withContext WebSearchOutcome(false, emptyList(), t("联网搜索已关闭"), "")
        }
        val rss = DEFAULT_RSS_URL
        val endpoint = endpoint()
        val useCustom = customEnabled() && endpoint.isNotEmpty()
        if (shouldCancel != null && shouldCancel()) {
            return@withContext WebSearchOutcome(false, emptyList(), t("请求已取消"), "")
        }
        try {
            if (useCustom) {
                val key = apiKey()
                val custom = customSearch(q, endpoint, key, shouldCancel)
                if (custom.ok) return@withContext custom
                if (shouldCancel != null && shouldCancel()) {
                    return@withContext WebSearchOutcome(false, emptyList(), t("请求已取消"), endpoint)
                }
                // 自定义端点失败不回退内置必应，避免把用户查询词静默发送到未预期的服务。
                return@withContext custom
            }
            rssSearch(q, rss, shouldCancel)
        } catch (e: Exception) {
            WebSearchOutcome(false, emptyList(), t("检索失败：") + (e.message ?: t("未知错误")), if (useCustom) endpoint else t("必应 RSS"))
        }
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode == 200) conn.inputStream else conn.errorStream
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
    }

    private fun customSearch(
        q: String, endpoint: String, key: String, shouldCancel: (() -> Boolean)? = null
    ): WebSearchOutcome {
        if (!isHttpsEndpoint(endpoint)) {
            return WebSearchOutcome(false, emptyList(), t("为了你的数据安全请配置服务地址为以https://开头"), endpoint)
        }
        val separator = if (endpoint.contains("?")) "&" else "?"
        val url = endpoint + separator + "q=" + URLEncoder.encode(q, "UTF-8")
        var conn: HttpURLConnection? = null
        try {
            if (shouldCancel != null && shouldCancel()) {
                return WebSearchOutcome(false, emptyList(), t("请求已取消"), endpoint)
            }
            val c = URL(url).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "GET"
            c.connectTimeout = 8000
            c.readTimeout = 12000
            c.setRequestProperty("Accept", "application/json")
            if (key.isNotEmpty()) c.setRequestProperty("Authorization", "Bearer $key")
            val code = c.responseCode
            if (shouldCancel != null && shouldCancel()) {
                return WebSearchOutcome(false, emptyList(), t("请求已取消"), endpoint)
            }
            if (code != 200) {
                return WebSearchOutcome(false, emptyList(), t("检索端点返回 ") + code.toString(), endpoint)
            }
            val raw = readBody(c)
            val hits = parseHits(raw)
            if (hits.isEmpty()) {
                return WebSearchOutcome(false, emptyList(), t("检索端点未返回可解析的结果"), endpoint)
            }
            return WebSearchOutcome(true, hits, t("已联网检索到 ") + hits.size.toString() + t(" 条"), endpoint)
        } catch (e: Exception) {
            return WebSearchOutcome(false, emptyList(), t("检索失败：") + (e.message ?: t("未知错误")), endpoint)
        } finally {
            try {
                conn?.disconnect()
            } catch (ignored: Exception) {
            }
        }
    }

    private fun buildRssUrl(template: String, encodedQuery: String): String {
        val base = template.trim().ifEmpty { DEFAULT_RSS_URL }
        return when {
            base.contains("{q}") -> base.replace("{q}", encodedQuery)
            base.endsWith("=") || base.endsWith("q=") -> base + encodedQuery
            else -> {
                val separator = if (base.contains("?")) "&" else "?"
                base + separator + "q=" + encodedQuery
            }
        }
    }

    private fun rssSearch(
        q: String, rssTemplate: String, shouldCancel: (() -> Boolean)? = null
    ): WebSearchOutcome {
        val encoded = URLEncoder.encode(q, "UTF-8")
        val label = t("必应 RSS")
        if (!isHttpsEndpoint(rssTemplate.trim().ifEmpty { DEFAULT_RSS_URL })) {
            return WebSearchOutcome(false, emptyList(), t("RSS 地址需以 https:// 开头"), label)
        }
        val urls = ArrayList<String>()
        urls.add(buildRssUrl(rssTemplate, encoded))
        // 用户自定义的 RSS 地址失败时，再用默认必应 RSS 兜底一次
        if (urls[0] != buildRssUrl(DEFAULT_RSS_URL, encoded)) {
            urls.add(buildRssUrl(DEFAULT_RSS_URL, encoded))
        }
        var lastReason = t("检索未返回可解析的结果")
        for (url in urls) {
            if (shouldCancel != null && shouldCancel()) {
                return WebSearchOutcome(false, emptyList(), t("请求已取消"), label)
            }
            var conn: HttpURLConnection? = null
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                conn = c
                c.requestMethod = "GET"
                c.connectTimeout = 8000
                c.readTimeout = 12000
                c.setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml, */*")
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) FlowNote/1.7")
                val code = c.responseCode
                if (shouldCancel != null && shouldCancel()) {
                    return WebSearchOutcome(false, emptyList(), t("请求已取消"), label)
                }
                if (code == 200) {
                    val raw = readBody(c)
                    val hits = parseRss(raw)
                    if (hits.isNotEmpty()) {
                        return WebSearchOutcome(true, hits, t("已联网检索到 ") + hits.size.toString() + t(" 条"), label)
                    }
                    lastReason = t("检索未返回可解析的结果")
                } else {
                    lastReason = t("检索服务返回 ") + code.toString()
                }
            } catch (e: Exception) {
                lastReason = t("联网检索失败：") + (e.message ?: t("未知错误"))
            } finally {
                try {
                    conn?.disconnect()
                } catch (ignored: Exception) {
                }
            }
        }
        return WebSearchOutcome(false, emptyList(), lastReason, label)
    }

    fun parseRss(raw: String): List<WebSearchHit> {
        val hits = ArrayList<WebSearchHit>()
        val itemPattern = Regex("<item>([\\s\\S]*?)</item>")
        for (m in itemPattern.findAll(raw)) {
            if (hits.size >= MAX_HITS) break
            val block = m.groupValues[1]
            val title = stripTag(block, "title")
            val link = stripTag(block, "link")
            val desc = stripTag(block, "description")
            if (title.isNotEmpty() || desc.isNotEmpty()) {
                hits.add(WebSearchHit(title, link, desc))
            }
        }
        return hits
    }

    private fun stripTag(block: String, tag: String): String {
        val re = Regex("<" + tag + ">([\\s\\S]*?)</" + tag + ">")
        val m = re.find(block) ?: return ""
        var text = m.groupValues[1]
        text = text.replace(Regex("<!\\[CDATA\\[([\\s\\S]*?)\\]\\]>"), "$1")
        text = text.replace(Regex("<[^>]+>"), " ")
        text = text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&amp;", "&")
        return text.replace(Regex("\\s+"), " ").trim()
    }

    fun parseHits(raw: String): List<WebSearchHit> {
        var items: JSONArray? = null
        try {
            val payload = JSONObject(raw)
            items = payload.optJSONArray("results")
                ?: payload.optJSONArray("data")
                ?: payload.optJSONArray("items")
                ?: payload.optJSONArray("organic")
        } catch (e: Exception) {
            return emptyList()
        }
        if (items == null) return emptyList()
        val hits = ArrayList<WebSearchHit>()
        for (i in 0 until items.length()) {
            if (hits.size >= MAX_HITS) break
            val item = items.optJSONObject(i) ?: continue
            val title = (item.opt("title") as? String) ?: (item.opt("name") as? String) ?: ""
            val url = (item.opt("url") as? String) ?: (item.opt("link") as? String) ?: ""
            var snippet = (item.opt("snippet") as? String) ?: (item.opt("content") as? String) ?: ""
            if (snippet.isEmpty()) snippet = (item.opt("description") as? String) ?: ""
            if (title.isEmpty() && snippet.isEmpty()) continue
            hits.add(WebSearchHit(title, url, snippet))
        }
        return hits
    }
}
