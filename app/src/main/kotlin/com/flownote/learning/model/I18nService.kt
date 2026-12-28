package com.flownote.learning.model

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import androidx.compose.runtime.mutableStateOf
import java.util.Locale

const val LANG_ZH: String = "zh-CN"
const val LANG_EN: String = "en-US"

fun normalizeLanguage(lang: String?): String = if (lang == LANG_EN) LANG_EN else LANG_ZH

/** 当前应用语言：进程内语言状态，启动时由 [I18nService.init] 从本地记录恢复。 */
fun currentLanguage(): String = I18nService.currentLanguage()

/** 按资源 id 取当前语言文案，args 依次填充 %1$s、%2$s…。 */
fun t(resId: Int, vararg args: String): String = I18nService.get(resId, *args)

/**
 * 应用内语言（中 / 英）。
 *
 * 切换语言不再调用 AppCompat per-app locales 触发 Activity 重建，而是只更新进程内的
 * 语言快照：[languageState] 是 Compose 快照状态，[t] 读它取文案，因此所有界面文案会在
 * 一次重组内原地切换，不会出现窗口销毁重建的闪烁、也不会丢失当前 Tab / 滚动位置 / 弹窗状态。
 *
 * 存储：语言单独保存在 SharedPreferences 文件 `flownote_ui`（不随「清除所有信息」清空），
 * 在 [init] 中同步读取，保证冷启动首帧即为正确语言。
 */
object I18nService {
    private const val PREFS_NAME = "flownote_ui"
    private const val KEY_LANGUAGE = "language"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var cachedResources: Resources? = null

    @Volatile
    private var cachedLang: String? = null

    /** 进程内当前语言；Compose 在组合期读取它，值变化时触发重组。 */
    private val languageState = mutableStateOf(LANG_ZH)

    /** 单元测试用：纯 JVM 环境没有 AppCompat 运行环境，由测试注入语言与字符串提供器。 */
    @Volatile
    private var provider: ((Int, Array<out String>) -> String)? = null

    @Volatile
    private var testLanguage: String? = null

    /** 应用启动时注入上下文并恢复上次选择的语言（未设置时跟随系统语言）；必须在首个 Activity 创建之前调用。 */
    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_LANGUAGE, null)
        // Configuration.locales 为 @NonNull LocaleList；空列表时回落到空串
        val systemLang = app.resources.configuration.locales.takeIf { !it.isEmpty }
            ?.get(0)?.language.orEmpty()
        val initial = if (!saved.isNullOrEmpty()) normalizeLanguage(saved) else languageOf(systemLang)
        languageState.value = initial
        cachedResources = null
        cachedLang = null
        if (saved.isNullOrEmpty()) prefs.edit().putString(KEY_LANGUAGE, initial).apply()
        applyProcessLocale(initial)
        // 这里不调用 AppCompatDelegate.setApplicationLocales：API 33+ 上它会写系统 LocaleManager，
        // 可能异步触发正在运行的 Activity 重建（反而制造闪烁）。Activity 自身的资源改为在
        // MainActivity.attachBaseContext 里用 [localizedContext] 按进程内语言包装。
    }

    /** 让 Activity 自身的 Resources / Configuration 跟随进程内语言（MainActivity.attachBaseContext 调用）。 */
    fun localizedContext(base: Context): Context {
        val lang = currentLanguage()
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList.forLanguageTags(lang))
        return base.createConfigurationContext(config)
    }

    /** 仅单元测试使用：注入不依赖 Android 的字符串提供器；传 null 恢复真实资源。 */
    fun setTestProvider(p: ((Int, Array<out String>) -> String)?) {
        provider = p
    }

    /** 仅单元测试使用：注入当前语言；传 null 恢复进程内语言状态。 */
    fun setTestLanguage(lang: String?) {
        testLanguage = lang?.let { normalizeLanguage(it) }
    }

    /**
     * 切换应用语言：只更新进程内语言状态并持久化，不重建 Activity。
     * 界面文案通过 [t] 读取快照状态，在一次重组内原地切换。
     */
    fun apply(lang: String) {
        val normalized = normalizeLanguage(lang)
        if (normalized == languageState.value) return
        languageState.value = normalized
        cachedResources = null
        cachedLang = null
        applyProcessLocale(normalized)
        appContext?.let { ctx ->
            try {
                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putString(KEY_LANGUAGE, normalized).apply()
            } catch (e: Exception) {
                FlowLog.w("I18nService", "保存语言设置失败", e)
            }
        }
    }

    /** 让日期格式化、TTS 等使用 Locale.getDefault() 的调用与界面语言保持一致。 */
    private fun applyProcessLocale(lang: String) {
        try {
            Locale.setDefault(Locale.forLanguageTag(lang))
        } catch (e: Exception) {
            FlowLog.w("I18nService", "设置进程语言失败", e)
        }
    }

    fun currentLanguage(): String {
        testLanguage?.let { return it }
        return languageState.value
    }

    private fun languageOf(tags: String): String =
        if (tags.startsWith("en", ignoreCase = true)) LANG_EN else LANG_ZH

    fun get(resId: Int, vararg args: String): String {
        val p = provider
        if (p != null) return p(resId, args)
        val res = resources()
        return if (args.isEmpty()) res.getString(resId) else res.getString(resId, *args)
    }

    /**
     * 取当前应用语言的资源：按进程内语言构造配置上下文，不依赖 Activity / AppCompat 的
     * 实际配置，因此语言切换后立即生效（桌面小组件、通知等脱离界面的调用方同样适用）。
     * 无参调用会缓存结果并读取 [languageState]，在组合期调用时自动建立语言依赖。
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
        config.setLocales(LocaleList.forLanguageTags(lang))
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
