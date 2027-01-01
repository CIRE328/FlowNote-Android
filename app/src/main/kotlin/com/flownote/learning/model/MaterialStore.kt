package com.flownote.learning.model

import com.flownote.learning.R
import com.flownote.learning.data.MaterialCategoryEntity
import com.flownote.learning.data.MaterialDao
import com.flownote.learning.data.MaterialEntity
import com.flownote.learning.data.Storage
import com.flownote.learning.data.StorageBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * 资料语言：正常数据存 BCP-47 tag（如 zh-CN / en-US / ja-JP / ko-KR / fr-FR）。
 * 历史数据里的 `zh` / `en` 归一为 `zh-CN` / `en-US`，`other` 保留为兼容桶（显示为「其他语种」）。
 */
object MaterialLang {
    const val ZH = LANG_ZH
    const val EN = LANG_EN
    const val JA = "ja-JP"
    const val KO = "ko-KR"
    const val OTHER = "other"

    /** 归一化资料语言：空值 / 非法值 / 历史 other 归到 [OTHER]，其余归到稳定 BCP-47 tag。 */
    fun normalize(v: String?): String {
        val raw = v?.trim().orEmpty()
        if (raw.isEmpty() || raw.equals(OTHER, ignoreCase = true)) return OTHER
        val normalized = normalizeLanguage(raw)
        return normalized.ifEmpty { OTHER }
    }

    /** 当前界面显示语言，新建资料时的默认语言。 */
    fun defaultTag(): String = normalizeLanguage(currentLanguage()).ifEmpty { EN }

    fun label(v: String): String {
        val normalized = normalize(v)
        if (normalized == OTHER) return t(R.string.material_other_languages)
        val uiLocale = LocaleCatalog.displayLocaleFor(currentLanguage())
        return LocaleCatalog.displayName(normalized, uiLocale)
            .ifBlank { LocaleCatalog.nativeName(normalized).ifBlank { normalized } }
    }

    fun isChinese(v: String): Boolean {
        val normalized = normalize(v)
        if (normalized == OTHER) return false
        return Locale.forLanguageTag(normalized).language.equals("zh", ignoreCase = true)
    }

    /** 非中文资料（含历史「其他语种」桶）视为外文，用于整理时生成译文摘要与术语。 */
    fun isForeign(v: String): Boolean = !isChinese(v)

    /**
     * 统一语种检测（资料导入与笔记镜像共用）：
     * 优先按文字系统识别（假名→日语、谚文→韩语、汉字→中文、西里尔/阿拉伯/希伯来/希腊/天城文/泰文等），
     * 拉丁字母无法可靠区分具体语种，统一回落到英文 tag，用户可在资料编辑里调整。
     */
    fun detect(text: String): String {
        var han = 0
        var kana = 0
        var hangul = 0
        var latin = 0
        var cyrillic = 0
        var arabic = 0
        var hebrew = 0
        var greek = 0
        var devanagari = 0
        var thai = 0
        val sample = if (text.length > 2000) text.take(2000) else text
        for (ch in sample) {
            val c = ch.code
            when {
                c in 0x3040..0x30FF || c in 0x31F0..0x31FF || c in 0xFF66..0xFF9D -> kana++
                c in 0xAC00..0xD7AF || c in 0x1100..0x11FF || c in 0x3130..0x318F -> hangul++
                c in 0x4E00..0x9FFF || c in 0x3400..0x4DBF -> han++
                c in 0x0041..0x005A || c in 0x0061..0x007A || c in 0x00C0..0x024F -> latin++
                c in 0x0400..0x04FF -> cyrillic++
                c in 0x0600..0x06FF || c in 0x0750..0x077F -> arabic++
                c in 0x0590..0x05FF -> hebrew++
                c in 0x0370..0x03FF -> greek++
                c in 0x0900..0x097F -> devanagari++
                c in 0x0E00..0x0E7F -> thai++
            }
        }
        return when {
            kana > 0 && (han == 0 || kana >= 2 || han < 20) -> JA
            hangul > 0 && hangul >= han -> KO
            han > 0 && (latin == 0 || han * 3 >= latin) -> ZH
            latin >= 3 -> EN
            han > 0 -> ZH
            cyrillic > 0 -> "ru-RU"
            arabic > 0 -> "ar"
            hebrew > 0 -> "he-IL"
            greek > 0 -> "el-GR"
            devanagari > 0 -> "hi-IN"
            thai > 0 -> "th-TH"
            else -> OTHER
        }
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
    val id: String = "",
    val title: String = "",
    val content: String = "",
    val course: String = "",
    val scene: String = "",
    val lang: String = MaterialLang.ZH,
    val origin: String = MaterialOrigin.PASTE,
    val category: String = "",
    val summary: String = "",
    val mediaUri: String = "",
    val createdAt: Long = 0,
    /** 非空表示这条资料是已入库笔记的自动镜像，不计入“上传资料”统计。 */
    val mirrorNoteId: String = "",
    /** 从文件导入时保留的原始文件沙箱地址（file://...），用于正文下方展示与系统方式打开。 */
    val fileUri: String = "",
    /** 原始文件名，仅用于展示。 */
    val fileName: String = "",
    /** 所属会话；镜像资料写入 note 的 sessionId，手工资料为空串（落库为 null，不校验外键）。 */
    val sessionId: String = ""
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("title", title)
        put("content", content)
        put("course", course)
        put("scene", scene)
        put("lang", MaterialLang.normalize(lang))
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
            lang = MaterialLang.normalize(o.string("lang", MaterialLang.ZH)),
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

/**
 * 系统内置分类名：存储层统一使用规范名（与界面语言无关），展示时经
 * [com.flownote.learning.ui.MaterialPanel] 的 categoryDisplay 映射为本地化文案。
 */
object MaterialBuiltinCategory {
    // 新数据只落稳定 key（与界面语言无关）；历史数据里的中文名保留兼容映射，展示层按当前语言翻译。
    const val UNCATEGORIZED = "__uncategorized__"
    const val OTHER = "__other__"
    const val LEGACY_UNCATEGORIZED = "未分类"
    const val LEGACY_OTHER = "其他资料"

    fun isUncategorized(name: String): Boolean = name == UNCATEGORIZED || name == LEGACY_UNCATEGORIZED
    fun isOther(name: String): Boolean = name == OTHER || name == LEGACY_OTHER
}

data class MaterialCategory(
    val name: String = "",
    val itemIds: List<String> = emptyList(),
    val reason: String = ""
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("name", name)
        put("itemIds", buildJsonArray { for (id in itemIds) add(id) })
        put("reason", reason)
    }

    companion object {
        fun fromJson(o: JsonObject): MaterialCategory = MaterialCategory(
            o.string("name"),
            o.array("itemIds")?.strings().orEmpty(),
            o.string("reason")
        )
    }
}

data class MaterialBackup(val item: MaterialItem?, val categories: List<MaterialCategory>)

data class OrganizeResult(
    val ok: Boolean = false,
    val categories: List<MaterialCategory> = emptyList(),
    val webUsed: Boolean = false,
    val webSources: List<String> = emptyList(),
    val foreignNotes: List<String> = emptyList(),
    val summaries: List<String> = emptyList(),
    val duplicateHints: List<String> = emptyList(),
    val source: String = "",
    val degraded: Boolean = false,
    val citation: String = "",
    val usedDimensions: List<String> = emptyList(),
    val error: String = "",
    val cancelled: Boolean = false
)

fun emptyOrganizeResult(): OrganizeResult = OrganizeResult()

data class MaterialStats(
    val total: Int = 0,
    /** 按归一化语言 tag 统计的资料数（含历史 other 桶）。 */
    val languages: Map<String, Int> = emptyMap(),
    val chinese: Int = 0,
    val foreign: Int = 0,
    val inClass: Int = 0,
    val afterClass: Int = 0,
    val categorized: Int = 0,
    val topCategories: List<String> = emptyList()
)

/**
 * 资料库：资料条目与分类按行存入 Room。
 * 条目写入只落变化的行；分类数量很少，整体替换。
 * 版本号与业务行在同一事务内写入 meta 表，不再依赖跨库补偿。
 */
object MaterialStore {
    private const val TAG = "MaterialStore"
    private val mutex = Mutex()

    /**
     * 读取全部资料；存储不可用或读取失败时返回 null。
     * 需要区分「确实为空」与「读不到」的调用方（删媒体、写库、对账）必须用这个接口；
     * [all] 只服务展示场景，失败时退化为空列表并由界面提示存储不可用。
     */
    suspend fun allOrNull(): List<MaterialItem>? {
        val backend = Storage.backend() ?: return null
        return try {
            withContext(Dispatchers.IO) { backend.materialDao.allItems().map { it.toItem() } }
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取资料库失败", e)
            null
        }
    }

    suspend fun all(): List<MaterialItem> = allOrNull() ?: emptyList()

    suspend fun categoriesOrNull(): List<MaterialCategory>? {
        val backend = Storage.backend() ?: return null
        return try {
            withContext(Dispatchers.IO) { backend.materialDao.allCategories().map { it.toCategory() } }
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取资料分类失败", e)
            null
        }
    }

    suspend fun categories(): List<MaterialCategory> = categoriesOrNull() ?: emptyList()

    suspend fun add(item: MaterialItem): Boolean = withContext(Dispatchers.IO) { mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prev = readItems(backend) ?: return@withLock false
        val next = prev + item.toEntity(prev.size)
        return@withLock commit(backend, prev, next, null)
    } }

    /** 由笔记文本粗略判断语种，用于镜像资料的语种统计。 */
    internal fun detectLang(text: String): String = MaterialLang.detect(text)

    suspend fun ensureFromNote(
        note: NoteItem,
        course: String,
        scene: String,
        sessionCreatedAt: Long = 0L,
        sessionId: String
    ): Boolean =
        withContext(Dispatchers.IO) { mutex.withLock {
            val backend = Storage.backend() ?: return@withLock false
            // 镜像资料必须归属到具体会话，否则 (sessionId, id) 外键失效、级联清理会静默失灵。
            // 不给默认值就是为了让漏传在调用点变成编译错误，而不是运行期悄悄写出 null。
            if (sessionId.isEmpty()) {
                FlowLog.e(TAG, "ensureFromNote 缺少 sessionId，拒绝写入无归属的镜像资料", null)
                return@withLock false
            }
            // createdAt=0 且未提供会话创建时间时，不能用相对偏移 timestamp 冒充 1970 年。
            val createdTs = when {
                note.createdAt > 0 -> note.createdAt
                sessionCreatedAt > 0 -> sessionCreatedAt + note.timestamp
                else -> System.currentTimeMillis()
            }.takeIf { it > 0 } ?: System.currentTimeMillis()
            val normScene = if (scene == StudyScene.AFTER_CLASS) StudyScene.AFTER_CLASS else StudyScene.IN_CLASS
            val detectedLang = detectLang(note.text)
            val prev = readItems(backend) ?: return@withLock false
            val existing = prev.firstOrNull { it.id == note.id }
            if (existing != null) {
                val current = existing.toItem()
                // 镜像资料首次入库按正文自动识别语种；之后保留已有（可能被用户手工修改过的）语言标记。
                val currentLang = MaterialLang.normalize(current.lang)
                val lang = if (currentLang == MaterialLang.OTHER) detectedLang else currentLang
                val updated = current.copy(
                    content = note.text,
                    course = course.trim(),
                    scene = normScene,
                    lang = lang,
                    mediaUri = if (note.mediaType == MediaType.IMAGE && note.mediaUri.isNotEmpty()) note.mediaUri else current.mediaUri,
                    createdAt = createdTs,
                    mirrorNoteId = note.id,
                    sessionId = sessionId
                )
                if (updated == current) return@withLock true
                val next = prev.map { if (it.id == note.id) updated.toEntity(existing.sortOrder) else it }
                return@withLock commit(backend, prev, next, null)
            }
            val hasImage = note.mediaType == MediaType.IMAGE && note.mediaUri.isNotEmpty()
            val created = MaterialItem(
                id = note.id,
                title = note.sourceLabel() + " · " + formatDateTime(createdTs),
                content = note.text,
                course = course.trim(),
                scene = normScene,
                lang = detectedLang,
                origin = originForNoteSource(note.source),
                category = "",
                summary = "",
                mediaUri = if (hasImage) note.mediaUri else "",
                createdAt = createdTs,
                mirrorNoteId = note.id,
                sessionId = sessionId
            )
            return@withLock commit(backend, prev, prev + created.toEntity(prev.size), null)
        } }

    private fun originForNoteSource(source: NoteSource): String = when (source) {
        NoteSource.OCR -> MaterialOrigin.OCR
        NoteSource.AUDIO, NoteSource.RECORDING -> MaterialOrigin.ASR
        NoteSource.DOCUMENT, NoteSource.MEDIA -> MaterialOrigin.IMPORT
        NoteSource.HANDWRITING -> MaterialOrigin.HANDWRITING
        else -> MaterialOrigin.PASTE
    }

    suspend fun update(item: MaterialItem): Boolean = withContext(Dispatchers.IO) { mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prev = readItems(backend) ?: return@withLock false
        val existing = prev.firstOrNull { it.id == item.id } ?: return@withLock false
        val next = prev.map { if (it.id == item.id) item.toEntity(existing.sortOrder) else it }
        return@withLock commit(backend, prev, next, null)
    } }

    suspend fun applyCategories(categories: List<MaterialCategory>): Boolean {
        if (categories.isEmpty()) return false
        return withContext(Dispatchers.IO) { mutex.withLock {
            val backend = Storage.backend() ?: return@withLock false
            val prevItems = readItems(backend) ?: return@withLock false
            val prevCats = readCategories(backend) ?: return@withLock false
            val nextItems = prevItems.map { row ->
                val m = row.toItem()
                var cat = ""
                for (c in categories) {
                    if (c.itemIds.contains(m.id)) cat = c.name
                }
                m.copy(category = cat).toEntity(row.sortOrder)
            }
            val nextCats = categories.mapIndexed { index, c -> c.toEntity(index) }
            return@withLock commit(backend, prevItems, nextItems, nextCats)
        } }
    }

    suspend fun snapshot(id: String): MaterialBackup {
        val item = all().firstOrNull { it.id == id }
        return MaterialBackup(item, categories())
    }

    suspend fun restoreSnapshot(id: String, backup: MaterialBackup): Boolean = withContext(Dispatchers.IO) { mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prevItems = readItems(backend) ?: return@withLock false
        // 只用于确认分类可读（失败就不动数据），返回值不再参与 commit 参数
        readCategories(backend) ?: return@withLock false
        val nextItems = ArrayList<MaterialEntity>(prevItems.size)
        var existing = false
        for (row in prevItems) {
            if (row.id == id) {
                existing = true
                if (backup.item != null) nextItems.add(backup.item.toEntity(row.sortOrder))
            } else {
                nextItems.add(row)
            }
        }
        if (!existing && backup.item != null) nextItems.add(backup.item.toEntity(prevItems.size))
        val nextCats = backup.categories.mapIndexed { index, c -> c.toEntity(index) }
        return@withLock commit(backend, prevItems, nextItems, nextCats)
    } }

    suspend fun remove(id: String): Boolean = removeMany(listOf(id))

    suspend fun removeMany(ids: List<String>): Boolean {
        if (ids.isEmpty()) return true
        return withContext(Dispatchers.IO) { mutex.withLock {
            val backend = Storage.backend() ?: return@withLock false
            val prevItems = readItems(backend) ?: return@withLock false
            val prevCats = readCategories(backend) ?: return@withLock false
            val nextItems = prevItems.filter { !ids.contains(it.id) }
            var nextCats = prevCats
            var catsChanged = false
            if (prevCats.isNotEmpty()) {
                val kept = ArrayList<MaterialCategoryEntity>(prevCats.size)
                for (row in prevCats) {
                    val c = row.toCategory()
                    val keepIds = c.itemIds.filter { !ids.contains(it) }
                    if (keepIds.size != c.itemIds.size) catsChanged = true
                    if (keepIds.isNotEmpty()) {
                        kept.add(c.copy(itemIds = keepIds).toEntity(row.sortOrder))
                    } else {
                        catsChanged = true
                    }
                }
                if (catsChanged) nextCats = kept
            }
            return@withLock commit(
                backend,
                prevItems,
                nextItems,
                if (catsChanged) nextCats else null
            )
        } }
    }

    suspend fun clear(): Boolean = withContext(Dispatchers.IO) { mutex.withLock {
        val backend = Storage.backend() ?: return@withLock false
        val prevItems = readItems(backend) ?: return@withLock false
        val prevCats = readCategories(backend) ?: return@withLock false
        if (prevItems.isEmpty() && prevCats.isEmpty()) return@withLock true
        return@withLock commit(backend, prevItems, emptyList(), emptyList())
    } }

    /** 整体替换资料条目与分类（数据重置与回滚用）。 */
    internal suspend fun replaceAll(items: List<MaterialItem>, categories: List<MaterialCategory>): Boolean =
        withContext(Dispatchers.IO) { mutex.withLock {
            val backend = Storage.backend() ?: return@withLock false
            val prevItems = readItems(backend) ?: return@withLock false
            // 只用于确认分类可读（失败就不动数据），返回值不再参与 commit 参数
            readCategories(backend) ?: return@withLock false
            val nextItems = items.mapIndexed { index, item -> item.toEntity(index) }
            val nextCats = categories.mapIndexed { index, c -> c.toEntity(index) }
            return@withLock commit(backend, prevItems, nextItems, nextCats)
        } }

    /** 用户自己添加/导入的资料（不含已确认笔记的自动镜像）；读取失败返回 null。 */
    suspend fun uploadedOrNull(): List<MaterialItem>? = allOrNull()?.filter { it.mirrorNoteId.isEmpty() }

    suspend fun uploaded(): List<MaterialItem> = uploadedOrNull() ?: emptyList()

    /** 统计数据；读取失败返回 null，调用方不能把失败当成「没有资料」。 */
    suspend fun statsOrNull(): MaterialStats? {
        val list = uploadedOrNull() ?: return null
        var inClass = 0
        var afterClass = 0
        var categorized = 0
        val catCount = LinkedHashMap<String, Int>()
        val langCount = LinkedHashMap<String, Int>()
        for (m in list) {
            val lang = MaterialLang.normalize(m.lang)
            langCount[lang] = (langCount[lang] ?: 0) + 1
            if (m.scene == StudyScene.AFTER_CLASS) afterClass++ else inClass++
            if (m.category.isNotEmpty()) {
                categorized++
                catCount[m.category] = (catCount[m.category] ?: 0) + 1
            }
        }
        val topCategories = catCount.entries.sortedByDescending { it.value }.take(6).map { it.key }
        val chinese = list.count { MaterialLang.isChinese(it.lang) }
        return MaterialStats(
            total = list.size,
            languages = langCount,
            chinese = chinese,
            foreign = list.size - chinese,
            inClass = inClass,
            afterClass = afterClass,
            categorized = categorized,
            topCategories = topCategories
        )
    }

    /** 展示层兜底：读取失败时给空统计，具体页面用 [statsOrNull] 区分失败。 */
    suspend fun stats(): MaterialStats = statsOrNull() ?: MaterialStats()

    suspend fun version(): Int {
        val backend = Storage.backend() ?: return 0
        return try {
            withContext(Dispatchers.IO) { StoreMeta.version(backend, StoreMeta.KEY_MATERIAL_VERSION) }
        } catch (e: Exception) {
            FlowLog.e(TAG, "读取资料库版本号失败", e)
            0
        }
    }

    private suspend fun readItems(backend: StorageBackend): List<MaterialEntity>? = try {
        backend.materialDao.allItems()
    } catch (e: Exception) {
        FlowLog.e(TAG, "读取资料库失败", e)
        null
    }

    private suspend fun readCategories(backend: StorageBackend): List<MaterialCategoryEntity>? = try {
        backend.materialDao.allCategories()
    } catch (e: Exception) {
        FlowLog.e(TAG, "读取资料分类失败", e)
        null
    }

    /**
     * 在同一个事务里写入条目差异（可选整体替换分类）并递增版本号；
     * 任一步失败整体回滚并返回 false，不再需要跨库反向补偿。
     */
    private suspend fun commit(
        backend: StorageBackend,
        prevItems: List<MaterialEntity>,
        nextItems: List<MaterialEntity>,
        nextCats: List<MaterialCategoryEntity>?
    ): Boolean {
        val dao = backend.materialDao
        return try {
            backend.transaction {
                applyDiff(dao, prevItems, nextItems, nextCats)
                StoreMeta.bumpVersionInTransaction(backend, StoreMeta.KEY_MATERIAL_VERSION)
            }
            true
        } catch (e: Exception) {
            FlowLog.e(TAG, "写入资料库失败", e)
            false
        }
    }

    private suspend fun applyDiff(
        dao: MaterialDao,
        from: List<MaterialEntity>,
        to: List<MaterialEntity>,
        categories: List<MaterialCategoryEntity>?
    ) {
        val fromById = from.associateBy { it.id }
        val toIds = to.map { it.id }.toSet()
        val removed = from.filter { it.id !in toIds }.map { it.id }
        if (removed.isNotEmpty()) dao.deleteItems(removed)
        val changed = to.filter { fromById[it.id] != it }
        if (changed.isNotEmpty()) dao.upsertItems(changed)
        if (categories != null) {
            dao.clearCategories()
            if (categories.isNotEmpty()) dao.insertCategories(categories)
        }
    }

    private fun MaterialItem.toEntity(sortOrder: Int): MaterialEntity = MaterialEntity(
        id = id,
        sessionId = sessionId.ifEmpty { null },
        title = title,
        content = content,
        course = course,
        scene = scene,
        lang = MaterialLang.normalize(lang),
        origin = origin,
        category = category,
        summary = summary,
        mediaUri = mediaUri,
        createdAt = createdAt,
        mirrorNoteId = mirrorNoteId,
        fileUri = fileUri,
        fileName = fileName,
        sortOrder = sortOrder
    )

    private fun MaterialEntity.toItem(): MaterialItem = MaterialItem(
        id = id,
        sessionId = sessionId.orEmpty(),
        title = title,
        content = content,
        course = course,
        scene = scene,
        lang = MaterialLang.normalize(lang),
        origin = origin,
        category = category,
        summary = summary,
        mediaUri = mediaUri,
        createdAt = createdAt,
        mirrorNoteId = mirrorNoteId,
        fileUri = fileUri,
        fileName = fileName
    )

    private fun MaterialCategory.toEntity(sortOrder: Int): MaterialCategoryEntity = MaterialCategoryEntity(
        name = name,
        itemIds = buildJsonArray { for (id in itemIds) add(id) }.toString(),
        reason = reason,
        sortOrder = sortOrder
    )

    private fun MaterialCategoryEntity.toCategory(): MaterialCategory = MaterialCategory(
        name = name,
        itemIds = parseJsonArray(itemIds)?.strings().orEmpty(),
        reason = reason
    )
}
