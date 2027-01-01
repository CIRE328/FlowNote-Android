package com.flownote.learning.ui.capture

import android.content.Context

/**
 * 采集屏用户意图：界面只发出 Action，业务协程与用例调用全部由 ViewModel 启动。
 *
 * 相机 / 相册 / 权限申请与裁剪、手写弹层由界面层负责（依赖 Activity 与系统回调），
 * 拿到结果后再以 [PickedImage] / [DocumentPicked] / [MediaPicked] / [SavedHandwriting] / [RecognizeImage] 交给 ViewModel。
 */
sealed interface CaptureAction {

    /** 界面进入组合：若仍在录音则恢复计时刷新。 */
    data object Enter : CaptureAction

    /** 界面离开组合：停止计时刷新。 */
    data object Leave : CaptureAction

    /** 切换实时语音转写语言（zh-CN / en-US）。 */
    data class SetVoiceLanguage(val language: String) : CaptureAction

    /** 启动语音采集（"realtime" 实时转写 / "record" 纯录音）；调用前权限已由界面申请完毕。 */
    data class StartVoice(val mode: String) : CaptureAction

    /** 停止当前语音采集并把结果写入笔记。 */
    data object StopVoice : CaptureAction

    /** 暂停 / 恢复当前语音采集。 */
    data object ToggleVoicePause : CaptureAction

    /** 采集后翻译开关。 */
    data class SetTranslateEnabled(val enabled: Boolean) : CaptureAction

    /** 采集后翻译源语言（BCP-47 tag，默认 en-US）。 */
    data class SetSourceLang(val lang: String) : CaptureAction

    /** 采集后翻译目标语言（BCP-47 tag）。 */
    data class SetTargetLang(val lang: String) : CaptureAction

    /** 相册选图器已打开（阻塞其它图像入口）。 */
    data class SetImagePicking(val picking: Boolean) : CaptureAction

    /** 对沙箱内图片做 OCR 并写入笔记。 */
    data class RecognizeImage(val uri: String) : CaptureAction

    /** 相册选图返回：拷贝到沙箱后识别。 */
    data class PickedImage(val context: Context, val uri: String) : CaptureAction

    /** 文档导入返回：解析 PDF / Word / PPT 后写入笔记。 */
    data class DocumentPicked(val context: Context, val uri: String) : CaptureAction

    /** 音视频导入返回：读取元信息 / 云转写后写入笔记。 */
    data class MediaPicked(val context: Context, val uri: String) : CaptureAction

    /** 记录一条存疑点。 */
    data class MarkDoubt(val text: String) : CaptureAction

    /** 手写批注保存的图片：写入笔记。 */
    data class SavedHandwriting(val uri: String) : CaptureAction

    /** 切换当前会话。 */
    data class SwitchSession(val sessionId: String) : CaptureAction

    /** 新建会话并切换为当前会话。 */
    data class CreateSession(val title: String, val course: String, val scene: String) : CaptureAction

    /** 修改当前会话。 */
    data class EditSession(val title: String, val course: String, val scene: String) : CaptureAction

    /** 删除当前会话（级联清理确认库、资料库与沙箱媒体，并在必要时停止语音采集）。 */
    data object DeleteCurrentSession : CaptureAction

    /** 点击最近采集的笔记：切换会话并跳转到笔记页定位。 */
    data class OpenNote(val noteId: String) : CaptureAction

    /** 从最近采集里移除一条记录（不删除笔记）。 */
    data class HideCaptureRecord(val noteId: String) : CaptureAction
}
