package com.flownote.learning.domain

import android.content.Context
import android.graphics.Bitmap
import com.flownote.learning.model.DeviceService

/**
 * 媒体用例：把沙箱文件读写（导入拷贝、读取、清理、id 生成）从界面层收拢到一处。
 *
 * 采集、笔记、资料库、接力、手写板共用同一套沙箱规则（大小上限、越权删除校验都在
 * [DeviceService] 内），界面层不再直接接触该 Service。
 */
class MediaUseCases {

    /** 外部导入文件的默认大小上限（32 MB）。 */
    val defaultImportMaxBytes: Long get() = DeviceService.DEFAULT_IMPORT_MAX_BYTES

    /** 音视频导入的显式上限（128 MB）。 */
    val maxMediaImportBytes: Long get() = DeviceService.MAX_MEDIA_IMPORT_BYTES

    fun fileSuffix(fileName: String): String = DeviceService.fileSuffix(fileName)

    fun fileNameFromUri(context: Context, uriString: String): String =
        DeviceService.fileNameFromUri(context, uriString)

    /** 把 content URI 拷贝到应用沙箱，返回沙箱路径；超限抛 IllegalStateException("file_too_large")。 */
    fun copyUriToSandbox(
        context: Context,
        uriString: String,
        suffix: String,
        maxBytes: Long = 0L,
        subDir: String = ""
    ): String = DeviceService.copyUriToSandbox(context, uriString, suffix, maxBytes, subDir)

    /** 保存手写板导出的 PNG，返回 "file://" 路径；失败返回 null。 */
    fun saveHandwritingPng(context: Context, bitmap: Bitmap): String? =
        DeviceService.saveHandwritingPng(context, bitmap)

    /** 按上限流式读取文本文件 / content URI，超限或失败返回 null。 */
    fun readUriTextLimited(context: Context, uriString: String, maxBytes: Int): String? =
        DeviceService.readUriTextLimited(context, uriString, maxBytes)

    /** 删除沙箱内的临时文件（只允许 filesDir / cacheDir 之下的普通文件）。 */
    fun removeSandboxFile(path: String) = DeviceService.removeSandboxFile(path)

    /** 删除沙箱内的媒体文件（需显式传入 filesDir 做包含性校验）。 */
    fun removeSandboxMedia(uri: String, filesDir: String) = DeviceService.removeSandboxMedia(uri, filesDir)

    /** 批量删除沙箱内的媒体文件。 */
    fun removeSandboxMediaList(uris: List<String>, filesDir: String) =
        DeviceService.removeSandboxMediaList(uris, filesDir)

    fun newId(prefix: String): String = DeviceService.newId(prefix)
}
