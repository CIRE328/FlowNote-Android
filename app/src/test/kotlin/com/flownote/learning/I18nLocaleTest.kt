package com.flownote.learning

import com.flownote.learning.model.GeneratedLanguageLexicon
import com.flownote.learning.model.GeneratedLocaleCoverage
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LANG_EN
import com.flownote.learning.model.LANG_ZH
import com.flownote.learning.model.LanguageDirective
import com.flownote.learning.model.LocaleCatalog
import com.flownote.learning.model.currentLanguage
import com.flownote.learning.model.normalizeLanguage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 多语言核心：tag 归一化、跟随系统解析、回退链、覆盖率判定与回复语言指令。 */
class I18nLocaleTest {

    @Before
    fun setUp() {
        I18nService.setTestLanguage(LANG_ZH)
    }

    @After
    fun tearDown() {
        I18nService.setTestLanguage(null)
        I18nService.setTestSystemLocales(emptyList())
    }

    @Test
    fun normalizeLanguage_keepsArbitraryTagsAndNormalizesZhEn() {
        assertEquals("", normalizeLanguage(null))
        assertEquals("", normalizeLanguage(""))
        assertEquals("", normalizeLanguage("und"))
        assertEquals(LANG_ZH, normalizeLanguage("zh"))
        assertEquals(LANG_ZH, normalizeLanguage("zh_CN"))
        assertEquals(LANG_ZH, normalizeLanguage("zh-rCN"))
        assertEquals(LANG_ZH, normalizeLanguage("zh-Hans-CN"))
        assertEquals(LANG_EN, normalizeLanguage("en"))
        assertEquals(LANG_EN, normalizeLanguage("en-US"))
        assertEquals("de-DE", normalizeLanguage("de-DE"))
        assertEquals("zh-TW", normalizeLanguage("zh-TW"))
        assertEquals("sr-Latn", normalizeLanguage("sr-Latn"))
    }

    @Test
    fun followSystem_picksFirstLanguageWithResourcesOrEnglish() {
        // 第一个有资源的语言（fr-FR 复用基础 values-fr）直接命中
        assertEquals("fr", I18nService.resolveEffectiveLanguage("", listOf("fr-FR", "zh-CN", "en-US")))
        // 全部为无资源的小语种（端点不支持）时回退英文
        assertEquals(LANG_EN, I18nService.resolveEffectiveLanguage("", listOf("agq", "ast")))
        assertEquals(LANG_EN, I18nService.resolveEffectiveLanguage("", listOf("en-GB")))
        // zh-TW 现在有独立完整资源，跟随系统直接命中 zh-TW
        assertEquals("zh-TW", I18nService.resolveEffectiveLanguage("", listOf("zh-TW")))
        // 端点不支持的小语种（无资源）回退英文
        assertEquals(LANG_EN, I18nService.resolveEffectiveLanguage("", listOf("agq")))
        // 显式选择任意语言都保留自身 tag（有资源时）
        assertEquals("de-DE", I18nService.resolveEffectiveLanguage("de-DE", listOf("zh-CN")))
    }

    @Test
    fun coverageFlagsIncompleteLanguages() {
        assertTrue(LocaleCatalog.isComplete(LANG_ZH))
        assertTrue(LocaleCatalog.isComplete(LANG_EN))
        assertTrue(LocaleCatalog.isComplete("en-GB"))
        assertTrue(LocaleCatalog.isComplete("de-DE"))
        assertTrue(LocaleCatalog.isComplete("zh-TW"))
        assertTrue(LocaleCatalog.isComplete("ar"))
        assertFalse(LocaleCatalog.isComplete("agq"))
        assertTrue(LocaleCatalog.isIncomplete("agq"))
    }

    @Test
    fun languageCatalog_listsDeviceLanguagesWithLocalizedNames() {
        val options = LocaleCatalog.buildOptions(LANG_EN)
        assertTrue(options.any { it.tag == LANG_EN })
        assertTrue(options.any { it.tag == "de-DE" })
        assertTrue(options.any { it.tag == LANG_ZH })
        assertEquals(options.map { it.tag.lowercase() }.distinct().size, options.size)
        val de = options.first { it.tag == "de-DE" }
        assertFalse(de.incomplete)
        val agq = options.firstOrNull { it.tag == "agq" }
        assertTrue(agq == null || agq.incomplete)
    }

    @Test
    fun languageOptions_useNativePrimaryNameAndLocalizedSubtitle() {
        val options = LocaleCatalog.buildOptions(LANG_ZH)
        val de = options.first { it.tag == "de-DE" }
        assertTrue(de.label.contains("Deutsch"))
        assertTrue(de.localizedLabel.contains("德"))
        assertEquals("日本語", LocaleCatalog.nativeName("ja"))
        // 未翻译语言回退英文展示副行译名
        assertEquals(Locale.ENGLISH.language, LocaleCatalog.displayLocaleFor("agq").language)
    }

    @Test
    fun nonChineseEnglishLocale_usesEnglishBasePlusResponseLanguageDirective() {
        I18nService.setTestLanguage("de-DE")
        assertEquals("de-DE", currentLanguage())
        assertFalse(LanguageDirective.useChineseBase())
        val instruction = LanguageDirective.instructionFor()
        assertTrue(instruction.contains("German"))
        assertTrue(instruction.contains("de-DE"))

        I18nService.setTestLanguage(LANG_EN)
        assertEquals("", LanguageDirective.instructionFor())

        I18nService.setTestLanguage(LANG_ZH)
        assertTrue(LanguageDirective.useChineseBase())
        assertEquals("", LanguageDirective.instructionFor())
    }

    @Test
    fun everyTranslatedLocale_hasGeneratedRuleLexicon() {
        val missing = GeneratedLocaleCoverage.translatedKeys.keys.filter { GeneratedLanguageLexicon.forTag(it) == null }
        assertTrue("缺少规则词表: $missing", missing.isEmpty())
        val th = GeneratedLanguageLexicon.forTag("th")
        assertTrue(th != null && th.uncertain.isNotEmpty() && th.question.isNotEmpty() && th.stopWords.isNotEmpty())
        val vi = GeneratedLanguageLexicon.forTag("vi")
        assertTrue(vi != null && vi.question.isNotEmpty())
        val tr = GeneratedLanguageLexicon.forTag("tr")
        assertTrue(tr != null && tr.question.isNotEmpty())
    }

    @Test
    fun translationMessages_useTargetLanguageTag() {
        val messages = LanguageDirective.translationMessages("你好", "de-DE")
        assertTrue(messages.last().content.contains("German"))
        assertTrue(messages.last().content.contains("你好"))
    }
}
