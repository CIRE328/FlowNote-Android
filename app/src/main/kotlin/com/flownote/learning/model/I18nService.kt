package com.flownote.learning.model

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.compose.runtime.mutableStateOf
import com.flownote.learning.R
import java.util.Locale

const val LANG_ZH: String = "zh-CN"
const val LANG_EN: String = "en-US"

/** 空串表示「跟随设备语言」。 */
const val LANG_FOLLOW_SYSTEM: String = ""

/**
 * 归一化语言 tag：空值/非法值归为空串（跟随设备语言），zh/en 归一为 zh-CN / en-US，
 * 其它语言保留其 BCP-47 tag（不再一律归回中文）。支持 `zh_CN`、`zh-rCN` 等旧写法。
 */
fun normalizeLanguage(lang: String?): String {
    val raw = lang?.trim().orEmpty()
    if (raw.isEmpty()) return LANG_FOLLOW_SYSTEM
    var fixed = raw.replace('_', '-')
    // 兼容 Android 资源目录写法 zh-rCN / pt-rBR
    fixed = Regex("-r([A-Z]{2})(?=-|$)").replace(fixed) { "-" + it.groupValues[1] }
    val lower = fixed.lowercase(Locale.ROOT)
    if (lower == "zh" || lower == "zh-cn" || lower == "zh-hans" || lower == "zh-hans-cn") return LANG_ZH
    if (lower == "en" || lower == "en-us" || lower == "en-latn-us") return LANG_EN
    val locale = Locale.forLanguageTag(fixed)
    val language = locale.language.orEmpty().lowercase(Locale.ROOT)
    if (language.isEmpty() || language == "und" || language == "root") return LANG_FOLLOW_SYSTEM
    if (!Regex("[a-z]{2,3}").matches(language)) return LANG_FOLLOW_SYSTEM
    if (language == "zh") {
        // 简体中文统一到唯一的完整翻译资源 zh-CN；繁体保留原 tag（回退英文并标记不完善）
        if (locale.script == "Hans" || locale.script.isEmpty()) {
            if (locale.country.isEmpty() || locale.country == "CN" || locale.country == "SG") return LANG_ZH
        }
    }
    return locale.toLanguageTag()
}

/** 当前应用实际生效的语言 tag（显式选择，或跟随系统解析结果）。 */
fun currentLanguage(): String = I18nService.currentLanguage()

/** 当前语言偏好：空串 = 跟随设备语言；否则为显式选择的 tag。 */
fun currentLanguagePreference(): String = I18nService.currentLanguagePreference()

/** 按资源 id 取当前语言文案，args 依次填充 %1$s、%2$s…。 */
fun t(resId: Int, vararg args: String): String = I18nService.get(resId, *args)

/** 按数量取当前语言复数文案（R.plurals）。 */
fun tp(resId: Int, quantity: Int, vararg args: String): String = I18nService.getQuantity(resId, quantity, *args)

/**
 * 为已包含左括号 / 左引号的本地化前缀补上匹配的右括号 / 右引号，
 * 避免代码里硬编码 "）" / "」" 导致非中文语言标点错乱。
 */
fun closingPunctuationFor(text: String): String {
    val openToClose = mapOf(
        '(' to ')', '（' to '）', '[' to ']', '【' to '】', '「' to '」', '«' to '»'
    )
    val stack = ArrayDeque<Char>()
    for (ch in text) {
        if (openToClose.containsKey(ch)) {
            stack.addLast(ch)
        } else if (openToClose.containsValue(ch) && stack.isNotEmpty()) {
            val open = stack.last()
            if (openToClose[open] == ch) stack.removeLast()
        }
    }
    if (stack.isNotEmpty()) return openToClose[stack.last()].toString()
    return when (text.trimEnd().lastOrNull()) {
        '"' -> "\""
        '„' -> "“"
        '“' -> "”"
        '«' -> "»"
        else -> t(R.string.punct_paren_close)
    }
}

/**
 * 应用语言与多语言资源解析。
 *
 * 语言偏好三态：
 * - 空串（默认）：跟随设备语言——取系统语言列表中第一个有资源（或可回退）的语言，否则英文；
 * - 显式 tag：用户在下拉菜单或系统「应用语言」设置中选中的语言。
 *
 * 数据源：
 * - API 33+：平台 `LocaleManager`（系统设置 → 应用语言 与 应用内选择共用同一份数据）；
 * - API 31-32：自有 SharedPreferences `flownote_ui` 的 `language` 键（空值 = 跟随系统）。
 *
 * 切换语言不重建 Activity，只更新进程内 Compose 快照状态，界面通过 [t] 读快照原地重组；
 * 资源默认目录为英文，未翻译文案自动回退英文（D1）。
 */
object I18nService {
    private const val PREFS_NAME = "flownote_ui"
    private const val KEY_LANGUAGE = "language"
    private const val KEY_LOCALE_MIGRATED = "language_locale_migrated"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var cachedResources: Resources? = null

    @Volatile
    private var cachedLang: String? = null

    /** 语言偏好快照（空串 = 跟随设备语言）。 */
    private val preferenceState = mutableStateOf(LANG_FOLLOW_SYSTEM)

    /** 实际生效语言的 Compose 快照状态；t()/resources() 读取它触发重组。 */
    private val effectiveState = mutableStateOf(LANG_EN)

    private val optionsCache = HashMap<String, List<LanguageOption>>()

    /** 单元测试用：纯 JVM 环境没有 Android 运行环境，由测试注入语言与字符串提供器。 */
    @Volatile
    private var provider: ((Int, Array<out String>) -> String)? = null

    @Volatile
    private var testLanguage: String? = null

    /** 应用启动时注入上下文并恢复语言偏好；必须在首个 Activity 创建之前调用。 */
    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val system = systemLocales(app)
        val pref = resolveInitialPreference(app, prefs, system)
        preferenceState.value = pref
        effectiveState.value = resolveEffective(pref, system)
        invalidateCaches()
        applyProcessLocale(effectiveState.value)
    }

    /** 让 Activity 自身的 Resources / Configuration 跟随进程内语言（MainActivity.attachBaseContext 调用）。 */
    fun localizedContext(base: Context): Context {
        val lang = currentLanguage()
        val config = Configuration(base.resources.configuration)
        config.setLocales(localeListFor(lang))
        return base.createConfigurationContext(config)
    }

    /** 仅单元测试使用：注入不依赖 Android 的字符串提供器；传 null 恢复真实资源。 */
    fun setTestProvider(p: ((Int, Array<out String>) -> String)?) {
        provider = p
    }

    /** 仅单元测试使用：注入当前语言；传 null 恢复进程内语言状态。 */
    fun setTestLanguage(lang: String?) {
        testLanguage = lang?.let { normalizeLanguage(it) }
        invalidateCaches()
    }

    /**
     * 切换应用语言：空串 = 跟随设备语言。只更新进程内状态并写入当前版本对应的数据源，不重建 Activity。
     * API 33+ 写入系统 LocaleManager，系统「应用语言」设置与应用内选择双向同步；
     * API 31-32 只写自有偏好（D4：不启用 AppCompat autoStoreLocales，避免其旧版路径重建 Activity）。
     */
    fun apply(lang: String) {
        val normalized = normalizeLanguage(lang)
        if (normalized == preferenceState.value) return
        preferenceState.value = normalized
        effectiveState.value = resolveEffective(normalized, currentSystemLocales())
        invalidateCaches()
        applyProcessLocale(effectiveState.value)
        if (Build.VERSION.SDK_INT >= 33) {
            writeApplicationLocales(normalized)
        } else {
            appContext?.let { ctx ->
                try {
                    ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putString(KEY_LANGUAGE, normalized).apply()
                } catch (e: Exception) {
                    FlowLog.w("I18nService", "保存语言设置失败", e)
                }
            }
        }
    }

    /**
     * 系统配置变化（含 API 33+ 系统设置页改语言）：重新读取系统写入的 locale 并刷新进程内状态。
     * 不重建 Activity，界面通过快照状态原地重组。
     */
    fun onSystemConfigurationChanged() {
        val app = appContext ?: return
        val pref = if (Build.VERSION.SDK_INT >= 33) readApplicationLocales() else preferenceState.value
        val nextEffective = resolveEffective(pref, systemLocales(app))
        preferenceState.value = pref
        effectiveState.value = nextEffective
        invalidateCaches()
        applyProcessLocale(nextEffective)
    }

    fun currentLanguage(): String {
        testLanguage?.let { return it }
        return effectiveState.value
    }

    fun currentLanguagePreference(): String {
        testLanguage?.let { return it }
        return preferenceState.value
    }

    fun isFollowingSystem(): Boolean = currentLanguagePreference().isEmpty()

    /** 当前语言是否翻译不完善（缺 key / 占位符不一致）；跟随系统解析到完整语言时为 false。 */
    fun isCurrentLanguageIncomplete(): Boolean = LocaleCatalog.isIncomplete(currentLanguage())

    /** 语言目录（设备可用语言全集，按当前界面语言显示名称并排序）；缓存到界面语言变化。 */
    fun languageOptions(): List<LanguageOption> {
        val ui = currentLanguage()
        synchronized(optionsCache) {
            optionsCache[ui]?.let { return it }
        }
        val options = LocaleCatalog.buildOptions(ui)
        synchronized(optionsCache) { optionsCache[ui] = options }
        return options
    }

    /** 语音转写实际传给识别器的语言：偏好为空时跟随设备语言序列的第一个语言。 */
    fun resolveSpeechLanguage(preference: String): String {
        val explicit = normalizeLanguage(preference)
        if (explicit.isNotEmpty()) return explicit
        val app = appContext
        if (app != null) {
            for (locale in systemLocales(app)) {
                val tag = normalizeLanguage(locale.toLanguageTag())
                if (tag.isNotEmpty()) return tag
            }
        }
        return currentLanguage()
    }

    /** 仅测试用：不依赖 Android 的系统语言列表注入。 */
    internal fun setTestSystemLocales(tags: List<String>) {
        testSystemLocales = tags
    }

    @Volatile
    private var testSystemLocales: List<String>? = null

    private fun systemLocales(app: Context): List<Locale> {
        testSystemLocales?.let { tags -> return tags.map { Locale.forLanguageTag(it) } }
        val list = app.resources.configuration.locales
        val result = ArrayList<Locale>()
        for (i in 0 until list.size()) result.add(list[i])
        return result
    }

    private fun currentSystemLocales(): List<Locale> {
        val app = appContext ?: return emptyList()
        return systemLocales(app)
    }

    /** 跟随系统时取第一个有资源的语言；显式语言直接使用自身 tag（纯逻辑，便于单测）。 */
    internal fun resolveEffectiveLanguage(preference: String, systemTags: List<String>): String {
        val explicit = normalizeLanguage(preference)
        if (explicit.isNotEmpty()) return explicit
        for (raw in systemTags) {
            val tag = normalizeLanguage(raw)
            if (tag.isEmpty()) continue
            val covered = resourceLanguageFor(tag)
            if (covered != null) return covered
        }
        return LANG_EN
    }

    private fun resolveEffective(preference: String, system: List<Locale>): String =
        resolveEffectiveLanguage(preference, system.map { it.toLanguageTag() })

    /** tag 对应到实际存在的资源语言：en-* 归 en-US，zh-CN/zh-Hans/zh-SG 归 zh-CN，其余按精确匹配。 */
    private fun resourceLanguageFor(tag: String): String? {
        val normalized = normalizeLanguage(tag)
        if (normalized.isEmpty()) return null
        if (GeneratedLocaleCoverage.translatedKeys.containsKey(normalized)) {
            return if ((GeneratedLocaleCoverage.translatedKeys[normalized] ?: 0) > 0) normalized else null
        }
        val locale = Locale.forLanguageTag(normalized)
        // 地区变体复用同语言基础资源目录（de-DE -> values-de）
        if (GeneratedLocaleCoverage.translatedKeys.containsKey(locale.language)) {
            return if ((GeneratedLocaleCoverage.translatedKeys[locale.language] ?: 0) > 0) locale.language else null
        }
        if (locale.language == "en") {
            return if ((GeneratedLocaleCoverage.translatedKeys[LANG_EN] ?: 0) > 0) LANG_EN else null
        }
        if (locale.language == "zh" && (locale.script == "Hans" || locale.script.isEmpty()) &&
            (locale.country == "CN" || locale.country == "SG" || locale.country.isEmpty())
        ) {
            return if ((GeneratedLocaleCoverage.translatedKeys[LANG_ZH] ?: 0) > 0) LANG_ZH else null
        }
        return null
    }

    private fun resolveInitialPreference(app: Context, prefs: android.content.SharedPreferences, system: List<Locale>): String {
        val systemFirst = system.firstOrNull()?.toLanguageTag().orEmpty()
        if (Build.VERSION.SDK_INT >= 33) {
            val lmTag = readApplicationLocales()
            val migrated = prefs.getBoolean(KEY_LOCALE_MIGRATED, false)
            if (lmTag.isEmpty() && !migrated) {
                val saved = normalizeLanguage(prefs.getString(KEY_LANGUAGE, null))
                val target = migrateSavedLanguage(saved, systemFirst)
                if (target.isNotEmpty()) writeApplicationLocales(target)
                prefs.edit().putBoolean(KEY_LOCALE_MIGRATED, true).putString(KEY_LANGUAGE, target).apply()
                return target
            }
            if (!migrated) prefs.edit().putBoolean(KEY_LOCALE_MIGRATED, true).apply()
            return lmTag
        }
        val migrated = prefs.getBoolean(KEY_LOCALE_MIGRATED, false)
        val saved = normalizeLanguage(prefs.getString(KEY_LANGUAGE, null))
        if (!migrated) {
            val target = migrateSavedLanguage(saved, systemFirst)
            prefs.edit().putBoolean(KEY_LOCALE_MIGRATED, true).putString(KEY_LANGUAGE, target).apply()
            return target
        }
        return saved
    }

    /** 旧版本首次启动会把探测结果写成显式值：与系统语言相同 → 转为跟随系统，不同 → 保留显式指定。 */
    private fun migrateSavedLanguage(saved: String, systemFirstTag: String): String {
        if (saved.isEmpty()) return LANG_FOLLOW_SYSTEM
        val systemTag = normalizeLanguage(systemFirstTag)
        if (systemTag.isEmpty()) return saved
        if (saved == systemTag) return LANG_FOLLOW_SYSTEM
        val savedLang = Locale.forLanguageTag(saved).language
        val systemLang = Locale.forLanguageTag(systemTag).language
        if (savedLang.isNotEmpty() && savedLang == systemLang) return LANG_FOLLOW_SYSTEM
        return saved
    }

    private fun readApplicationLocales(): String {
        val app = appContext ?: return ""
        if (Build.VERSION.SDK_INT < 33) return ""
        return try {
            val manager = app.getSystemService(LocaleManager::class.java)
            val locales = manager?.applicationLocales
            if (locales == null || locales.isEmpty) LANG_FOLLOW_SYSTEM
            else normalizeLanguage(locales.toLanguageTags())
        } catch (e: Exception) {
            FlowLog.w("I18nService", "读取系统应用语言失败", e)
            LANG_FOLLOW_SYSTEM
        }
    }

    private fun writeApplicationLocales(tag: String) {
        val app = appContext ?: return
        if (Build.VERSION.SDK_INT < 33) return
        try {
            val manager = app.getSystemService(LocaleManager::class.java) ?: return
            manager.applicationLocales = if (tag.isEmpty()) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(tag)
            }
        } catch (e: Exception) {
            FlowLog.w("I18nService", "写入系统应用语言失败", e)
        }
    }

    /** 让日期格式化、TTS 等使用 Locale.getDefault() 的调用与界面语言保持一致。 */
    private fun applyProcessLocale(lang: String) {
        try {
            Locale.setDefault(Locale.forLanguageTag(lang.ifEmpty { LANG_EN }))
        } catch (e: Exception) {
            FlowLog.w("I18nService", "设置进程语言失败", e)
        }
    }

    private fun invalidateCaches() {
        cachedResources = null
        cachedLang = null
        synchronized(optionsCache) { optionsCache.clear() }
    }

    private fun localeListFor(lang: String): LocaleList {
        val effective = Locale.forLanguageTag(lang.ifEmpty { LANG_EN })
        val fallback = Locale.forLanguageTag(LANG_EN)
        return if (effective.toLanguageTag() == fallback.toLanguageTag()) {
            LocaleList(effective)
        } else {
            LocaleList(effective, fallback)
        }
    }

    fun get(resId: Int, vararg args: String): String {
        val p = provider
        if (p != null) return p(resId, args)
        val res = resources()
        return if (args.isEmpty()) res.getString(resId) else res.getString(resId, *args)
    }

    fun getQuantity(resId: Int, quantity: Int, vararg args: String): String {
        val p = provider
        if (p != null) return p(resId, args)
        val res = resources()
        return res.getQuantityString(resId, quantity, *args)
    }

    /**
     * 取当前应用语言的资源：按进程内有效语言构造配置上下文（显式语言 + 英文回退），
     * 不依赖 Activity / AppCompat 的实际配置，因此语言切换后立即生效（桌面小组件、通知等同样适用）。
     * 无参调用会缓存结果并读取 Composable 快照状态，在组合期调用时自动建立语言依赖。
     */
    fun resources(context: Context? = null): Resources {
        val ctx = (context?.applicationContext ?: appContext)
            ?: throw IllegalStateException("I18nService.init() 尚未调用")
        val lang = currentLanguage()
        if (context == null) {
            val cached = cachedResources
            if (cached != null && cachedLang == lang) return cached
        }
        val config = Configuration(ctx.resources.configuration)
        config.setLocales(localeListFor(lang))
        val res = ctx.createConfigurationContext(config).resources
        if (context == null) {
            synchronized(this) {
                cachedResources = res
                cachedLang = lang
            }
        }
        return res
    }
}
