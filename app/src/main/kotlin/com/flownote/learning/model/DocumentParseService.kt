package com.flownote.learning.model

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.flownote.learning.R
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
    val message: String
)

private data class SlideFile(val name: String, val num: Int)

object DocumentParseService {
    private const val MAX_OCR_PAGES = 12
    private const val MAX_TEXT_PAGES = 300
    private const val MAX_XML_BYTES = 20 * 1024 * 1024

    /**
     * 解析入口的文件大小上限：64 MB。
     *
     * 取值依据：外部导入已在 DeviceService 侧按 32 MB 封顶，这里留出一倍余量作为纵深防御，
     * 只拦截「绕过导入流程或历史遗留」的超大沙箱文件，避免 PDDocument.load / ZIP 解压一次性吃满内存。
     */
    private const val MAX_PARSE_FILE_BYTES = 64L * 1024 * 1024

    /** pptx 幻灯片解析上限：与 MAX_TEXT_PAGES 对齐，避免构造海量 slide 的压缩包拖垮解析。 */
    private const val MAX_SLIDES = 300

    /** 扫描件渲染放大倍数：页面较小时沿用原有的 2 倍放大，保证 OCR 清晰度。 */
    private const val OCR_RENDER_SCALE = 2

    /**
     * 扫描件单页渲染的像素上限（长边）：与 AICapabilityService.MAX_OCR_DIMENSION（2048）保持一致。
     *
     * 取值依据：端侧 OCR 对长边超过 2048 的输入不再提升识别率，而 ARGB_8888 Bitmap 的内存占用
     * 与像素数成正比（2048×2048×4 B ≈ 16 MB）；原先固定 2 倍缩放遇到 300dpi 的大幅面页面会
     * 申请数百 MB 直接 OOM，因此改为按本上限反推缩放比例。
     */
    private const val MAX_RENDER_DIMENSION = 2048

    suspend fun parse(sandboxPath: String, suffix: String): DocumentParseResult = withContext(Dispatchers.IO) {
        val parseFile = File(sandboxPath)
        if (parseFile.exists() && parseFile.length() > MAX_PARSE_FILE_BYTES) {
            return@withContext DocumentParseResult(false, "", suffix, t(R.string.documentparse_document_body_too_large_parsing_not))
        }
        when (suffix) {
            "pdf" -> parsePdf(sandboxPath)
            "docx" -> parseOoxml(sandboxPath, "word/document.xml", "w:t", "docx")
            "pptx" -> parsePptxSlides(sandboxPath)
            else -> DocumentParseResult(false, "", suffix, t(R.string.documentparse_unsupported_document_format) + suffix)
        }
    }

    private suspend fun parsePdf(path: String): DocumentParseResult {
        val file = File(path)
        if (!file.exists()) {
            val prefix = t(R.string.documentparse_pdf_parsing_failed)
            return DocumentParseResult(false, "", "pdf", prefix + t(R.string.documentparse_file_read_failed) + closingPunctuationFor(prefix))
        }
        var doc: PDDocument? = null
        try {
            doc = try {
                PDDocument.load(file)
            } catch (e: InvalidPasswordException) {
                val prefix = t(R.string.documentparse_pdf_parsing_failed)
                return DocumentParseResult(false, "", "pdf", prefix + t(R.string.documentparse_wrong_password) + closingPunctuationFor(prefix))
            } catch (e: Exception) {
                val msg = e.message ?: ""
                val reason = if (msg.contains("password", true) || msg.contains("encrypt", true)) t(R.string.documentparse_wrong_password) else t(R.string.documentparse_format_error)
                val prefix = t(R.string.documentparse_pdf_parsing_failed)
                return DocumentParseResult(false, "", "pdf", prefix + reason + closingPunctuationFor(prefix))
            }
            val count = doc.numberOfPages
            val textPageCount = minOf(count, MAX_TEXT_PAGES)
            var failedPages = 0
            val text = buildString {
                for (i in 1..textPageCount) {
                    try {
                        val stripper = PDFTextStripper()
                        stripper.startPage = i
                        stripper.endPage = i
                        val pageText = stripper.getText(doc)
                        if (pageText != null) append(pageText)
                        append("\n")
                    } catch (pageError: Exception) {
                        failedPages++
                    }
                }
            }
            if (text.trim().isNotEmpty()) {
                var body: String = text.trim()
                if (count > textPageCount) {
                    body += t(R.string.documentparse_total) + count.toString() + t(R.string.documentparse_pages_only_first) + textPageCount.toString() + t(R.string.documentparse_pages_parsed)
                }
                var message = t(R.string.documentparse_pdf_parsed_successfully) + textPageCount.toString() + t(R.string.documentparse_pages)
                if (count > textPageCount) {
                    message += t(R.string.documentparse_total_2) + count.toString() + t(R.string.documentparse_pages_only_first_2) + textPageCount.toString() + t(R.string.documentparse_pages)
                }
                if (failedPages > 0) message += t(R.string.punct_comma) + failedPages.toString() + t(R.string.documentparse_pages_failed_pages_skipped)
                message += closingPunctuationFor(message)
                return DocumentParseResult(true, body, "pdf", message)
            }
            // 文字层为空：判定为扫描件/图片型 PDF，逐页渲染后走端侧 OCR
            doc.close()
            doc = null
            return ocrPdfPages(path, count)
        } catch (e: Exception) {
            return DocumentParseResult(false, "", "pdf", t(R.string.documentparse_pdf_parsing_error) + (e.message ?: ""))
        } finally {
            try {
                doc?.close()
            } catch (ignored: Exception) {
                FlowLog.w("DocumentParseService", "swallowed exception", ignored)
            }

        }
    }

    private suspend fun ocrPdfPages(path: String, pageCount: Int): DocumentParseResult {
        val limit = minOf(pageCount, MAX_OCR_PAGES)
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
                    // 渲染前校验页尺寸：异常页（0 或负值）直接按失败页处理，避免 createBitmap 抛异常
                    val pageWidth = page.width
                    val pageHeight = page.height
                    if (pageWidth <= 0 || pageHeight <= 0) throw IllegalStateException("invalid_page_size")
                    val maxSide = maxOf(pageWidth, pageHeight)
                    // 小页面沿用 OCR_RENDER_SCALE 倍放大；大页面按像素上限反推缩放比例，保证长边不超过 MAX_RENDER_DIMENSION
                    val scale = if (maxSide.toLong() * OCR_RENDER_SCALE <= MAX_RENDER_DIMENSION.toLong()) {
                        OCR_RENDER_SCALE.toDouble()
                    } else {
                        MAX_RENDER_DIMENSION.toDouble() / maxSide.toDouble()
                    }
                    val targetWidth = (pageWidth * scale).toInt().coerceAtLeast(1)
                    val targetHeight = (pageHeight * scale).toInt().coerceAtLeast(1)
                    val rendered = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                    bmp = rendered
                    rendered.eraseColor(Color.WHITE)
                    page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val recognized = AICapabilityService.recognizeBitmap(rendered)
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
                } catch (e: OutOfMemoryError) {
                    // 页面尺寸异常导致的超大分配：按失败页处理，finally 中释放已创建的 Bitmap
                    failedPages++
                    FlowLog.w("DocumentParseService", "render page out of memory", e)
                } catch (e: Exception) {
                    failedPages++
                } finally {
                    try {
                        page?.close()
                    } catch (ignored: Exception) {
                        FlowLog.w("DocumentParseService", "swallowed exception", ignored)
                    }

                    try {
                        bmp?.recycle()
                    } catch (ignored: Exception) {
                        FlowLog.w("DocumentParseService", "swallowed exception", ignored)
                    }

                }
            }
        } catch (e: Exception) {
            // 渲染器初始化失败
            FlowLog.w("DocumentParseService", "renderer init failed", e)
        } finally {
            try {
                renderer?.close()
            } catch (ignored: Exception) {
                FlowLog.w("DocumentParseService", "swallowed exception", ignored)
            }

            try {
                pfd?.close()
            } catch (ignored: Exception) {
                FlowLog.w("DocumentParseService", "swallowed exception", ignored)
            }

        }
        if (ocrText.toString().trim().isNotEmpty()) {
            var body: String = ocrText.toString().trim()
            val baseMsg = t(R.string.documentparse_pdf_has_no_text_layer_automatically) + okPages.toString() + t(R.string.documentparse_pages) +
                (if (failedPages > 0) t(R.string.documentparse_kd01594) + failedPages.toString() + t(R.string.documentparse_failed_page_s_skipped) else "") +
                (if (pageCount > limit) t(R.string.documentparse_first) + limit.toString() + t(R.string.documentparse_pages) else "")
            val msg = baseMsg + closingPunctuationFor(baseMsg)
            if (pageCount > limit) {
                body += t(R.string.documentparse_total) + pageCount.toString() + t(R.string.documentparse_pages_only_first_3) + limit.toString() + t(R.string.documentparse_pages_parsed)
            }
            return DocumentParseResult(true, body, "pdf", msg)
        }
        val failMsg = if (ocrUnavailable) {
            t(R.string.documentparse_this_pdf_is_scanned_image_based_on)
        } else {
            t(R.string.documentparse_this_pdf_is_scanned_image_based_on_2)
        }
        return DocumentParseResult(false, "", "pdf", failMsg)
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
                ?: return DocumentParseResult(false, "", kind, t(R.string.documentparse_document_body_too_large_parsing_not))
            val text = extractParagraphs(xml, "w:p", tag)
            if (text.trim().isEmpty()) {
                return DocumentParseResult(false, "", kind, t(R.string.documentparse_no_body_text_parsed_may_be_pure_images))
            }
            DocumentParseResult(true, text, kind, kind + t(R.string.documentparse_parsed_successfully))
        } catch (e: Exception) {
            DocumentParseResult(false, "", kind, kind + t(R.string.documentparse_parsing_error) + (e.message ?: ""))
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
            var found = 0
            val text = buildString {
                // 只解析前 MAX_SLIDES 张，其余跳过（与 PDF 的 MAX_TEXT_PAGES 口径一致）
                for (slide in slides.take(MAX_SLIDES)) {
                    val xml = readZipEntry(path, slide.name) ?: continue
                    append(extractParagraphs(xml, "a:p", "a:t"))
                    append("\n")
                    found++
                }
            }
            if (text.trim().isEmpty()) {
                return DocumentParseResult(false, "", "pptx", t(R.string.documentparse_no_body_text_parsed_may_be_pure_image))
            }
            DocumentParseResult(true, text, "pptx", t(R.string.documentparse_ppt_parsed_successfully) + found.toString() + t(R.string.documentparse_pages_parsed))
        } catch (e: Exception) {
            DocumentParseResult(false, "", "pptx", t(R.string.documentparse_ppt_parsing_error) + (e.message ?: ""))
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
        return buildString {
            for (m in pattern.findAll(xml)) append(m.groupValues[1])
        }.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&apos;", "'").replace("&amp;", "&")
    }
}
