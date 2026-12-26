package com.flownote.learning.model

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import com.flownote.learning.R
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

object MediaImportService {
    suspend fun extractMetadata(sandboxPath: String): MediaMetadataResult = withContext(Dispatchers.IO) {
        var retriever: MediaMetadataRetriever? = null
        var extractor: MediaExtractor? = null
        try {
            val file = File(sandboxPath)
            if (!file.exists()) {
                return@withContext MediaMetadataResult(false, message = t(R.string.mediaimport_metadata_extraction_failed) + t(R.string.cloudllm_file_is_empty_or_could_not_be_read))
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
                FlowLog.w("MediaImportService", "swallowed exception", e)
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
                message = t(R.string.mediaimport_metadata_extracted)
            )
        } catch (e: Exception) {
            MediaMetadataResult(false, message = t(R.string.mediaimport_metadata_extraction_failed) + (e.message ?: ""))
        } finally {
            try {
                retriever?.release()
            } catch (ignored: Exception) {
                FlowLog.w("MediaImportService", "swallowed exception", ignored)
            }

            try {
                extractor?.release()
            } catch (ignored: Exception) {
                FlowLog.w("MediaImportService", "swallowed exception", ignored)
            }

        }
    }

    fun summarize(m: MediaMetadataResult, fileName: String): String {
        val lines = ArrayList<String>()
        lines.add(t(R.string.mediaimport_audio_video_imported) + fileName)
        if (m.title.isNotEmpty()) lines.add(t(R.string.mediaimport_title) + m.title)
        if (m.duration.isNotEmpty()) lines.add(t(R.string.mediaimport_duration) + m.duration)
        if (m.mimeType.isNotEmpty()) lines.add(t(R.string.mediaimport_format) + m.mimeType)
        if (m.sampleRate.isNotEmpty()) lines.add(t(R.string.mediaimport_sample_rate) + m.sampleRate + " Hz")
        if (m.trackCount.isNotEmpty()) lines.add(t(R.string.mediaimport_tracks) + m.trackCount)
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
