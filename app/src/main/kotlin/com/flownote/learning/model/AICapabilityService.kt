package com.flownote.learning.model

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.flownote.learning.FlowNoteApp
import com.flownote.learning.R
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration.Companion.seconds

data class OcrResult(val success: Boolean, val text: String, val message: String)

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result -> if (cont.isActive) cont.resume(result) }
    addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
    addOnCanceledListener { if (cont.isActive) cont.cancel() }
}

object AICapabilityService {
    /** OCR 输入的长边上限（像素）：超过 2048 后端侧识别率不再提升，内存占用却线性增长。 */
    private const val MAX_OCR_DIMENSION = 2048

    /**
     * OCR 输入的像素总量上限：2048×2048 ≈ 419 万像素（ARGB_8888 约 16 MB）。
     * inSampleSize 只是采样提示（部分格式/解码器会忽略），因此解码后还要按本上限复核一次。
     */
    private const val MAX_OCR_PIXELS = 2048L * 2048L

    @Volatile
    private var ocrReady = false

    @Volatile
    private var ocrAvailable = true
    private var recognizer: TextRecognizer? = null

    private fun ensureOcr(): Boolean {
        if (ocrReady) return true
        if (!ocrAvailable) return false
        return try {
            recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            ocrReady = true
            true
        } catch (e: Throwable) {
            ocrAvailable = false
            false
        }
    }

    fun isOcrAvailable(): Boolean = ocrAvailable && ocrReady

    private fun localPath(uri: String): String = uri.removePrefix("file://")

    private fun loadDownsampledBitmap(path: String): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            // 解码失败时 outWidth/outHeight 为 -1：直接放弃，避免按无效尺寸计算采样率
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxSide / sample > MAX_OCR_DIMENSION) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = BitmapFactory.decodeFile(path, opts) ?: return null
            // 采样被忽略时仍可能得到超大 Bitmap：超限立即释放，交由调用方走已有的失败/兜底路径
            if (decoded.width.toLong() * decoded.height.toLong() > MAX_OCR_PIXELS) {
                decoded.recycle()
                return null
            }
            decoded
        } catch (e: Throwable) {
            null
        }
    }

    private suspend fun recognizeBitmapLocal(bitmap: Bitmap): OcrResult? {
        if (!ensureOcr()) return null
        val client = recognizer ?: return null
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val result = client.process(image).awaitTask()
            // ML Kit 的 Text.text 为 @NonNull，无需再兜底空串
            val text = result.text
            OcrResult(true, text, t(R.string.aicapability_recognition_succeeded))
        } catch (e: Throwable) {
            // 单张图片识别失败属于瞬时/输入问题，不永久禁用端侧 OCR，交由本次云端兜底
            null
        }
    }

    private suspend fun cloudFallback(imagePath: String): OcrResult {
        val config = LLMConfigService.load()
        if (!LLMConfigService.ready(config)) {
            return OcrResult(false, "", t(R.string.aicapability_on_device_ocr_unavailable) + t(R.string.aicapability_this_device_does_not_support_on_device))
        }
        val result = CloudLLMService.recognizeImageWithCloud(imagePath, config)
        if (result.ok && result.content.isNotBlank()) {
            return OcrResult(true, result.content, t(R.string.aicapability_recognition_succeeded))
        }
        val err = if (result.error.isNotEmpty()) result.error else t(R.string.aicapability_this_device_does_not_support_on_device)
        return OcrResult(false, "", t(R.string.aicapability_on_device_ocr_unavailable) + err)
    }

    /** 识别图片（uri 来自相机拍照 / 相册选图）中的文字：优先 ML Kit 端侧离线 OCR，不可用时走在线视觉大模型。 */
    suspend fun recognizeImage(uri: String, directionDetection: Boolean = false): OcrResult = withContext(Dispatchers.IO) {
        val path = localPath(uri)
        val file = File(path)
        if (!file.exists()) {
            return@withContext OcrResult(false, "", t(R.string.aicapability_on_device_ocr_unavailable) + t(R.string.aicapability_failed_to_read_file))
        }
        val bitmap = loadDownsampledBitmap(path)
        if (bitmap != null) {
            val local = recognizeBitmapLocal(bitmap)
            bitmap.recycle()
            if (local != null) return@withContext local
        }
        return@withContext cloudFallback(path)
    }

    /** 识别内存 Bitmap（供扫描件 PDF 逐页 OCR 使用）。 */
    suspend fun recognizeBitmap(bitmap: Bitmap, directionDetection: Boolean = false): OcrResult {
        // 防御：调用方（扫描件渲染）已按 MAX_RENDER_DIMENSION 限制长边，这里再挡一次异常超大输入，
        // 避免端侧 OCR / 临时 JPEG 编码申请巨量内存。Bitmap 归调用方所有，此处不 recycle。
        if (bitmap.isRecycled || bitmap.width.toLong() * bitmap.height.toLong() > MAX_OCR_PIXELS) {
            return OcrResult(false, "", t(R.string.aicapability_on_device_ocr_unavailable) + t(R.string.aicapability_failed_to_read_file))
        }
        val local = recognizeBitmapLocal(bitmap)
        if (local != null) return local
        // 端侧不可用：保存临时 JPEG 走在线视觉大模型
        return try {
            val ctx = FlowNoteApp.appContext
            val tmp = File(ctx.cacheDir, "ocr_tmp_" + System.currentTimeMillis() + ".jpg")
            tmp.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out) }
            val result = cloudFallback(tmp.absolutePath)
            tmp.delete()
            result
        } catch (e: Throwable) {
            OcrResult(false, "", t(R.string.aicapability_on_device_ocr_unavailable) + t(R.string.aicapability_this_device_does_not_support_on_device))
        }
    }
}

object TtsState {
    const val SPEAKING = "speaking"
    const val COMPLETED = "completed"
    const val STOPPED = "stopped"
    const val ERROR = "error"
}

private data class ChunkOutcome(val state: String, val message: String)

class TtsReader {
    private var engine: TextToSpeech? = null
    private var engineReady = false
    @Volatile
    private var stateListener: ((String, String) -> Unit)? = null
    @Volatile
    private var pending: CompletableDeferred<ChunkOutcome>? = null
    @Volatile
    private var currentRequestId: String = ""
    @Volatile
    private var cancelled = false
    @Volatile
    private var speaking = false
    @Volatile
    private var generation = 0
    private var requestSeq = 0
    private var sessionToken = 0
    private var initToken = 0
    private var enginePromise: CompletableDeferred<TextToSpeech?>? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var lastLocale: Locale? = null

    fun isSpeaking(): Boolean = speaking

    private fun emit(state: String, message: String) {
        stateListener?.invoke(state, message)
    }

    private suspend fun createEngineInstance(token: Int): TextToSpeech? {
        val ctx = try {
            FlowNoteApp.appContext
        } catch (e: Throwable) {
            return null
        }
        val deferred = CompletableDeferred<TextToSpeech?>()
        var tts: TextToSpeech? = null
        try {
            tts = TextToSpeech(ctx) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val engine = tts
                    if (engine != null) {
                        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {}
                            override fun onDone(utteranceId: String?) {
                                if (utteranceId != null && utteranceId == currentRequestId) {
                                    resolvePending(TtsState.COMPLETED, "")
                                }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                if (utteranceId != null && utteranceId == currentRequestId) {
                                    resolvePending(TtsState.ERROR, t(R.string.aicapability_tts_failed))
                                }
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                if (utteranceId != null && utteranceId == currentRequestId) {
                                    val prefix = t(R.string.aicapability_tts_error)
                                    resolvePending(TtsState.ERROR, prefix + errorCode.toString() + closingPunctuationFor(prefix))
                                }
                            }

                            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                                if (utteranceId != null && utteranceId == currentRequestId) {
                                    resolvePending(TtsState.STOPPED, "")
                                }
                            }
                        })
                        if (!deferred.isCompleted) deferred.complete(engine)
                    } else if (!deferred.isCompleted) {
                        deferred.complete(null)
                    }
                } else {
                    if (!deferred.isCompleted) deferred.complete(null)
                }
            }
        } catch (e: Throwable) {
            return null
        }
        val result = withTimeoutOrNull(8.seconds) { deferred.await() }
        if (token != initToken) {
            try {
                result?.shutdown()
            } catch (ignored: Exception) {
                FlowLog.w("AICapabilityService", "swallowed exception", ignored)
            }

            return null
        }
        if (result == null) {
            try {
                // 走到这里 tts 已在 try 中成功创建（构造失败会提前 return），编译器已判定为非空
                tts.shutdown()
            } catch (ignored: Exception) {
                FlowLog.w("AICapabilityService", "swallowed exception", ignored)
            }

            return null
        }
        engine = result
        engineReady = true
        return result
    }

    private suspend fun ensureEngine(): TextToSpeech? {
        engine?.let { if (engineReady) return it }
        enginePromise?.let { return it.await() }
        initToken++
        val token = initToken
        val promise = CompletableDeferred<TextToSpeech?>()
        enginePromise = promise
        val created = createEngineInstance(token)
        if (!promise.isCompleted) promise.complete(created)
        if (enginePromise === promise) enginePromise = null
        return created
    }

    private fun applyLanguage(tts: TextToSpeech, text: String) {
        // 优先按文本文字系统选择发音：
        // - 假名 → 日语；谚文 → 韩语；汉字 → 中文；
        // - 拉丁/其它文本：界面本身是中日韩时保持原有的英文发音，其余按当前有效界面语言 Locale，
        //   不再固定 en-US；引擎不支持时统一回退到进程默认 Locale（I18nService 已同步）。
        val hasKana = text.any { it.code in 0x3040..0x30FF }
        val hasHangul = text.any { it.code in 0xAC00..0xD7AF || it.code in 0x1100..0x11FF }
        val hasHan = text.any { it.code in 0x4E00..0x9FFF }
        val uiLocale = Locale.forLanguageTag(LanguageDirective.currentTag())
        val desired = when {
            hasKana -> Locale.JAPANESE
            hasHangul -> Locale.KOREAN
            hasHan -> Locale.SIMPLIFIED_CHINESE
            uiLocale.language == "zh" || uiLocale.language == "ja" || uiLocale.language == "ko" -> Locale.US
            else -> uiLocale
        }
        if (desired == lastLocale) return
        try {
            val primary = desired
            val fallback = Locale.forLanguageTag(LanguageDirective.currentTag())
            var res = tts.setLanguage(primary)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                res = tts.setLanguage(fallback)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.getDefault())
                }
            }
            lastLocale = primary
        } catch (e: Throwable) {
            FlowLog.w("AICapabilityService", "swallowed exception", e)
        }

    }

    private fun resolvePending(state: String, message: String) {
        val p = pending
        pending = null
        if (p != null && !p.isCompleted) p.complete(ChunkOutcome(state, message))
    }

    private suspend fun runChunk(tts: TextToSpeech, text: String): ChunkOutcome {
        requestSeq++
        val requestId = "tts_" + System.currentTimeMillis() + "_" + requestSeq
        currentRequestId = requestId
        val deferred = CompletableDeferred<ChunkOutcome>()
        pending = deferred
        applyLanguage(tts, text)
        val res = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, requestId)
        if (res == TextToSpeech.ERROR) {
            resolvePending(TtsState.ERROR, t(R.string.aicapability_failed_to_start_tts))
        }
        return withTimeoutOrNull(120.seconds) { deferred.await() }
            ?: ChunkOutcome(TtsState.ERROR, t(R.string.aicapability_tts_timed_out))
    }

    private suspend fun runQueue(tts: TextToSpeech, chunks: List<String>, gen: Int): Boolean {
        for (chunk in chunks) {
            if (generation != gen) return false
            if (cancelled) {
                if (generation == gen) {
                    speaking = false
                    emit(TtsState.STOPPED, "")
                }
                return false
            }
            val outcome = runChunk(tts, chunk)
            if (generation != gen) return false
            if (outcome.state == TtsState.ERROR) {
                speaking = false
                emit(TtsState.ERROR, outcome.message)
                return false
            }
            if (outcome.state == TtsState.STOPPED || cancelled) {
                speaking = false
                emit(TtsState.STOPPED, "")
                return false
            }
        }
        if (generation != gen) return false
        speaking = false
        emit(TtsState.COMPLETED, "")
        return true
    }

    suspend fun speak(text: String, onState: ((String, String) -> Unit)? = null): Boolean {
        if (text.trim().isEmpty()) return false
        if (speaking) stop()
        val token = ++sessionToken
        stateListener = onState
        val tts = ensureEngine()
        if (token != sessionToken) return false
        if (tts == null) {
            emit(TtsState.ERROR, t(R.string.aicapability_this_device_does_not_support_on_device_2))
            return false
        }
        val chunks = splitChunks(text)
        if (chunks.isEmpty()) return false
        cancelled = false
        speaking = true
        generation++
        val gen = generation
        emit(TtsState.SPEAKING, "")
        scope.launch { runQueue(tts, chunks, gen) }
        return true
    }

    suspend fun speakAll(text: String, onState: ((String, String) -> Unit)? = null): Boolean {
        if (text.trim().isEmpty()) return false
        if (speaking) stop()
        val token = ++sessionToken
        stateListener = onState
        val tts = ensureEngine()
        if (token != sessionToken) return false
        if (tts == null) {
            emit(TtsState.ERROR, t(R.string.aicapability_this_device_does_not_support_on_device_2))
            return false
        }
        val chunks = splitChunks(text)
        if (chunks.isEmpty()) return false
        cancelled = false
        speaking = true
        generation++
        val gen = generation
        emit(TtsState.SPEAKING, "")
        return runQueue(tts, chunks, gen)
    }

    fun stop() {
        val wasSpeaking = speaking
        sessionToken++
        cancelled = true
        generation++
        speaking = false
        pending?.let { p ->
            if (!p.isCompleted) p.complete(ChunkOutcome(TtsState.STOPPED, ""))
        }
        pending = null
        try {
            engine?.stop()
        } catch (e: Throwable) {
            FlowLog.w("AICapabilityService", "swallowed exception", e)
        }

        if (wasSpeaking) emit(TtsState.STOPPED, "")
    }

    fun shutdown() {
        stateListener = null
        stop()
        initToken++
        enginePromise = null
        try {
            engine?.shutdown()
        } catch (ignored: Throwable) {
            FlowLog.w("AICapabilityService", "swallowed exception", ignored)
        }

        engine = null
        engineReady = false
        scope.cancel()
    }

    companion object {
        private const val TTS_MAX_CHUNK = 180

        fun splitChunks(text: String): List<String> {
            val chunks = ArrayList<String>()
            val cleaned = text.replace("\r", "\n").trim()
            if (cleaned.isEmpty()) return chunks
            val sentences = ArrayList<String>()
            val boundaries = "。！？!?；;\n"
            var start = 0
            for (i in cleaned.indices) {
                if (boundaries.contains(cleaned[i])) {
                    val seg = cleaned.substring(start, i + 1).trim()
                    if (seg.isNotEmpty()) sentences.add(seg)
                    start = i + 1
                }
            }
            val tail = cleaned.substring(start).trim()
            if (tail.isNotEmpty()) sentences.add(tail)
            var current = ""
            for (s in sentences) {
                if (s.length > TTS_MAX_CHUNK) {
                    if (current.isNotEmpty()) {
                        chunks.add(current)
                        current = ""
                    }
                    var p = 0
                    while (p < s.length) {
                        val piece = s.substring(p, minOf(s.length, p + TTS_MAX_CHUNK))
                        if (piece.trim().isNotEmpty()) chunks.add(piece)
                        p += TTS_MAX_CHUNK
                    }
                } else if (current.length + s.length > TTS_MAX_CHUNK) {
                    chunks.add(current)
                    current = s
                } else {
                    current += s
                }
            }
            if (current.isNotEmpty()) chunks.add(current)
            return chunks
        }
    }
}

/** 本地音频文件播放器：用于播放笔记附带的音频文件（如导入的讲座录音）。 */
class AudioFilePlayer {
    private var player: MediaPlayer? = null
    private var playing = false
    private var paused = false
    private var generation = 0
    private var onState: ((String, String) -> Unit)? = null

    fun isPlaying(): Boolean = playing

    fun isPaused(): Boolean = paused

    fun currentPositionMs(): Int {
        val p = player ?: return 0
        if (!playing) return 0
        return try {
            p.currentPosition.coerceAtLeast(0)
        } catch (e: Throwable) {
            0
        }
    }

    fun durationMs(): Int {
        val p = player ?: return 0
        if (!playing) return 0
        return try {
            p.duration.coerceAtLeast(0)
        } catch (e: Throwable) {
            0
        }
    }

    fun seekTo(ms: Int): Boolean {
        val p = player ?: return false
        if (!playing) return false
        return try {
            val duration = p.duration
            val target = if (duration > 0) ms.coerceIn(0, duration) else ms.coerceAtLeast(0)
            p.seekTo(target)
            true
        } catch (e: Throwable) {
            false
        }
    }

    private fun release() {
        val p = player
        player = null
        if (p != null) {
            try {
                p.release()
            } catch (ignored: Throwable) {
                FlowLog.w("AICapabilityService", "swallowed exception", ignored)
            }

        }
    }

    fun stop() {
        generation++
        val wasPlaying = playing
        val cb = onState
        onState = null
        playing = false
        paused = false
        release()
        if (wasPlaying && cb != null) cb("stopped", "")
    }

    fun pause(): Boolean {
        val p = player ?: return false
        if (!playing || paused) return false
        return try {
            p.pause()
            paused = true
            onState?.invoke("paused", "")
            true
        } catch (e: Throwable) {
            false
        }
    }

    fun resume(): Boolean {
        val p = player ?: return false
        if (!playing || !paused) return false
        return try {
            p.start()
            paused = false
            onState?.invoke("resumed", "")
            true
        } catch (e: Throwable) {
            false
        }
    }

    fun play(uri: String, onState: (String, String) -> Unit): Boolean {
        stop()
        this.onState = onState
        val gen = generation
        paused = false
        val path = uri.removePrefix("file://")
        if (path.isEmpty()) {
            onState("error", t(R.string.aicapability_audio_file_does_not_exist))
            return false
        }
        val fail = { message: String ->
            if (gen == generation) {
                playing = false
                paused = false
                release()
                val cb = this.onState
                this.onState = null
                cb?.invoke("error", message)
            }
        }
        return try {
            val file = File(path)
            if (!file.exists() || file.length() <= 0) {
                fail(t(R.string.aicapability_audio_file_is_empty_or_expired))
                return false
            }
            val mp = MediaPlayer()
            this.player = mp
            playing = true
            mp.setDataSource(path)
            mp.setOnPreparedListener {
                if (gen != generation || player !== mp) return@setOnPreparedListener
                try {
                    it.start()
                } catch (e: Throwable) {
                    fail(t(R.string.aicapability_audio_playback_failed))
                }
            }
            mp.setOnCompletionListener {
                if (gen != generation || player !== mp) return@setOnCompletionListener
                playing = false
                paused = false
                release()
                val cb = this.onState
                this.onState = null
                cb?.invoke("completed", "")
            }
            mp.setOnErrorListener { _, _, _ ->
                if (gen == generation && player === mp) fail(t(R.string.aicapability_audio_playback_failed_the_file_may))
                true
            }
            mp.prepareAsync()
            true
        } catch (e: Throwable) {
            val msg = e.message?.takeIf { it.isNotEmpty() } ?: t(R.string.aicapability_unable_to_read_audio_file)
            fail(t(R.string.aicapability_audio_playback_failed_2) + msg)
            false
        }
    }
}
