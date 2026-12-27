package com.flownote.learning.model

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import com.flownote.learning.FlowNoteApp
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.random.Random

object DeviceService {
    /**
     * 外部导入文件（ACTION_VIEW / ACTION_SEND / 接力包 / 相册与文档选择器）的默认大小上限：32 MB。
     *
     * 取值依据：导入后的文件会被整份读入内存或解压后再处理（PDF 解析、OOXML 解压、扫描件渲染、
     * 音频上传转写），32 MB 足以覆盖常见的 PDF / Word / PPT / 图片 / 录音，同时把异常巨大的
     * 外部内容导致的沙箱写满与 OOM 风险压到可接受范围。
     *
     * 注意：copyUriToSandbox 的 maxBytes 传 0 或负数时一律按本上限执行，不再表示「不限制」。
     */
    const val DEFAULT_IMPORT_MAX_BYTES: Long = 32L * 1024 * 1024

    /**
     * 音视频导入的显式上限：128 MB。
     *
     * 取值依据：录音/视频体积天然远大于文档，导入后还要整份上传做云端转写；128 MB 是
     * 「可用性」与「沙箱占用 + 上传时整份读入内存」之间的折中，超限同样按 file_too_large 失败。
     */
    const val MAX_MEDIA_IMPORT_BYTES: Long = 128L * 1024 * 1024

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
            FlowLog.w("DeviceService", "swallowed exception", e)
        }

        return try {
            java.net.URLDecoder.decode(name, "UTF-8")
        } catch (e: Exception) {
            name
        }
    }

    /**
     * 把 content URI 拷贝到应用沙箱，返回沙箱路径。
     *
     * 大小上限：maxBytes > 0 时按传入值；maxBytes <= 0（含默认值 0）一律按 [DEFAULT_IMPORT_MAX_BYTES]
     * 执行，不再表示「不限制」。超限抛 IllegalStateException("file_too_large")：先用 ContentResolver
     * 声明的长度（OpenableColumns.SIZE / AssetFileDescriptor.length）在读入前判定；取不到长度时
     * 在拷贝过程中累计字节数并中途中止。已打开的流由 use 关闭，残留的半截文件在 catch 中删除。
     */
    fun copyUriToSandbox(context: Context, uriString: String, suffix: String, maxBytes: Long = 0L, subDir: String = ""): String {
        val limit = if (maxBytes > 0L) maxBytes else DEFAULT_IMPORT_MAX_BYTES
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
        val dest = File(baseDir, "import_" + System.currentTimeMillis() + "_" + (Random.nextDouble() * 100000).toInt() + ext)
        try {
            // 读入前先按声明长度判定，避免为超大文件白白写入半个沙箱
            val declared = declaredLength(context, uriString)
            if (declared > limit) throw IllegalStateException("file_too_large")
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
                        if (total > limit) throw IllegalStateException("file_too_large")
                        out.write(buf, 0, n)
                    }
                }
            }
            return dest.absolutePath
        } catch (e: Exception) {
            try {
                dest.delete()
            } catch (ignored: Exception) {
                FlowLog.w("DeviceService", "swallowed exception", ignored)
            }

            throw e
        }
    }

    fun saveHandwritingPng(context: Context, bitmap: Bitmap): String? {
        return try {
            val file = File(
                context.filesDir,
                "handwriting_" + System.currentTimeMillis() + "_" + (Random.nextDouble() * 100000).toInt() + ".png"
            )
            FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            "file://" + file.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 尝试在读入前拿到外部文件的声明长度；取不到（未知长度 / 查询失败）返回 -1，
     * 由调用方在读取过程中累计字节数兜底。
     */
    private fun declaredLength(context: Context, uriString: String): Long {
        val uri = Uri.parse(uriString)
        return try {
            if (uri.scheme == "content") {
                var size = -1L
                try {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (idx >= 0 && !cursor.isNull(idx)) size = cursor.getLong(idx)
                        }
                    }
                } catch (e: Exception) {
                    FlowLog.w("DeviceService", "query size failed", e)
                }
                if (size <= 0L) {
                    size = try {
                        // 部分 provider 不返回 SIZE 列，退化到文件描述符长度（未知时为 -1）
                        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd -> afd.length } ?: -1L
                    } catch (e: Exception) {
                        -1L
                    }
                }
                size
            } else {
                val path = if (uri.scheme == "file") (uri.path ?: "") else uriString.removePrefix("file://")
                val f = File(path)
                if (f.exists()) f.length() else -1L
            }
        } catch (e: Exception) {
            -1L
        }
    }

    /**
     * 按上限流式读取文本文件 / content URI，超过上限或读取失败返回 null，避免一次性分配整文件。
     * maxBytes <= 0 时按 [DEFAULT_IMPORT_MAX_BYTES] 执行。
     */
    fun readUriTextLimited(context: Context, uriString: String, maxBytes: Int): String? {
        val limit = if (maxBytes > 0) maxBytes else DEFAULT_IMPORT_MAX_BYTES.toInt()
        return try {
            val declared = declaredLength(context, uriString)
            if (declared > limit.toLong()) return null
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
                    if (total > limit) return null
                    out.write(buf, 0, n)
                }
                String(out.toByteArray(), Charsets.UTF_8)
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 删除应用沙箱内的临时文件（导入/裁剪/录音等流程的失败清理）。
     * 只允许删除 filesDir 与 cacheDir 之下的普通文件：路径可能来自外部 URI 或历史数据，
     * 必须先规范化并做包含性校验，防止 ".." 或绝对路径越权删除沙箱外的用户文件。
     */
    fun removeSandboxFile(path: String) {
        if (path.isEmpty()) return
        val raw = if (path.startsWith("file://")) path.removePrefix("file://") else path
        if (raw.contains("\u0000")) return
        try {
            val app = FlowNoteApp.appContext
            val roots = listOf(app.filesDir, app.cacheDir).map { it.canonicalFile }
            val target = File(raw).canonicalFile
            val allowed = roots.any { base -> target.path.startsWith(base.path + File.separator) }
            if (!allowed) {
                FlowLog.w("DeviceService", "拒绝删除沙箱外路径：$raw")
                return
            }
            if (target.isDirectory) return
            if (target.exists()) target.delete()
        } catch (e: Exception) {
            FlowLog.w("DeviceService", "swallowed exception", e)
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
            FlowLog.w("DeviceService", "swallowed exception", e)
        }

    }

    fun removeSandboxMediaList(uris: List<String>, filesDir: String) {
        for (uri in uris) removeSandboxMedia(uri, filesDir)
    }

    fun newId(prefix: String): String = prefix + System.currentTimeMillis().toString() + "-" + UUID.randomUUID().toString().take(6)
}
