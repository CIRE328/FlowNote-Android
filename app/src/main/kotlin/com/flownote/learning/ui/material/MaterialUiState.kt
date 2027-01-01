package com.flownote.learning.ui.material

import androidx.compose.runtime.Immutable
import com.flownote.learning.model.LanguageOption
import com.flownote.learning.model.MaterialItem
import com.flownote.learning.model.OrganizeResult
import com.flownote.learning.model.emptyOrganizeResult

/**
 * 资料库屏业务态快照：只放由 ViewModel 持有的业务数据与忙碌态。
 *
 * 草稿态（新增 / 编辑表单输入、分类编辑目标、搜索词、弹窗开关、图片解码失败集合）留在 Composable 层
 * （[MaterialDraftState]），不进这里；高频瞬态（列表滚动位置、展开 / 收起与列表项动画进度）也保持原位，不进这里。
 */
@Immutable
data class MaterialUiState(
    /** 资料库列表：手动添加 / 导入的资料，以及已经确认入库的笔记镜像（未入库笔记不出现）。 */
    val items: List<MaterialItem> = emptyList(),
    /** 当前会话里的全部笔记 id：用于判断某条资料是否是「已入库笔记镜像」（删除确认文案不同）。 */
    val noteIds: Set<String> = emptySet(),
    /** 最近一次一键整理的结果（含分类、摘要、重复提示、外语提示与错误文案）。 */
    val result: OrganizeResult = emptyOrganizeResult(),
    /** 一键整理进行中（对应原实现 libBusy）。 */
    val organizing: Boolean = false,
    /** 文件导入 / 解析进行中（对应原实现 libImportBusy）。 */
    val importing: Boolean = false,
    /** 手动新增保存中（对应原实现 adding）。 */
    val adding: Boolean = false,
    /** 当前界面语言下的完整语言目录，供新增 / 编辑资料的语言下拉使用。 */
    val languageOptions: List<LanguageOption> = emptyList()
)

/**
 * 资料库屏一次性事件：由 ViewModel 发出、界面单次消费，不塞进 [MaterialUiState]。
 *
 * 草稿态归 Composable 所有，因此异步结果对表单 / 弹窗 / 编辑目标的回写也走这里。
 */
sealed interface MaterialEvent {

    /** 弹出提示。 */
    data class Toast(val message: String) : MaterialEvent

    /** 列表重新加载（进入界面，或会话 / 数据版本 / 进入信号变化）：界面清空分类编辑目标。 */
    data object ResetCategoryEdit : MaterialEvent

    /** 手动新增成功：清空新增表单并收起。 */
    data object MaterialAdded : MaterialEvent

    /** 单条资料的分类保存成功：清空分类编辑目标。 */
    data object CategorySaved : MaterialEvent

    /** 编辑弹窗保存成功：关闭编辑弹窗。 */
    data object EditSaved : MaterialEvent

    /** 文件导入成功：清空新增表单里的课程并收起。 */
    data object ImportSaved : MaterialEvent
}
