package com.flownote.learning.ui.capture

import androidx.compose.runtime.Immutable
import com.flownote.learning.model.LanguageOption

/**
 * 采集屏业务态快照：忙态、导入进度文案与转写提示。
 *
 * 草稿态（会话表单、弹层开关、存疑点输入框）留在 Composable 层（[CaptureDraftState]）；
 * 语音状态（voiceActive / voiceMode / voicePaused / voiceText / recordElapsedMs / voiceLanguage）
 * 仍由 ViewModel 的独立 StateFlow 承载，界面直接订阅。
 */
@Immutable
data class CaptureUiState(
    /** 图片识别 / 相册拷贝进行中（对应原实现 busy）。 */
    val busy: Boolean = false,
    /** 图片识别主按钮文案（对应原实现 busyText）。 */
    val busyText: String = "",
    /** 相册选图器已打开（对应原实现 imagePicking）。 */
    val imagePicking: Boolean = false,
    /** 文档 / 音视频导入进行中（对应原实现 importBusy）。 */
    val importBusy: Boolean = false,
    /** 导入进度文案（对应原实现 importBusyText）。 */
    val importBusyText: String = "",
    /** 云转写能力提示（对应原实现 transcribeHint）。 */
    val transcribeHint: String = "",
    /** 手写批注保存处理中（对应原实现 handwritingBusy）。 */
    val handwritingBusy: Boolean = false,
    /** 会话新建 / 修改 / 删除进行中（对应原实现 sessionBusy）。 */
    val sessionBusy: Boolean = false,
    /** 采集后自动翻译开关。 */
    val translateEnabled: Boolean = false,
    /** 采集后翻译源语言（BCP-47 tag，默认英语）。 */
    val sourceLang: String = "en-US",
    /** 采集后翻译目标语言（BCP-47 tag，默认当前界面语言）。 */
    val targetLang: String = "en-US",
    /** 采集页语音语言下拉目录（设备可用语言，不含「跟随设备语言」项）。 */
    val voiceLanguageOptions: List<LanguageOption> = emptyList(),
    /** 采集后翻译源 / 目标语言下拉目录（与语音语言一致，去掉界面翻译完善度标记）。 */
    val translateLanguageOptions: List<LanguageOption> = emptyList()
)

/**
 * 采集屏一次性事件：由 ViewModel 发出、界面单次消费。
 */
sealed interface CaptureEvent {

    /** 弹出提示。 */
    data class Toast(val message: String) : CaptureEvent

    /** 当前没有学习会话：提示先创建一个（界面弹出引导对话框）。 */
    data object NeedSession : CaptureEvent

    /** 需要弹出的信息对话框（PDF 识别失败 / 云转写不可用）。 */
    data class InfoDialog(val title: String, val message: String) : CaptureEvent

    /** 会话新建 / 修改 / 删除成功：关闭会话弹层。 */
    data object SessionSheetDone : CaptureEvent

    /** 存疑点已保存：清空输入框。 */
    data object DoubtSaved : CaptureEvent

    /** 需要跳转到笔记页并定位到指定记录。 */
    data object OpenNotes : CaptureEvent
}
