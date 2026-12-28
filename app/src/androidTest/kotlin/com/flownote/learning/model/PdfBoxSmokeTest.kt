package com.flownote.learning.model

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PDFBox 运行时冒烟测试（配合 proguard-rules 里取消 `-keep class com.tom_roush.** { *; }`）。
 *
 * R8 收窄后最容易出问题的是反射/资源加载路径：这里在真实设备上走一遍
 * 「创建页 → 写文件 → 解析 → 抽取文本」，验证 PDFBox 的核心类没有被裁掉。
 * 构建期只能看到 `Missing class` 警告，这个用例补的是运行期证据。
 */
@RunWith(AndroidJUnit4::class)
class PdfBoxSmokeTest {

    @Test
    fun pdfboxCanCreateSaveAndParseDocument() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        PDFBoxResourceLoader.init(context)
        val file = File(context.cacheDir, "pdfbox-smoke.pdf")
        try {
            val doc = PDDocument()
            doc.addPage(PDPage())
            doc.save(file)
            doc.close()

            PDDocument.load(file).use { loaded ->
                assertEquals("解析后的页数应与写入一致", 1, loaded.numberOfPages)
                // 走一遍文本抽取，覆盖 PDFTextStripper 及其依赖的字体/解析类
                val text = PDFTextStripper().getText(loaded)
                assertNotNull("文本抽取结果不应为 null", text)
            }
        } finally {
            file.delete()
        }
    }
}