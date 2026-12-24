package com.flownote.learning.model

const val LANG_ZH: String = "zh-CN"
const val LANG_EN: String = "en-US"
const val LANG_STORAGE_KEY: String = "flownote_lang"

fun normalizeLanguage(lang: String?): String = if (lang == LANG_EN) LANG_EN else LANG_ZH

fun currentLanguage(): String = normalizeLanguage(AppStorage.get<String>(LANG_STORAGE_KEY))

// 翻译界面文案：zh 为中文原文（同时作为字典键），a1~a4 依序替换 {0}~{3} 占位符
fun t(zh: String, a1: String? = null, a2: String? = null, a3: String? = null, a4: String? = null): String {
    var result = zh
    if (currentLanguage() == LANG_EN) {
        val en = I18nDictionary.map[zh] ?: I18nExtra.map[zh]
        if (en != null) result = en
    }
    if (a1 != null) result = result.replace("{0}", a1)
    if (a2 != null) result = result.replace("{1}", a2)
    if (a3 != null) result = result.replace("{2}", a3)
    if (a4 != null) result = result.replace("{3}", a4)
    return result
}

object I18nService {
    suspend fun load(): String {
        val saved = StorageService.getString(KEY_LANGUAGE, LANG_ZH)
        return normalizeLanguage(saved)
    }

    fun apply(lang: String) {
        AppStorage.setOrCreate(LANG_STORAGE_KEY, normalizeLanguage(lang))
    }

    suspend fun save(lang: String): Boolean {
        val normalized = normalizeLanguage(lang)
        val saved = StorageService.putStringChecked(KEY_LANGUAGE, normalized)
        if (!saved) return false
        apply(normalized)
        return true
    }

    fun hasEnglish(key: String): Boolean =
        I18nDictionary.map.containsKey(key) || I18nExtra.map.containsKey(key)

    fun englishKeyCount(): Int = I18nDictionary.map.size + I18nExtra.map.keys.count { !I18nDictionary.map.containsKey(it) }

    fun auditPlaceholders(): List<String> {
        val bad = ArrayList<String>()
        val all = LinkedHashMap<String, String>()
        all.putAll(I18nDictionary.map)
        for ((k, v) in I18nExtra.map) if (!all.containsKey(k)) all[k] = v
        for ((key, value) in all) {
            for (i in 0 until 4) {
                val token = "{$i}"
                val inKey = key.contains(token)
                val inValue = value.contains(token)
                if (inKey != inValue) {
                    bad.add(key)
                    break
                }
            }
        }
        return bad
    }
}
