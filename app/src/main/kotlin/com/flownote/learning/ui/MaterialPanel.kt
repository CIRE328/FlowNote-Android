package com.flownote.learning.ui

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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.DeviceService
import com.flownote.learning.model.DocumentParseService
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLMConfigService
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
import com.flownote.learning.model.StorageService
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

private const val ORGANIZE_CANCEL_KEY = "material_organize"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MaterialPanelContent() {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val sessions = AppState.sessions
    val activeId = AppState.activeId
    val rev = AppState.rev
    val lang = AppState.language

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
        val sessionsNow = AppState.sessions
        libItems = withContext(Dispatchers.Default) {
            val all = MaterialStore.all()
            val noteIds = sessionsNow.flatMap { it.notes }.map { it.id }.toSet()
            val confirmedIds = ConfirmedNoteStore.all().map { it.noteId }.toSet()
            // 资料库只展示手动添加/导入的资料，以及已经确认入库的笔记镜像；未入库笔记不出现在资料库
            all.filter { m -> if (noteIds.contains(m.id)) confirmedIds.contains(m.id) else true }
        }
    }

    fun findNoteById(id: String): Pair<StudySession, NoteItem>? {
        for (s in AppState.sessions) {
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
        val n = Math.min(text.length, 600)
        for (i in 0 until n) {
            val ch = text[i]
            if (ch.code in 0x4E00..0x9FFF) cjk++
            else if (ch in 'A'..'Z' || ch in 'a'..'z') latin++
        }
        return if (latin > 20 && cjk < latin * 0.3) MaterialLang.EN else MaterialLang.ZH
    }

    fun categoryDisplay(name: String): String = when (name) {
        "未分类" -> t("未分类")
        "其他资料" -> t("其他资料")
        else -> name
    }

    fun renameCategory(index: Int, name: String) {
        val canonical = when (name) {
            t("未分类") -> "未分类"
            t("其他资料") -> "其他资料"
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
            if (next[i].name == "未分类") {
                val ids = next[i].itemIds.toMutableList()
                for (id in rest) if (!ids.contains(id)) ids.add(id)
                next[i] = MaterialCategory("未分类", ids, next[i].reason)
                merged = true
                break
            }
        }
        if (!merged && rest.isNotEmpty()) {
            next.add(MaterialCategory("未分类", rest.toMutableList(), "用户手动移出分类"))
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
            toast(t("请填写标题与内容"))
            return
        }
        adding = true
        AppState.scope.launch {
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
                    toast(t("资料保存失败，请重试"))
                    return@launch
                }
                ProfileSnapshotStore.refresh(AppState.sessions)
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
        // 每次请求使用独立取消键，避免旧请求在取消后因 resetCancel 被“复活”
        val runKey = "$ORGANIZE_CANCEL_KEY-$seq"
        organizeKey = runKey
        libBusy = true
        toast(t("正在一键分类资料…"))
        AppState.scope.launch {
            try {
                val config: LLMConfig = LLMConfigService.load()
                if (seq != libRunSeq[0]) return@launch
                val result: OrganizeResult = MaterialOrganizeService.organize(libItems, AppState.sessions, config, runKey)
                if (seq != libRunSeq[0]) return@launch
                libResult = result
            } catch (e: Exception) {
                if (seq != libRunSeq[0]) return@launch
                val failed = emptyOrganizeResult()
                failed.error = t("整理失败，请重试")
                libResult = failed
            } finally {
                if (seq == libRunSeq[0]) libBusy = false
            }
        }
    }

    fun applyCategories() {
        if (libResult.categories.isEmpty()) {
            toast(t("暂无分类结果"))
            return
        }
        AppState.scope.launch {
            val saved = MaterialStore.applyCategories(libResult.categories)
            if (!saved) {
                toast(t("资料保存失败，请重试"))
                return@launch
            }
            ProfileSnapshotStore.refresh(AppState.sessions)
            loadItems()
        }
    }

    fun saveItemCategory() {
        AppState.scope.launch {
            var updatedOk = false
            for (m in libItems) {
                if (m.id == libEditId) {
                    updatedOk = MaterialStore.update(m.copy(category = libEditCategory.trim()))
                    break
                }
            }
            if (!updatedOk) {
                toast(t("资料保存失败，请重试"))
                return@launch
            }
            libEditId = ""
            libEditCategory = ""
            ProfileSnapshotStore.refresh(AppState.sessions)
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
            toast(t("标题与内容不能为空"))
            return
        }
        val targetId = editMatId
        val course = editMatCourse.trim()
        AppState.scope.launch {
            val prevItem = libItems.firstOrNull { it.id == targetId }
                ?: MaterialStore.all().firstOrNull { it.id == targetId }
            if (prevItem == null) {
                toast(t("资料保存失败，请重试"))
                return@launch
            }
            val updatedItem = prevItem.copy(title = title, content = content, course = course)
            val updatedOk = MaterialStore.update(updatedItem)
            if (!updatedOk) {
                toast(t("资料保存失败，请重试"))
                return@launch
            }
            // 已入库笔记镜像在资料库中编辑正文时，同步回写笔记正文与确认库（保留修正历史）。
            val linked = findNoteById(targetId)
            if (linked != null) {
                val (session, note) = linked
                val prevText = note.text
                val prevOriginal = note.originalText
                val prevVerify = note.verify
                val prevHistory = note.editHistory
                val prevConfidence = note.confidence
                val prevConfirmed = ConfirmedNoteStore.get(note.id)
                var confirmedChanged = false
                try {
                    if (note.text != content) {
                        note.applyCorrection(content)
                        val putOk = ConfirmedNoteStore.put(
                            note, session.id, session.course, session.scene, session.createdAt
                        )
                        if (!putOk) throw IllegalStateException("confirmed store put failed")
                        confirmedChanged = true
                        val saved = StorageService.saveSessionsChecked(AppState.sessions)
                        if (!saved) throw IllegalStateException("save sessions failed")
                    }
                } catch (e: Exception) {
                    note.text = prevText
                    note.originalText = prevOriginal
                    note.verify = prevVerify
                    note.editHistory = prevHistory
                    note.confidence = prevConfidence
                    try {
                        if (confirmedChanged) {
                            if (prevConfirmed != null) ConfirmedNoteStore.restore(prevConfirmed)
                            else ConfirmedNoteStore.remove(note.id)
                        }
                    } catch (ignored: Exception) {
                    }
                    MaterialStore.update(prevItem)
                    AppState.touchSessions()
                    toast(t("资料保存失败，请重试"))
                    loadItems()
                    return@launch
                }
                if (confirmedChanged) {
                    AppState.touchSessions()
                    AppState.refreshReviewWidget()
                }
            }
            showMatEdit = false
            ProfileSnapshotStore.refresh(AppState.sessions)
            loadItems()
        }
    }

    fun removeMaterial(item: MaterialItem) {
        AppState.scope.launch {
            val linked = findNoteById(item.id)
            if (linked != null) {
                // 笔记镜像：资料库里的「删除」等价于在笔记页撤销入库，不删除笔记本身
                val (_, note) = linked
                val prevVerify = note.verify
                val prevConfirmed = ConfirmedNoteStore.get(note.id)
                val prevMaterial = MaterialStore.snapshot(note.id)
                val removedConfirmed = ConfirmedNoteStore.remove(note.id)
                val removedMat = removedConfirmed && MaterialStore.remove(note.id)
                if (!removedConfirmed || !removedMat) {
                    if (prevConfirmed != null) ConfirmedNoteStore.restore(prevConfirmed) else ConfirmedNoteStore.remove(note.id)
                    MaterialStore.restoreSnapshot(note.id, prevMaterial)
                    toast(t("操作失败，请重试"))
                    return@launch
                }
                note.verify = VerifyState.UNCHECKED
                AppState.touchSessions()
                val saved = StorageService.saveSessionsChecked(AppState.sessions)
                if (!saved) {
                    note.verify = prevVerify
                    AppState.touchSessions()
                    if (prevConfirmed != null) ConfirmedNoteStore.restore(prevConfirmed) else ConfirmedNoteStore.remove(note.id)
                    MaterialStore.restoreSnapshot(note.id, prevMaterial)
                    toast(t("操作失败，请重试"))
                    return@launch
                }
                if (libResult.source.isNotEmpty()) dropIdFromResult(item.id)
                ReviewScheduler.purgeNoteStates(listOf(note.id))
                ProfileSnapshotStore.refresh(AppState.sessions)
                AppState.refreshReviewWidget()
                loadItems()
                toast(t("已删除资料，可在「笔记」页重新入库"))
                return@launch
            }
            val removed = MaterialStore.remove(item.id)
            if (!removed) {
                toast(t("资料删除失败，请重试"))
                return@launch
            }
            if (libResult.source.isNotEmpty()) dropIdFromResult(item.id)
            if (item.mediaUri.isNotEmpty()) {
                var stillUsed = false
                for (s in AppState.sessions) for (n in s.notes) if (n.mediaUri == item.mediaUri) stillUsed = true
                if (!stillUsed) {
                    for (m in MaterialStore.all()) if (m.mediaUri == item.mediaUri) stillUsed = true
                }
                if (!stillUsed) DeviceService.removeSandboxMedia(item.mediaUri, context.filesDir.absolutePath)
            }
            if (item.fileUri.isNotEmpty()) {
                var stillUsed = false
                for (m in MaterialStore.all()) if (m.fileUri == item.fileUri) stillUsed = true
                if (!stillUsed) DeviceService.removeSandboxMedia(item.fileUri, context.filesDir.absolutePath)
            }
            ProfileSnapshotStore.refresh(AppState.sessions)
            loadItems()
            toast(t("资料已删除"))
        }
    }

    fun openMaterialFile(item: MaterialItem) {
        val uriStr = item.fileUri
        if (uriStr.isEmpty()) return
        val file = File(uriStr.removePrefix("file://"))
        if (!file.exists()) {
            toast(t("原始文件缺失或已失效"))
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
            toast(t("未找到可打开该文件的应用"))
        }
    }

    fun handleImport(uri: android.net.Uri) {
        AppState.scope.launch {
            libImportBusy = true
            var sandboxPath = ""
            var fileSaved = false
            try {
                val fileName = DeviceService.fileNameFromUri(context, uri.toString())
                val suffix = DeviceService.fileSuffix(fileName)
                if (suffix != "pdf" && suffix != "docx" && suffix != "pptx" && suffix != "txt" && suffix != "md") {
                    toast(t("仅支持 PDF / Word / PPT / TXT / MD 文件"))
                    return@launch
                }
                sandboxPath = try {
                    val limit = if (suffix == "txt" || suffix == "md") 2L * 1024 * 1024 else 0L
                    withContext(Dispatchers.IO) {
                        DeviceService.copyUriToSandbox(context, uri.toString(), ".$suffix", limit, "imported")
                    }
                } catch (e: Exception) {
                    if (e.message == "file_too_large") {
                        toast(t("文本文件超过 2MB，暂不支持导入"))
                    } else {
                        toast(t("读取文件失败"))
                    }
                    return@launch
                }
                var text = ""
                var kindMsg = t("文本导入成功")
                try {
                    if (suffix == "txt" || suffix == "md") {
                        val f = File(sandboxPath)
                        if (f.length() > 2L * 1024 * 1024) {
                            DeviceService.removeSandboxFile(sandboxPath)
                            toast(t("文本文件超过 2MB，暂不支持导入"))
                            return@launch
                        }
                        text = withContext(Dispatchers.IO) { f.readText(Charsets.UTF_8) }
                        kindMsg = t("文本导入成功")
                    } else {
                        val parsed = withContext(Dispatchers.IO) { DocumentParseService.parse(sandboxPath, suffix) }
                        if (!parsed.success || parsed.text.trim().isEmpty()) {
                            DeviceService.removeSandboxFile(sandboxPath)
                            if (suffix == "pdf") {
                                toast(t("PDF 识别失败") + "：" + parsed.message)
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
                    toast(t("解析文件失败"))
                    return@launch
                }
                if (text.trim().isEmpty()) {
                    DeviceService.removeSandboxFile(sandboxPath)
                    toast(t("未从文件中解析到文字内容"))
                    return@launch
                }
                if (text.length > 6000) text = text.take(6000) + t("\n…（内容过长已截断，完整内容见原始文件）")
                val dot = fileName.lastIndexOf('.')
                val title = if (dot > 0) fileName.substring(0, dot) else fileName
                val item = MaterialItem(
                    id = nextMaterialId(),
                    title = title.ifEmpty { t("导入资料") },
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
                    toast(t("资料保存失败，请重试"))
                    return@launch
                }
                fileSaved = true
                ProfileSnapshotStore.refresh(AppState.sessions)
                loadItems()
                libCourse = ""
                libShowAdd = false
                toast(kindMsg + t("，已解析并保存到资料库"))
            } finally {
                if (sandboxPath.isNotEmpty() && !fileSaved) DeviceService.removeSandboxFile(sandboxPath)
                libImportBusy = false
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleImport(uri)
    }

    LaunchedEffect(rev, AppState.dataRev, AppState.libraryEnterRev) {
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
            Text(t("资料库（") + libItems.size + t(" 份）"), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
            FlowButton(
                if (libShowAdd) t("收起") else t("+ 添加资料"), { libShowAdd = !libShowAdd },
                height = 32.dp, bg = c.primaryLight, fg = c.onPrimaryLight, horizontalPadding = 12.dp
            )
        }

        // 本地资料搜索（只搜索本机资料库内容，不联网）
        StateScoped({ libQuery }) { queryValue ->
            FlowTextField(
                value = queryValue,
                onValueChange = { libQuery = it },
                placeholder = t("搜索本地资料"),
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
                FlowTextField(libTitle, { libTitle = it }, placeholder = t("资料标题"), minHeight = 40.dp, fontSize = 12)
                Spacer(Modifier.height(6.dp))
                FlowTextField(libCourse, { libCourse = it }, placeholder = t("课程（留空则用当前会话课程）"), minHeight = 40.dp, fontSize = 12)
                Spacer(Modifier.height(6.dp))
                FlowTextField(libContent, { libContent = it }, placeholder = t("粘贴资料正文"), singleLine = false, minHeight = 90.dp, fontSize = 12)
                Spacer(Modifier.height(6.dp))
                Text(t("语言"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowSegmented(
                    options = listOf(t("中文") to MaterialLang.ZH, t("英文") to MaterialLang.EN, t("其他") to MaterialLang.OTHER),
                    selected = libLang,
                    onSelect = { libLang = it }
                )
                Text(t("场景"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowSegmented(
                    options = listOf(t("课堂") to StudyScene.IN_CLASS, t("课下") to StudyScene.AFTER_CLASS),
                    selected = libScene,
                    onSelect = { libScene = it }
                )
                Spacer(Modifier.height(8.dp))
                FlowButton(
                    if (libImportBusy) t("正在解析文件…") else t("从文件导入（PDF / Word / PPT / TXT）"),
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
                    t("保存到资料库"), { addItem() }, modifier = Modifier.fillMaxWidth(), height = 40.dp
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
                t("资料库为空，添加或导入资料后即可整理"), style = MaterialTheme.typography.bodySmall, color = c.textHint,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
            )
        } else {
            StateScoped({ shownItemsState.value }) { shownItems ->
                if (shownItems.isEmpty()) {
                    Text(
                        t("没有找到匹配的资料"), style = MaterialTheme.typography.bodySmall, color = c.textHint,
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
                            .clickable(onClickLabel = t("点击查看")) {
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
                        Text(t("点击查看"), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                    }
                }
                if (m.mediaUri.isNotEmpty() && !failedImageIds.contains(m.id)) {
                    val (bmp, failed) = rememberLocalBitmap(m.mediaUri, maxSide = 720)
                    val imageBitmap = remember(bmp) { bmp?.asImageBitmap() }
                    if (imageBitmap != null) {
                        Box(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            androidx.compose.foundation.Image(
                                bitmap = imageBitmap, contentDescription = t("点击查看"),
                                modifier = Modifier.fillMaxWidth().height(110.dp)
                                    .clip(MaterialTheme.shapes.small).background(c.bg)
                                    .clickable(onClickLabel = t("点击查看")) {
                                        haptics.tick()
                                        AppState.previewImageUri = m.mediaUri
                                    },
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit
                            )
                            TagChip(
                                t("点击查看"), Color.White, c.mask,
                                Modifier.align(Alignment.BottomEnd).padding(8.dp)
                            )
                        }
                    } else if (failed) {
                        failedImageIds = failedImageIds + m.id
                    }
                } else if (m.mediaUri.isNotEmpty()) {
                    Text(
                        t("图片文件缺失或已失效，无法预览"), style = MaterialTheme.typography.labelSmall, color = c.textHint,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(MaterialTheme.shapes.small).background(c.bg).padding(8.dp)
                    )
                }
                Text(
                    SceneUtil.label(m.scene) + " · " +
                        (if (m.category.isNotEmpty()) t("分类：") + categoryDisplay(m.category) else t("未分类")) +
                        " · " + MaterialOrigin.label(m.origin),
                    style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp)
                )
                if (m.createdAt > 0) {
                    Text(
                        t("创建时间：") + formatDateTime(m.createdAt),
                        style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    FlowButton(
                        t("改分类"), { libEditId = m.id; libEditCategory = m.category }, height = 28.dp, radius = 8.dp,
                        bg = c.primaryLight, fg = c.onPrimaryLight, fontSize = 11, horizontalPadding = 10.dp
                    )
                    Spacer(Modifier.width(6.dp))
                    FlowButton(
                        t("编辑"), { openEditMaterial(m) }, height = 28.dp, radius = 8.dp,
                        bg = c.accentLight, fg = c.onAccentLight, fontSize = 11, horizontalPadding = 10.dp
                    )
                    Spacer(Modifier.width(6.dp))
                    FlowButton(
                        t("删除"),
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
                            libEditCategory, { libEditCategory = it }, placeholder = t("输入新分类名"),
                            modifier = Modifier.weight(1f), minHeight = 32.dp, fontSize = 11, bg = c.bg, radius = 8.dp
                        )
                        Spacer(Modifier.width(6.dp))
                        FlowButton(t("保存"), { saveItemCategory() }, height = 32.dp, radius = 8.dp, fontSize = 11, horizontalPadding = 10.dp)
                    }
                }
            }
                }
            }
        }

        // 一键分类资料
        FlowButton(
            if (libBusy) t("取消分类") else t("一键分类资料"), { haptics.tick(); organize() },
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
                        libResult.source.ifEmpty { if (libResult.degraded) t("端侧关键词聚簇/抽取式摘要") else t("云端生成 · 按画像整理") },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (libResult.degraded) c.warning else c.primary, modifier = Modifier.weight(1f)
                    )
                    if (libResult.webUsed) {
                        Text(
                            t("已联网检索"),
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
                        t("检索：") + libResult.webSources.joinToString(" / "),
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
                        categoryDisplay(cat.name), { renameCategory(idx, it) }, placeholder = t("分类名"),
                        minHeight = 34.dp, fontSize = 12
                    )
                    Text(t("依据：") + t(cat.reason), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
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
                                        contentDescription = t("移出分类"),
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
                    title = if (libResult.degraded) t("长文本摘要 · 端侧抽取式") else t("长文本摘要"),
                    lines = libResult.summaries, bg = c.accentLight, titleColor = c.accent
                )
            }
            if (libResult.duplicateHints.isNotEmpty()) {
                ResultNoteBox(
                    title = t("疑似重复资料"), lines = libResult.duplicateHints,
                    bg = c.warningLight, titleColor = c.warning
                )
            }
            if (libResult.foreignNotes.isNotEmpty()) {
                ResultNoteBox(
                    title = if (libResult.degraded) t("外文资料提示（端侧未翻译）") else t("外文资料 · 中文摘要与术语对照（云端生成）"),
                    lines = libResult.foreignNotes, bg = c.accentLight, titleColor = c.accent
                )
            }

            FlowButton(
                t("保存分类结果"), { applyCategories() }, modifier = Modifier.fillMaxWidth(), height = 42.dp,
                bg = c.success, fg = c.onSuccess, bold = true
            )
        }
    }

    if (showMatEdit) {
        BottomSheetBox(onDismiss = { showMatEdit = false }) {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(t("编辑资料"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))
                Text(t("标题"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
                FlowTextField(editMatTitle, { editMatTitle = it }, placeholder = t("资料标题"), minHeight = 40.dp, fontSize = 12)
                Text(t("课程"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowTextField(editMatCourse, { editMatCourse = it }, placeholder = t("课程（可选）"), minHeight = 40.dp, fontSize = 12)
                Text(t("正文"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                FlowTextField(editMatContent, { editMatContent = it }, placeholder = t("资料正文"), singleLine = false, minHeight = 180.dp, fontSize = 12)
                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    FlowButton(
                        t("取消"), { showMatEdit = false }, modifier = Modifier.weight(1f), height = 40.dp,
                        bg = c.bg, fg = c.textSecondary
                    )
                    Spacer(Modifier.width(10.dp))
                    FlowButton(
                        t("保存修改"), { saveMaterialEdit() }, modifier = Modifier.weight(1f), height = 40.dp, bold = true
                    )
                }
            }
        }
    }

    removeTarget?.let { item ->
        val linkedNote = findNoteById(item.id)
        if (linkedNote != null) {
            FlowDialog(
                title = t("删除资料"),
                message = t("将删除资料「") + item.title + t("」，删除后你可以重新从“笔记”中入库"),
                confirmText = t("删除"),
                onConfirm = {
                    removeTarget = null
                    removeMaterial(item)
                },
                onDismiss = { removeTarget = null },
                dismissText = t("取消"),
                danger = true
            )
        } else {
            FlowDialog(
                title = t("删除资料"),
                message = t("将删除资料「") + item.title + t("」，删除后不可恢复。确定删除吗？"),
                confirmText = t("删除"),
                onConfirm = {
                    removeTarget = null
                    removeMaterial(item)
                },
                onDismiss = { removeTarget = null },
                dismissText = t("取消"),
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
