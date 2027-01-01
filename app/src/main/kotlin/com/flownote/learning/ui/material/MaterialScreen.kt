package com.flownote.learning.ui.material

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.MaterialItem
import com.flownote.learning.model.MaterialLang
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.t
import com.flownote.learning.ui.rememberFlowHaptics
import com.flownote.learning.ui.rememberToast
import com.flownote.learning.vm.MaterialViewModel
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * 资料库屏草稿态：新增表单输入与开关、分类编辑目标、搜索词、编辑弹窗及其输入、删除确认目标。
 *
 * 留在 Composable 层（不进 [MaterialUiState]），由 [rememberMaterialDraftState] 用 rememberSaveable 持有，
 * 旋转 / 配置变化后仍保留——这是相对原实现（remember）的有意行为改善。
 *
 * [removeTarget] 与 [failedImageIds] 不进 Saver：前者是 [MaterialItem]（不可写入 Bundle），
 * 后者是图片解码失败缓存；两者都保持原实现的 remember 语义，旋转后回到初始值。
 */
@Stable
class MaterialDraftState(
    showAdd: Boolean = false,
    title: String = "",
    content: String = "",
    course: String = "",
    lang: String = MaterialLang.defaultTag(),
    scene: String = StudyScene.IN_CLASS,
    editId: String = "",
    editCategory: String = "",
    showEdit: Boolean = false,
    editMatId: String = "",
    editMatTitle: String = "",
    editMatContent: String = "",
    editMatCourse: String = "",
    editMatLang: String = MaterialLang.ZH,
    query: String = ""
) {
    var showAdd by mutableStateOf(showAdd)
    var title by mutableStateOf(title)
    var content by mutableStateOf(content)
    var course by mutableStateOf(course)
    var lang by mutableStateOf(lang)
    var scene by mutableStateOf(scene)
    var editId by mutableStateOf(editId)
    var editCategory by mutableStateOf(editCategory)
    var showEdit by mutableStateOf(showEdit)
    var editMatId by mutableStateOf(editMatId)
    var editMatTitle by mutableStateOf(editMatTitle)
    var editMatContent by mutableStateOf(editMatContent)
    var editMatCourse by mutableStateOf(editMatCourse)
    var editMatLang by mutableStateOf(editMatLang)
    var query by mutableStateOf(query)

    /** 删除确认弹窗的目标资料（保持 remember 语义，不进 Saver）。 */
    var removeTarget by mutableStateOf<MaterialItem?>(null)

    /** 图片解码失败的资料 id 集合（保持 remember 语义，不进 Saver）。 */
    var failedImageIds by mutableStateOf<Set<String>>(emptySet())
}

private val MaterialDraftSaver: Saver<MaterialDraftState, Any> = listSaver<MaterialDraftState, Any>(
    save = {
        listOf(
            it.showAdd, it.title, it.content, it.course, it.lang, it.scene,
            it.editId, it.editCategory, it.showEdit,
            it.editMatId, it.editMatTitle, it.editMatContent, it.editMatCourse,
            it.query, it.editMatLang
        )
    },
    restore = {
        MaterialDraftState(
            showAdd = it[0] as Boolean,
            title = it[1] as String,
            content = it[2] as String,
            course = it[3] as String,
            lang = it[4] as String,
            scene = it[5] as String,
            editId = it[6] as String,
            editCategory = it[7] as String,
            showEdit = it[8] as Boolean,
            editMatId = it[9] as String,
            editMatTitle = it[10] as String,
            editMatContent = it[11] as String,
            editMatCourse = it[12] as String,
            query = it[13] as String,
            editMatLang = it.getOrNull(14) as? String ?: MaterialLang.ZH
        )
    }
)

@Composable
fun rememberMaterialDraftState(): MaterialDraftState =
    rememberSaveable(saver = MaterialDraftSaver) { MaterialDraftState() }

/** 界面实例编号：宿主面板 AnimatedContent 动画窗口内新旧实例并存时，用它区分「谁才是当前实例」。 */
private val materialInstanceIds = AtomicLong(0L)

/**
 * 资料库屏有状态入口：只做状态订阅、把用户操作转成 [MaterialAction] 交给 ViewModel。
 *
 * 业务判断与业务协程都在 ViewModel 里；这里保留的只有界面层职责：
 * 触感反馈、草稿态回写、文件选择器与一次性事件落地。
 */
@Composable
fun MaterialScreen() {
    val vm: MaterialViewModel = viewModel(factory = AppContainer.viewModelFactory)
    val state by vm.materialUiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val draft = rememberMaterialDraftState()
    val instanceId = remember { materialInstanceIds.incrementAndGet() }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.onAction(
                MaterialAction.ImportFile(
                    context = context,
                    uri = uri.toString(),
                    course = draft.course,
                    scene = draft.scene
                )
            )
        }
    }

    // 触感反馈与原实现逐个按钮一一对应：先反馈，再把意图交给 ViewModel。
    val onAction: (MaterialAction) -> Unit = { action ->
        when (action) {
            MaterialAction.ToggleOrganize -> haptics.tick()
            is MaterialAction.RemoveFromCategory -> haptics.tick()
            is MaterialAction.PreviewImage -> haptics.tick()
            else -> Unit
        }
        vm.onAction(action)
    }

    LaunchedEffect(Unit) { vm.onAction(MaterialAction.Enter(instanceId)) }

    DisposableEffect(Unit) {
        onDispose { vm.onAction(MaterialAction.Leave(instanceId)) }
    }

    LaunchedEffect(Unit) {
        vm.materialEvents.collect { event ->
            when (event) {
                is MaterialEvent.Toast -> toast(event.message)
                MaterialEvent.ResetCategoryEdit -> {
                    draft.editId = ""
                    draft.editCategory = ""
                }
                MaterialEvent.MaterialAdded -> {
                    draft.title = ""
                    draft.content = ""
                    draft.course = ""
                    draft.lang = MaterialLang.defaultTag()
                    draft.showAdd = false
                }
                MaterialEvent.CategorySaved -> {
                    draft.editId = ""
                    draft.editCategory = ""
                }
                MaterialEvent.EditSaved -> draft.showEdit = false
                MaterialEvent.ImportSaved -> {
                    draft.course = ""
                    draft.showAdd = false
                }
            }
        }
    }

    MaterialContent(
        state = state,
        draft = draft,
        onAction = onAction,
        onPickImportFile = {
            importLauncher.launch(
                arrayOf(
                    "application/pdf",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    "text/*"
                )
            )
        },
        onOpenFile = { item ->
            haptics.tick()
            openMaterialFile(context, item, toast)
        }
    )
}

/**
 * 用系统方式打开资料附带的原始文件（纯界面动作：FileProvider + ACTION_VIEW，不涉及业务存储）。
 *
 * 失败分支与原实现一致：文件不存在提示「原始文件缺失」，没有可用应用提示「找不到打开方式」。
 */
private fun openMaterialFile(context: Context, item: MaterialItem, toast: (String) -> Unit) {
    val uriStr = item.fileUri
    if (uriStr.isEmpty()) return
    val file = File(uriStr.removePrefix("file://"))
    if (!file.exists()) {
        toast(t(R.string.material_the_original_file_is_missing_or_invalid))
        return
    }
    try {
        val contentUri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val mime = when (AppContainer.mediaUseCases.fileSuffix(file.name)) {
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
