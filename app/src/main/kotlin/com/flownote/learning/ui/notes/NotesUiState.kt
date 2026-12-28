package com.flownote.learning.ui.notes

import androidx.compose.runtime.Immutable
import com.flownote.learning.model.DoubtResult

/**
 * 笔记屏业务态快照：只放由 ViewModel 持有的业务数据与忙碌态。
 *
 * 草稿态（修正 / 优化 / 会话管理弹层、疑点结果、对照开关、删除目标）留在 Composable 层
 * （[NotesDraftState]）；高频瞬态（列表滚动位置、朗读 / 播放进度）也保持原位，不进这里。
 */
@Immutable
data class NotesUiState(
    /** 已入库（确认库中存在）的笔记 id 集合。 */
    val confirmedIds: Set<String> = emptySet(),
    /** 确认入库进行中（对应原实现 confirmBusy）。 */
    val confirmBusy: Boolean = false,
    /** 修正保存进行中（对应原实现 correctionBusy）。 */
    val correctionBusy: Boolean = false,
    /** 笔记写操作互斥忙态（对应原实现 noteMutationBusy）。 */
    val noteMutationBusy: Boolean = false,
    /** 会话新建 / 改名 / 删除进行中（对应原实现 sessionBusy）。 */
    val sessionBusy: Boolean = false,
    /** 疑点分析进行中（对应原实现 doubtBusy）。 */
    val doubtBusy: Boolean = false,
    /** 正在做 AI 优化的笔记 id（空表示空闲，对应原实现 optBusyId）。 */
    val optBusyId: String = "",
    /** 正在转写的录音笔记 id 集合（对应原实现 transcribeBusyIds）。 */
    val transcribeBusyIds: Set<String> = emptySet()
)

/**
 * 笔记屏一次性事件：由 ViewModel 发出、界面单次消费，不塞进 [NotesUiState]。
 *
 * 草稿态归 Composable 所有，因此异步结果对弹层 / 表单的回写也走这里。
 */
sealed interface NotesEvent {

    /** 弹出提示。 */
    data class Toast(val message: String) : NotesEvent

    /** 打开修正弹层（回填笔记 id 与原文）。 */
    data class OpenCorrection(val noteId: String, val text: String) : NotesEvent

    /** 修正已保存：关闭修正弹层。 */
    data object CorrectionSaved : NotesEvent

    /** AI 优化成功：打开优化结果弹层（回填目标、原文与优化稿）。 */
    data class OptimizeReady(val noteId: String, val original: String, val optimized: String) : NotesEvent

    /** 正文已更新：关闭修正 / 优化弹层。 */
    data object TextUpdated : NotesEvent

    /** 疑点分析完成：打开疑点弹层。 */
    data class DoubtReady(val result: DoubtResult) : NotesEvent

    /** 会话创建成功：清空新建表单并关闭会话管理弹层。 */
    data object SessionCreated : NotesEvent

    /** 会话改名成功：退出该会话的重命名态。 */
    data object SessionRenamed : NotesEvent

    /** 会话已删除：若界面正处于该会话的重命名态则退出。 */
    data class SessionDeleted(val sessionId: String) : NotesEvent
}
