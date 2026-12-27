package com.flownote.learning.model

import com.flownote.learning.BuildConfig

/**
 * 统一日志出口：同时写入 logcat 与进程内环形缓冲，便于在应用内导出排查。
 * 之前大量「空 catch」会静默吞掉异常，这里提供统一记录点（不影响原有降级行为）。
 *
 * 发布包（BuildConfig.DEBUG == false）不写 logcat：解析类异常的 message 可能带出笔记片段，
 * 系统日志不应承载用户内容；进程内环形缓冲仍保留，仅在应用内「导出日志」时可见。
 */
object FlowLog {
    private const val TAG = "FlowNote"
    private const val MAX_ENTRIES = 500
    private val logcatEnabled: Boolean = BuildConfig.DEBUG

    private val lock = Any()
    private val entries = ArrayDeque<String>()

    fun d(tag: String, message: String) = write("D", tag, message, null)

    fun w(tag: String, message: String, error: Throwable? = null) = write("W", tag, message, error)

    fun e(tag: String, message: String, error: Throwable? = null) = write("E", tag, message, error)

    private fun write(level: String, tag: String, message: String, error: Throwable?) {
        val line = buildString {
            append(level).append(' ').append(tag).append(": ").append(message)
            if (error != null) {
                append(" | ").append(error.javaClass.simpleName)
                val msg = error.message
                if (!msg.isNullOrEmpty()) append(": ").append(msg)
            }
        }
        synchronized(lock) {
            entries.addLast(line)
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
        }
        if (!logcatEnabled) return
        try {
            when (level) {
                "E" -> android.util.Log.e(TAG, line, error)
                "W" -> android.util.Log.w(TAG, line, error)
                else -> android.util.Log.d(TAG, line)
            }
        } catch (e: Throwable) {
            // 单元测试环境下 Log 可能未实现，忽略即可
        }
    }

    /** 当前环形缓冲内容（最早在前）。 */
    fun snapshot(): List<String> = synchronized(lock) { entries.toList() }

    fun clear() = synchronized(lock) { entries.clear() }
}
