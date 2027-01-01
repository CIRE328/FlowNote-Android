package com.flownote.learning.vm

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.domain.NoteUseCases
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.MaterialBuiltinCategory
import com.flownote.learning.model.MaterialCategory
import com.flownote.learning.model.MaterialItem
import com.flownote.learning.model.MaterialLang
import com.flownote.learning.model.MaterialOrigin
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.OrganizeResult
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.emptyOrganizeResult
import com.flownote.learning.model.replaceNote
import com.flownote.learning.model.t
import com.flownote.learning.model.updateNote
import com.flownote.learning.ui.material.MaterialAction
import com.flownote.learning.ui.material.MaterialEvent
import com.flownote.learning.ui.material.MaterialUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.serialization.json.put

/**
 * 资料库屏 ViewModel：资料增删改、一键整理、分类与文件导入。
 *
 * 阶段 3 拆分自原 `FlowNoteViewModel` 的对应分段；全局状态通过 `app`（AppContainer.appState 单例）共享。
 */
class MaterialViewModel(application: Application) : AndroidViewModel(application) {
    private val app = AppContainer.appState

    private val mediaUseCases = AppContainer.mediaUseCases
    private val materialUseCases = AppContainer.materialUseCases
    private val noteUseCases = AppContainer.noteUseCases

    // ───────────── 资料库屏（阶段 2 · 第七屏） ─────────────
    // 界面只发 MaterialAction、只读 materialUiState；业务协程与用例调用全部在这里启动。
    // 草稿态（新增 / 编辑表单、分类编辑目标、搜索词、弹窗开关）留在 Composable，异步结果对它的回写走 materialEvents。

    private val _materialUiState = MutableStateFlow(MaterialUiState())

    /** 资料库屏业务态快照：界面只订阅这一个流。 */
    val materialUiState: StateFlow<MaterialUiState> = _materialUiState.asStateFlow()

    private val materialEventChannel = Channel<MaterialEvent>(Channel.BUFFERED)

    /** 资料库屏一次性事件（toast / 草稿回写），由界面单次消费。 */
    val materialEvents: Flow<MaterialEvent> = materialEventChannel.receiveAsFlow()

    /** 进入 / 离开界面各递增一次；过期协程据此跳过状态写入与事件投递，避免污染下一次进入时的初始态。 */
    private var materialEpoch = 0

    /** 当前界面实例编号：只有它自己的 Leave 才会真正停止订阅（AnimatedContent 动画窗口内新旧实例并存）。 */
    private var materialInstanceId = 0L

    private var materialObserveJob: Job? = null

    /** 整理请求序号（对应原实现 libRunSeq）：每次发起 / 取消各递增一次，用于丢弃过期结果。 */
    private var materialRunSeq = 0

    /** 当前整理请求的取消键（对应原实现 organizeKey）。 */
    private var materialOrganizeKey = ""

    /** 新资料 id 序号（对应原实现 idSeq）。 */
    private var materialIdSeq = 0

    /** 资料库屏统一入口：把用户意图翻译成用例调用。 */
    fun onAction(action: MaterialAction) {
        when (action) {
            is MaterialAction.Enter -> materialEnter(action.instanceId)
            is MaterialAction.Leave -> materialLeave(action.instanceId)
            is MaterialAction.AddMaterial ->
                materialAdd(action.title, action.content, action.course, action.lang, action.scene)
            MaterialAction.ToggleOrganize -> materialToggleOrganize()
            MaterialAction.ApplyCategories -> materialApplyCategories()
            is MaterialAction.SaveItemCategory -> materialSaveItemCategory(action.itemId, action.category)
            is MaterialAction.SaveMaterialEdit ->
                materialSaveEdit(action.id, action.title, action.content, action.course, action.lang)
            is MaterialAction.RemoveMaterial -> materialRemove(action.item, action.context)
            is MaterialAction.ImportFile -> materialImport(action.context, action.uri, action.course, action.scene)
            is MaterialAction.RenameCategory -> materialRenameCategory(action.index, action.name)
            is MaterialAction.RemoveFromCategory -> materialRemoveFromCategory(action.catIndex, action.itemId)
            is MaterialAction.PreviewImage -> app.setPreviewImageUri(action.uri)
        }
    }

    /**
     * 进入界面：回到一个全新状态，并在会话 / 数据版本 / 进入信号变化时重新加载资料。
     *
     * 幂等：新实例进入时先取消旧订阅再重建——不能用「已有订阅则 return」去重，
     * 否则动画窗口内的新实例会停在空状态。
     */
    private fun materialEnter(instanceId: Long) {
        materialObserveJob?.cancel()
        materialObserveJob = null
        materialInstanceId = instanceId
        materialEpoch++
        materialCancelOrganize()
        _materialUiState.value = MaterialUiState(languageOptions = materialLanguageOptions())
        val epoch = materialEpoch
        materialObserveJob = viewModelScope.launch {
            combine(app.sessions, app.dataRev, app.libraryEnterRev, app.effectiveLanguage) { _, _, _, _ -> Unit }.collect {
                if (epoch != materialEpoch) return@collect
                _materialUiState.update { it.copy(languageOptions = materialLanguageOptions()) }
                materialEventChannel.trySend(MaterialEvent.ResetCategoryEdit)
                materialLoadItems()
            }
        }
    }

    /** 离开界面：停止订阅并取消进行中的整理请求；过期实例的离开不会取消新实例刚建立的订阅。 */
    private fun materialLeave(instanceId: Long) {
        if (instanceId != materialInstanceId) return
        materialInstanceId = 0L
        materialEpoch++
        materialObserveJob?.cancel()
        materialObserveJob = null
        materialCancelOrganize()
    }

    /** 取消进行中的整理请求（对应原实现 onDispose 里的取消分支）：序号递增后旧请求的结果与忙碌复位都被丢弃。 */
    private fun materialCancelOrganize() {
        if (!_materialUiState.value.organizing) return
        materialRunSeq++
        materialUseCases.cancelOrganize(materialOrganizeKey)
        _materialUiState.update { it.copy(organizing = false) }
    }

    /** 事件只在界面仍处于本次进入期内投递：离开后的异步结果直接丢弃，不缓存到下次进入。 */
    private fun materialSendIfActive(epoch: Int, event: MaterialEvent) {
        if (epoch == materialEpoch) materialEventChannel.trySend(event)
    }

    private fun materialToast(epoch: Int, message: String) {
        materialSendIfActive(epoch, MaterialEvent.Toast(message))
    }

    /**
     * 重新读取资料库列表。
     *
     * 任一读取失败都保留上一次列表：把「读不到」当成空会把镜像资料误标为未入库。
     * 资料库只展示手动添加 / 导入的资料，以及已经确认入库的笔记镜像；未入库笔记不出现在资料库。
     */
    private suspend fun materialLoadItems() {
        val epoch = materialEpoch
        val sessionsNow = app.sessions.value
        val loaded = withContext(Dispatchers.Default) {
            val all = materialUseCases.allMaterialsOrNull() ?: return@withContext null
            val noteIds = sessionsNow.flatMap { it.notes }.map { it.id }.toSet()
            val confirmedIds = materialUseCases.allConfirmedOrNull()?.map { it.noteId }?.toSet()
                ?: return@withContext null
            all.filter { m -> if (noteIds.contains(m.id)) confirmedIds.contains(m.id) else true }
        }
        if (epoch != materialEpoch) return
        _materialUiState.update {
            it.copy(
                items = loaded ?: it.items,
                noteIds = sessionsNow.flatMap { session -> session.notes }.map { note -> note.id }.toSet()
            )
        }
    }

    private fun materialNextId(): String {
        materialIdSeq++
        return "mat-" + System.currentTimeMillis() + "-" + materialIdSeq
    }

    private fun materialFindNoteById(id: String): Pair<StudySession, NoteItem>? {
        for (s in app.sessions.value) {
            for (n in s.notes) {
                if (n.id == id) return Pair(s, n)
            }
        }
        return null
    }

    private fun materialCurrentCourse(): String {
        val list = app.sessions.value
        return list.firstOrNull { it.id == app.activeId.value }?.course ?: list.firstOrNull()?.course ?: ""
    }

    private fun materialLanguageOptions() = I18nService.languageOptions().map { it.copy(incomplete = false) }

    /** 手动新增一条资料：校验 → 写入 → 刷新画像快照 → 回写草稿态 → 重新加载列表。 */
    private fun materialAdd(title: String, content: String, course: String, lang: String, scene: String) {
        if (_materialUiState.value.adding) return
        val epoch = materialEpoch
        if (title.trim().isEmpty() || content.trim().isEmpty()) {
            materialToast(epoch, t(R.string.material_please_fill_in_title_and_content))
            return
        }
        _materialUiState.update { it.copy(adding = true) }
        viewModelScope.launch {
            try {
                val item = MaterialItem(
                    id = materialNextId(),
                    title = title.trim(),
                    content = content.trim(),
                    course = if (course.trim().isNotEmpty()) course.trim() else materialCurrentCourse(),
                    scene = scene,
                    lang = MaterialLang.normalize(lang),
                    origin = MaterialOrigin.PASTE,
                    category = "", summary = "", mediaUri = "",
                    createdAt = System.currentTimeMillis()
                )
                if (!materialUseCases.addMaterial(item)) {
                    materialToast(epoch, t(R.string.material_failed_to_save_material_please_try))
                    return@launch
                }
                materialUseCases.refreshProfileSnapshot()
                materialSendIfActive(epoch, MaterialEvent.MaterialAdded)
                materialLoadItems()
            } finally {
                if (epoch == materialEpoch) _materialUiState.update { it.copy(adding = false) }
            }
        }
    }

    /** 一键整理 / 取消整理：取消键、进行中标志、结果写入与失败分支与原实现一致。 */
    private fun materialToggleOrganize() {
        if (_materialUiState.value.organizing) {
            materialRunSeq++
            materialUseCases.cancelOrganize(materialOrganizeKey)
            _materialUiState.update { it.copy(organizing = false) }
            return
        }
        val seq = materialRunSeq + 1
        materialRunSeq = seq
        // 每次请求使用独立取消键，避免旧请求在取消后被后续请求「复活」
        val runKey = "$MATERIAL_ORGANIZE_CANCEL_KEY-$seq"
        materialOrganizeKey = runKey
        val epoch = materialEpoch
        _materialUiState.update { it.copy(organizing = true) }
        materialToast(epoch, t(R.string.material_classifying_materials))
        viewModelScope.launch {
            try {
                val config: LLMConfig = materialUseCases.loadLlmConfig()
                if (seq != materialRunSeq) return@launch
                val result: OrganizeResult = materialUseCases.organizeMaterials(
                    _materialUiState.value.items, app.sessions.value, config, runKey
                )
                if (seq != materialRunSeq) return@launch
                if (epoch == materialEpoch) _materialUiState.update { it.copy(result = result) }
            } catch (e: Exception) {
                if (seq != materialRunSeq) return@launch
                if (epoch == materialEpoch) {
                    _materialUiState.update {
                        it.copy(
                            result = emptyOrganizeResult().copy(
                                error = t(R.string.material_organizing_failed_please_retry)
                            )
                        )
                    }
                }
            } finally {
                if (seq == materialRunSeq && epoch == materialEpoch) {
                    _materialUiState.update { it.copy(organizing = false) }
                }
            }
        }
    }

    /** 把整理结果里的分类整体写回资料库。 */
    private fun materialApplyCategories() {
        val epoch = materialEpoch
        val categories = _materialUiState.value.result.categories
        if (categories.isEmpty()) {
            materialToast(epoch, t(R.string.material_no_category_results_yet))
            return
        }
        viewModelScope.launch {
            val saved = materialUseCases.applyMaterialCategories(categories)
            if (!saved) {
                materialToast(epoch, t(R.string.material_failed_to_save_material_please_try))
                return@launch
            }
            materialUseCases.refreshProfileSnapshot()
            materialLoadItems()
        }
    }

    /** 保存单条资料的分类归属：按 id 在当前列表里定位，定位不到即视为保存失败。 */
    private fun materialSaveItemCategory(itemId: String, category: String) {
        val epoch = materialEpoch
        viewModelScope.launch {
            var updatedOk = false
            for (m in _materialUiState.value.items) {
                if (m.id == itemId) {
                    updatedOk = materialUseCases.updateMaterial(m.copy(category = category.trim()))
                    break
                }
            }
            if (!updatedOk) {
                materialToast(epoch, t(R.string.material_failed_to_save_material_please_try))
                return@launch
            }
            materialSendIfActive(epoch, MaterialEvent.CategorySaved)
            materialUseCases.refreshProfileSnapshot()
            materialLoadItems()
        }
    }

    /**
     * 保存编辑弹窗里的标题 / 正文 / 课程。
     *
     * 已入库笔记镜像在资料库中编辑正文时，同步回写笔记正文与确认库（保留修正历史）；
     * 写入顺序与失败回滚（确认库快照 → 资料库旧值）保持原实现。
     */
    private fun materialSaveEdit(id: String, title: String, content: String, course: String, lang: String) {
        val epoch = materialEpoch
        val trimmedTitle = title.trim()
        val trimmedContent = content.trim()
        val trimmedCourse = course.trim()
        val normalizedLang = MaterialLang.normalize(lang)
        if (trimmedTitle.isEmpty() || trimmedContent.isEmpty()) {
            materialToast(epoch, t(R.string.material_title_and_content_cannot_be_empty))
            return
        }
        viewModelScope.launch {
            val prevItem = _materialUiState.value.items.firstOrNull { it.id == id }
                ?: materialUseCases.allMaterials().firstOrNull { it.id == id }
            if (prevItem == null) {
                materialToast(epoch, t(R.string.material_failed_to_save_material_please_try))
                return@launch
            }
            val updatedItem = prevItem.copy(
                title = trimmedTitle,
                content = trimmedContent,
                course = trimmedCourse,
                lang = normalizedLang
            )
            val updatedOk = materialUseCases.updateMaterial(updatedItem)
            if (!updatedOk) {
                materialToast(epoch, t(R.string.material_failed_to_save_material_please_try))
                return@launch
            }
            // 已入库笔记镜像在资料库中编辑正文时，同步回写笔记正文与确认库（保留修正历史）。
            val linked = materialFindNoteById(id)
            if (linked != null) {
                val (session, note) = linked
                val prevConfirmed = materialUseCases.confirmedRecord(note.id)
                var confirmedChanged = false
                try {
                    if (note.text != trimmedContent) {
                        val corrected = note.applyCorrection(trimmedContent)
                        val putOk = materialUseCases.putConfirmedRecord(
                            corrected, session.id, session.course, session.scene, session.createdAt
                        )
                        if (!putOk) throw IllegalStateException("confirmed store put failed")
                        confirmedChanged = true
                        val saved = app.commitSessions { list -> list.replaceNote(corrected, session.id) }
                        if (!saved) throw IllegalStateException("save sessions failed")
                    }
                } catch (e: Exception) {
                    try {
                        if (confirmedChanged) {
                            if (prevConfirmed != null) materialUseCases.restoreConfirmedRecord(prevConfirmed)
                            else materialUseCases.removeConfirmedRecord(note.id)
                        }
                    } catch (ignored: Exception) {
                        FlowLog.w("MaterialPanel", "swallowed exception", ignored)
                    }

                    materialUseCases.updateMaterial(prevItem)
                    materialToast(epoch, t(R.string.material_failed_to_save_material_please_try))
                    materialLoadItems()
                    return@launch
                }
                if (confirmedChanged) {
                    app.refreshReviewWidget()
                }
            }
            materialSendIfActive(epoch, MaterialEvent.EditSaved)
            materialUseCases.refreshProfileSnapshot()
            materialLoadItems()
        }
    }

    /**
     * 删除一条资料。
     *
     * 笔记镜像：资料库里的「删除」等价于在笔记页撤销入库，不删除笔记本身；
     * 确认库 + 资料库回滚统一走 [NoteUseCases.restoreConfirmedAndMaterial]，这里不重复实现。
     * 普通资料：删除后按引用关系保守清理沙箱文件（读失败时跳过删除，避免误删仍被引用的文件）。
     */
    private fun materialRemove(item: MaterialItem, context: Context) {
        val epoch = materialEpoch
        viewModelScope.launch {
            val linked = materialFindNoteById(item.id)
            if (linked != null) {
                val (_, note) = linked
                val prevConfirmed = materialUseCases.confirmedRecord(note.id)
                val prevMaterial = materialUseCases.snapshotMaterial(note.id)
                val removedConfirmed = materialUseCases.removeConfirmedRecord(note.id)
                val removedMat = removedConfirmed && materialUseCases.removeMaterial(note.id)
                if (!removedConfirmed || !removedMat) {
                    noteUseCases.restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
                    materialToast(epoch, t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                val saved = app.commitSessions { list ->
                    list.updateNote(note.id) { it.copy(verify = VerifyState.UNCHECKED) }
                }
                if (!saved) {
                    noteUseCases.restoreConfirmedAndMaterial(note.id, prevConfirmed, prevMaterial)
                    materialToast(epoch, t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                if (_materialUiState.value.result.source.isNotEmpty()) materialDropIdFromResult(item.id)
                ReviewScheduler.purgeNoteStates(listOf(note.id))
                materialUseCases.refreshProfileSnapshot()
                app.refreshReviewWidget()
                materialLoadItems()
                materialToast(epoch, t(R.string.material_material_deleted_you_can_re_ingest))
                return@launch
            }
            val removed = materialUseCases.removeMaterial(item.id)
            if (!removed) {
                materialToast(epoch, t(R.string.material_failed_to_delete_material_please_try))
                return@launch
            }
            if (_materialUiState.value.result.source.isNotEmpty()) materialDropIdFromResult(item.id)
            // 读失败时无法确认引用关系，保守跳过删除，避免误删仍被引用的文件
            val materialsNow = materialUseCases.allMaterialsOrNull()
            if (item.mediaUri.isNotEmpty()) {
                var stillUsed = false
                for (s in app.sessions.value) for (n in s.notes) if (n.mediaUri == item.mediaUri) stillUsed = true
                if (!stillUsed && materialsNow != null) {
                    for (m in materialsNow) if (m.mediaUri == item.mediaUri) stillUsed = true
                }
                if (!stillUsed && materialsNow != null) {
                    mediaUseCases.removeSandboxMedia(item.mediaUri, context.filesDir.absolutePath)
                }
            }
            if (item.fileUri.isNotEmpty()) {
                var stillUsed = false
                if (materialsNow != null) {
                    for (m in materialsNow) if (m.fileUri == item.fileUri) stillUsed = true
                }
                if (!stillUsed && materialsNow != null) {
                    mediaUseCases.removeSandboxMedia(item.fileUri, context.filesDir.absolutePath)
                }
            }
            materialUseCases.refreshProfileSnapshot()
            materialLoadItems()
            materialToast(epoch, t(R.string.material_material_deleted))
        }
    }

    /**
     * 从文件导入资料：拷贝到沙箱 → 解析 / 读取正文 → 写入资料库。
     *
     * 大小上限（文本类 2MB、其余走默认上限）、file_too_large 分支与 finally 里的沙箱清理顺序保持原实现：
     * 未保存成功时清理沙箱文件，再复位导入进行中标志。
     */
    private fun materialImport(context: Context, uri: String, course: String, scene: String) {
        val epoch = materialEpoch
        viewModelScope.launch {
            _materialUiState.update { it.copy(importing = true) }
            var sandboxPath = ""
            var fileSaved = false
            try {
                val fileName = mediaUseCases.fileNameFromUri(context, uri)
                val suffix = mediaUseCases.fileSuffix(fileName)
                if (suffix != "pdf" && suffix != "docx" && suffix != "pptx" && suffix != "txt" && suffix != "md") {
                    materialToast(epoch, t(R.string.material_only_pdf_word_ppt_txt_md_files_are))
                    return@launch
                }
                sandboxPath = try {
                    val limit = if (suffix == "txt" || suffix == "md") 2L * 1024 * 1024 else 0L
                    withContext(Dispatchers.IO) {
                        mediaUseCases.copyUriToSandbox(context, uri, ".$suffix", limit, "imported")
                    }
                } catch (e: Exception) {
                    if (e.message == "file_too_large") {
                        // 文本类上限 2MB；PDF/Word/PPT 走默认上限（32MB），提示不能混用
                        if (suffix == "txt" || suffix == "md") {
                            materialToast(epoch, t(R.string.material_text_file_exceeds_2mb_import_not))
                        } else {
                            materialToast(epoch, t(R.string.material_document_file_too_large_import_not))
                        }
                    } else {
                        materialToast(epoch, t(R.string.aicapability_failed_to_read_file))
                    }
                    return@launch
                }
                var text = ""
                var kindMsg = t(R.string.material_text_imported)
                try {
                    if (suffix == "txt" || suffix == "md") {
                        val f = File(sandboxPath)
                        if (f.length() > 2L * 1024 * 1024) {
                            mediaUseCases.removeSandboxFile(sandboxPath)
                            materialToast(epoch, t(R.string.material_text_file_exceeds_2mb_import_not))
                            return@launch
                        }
                        text = withContext(Dispatchers.IO) { f.readText(Charsets.UTF_8) }
                        kindMsg = t(R.string.material_text_imported)
                    } else {
                        val parsed = withContext(Dispatchers.IO) { materialUseCases.parseDocument(sandboxPath, suffix) }
                        if (!parsed.success || parsed.text.trim().isEmpty()) {
                            mediaUseCases.removeSandboxFile(sandboxPath)
                            if (suffix == "pdf") {
                                materialToast(
                                    epoch,
                                    t(R.string.capture_pdf_recognition_failed) + t(R.string.punct_colon) + parsed.message
                                )
                            } else {
                                materialToast(epoch, parsed.message)
                            }
                            return@launch
                        }
                        text = parsed.text.trim()
                        kindMsg = parsed.message
                    }
                } catch (e: Exception) {
                    mediaUseCases.removeSandboxFile(sandboxPath)
                    materialToast(epoch, t(R.string.material_failed_to_parse_file))
                    return@launch
                }
                if (text.trim().isEmpty()) {
                    mediaUseCases.removeSandboxFile(sandboxPath)
                    materialToast(epoch, t(R.string.material_no_text_parsed_from_the_file))
                    return@launch
                }
                if (text.length > 6000) text = text.take(6000) + t(R.string.capture_n_content_truncated_see_the_original)
                val dot = fileName.lastIndexOf('.')
                val title = if (dot > 0) fileName.substring(0, dot) else fileName
                val item = MaterialItem(
                    id = materialNextId(),
                    title = title.ifEmpty { t(R.string.material_import_material) },
                    content = text.trim(),
                    course = if (course.trim().isNotEmpty()) course.trim() else materialCurrentCourse(),
                    scene = scene,
                    lang = MaterialLang.detect(text),
                    origin = MaterialOrigin.IMPORT,
                    category = "", summary = "", mediaUri = "",
                    createdAt = System.currentTimeMillis(),
                    fileUri = "file://" + sandboxPath,
                    fileName = fileName
                )
                if (!materialUseCases.addMaterial(item)) {
                    materialToast(epoch, t(R.string.material_failed_to_save_material_please_try))
                    return@launch
                }
                fileSaved = true
                materialUseCases.refreshProfileSnapshot()
                materialLoadItems()
                materialSendIfActive(epoch, MaterialEvent.ImportSaved)
                materialToast(epoch, kindMsg + t(R.string.material_parsed_and_saved_to_the_library))
            } finally {
                if (sandboxPath.isNotEmpty() && !fileSaved) mediaUseCases.removeSandboxFile(sandboxPath)
                if (epoch == materialEpoch) _materialUiState.update { it.copy(importing = false) }
            }
        }
    }

    /** 重命名整理结果里的第 index 个分类：界面展示文案映射回规范名。 */
    private fun materialRenameCategory(index: Int, name: String) {
        val canonical = when (name) {
            t(R.string.material_uncategorized), MaterialBuiltinCategory.LEGACY_UNCATEGORIZED ->
                MaterialBuiltinCategory.UNCATEGORIZED
            t(R.string.materialorganize_other_materials), MaterialBuiltinCategory.LEGACY_OTHER ->
                MaterialBuiltinCategory.OTHER
            else -> name
        }
        _materialUiState.update { state ->
            val next = ArrayList<MaterialCategory>()
            for (i in state.result.categories.indices) {
                val cat = state.result.categories[i]
                if (i == index) next.add(MaterialCategory(canonical, cat.itemIds, cat.reason)) else next.add(cat)
            }
            state.copy(result = state.result.copy(categories = next))
        }
    }

    /** 把某条资料从整理结果的第 catIndex 个分类里移出；原分类被清空则移除，被移出的资料落回「未分类」。 */
    private fun materialRemoveFromCategory(catIndex: Int, itemId: String) {
        _materialUiState.update { state ->
            val categories = state.result.categories
            val next = ArrayList<MaterialCategory>()
            val rest = ArrayList<String>()
            for (i in categories.indices) {
                val cat = categories[i]
                if (i == catIndex) {
                    val ids = cat.itemIds.filter { it != itemId }.toMutableList()
                    if (cat.itemIds.contains(itemId)) rest.add(itemId)
                    if (ids.isNotEmpty()) next.add(MaterialCategory(cat.name, ids, cat.reason))
                } else {
                    next.add(cat)
                }
            }
            var merged = false
            for (i in next.indices) {
                if (MaterialBuiltinCategory.isUncategorized(next[i].name)) {
                    val ids = next[i].itemIds.toMutableList()
                    for (id in rest) if (!ids.contains(id)) ids.add(id)
                    next[i] = MaterialCategory(MaterialBuiltinCategory.UNCATEGORIZED, ids, next[i].reason)
                    merged = true
                    break
                }
            }
            if (!merged && rest.isNotEmpty()) {
                next.add(
                    MaterialCategory(
                        MaterialBuiltinCategory.UNCATEGORIZED,
                        rest.toMutableList(),
                        t(R.string.material_user_manually_moved_out_of_category)
                    )
                )
            }
            state.copy(result = state.result.copy(categories = next))
        }
    }

    /** 资料被删除后，从整理结果里剔除它的 id，并清掉提到它标题 / 正文开头的提示行。 */
    private fun materialDropIdFromResult(id: String) {
        _materialUiState.update { state ->
            val next = ArrayList<MaterialCategory>()
            for (cat in state.result.categories) {
                val ids = cat.itemIds.filter { it != id }.toMutableList()
                if (ids.isNotEmpty()) next.add(MaterialCategory(cat.name, ids, cat.reason))
            }
            val stale = ArrayList<String>()
            stale.add(id)
            for (m in state.items) {
                if (m.id == id) {
                    if (m.title.isNotEmpty()) stale.add(m.title)
                    if (m.content.isNotEmpty()) stale.add("\"" + m.content.take(12))
                }
            }
            fun cleanLines(lines: List<String>): MutableList<String> {
                val kept = ArrayList<String>()
                for (line in lines) {
                    var hit = false
                    for (token in stale) {
                        if (token.isNotEmpty() && line.contains(token)) {
                            hit = true
                            break
                        }
                    }
                    if (!hit) kept.add(line)
                }
                return kept
            }
            state.copy(
                result = state.result.copy(
                    categories = next,
                    foreignNotes = cleanLines(state.result.foreignNotes),
                    summaries = cleanLines(state.result.summaries),
                    duplicateHints = cleanLines(state.result.duplicateHints)
                )
            )
        }
    }
}
