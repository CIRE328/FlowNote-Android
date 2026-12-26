package com.flownote.learning.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * kotlinx.serialization JSON 树 API 的容错读取工具：
 * 语义对齐原先的 org.json（optString/optInt/optLong/optDouble/optBoolean/optJSONArray/optJSONObject），
 * 字段缺失、类型不符或 JSON 非法时回落默认值，解析失败返回 null 由调用方降级。
 */

internal fun parseJsonObject(text: String): JsonObject? =
    try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (e: Exception) {
        null
    }

internal fun parseJsonArray(text: String): JsonArray? =
    try {
        Json.parseToJsonElement(text) as? JsonArray
    } catch (e: Exception) {
        null
    }

/** 数组中为对象的元素（其余元素跳过）。 */
internal fun JsonArray.objects(): List<JsonObject> = mapNotNull { it as? JsonObject }

/** 数组中的字符串元素（其余元素跳过），对应 org.json 的 `opt(i) as? String`。 */
internal fun JsonArray.strings(): List<String> =
    mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }

/** 仅当字段是 JSON 字符串时返回内容，否则 null，对应 org.json 的 `opt(name) as? String`。 */
internal fun JsonObject.stringStrictOrNull(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** 仅当字段是 JSON 数字时返回其值，否则 null，对应 org.json 的 `opt(name) as? Number`。 */
internal fun JsonObject.numberStrictOrNull(name: String): Double? =
    (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()

/** 仅当字段是 JSON 布尔时返回其值，否则 null，对应 org.json 的 `opt(name) as? Boolean`。 */
internal fun JsonObject.booleanStrictOrNull(name: String): Boolean? {
    val primitive = this[name] as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    return when {
        primitive.content.equals("true", ignoreCase = true) -> true
        primitive.content.equals("false", ignoreCase = true) -> false
        else -> null
    }
}

internal fun JsonObject.stringOrNull(name: String): String? {
    val element = this[name] ?: return null
    if (element is JsonNull) return null
    val primitive = element as? JsonPrimitive ?: return element.toString()
    return primitive.content
}

internal fun JsonObject.string(name: String, default: String = ""): String = stringOrNull(name) ?: default

internal fun JsonObject.numberOrNull(name: String): Double? {
    val element = this[name] ?: return null
    if (element is JsonNull) return null
    val primitive = element as? JsonPrimitive ?: return null
    return primitive.content.toDoubleOrNull()
}

internal fun JsonObject.double(name: String, default: Double = 0.0): Double {
    val value = numberOrNull(name) ?: return default
    return if (value.isFinite()) value else default
}

internal fun JsonObject.long(name: String, default: Long = 0L): Long {
    val value = numberOrNull(name) ?: return default
    return if (value.isFinite()) value.toLong() else default
}

internal fun JsonObject.int(name: String, default: Int = 0): Int {
    val value = numberOrNull(name) ?: return default
    return if (value.isFinite()) value.toInt() else default
}

internal fun JsonObject.boolean(name: String, default: Boolean = false): Boolean {
    val text = stringOrNull(name) ?: return default
    return when {
        text.equals("true", ignoreCase = true) -> true
        text.equals("false", ignoreCase = true) -> false
        else -> default
    }
}

internal fun JsonObject.array(name: String): JsonArray? = this[name] as? JsonArray

internal fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject

/** 返回替换/新增单个字段后的新对象（JsonObject 不可变）。 */
internal fun JsonObject.with(name: String, value: JsonElement): JsonObject = JsonObject(this + (name to value))
