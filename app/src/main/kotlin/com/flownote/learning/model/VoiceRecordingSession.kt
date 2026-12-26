package com.flownote.learning.model

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.flownote.learning.FlowNoteApp
import com.flownote.learning.R
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.max

data class RecordingResult(
    val filePath: String,
    val durationMs: Long
)

/**
 * 纯录音会话：应用自己持有麦克风（AudioRecord 16kHz 单声道 PCM16），
 * 边录边流式写入应用沙盒 WAV 文件，不做任何识别/云端转写；支持暂停、继续、停止与取消。
 */
class VoiceRecordingSession {
    companion object {
        const val SAMPLE_RATE = 16000
        private const val CHANNELS = 1
        private const val BYTES_PER_SECOND = SAMPLE_RATE * 2
        private const val WAV_HEADER_SIZE = 44
    }

    private val context = FlowNoteApp.appContext
    private val lock = Any()
    private var audioRecord: AudioRecord? = null
    private var recordThread: Thread? = null
    private var raf: RandomAccessFile? = null
    private var file: File? = null

    @Volatile
    private var active = false

    @Volatile
    private var paused = false

    @Volatile
    private var recording = false

    private var dataBytes: Long = 0L
    private var accumulatedMs: Long = 0L
    private var segmentStartMs: Long = 0L
    private var lastError: String = ""
    @Volatile
    private var threadGeneration: Int = 0

    fun isActive(): Boolean = active

    fun isPaused(): Boolean = paused

    fun errorMessage(): String = lastError

    fun elapsedMs(): Long {
        val running = active && !paused
        val current = if (running) max(0L, System.currentTimeMillis() - segmentStartMs) else 0L
        return accumulatedMs + current
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (active) return false
        lastError = ""
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            lastError = t(R.string.voicerecording_microphone_permission_not_granted)
            return false
        }
        try {
            val dir = context.filesDir
            if (!dir.exists()) dir.mkdirs()
            // 直接放在 filesDir 根目录，便于沿用现有的沙盒媒体清理逻辑（删除笔记时同步删除录音）。
            val target = File(dir, "voice_rec_" + System.currentTimeMillis() + ".wav")
            if (target.exists()) target.delete()
            val r = RandomAccessFile(target, "rw")
            r.setLength(0)
            r.write(ByteArray(WAV_HEADER_SIZE))
            raf = r
            file = target
            dataBytes = 0L
            accumulatedMs = 0L
            segmentStartMs = System.currentTimeMillis()
            if (!startAudioRecord()) {
                cleanupFile()
                return false
            }
            active = true
            paused = false
            recording = true
            startRecordThread()
            VoiceCaptureService.startRecording(context)
            return true
        } catch (e: Throwable) {
            lastError = e.message ?: t(R.string.voicerecording_failed_to_start_recording)
            cleanupFile()
            return false
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudioRecord(): Boolean {
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                lastError = t(R.string.voicerecording_recording_is_not_supported_on_this)
                return false
            }
            val rec = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuf, 6400) * 2
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                lastError = t(R.string.voicerecording_failed_to_initialize_recording)
                return false
            }
            rec.startRecording()
            audioRecord = rec
            true
        } catch (e: Throwable) {
            lastError = e.message ?: t(R.string.voicerecording_failed_to_start_recording)
            false
        }
    }

    private fun startRecordThread() {
        val rec = audioRecord ?: return
        val gen = ++threadGeneration
        recordThread = Thread {
            val buf = ByteArray(3200)
            try {
                while (recording && gen == threadGeneration) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) {
                        synchronized(lock) {
                            val out = raf
                            if (recording && gen == threadGeneration && out != null) {
                                out.write(buf, 0, n)
                                dataBytes += n
                            }
                        }
                    } else if (n < 0) {
                        break
                    }
                }
            } catch (ignored: Throwable) {
                FlowLog.w("VoiceRecordingSession", "swallowed exception", ignored)
            }

        }.also { it.start() }
    }

    private fun stopAudioSegment() {
        recording = false
        threadGeneration++
        try {
            recordThread?.join(600)
        } catch (ignored: Throwable) {
            FlowLog.w("VoiceRecordingSession", "swallowed exception", ignored)
        }

        recordThread = null
        val rec = audioRecord
        audioRecord = null
        if (rec != null) {
            try {
                rec.stop()
            } catch (ignored: Throwable) {
                FlowLog.w("VoiceRecordingSession", "swallowed exception", ignored)
            }

            try {
                rec.release()
            } catch (ignored: Throwable) {
                FlowLog.w("VoiceRecordingSession", "swallowed exception", ignored)
            }

        }
    }

    fun pause(): Boolean {
        if (!active || paused) return false
        paused = true
        accumulatedMs += max(0L, System.currentTimeMillis() - segmentStartMs)
        stopAudioSegment()
        VoiceCaptureService.update(context, t(R.string.voicerecording_recording_paused))
        return true
    }

    fun resume(): Boolean {
        if (!active || !paused) return false
        if (!startAudioRecord()) return false
        segmentStartMs = System.currentTimeMillis()
        paused = false
        recording = true
        startRecordThread()
        VoiceCaptureService.update(context, t(R.string.voicecapture_recording))
        return true
    }

    fun stop(): RecordingResult? {
        if (!active && raf == null) return null
        val wasRunning = active && !paused
        if (wasRunning) accumulatedMs += max(0L, System.currentTimeMillis() - segmentStartMs)
        active = false
        paused = false
        stopAudioSegment()
        val target = file
        val bytes = synchronized(lock) { dataBytes }
        try {
            finalizeWavHeader(bytes)
        } catch (ignored: Throwable) {
            FlowLog.w("VoiceRecordingSession", "swallowed exception", ignored)
        }

        try {
            synchronized(lock) {
                raf?.close()
            }
        } catch (ignored: Throwable) {
            FlowLog.w("VoiceRecordingSession", "swallowed exception", ignored)
        }

        raf = null
        file = null
        VoiceCaptureService.stop(context)
        if (target == null || bytes <= 0L) {
            try {
                target?.delete()
            } catch (ignored: Throwable) {
                FlowLog.w("VoiceRecordingSession", "swallowed exception", ignored)
            }

            return null
        }
        val duration = max(0L, bytes * 1000L / BYTES_PER_SECOND)
        return RecordingResult(target.absolutePath, duration)
    }

    fun cancel() {
        active = false
        paused = false
        stopAudioSegment()
        try {
            synchronized(lock) {
                raf?.close()
            }
        } catch (ignored: Throwable) {
            FlowLog.w("VoiceRecordingSession", "swallowed exception", ignored)
        }

        raf = null
        try {
            file?.delete()
        } catch (ignored: Throwable) {
            FlowLog.w("VoiceRecordingSession", "swallowed exception", ignored)
        }

        file = null
        VoiceCaptureService.stop(context)
    }

    private fun finalizeWavHeader(bytes: Long) {
        val out = raf ?: return
        val dataSize = (bytes and 0xFFFFFFFFL).toInt()
        val chunkSize = dataSize + 36
        val header = ByteArray(WAV_HEADER_SIZE)
        fun putAscii(offset: Int, s: String) {
            for (i in s.indices) header[offset + i] = s[i].code.toByte()
        }
        fun putIntLE(offset: Int, v: Int) {
            header[offset] = (v and 0xFF).toByte()
            header[offset + 1] = ((v shr 8) and 0xFF).toByte()
            header[offset + 2] = ((v shr 16) and 0xFF).toByte()
            header[offset + 3] = ((v shr 24) and 0xFF).toByte()
        }
        fun putShortLE(offset: Int, v: Int) {
            header[offset] = (v and 0xFF).toByte()
            header[offset + 1] = ((v shr 8) and 0xFF).toByte()
        }
        putAscii(0, "RIFF")
        putIntLE(4, chunkSize)
        putAscii(8, "WAVE")
        putAscii(12, "fmt ")
        putIntLE(16, 16)
        putShortLE(20, 1)
        putShortLE(22, CHANNELS)
        putIntLE(24, SAMPLE_RATE)
        putIntLE(28, BYTES_PER_SECOND)
        putShortLE(32, 2)
        putShortLE(34, 16)
        putAscii(36, "data")
        putIntLE(40, dataSize)
        out.seek(0)
        out.write(header)
    }

    private fun cleanupFile() {
        active = false
        paused = false
        stopAudioSegment()
        try {
            synchronized(lock) {
                raf?.close()
            }
        } catch (ignored: Throwable) {
            FlowLog.w("VoiceRecordingSession", "swallowed exception", ignored)
        }

        raf = null
        try {
            file?.delete()
        } catch (ignored: Throwable) {
            FlowLog.w("VoiceRecordingSession", "swallowed exception", ignored)
        }

        file = null
    }
}
