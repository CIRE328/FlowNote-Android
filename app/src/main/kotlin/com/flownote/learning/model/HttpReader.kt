package com.flownote.learning.model

import java.io.InputStream

/** 单个 HTTP 响应体的读取上限：超过即截断，避免异常巨大的响应把内存撑爆。 */
const val HTTP_BODY_MAX_BYTES: Int = 4 * 1024 * 1024

/**
 * 流式读取响应体并限制总字节数。
 * 搜索端点与模型端点都是用户可配置的，不能假设对方返回的体积可控。
 */
internal fun readBodyLimited(stream: InputStream?, maxBytes: Int = HTTP_BODY_MAX_BYTES): String {
    if (stream == null) return ""
    return stream.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            val allowed = minOf(n, maxBytes - total)
            if (allowed > 0) out.write(buffer, 0, allowed)
            total += n
            if (total >= maxBytes) break
        }
        String(out.toByteArray(), Charsets.UTF_8)
    }
}
