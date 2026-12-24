package com.flownote.learning.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object MaterialLang {
    const val ZH = "zh"
    const val EN = "en"
    const val OTHER = "other"

    fun label(v: String): String = when (v) {
        EN -> t("英文")
        OTHER -> t("其他语种")
        else -> t("中文")
    }
}

object MaterialOrigin {
    const val PASTE = "paste"
    const val OCR = "ocr"
    const val ASR = "asr"
    const val IMPORT = "import"
    const val HANDWRITING = "handwriting"

    fun label(v: String): String = when (v) {
        OCR -> t("图片识别")
        ASR -> t("语音转写")
        IMPORT -> t("文件导入")
        HANDWRITING -> t("手写笔记")
        else -> t("手动录入")
    }
}

data class MaterialItem(
    var id: String = "",
    var title: String = "",
    var content: String = "",
    var course: String = "",
    var scene: String = "",
    var lang: String = MaterialLang.ZH,
    var origin: String = MaterialOrigin.PASTE,
    var category: String = "",
    var summary: String = "",
    var mediaUri: String = "",
    var createdAt: Long = 0,
    /** 非空表示这条资料是已入库笔记的自动镜像，不计入“上传资料”统计。 */
    var mirrorNoteId: String = "",
    /** 从文件导入时保留的原始文件沙箱地址（file://...），用于正文下方展示与系统方式打开。 */
    var fileUri: String = "",
    /** 原始文件名，仅用于展示。 */
    var fileName: String = ""
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("id", id)
        o.put("title", title)
        o.put("content", content)
        o.put("course", course)
        o.put("scene", scene)
        o.put("lang", lang)
        o.put("origin", origin)
        o.put("category", category)
        o.put("summary", summary)
        o.put("mediaUri", mediaUri)
        o.put("createdAt", createdAt)
        o.put("mirrorNoteId", mirrorNoteId)
        o.put("fileUri", fileUri)
        o.put("fileName", fileName)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): MaterialItem = MaterialItem(
            id = o.optString("id", ""),
            title = o.optString("title", ""),
            content = o.optString("content", ""),
            course = o.optString("course", ""),
            scene = o.optString("scene", ""),
            lang = o.optString("lang", MaterialLang.ZH),
            origin = o.optString("origin", MaterialOrigin.PASTE),
            category = o.optString("category", ""),
            summary = o.optString("summary", ""),
            mediaUri = o.optString("mediaUri", ""),
            createdAt = o.optLong("createdAt", 0),
            mirrorNoteId = o.optString("mirrorNoteId", ""),
            fileUri = o.optString("fileUri", ""),
            fileName = o.optString("fileName", "")
        )
    }
}

data class MaterialCategory(
    var name: String = "",
    var itemIds: MutableList<String> = ArrayList(),
    var reason: String = ""
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("name", name)
        o.put("itemIds", JSONArray(itemIds))
        o.put("reason", reason)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): MaterialCategory {
            val ids = ArrayList<String>()
            val arr = o.optJSONArray("itemIds")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val id = arr.opt(i) as? String
                    if (id != null) ids.add(id)
                }
            }
            return MaterialCategory(o.optString("name", ""), ids, o.optString("reason", ""))
        }
    }
}

data class MaterialBackup(val item: MaterialItem?, val categories: List<MaterialCategory>)

data class OrganizeResult(
    var ok: Boolean = false,
    var categories: MutableList<MaterialCategory> = ArrayList(),
    var webUsed: Boolean = false,
    var webSources: MutableList<String> = ArrayList(),
    var foreignNotes: MutableList<String> = ArrayList(),
    var summaries: MutableList<String> = ArrayList(),
    var duplicateHints: MutableList<String> = ArrayList(),
    var source: String = "",
    var degraded: Boolean = false,
    var citation: String = "",
    var usedDimensions: List<String> = emptyList(),
    var error: String = "",
    var cancelled: Boolean = false
)

fun emptyOrganizeResult(): OrganizeResult = OrganizeResult()

data class MaterialStats(
    var total: Int = 0,
    var zh: Int = 0,
    var en: Int = 0,
    var other: Int = 0,
    var inClass: Int = 0,
    var afterClass: Int = 0,
    var categorized: Int = 0,
    var topCategories: MutableList<String> = ArrayList()
)

object MaterialStore {
    private const val KEY_ITEMS = "flownote_materials_json"
    private const val KEY_CATEGORIES = "flownote_material_cats_json"
    private const val KEY_VERSION = "flownote_materials_version"
    private val mutex = Mutex()

    suspend fun all(): List<MaterialItem> {
        val json = StorageService.getString(KEY_ITEMS, "")
        if (json.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            try {
                val arr = JSONArray(json)
                val result = ArrayList<MaterialItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val item = MaterialItem.fromJson(o)
                    // 旧版本镜像到资料库的标题可能带 mm:ss 计时，读取时清理掉（新格式创建时间会自动保留）
                    item.title = sanitizeMaterialTitle(item.title)
                    result.add(item)
                }
                result
            } catch (e: Exception) {
                StorageService.putString("flownote_materials_corrupt", json)
                emptyList()
            }
        }
    }

    private fun itemsToJson(list: List<MaterialItem>): String {
        val arr = JSONArray()
        for (m in list) arr.put(m.toJson())
        return arr.toString()
    }

    private suspend fun itemsJsonString(): String = StorageService.getString(KEY_ITEMS, "")

    private suspend fun categoriesJsonString(): String = StorageService.getString(KEY_CATEGORIES, "")

    private suspend fun addUnlocked(item: MaterialItem): Boolean {
        val prevJson = itemsJsonString()
        val list = all().toMutableList()
        list.add(item)
        val itemsOk = StorageService.putStringChecked(KEY_ITEMS, itemsToJson(list))
        if (!itemsOk) return false
        if (!bumpVersion()) {
            StorageService.putStringChecked(KEY_ITEMS, prevJson)
            return false
        }
        return true
    }

    suspend fun add(item: MaterialItem): Boolean {
        var ok = false
        mutex.withLock { ok = addUnlocked(item) }
        return ok
    }

    /** 由笔记文本粗略判断语种，用于镜像资料的语种统计。 */
    internal fun detectLang(text: String): String {
        var cjk = 0
        var latin = 0
        for (ch in text) {
            when {
                ch.code in 0x4E00..0x9FFF -> cjk++
                ch in 'a'..'z' || ch in 'A'..'Z' -> latin++
            }
        }
        return when {
            cjk > 0 && cjk >= latin / 3 -> MaterialLang.ZH
            latin >= 3 -> MaterialLang.EN
            cjk > 0 -> MaterialLang.ZH
            else -> MaterialLang.OTHER
        }
    }

    suspend fun ensureFromNote(note: NoteItem, course: String, scene: String, sessionCreatedAt: Long = 0L): Boolean {
        var ok = false
        mutex.withLock {
            // 旧数据 createdAt=0 且未提供会话创建时间时，不能把相对偏移 timestamp 当成 1970 年写入。
            val createdTs = when {
                note.createdAt > 0 -> note.createdAt
                sessionCreatedAt > 0 -> sessionCreatedAt + note.timestamp
                else -> System.currentTimeMillis()
            }.takeIf { it > 0 } ?: System.currentTimeMillis()
            val normScene = if (scene == StudyScene.AFTER_CLASS) StudyScene.AFTER_CLASS else StudyScene.IN_CLASS
            val lang = detectLang(note.text)
            val list = all().toMutableList()
            val idx = list.indexOfFirst { it.id == note.id }
            if (idx >= 0) {
                val m = list[idx]
                val updated = m.copy(
                    content = note.text,
                    course = course.trim(),
                    scene = normScene,
                    lang = lang,
                    mediaUri = if (note.mediaType == MediaType.IMAGE && note.mediaUri.isNotEmpty()) note.mediaUri else m.mediaUri,
                    createdAt = createdTs,
                    mirrorNoteId = note.id
                )
                if (updated != m) {
                    val prevJson = itemsJsonString()
                    list[idx] = updated
                    val itemsOk = StorageService.putStringChecked(KEY_ITEMS, itemsToJson(list))
                    ok = if (!itemsOk) false else if (bumpVersion()) true else {
                        StorageService.putStringChecked(KEY_ITEMS, prevJson)
                        false
                    }
                } else {
                    ok = true
                }
                return@withLock
            }
            val hasImage = note.mediaType == MediaType.IMAGE && note.mediaUri.isNotEmpty()
            ok = addUnlocked(
                MaterialItem(
                    id = note.id,
                    title = note.sourceLabel() + " · " + formatDateTime(createdTs),
                    content = note.text,
                    course = course.trim(),
                    scene = normScene,
                    lang = lang,
                    origin = originForNoteSource(note.source),
                    category = "",
                    summary = "",
                    mediaUri = if (hasImage) note.mediaUri else "",
                    createdAt = createdTs,
                    mirrorNoteId = note.id
                )
            )
        }
        return ok
    }

    private fun originForNoteSource(source: NoteSource): String = when (source) {
        NoteSource.OCR -> MaterialOrigin.OCR
        NoteSource.AUDIO, NoteSource.RECORDING -> MaterialOrigin.ASR
        NoteSource.DOCUMENT, NoteSource.MEDIA -> MaterialOrigin.IMPORT
        NoteSource.HANDWRITING -> MaterialOrigin.HANDWRITING
        else -> MaterialOrigin.PASTE
    }

    suspend fun update(item: MaterialItem): Boolean {
        var ok = false
        mutex.withLock {
            val prevJson = itemsJsonString()
            val list = all()
            if (list.none { it.id == item.id }) return@withLock
            val next = list.map { if (it.id == item.id) item else it }
            val itemsOk = StorageService.putStringChecked(KEY_ITEMS, itemsToJson(next))
            ok = if (!itemsOk) false else if (bumpVersion()) true else {
                StorageService.putStringChecked(KEY_ITEMS, prevJson)
                false
            }
        }
        return ok
    }

    suspend fun applyCategories(categories: List<MaterialCategory>): Boolean {
        if (categories.isEmpty()) return false
        var ok = false
        mutex.withLock {
            val prevItems = itemsJsonString()
            val prevCats = categoriesJsonString()
            val list = all()
            val next = list.map { m ->
                var cat = ""
                for (c in categories) {
                    if (c.itemIds.contains(m.id)) cat = c.name
                }
                m.copy(category = cat)
            }
            val itemsOk = StorageService.putStringChecked(KEY_ITEMS, itemsToJson(next))
            if (!itemsOk) return@withLock
            val catsArr = JSONArray()
            for (c in categories) catsArr.put(c.toJson())
            val catsOk = StorageService.putStringChecked(KEY_CATEGORIES, catsArr.toString())
            if (!catsOk) {
                StorageService.putStringChecked(KEY_ITEMS, prevItems)
                return@withLock
            }
            if (!bumpVersion()) {
                StorageService.putStringChecked(KEY_ITEMS, prevItems)
                StorageService.putStringChecked(KEY_CATEGORIES, prevCats)
                return@withLock
            }
            ok = true
        }
        return ok
    }

    suspend fun categories(): List<MaterialCategory> {
        val json = StorageService.getString(KEY_CATEGORIES, "")
        if (json.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val result = ArrayList<MaterialCategory>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                result.add(MaterialCategory.fromJson(o))
            }
            result
        } catch (e: Exception) {
            emptyList()
        }
    }

    suspend fun snapshot(id: String): MaterialBackup {
        val item = all().firstOrNull { it.id == id }
        return MaterialBackup(item, categories())
    }

    suspend fun restoreSnapshot(id: String, backup: MaterialBackup): Boolean {
        var ok = false
        mutex.withLock {
            val prevItems = itemsJsonString()
            val prevCats = categoriesJsonString()
            val list = all()
            val next = ArrayList<MaterialItem>()
            var existing = false
            for (m in list) {
                if (m.id == id) {
                    existing = true
                    if (backup.item != null) next.add(backup.item)
                } else next.add(m)
            }
            if (!existing && backup.item != null) next.add(backup.item)
            val itemsOk = StorageService.putStringChecked(KEY_ITEMS, itemsToJson(next))
            if (!itemsOk) return@withLock
            val catsArr = JSONArray()
            for (c in backup.categories) catsArr.put(c.toJson())
            val catsOk = StorageService.putStringChecked(KEY_CATEGORIES, catsArr.toString())
            if (!catsOk) {
                StorageService.putStringChecked(KEY_ITEMS, prevItems)
                return@withLock
            }
            if (!bumpVersion()) {
                StorageService.putStringChecked(KEY_ITEMS, prevItems)
                StorageService.putStringChecked(KEY_CATEGORIES, prevCats)
                return@withLock
            }
            ok = true
        }
        return ok
    }

    suspend fun remove(id: String): Boolean = removeMany(listOf(id))

    suspend fun removeMany(ids: List<String>): Boolean {
        if (ids.isEmpty()) return true
        var ok = false
        mutex.withLock {
            val prevItems = itemsJsonString()
            val prevCats = categoriesJsonString()
            val list = all()
            val next = list.filter { !ids.contains(it.id) }
            val itemsOk = StorageService.putStringChecked(KEY_ITEMS, itemsToJson(next))
            if (!itemsOk) return@withLock
            var catsOk = true
            var catsChanged = false
            val cats = categories()
            if (cats.isNotEmpty()) {
                val nextCats = ArrayList<MaterialCategory>()
                var changed = false
                for (c in cats) {
                    val keepIds = c.itemIds.filter { !ids.contains(it) }.toMutableList()
                    if (keepIds.size != c.itemIds.size) changed = true
                    if (keepIds.isNotEmpty()) {
                        nextCats.add(MaterialCategory(c.name, keepIds, c.reason))
                    } else {
                        changed = true
                    }
                }
                if (changed) {
                    val arr = JSONArray()
                    for (c in nextCats) arr.put(c.toJson())
                    catsOk = StorageService.putStringChecked(KEY_CATEGORIES, arr.toString())
                    catsChanged = true
                }
            }
            if (!catsOk) {
                StorageService.putStringChecked(KEY_ITEMS, prevItems)
                return@withLock
            }
            if (!bumpVersion()) {
                StorageService.putStringChecked(KEY_ITEMS, prevItems)
                if (catsChanged) StorageService.putStringChecked(KEY_CATEGORIES, prevCats)
                return@withLock
            }
            ok = true
        }
        return ok
    }

    suspend fun clear(): Boolean {
        var ok = false
        mutex.withLock {
            val prevItems = itemsJsonString()
            val prevCats = categoriesJsonString()
            val itemsOk = StorageService.putStringChecked(KEY_ITEMS, "")
            val catsOk = StorageService.putStringChecked(KEY_CATEGORIES, "")
            if (!itemsOk || !catsOk) {
                if (itemsOk) StorageService.putStringChecked(KEY_ITEMS, prevItems)
                if (catsOk) StorageService.putStringChecked(KEY_CATEGORIES, prevCats)
                return@withLock
            }
            if (!bumpVersion()) {
                StorageService.putStringChecked(KEY_ITEMS, prevItems)
                StorageService.putStringChecked(KEY_CATEGORIES, prevCats)
                return@withLock
            }
            ok = true
        }
        return ok
    }

    /** 用户自己添加/导入的资料（不含已确认笔记的自动镜像）。 */
    suspend fun uploaded(): List<MaterialItem> = all().filter { it.mirrorNoteId.isEmpty() }

    suspend fun stats(): MaterialStats {
        val list = uploaded()
        val result = MaterialStats(total = list.size)
        val catCount = LinkedHashMap<String, Int>()
        for (m in list) {
            when (m.lang) {
                MaterialLang.EN -> result.en++
                MaterialLang.OTHER -> result.other++
                else -> result.zh++
            }
            if (m.scene == StudyScene.AFTER_CLASS) result.afterClass++ else result.inClass++
            if (m.category.isNotEmpty()) {
                result.categorized++
                catCount[m.category] = (catCount[m.category] ?: 0) + 1
            }
        }
        val sorted = catCount.entries.sortedByDescending { it.value }
        for (e in sorted) {
            if (result.topCategories.size < 6) result.topCategories.add(e.key)
        }
        return result
    }

    suspend fun version(): Int {
        val raw = StorageService.getString(KEY_VERSION, "0")
        return raw.trim().toIntOrNull() ?: 0
    }

    private suspend fun bumpVersion(): Boolean {
        val v = version()
        return StorageService.putStringChecked(KEY_VERSION, (v + 1).toString())
    }
}
