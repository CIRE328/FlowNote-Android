package com.flownote.learning.model

import androidx.compose.runtime.Immutable
import java.text.Collator
import java.util.Locale

/** 语言下拉项：tag 为空串表示「跟随设备语言」；[incomplete] 为 true 时界面标注翻译不完善。 */
@Immutable
data class LanguageOption(
    val tag: String,
    val label: String,
    val incomplete: Boolean = false
)

/** 翻译覆盖情况查询：按语言回退匹配（en-GB 复用 en-US，zh-Hant 不匹配 zh-CN）。 */
object LocaleCatalog {
    fun canonicalTag(tag: String?): String = normalizeLanguage(tag)

    fun translatedKeys(tag: String): Int {
        val normalized = normalizeLanguage(tag)
        if (normalized.isEmpty()) return 0
        val direct = GeneratedLocaleCoverage.translatedKeys[normalized]
        if (direct != null) return direct
        // 地区/文字变体回退到同语言的基础 locale（如 de-DE 回退 values-de，en-GB 回退 en-US）。
        val locale = Locale.forLanguageTag(normalized)
        val base = GeneratedLocaleCoverage.translatedKeys[locale.language]
        if (base != null) return base
        if (locale.language == "en") return GeneratedLocaleCoverage.translatedKeys[LANG_EN] ?: 0
        if (locale.language == "zh" && locale.script.isEmpty() && locale.country.isEmpty()) {
            return GeneratedLocaleCoverage.translatedKeys[LANG_ZH] ?: 0
        }
        return 0
    }

    fun isComplete(tag: String): Boolean {
        val normalized = normalizeLanguage(tag)
        if (normalized.isEmpty()) return true
        val keys = translatedKeys(normalized)
        return keys >= GeneratedLocaleCoverage.TOTAL_KEYS && GeneratedLocaleCoverage.TOTAL_KEYS > 0
    }

    fun isIncomplete(tag: String): Boolean = !isComplete(tag)

    /** 取语言的本地化展示名：用当前界面语言显示该语言名称。 */
    fun displayName(tag: String, uiLocale: Locale): String {
        if (tag.isEmpty()) return ""
        val locale = Locale.forLanguageTag(tag)
        val full = locale.getDisplayName(uiLocale).ifBlank { locale.getDisplayLanguage(uiLocale) }
        if (full.isNotBlank() && !full.equals(tag, ignoreCase = true)) return full
        return locale.getDisplayLanguage(uiLocale).ifBlank { tag }
    }

    /**
     * 从设备可用语言构造语言目录：按 BCP-47 tag 去重（en/zh 归一为 en-US/zh-CN），
     * 过滤无效/构造型语言，按当前界面语言名称排序。返回列表不含「跟随设备语言」项。
     */
    fun buildOptions(uiTag: String): List<LanguageOption> {
        val uiLocale = Locale.forLanguageTag(normalizeLanguage(uiTag).ifEmpty { LANG_EN })
        val seen = LinkedHashMap<String, LanguageOption>()
        val available = runCatching { Locale.getAvailableLocales() }.getOrDefault(emptyArray())
        for (locale in available) {
            val lang = locale.language.orEmpty().lowercase(Locale.ROOT)
            if (lang.isEmpty() || lang == "und" || lang == "root" || lang == "zxx" || lang == "mul" || lang == "mis") continue
            if (!Regex("[a-z]{2,3}").matches(lang)) continue
            if (locale.variant.isNotEmpty()) continue
            val rawTag = locale.toLanguageTag()
            if (rawTag.contains("-u-") || rawTag.contains("-x-") || rawTag.contains("#")) continue
            val tag = normalizeLanguage(rawTag)
            if (tag.isEmpty()) continue
            // zh-Hans-CN 与 zh-CN 合并只留一个
            val key = tag.lowercase(Locale.ROOT)
            if (seen.containsKey(key)) continue
            seen[key] = LanguageOption(
                tag = tag,
                label = displayName(tag, uiLocale),
                incomplete = isIncomplete(tag)
            )
        }
        val collator = Collator.getInstance(uiLocale)
        return seen.values.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }
}
