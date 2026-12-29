package com.flownote.learning.model

import androidx.compose.runtime.Immutable
import java.text.Collator
import java.util.Locale

/**
 * 语言下拉项：tag 为空串表示「跟随设备语言」；[incomplete] 为 true 时界面标注翻译不完善。
 * [label] 是主行文案（普通语言为该语言自身语言的本地名；「跟随设备语言」为当前界面语言文案）；
 * [localizedLabel] 是副行小字（当前界面语言下的译名，为空时不显示）。
 */
@Immutable
data class LanguageOption(
    val tag: String,
    val label: String,
    val localizedLabel: String = "",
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

    /** 取语言的本地化展示名：用指定界面语言显示该语言名称。 */
    fun displayName(tag: String, uiLocale: Locale): String {
        if (tag.isEmpty()) return ""
        val locale = Locale.forLanguageTag(tag)
        val full = locale.getDisplayName(uiLocale).ifBlank { locale.getDisplayLanguage(uiLocale) }
        if (full.isNotBlank() && !full.equals(tag, ignoreCase = true)) return full
        return locale.getDisplayLanguage(uiLocale).ifBlank { tag }
    }

    /** 取语言的自身显示名：用该语言本身显示该语言名称（主行）。 */
    fun nativeName(tag: String): String {
        if (tag.isEmpty()) return ""
        val locale = Locale.forLanguageTag(tag)
        val full = locale.getDisplayName(locale).ifBlank { locale.getDisplayLanguage(locale) }
        if (full.isNotBlank() && !full.equals(tag, ignoreCase = true)) return full
        return locale.getDisplayLanguage(locale).ifBlank { tag }
    }

    /**
     * 界面实际用于展示译名的语言：未翻译 locale 运行时文案回退英文，
     * 此时副行小字也按英文显示，避免与界面语言不一致。
     */
    fun displayLocaleFor(uiTag: String): Locale {
        val normalized = normalizeLanguage(uiTag).ifEmpty { LANG_EN }
        return if (isIncomplete(normalized)) Locale.forLanguageTag(LANG_EN) else Locale.forLanguageTag(normalized)
    }

    /**
     * 从设备可用语言构造语言目录：按 BCP-47 tag 去重（en/zh 归一为 en-US/zh-CN），
     * 过滤无效/构造型语言，按当前界面语言的译名排序。返回列表不含「跟随设备语言」项。
     */
    fun buildOptions(uiTag: String): List<LanguageOption> {
        val uiLocale = displayLocaleFor(uiTag)
        val seen = LinkedHashMap<String, LanguageOption>()
        val available = Locale.getAvailableLocales()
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
                label = nativeName(tag),
                localizedLabel = displayName(tag, uiLocale),
                incomplete = isIncomplete(tag)
            )
        }
        val collator = Collator.getInstance(uiLocale)
        return seen.values.sortedWith { a, b ->
            collator.compare(a.localizedLabel.ifBlank { a.label }, b.localizedLabel.ifBlank { b.label })
        }
    }
}
