package com.flownote.learning.domain

import android.content.Context
import com.flownote.learning.R
import com.flownote.learning.model.AICapabilityService
import com.flownote.learning.model.AudioCapability
import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.DocumentParseResult
import com.flownote.learning.model.DocumentParseService
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.LLMResult
import com.flownote.learning.model.MaterialItem
import com.flownote.learning.model.MaterialStore
import com.flownote.learning.model.MediaImportService
import com.flownote.learning.model.MediaMetadataResult
import com.flownote.learning.model.OcrResult
import com.flownote.learning.model.VoiceCaptureService
import com.flownote.learning.model.t

/**
 * 采集用例：把采集屏用到的 Store / Service 调用收拢到一处薄封装，界面层只通过
 * [com.flownote.learning.di.AppContainer.captureUseCases] 调用，不再直接接触 Store object 与 Service object。
 *
 * 阶段 1 只做「搬位置」，不改行为：参数、返回值、suspend 属性、异常与日志语义全部与原调用一致；
 * 事务边界与回滚仍由各自的 Store / Service 内部负责。
 *
 * 沙箱文件读写（拷贝 / 读取 / 删除 / id 生成）不在本类，见 [MediaUseCases]。
 */
class CaptureUseCases(private val editor: SessionEditor) {

    // ── 大模型配置 ───────────────────────────────────────────────

    /** 「采集后翻译」功能键（值与 [LLMConfigService] 侧常量一致）。 */
    val LLM_FEATURE_CAPTURE_TRANSLATE: String
        get() = com.flownote.learning.model.LLM_FEATURE_CAPTURE_TRANSLATE

    /** 「音视频内容转写」功能键（值与 [LLMConfigService] 侧常量一致）。 */
    val LLM_FEATURE_AUDIO_TRANSCRIBE: String
        get() = com.flownote.learning.model.LLM_FEATURE_AUDIO_TRANSCRIBE

    /** 读取当前大模型配置（含密钥与功能开关）。 */
    suspend fun loadLlmConfig(): LLMConfig = LLMConfigService.load()

    /** 某项大模型功能是否在配置中开启。 */
    fun isLlmFeatureEnabled(config: LLMConfig, key: String): Boolean =
        LLMConfigService.isFeatureEnabled(config, key)

    /** 大模型配置是否完整可用（已开启且地址 / 密钥 / 模型齐备）。 */
    fun isLlmReady(config: LLMConfig): Boolean = LLMConfigService.ready(config)

    // ── 云端大模型 ───────────────────────────────────────────────

    /** 云端翻译：把采集文本从源语言翻译成目标语言。 */
    suspend fun translate(
        text: String,
        sourceLang: String,
        targetLang: String,
        config: LLMConfig,
        cancelKey: String = ""
    ): LLMResult = CloudLLMService.translate(text, sourceLang, targetLang, config, cancelKey)

    /** 探测当前配置的大模型是否支持音频转写接口。 */
    suspend fun probeAudioSupport(config: LLMConfig, cancelKey: String = ""): AudioCapability =
        CloudLLMService.probeAudioSupport(config, cancelKey)

    /** 云端音视频内容转写。 */
    suspend fun transcribeAudio(filePath: String, config: LLMConfig, cancelKey: String = ""): LLMResult =
        CloudLLMService.transcribeAudio(filePath, config, cancelKey)

    /** 记住「当前模型不支持音频转写」，后续采集不再重复试探。 */
    fun markAudioUnsupported(config: LLMConfig, detail: String = t(R.string.cloudllm_the_connected_llm_does_not_support)) =
        CloudLLMService.markAudioUnsupported(config, detail)

    // ── 端侧能力 ─────────────────────────────────────────────────

    /** 图片文字识别（端侧 ML Kit，云端兜底由 Service 内部决定）。 */
    suspend fun recognizeImage(uri: String, directionDetection: Boolean = false): OcrResult =
        AICapabilityService.recognizeImage(uri, directionDetection)

    // ── 文档与媒体导入 ───────────────────────────────────────────

    /** 解析沙箱内的 PDF / Word / PPT 文档。 */
    suspend fun parseDocument(sandboxPath: String, suffix: String): DocumentParseResult =
        DocumentParseService.parse(sandboxPath, suffix)

    /** 读取沙箱内音视频文件的元信息。 */
    suspend fun extractMediaMetadata(sandboxPath: String): MediaMetadataResult =
        MediaImportService.extractMetadata(sandboxPath)

    /** 把音视频元信息汇总成一段可读的笔记正文。 */
    fun summarizeMedia(meta: MediaMetadataResult, fileName: String): String =
        MediaImportService.summarize(meta, fileName)

    // ── 资料库 ───────────────────────────────────────────────────

    /** 资料库全量读取；读取失败返回 null（调用方据此决定是否清理媒体文件）。 */
    suspend fun allMaterialsOrNull(): List<MaterialItem>? = MaterialStore.allOrNull()

    // ── 语音采集前台服务 ─────────────────────────────────────────

    /** 停止语音采集前台服务并取消常驻通知。 */
    fun stopVoiceCaptureService(context: Context) = VoiceCaptureService.stop(context)
}
