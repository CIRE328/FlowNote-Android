package com.flownote.learning.model

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import com.flownote.learning.R
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class CaptureResult(val success: Boolean, val uri: String, val mediaType: String, val message: String)

data class DocumentPickResult(val success: Boolean, val uri: String, val fileName: String, val message: String)

object DeviceService {
    fun fileSuffix(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        if (dot < 0 || dot == fileName.length - 1) return ""
        return fileName.substring(dot + 1).lowercase()
    }

    fun fileNameFromUri(context: Context, uriString: String): String {
        var name = uriString.substringAfterLast('/')
        try {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "content") {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val display = cursor.getString(idx)
                            if (!display.isNullOrEmpty()) name = display
                        }
                    }
                }
            }
        } catch (e: Exception) {
        }
        return try {
            java.net.URLDecoder.decode(name, "UTF-8")
        } catch (e: Exception) {
            name
        }
    }

    /** 把 content URI 拷贝到应用沙箱，返回沙箱路径；maxBytes > 0 时边拷贝边限流，超限抛 "file_too_large"。 */
    fun copyUriToSandbox(context: Context, uriString: String, suffix: String, maxBytes: Long = 0L, subDir: String = ""): String {
        var ext = suffix.lowercase()
        var validExt = ext.length in 2..9 && ext.startsWith(".")
        if (validExt) {
            for (i in 1 until ext.length) {
                val c = ext[i]
                if (!(c in 'a'..'z' || c in '0'..'9')) {
                    validExt = false
                    break
                }
            }
        }
        if (!validExt) ext = ".bin"
        val baseDir = if (subDir.isBlank()) {
            context.filesDir
        } else {
            val dir = File(context.filesDir, subDir)
            if (!dir.exists()) dir.mkdirs()
            dir
        }
        val dest = File(baseDir, "import_" + System.currentTimeMillis() + "_" + (Math.random() * 100000).toInt() + ext)
        try {
            val uri = Uri.parse(uriString)
            val input = if (uri.scheme == "content") context.contentResolver.openInputStream(uri)
            else File(uriString.removePrefix("file://")).inputStream()
            input ?: throw IllegalStateException("cannot open input stream")
            input.use { ins ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        total += n
                        if (maxBytes > 0 && total > maxBytes) throw IllegalStateException("file_too_large")
                        out.write(buf, 0, n)
                    }
                }
            }
            return dest.absolutePath
        } catch (e: Exception) {
            try {
                dest.delete()
            } catch (ignored: Exception) {
            }
            throw e
        }
    }

    fun writeJpeg(context: Context, jpeg: ByteArray): CaptureResult {
        return try {
            val file = File(context.filesDir, "photo_" + System.currentTimeMillis() + ".jpg")
            FileOutputStream(file).use { it.write(jpeg) }
            CaptureResult(true, "file://" + file.absolutePath, "image", t(R.string.device_photo_captured))
        } catch (e: Exception) {
            CaptureResult(false, "", "image", t(R.string.device_failed_to_save_photo) + (e.message ?: ""))
        }
    }

    fun saveHandwritingPng(context: Context, bitmap: Bitmap): String? {
        return try {
            val file = File(
                context.filesDir,
                "handwriting_" + System.currentTimeMillis() + "_" + (Math.random() * 100000).toInt() + ".png"
            )
            FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            "file://" + file.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    /** 按上限流式读取文本文件 / content URI，超过 maxBytes 或读取失败返回 null，避免一次性分配整文件。 */
    fun readUriTextLimited(context: Context, uriString: String, maxBytes: Int): String? {
        return try {
            val uri = Uri.parse(uriString)
            val input = (if (uri.scheme == "content") context.contentResolver.openInputStream(uri)
            else if (uri.scheme == "file") File(uri.path ?: return null).inputStream()
            else File(uriString.removePrefix("file://")).inputStream()) ?: return null
            input.use { ins ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return null
                    out.write(buf, 0, n)
                }
                String(out.toByteArray(), Charsets.UTF_8)
            }
        } catch (e: Exception) {
            null
        }
    }

    fun removeSandboxFile(path: String) {
        if (path.isEmpty()) return
        try {
            File(path).delete()
        } catch (e: Exception) {
        }
    }

    fun removeSandboxMedia(uri: String, filesDir: String) {
        if (uri.isEmpty() || filesDir.isEmpty()) return
        var path = uri
        if (path.startsWith("file://")) path = path.removePrefix("file://")
        if (path.contains("\u0000")) return
        try {
            val base = File(filesDir).canonicalFile
            val target = File(path).canonicalFile
            val prefix = base.path + File.separator
            if (!target.path.startsWith(prefix)) return
            if (target.isDirectory) return
            if (target.exists()) target.delete()
        } catch (e: Exception) {
        }
    }

    fun removeSandboxMediaList(uris: List<String>, filesDir: String) {
        for (uri in uris) removeSandboxMedia(uri, filesDir)
    }

    fun newId(prefix: String): String = prefix + System.currentTimeMillis().toString() + "-" + UUID.randomUUID().toString().take(6)
}
