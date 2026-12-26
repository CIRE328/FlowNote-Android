package com.flownote.learning.model

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

const val LANG_ZH: String = "zh-CN"
const val LANG_EN: String = "en-US"

fun normalizeLanguage(lang: String?): String = if (lang == LANG_EN) LANG_EN else LANG_ZH

/** 当前应用语言：读取 AppCompat 的 per-app locales，未显式设置时跟随系统语言。 */
fun currentLanguage(): String = I18nService.currentLanguage()

/** 按资源 id 取当前语言文案，args 依次填充 %1$s、%2$s…。 */
fun t(resId: Int, vararg args: String): String = I18nService.get(resId, *args)

object I18nService {
    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var cachedResources: Resources? = null

    @Volatile
    private var cachedTags: String? = null

    /** 单元测试用：纯 JVM 环境没有 AppCompat 运行环境，由测试注入语言与字符串提供器。 */
    @Volatile
    private var provider: ((Int, Array<out String>) -> String)? = null

    @Volatile
    private var testLanguage: String? = null

    /** 应用启动时注入上下文，供脱离界面的调用方（模型层、桌面小组件）取当前语言资源。 */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** 仅单元测试使用：注入不依赖 Android 的字符串提供器；传 null 恢复真实资源。 */
    fun setTestProvider(p: ((Int, Array<out String>) -> String)?) {
        provider = p
    }

    /** 仅单元测试使用：注入当前语言；传 null 恢复读取 AppCompat 的 per-app locales。 */
    fun setTestLanguage(lang: String?) {
        testLanguage = lang?.let { normalizeLanguage(it) }
    }

    /** 切换应用语言：交由 AppCompat 官方 per-app locales 处理（自动持久化并重建 Activity）。 */
    fun apply(lang: String) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(normalizeLanguage(lang)))
    }

    fun currentLanguage(): String {
        testLanguage?.let { return it }
        val tags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        if (tags.isNotEmpty()) return languageOf(tags)
        val system = appContext?.resources?.configuration?.locales?.get(0)?.language.orEmpty()
        return languageOf(system)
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
     * 取当前应用语言的资源。API 33+ 的应用级 context 已跟随 per-app locales；
     * API 31/32 上 AppCompat 只作用于 Activity，因此这里按 AppCompat 的语言列表重建配置上下文。
     */
    fun resources(context: Context? = null): Resources {
        val ctx = (context?.applicationContext ?: appContext)
            ?: throw IllegalStateException("I18nService.init() 尚未调用")
        val tags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        if (context == null) {
            val cached = cachedResources
            if (cached != null && cachedTags == tags) return cached
        }
        val res = if (tags.isEmpty()) {
            ctx.resources
        } else {
            val config = Configuration(ctx.resources.configuration)
            config.setLocales(LocaleList.forLanguageTags(tags))
            ctx.createConfigurationContext(config).resources
        }
        if (context == null) {
            synchronized(this) {
                cachedResources = res
                cachedTags = tags
            }
        }
        return res
    }
}
