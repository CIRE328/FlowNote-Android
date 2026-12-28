package com.flownote.learning.model

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ML Kit 端侧 OCR 冒烟测试（配合 proguard-rules 里取消 `-keep class com.google.mlkit.** { *; }`）。
 *
 * 用 Canvas 画一张带文字的图交给真实 OCR 管线，验证 R8 收窄后模型加载、native 调用与
 * 文字识别仍可用。构建期的 `Missing class` 警告只能证明静态可达性，这个用例补运行期证据。
 */
@RunWith(AndroidJUnit4::class)
class MlKitOcrSmokeTest {

    @Test
    fun bundledOcrRecognizesRenderedText() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(900, 260, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 80f
            isAntiAlias = true
            isFakeBoldText = true
        }
        canvas.drawText("FLOWNOTE 123", 40f, 150f, paint)

        val file = File(context.cacheDir, "mlkit-ocr-smoke.png")
        try {
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bitmap.recycle()

            val result = AICapabilityService.recognizeImage(Uri.fromFile(file).toString())
            assertTrue(
                "端侧 OCR 应识别出文字，实际 success=${result.success} text=${result.text} message=${result.message}",
                result.success && result.text.isNotBlank()
            )
        } finally {
            if (file.exists()) file.delete()
        }
    }
}