package com.flownote.learning.model

import java.util.Locale

/**
 * 统一的回复语言指令构造器（D3）。
 *
 * - 中文（zh-CN）与英文（en-US）保留原有提示词基线；
 * - 其它 locale 使用英文基础提示词 + 明确的回复语言指令，目标语言名由 tag 解析后写入指令，
 *   所有云端 LLM 功能（优化、疑点、资料整理、计划、画像问答、翻译）都从这里取指令，避免遗漏。
 */
object LanguageDirective {
    private const val ENGLISH_FALLBACK = LANG_EN

    fun currentTag(): String = normalizeLanguage(currentLanguage()).ifEmpty { ENGLISH_FALLBACK }

    /** 仅 zh-CN 使用中文提示词基线；其余语言（含英文及其它 locale）使用英文基线。 */
    fun useChineseBase(): Boolean = currentTag() == LANG_ZH

    /** 英文基线提示词后需要追加的回复语言指令；zh-CN / en-US 返回空串。 */
    fun instructionFor(tag: String = currentTag()): String {
        val normalized = normalizeLanguage(tag).ifEmpty { ENGLISH_FALLBACK }
        if (normalized == LANG_ZH || normalized == LANG_EN) return ""
        return "\n\nIMPORTANT: Write your entire response in ${languageName(normalized)} (${normalized}), not in English."
    }

    /** 语言 tag 的英文展示名，用于写给模型的指令。 */
    fun languageName(tag: String): String {
        val normalized = normalizeLanguage(tag).ifEmpty { ENGLISH_FALLBACK }
        val locale = Locale.forLanguageTag(normalized)
        return locale.getDisplayName(Locale.ENGLISH).ifBlank { normalized }
    }

    /** 翻译目标语言：按目标 tag 生成系统提示与用户提示（只输出译文本身）。 */
    fun translationMessages(text: String, targetTagOrName: String): List<LLMMessage> {
        val normalized = normalizeLanguage(targetTagOrName)
        val targetName = if (normalized.isNotEmpty()) languageName(normalized) else targetTagOrName
        return listOf(
            LLMMessage(
                "system",
                "You are a translation assistant. Output only the translated text itself, without explanations, notes, the original text or quotes."
            ),
            LLMMessage("user", "Translate the following content into $targetName:\n\n$text")
        )
    }
}
