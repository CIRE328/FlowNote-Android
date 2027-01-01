package com.flownote.learning.ui.material

import android.content.Context
import com.flownote.learning.model.MaterialItem

/**
 * 资料库屏用户意图：界面只发出 Action，业务协程与用例调用全部由 ViewModel 启动。
 */
sealed interface MaterialAction {

    /**
     * 界面进入组合：回到一个全新状态，并开始订阅会话 / 数据版本 / 进入信号变化重新加载资料。
     *
     * @param instanceId 界面实例编号：资料库与目标面板在 AnimatedContent 里切换，动画窗口内新旧实例会同时存在，
     *                    编号用于让过期实例的 [Leave] 不会取消新实例刚建立的订阅。
     */
    data class Enter(val instanceId: Long) : MaterialAction

    /** 界面离开组合：停止订阅并取消进行中的整理请求；只有当前实例的离开才会真正生效。 */
    data class Leave(val instanceId: Long) : MaterialAction

    /**
     * 手动新增一条资料（表单原文交给 ViewModel 校验与 trim，与原界面校验顺序一致）。
     *
     * @param title 标题原文
     * @param content 正文原文
     * @param course 课程原文（留空则回落到当前会话课程）
     * @param lang 资料语言的 BCP-47 tag（或历史兼容值 other）
     * @param scene 场景分段选中值
     */
    data class AddMaterial(
        val title: String,
        val content: String,
        val course: String,
        val lang: String,
        val scene: String
    ) : MaterialAction

    /** 一键整理 / 取消整理（进行中再点即取消）。 */
    data object ToggleOrganize : MaterialAction

    /** 把整理结果里的分类整体写回资料库。 */
    data object ApplyCategories : MaterialAction

    /** 保存单条资料的分类归属。 */
    data class SaveItemCategory(val itemId: String, val category: String) : MaterialAction

    /** 保存编辑弹窗里的标题 / 正文 / 课程 / 语言（已入库笔记镜像会同步回写笔记与确认库）。 */
    data class SaveMaterialEdit(
        val id: String,
        val title: String,
        val content: String,
        val course: String,
        val lang: String
    ) : MaterialAction

    /**
     * 删除一条资料（笔记镜像等价于在笔记页撤销入库，不删除笔记本身）。
     *
     * @param context 界面侧的 Context 原文透传：清理沙箱媒体要用它的 filesDir，不替换成 Application Context。
     */
    data class RemoveMaterial(val item: MaterialItem, val context: Context) : MaterialAction

    /**
     * 从文件导入资料（系统文件选择器返回后发出）。
     *
     * @param context 界面侧的 Context 原文透传：读取 content URI 与拷贝沙箱都用它。
     * @param uri 文件选择器返回的 content URI 字符串
     * @param course 新增表单里的课程原文（留空则回落到当前会话课程）
     * @param scene 新增表单里的场景选中值
     */
    data class ImportFile(
        val context: Context,
        val uri: String,
        val course: String,
        val scene: String
    ) : MaterialAction

    /** 重命名整理结果里的第 index 个分类（输入框原文）。 */
    data class RenameCategory(val index: Int, val name: String) : MaterialAction

    /** 把某条资料从整理结果的第 catIndex 个分类里移出（落回「未分类」）。 */
    data class RemoveFromCategory(val catIndex: Int, val itemId: String) : MaterialAction

    /** 点击资料图片：打开全屏图片预览。 */
    data class PreviewImage(val uri: String) : MaterialAction
}
