package com.flownote.learning.ui.notes

import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.StudySession

/**
 * 笔记屏用户意图：界面只发出 Action，业务协程与用例调用全部由 ViewModel 启动。
 */
sealed interface NotesAction {

    /** 界面进入组合：开始订阅会话 / 数据版本变化，刷新已入库集合。 */
    data object Enter : NotesAction

    /** 界面离开组合：停止订阅、取消进行中的疑点分析并持久化阅读位置。 */
    data object Leave : NotesAction

    /** 确认入库。 */
    data class Confirm(val note: NoteItem) : NotesAction

    /** 撤销入库。 */
    data class Revoke(val note: NoteItem) : NotesAction

    /** 删除笔记（同时清理不再被引用的沙箱媒体）。 */
    data class DeleteNote(val note: NoteItem) : NotesAction

    /** 打开修正弹层：已入库笔记会被拒绝并提示先撤销入库。 */
    data class OpenCorrection(val note: NoteItem) : NotesAction

    /** 保存未入库笔记的修正（并关闭修正弹层）。 */
    data class SaveCorrection(val noteId: String, val text: String) : NotesAction

    /** 应用 AI 优化后的正文（已入库笔记直接同步更新）。 */
    data class ApplyText(val noteId: String, val text: String) : NotesAction

    /** 请求 AI 优化笔记正文。 */
    data class Optimize(val note: NoteItem) : NotesAction

    /** 分析笔记中的疑点。 */
    data class DiscoverDoubts(val note: NoteItem) : NotesAction

    /** 转写录音笔记。 */
    data class Transcribe(val note: NoteItem) : NotesAction

    /** 新建会话并切换为当前会话。 */
    data class CreateSession(val title: String, val course: String, val scene: String) : NotesAction

    /** 修改会话标题 / 课程 / 场景。 */
    data class RenameSession(val sessionId: String, val title: String, val course: String, val scene: String) : NotesAction

    /** 删除会话（级联清理确认库、资料库与沙箱媒体）。 */
    data class DeleteSession(val session: StudySession) : NotesAction

    /** 切换当前会话（同时把阅读位置归零）。 */
    data class SwitchSession(val sessionId: String) : NotesAction

    /** 打开全屏图片预览（由主界面统一承载共享元素转场）。 */
    data class OpenPreview(val uri: String) : NotesAction
}
