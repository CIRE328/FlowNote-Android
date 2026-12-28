package com.flownote.learning

import java.io.File
import java.util.Locale

/**
 * 纯 JVM 单测用的字符串提供器。
 *
 * 与 TestSuiteTest 内的私有实现等价，单独放一份供新增的用例测试复用
 * （Kotlin 顶层 private 声明不能跨文件引用）。
 *
 * 与原实现的差别：找不到资源 id 或键时返回占位文本而不是抛异常——
 * 用例测试只关心编排结果，不应该因为某条文案缺失而整体失败。
 */
internal object DomainTestStrings {

    private val moduleDir: File by lazy {
        var dir = File(System.getProperty("user.dir"))
        while (dir.parentFile != null &&
            !File(dir, "src/main/res/values/strings.xml").exists() &&
            !File(dir, "app/src/main/res/values/strings.xml").exists()
        ) dir = dir.parentFile
        if (File(dir, "src/main/res/values/strings.xml").exists()) dir else File(dir, "app")
    }

    // 默认 values/ 已迁为英文回退，简体中文位于 values-zh-rCN/。
    private val zh: Map<String, String> by lazy { parse(File(moduleDir, "src/main/res/values-zh-rCN/strings.xml")) }

    private val idToKey: Map<Int, String> by lazy {
        val map = HashMap<Int, String>()
        for (field in R.string::class.java.fields) map[field.getInt(null)] = field.name
        map
    }

    fun provide(resId: Int, args: Array<out String>): String {
        val key = idToKey[resId] ?: return "res#" + resId
        val raw = zh[key] ?: return key
        if (args.isEmpty()) return raw
        return try {
            raw.format(Locale.US, *args)
        } catch (e: Exception) {
            raw
        }
    }

    private fun parse(file: File): Map<String, String> {
        val re = Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
        return re.findAll(file.readText(Charsets.UTF_8)).associate { it.groupValues[1] to unescape(it.groupValues[2]) }
    }

    private fun unescape(raw: String): String {
        var s = raw.trim()
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length - 1)
        s = s.replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        s = Regex("\\\\u([0-9a-fA-F]{4})").replace(s) { it.groupValues[1].toInt(16).toChar().toString() }
        return s.replace("\\n", "\n").replace("\\t", "\t").replace("\\'", "'").replace("\\\"", "\"")
    }
}
