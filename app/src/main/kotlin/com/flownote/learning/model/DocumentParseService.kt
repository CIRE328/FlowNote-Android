package com.flownote.learning.model

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

data class DocumentParseResult(
    val success: Boolean,
    val text: String,
    val kind: String,
    val message: String,
    val ocrUsed: Boolean
)

private data class SlideFile(val name: String, val num: Int)

object DocumentParseService {
    private const val MAX_OCR_PAGES = 12
    private const val MAX_TEXT_PAGES = 300
    private const val MAX_XML_BYTES = 20 * 1024 * 1024

    suspend fun parse(sandboxPath: String, suffix: String): DocumentParseResult = withContext(Dispatchers.IO) {
        when (suffix) {
            "pdf" -> parsePdf(sandboxPath)
            "docx" -> parseOoxml(sandboxPath, "word/document.xml", "w:t", "docx")
            "pptx" -> parsePptxSlides(sandboxPath)
            else -> DocumentParseResult(false, "", suffix, t("暂不支持的文档格式：") + suffix, false)
        }
    }

    private suspend fun parsePdf(path: String): DocumentParseResult {
        val file = File(path)
        if (!file.exists()) {
            return DocumentParseResult(false, "", "pdf", t("PDF 解析失败（") + t("文件读取失败") + "）", false)
        }
        var doc: PDDocument? = null
        try {
            doc = try {
                PDDocument.load(file)
            } catch (e: InvalidPasswordException) {
                return DocumentParseResult(false, "", "pdf", t("PDF 解析失败（") + t("密码错误") + "）", false)
            } catch (e: Exception) {
                val msg = e.message ?: ""
                val reason = if (msg.contains("password", true) || msg.contains("encrypt", true)) t("密码错误") else t("格式错误")
                return DocumentParseResult(false, "", "pdf", t("PDF 解析失败（") + reason + "）", false)
            }
            val count = doc.numberOfPages
            val textPageCount = Math.min(count, MAX_TEXT_PAGES)
            val text = StringBuilder()
            var failedPages = 0
            for (i in 1..textPageCount) {
                try {
                    val stripper = PDFTextStripper()
                    stripper.startPage = i
                    stripper.endPage = i
                    val pageText = stripper.getText(doc)
                    if (pageText != null) text.append(pageText)
                    text.append("\n")
                } catch (pageError: Exception) {
                    failedPages++
                }
            }
            if (text.toString().trim().isNotEmpty()) {
                var body: String = text.toString().trim()
                if (count > textPageCount) {
                    body += t("\n…（共 ") + count.toString() + t(" 页，仅解析前 ") + textPageCount.toString() + t(" 页）")
                }
                var message = t("PDF 解析成功（") + textPageCount.toString() + t(" 页")
                if (count > textPageCount) {
                    message += t("，共 ") + count.toString() + t(" 页仅解析前 ") + textPageCount.toString() + t(" 页")
                }
                if (failedPages > 0) message += "，" + failedPages.toString() + t(" 页提取失败已跳过")
                message += "）"
                return DocumentParseResult(true, body, "pdf", message, false)
            }
            // 文字层为空：判定为扫描件/图片型 PDF，逐页渲染后走端侧 OCR
            doc.close()
            doc = null
            return ocrPdfPages(path, count)
        } catch (e: Exception) {
            return DocumentParseResult(false, "", "pdf", t("PDF 解析异常：") + (e.message ?: ""), false)
        } finally {
            try {
                doc?.close()
            } catch (ignored: Exception) {
            }
        }
    }

    private suspend fun ocrPdfPages(path: String, pageCount: Int): DocumentParseResult {
        val limit = Math.min(pageCount, MAX_OCR_PAGES)
        val ocrText = StringBuilder()
        var okPages = 0
        var failedPages = 0
        var ocrUnavailable = false
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            pfd = ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            for (i in 0 until limit) {
                var page: PdfRenderer.Page? = null
                var bmp: Bitmap? = null
                try {
                    page = renderer.openPage(i)
                    val scale = 2
                    bmp = Bitmap.createBitmap(page.width * scale, page.height * scale, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val recognized = AICapabilityService.recognizeBitmap(bmp)
                    if (!recognized.success) {
                        failedPages++
                        if (!AICapabilityService.isOcrAvailable() && !LLMConfigService.ready(LLMConfigService.load())) {
                            ocrUnavailable = true
                            break
                        }
                    } else if (recognized.text.trim().isNotEmpty()) {
                        okPages++
                        ocrText.append(recognized.text.trim()).append("\n")
                    } else {
                        okPages++
                    }
                } catch (e: Exception) {
                    failedPages++
                } finally {
                    try {
                        page?.close()
                    } catch (ignored: Exception) {
                    }
                    try {
                        bmp?.recycle()
                    } catch (ignored: Exception) {
                    }
                }
            }
        } catch (e: Exception) {
            // 渲染器初始化失败
        } finally {
            try {
                renderer?.close()
            } catch (ignored: Exception) {
            }
            try {
                pfd?.close()
            } catch (ignored: Exception) {
            }
        }
        if (ocrText.toString().trim().isNotEmpty()) {
            var body: String = ocrText.toString().trim()
            val msg = t("PDF 无文字层，已自动 OCR 识别（") + okPages.toString() + t(" 页") +
                (if (failedPages > 0) t("，") + failedPages.toString() + t(" 页失败已跳过") else "") +
                (if (pageCount > limit) t("，仅前 ") + limit.toString() + t(" 页") else "") + "）"
            if (pageCount > limit) {
                body += t("\n…（共 ") + pageCount.toString() + t(" 页，仅识别前 ") + limit.toString() + t(" 页）")
            }
            return DocumentParseResult(true, body, "pdf", msg, true)
        }
        val failMsg = if (ocrUnavailable) {
            t("该 PDF 为扫描件/图片型，当前设备端侧 OCR 不可用，未能识别出文字")
        } else {
            t("该 PDF 为扫描件/图片型，端侧 OCR 未识别出文字（可能页面模糊或无文字）")
        }
        return DocumentParseResult(false, "", "pdf", failMsg, true)
    }

    private fun readZipEntry(path: String, entryName: String): String? {
        return try {
            ZipInputStream(File(path).inputStream().buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name == entryName) {
                        val content = readLimited(zis)
                        return content
                    }
                    entry = zis.nextEntry
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun readLimited(input: InputStream): String? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_XML_BYTES) return null
            out.write(buf, 0, n)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private suspend fun parseOoxml(path: String, entry: String, tag: String, kind: String): DocumentParseResult {
        return try {
            val xml = readZipEntry(path, entry)
                ?: return DocumentParseResult(false, "", kind, t("文档正文过大，暂不支持解析"), false)
            val text = extractParagraphs(xml, "w:p", tag)
            if (text.trim().isEmpty()) {
                return DocumentParseResult(false, "", kind, t("未解析到正文文字（可能为纯图片/扫描件）"), false)
            }
            DocumentParseResult(true, text, kind, kind + t(" 解析成功"), false)
        } catch (e: Exception) {
            DocumentParseResult(false, "", kind, kind + t(" 解析异常：") + (e.message ?: ""), false)
        }
    }

    private suspend fun parsePptxSlides(path: String): DocumentParseResult {
        return try {
            val slides = ArrayList<SlideFile>()
            ZipInputStream(File(path).inputStream().buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (!entry.isDirectory && name.startsWith("ppt/slides/") && name.endsWith(".xml")) {
                        val base = name.substringAfterLast('/')
                        if (base.startsWith("slide")) {
                            val num = base.removePrefix("slide").removeSuffix(".xml").toIntOrNull()
                            if (num != null) slides.add(SlideFile(name, num))
                        }
                    }
                    entry = zis.nextEntry
                }
            }
            slides.sortBy { it.num }
            val text = StringBuilder()
            var found = 0
            for (slide in slides) {
                val xml = readZipEntry(path, slide.name) ?: continue
                text.append(extractParagraphs(xml, "a:p", "a:t"))
                text.append("\n")
                found++
            }
            if (text.trim().isEmpty()) {
                return DocumentParseResult(false, "", "pptx", t("未解析到正文文字（可能为纯图片幻灯片）"), false)
            }
            DocumentParseResult(true, text.toString(), "pptx", t("PPT 解析成功（") + found.toString() + t(" 页）"), false)
        } catch (e: Exception) {
            DocumentParseResult(false, "", "pptx", t("PPT 解析异常：") + (e.message ?: ""), false)
        }
    }

    private fun extractParagraphs(xml: String, paragraphTag: String, textTag: String): String {
        val segments = xml.split("</$paragraphTag>")
        val lines = ArrayList<String>()
        for (segment in segments) {
            val line = extractTags(segment, textTag).trim()
            if (line.isNotEmpty()) lines.add(line)
        }
        return lines.joinToString("\n")
    }

    private fun extractTags(xml: String, tag: String): String {
        val pattern = Regex("<" + Regex.escape(tag) + "[^>]*>([^<]*)</" + Regex.escape(tag) + ">")
        val sb = StringBuilder()
        for (m in pattern.findAll(xml)) sb.append(m.groupValues[1])
        return sb.toString().replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&apos;", "'").replace("&amp;", "&")
    }
}
