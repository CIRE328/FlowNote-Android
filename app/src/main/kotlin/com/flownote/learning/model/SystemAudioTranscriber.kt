package com.flownote.learning.model

import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.flownote.learning.FlowNoteApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * 系统音频文件转文字回退途径（在线大模型不可用时）：
 * Android 13（API 33）及以上可通过端侧 SpeechRecognizer + EXTRA_AUDIO_SOURCE 读取本地音频文件并转写，
 * 前提是设备支持端侧语音识别且已安装对应语言模型；Android 12 或设备不支持时返回 unavailable。
 */
object SystemAudioTranscriber {
    data class Result(
        val ok: Boolean,
        val text: String,
        val error: String,
        val unavailable: Boolean = false
    )

    suspend fun transcribe(filePath: String, preferredLanguage: String = ""): Result = withContext(Dispatchers.Main) {
        if (Build.VERSION.SDK_INT < 33) {
            return@withContext Result(false, "", t("当前系统版本不支持离线音频文件转文字"), true)
        }
        val ctx = FlowNoteApp.appContext
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
                return@withContext Result(false, "", t("当前设备没有可用的系统语音识别服务"), true)
            }
            val onDeviceAvailable = try {
                SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
            } catch (e: Throwable) {
                false
            }
            if (!onDeviceAvailable) {
                return@withContext Result(false, "", t("当前设备不支持系统离线音频文件转写"), true)
            }
        } catch (e: Throwable) {
            return@withContext Result(false, "", t("当前设备没有可用的系统语音识别服务"), true)
        }
        val file = File(filePath.removePrefix("file://"))
        if (!file.exists() || file.length() <= 0) {
            return@withContext Result(false, "", t("音频文件为空或不存在"))
        }
        val recognizer = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        } catch (e: Throwable) {
            null
        } ?: return@withContext Result(false, "", t("当前设备不支持系统离线音频文件转写"), true)

        val done = CompletableDeferred<String?>()
        val collected = StringBuilder()
        var usedSegments = false
        var errorCode = -1
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}

            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                if (!usedSegments && text.isNotEmpty()) collected.append(text)
                if (!done.isCompleted) done.complete(collected.toString())
            }

            override fun onSegmentResults(segmentResults: Bundle) {
                usedSegments = true
                val text = segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                if (text.isNotEmpty()) collected.append(text)
            }

            override fun onEndOfSegmentedSession() {
                if (!done.isCompleted) done.complete(collected.toString())
            }

            override fun onError(error: Int) {
                errorCode = error
                if (!done.isCompleted) done.complete(null)
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        var pfd: ParcelFileDescriptor? = null
        return@withContext try {
            pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val primary = if (preferredLanguage == "en-US") "en-US" else "zh-CN"
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, primary)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, primary)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra("android.speech.extra.AUDIO_SOURCE", pfd)
                putExtra("android.speech.extra.AUDIO_SOURCE_CHANNEL_COUNT", 1)
                putExtra("android.speech.extra.AUDIO_SOURCE_ENCODING", AudioFormat.ENCODING_PCM_16BIT)
                putExtra("android.speech.extra.AUDIO_SOURCE_SAMPLING_RATE", 16000)
            }
            recognizer.startListening(intent)
            val text = withTimeoutOrNull(180_000L) { done.await() }
            when {
                text == null -> Result(false, "", t("系统音频转写超时"))
                text.trim().isNotEmpty() -> Result(true, text.trim(), "")
                else -> Result(
                    false, "",
                    if (errorCode >= 0) t("系统音频转写失败（错误码 {0}）", errorCode.toString())
                    else t("系统音频转写未返回文字")
                )
            }
        } catch (e: Throwable) {
            Result(false, "", e.message ?: t("系统音频转写失败"))
        } finally {
            try {
                recognizer.cancel()
            } catch (ignored: Throwable) {
            }
            try {
                recognizer.destroy()
            } catch (ignored: Throwable) {
            }
            try {
                pfd?.close()
            } catch (ignored: Throwable) {
            }
        }
    }
}
