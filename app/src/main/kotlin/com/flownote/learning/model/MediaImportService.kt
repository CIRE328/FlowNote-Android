package com.flownote.learning.model

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class MediaMetadataResult(
    val success: Boolean,
    val title: String = "",
    val duration: String = "",
    val mimeType: String = "",
    val sampleRate: String = "",
    val trackCount: String = "",
    val hasAudio: String = "",
    val hasVideo: String = "",
    val message: String = ""
)

data class OfflineTranscribeOptions(
    val onProgress: ((Int, Int) -> Unit)? = null,
    val isCancelled: (() -> Boolean)? = null
)

data class OfflineTranscribeResult(
    val ok: Boolean,
    val text: String,
    val source: String,
    val error: String,
    val slices: Int,
    val durationMs: Long,
    val cancelled: Boolean
)

object MediaImportService {
    suspend fun extractMetadata(sandboxPath: String): MediaMetadataResult = withContext(Dispatchers.IO) {
        var retriever: MediaMetadataRetriever? = null
        var extractor: MediaExtractor? = null
        try {
            val file = File(sandboxPath)
            if (!file.exists()) {
                return@withContext MediaMetadataResult(false, message = t("元数据提取失败：") + t("文件为空或读取失败"))
            }
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(sandboxPath)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: ""
            val rawDuration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) ?: ""
            val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) ?: ""
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) ?: ""
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) ?: ""
            var sampleRate = ""
            var trackCount = ""
            try {
                extractor = MediaExtractor()
                extractor.setDataSource(sandboxPath)
                val tracks = extractor.trackCount
                trackCount = tracks.toString()
                for (i in 0 until tracks) {
                    val format: MediaFormat = extractor.getTrackFormat(i)
                    if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).toString()
                        break
                    }
                }
            } catch (e: Exception) {
            }
            MediaMetadataResult(
                success = true,
                title = title,
                duration = formatDuration(rawDuration),
                mimeType = mime,
                sampleRate = sampleRate,
                trackCount = trackCount,
                hasAudio = hasAudio,
                hasVideo = hasVideo,
                message = t("元数据提取成功")
            )
        } catch (e: Exception) {
            MediaMetadataResult(false, message = t("元数据提取失败：") + (e.message ?: ""))
        } finally {
            try {
                retriever?.release()
            } catch (ignored: Exception) {
            }
            try {
                extractor?.release()
            } catch (ignored: Exception) {
            }
        }
    }

    /**
     * Android 没有系统级离线文件转写 API（SpeechRecognizer 仅支持麦克风实时输入），
     * 按「没有的走在线大模型」策略，文件内容转写统一走 CloudLLMService.transcribeAudio。
     */
    suspend fun offlineTranscribe(
        sandboxPath: String, fileName: String, options: OfflineTranscribeOptions? = null
    ): OfflineTranscribeResult {
        val started = System.currentTimeMillis()
        return OfflineTranscribeResult(
            ok = false,
            text = "",
            source = t("导入音频 · 端侧离线转写"),
            error = t("当前设备不支持端侧离线文件转写，请使用在线大模型转写"),
            slices = 0,
            durationMs = System.currentTimeMillis() - started,
            cancelled = false
        )
    }

    fun summarize(m: MediaMetadataResult, fileName: String): String {
        val lines = ArrayList<String>()
        lines.add(t("已导入音视频：") + fileName)
        if (m.title.isNotEmpty()) lines.add(t("标题：") + m.title)
        if (m.duration.isNotEmpty()) lines.add(t("时长：") + m.duration)
        if (m.mimeType.isNotEmpty()) lines.add(t("格式：") + m.mimeType)
        if (m.sampleRate.isNotEmpty()) lines.add(t("采样率：") + m.sampleRate + " Hz")
        if (m.trackCount.isNotEmpty()) lines.add(t("轨道数：") + m.trackCount)
        return lines.joinToString("\n")
    }

    private fun formatDuration(raw: String): String {
        if (raw.isEmpty()) return ""
        val ms = raw.toLongOrNull()
        if (ms != null && ms > 0) {
            val totalSec = ms / 1000
            val m = totalSec / 60
            val s = totalSec % 60
            return "%02d:%02d".format(java.util.Locale.US, m, s)
        }
        return raw
    }
}
