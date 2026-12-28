package com.flownote.learning.ui

import com.flownote.learning.model.FlowLog
import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.content.FileProvider
import com.flownote.learning.R
import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.DeviceService
import com.flownote.learning.model.DocumentParseService
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.MaterialBuiltinCategory
import com.flownote.learning.model.MaterialCategory
import com.flownote.learning.model.MaterialItem
import com.flownote.learning.model.MaterialLang
import com.flownote.learning.model.MaterialOrigin
import com.flownote.learning.model.MaterialOrganizeService
import com.flownote.learning.model.MaterialStore
import com.flownote.learning.model.OrganizeResult
import com.flownote.learning.model.ProfileSnapshotStore
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.SceneUtil
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.VerifyState
import com.flownote.learning.model.emptyOrganizeResult
import com.flownote.learning.model.formatDateTime
import com.flownote.learning.model.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.flownote.learning.model.replaceNote
import com.flownote.learning.model.updateNote

private const val ORGANIZE_CANCEL_KEY = "material_organize"

@Composable
fun MaterialPanelContent() {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val vm: FlowNoteViewModel = viewModel()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val activeId by vm.activeId.collectAsStateWithLifecycle()
    val dataRev by vm.dataRev.collectAsStateWithLifecycle()
    val libraryEnterRev by vm.libraryEnterRev.collectAsStateWithLifecycle()
    val lang by vm.language.collectAsStateWithLifecycle()

    var libItems by remember { mutableStateOf<List<MaterialItem>>(emptyList()) }
    var libResult by remember { mutableStateOf(emptyOrganizeResult()) }
    var libBusy by remember { mutableStateOf(false) }
    var libShowAdd by remember { mutableStateOf(false) }
    var libTitle by remember { mutableStateOf("") }
    var libContent by remember { mutableStateOf("") }
    var libCourse by remember { mutableStateOf("") }
    var libLang by remember { mutableStateOf(MaterialLang.ZH) }
    var libScene by remember { mutableStateOf(StudyScene.IN_CLASS) }
    var libEditId by remember { mutableStateOf("") }
    var libEditCategory by remember { mutableStateOf("") }
    var libImportBusy by remember { mutableStateOf(false) }
    var showMatEdit by remember { mutableStateOf(false) }
    var editMatId by remember { mutableStateOf("") }
    var editMatTitle by remember { mutableStateOf("") }
    var editMatContent by remember { mutableStateOf("") }
    var editMatCourse by remember { mutableStateOf("") }
    var failedImageIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var removeTarget by remember { mutableStateOf<MaterialItem?>(null) }
    var adding by remember { mutableStateOf(false) }
    var idSeq by remember { mutableStateOf(0) }
    val libRunSeq = remember { intArrayOf(0) }
    var organizeKey by remember { mutableStateOf("") }
    var libQuery by remember { mutableStateOf("") }

    fun nextMaterialId(): String {
        idSeq++
        return "mat-" + System.currentTimeMillis() + "-" + idSeq
    }

    suspend fun loadItems() {
        val sessionsNow = vm.sessions.value
        val loaded = withContext(Dispatchers.Default) {
            // 任一读取失败都保留上一次列表：把「读不到」当成空会把镜像资料误标为未入库
            val all = MaterialStore.allOrNull() ?: return@withContext null
            val noteIds = sessionsNow.flatMap { it.notes }.map { it.id }.toSet()
            val confirmedIds = ConfirmedNoteStore.allOrNull()?.map { it.noteId }?.toSet()
                ?: return@withContext null
            // 资料库只展示手动添加/导入的资料，以及已经确认入库的笔记镜像；未入库笔记不出现在资料库
            all.filter { m -> if (noteIds.contains(m.id)) confirmedIds.contains(m.id) else true }
        }
        if (loaded != null) libItems = loaded
    }

    fun findNoteById(id: String): Pair<StudySession, NoteItem>? {
        for (s in vm.sessions.value) {
            for (n in s.notes) {
                if (n.id == id) return Pair(s, n)
            }
        }
        return null
    }

    fun currentCourse(): String {
        return sessions.firstOrNull { it.id == activeId }?.course ?: sessions.firstOrNull()?.course ?: ""
    }

    fun detectLang(text: String): String {
        var cjk = 0
        var latin = 0
        val n = minOf(text.length, 600)
        for (i in 0 until n) {
            val ch = text[i]
            if (ch.code in 0x4E00..0x9FFF) cjk++
            else if (ch in 'A'..'Z' || ch in 'a'..'z') latin++
        }
        return if (latin > 20 && cjk < latin * 0.3) MaterialLang.EN else MaterialLang.ZH
    }

    fun categoryDisplay(name: String): String = when (name) {
        MaterialBuiltinCategory.UNCATEGORIZED -> t(R.string.material_uncategorized)
        MaterialBuiltinCategory.OTHER -> t(R.string.materialorganize_other_materials)
        else -> name
    }

    fun renameCategory(index: Int, name: String) {
        val canonical = when (name) {
            t(R.string.material_uncategorized) -> MaterialBuiltinCategory.UNCATEGORIZED
            t(R.string.materialorganize_other_materials) -> MaterialBuiltinCategory.OTHER
            else -> name
        }
        val next = ArrayList<MaterialCategory>()
        for (i in libResult.categories.indices) {
            val cat = libResult.categories[i]
            if (i == index) next.add(MaterialCategory(canonical, cat.itemIds, cat.reason)) else next.add(cat)
        }
        libResult = libResult.copy(categories = next)
    }

    fun removeFromCategory(catIndex: Int, itemId: String) {
        val next = ArrayList<MaterialCategory>()
        val rest = ArrayList<String>()
        for (i in libResult.categories.indices) {
            val cat = libResult.categories[i]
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
            if (next[i].name == MaterialBuiltinCategory.UNCATEGORIZED) {
                val ids = next[i].itemIds.toMutableList()
                for (id in rest) if (!ids.contains(id)) ids.add(id)
                next[i] = MaterialCategory(MaterialBuiltinCategory.UNCATEGORIZED, ids, next[i].reason)
                merged = true
                break
            }
        }
        if (!merged && rest.isNotEmpty()) {
            next.add(MaterialCategory(MaterialBuiltinCategory.UNCATEGORIZED, rest.toMutableList(), t(R.string.material_user_manually_moved_out_of_category)))
        }
        libResult = libResult.copy(categories = next)
    }

    fun dropIdFromResult(id: String) {
        val next = ArrayList<MaterialCategory>()
        for (cat in libResult.categories) {
            val ids = cat.itemIds.filter { it != id }.toMutableList()
            if (ids.isNotEmpty()) next.add(MaterialCategory(cat.name, ids, cat.reason))
        }
        val stale = ArrayList<String>()
        stale.add(id)
        for (m in libItems) {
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
        libResult = libResult.copy(
            categories = next,
            foreignNotes = cleanLines(libResult.foreignNotes),
            summaries = cleanLines(libResult.summaries),
            duplicateHints = cleanLines(libResult.duplicateHints)
        )
    }

    fun titleOf(id: String): String {
        val m = libItems.firstOrNull { it.id == id } ?: return id
        return if (m.title.length > 12) m.title.take(12) + "…" else m.title
    }

    fun addItem() {
        if (adding) return
        if (libTitle.trim().isEmpty() || libContent.trim().isEmpty()) {
            toast(t(R.string.material_please_fill_in_title_and_content))
            return
        }
        adding = true
        vm.viewModelScope.launch {
            try {
                val item = MaterialItem(
                    id = nextMaterialId(),
                    title = libTitle.trim(),
                    content = libContent.trim(),
                    course = if (libCourse.trim().isNotEmpty()) libCourse.trim() else currentCourse(),
                    scene = libScene,
                    lang = libLang,
                    origin = MaterialOrigin.PASTE,
                    category = "", summary = "", mediaUri = "",
                    createdAt = System.currentTimeMillis()
                )
                if (!MaterialStore.add(item)) {
                    toast(t(R.string.material_failed_to_save_material_please_try))
                    return@launch
                }
                ProfileSnapshotStore.refresh(vm.sessions.value)
                libTitle = ""
                libContent = ""
                libCourse = ""
                libShowAdd = false
                loadItems()
            } finally {
                adding = false
            }
        }
    }

    fun organize() {
        if (libBusy) {
            libRunSeq[0]++
            CloudLLMService.cancel(organizeKey)
            libBusy = false
            return
        }
        val seq = libRunSeq[0] + 1
        libRunSeq[0] = seq
        // 每次请求使用独立取消键，避免旧请求在取消后被后续请求“复活”
        val runKey = "$ORGANIZE_CANCEL_KEY-$seq"
        organizeKey = runKey
        libBusy = true
        toast(t(R.string.material_classifying_materials))
        vm.viewModelScope.launch {
            try {
                val config: LLMConfig = LLMConfigService.load()
                if (seq != libRunSeq[0]) return@launch
                val result: OrganizeResult = MaterialOrganizeService.organize(libItems, vm.sessions.value, config, runKey)
                if (seq != libRunSeq[0]) return@launch
                libResult = result
            } catch (e: Exception) {
                if (seq != libRunSeq[0]) return@launch
                libResult = emptyOrganizeResult().copy(error = t(R.string.material_organizing_failed_please_retry))
            } finally {
                if (seq == libRunSeq[0]) libBusy = false
            }
        }
    }

    fun applyCategories() {
        if (libResult.categories.isEmpty()) {
            toast(t(R.string.material_no_category_results_yet))
            return
        }
        vm.viewModelScope.launch {
            val saved = MaterialStore.applyCategories(libResult.categories)
            if (!saved) {
                toast(t(R.string.material_failed_to_save_material_please_try))
                return@launch
            }
            ProfileSnapshotStore.refresh(vm.sessions.value)
            loadItems()
        }
    }

    fun saveItemCategory() {
        vm.viewModelScope.launch {
            var updatedOk = false
            for (m in libItems) {
                if (m.id == libEditId) {
                    updatedOk = MaterialStore.update(m.copy(category = libEditCategory.trim()))
                    break
                }
            }
            if (!updatedOk) {
                toast(t(R.string.material_failed_to_save_material_please_try))
                return@launch
            }
            libEditId = ""
            libEditCategory = ""
            ProfileSnapshotStore.refresh(vm.sessions.value)
            loadItems()
        }
    }

    fun openEditMaterial(item: MaterialItem) {
        editMatId = item.id
        editMatTitle = item.title
        editMatContent = item.content
        editMatCourse = item.course
        showMatEdit = true
    }

    fun saveMaterialEdit() {
        val title = editMatTitle.trim()
        val content = editMatContent.trim()
        if (title.isEmpty() || content.isEmpty()) {
            toast(t(R.string.material_title_and_content_cannot_be_empty))
            return
        }
        val targetId = editMatId
        val course = editMatCourse.trim()
        vm.viewModelScope.launch {
            val prevItem = libItems.firstOrNull { it.id == targetId }
                ?: MaterialStore.all().firstOrNull { it.id == targetId }
            if (prevItem == null) {
                toast(t(R.string.material_failed_to_save_material_please_try))
                return@launch
            }
            val updatedItem = prevItem.copy(title = title, content = content, course = course)
            val updatedOk = MaterialStore.update(updatedItem)
            if (!updatedOk) {
                toast(t(R.string.material_failed_to_save_material_please_try))
                return@launch
            }
            // 已入库笔记镜像在资料库中编辑正文时，同步回写笔记正文与确认库（保留修正历史）。
            val linked = findNoteById(targetId)
            if (linked != null) {
                val (session, note) = linked
                val prevConfirmed = ConfirmedNoteStore.get(note.id)
                var confirmedChanged = false
                try {
                    if (note.text != content) {
                        val corrected = note.applyCorrection(content)
                        val putOk = ConfirmedNoteStore.put(
                            corrected, session.id, session.course, session.scene, session.createdAt
                        )
                        if (!putOk) throw IllegalStateException("confirmed store put failed")
                        confirmedChanged = true
                        val saved = vm.commitSessions { list -> list.replaceNote(corrected, session.id) }
                        if (!saved) throw IllegalStateException("save sessions failed")
                    }
                } catch (e: Exception) {
                    try {
                        if (confirmedChanged) {
                            if (prevConfirmed != null) ConfirmedNoteStore.restore(prevConfirmed)
                            else ConfirmedNoteStore.remove(note.id)
                        }
                    } catch (ignored: Exception) {
                        FlowLog.w("MaterialPanel", "swallowed exception", ignored)
                    }

                    MaterialStore.update(prevItem)
                    toast(t(R.string.material_failed_to_save_material_please_try))
                    loadItems()
                    return@launch
                }
                if (confirmedChanged) {
                    vm.refreshReviewWidget()
                }
            }
            showMatEdit = false
            ProfileSnapshotStore.refresh(vm.sessions.value)
            loadItems()
        }
    }

    fun removeMaterial(item: MaterialItem) {
        vm.viewModelScope.launch {
            val linked = findNoteById(item.id)
            if (linked != null) {
                // 笔记镜像：资料库里的「删除」等价于在笔记页撤销入库，不删除笔记本身
                val (_, note) = linked
                val prevConfirmed = ConfirmedNoteStore.get(note.id)
                val prevMaterial = MaterialStore.snapshot(note.id)
                val removedConfirmed = ConfirmedNoteStore.remove(note.id)
                val removedMat = removedConfirmed && MaterialStore.remove(note.id)
                if (!removedConfirmed || !removedMat) {
                    if (prevConfirmed != null) ConfirmedNoteStore.restore(prevConfirmed) else ConfirmedNoteStore.remove(note.id)
                    MaterialStore.restoreSnapshot(note.id, prevMaterial)
                    toast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                val saved = vm.commitSessions { list -> list.updateNote(note.id) { it.copy(verify = VerifyState.UNCHECKED) } }
                if (!saved) {
                    if (prevConfirmed != null) ConfirmedNoteStore.restore(prevConfirmed) else ConfirmedNoteStore.remove(note.id)
                    MaterialStore.restoreSnapshot(note.id, prevMaterial)
                    toast(t(R.string.capture_operation_failed_please_try_again))
                    return@launch
                }
                if (libResult.source.isNotEmpty()) dropIdFromResult(item.id)
                ReviewScheduler.purgeNoteStates(listOf(note.id))
                ProfileSnapshotStore.refresh(vm.sessions.value)
                vm.refreshReviewWidget()
                loadItems()
                toast(t(R.string.material_material_deleted_you_can_re_ingest))
                return@launch
            }
            val removed = MaterialStore.remove(item.id)
            if (!removed) {
                toast(t(R.string.material_failed_to_delete_material_please_try))
                return@launch
            }
            if (libResult.source.isNotEmpty()) dropIdFromResult(item.id)
            // 读失败时无法确认引用关系，保守跳过删除，避免误删仍被引用的文件
            val materialsNow = MaterialStore.allOrNull()
            if (item.mediaUri.isNotEmpty()) {
                var stillUsed = false
                for (s in vm.sessions.value) for (n in s.notes) if (n.mediaUri == item.mediaUri) stillUsed = true
                if (!stillUsed && materialsNow != null) {
                    for (m in materialsNow) if (m.mediaUri == item.mediaUri) stillUsed = true
                }
                if (!stillUsed && materialsNow != null) {
                    DeviceService.removeSandboxMedia(item.mediaUri, context.filesDir.absolutePath)
                }
            }
            if (item.fileUri.isNotEmpty()) {
                var stillUsed = false
                if (materialsNow != null) {
                    for (m in materialsNow) if (m.fileUri == item.fileUri) stillUsed = true
                }
                if (!stillUsed && materialsNow != null) {
                    DeviceService.removeSandboxMedia(item.fileUri, context.filesDir.absolutePath)
                }
            }
            ProfileSnapshotStore.refresh(vm.sessions.value)
            loadItems()
            toast(t(R.string.material_material_deleted))
        }
    }

    fun openMaterialFile(item: MaterialItem) {
        val uriStr = item.fileUri
        if (uriStr.isEmpty()) return
        val file = File(uriStr.removePrefix("file://"))
        if (!file.exists()) {
            toast(t(R.string.material_the_original_file_is_missing_or_invalid))
            return
        }
        try {
            val contentUri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            val mime = when (DeviceService.fileSuffix(file.name)) {
                "pdf" -> "application/pdf"
                "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                else -> "text/plain"
            }
            val view = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri(item.fileName.ifEmpty { file.name }, contentUri)
            }
            context.startActivity(view)
        } catch (e: Exception) {
            toast(t(R.string.material_no_app_found_to_open_this_file))
        }
    }

    fun handleImport(uri: android.net.Uri) {
        vm.viewModelScope.launch {
            libImportBusy = true
            var sandboxPath = ""
            var fileSaved = false
            try {
                val fileName = DeviceService.fileNameFromUri(context, uri.toString())
                val suffix = DeviceService.fileSuffix(fileName)
                if (suffix != "pdf" && suffix != "docx" && suffix != "pptx" && suffix != "txt" && suffix != "md") {
                    toast(t(R.string.material_only_pdf_word_ppt_txt_md_files_are))
                    return@launch
                }
                sandboxPath = try {
                    val limit = if (suffix == "txt" || suffix == "md") 2L * 1024 * 1024 else 0L
                    withContext(Dispatchers.IO) {
                        DeviceService.copyUriToSandbox(context, uri.toString(), ".$suffix", limit, "imported")
                    }
                } catch (e: Exception) {
                    if (e.message == "file_too_large") {
                        // 文本类上限 2MB；PDF/Word/PPT 走 DeviceService 默认上限（32MB），提示不能混用
                        if (suffix == "txt" || suffix == "md") {
                            toast(t(R.string.material_text_file_exceeds_2mb_import_not))
                        } else {
                            toast(t(R.string.material_document_file_too_large_import_not))
                        }
                    } else {
                        toast(t(R.string.aicapability_failed_to_read_file))
                    }
                    return@launch
                }
                var text = ""
                var kindMsg = t(R.string.material_text_imported)
                try {
                    if (suffix == "txt" || suffix == "md") {
                        val f = File(sandboxPath)
                        if (f.length() > 2L * 1024 * 1024) {
                            DeviceService.removeSandboxFile(sandboxPath)
                            toast(t(R.string.material_text_file_exceeds_2mb_import_not))
                            return@launch
                        }
                        text = withContext(Dispatchers.IO) { f.readText(Charsets.UTF_8) }
                        kindMsg = t(R.string.material_text_imported)
                    } else {
                        val parsed = withContext(Dispatchers.IO) { DocumentParseService.parse(sandboxPath, suffix) }
                        if (!parsed.success || parsed.text.trim().isEmpty()) {
                            DeviceService.removeSandboxFile(sandboxPath)
                            if (suffix == "pdf") {
                                toast(t(R.string.capture_pdf_recognition_failed) + "：" + parsed.message)
                            } else {
                                toast(parsed.message)
                            }
                            return@launch
                        }
                        text = parsed.text.trim()
                        kindMsg = parsed.message
                    }
                } catch (e: Exception) {
                    DeviceService.removeSandboxFile(sandboxPath)
                    toast(t(R.string.material_failed_to_parse_file))
                    return@launch
                }
                if (text.trim().isEmpty()) {
                    DeviceService.removeSandboxFile(sandboxPath)
                    toast(t(R.string.material_no_text_parsed_from_the_file))
                    return@launch
                }
                if (text.length > 6000) text = text.take(6000) + t(R.string.capture_n_content_truncated_see_the_original)
                val dot = fileName.lastIndexOf('.')
                val title = if (dot > 0) fileName.substring(0, dot) else fileName
                val item = MaterialItem(
                    id = nextMaterialId(),
                    title = title.ifEmpty { t(R.string.material_import_material) },
                    content = text.trim(),
                    course = if (libCourse.trim().isNotEmpty()) libCourse.trim() else currentCourse(),
                    scene = libScene,
                    lang = detectLang(text),
                    origin = MaterialOrigin.IMPORT,
                    category = "", summary = "", mediaUri = "",
                    createdAt = System.currentTimeMillis(),
                    fileUri = "file://" + sandboxPath,
                    fileName = fileName
                )
                if (!MaterialStore.add(item)) {
                    toast(t(R.string.material_failed_to_save_material_please_try))
                    return@launch
                }
                fileSaved = true
                ProfileSnapshotStore.refresh(vm.sessions.value)
                loadItems()
                libCourse = ""
                libShowAdd = false
                toast(kindMsg + t(R.string.material_parsed_and_saved_to_the_library))
            } finally {
                if (sandboxPath.isNotEmpty() && !fileSaved) DeviceService.removeSandboxFile(sandboxPath)
                libImportBusy = false
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleImport(uri)
    }

    LaunchedEffect(sessions, dataRev, libraryEnterRev) {
        libEditId = ""
        libEditCategory = ""
        loadItems()
    }

    DisposableEffect(Unit) {
        onDispose {
            if (libBusy) {
                libRunSeq[0]++
                CloudLLMService.cancel(organizeKey)
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // 资料库标题
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Text(t(R.string.material_library) + libItems.size + t(R.string.material_sets), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
            FlowButton(
                if (libShowAdd) t(R.string.apppanels_collapse) else t(R.string.material_add_material), { libShowAdd = !libShowAdd },
                height = 32.dp, bg = c.primaryLight, fg = c.onPrimaryLight, horizontalPadding = 12.dp
            )
        }

        // 本地资料搜索（只搜索本机资料库内容，不联网）
        StateScoped({ libQuery }) { queryValue ->
            FlowTextField(
                value = queryValue,
                onValueChange = { libQuery = it },
                placeholder = t(R.string.material_search_local_materials),
                modifier = Modifier.padding(bottom = 12.dp),
                minHeight = 44.dp, fontSize = 13, leadingIcon = Icons.Rounded.Search
            )
        }

        AnimatedVisibility(
            visible = libShowAdd,
            enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
            exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
        ) {
            CardBox(modifier = Modifier.padding(bottom = 12.dp)) {
                FlowTextField(libTitle, { libTitle = it }, placeholder = t(R.string.material_material_title), minHeight = 40.dp, fontSize = 12)
                Spacer(Modifier.height(6.dp))
                FlowTextField(libCourse, { libCourse = it }, placeholder = t(R.string.material_course_leave_blank_to_use_current), minHeight = 40.dp, fontSize = 12)
                Spacer(Modifier.height(6.dp))
                FlowTextField(libContent, { libContent = it }, placeholder = t(R.string.material_paste_material_content), singleLine = false, minHeight = 90.dp, fontSize = 12)
                Spacer(Modifier.height(6.dp))
                Text(t(R.string.apppanels_language), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowSegmented(
                    options = listOf(t(R.string.material_chinese) to MaterialLang.ZH, t(R.string.material_english) to MaterialLang.EN, t(R.string.profile_other) to MaterialLang.OTHER),
                    selected = libLang,
                    onSelect = { libLang = it }
                )
                Text(t(R.string.capture_scene), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowSegmented(
                    options = listOf(t(R.string.data_in_class) to StudyScene.IN_CLASS, t(R.string.data_after_class) to StudyScene.AFTER_CLASS),
                    selected = libScene,
                    onSelect = { libScene = it }
                )
                Spacer(Modifier.height(8.dp))
                FlowButton(
                    if (libImportBusy) t(R.string.material_parsing_file) else t(R.string.material_import_from_file_pdf_word_ppt_txt),
                    {
                        importLauncher.launch(
                            arrayOf(
                                "application/pdf",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                                "text/*"
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth(), height = 40.dp, bg = c.primaryLight, fg = c.onPrimaryLight, enabled = !libImportBusy
                )
                if (libImportBusy) {
                    FlowWavyProgress(
                        progress = null,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        color = c.primary,
                        trackColor = c.card
                    )
                }
                Spacer(Modifier.height(8.dp))
                FlowButton(
                    t(R.string.material_save_to_library), { addItem() }, modifier = Modifier.fillMaxWidth(), height = 40.dp
                )
            }
        }

        val shownItemsState = remember(libItems) {
            derivedStateOf {
                val ordered = libItems.reversed()
                val query = libQuery.trim()
                if (query.isEmpty()) ordered else ordered.filter { m ->
                    m.title.contains(query, ignoreCase = true) ||
                        m.content.contains(query, ignoreCase = true) ||
                        m.course.contains(query, ignoreCase = true) ||
                        m.category.contains(query, ignoreCase = true)
                }
            }
        }

        if (libItems.isEmpty()) {
            Text(
                t(R.string.material_the_library_is_empty_add_or_import), style = MaterialTheme.typography.bodySmall, color = c.textHint,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
            )
        } else {
            StateScoped({ shownItemsState.value }) { shownItems ->
                if (shownItems.isEmpty()) {
                    Text(
                        t(R.string.material_no_matching_materials_found), style = MaterialTheme.typography.bodySmall, color = c.textHint,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
                    )
                }
                AnimatedPlacementColumn(items = shownItems, keyOf = { it.id }) { m ->
            CardBox(animateSize = true, modifier = Modifier.padding(bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        m.title, style = MaterialTheme.typography.bodySmall, color = c.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    TagChip(MaterialLang.label(m.lang), c.onAccentLight, c.accentLight)
                }
                if (m.content.trim().isNotEmpty()) {
                    Text(
                        m.content.trim(), style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    )
                }
                if (m.fileUri.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(c.bg)
                            .clickable(onClickLabel = t(R.string.components_tap_to_view)) {
                                haptics.tick()
                                openMaterialFile(m)
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Description,
                            contentDescription = null,
                            tint = c.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            m.fileName.ifEmpty { File(m.fileUri.removePrefix("file://")).name },
                            style = MaterialTheme.typography.labelSmall, color = c.primary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 6.dp).weight(1f)
                        )
                        Text(t(R.string.components_tap_to_view), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                    }
                }
                if (m.mediaUri.isNotEmpty() && !failedImageIds.contains(m.id)) {
                    val (bmp, failed) = rememberLocalBitmap(m.mediaUri, maxSide = 720)
                    val imageBitmap = remember(bmp) { bmp?.asImageBitmap() }
                    if (imageBitmap != null) {
                        Box(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            androidx.compose.foundation.Image(
                                bitmap = imageBitmap, contentDescription = t(R.string.components_tap_to_view),
                                modifier = Modifier.fillMaxWidth().height(110.dp)
                                    .clip(MaterialTheme.shapes.small).background(c.bg)
                                    .clickable(onClickLabel = t(R.string.components_tap_to_view)) {
                                        haptics.tick()
                                        vm.setPreviewImageUri(m.mediaUri)
                                    },
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit
                            )
                            TagChip(
                                t(R.string.components_tap_to_view), Color.White, c.mask,
                                Modifier.align(Alignment.BottomEnd).padding(8.dp)
                            )
                        }
                    } else if (failed) {
                        LaunchedEffect(m.id) { failedImageIds = failedImageIds + m.id }
                    }
                } else if (m.mediaUri.isNotEmpty()) {
                    Text(
                        t(R.string.components_image_file_is_missing_or_invalid_and), style = MaterialTheme.typography.labelSmall, color = c.textHint,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(MaterialTheme.shapes.small).background(c.bg).padding(8.dp)
                    )
                }
                Text(
                    SceneUtil.label(m.scene) + " · " +
                        (if (m.category.isNotEmpty()) t(R.string.material_category) + categoryDisplay(m.category) else t(R.string.material_uncategorized)) +
                        " · " + MaterialOrigin.label(m.origin),
                    style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp)
                )
                if (m.createdAt > 0) {
                    Text(
                        t(R.string.components_created) + formatDateTime(m.createdAt),
                        style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    FlowButton(
                        t(R.string.material_change_category), { libEditId = m.id; libEditCategory = m.category }, height = 28.dp, radius = 8.dp,
                        bg = c.primaryLight, fg = c.onPrimaryLight, fontSize = 11, horizontalPadding = 10.dp
                    )
                    Spacer(Modifier.width(6.dp))
                    FlowButton(
                        t(R.string.material_edit), { openEditMaterial(m) }, height = 28.dp, radius = 8.dp,
                        bg = c.accentLight, fg = c.onAccentLight, fontSize = 11, horizontalPadding = 10.dp
                    )
                    Spacer(Modifier.width(6.dp))
                    FlowButton(
                        t(R.string.capture_delete),
                        { removeTarget = m }, height = 28.dp,
                        bg = c.dangerLight, fg = c.onDangerLight, fontSize = 11, horizontalPadding = 10.dp
                    )
                }
                AnimatedVisibility(
                    visible = libEditId == m.id,
                    enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                        fadeIn(animationSpec = motion.fastEffectsSpec()),
                    exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                        fadeOut(animationSpec = motion.fastEffectsSpec())
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        FlowTextField(
                            libEditCategory, { libEditCategory = it }, placeholder = t(R.string.material_enter_new_category_name),
                            modifier = Modifier.weight(1f), minHeight = 32.dp, fontSize = 11, bg = c.bg, radius = 8.dp
                        )
                        Spacer(Modifier.width(6.dp))
                        FlowButton(t(R.string.material_save), { saveItemCategory() }, height = 32.dp, radius = 8.dp, fontSize = 11, horizontalPadding = 10.dp)
                    }
                }
            }
                }
            }
        }

        // 一键分类资料
        FlowButton(
            if (libBusy) t(R.string.material_cancel_classification) else t(R.string.material_classify_materials), { haptics.tick(); organize() },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp), height = 46.dp, fontSize = 14, bold = true,
            bg = if (libBusy) c.dangerLight else c.primary, fg = if (libBusy) c.onDangerLight else c.onPrimary,
            enabled = libBusy || libItems.isNotEmpty()
        )
        AnimatedVisibility(
            visible = libBusy,
            enter = fadeIn(animationSpec = motion.fastEffectsSpec()),
            exit = fadeOut(animationSpec = motion.fastEffectsSpec())
        ) {
            FlowWavyProgress(
                progress = null,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                color = c.primary,
                trackColor = c.card
            )
        }
        Spacer(Modifier.height(12.dp))

        // 整理结果
        if (libResult.source.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(if (libResult.degraded) c.warningLight else c.primaryLight)
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        libResult.source.ifEmpty { if (libResult.degraded) t(R.string.materialorganize_on_device_keyword_clustering_extractive) else t(R.string.material_cloud_generated_organized_by_profile) },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (libResult.degraded) c.warning else c.primary, modifier = Modifier.weight(1f)
                    )
                    if (libResult.webUsed) {
                        Text(
                            t(R.string.material_web_search_used),
                            style = MaterialTheme.typography.labelSmall, color = c.success
                        )
                    }
                }
                if (libResult.citation.isNotEmpty()) {
                    Text(libResult.citation, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
                }
                if (libResult.error.isNotEmpty()) {
                    Text(
                        libResult.error, style = MaterialTheme.typography.labelSmall,
                        color = if (libResult.degraded) c.warning else c.danger, modifier = Modifier.padding(top = 4.dp)
                    )
                }
                if (libResult.webUsed && libResult.webSources.isNotEmpty()) {
                    Text(
                        t(R.string.material_search) + libResult.webSources.joinToString(" / "),
                        style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }

            for ((idx, cat) in libResult.categories.withIndex()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(c.card)
                        .border(1.dp, c.divider, MaterialTheme.shapes.medium)
                        .padding(12.dp)
                ) {
                    FlowTextField(
                        categoryDisplay(cat.name), { renameCategory(idx, it) }, placeholder = t(R.string.material_category_name),
                        minHeight = 34.dp, fontSize = 12
                    )
                    Text(t(R.string.material_basis) + cat.reason, style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
                    FlowRow(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        for (id in cat.itemIds) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .padding(end = 6.dp, bottom = 6.dp)
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(c.accentLight)
                                    .padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp)
                            ) {
                                Text(titleOf(id), style = MaterialTheme.typography.labelSmall, color = c.text)
                                FlowIconButton(
                                    onClick = { haptics.tick(); removeFromCategory(idx, id) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = t(R.string.material_remove_from_category),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (libResult.summaries.isNotEmpty()) {
                ResultNoteBox(
                    title = if (libResult.degraded) t(R.string.material_long_text_summary_on_device_extractive) else t(R.string.material_long_text_summary),
                    lines = libResult.summaries, bg = c.accentLight, titleColor = c.accent
                )
            }
            if (libResult.duplicateHints.isNotEmpty()) {
                ResultNoteBox(
                    title = t(R.string.material_suspected_duplicate), lines = libResult.duplicateHints,
                    bg = c.warningLight, titleColor = c.warning
                )
            }
            if (libResult.foreignNotes.isNotEmpty()) {
                ResultNoteBox(
                    title = if (libResult.degraded) t(R.string.material_foreign_material_notice_not_translated) else t(R.string.material_foreign_material_summary_terminology),
                    lines = libResult.foreignNotes, bg = c.accentLight, titleColor = c.accent
                )
            }

            FlowButton(
                t(R.string.material_save_category_results), { applyCategories() }, modifier = Modifier.fillMaxWidth(), height = 42.dp,
                bg = c.success, fg = c.onSuccess, bold = true
            )
        }
    }

    if (showMatEdit) {
        BottomSheetBox(onDismiss = { showMatEdit = false }) {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(t(R.string.material_edit_material), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))
                Text(t(R.string.material_title), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                FlowTextField(editMatTitle, { editMatTitle = it }, placeholder = t(R.string.material_material_title), minHeight = 40.dp, fontSize = 12)
                Text(t(R.string.material_course), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowTextField(editMatCourse, { editMatCourse = it }, placeholder = t(R.string.capture_course_optional), minHeight = 40.dp, fontSize = 12)
                Text(t(R.string.material_content), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowTextField(editMatContent, { editMatContent = it }, placeholder = t(R.string.material_material_content), singleLine = false, minHeight = 180.dp, fontSize = 12)
                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    FlowButton(
                        t(R.string.apppanels_cancel), { showMatEdit = false }, modifier = Modifier.weight(1f), height = 40.dp,
                        bg = c.bg, fg = c.textSecondary
                    )
                    Spacer(Modifier.width(10.dp))
                    FlowButton(
                        t(R.string.capture_save_changes), { saveMaterialEdit() }, modifier = Modifier.weight(1f), height = 40.dp, bold = true
                    )
                }
            }
        }
    }

    removeTarget?.let { item ->
        val linkedNote = findNoteById(item.id)
        if (linkedNote != null) {
            FlowDialog(
                title = t(R.string.material_delete_material),
                message = t(R.string.material_this_will_delete_material) + item.title + t(R.string.material_from_the_library_you_can_re_ingest),
                confirmText = t(R.string.capture_delete),
                onConfirm = {
                    removeTarget = null
                    removeMaterial(item)
                },
                onDismiss = { removeTarget = null },
                dismissText = t(R.string.apppanels_cancel),
                danger = true
            )
        } else {
            FlowDialog(
                title = t(R.string.material_delete_material),
                message = t(R.string.material_this_will_delete_material) + item.title + t(R.string.material_this_is_irreversible_delete),
                confirmText = t(R.string.capture_delete),
                onConfirm = {
                    removeTarget = null
                    removeMaterial(item)
                },
                onDismiss = { removeTarget = null },
                dismissText = t(R.string.apppanels_cancel),
                danger = true
            )
        }
    }
}

@Composable
private fun ResultNoteBox(title: String, lines: List<String>, bg: Color, titleColor: Color) {
    val c = flowColors()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(MaterialTheme.shapes.small)
            .background(bg)
            .padding(12.dp)
    ) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = titleColor)
        for (line in lines) {
            Text(line, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
