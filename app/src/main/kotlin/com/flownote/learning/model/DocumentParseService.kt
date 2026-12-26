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

    suspend fun parse(sandboxPath: String, suffix: String): DocumentParseResult = withContext(Dispatchers.IO) {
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
            return DocumentParseResult(false, "", "pdf", t(R.string.documentparse_pdf_parsing_failed) + t(R.string.documentparse_file_read_failed) + "）")
        }
        var doc: PDDocument? = null
        try {
            doc = try {
                PDDocument.load(file)
            } catch (e: InvalidPasswordException) {
                return DocumentParseResult(false, "", "pdf", t(R.string.documentparse_pdf_parsing_failed) + t(R.string.documentparse_wrong_password) + "）")
            } catch (e: Exception) {
                val msg = e.message ?: ""
                val reason = if (msg.contains("password", true) || msg.contains("encrypt", true)) t(R.string.documentparse_wrong_password) else t(R.string.documentparse_format_error)
                return DocumentParseResult(false, "", "pdf", t(R.string.documentparse_pdf_parsing_failed) + reason + "）")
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
                if (failedPages > 0) message += "，" + failedPages.toString() + t(R.string.documentparse_pages_failed_pages_skipped)
                message += "）"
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
            val msg = t(R.string.documentparse_pdf_has_no_text_layer_automatically) + okPages.toString() + t(R.string.documentparse_pages) +
                (if (failedPages > 0) t(R.string.documentparse_kd01594) + failedPages.toString() + t(R.string.documentparse_failed_page_s_skipped) else "") +
                (if (pageCount > limit) t(R.string.documentparse_first) + limit.toString() + t(R.string.documentparse_pages) else "") + "）"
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
                for (slide in slides) {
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
