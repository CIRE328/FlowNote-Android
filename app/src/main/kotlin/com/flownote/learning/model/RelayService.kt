package com.flownote.learning.model

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val RELAY_LIMIT_BYTES: Int = 100 * 1024
const val RELAY_PACKAGE_VERSION: Int = 1
const val RELAY_PACKAGE_MAX_AGE_MS: Long = 7L * 24 * 3600 * 1000
private const val RELAY_MAX_JSON_CHARS = 2 * 1024 * 1024
private const val RELAY_MAX_FRAME_BYTES = 4 * 1024 * 1024
private const val RELAY_WANT_MARGIN = 512

data class RelayPackage(
    var version: Int = RELAY_PACKAGE_VERSION,
    var packageId: String = "",
    var createdAt: Long = 0,
    var sessionId: String = "",
    var sessionTitle: String = "",
    var course: String = "",
    var noteCount: Int = 0,
    var doubtCount: Int = 0,
    var sessionsJson: String = "",
    var byteSize: Int = 0,
    var trimmed: Boolean = false,
    var scrollOffset: Long = 0,
    var distributedSessionId: String = "",
    var checksum: String = "",
    var note: String = ""
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("version", version)
        o.put("packageId", packageId)
        o.put("createdAt", createdAt)
        o.put("sessionId", sessionId)
        o.put("sessionTitle", sessionTitle)
        o.put("course", course)
        o.put("noteCount", noteCount)
        o.put("doubtCount", doubtCount)
        o.put("sessionsJson", sessionsJson)
        o.put("byteSize", byteSize)
        o.put("trimmed", trimmed)
        o.put("scrollOffset", scrollOffset)
        o.put("distributedSessionId", distributedSessionId)
        o.put("checksum", checksum)
        o.put("note", note)
        return o
    }
}

class RelayLogItem(
    var time: String = "",
    var from: String = "",
    var to: String = "",
    var mode: String = "",
    var noteCount: Int = 0,
    var byteSize: Int = 0,
    var result: String = "",
    var channel: String = RelayChannel.LOCAL
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("time", time)
        o.put("from", from)
        o.put("to", to)
        o.put("mode", mode)
        o.put("noteCount", noteCount)
        o.put("byteSize", byteSize)
        o.put("result", result)
        o.put("channel", channel)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): RelayLogItem = RelayLogItem(
            time = o.optString("time", ""),
            from = o.optString("from", ""),
            to = o.optString("to", ""),
            mode = o.optString("mode", ""),
            noteCount = o.optInt("noteCount", 0),
            byteSize = o.optInt("byteSize", 0),
            result = o.optString("result", ""),
            channel = o.optString("channel", RelayChannel.LOCAL)
        )
    }
}

/** 接力传输通道标识（对齐 Android 原生多通道：应用内/系统分享/Wi-Fi/蓝牙/NFC）。 */
object RelayChannel {
    const val LOCAL = "local"
    const val SHARE = "share"
    const val WIFI = "wifi"
    const val BLUETOOTH = "bluetooth"
    const val NFC = "nfc"
    const val FILE = "file"
}

object RelayLogMode {
    const val SEND = "send"
    const val RECEIVE = "receive"
}

object RelayLogResult {
    const val PACKED = "packed"
    const val TRIMMED = "trimmed"
    const val RESTORED = "restored"
    const val WAITING_SYNC = "waiting_sync"
    const val ID_ONLY = "id_only"
}

object RelayService {
    private val logMutex = Mutex()

    fun logModeLabel(mode: String): String = when (mode) {
        RelayLogMode.RECEIVE -> t("接收接力")
        RelayLogMode.SEND -> t("发起接力")
        else -> ""
    }

    fun isReceiveLog(mode: String): Boolean = mode == RelayLogMode.RECEIVE

    fun logResultLabel(result: String): String = when (result) {
        RelayLogResult.PACKED -> t("打包成功")
        RelayLogResult.TRIMMED -> t("超限(跨设备同步)")
        RelayLogResult.RESTORED -> t("恢复成功")
        RelayLogResult.WAITING_SYNC -> t("等待跨设备同步")
        RelayLogResult.ID_ONLY -> t("仅恢复ID")
        else -> ""
    }

    fun logChannelLabel(channel: String): String = when (channel) {
        RelayChannel.WIFI -> t("Wi-Fi")
        RelayChannel.BLUETOOTH -> t("蓝牙")
        RelayChannel.NFC -> t("NFC")
        RelayChannel.SHARE -> t("系统分享")
        RelayChannel.FILE -> t("文件")
        RelayChannel.LOCAL -> t("本机")
        else -> ""
    }

    fun byteSize(text: String): Int {
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val code = text[i].code
            when {
                code < 0x80 -> bytes += 1
                code < 0x800 -> bytes += 2
                code in 0xD800..0xDBFF -> {
                    val next = if (i + 1 < text.length) text[i + 1].code else 0
                    if (next in 0xDC00..0xDFFF) {
                        bytes += 4
                        i++
                    } else bytes += 3
                }
                else -> bytes += 3
            }
            i++
        }
        return bytes
    }

    fun checksumOf(text: String): String {
        var hash = 0x811c9dc5.toInt()
        for (c in text) {
            hash = hash xor c.code
            hash *= 0x01000193
        }
        var hex = Integer.toHexString(hash)
        while (hex.length < 8) hex = "0$hex"
        return hex
    }

    fun build(sessions: List<StudySession>, activeId: String): RelayPackage {
        val pkg = RelayPackage()
        pkg.version = RELAY_PACKAGE_VERSION
        pkg.packageId = "relay_" + System.currentTimeMillis().toString()
        pkg.createdAt = System.currentTimeMillis()
        val offset = AppStorage.get<Number>("flownote_notes_offset")?.toLong() ?: 0L
        pkg.scrollOffset = if (offset > 0) offset else 0L
        val session = findSession(sessions, activeId)
        val packList = ArrayList<StudySession>()
        if (session != null) {
            pkg.sessionId = session.id
            pkg.sessionTitle = session.title
            pkg.course = session.course
            pkg.noteCount = session.noteCount()
            pkg.doubtCount = session.doubtCount()
            packList.add(session)
        }
        val fullJson = if (packList.isNotEmpty()) StorageService.encodeSessions(packList) else "[]"
        val fullBytes = byteSize(fullJson)
        if (fullJson.length > RELAY_MAX_JSON_CHARS || fullBytes + RELAY_WANT_MARGIN > RELAY_MAX_FRAME_BYTES) {
            // 超出协议/分帧上限：直接降级为索引包，避免发送端生成接收端必然拒绝的数据。
            pkg.sessionsJson = ""
            pkg.checksum = ""
            pkg.byteSize = fullBytes
            pkg.trimmed = true
            pkg.note = t("笔记数据超过单包传输上限，仅传递会话索引；请拆分会话后重试。") +
                t("媒体素材仅保留来源路径，文件本体不随包迁移。")
            return pkg
        }
        pkg.sessionsJson = fullJson
        pkg.checksum = checksumOf(fullJson)
        pkg.byteSize = fullBytes
        val wantBytes = byteSize(toJson(pkg))
        if (wantBytes + RELAY_WANT_MARGIN > RELAY_LIMIT_BYTES) {
            pkg.trimmed = true
            pkg.note = t("笔记数据 ") + pkg.byteSize.toString() + t(" 字节，超过 100KB 限制：") +
                t("完整内容可通过本机接收、Wi-Fi 直连、Wi-Fi 局域网、蓝牙、系统分享或导出 JSON 文件传递；仅 NFC 载荷超过 16KB 时会降级为仅会话索引。") +
                t("媒体素材仅保留来源路径，文件本体不随包迁移。")
        } else {
            pkg.trimmed = false
            pkg.note = t("完整笔记已打包（") + pkg.byteSize.toString() + t(" 字节，未超过 100KB 限制）。") +
                t("媒体素材仅保留来源路径，文件本体不随包迁移。")
        }
        return pkg
    }

    fun toJson(pkg: RelayPackage): String = pkg.toJson().toString()

    /** 仅会话索引包：不带完整笔记内容与校验和，用于超限分享 / NFC 16KB 降级。 */
    fun toIndexJson(pkg: RelayPackage): String = toJson(pkg.copy(sessionsJson = "", checksum = "", trimmed = true))

    fun toWantJson(pkg: RelayPackage): String {
        if (!pkg.trimmed) return toJson(pkg)
        return toIndexJson(pkg)
    }

    private fun isFiniteNumber(v: Any?): Boolean {
        val d = (v as? Number)?.toDouble() ?: return false
        return d.isFinite()
    }

    fun fromJson(json: String): RelayPackage? {
        if (json.isEmpty() || json.length > RELAY_MAX_JSON_CHARS * 2) return null
        val raw = try {
            JSONObject(json)
        } catch (e: Exception) {
            return null
        }
        val version = (raw.opt("version") as? Number)?.toInt() ?: return null
        if (version != RELAY_PACKAGE_VERSION) return null
        val stringFields = listOf(
            "packageId", "sessionId", "sessionTitle", "course",
            "sessionsJson", "checksum", "note", "distributedSessionId"
        )
        for (f in stringFields) if (raw.opt(f) !is String) return null
        if (!isFiniteNumber(raw.opt("createdAt")) || !isFiniteNumber(raw.opt("noteCount")) ||
            !isFiniteNumber(raw.opt("doubtCount")) || !isFiniteNumber(raw.opt("byteSize")) ||
            !isFiniteNumber(raw.opt("scrollOffset"))
        ) return null
        if (raw.opt("trimmed") !is Boolean) return null
        val createdAt = (raw.opt("createdAt") as Number).toLong()
        val noteCount = (raw.opt("noteCount") as Number).toInt()
        val doubtCount = (raw.opt("doubtCount") as Number).toInt()
        val byteSize = (raw.opt("byteSize") as Number).toInt()
        val scrollOffset = (raw.opt("scrollOffset") as Number).toLong()
        if (createdAt <= 0 || noteCount < 0 || doubtCount < 0 || byteSize < 0 || scrollOffset < 0) return null
        val sessionsJson = raw.optString("sessionsJson")
        if (sessionsJson.length > RELAY_MAX_JSON_CHARS) return null
        val checksum = raw.optString("checksum")
        if (sessionsJson.isNotEmpty()) {
            if (checksum.isEmpty() || checksum != checksumOf(sessionsJson)) return null
        }
        return RelayPackage(
            version = version,
            packageId = raw.optString("packageId"),
            createdAt = createdAt,
            sessionId = raw.optString("sessionId"),
            sessionTitle = raw.optString("sessionTitle"),
            course = raw.optString("course"),
            noteCount = noteCount,
            doubtCount = doubtCount,
            sessionsJson = sessionsJson,
            byteSize = byteSize,
            trimmed = raw.optBoolean("trimmed"),
            scrollOffset = scrollOffset,
            distributedSessionId = raw.optString("distributedSessionId"),
            checksum = checksum,
            note = raw.optString("note")
        )
    }

    suspend fun savePackage(pkg: RelayPackage): Boolean =
        StorageService.putStringChecked(KEY_RELAY_PACKAGE, toJson(pkg))

    suspend fun loadPackage(): RelayPackage? {
        val json = StorageService.getString(KEY_RELAY_PACKAGE, "")
        val pkg = fromJson(json) ?: return null
        if (System.currentTimeMillis() - pkg.createdAt > RELAY_PACKAGE_MAX_AGE_MS) return null
        return pkg
    }

    fun decodeSessions(json: String): List<StudySession>? {
        if (json.isEmpty() || json.length > RELAY_MAX_JSON_CHARS) return null
        return try {
            StorageService.decodeSessions(json)
        } catch (e: Exception) {
            null
        }
    }

    fun restoreSessions(pkg: RelayPackage): List<StudySession>? {
        if (pkg.sessionsJson.isEmpty()) return null
        if (pkg.checksum.isEmpty() || pkg.checksum != checksumOf(pkg.sessionsJson)) return null
        return decodeSessions(pkg.sessionsJson)
    }

    fun hasSession(sessions: List<StudySession>, sessionId: String): Boolean =
        sessionId.isNotEmpty() && sessions.any { it.id == sessionId }

    fun mergeSessions(local: List<StudySession>, incoming: List<StudySession>, deviceLabel: String): List<StudySession> {
        val result = ArrayList<StudySession>(local)
        for (inc in incoming) {
            if (inc.id.isEmpty()) continue
            val targetIndex = result.indexOfFirst { it.id == inc.id }
            if (targetIndex < 0) {
                inc.device = deviceLabel
                result.add(inc)
            } else {
                result[targetIndex] = mergeSession(result[targetIndex], inc, deviceLabel)
            }
        }
        return result
    }

    private fun mergeSession(local: StudySession, incoming: StudySession, deviceLabel: String): StudySession {
        val merged = StudySession(
            local.id,
            if (incoming.title.isNotEmpty()) incoming.title else local.title,
            if (incoming.course.isNotEmpty()) incoming.course else local.course,
            if (local.createdAt > 0) local.createdAt else incoming.createdAt,
            deviceLabel
        )
        merged.scene = if (incoming.scene.isNotEmpty()) SceneUtil.normalize(incoming.scene) else local.scene
        val incomingIds = ArrayList<String>()
        for (note in incoming.notes) {
            incomingIds.add(note.id)
            val localNote = local.notes.firstOrNull { it.id == note.id }
            merged.notes.add(mergeNote(localNote, note))
        }
        for (note in local.notes) {
            if (!incomingIds.contains(note.id)) merged.notes.add(note)
        }
        return merged
    }

    private fun noteProtectionRank(note: NoteItem): Int = when {
        note.verify == VerifyState.CORRECTED || note.verify == VerifyState.CONFIRMED -> 3
        note.verify == VerifyState.DOUBT -> 2
        else -> 1
    }

    private fun mergeNote(local: NoteItem?, incoming: NoteItem): NoteItem {
        if (local == null) return incoming
        val localRank = noteProtectionRank(local)
        val incomingRank = noteProtectionRank(incoming)
        if (localRank > incomingRank) return local
        if (incomingRank > localRank) return incoming
        if (localRank >= 3 || local.hasHistory() || incoming.hasHistory()) {
            // 同等级的人工核对/修正内容：以修正留痕更多者为准，持平保留本地，避免远端待确认覆盖已确认
            return if (incoming.editHistory.length > local.editHistory.length) incoming else local
        }
        if (localRank == 2) {
            // 双方都只是待确认：同样以修正留痕更多者为准，持平保留本地
            return if (incoming.editHistory.length > local.editHistory.length) incoming else local
        }
        return incoming
    }

    private fun findSession(sessions: List<StudySession>, activeId: String): StudySession? {
        return sessions.firstOrNull { it.id == activeId } ?: sessions.firstOrNull()
    }

    fun formatTime(ts: Long): String = formatDateTime(ts)

    private fun normalizeLogTime(raw: String): String {
        // 旧版本日志精确到秒（yyyy-MM-dd HH:mm:ss），统一截断到分钟显示
        val m = Regex("^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}):\\d{2}$").find(raw.trim())
        return if (m != null) m.groupValues[1] else raw
    }

    private fun toLogItems(json: String): List<RelayLogItem> {
        val result = ArrayList<RelayLogItem>()
        return try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val item = RelayLogItem.fromJson(o)
                item.time = normalizeLogTime(item.time)
                result.add(item)
            }
            result
        } catch (e: Exception) {
            result
        }
    }

    suspend fun appendLog(item: RelayLogItem): Boolean {
        return logMutex.withLock {
            try {
                val json = StorageService.getString(KEY_RELAY_LOG, "[]")
                var logs = toLogItems(json).toMutableList()
                logs.add(0, item)
                if (logs.size > 20) logs = logs.take(20).toMutableList()
                val arr = JSONArray()
                for (l in logs) arr.put(l.toJson())
                StorageService.putStringChecked(KEY_RELAY_LOG, arr.toString())
            } catch (e: Exception) {
                false
            }
        }
    }

    suspend fun loadLogs(): List<RelayLogItem> {
        val json = StorageService.getString(KEY_RELAY_LOG, "[]")
        return try {
            toLogItems(json)
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 仅删除一条接力日志记录，不改动会话、笔记或已传输的数据。 */
    suspend fun removeLogAt(index: Int): Boolean {
        return logMutex.withLock {
            try {
                val json = StorageService.getString(KEY_RELAY_LOG, "[]")
                val logs = toLogItems(json).toMutableList()
                if (index < 0 || index >= logs.size) return@withLock false
                logs.removeAt(index)
                val arr = JSONArray()
                for (l in logs) arr.put(l.toJson())
                StorageService.putStringChecked(KEY_RELAY_LOG, arr.toString())
            } catch (e: Exception) {
                false
            }
        }
    }
}
