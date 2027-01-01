package com.flownote.learning.ui.material

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.LanguageOption
import com.flownote.learning.model.MaterialBuiltinCategory
import com.flownote.learning.model.MaterialCategory
import com.flownote.learning.model.MaterialItem
import com.flownote.learning.model.MaterialLang
import com.flownote.learning.model.MaterialOrigin
import com.flownote.learning.model.OrganizeResult
import com.flownote.learning.model.SceneUtil
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.formatDateTime
import com.flownote.learning.model.t
import com.flownote.learning.model.tp
import com.flownote.learning.ui.AnimatedPlacementColumn
import com.flownote.learning.ui.BottomSheetBox
import com.flownote.learning.ui.CardBox
import com.flownote.learning.ui.FlowButton
import com.flownote.learning.ui.FlowDialog
import com.flownote.learning.ui.FlowIconButton
import com.flownote.learning.ui.FlowLanguageDropdown
import com.flownote.learning.ui.FlowSegmented
import com.flownote.learning.ui.FlowTextField
import com.flownote.learning.ui.FlowWavyProgress
import com.flownote.learning.ui.StateScoped
import com.flownote.learning.ui.TagChip
import com.flownote.learning.ui.flowColors
import com.flownote.learning.ui.rememberLocalBitmap
import java.io.File

/** 内置分类名的本地化展示（存储层用规范名，界面展示文案）。 */
private fun categoryDisplay(name: String): String = when {
    // 兼容历史库里的中文旧名与新的稳定 key，展示时统一按当前语言翻译。
    MaterialBuiltinCategory.isUncategorized(name) -> t(R.string.material_uncategorized)
    MaterialBuiltinCategory.isOther(name) -> t(R.string.materialorganize_other_materials)
    else -> name
}

/** 整理结果里的资料标题（超长截断）。 */
private fun titleOf(items: List<MaterialItem>, id: String): String {
    val m = items.firstOrNull { it.id == id } ?: return id
    return if (m.title.length > 12) m.title.take(12) + "…" else m.title
}

/**
 * 资料库屏无状态内容：只接收 [MaterialUiState]、草稿态容器与回调。
 *
 * 不持有视图模型引用、不调存储 / 服务、不起业务协程；所有可变输入都来自参数。
 * 草稿态（新增 / 编辑表单、分类编辑目标、搜索词、弹窗开关）由 [MaterialDraftState] 传入，这里只读值并回写。
 * 触感反馈与一次性事件落地在 [MaterialScreen] 里完成。
 */
@Composable
fun MaterialContent(
    state: MaterialUiState,
    draft: MaterialDraftState,
    onAction: (MaterialAction) -> Unit,
    onPickImportFile: () -> Unit,
    onOpenFile: (MaterialItem) -> Unit
) {
    val context = LocalContext.current
    val motion = MaterialTheme.motionScheme

    Column(modifier = Modifier.fillMaxWidth()) {
        // 资料库标题
        MaterialHeaderRow(
            itemCount = state.items.size,
            showAdd = draft.showAdd,
            onToggleAdd = { draft.showAdd = !draft.showAdd }
        )

        // 本地资料搜索（只搜索本机资料库内容，不联网）
        StateScoped({ draft.query }) { queryValue ->
            FlowTextField(
                value = queryValue,
                onValueChange = { draft.query = it },
                placeholder = t(R.string.material_search_local_materials),
                modifier = Modifier.padding(bottom = 12.dp),
                minHeight = 44.dp, fontSize = 13, leadingIcon = Icons.Rounded.Search
            )
        }

        AnimatedVisibility(
            visible = draft.showAdd,
            enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                fadeIn(animationSpec = motion.fastEffectsSpec()),
            exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                fadeOut(animationSpec = motion.fastEffectsSpec())
        ) {
            MaterialAddForm(
                draft = draft,
                importing = state.importing,
                languageOptions = state.languageOptions,
                onPickImportFile = onPickImportFile,
                onSave = {
                    onAction(
                        MaterialAction.AddMaterial(
                            title = draft.title,
                            content = draft.content,
                            course = draft.course,
                            lang = draft.lang,
                            scene = draft.scene
                        )
                    )
                }
            )
        }

        MaterialListSection(
            state = state,
            draft = draft,
            onAction = onAction,
            onOpenFile = onOpenFile,
            onOpenEdit = { item ->
                draft.editMatId = item.id
                draft.editMatTitle = item.title
                draft.editMatContent = item.content
                draft.editMatCourse = item.course
                draft.editMatLang = MaterialLang.normalize(item.lang)
                draft.showEdit = true
            }
        )

        // 一键分类资料
        MaterialOrganizeBar(
            organizing = state.organizing,
            canOrganize = state.items.isNotEmpty(),
            onToggle = { onAction(MaterialAction.ToggleOrganize) }
        )

        // 整理结果
        if (state.result.source.isNotEmpty()) {
            MaterialResultSection(
                result = state.result,
                items = state.items,
                onAction = onAction
            )
        }
    }

    if (draft.showEdit) {
        MaterialEditSheet(
            draft = draft,
            languageOptions = state.languageOptions,
            onCancel = { draft.showEdit = false },
            onSave = {
                onAction(
                    MaterialAction.SaveMaterialEdit(
                        id = draft.editMatId,
                        title = draft.editMatTitle,
                        content = draft.editMatContent,
                        course = draft.editMatCourse,
                        lang = draft.editMatLang
                    )
                )
            }
        )
    }

    val removeTarget = draft.removeTarget
    if (removeTarget != null) {
        MaterialRemoveDialog(
            item = removeTarget,
            linked = state.noteIds.contains(removeTarget.id),
            onConfirm = {
                draft.removeTarget = null
                onAction(MaterialAction.RemoveMaterial(removeTarget, context))
            },
            onDismiss = { draft.removeTarget = null }
        )
    }
}

/** 资料库标题行：条数 + 新增 / 收起按钮。 */
@Composable
private fun MaterialHeaderRow(itemCount: Int, showAdd: Boolean, onToggleAdd: () -> Unit) {
    val c = flowColors()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(
            tp(R.plurals.plural_material_sets, itemCount, itemCount.toString()),
            style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f)
        )
        FlowButton(
            if (showAdd) t(R.string.apppanels_collapse) else t(R.string.material_add_material), onToggleAdd,
            height = 32.dp, bg = c.primaryLight, fg = c.onPrimaryLight, horizontalPadding = 12.dp
        )
    }
}

/** 新增资料表单：标题 / 课程 / 正文 + 语言、场景分段 + 文件导入与保存。 */
@Composable
private fun MaterialAddForm(
    draft: MaterialDraftState,
    importing: Boolean,
    languageOptions: List<LanguageOption>,
    onPickImportFile: () -> Unit,
    onSave: () -> Unit
) {
    val c = flowColors()
    CardBox(modifier = Modifier.padding(bottom = 12.dp)) {
        FlowTextField(draft.title, { draft.title = it }, placeholder = t(R.string.material_material_title), minHeight = 40.dp, fontSize = 12)
        Spacer(Modifier.height(6.dp))
        FlowTextField(draft.course, { draft.course = it }, placeholder = t(R.string.material_course_leave_blank_to_use_current), minHeight = 40.dp, fontSize = 12)
        Spacer(Modifier.height(6.dp))
        FlowTextField(draft.content, { draft.content = it }, placeholder = t(R.string.material_paste_material_content), singleLine = false, minHeight = 90.dp, fontSize = 12)
        Spacer(Modifier.height(6.dp))
        Text(t(R.string.apppanels_language), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
        MaterialLanguageDropdown(
            selectedTag = draft.lang,
            options = languageOptions,
            onSelect = { draft.lang = it }
        )
        Text(t(R.string.capture_scene), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
        FlowSegmented(
            options = listOf(t(R.string.data_in_class) to StudyScene.IN_CLASS, t(R.string.data_after_class) to StudyScene.AFTER_CLASS),
            selected = draft.scene,
            onSelect = { draft.scene = it }
        )
        Spacer(Modifier.height(8.dp))
        FlowButton(
            if (importing) t(R.string.material_parsing_file) else t(R.string.material_import_from_file_pdf_word_ppt_txt),
            onPickImportFile,
            modifier = Modifier.fillMaxWidth(), height = 40.dp, bg = c.primaryLight, fg = c.onPrimaryLight, enabled = !importing
        )
        if (importing) {
            FlowWavyProgress(
                progress = null,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                color = c.primary,
                trackColor = c.card
            )
        }
        Spacer(Modifier.height(8.dp))
        FlowButton(
            t(R.string.material_save_to_library), onSave, modifier = Modifier.fillMaxWidth(), height = 40.dp
        )
    }
}

/** 资料列表：空库提示 / 搜索无结果提示 + 带布局动画的资料卡片。 */
@Composable
private fun MaterialListSection(
    state: MaterialUiState,
    draft: MaterialDraftState,
    onAction: (MaterialAction) -> Unit,
    onOpenFile: (MaterialItem) -> Unit,
    onOpenEdit: (MaterialItem) -> Unit
) {
    val c = flowColors()
    val items = state.items

    val shownItemsState = remember(items) {
        derivedStateOf {
            val ordered = items.reversed()
            val query = draft.query.trim()
            if (query.isEmpty()) ordered else ordered.filter { m ->
                m.title.contains(query, ignoreCase = true) ||
                    m.content.contains(query, ignoreCase = true) ||
                    m.course.contains(query, ignoreCase = true) ||
                    m.category.contains(query, ignoreCase = true)
            }
        }
    }

    if (items.isEmpty()) {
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
                MaterialItemCard(
                    item = m,
                    draft = draft,
                    onOpenFile = onOpenFile,
                    onOpenEdit = onOpenEdit,
                    onRequestRemove = { draft.removeTarget = m },
                    onSaveCategory = { onAction(MaterialAction.SaveItemCategory(draft.editId, draft.editCategory)) },
                    onPreview = { onAction(MaterialAction.PreviewImage(it)) }
                )
            }
        }
    }
}

/** 单条资料卡片：标题 / 正文 / 附件 / 图片 / 元信息 + 改分类、编辑、删除与分类编辑行。 */
@Composable
private fun MaterialItemCard(
    item: MaterialItem,
    draft: MaterialDraftState,
    onOpenFile: (MaterialItem) -> Unit,
    onOpenEdit: (MaterialItem) -> Unit,
    onRequestRemove: (MaterialItem) -> Unit,
    onSaveCategory: () -> Unit,
    onPreview: (String) -> Unit
) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme

    CardBox(animateSize = true, modifier = Modifier.padding(bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                item.title, style = MaterialTheme.typography.bodySmall, color = c.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            TagChip(MaterialLang.label(item.lang), c.onAccentLight, c.accentLight)
        }
        if (item.content.trim().isNotEmpty()) {
            Text(
                item.content.trim(), style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            )
        }
        if (item.fileUri.isNotEmpty()) {
            MaterialItemFileRow(item = item, onOpenFile = onOpenFile)
        }
        MaterialItemMedia(item = item, draft = draft, onPreview = onPreview)
        Text(
            SceneUtil.label(item.scene) + " · " +
                (if (item.category.isNotEmpty()) t(R.string.material_category) + categoryDisplay(item.category) else t(R.string.material_uncategorized)) +
                " · " + MaterialOrigin.label(item.origin),
            style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp)
        )
        if (item.createdAt > 0) {
            Text(
                t(R.string.components_created) + formatDateTime(item.createdAt),
                style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
            )
        }
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            FlowButton(
                t(R.string.material_change_category), { draft.editId = item.id; draft.editCategory = item.category }, height = 28.dp, radius = 8.dp,
                bg = c.primaryLight, fg = c.onPrimaryLight, fontSize = 11, horizontalPadding = 10.dp
            )
            Spacer(Modifier.width(6.dp))
            FlowButton(
                t(R.string.material_edit), { onOpenEdit(item) }, height = 28.dp, radius = 8.dp,
                bg = c.accentLight, fg = c.onAccentLight, fontSize = 11, horizontalPadding = 10.dp
            )
            Spacer(Modifier.width(6.dp))
            FlowButton(
                t(R.string.capture_delete),
                { onRequestRemove(item) }, height = 28.dp,
                bg = c.dangerLight, fg = c.onDangerLight, fontSize = 11, horizontalPadding = 10.dp
            )
        }
        AnimatedVisibility(
            visible = draft.editId == item.id,
            enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                fadeIn(animationSpec = motion.fastEffectsSpec()),
            exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                fadeOut(animationSpec = motion.fastEffectsSpec())
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                FlowTextField(
                    draft.editCategory, { draft.editCategory = it }, placeholder = t(R.string.material_enter_new_category_name),
                    modifier = Modifier.weight(1f), minHeight = 32.dp, fontSize = 11, bg = c.bg, radius = 8.dp
                )
                Spacer(Modifier.width(6.dp))
                FlowButton(t(R.string.material_save), onSaveCategory, height = 32.dp, radius = 8.dp, fontSize = 11, horizontalPadding = 10.dp)
            }
        }
    }
}

/** 资料附带的原始文件行：点击用系统方式打开。 */
@Composable
private fun MaterialItemFileRow(item: MaterialItem, onOpenFile: (MaterialItem) -> Unit) {
    val c = flowColors()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(MaterialTheme.shapes.small)
            .background(c.subCard)
            .clickable(onClickLabel = t(R.string.components_tap_to_view)) { onOpenFile(item) }
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Description,
            contentDescription = null,
            tint = c.primary,
            modifier = Modifier.size(15.dp)
        )
        Text(
            item.fileName.ifEmpty { File(item.fileUri.removePrefix("file://")).name },
            style = MaterialTheme.typography.labelSmall, color = c.primary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp).weight(1f)
        )
        Text(t(R.string.components_tap_to_view), style = MaterialTheme.typography.labelSmall, color = c.textHint)
    }
}

/** 资料附带的图片：解码成功显示缩略图（点击进全屏预览），解码失败落到「图片缺失」提示。 */
@Composable
private fun MaterialItemMedia(item: MaterialItem, draft: MaterialDraftState, onPreview: (String) -> Unit) {
    val c = flowColors()
    if (item.mediaUri.isNotEmpty() && !draft.failedImageIds.contains(item.id)) {
        val (bmp, failed) = rememberLocalBitmap(item.mediaUri, maxSide = 720)
        val imageBitmap = remember(bmp) { bmp?.asImageBitmap() }
        if (imageBitmap != null) {
            Box(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Image(
                    bitmap = imageBitmap, contentDescription = t(R.string.components_tap_to_view),
                    modifier = Modifier.fillMaxWidth().height(110.dp)
                        .clip(MaterialTheme.shapes.small).background(c.subCard)
                        .clickable(onClickLabel = t(R.string.components_tap_to_view)) { onPreview(item.mediaUri) },
                    contentScale = ContentScale.Fit
                )
                TagChip(
                    t(R.string.components_tap_to_view), Color.White, c.mask,
                    Modifier.align(Alignment.BottomEnd).padding(8.dp)
                )
            }
        } else if (failed) {
            LaunchedEffect(item.id) { draft.failedImageIds = draft.failedImageIds + item.id }
        }
    } else if (item.mediaUri.isNotEmpty()) {
        Text(
            t(R.string.components_image_file_is_missing_or_invalid_and), style = MaterialTheme.typography.labelSmall, color = c.textHint,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(MaterialTheme.shapes.small).background(c.subCard).padding(8.dp)
        )
    }
}

/** 一键分类按钮与进行中进度条。 */
@Composable
private fun MaterialOrganizeBar(organizing: Boolean, canOrganize: Boolean, onToggle: () -> Unit) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme
    FlowButton(
        if (organizing) t(R.string.material_cancel_classification) else t(R.string.material_classify_materials), onToggle,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp), height = 46.dp, fontSize = 14, bold = true,
        bg = if (organizing) c.dangerLight else c.primary, fg = if (organizing) c.onDangerLight else c.onPrimary,
        enabled = organizing || canOrganize
    )
    AnimatedVisibility(
        visible = organizing,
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
}

/** 整理结果：来源与错误说明 + 分类卡片 + 摘要 / 重复 / 外语提示 + 保存分类结果。 */
@Composable
private fun MaterialResultSection(
    result: OrganizeResult,
    items: List<MaterialItem>,
    onAction: (MaterialAction) -> Unit
) {
    val c = flowColors()
    MaterialResultSummary(result = result)
    for ((idx, cat) in result.categories.withIndex()) {
        MaterialCategoryCard(
            category = cat,
            items = items,
            onRename = { onAction(MaterialAction.RenameCategory(idx, it)) },
            onRemoveItem = { id -> onAction(MaterialAction.RemoveFromCategory(idx, id)) }
        )
    }
    MaterialResultNotes(result = result)
    FlowButton(
        t(R.string.material_save_category_results), { onAction(MaterialAction.ApplyCategories) },
        modifier = Modifier.fillMaxWidth(), height = 42.dp,
        bg = c.success, fg = c.onSuccess, bold = true
    )
}

/** 整理结果的来源、引用、错误与联网来源说明。 */
@Composable
private fun MaterialResultSummary(result: OrganizeResult) {
    val c = flowColors()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(MaterialTheme.shapes.small)
            .background(if (result.degraded) c.warningLight else c.primaryLight)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                result.source.ifEmpty { if (result.degraded) t(R.string.materialorganize_on_device_keyword_clustering_extractive) else t(R.string.material_cloud_generated_organized_by_profile) },
                style = MaterialTheme.typography.labelSmall,
                color = if (result.degraded) c.warning else c.primary, modifier = Modifier.weight(1f)
            )
            if (result.webUsed) {
                Text(
                    t(R.string.material_web_search_used),
                    style = MaterialTheme.typography.labelSmall, color = c.success
                )
            }
        }
        if (result.citation.isNotEmpty()) {
            Text(result.citation, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
        }
        if (result.error.isNotEmpty()) {
            Text(
                result.error, style = MaterialTheme.typography.labelSmall,
                color = if (result.degraded) c.warning else c.danger, modifier = Modifier.padding(top = 4.dp)
            )
        }
        if (result.webUsed && result.webSources.isNotEmpty()) {
            Text(
                t(R.string.material_search) + result.webSources.joinToString(" / "),
                style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

/** 整理结果里的单个分类：可改名、可把资料移出分类。 */
@Composable
private fun MaterialCategoryCard(
    category: MaterialCategory,
    items: List<MaterialItem>,
    onRename: (String) -> Unit,
    onRemoveItem: (String) -> Unit
) {
    val c = flowColors()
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
            categoryDisplay(category.name), onRename, placeholder = t(R.string.material_category_name),
            minHeight = 34.dp, fontSize = 12
        )
        Text(t(R.string.material_basis) + category.reason, style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
        FlowRow(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            for (id in category.itemIds) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(end = 6.dp, bottom = 6.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(c.accentLight)
                        .padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp)
                ) {
                    Text(titleOf(items, id), style = MaterialTheme.typography.labelSmall, color = c.text)
                    FlowIconButton(
                        onClick = { onRemoveItem(id) },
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

/** 整理结果里的摘要、疑似重复与外语资料提示。 */
@Composable
private fun MaterialResultNotes(result: OrganizeResult) {
    val c = flowColors()
    if (result.summaries.isNotEmpty()) {
        ResultNoteBox(
            title = if (result.degraded) t(R.string.material_long_text_summary_on_device_extractive) else t(R.string.material_long_text_summary),
            lines = result.summaries, bg = c.accentLight, titleColor = c.accent
        )
    }
    if (result.duplicateHints.isNotEmpty()) {
        ResultNoteBox(
            title = t(R.string.material_suspected_duplicate), lines = result.duplicateHints,
            bg = c.warningLight, titleColor = c.warning
        )
    }
    if (result.foreignNotes.isNotEmpty()) {
        ResultNoteBox(
            title = if (result.degraded) t(R.string.material_foreign_material_notice_not_translated) else t(R.string.material_foreign_material_summary_terminology),
            lines = result.foreignNotes, bg = c.accentLight, titleColor = c.accent
        )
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

/** 资料语言下拉：复用全局语言目录，当前语言不在目录中（如历史「其他语种」）时回退到本地化标签。 */
@Composable
private fun MaterialLanguageDropdown(
    selectedTag: String,
    options: List<LanguageOption>,
    onSelect: (String) -> Unit
) {
    val normalized = MaterialLang.normalize(selectedTag)
    val selectedLabel = options.firstOrNull { it.tag == normalized }?.label ?: MaterialLang.label(normalized)
    FlowLanguageDropdown(
        options = options,
        selectedTag = normalized,
        selectedLabel = selectedLabel,
        onSelect = onSelect,
        searchHint = t(R.string.language_search_hint),
        noResultText = t(R.string.language_no_results),
        incompleteBadge = t(R.string.language_incomplete_badge),
        modifier = Modifier.fillMaxWidth()
    )
}

/** 编辑资料底部弹窗：标题 / 课程 / 语言 / 正文 + 取消与保存。 */
@Composable
private fun MaterialEditSheet(
    draft: MaterialDraftState,
    languageOptions: List<LanguageOption>,
    onCancel: () -> Unit,
    onSave: () -> Unit
) {
    val c = flowColors()
    BottomSheetBox(onDismiss = onCancel) {
        Column(modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
            Text(t(R.string.material_edit_material), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))
            Text(t(R.string.material_title), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(bottom = 4.dp))
            FlowTextField(draft.editMatTitle, { draft.editMatTitle = it }, placeholder = t(R.string.material_material_title), minHeight = 40.dp, fontSize = 12)
            Text(t(R.string.material_course), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
            FlowTextField(draft.editMatCourse, { draft.editMatCourse = it }, placeholder = t(R.string.capture_course_optional), minHeight = 40.dp, fontSize = 12)
            Text(t(R.string.apppanels_language), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
            MaterialLanguageDropdown(
                selectedTag = draft.editMatLang,
                options = languageOptions,
                onSelect = { draft.editMatLang = it }
            )
            Text(t(R.string.material_content), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
            FlowTextField(draft.editMatContent, { draft.editMatContent = it }, placeholder = t(R.string.material_material_content), singleLine = false, minHeight = 180.dp, fontSize = 12)
            Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                FlowButton(
                    t(R.string.apppanels_cancel), onCancel, modifier = Modifier.weight(1f), height = 40.dp,
                    bg = c.bg, fg = c.textSecondary
                )
                Spacer(Modifier.width(10.dp))
                FlowButton(
                    t(R.string.capture_save_changes), onSave, modifier = Modifier.weight(1f), height = 40.dp, bold = true
                )
            }
        }
    }
}

/** 删除确认弹窗：笔记镜像与普通资料给出不同文案。 */
@Composable
private fun MaterialRemoveDialog(
    item: MaterialItem,
    linked: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    FlowDialog(
        title = t(R.string.material_delete_material),
        message = t(R.string.material_this_will_delete_material) + item.title +
            if (linked) t(R.string.material_from_the_library_you_can_re_ingest) else t(R.string.material_this_is_irreversible_delete),
        confirmText = t(R.string.capture_delete),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        dismissText = t(R.string.apppanels_cancel),
        danger = true
    )
}

/**
 * 资料库屏预览（假 UiState）。
 *
 * 风险提示：文案全部经 t() 取，Android Studio 的预览进程里 I18nService 可能抛 IllegalStateException——
 * 预览运行时会失败（编译不受影响）。按约定不为此改 model/、也不在 ui 里注入多语言测试后门。
 */
@Preview(showBackground = true, widthDp = 360)
@Composable
private fun MaterialContentPreview() {
    MaterialTheme {
        MaterialContent(
            state = MaterialUiState(
                items = listOf(
                    MaterialItem(
                        id = "mat-1",
                        title = "第 3 讲 · 约束与布局",
                        content = "父节点给出的约束决定子节点能取多大；Modifier 顺序不同等于包装顺序不同。",
                        course = "Android 开发",
                        scene = StudyScene.IN_CLASS,
                        lang = MaterialLang.ZH,
                        origin = MaterialOrigin.PASTE,
                        category = "课堂笔记",
                        createdAt = 1_767_000_000_000L
                    ),
                    MaterialItem(
                        id = "mat-2",
                        title = "Compose 性能排查清单",
                        content = "优先看重组次数与稳定性标记，再看是否把高频瞬态放进了状态快照。",
                        course = "Android 开发",
                        scene = StudyScene.AFTER_CLASS,
                        lang = MaterialLang.EN,
                        origin = MaterialOrigin.IMPORT,
                        createdAt = 1_767_000_100_000L,
                        fileUri = "file://imported/checklist.pdf",
                        fileName = "checklist.pdf"
                    )
                ),
                noteIds = setOf("note-1"),
                result = OrganizeResult(
                    ok = true,
                    categories = listOf(
                        MaterialCategory(name = "课堂笔记", itemIds = listOf("mat-1"), reason = "按课程与场景聚合"),
                        MaterialCategory(name = MaterialBuiltinCategory.UNCATEGORIZED, itemIds = listOf("mat-2"), reason = "未匹配到已有分类")
                    ),
                    summaries = listOf("两条资料都围绕 Compose 布局与性能。"),
                    source = "云端整理"
                )
            ),
            draft = rememberMaterialDraftState(),
            onAction = {},
            onPickImportFile = {},
            onOpenFile = {}
        )
    }
}
