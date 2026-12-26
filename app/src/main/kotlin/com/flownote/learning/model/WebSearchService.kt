package com.flownote.learning.model

import com.flownote.learning.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import com.flownote.learning.model.SettingsStore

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

    suspend fun enabled(): Boolean = SettingsStore.getString(KEY_ENABLED, "true").trim() != "false"

    suspend fun customEnabled(): Boolean = SettingsStore.getString(KEY_CUSTOM_ENABLED, "false").trim() == "true"

    /** 默认必应 RSS 地址固定展示、不可修改。 */
    fun rssUrl(): String = DEFAULT_RSS_URL

    suspend fun endpoint(): String = SettingsStore.getString(KEY_ENDPOINT, "").trim()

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
        val previousEndpoint = SettingsStore.getString(KEY_ENDPOINT, "")
        val keyOk = SecretStore.put(SECRET_ALIAS_SEARCH_KEY, apiKey.trim())
        if (!keyOk) return false
        val saved = SettingsStore.putString(KEY_ENDPOINT, ep)
        if (!saved) {
            if (previousKey.known) SecretStore.put(SECRET_ALIAS_SEARCH_KEY, previousKey.value)
            SettingsStore.putString(KEY_ENDPOINT, previousEndpoint)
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
            val prevEnabled = SettingsStore.getString(KEY_ENABLED, "true")
            val prevCustom = SettingsStore.getString(KEY_CUSTOM_ENABLED, "false")
            val prevEndpoint = SettingsStore.getString(KEY_ENDPOINT, "")
            if (!SettingsStore.putString(KEY_ENABLED, if (enabled) "true" else "false")) return@withLock
            if (!SettingsStore.putString(KEY_CUSTOM_ENABLED, if (customEnabled) "true" else "false")) {
                SettingsStore.putString(KEY_ENABLED, prevEnabled)
                return@withLock
            }
            if (!SettingsStore.putString(KEY_ENDPOINT, ep)) {
                SettingsStore.putString(KEY_ENABLED, prevEnabled)
                SettingsStore.putString(KEY_CUSTOM_ENABLED, prevCustom)
                return@withLock
            }
            if (!SecretStore.put(SECRET_ALIAS_SEARCH_KEY, apiKey.trim())) {
                SettingsStore.putString(KEY_ENABLED, prevEnabled)
                SettingsStore.putString(KEY_CUSTOM_ENABLED, prevCustom)
                SettingsStore.putString(KEY_ENDPOINT, prevEndpoint)
                return@withLock
            }
            ok = true
        }
        return ok
    }

    suspend fun clear(): Boolean {
        var ok = false
        writeMutex.withLock {
            val prevCustom = SettingsStore.getString(KEY_CUSTOM_ENABLED, "false")
            val endpointCleared = SettingsStore.putString(KEY_ENDPOINT, "")
            if (!endpointCleared) return@withLock
            val customCleared = SettingsStore.putString(KEY_CUSTOM_ENABLED, "false")
            if (!customCleared) {
                SettingsStore.putString(KEY_CUSTOM_ENABLED, prevCustom)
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
            return@withContext WebSearchTestResult(false, 0, t(R.string.cloudllm_for_your_data_security_please_configure))
        }
        val probe = "FlowNote"
        val outcome = try {
            if (customEnabled && ep.isNotEmpty()) customSearch(probe, ep, key) else rssSearch(probe, rss)
        } catch (e: Exception) {
            WebSearchOutcome(false, emptyList(), t(R.string.websearch_search_failed) + (e.message ?: t(R.string.cloudllm_unknown_error)), ep)
        }
        val latency = System.currentTimeMillis() - started
        if (outcome.ok) {
            WebSearchTestResult(
                true, latency,
                (if (customEnabled && ep.isNotEmpty()) t(R.string.websearch_custom_endpoint_connected) else t(R.string.websearch_bing_rss_search_is_available)) +
                    "（" + latency.toString() + t(R.string.websearch_ms_hits) + outcome.hits.size.toString() + t(R.string.websearch_items)
            )
        } else {
            WebSearchTestResult(false, latency, t(R.string.websearch_connection_failed) + outcome.reason)
        }
    }

    suspend fun search(query: String, shouldCancel: (() -> Boolean)? = null): WebSearchOutcome = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext WebSearchOutcome(false, emptyList(), t(R.string.websearch_search_keywords_are_empty), "")
        if (!enabled()) {
            return@withContext WebSearchOutcome(false, emptyList(), t(R.string.websearch_web_search_is_turned_off), "")
        }
        val rss = DEFAULT_RSS_URL
        val endpoint = endpoint()
        val useCustom = customEnabled() && endpoint.isNotEmpty()
        if (shouldCancel != null && shouldCancel()) {
            return@withContext WebSearchOutcome(false, emptyList(), t(R.string.cloudllm_request_cancelled), "")
        }
        try {
            if (useCustom) {
                val key = apiKey()
                val custom = customSearch(q, endpoint, key, shouldCancel)
                if (custom.ok) return@withContext custom
                if (shouldCancel != null && shouldCancel()) {
                    return@withContext WebSearchOutcome(false, emptyList(), t(R.string.cloudllm_request_cancelled), endpoint)
                }
                // 自定义端点失败不回退内置必应，避免把用户查询词静默发送到未预期的服务。
                return@withContext custom
            }
            rssSearch(q, rss, shouldCancel)
        } catch (e: Exception) {
            WebSearchOutcome(false, emptyList(), t(R.string.websearch_search_failed) + (e.message ?: t(R.string.cloudllm_unknown_error)), if (useCustom) endpoint else t(R.string.websearch_bing_rss))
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
            return WebSearchOutcome(false, emptyList(), t(R.string.cloudllm_for_your_data_security_please_configure), endpoint)
        }
        val separator = if (endpoint.contains("?")) "&" else "?"
        val url = endpoint + separator + "q=" + URLEncoder.encode(q, "UTF-8")
        var conn: HttpURLConnection? = null
        try {
            if (shouldCancel != null && shouldCancel()) {
                return WebSearchOutcome(false, emptyList(), t(R.string.cloudllm_request_cancelled), endpoint)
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
                return WebSearchOutcome(false, emptyList(), t(R.string.cloudllm_request_cancelled), endpoint)
            }
            if (code != 200) {
                return WebSearchOutcome(false, emptyList(), t(R.string.websearch_search_endpoint_returned) + code.toString(), endpoint)
            }
            val raw = readBody(c)
            val hits = parseHits(raw)
            if (hits.isEmpty()) {
                return WebSearchOutcome(false, emptyList(), t(R.string.websearch_search_endpoint_returned_no_parseable_re), endpoint)
            }
            return WebSearchOutcome(true, hits, t(R.string.websearch_web_search_found) + hits.size.toString() + t(R.string.edgeskill_items), endpoint)
        } catch (e: Exception) {
            return WebSearchOutcome(false, emptyList(), t(R.string.websearch_search_failed) + (e.message ?: t(R.string.cloudllm_unknown_error)), endpoint)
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
        val label = t(R.string.websearch_bing_rss)
        if (!isHttpsEndpoint(rssTemplate.trim().ifEmpty { DEFAULT_RSS_URL })) {
            return WebSearchOutcome(false, emptyList(), t(R.string.websearch_the_rss_url_must_start_with_https), label)
        }
        val urls = ArrayList<String>()
        urls.add(buildRssUrl(rssTemplate, encoded))
        // 用户自定义的 RSS 地址失败时，再用默认必应 RSS 兜底一次
        if (urls[0] != buildRssUrl(DEFAULT_RSS_URL, encoded)) {
            urls.add(buildRssUrl(DEFAULT_RSS_URL, encoded))
        }
        var lastReason = t(R.string.websearch_search_returned_no_parsable_results)
        for (url in urls) {
            if (shouldCancel != null && shouldCancel()) {
                return WebSearchOutcome(false, emptyList(), t(R.string.cloudllm_request_cancelled), label)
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
                    return WebSearchOutcome(false, emptyList(), t(R.string.cloudllm_request_cancelled), label)
                }
                if (code == 200) {
                    val raw = readBody(c)
                    val hits = parseRss(raw)
                    if (hits.isNotEmpty()) {
                        return WebSearchOutcome(true, hits, t(R.string.websearch_web_search_found) + hits.size.toString() + t(R.string.edgeskill_items), label)
                    }
                    lastReason = t(R.string.websearch_search_returned_no_parsable_results)
                } else {
                    lastReason = t(R.string.websearch_search_service_returned) + code.toString()
                }
            } catch (e: Exception) {
                lastReason = t(R.string.websearch_web_search_failed) + (e.message ?: t(R.string.cloudllm_unknown_error))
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
        val payload = parseJsonObject(raw) ?: return emptyList()
        val items = payload.array("results")
            ?: payload.array("data")
            ?: payload.array("items")
            ?: payload.array("organic")
            ?: return emptyList()
        val hits = ArrayList<WebSearchHit>()
        for (item in items.objects()) {
            if (hits.size >= MAX_HITS) break
            val title = item.stringStrictOrNull("title") ?: item.stringStrictOrNull("name") ?: ""
            val url = item.stringStrictOrNull("url") ?: item.stringStrictOrNull("link") ?: ""
            var snippet = item.stringStrictOrNull("snippet") ?: item.stringStrictOrNull("content") ?: ""
            if (snippet.isEmpty()) snippet = item.stringStrictOrNull("description") ?: ""
            if (title.isEmpty() && snippet.isEmpty()) continue
            hits.add(WebSearchHit(title, url, snippet))
        }
        return hits
    }
}
