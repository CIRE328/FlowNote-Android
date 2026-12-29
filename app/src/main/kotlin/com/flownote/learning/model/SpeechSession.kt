package com.flownote.learning.model

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.flownote.learning.FlowNoteApp
import com.flownote.learning.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds

/** 按语言查询到的系统语音识别可用性（API 33+ 通过 checkRecognitionSupport 获取）。 */
data class SpeechLanguageAvailability(
    val checked: Boolean,
    val onDeviceInstalled: Boolean,
    val onDeviceSupported: Boolean,
    val onDevicePending: Boolean,
    val onlineSupported: Boolean
) {
    /** 端侧未安装但系统支持（可下载离线包）。 */
    val needsOnDeviceDownload: Boolean get() = onDeviceSupported && !onDeviceInstalled

    companion object {
        fun unchecked(): SpeechLanguageAvailability = SpeechLanguageAvailability(
            checked = false, onDeviceInstalled = false, onDeviceSupported = false,
            onDevicePending = false, onlineSupported = false
        )
    }
}

/**
 * 实时语音转写会话（仅本地系统 SpeechRecognizer，不自动切换云端录音）：
 * 优先端侧离线识别（API 31+ createOnDeviceSpeechRecognizer），不可用时回退系统识别服务；
 * 支持任意 BCP-47 语言 tag，启动前用 checkRecognitionSupport 查询端侧安装/可下载/在线支持状态；
 * 采集期间配合 microphone 类型前台服务保持后台持续识别。
 */
class SpeechSession {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var recognizer: SpeechRecognizer? = null
    private val collected = StringBuilder()
    private var partial: String = ""
    private var updater: (String) -> Unit = {}
    private var errorHandler: ((String) -> Unit)? = null
    @Volatile
    private var stopping = false
    @Volatile
    private var paused = false
    @Volatile
    private var active = false
    private var language: String = ""
    private var startToken = 0
    private var rotateRunnable: Runnable? = null
    private var restartRunnable: Runnable? = null
    private var stopDeferred: CompletableDeferred<Unit>? = null
    private var usingOnDevice = false
    private var systemFallbackTried = false

    fun isActive(): Boolean = active && !stopping

    fun isPaused(): Boolean = paused

    /** 本次会话是否退回到了系统识别服务（非端侧离线识别）。 */
    fun usedSystemFallback(): Boolean = systemFallbackTried && !usingOnDevice

    companion object {
        /**
         * 启动前按语言查询系统识别可用性：
         * - API 33+ 使用 SpeechRecognizer.checkRecognitionSupport 获取端侧已安装 / 可下载（pending/supported）/ 在线支持；
         * - API < 33 或查询失败/超时返回 unchecked()，调用方保持既有启动与错误回退逻辑。
         * 不区分界面语言，任意 BCP-47 tag 都可查询。
         */
        suspend fun checkLanguageAvailability(language: String): SpeechLanguageAvailability {
            if (Build.VERSION.SDK_INT < 33) return SpeechLanguageAvailability.unchecked()
            val ctx = FlowNoteApp.appContext
            if (!SpeechRecognizer.isRecognitionAvailable(ctx)) return SpeechLanguageAvailability.unchecked()
            val target = normalizeLanguage(language).ifEmpty { currentLanguage() }
            return withContext(Dispatchers.Main) {
                withTimeoutOrNull(2200) {
                    suspendCancellableCoroutine { cont ->
                        var recognizer: SpeechRecognizer? = null
                        var finished = false
                        fun finish(result: SpeechLanguageAvailability) {
                            if (finished) return
                            finished = true
                            try {
                                recognizer?.destroy()
                            } catch (_: Throwable) {
                                // 释放失败不影响识别结果回调
                            }
                            if (cont.isActive) cont.resume(result)
                        }
                        try {
                            val r = SpeechRecognizer.createSpeechRecognizer(ctx)
                            recognizer = r
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE, target)
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, target)
                                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                            }
                            r.checkRecognitionSupport(
                                intent,
                                Executor { it.run() },
                                object : RecognitionSupportCallback {
                                    override fun onSupportResult(support: RecognitionSupport) {
                                        val installed = matchesLanguage(support.installedOnDeviceLanguages, target)
                                        val supported = matchesLanguage(support.supportedOnDeviceLanguages, target)
                                        val pending = matchesLanguage(support.pendingOnDeviceLanguages, target)
                                        val online = matchesLanguage(support.onlineLanguages, target)
                                        finish(
                                            SpeechLanguageAvailability(
                                                checked = true,
                                                onDeviceInstalled = installed,
                                                onDeviceSupported = supported || pending || installed,
                                                onDevicePending = pending,
                                                onlineSupported = online
                                            )
                                        )
                                    }

                                    override fun onError(error: Int) {
                                        finish(SpeechLanguageAvailability.unchecked())
                                    }
                                }
                            )
                            cont.invokeOnCancellation {
                                try {
                                    recognizer?.destroy()
                                } catch (_: Throwable) {
                                    // 取消失败不影响协程退出
                                }
                            }
                        } catch (e: Throwable) {
                            FlowLog.w("SpeechSession", "checkRecognitionSupport failed", e)
                            finish(SpeechLanguageAvailability.unchecked())
                        }
                    }
                } ?: SpeechLanguageAvailability.unchecked()
            }
        }

        /** 语言列表匹配：精确 tag 优先，其次同语言族且任一方缺地区（避免 zh-CN 误匹配 zh-TW）。 */
        private fun matchesLanguage(tags: List<String>?, target: String): Boolean {
            if (tags.isNullOrEmpty()) return false
            val normTarget = normalizeLanguage(target).ifEmpty { currentLanguage() }
            val targetLocale = Locale.forLanguageTag(normTarget)
            for (raw in tags) {
                val tag = normalizeLanguage(raw)
                if (tag.isEmpty()) continue
                if (tag == normTarget) return true
                val locale = Locale.forLanguageTag(tag)
                if (locale.language != targetLocale.language) continue
                if (targetLocale.country.isEmpty() || locale.country.isEmpty() || targetLocale.country == locale.country) return true
            }
            return false
        }
    }

    private fun currentText(): String = collected.toString() + partial

    private fun clearTimers() {
        rotateRunnable?.let { mainHandler.removeCallbacks(it) }
        rotateRunnable = null
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable = null
    }

    private fun scheduleRotate() {
        rotateRunnable?.let { mainHandler.removeCallbacks(it) }
        if (stopping || paused || recognizer == null) return
        val r = Runnable {
            if (!stopping && !paused && active && recognizer != null) {
                try {
                    recognizer?.stopListening()
                } catch (ignored: Throwable) {
                    FlowLog.w("SpeechSession", "swallowed exception", ignored)
                }

            }
        }
        rotateRunnable = r
        mainHandler.postDelayed(r, 55000)
    }

    private fun scheduleRestart(delayMs: Long = 180) {
        if (stopping || paused || !active || recognizer == null) return
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { startListeningAgain() }
        restartRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun startListeningAgain() {
        if (stopping || paused || !active) return
        val r = recognizer ?: return
        try {
            r.startListening(buildIntent(preferOffline = usingOnDevice, lang = language))
            scheduleRotate()
        } catch (e: Throwable) {
            notifyError(t(R.string.speech_failed_to_resume_speech_recognition))
        }
    }

    private fun buildIntent(preferOffline: Boolean = true, lang: String = language): Intent {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, FlowNoteApp.appContext.packageName)
        return intent
    }

    private fun createRecognizer(preferOnDevice: Boolean): SpeechRecognizer? {
        val ctx = FlowNoteApp.appContext
        return try {
            if (!SpeechRecognizer.isRecognitionAvailable(ctx)) return null
            if (preferOnDevice) {
                try {
                    val onDeviceAvailable = Build.VERSION.SDK_INT < 33 || SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
                    if (onDeviceAvailable) {
                        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                        usingOnDevice = true
                        return r
                    }
                } catch (e: Throwable) {
                    // 端侧模型不可用：回退系统识别服务
                    FlowLog.w("SpeechSession", "on-device model unavailable", e)
                }
            }
            usingOnDevice = false
            if (preferOnDevice) systemFallbackTried = true
            SpeechRecognizer.createSpeechRecognizer(ctx)
        } catch (e: Throwable) {
            null
        }
    }

    private fun makeListener(): RecognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onPartialResults(partialResults: Bundle?) {
            if (stopping || paused) return
            val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = list?.firstOrNull() ?: return
            partial = text
            updater(currentText())
        }

        override fun onResults(results: Bundle?) {
            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = list?.firstOrNull() ?: ""
            if (text.isNotEmpty()) {
                collected.append(text)
            } else if (partial.isNotEmpty()) {
                collected.append(partial)
            }
            val hadPartial = partial
            partial = ""
            if (!stopping) updater(collected.toString())
            stopDeferred?.let { if (!it.isCompleted) it.complete(Unit) }
            if (!stopping && !paused && active) {
                // 空结果时稍微延长重启间隔，减少无意义的开始提示音频率。
                if (text.isEmpty() && hadPartial.isEmpty()) scheduleRestart(420) else scheduleRestart()
            }
        }

        override fun onError(error: Int) {
            stopDeferred?.let { if (!it.isCompleted) it.complete(Unit) }
            if (stopping || paused) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    if (partial.isNotEmpty()) {
                        collected.append(partial)
                        partial = ""
                        updater(collected.toString())
                    }
                    scheduleRestart(360)
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> scheduleRestart(450)
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> {
                    val token = startToken
                    scope.launch { degradeEngine(token, error) }
                }
                else -> {
                    notifyError(t(R.string.speech_speech_recognition_error) + error.toString() + t(R.string.speech_k316e79) + errorMessage(error))
                }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    /**
     * 当前识别引擎无法继续（语言不可用/网络/服务端错误）时：
     * 若正在使用端侧识别，先用系统默认识别服务重试一次；仍失败直接报错并结束，不自动切云端录音。
     */
    private suspend fun degradeEngine(token: Int, error: Int) {
        if (stopping || token != startToken) return
        if (partial.isNotEmpty()) {
            collected.append(partial)
            partial = ""
            updater(collected.toString())
        }
        if (usingOnDevice && !systemFallbackTried) {
            systemFallbackTried = true
            if (retryWithSystemRecognizer(token)) return
        }
        notifyError(degradeErrorMessage(error))
    }

    private fun degradeErrorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            t(R.string.speech_system_speech_recognition_network_error)
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            t(R.string.speech_local_speech_recognition_does_not)
        else -> t(R.string.speech_system_speech_service_is_temporarily)
    }

    private fun retryWithSystemRecognizer(token: Int): Boolean {
        if (stopping || !active || token != startToken) return false
        cleanupEngine(stopService = false)
        val r = createRecognizer(preferOnDevice = false) ?: return false
        recognizer = r
        try {
            r.setRecognitionListener(makeListener())
            active = true
            r.startListening(buildIntent(preferOffline = false, lang = language))
        } catch (e: Throwable) {
            cleanupEngine(stopService = false)
            return false
        }
        scheduleRotate()
        return true
    }

    private fun errorMessage(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> t(R.string.speech_audio_error)
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> t(R.string.speech_microphone_permission_denied)
        SpeechRecognizer.ERROR_CLIENT -> t(R.string.speech_client_error)
        SpeechRecognizer.ERROR_SERVER -> t(R.string.speech_server_error)
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> t(R.string.speech_language_not_supported)
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> t(R.string.speech_language_unavailable)
        else -> t(R.string.speech_error_code) + code.toString()
    }

    private fun notifyError(message: String) {
        cleanupEngine(stopService = true)
        val handler = errorHandler
        errorHandler = null
        handler?.invoke(message)
    }

    private fun cleanupEngine(stopService: Boolean) {
        clearTimers()
        active = false
        stopDeferred?.let { if (!it.isCompleted) it.complete(Unit) }
        stopDeferred = null
        val r = recognizer
        recognizer = null
        if (r != null) {
            try {
                r.cancel()
            } catch (ignored: Throwable) {
                FlowLog.w("SpeechSession", "swallowed exception", ignored)
            }

            try {
                r.destroy()
            } catch (ignored: Throwable) {
                FlowLog.w("SpeechSession", "swallowed exception", ignored)
            }

        }
        if (stopService) {
            try {
                VoiceCaptureService.stop(FlowNoteApp.appContext)
            } catch (ignored: Throwable) {
                FlowLog.w("SpeechSession", "swallowed exception", ignored)
            }

        }
    }

    suspend fun start(
        language: String = "",
        onUpdate: (String) -> Unit,
        onError: ((String) -> Unit)? = null
    ): Boolean = withContext(Dispatchers.Main) {
        startToken++
        cleanupEngine(stopService = false)
        usingOnDevice = false
        systemFallbackTried = false
        paused = false
        val resolvedLanguage = normalizeLanguage(language).ifEmpty { currentLanguage() }
        this@SpeechSession.language = resolvedLanguage
        collected.setLength(0)
        partial = ""
        updater = onUpdate
        errorHandler = onError
        stopping = false
        val r = createRecognizer(preferOnDevice = true)
        if (r != null) {
            recognizer = r
            r.setRecognitionListener(makeListener())
            active = true
            try {
                r.startListening(buildIntent(preferOffline = usingOnDevice, lang = resolvedLanguage))
                scheduleRotate()
                VoiceCaptureService.startRealtime(FlowNoteApp.appContext)
                return@withContext true
            } catch (e: Throwable) {
                cleanupEngine(stopService = false)
            }
        }
        false
    }

    /** 暂停本次实时转写：保留已识别文本，可继续。 */
    suspend fun pause(): Boolean = withContext(Dispatchers.Main) {
        if (!active || stopping || paused) return@withContext false
        paused = true
        clearTimers()
        val r = recognizer
        if (r != null) {
            try {
                r.stopListening()
            } catch (ignored: Throwable) {
                FlowLog.w("SpeechSession", "swallowed exception", ignored)
            }

        }
        true
    }

    /** 从暂停处继续实时转写。 */
    suspend fun resume(): Boolean = withContext(Dispatchers.Main) {
        if (!active || stopping || !paused) return@withContext false
        val r = recognizer ?: return@withContext false
        try {
            r.startListening(buildIntent(preferOffline = usingOnDevice, lang = language))
            paused = false
            scheduleRotate()
            true
        } catch (e: Throwable) {
            false
        }
    }

    suspend fun stop(): String = withContext(Dispatchers.Main) {
        if (stopping) return@withContext currentText()
        startToken++
        stopping = true
        paused = false
        clearTimers()
        val r = recognizer
        if (r != null) {
            val deferred = CompletableDeferred<Unit>()
            stopDeferred = deferred
            try {
                r.stopListening()
            } catch (ignored: Throwable) {
                FlowLog.w("SpeechSession", "swallowed exception", ignored)
            }

            withTimeoutOrNull(1600.milliseconds) { deferred.await() }
            try {
                r.destroy()
            } catch (ignored: Throwable) {
                FlowLog.w("SpeechSession", "swallowed exception", ignored)
            }

        }
        recognizer = null
        active = false
        errorHandler = null
        VoiceCaptureService.stop(FlowNoteApp.appContext)
        currentText()
    }

    suspend fun cancel(): String = withContext(Dispatchers.Main) {
        startToken++
        stopping = true
        paused = false
        cleanupEngine(stopService = true)
        partial = ""
        errorHandler = null
        collected.toString()
    }
}
