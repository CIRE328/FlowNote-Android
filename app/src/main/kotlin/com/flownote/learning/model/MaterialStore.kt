package com.flownote.learning.model

import com.flownote.learning.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.flownote.learning.model.SettingsStore

object MaterialLang {
    const val ZH = "zh"
    const val EN = "en"
    const val OTHER = "other"

    fun label(v: String): String = when (v) {
        EN -> t(R.string.material_english)
        OTHER -> t(R.string.material_other_languages)
        else -> t(R.string.material_chinese)
    }
}

object MaterialOrigin {
    const val PASTE = "paste"
    const val OCR = "ocr"
    const val ASR = "asr"
    const val IMPORT = "import"
    const val HANDWRITING = "handwriting"

    fun label(v: String): String = when (v) {
        OCR -> t(R.string.data_image_ocr)
        ASR -> t(R.string.data_voice_transcription)
        IMPORT -> t(R.string.material_file_import)
        HANDWRITING -> t(R.string.data_handwritten_note)
        else -> t(R.string.material_manual_entry)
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
    fun toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("title", title)
        put("content", content)
        put("course", course)
        put("scene", scene)
        put("lang", lang)
        put("origin", origin)
        put("category", category)
        put("summary", summary)
        put("mediaUri", mediaUri)
        put("createdAt", createdAt)
        put("mirrorNoteId", mirrorNoteId)
        put("fileUri", fileUri)
        put("fileName", fileName)
    }

    companion object {
        fun fromJson(o: JsonObject): MaterialItem = MaterialItem(
            id = o.string("id"),
            title = o.string("title"),
            content = o.string("content"),
            course = o.string("course"),
            scene = o.string("scene"),
            lang = o.string("lang", MaterialLang.ZH),
            origin = o.string("origin", MaterialOrigin.PASTE),
            category = o.string("category"),
            summary = o.string("summary"),
            mediaUri = o.string("mediaUri"),
            createdAt = o.long("createdAt", 0),
            mirrorNoteId = o.string("mirrorNoteId"),
            fileUri = o.string("fileUri"),
            fileName = o.string("fileName")
        )
    }
}

data class MaterialCategory(
    var name: String = "",
    var itemIds: MutableList<String> = ArrayList(),
    var reason: String = ""
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("name", name)
        put("itemIds", buildJsonArray { for (id in itemIds) add(id) })
        put("reason", reason)
    }

    companion object {
        fun fromJson(o: JsonObject): MaterialCategory = MaterialCategory(
            o.string("name"),
            o.array("itemIds")?.strings().orEmpty().toMutableList(),
            o.string("reason")
        )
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
        val json = SettingsStore.getString(KEY_ITEMS, "")
        if (json.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            val arr = parseJsonArray(json)
            if (arr == null) {
                SettingsStore.putString("flownote_materials_corrupt", json)
                emptyList()
            } else {
                arr.objects().map { o ->
                    val item = MaterialItem.fromJson(o)
                    // 旧版本镜像到资料库的标题可能带 mm:ss 计时，读取时清理掉（新格式创建时间会自动保留）
                    item.title = sanitizeMaterialTitle(item.title)
                    item
                }
            }
        }
    }

    private fun itemsToJson(list: List<MaterialItem>): String = buildJsonArray {
        for (m in list) add(m.toJson())
    }.toString()

    private suspend fun itemsJsonString(): String = SettingsStore.getString(KEY_ITEMS, "")

    private suspend fun categoriesJsonString(): String = SettingsStore.getString(KEY_CATEGORIES, "")

    private suspend fun addUnlocked(item: MaterialItem): Boolean {
        val prevJson = itemsJsonString()
        val list = all().toMutableList()
        list.add(item)
        val itemsOk = SettingsStore.putString(KEY_ITEMS, itemsToJson(list))
        if (!itemsOk) return false
        if (!bumpVersion()) {
            SettingsStore.putString(KEY_ITEMS, prevJson)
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
                    val itemsOk = SettingsStore.putString(KEY_ITEMS, itemsToJson(list))
                    ok = if (!itemsOk) false else if (bumpVersion()) true else {
                        SettingsStore.putString(KEY_ITEMS, prevJson)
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
            val itemsOk = SettingsStore.putString(KEY_ITEMS, itemsToJson(next))
            ok = if (!itemsOk) false else if (bumpVersion()) true else {
                SettingsStore.putString(KEY_ITEMS, prevJson)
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
            val itemsOk = SettingsStore.putString(KEY_ITEMS, itemsToJson(next))
            if (!itemsOk) return@withLock
            val catsOk = SettingsStore.putString(KEY_CATEGORIES, categoriesToJson(categories))
            if (!catsOk) {
                SettingsStore.putString(KEY_ITEMS, prevItems)
                return@withLock
            }
            if (!bumpVersion()) {
                SettingsStore.putString(KEY_ITEMS, prevItems)
                SettingsStore.putString(KEY_CATEGORIES, prevCats)
                return@withLock
            }
            ok = true
        }
        return ok
    }

    suspend fun categories(): List<MaterialCategory> {
        val json = SettingsStore.getString(KEY_CATEGORIES, "")
        if (json.isEmpty()) return emptyList()
        val arr = parseJsonArray(json) ?: return emptyList()
        return arr.objects().map { MaterialCategory.fromJson(it) }
    }

    private fun categoriesToJson(list: List<MaterialCategory>): String = buildJsonArray {
        for (c in list) add(c.toJson())
    }.toString()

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
            val itemsOk = SettingsStore.putString(KEY_ITEMS, itemsToJson(next))
            if (!itemsOk) return@withLock
            val catsOk = SettingsStore.putString(KEY_CATEGORIES, categoriesToJson(backup.categories))
            if (!catsOk) {
                SettingsStore.putString(KEY_ITEMS, prevItems)
                return@withLock
            }
            if (!bumpVersion()) {
                SettingsStore.putString(KEY_ITEMS, prevItems)
                SettingsStore.putString(KEY_CATEGORIES, prevCats)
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
            val itemsOk = SettingsStore.putString(KEY_ITEMS, itemsToJson(next))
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
                    catsOk = SettingsStore.putString(KEY_CATEGORIES, categoriesToJson(nextCats))
                    catsChanged = true
                }
            }
            if (!catsOk) {
                SettingsStore.putString(KEY_ITEMS, prevItems)
                return@withLock
            }
            if (!bumpVersion()) {
                SettingsStore.putString(KEY_ITEMS, prevItems)
                if (catsChanged) SettingsStore.putString(KEY_CATEGORIES, prevCats)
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
            val itemsOk = SettingsStore.putString(KEY_ITEMS, "")
            val catsOk = SettingsStore.putString(KEY_CATEGORIES, "")
            if (!itemsOk || !catsOk) {
                if (itemsOk) SettingsStore.putString(KEY_ITEMS, prevItems)
                if (catsOk) SettingsStore.putString(KEY_CATEGORIES, prevCats)
                return@withLock
            }
            if (!bumpVersion()) {
                SettingsStore.putString(KEY_ITEMS, prevItems)
                SettingsStore.putString(KEY_CATEGORIES, prevCats)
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
        val raw = SettingsStore.getString(KEY_VERSION, "0")
        return raw.trim().toIntOrNull() ?: 0
    }

    private suspend fun bumpVersion(): Boolean {
        val v = version()
        return SettingsStore.putString(KEY_VERSION, (v + 1).toString())
    }
}
