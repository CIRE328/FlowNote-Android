package com.flownote.learning.model

import com.flownote.learning.R
import com.flownote.learning.data.Storage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val RELAY_LIMIT_BYTES: Int = 100 * 1024
const val RELAY_PACKAGE_VERSION: Int = 1
const val RELAY_PACKAGE_MAX_AGE_MS: Long = 7L * 24 * 3600 * 1000
private const val RELAY_MAX_JSON_CHARS = 2 * 1024 * 1024
private const val RELAY_MAX_FRAME_BYTES = 4 * 1024 * 1024
private const val RELAY_WANT_MARGIN = 512
/** 已导入接力包 id 列表（防重放，存 Room meta）与配对码试错计数（防重复入队重置，存 DataStore）。 */
private const val KEY_RELAY_CODE_ATTEMPTS = "relay_code_attempts"
private const val RELAY_MAX_TRACKED_ENTRIES = 200
private const val RELAY_ATTEMPT_FIELD_SEP = "|"

data class RelayPackage(
    val version: Int = RELAY_PACKAGE_VERSION,
    val packageId: String = "",
    val createdAt: Long = 0,
    val sessionId: String = "",
    val sessionTitle: String = "",
    val course: String = "",
    val noteCount: Int = 0,
    val doubtCount: Int = 0,
    val sessionsJson: String = "",
    val byteSize: Int = 0,
    val trimmed: Boolean = false,
    val scrollOffset: Long = 0,
    val distributedSessionId: String = "",
    val checksum: String = "",
    val note: String = "",
    /** 配对码签名的随机盐（十六进制）；为空表示包未签名，接收端必须拒绝。 */
    val authSalt: String = "",
    /** 配对码签名（十六进制）：HMAC-SHA256(派生密钥, authPayload)。 */
    val auth: String = ""
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("version", version)
        put("packageId", packageId)
        put("createdAt", createdAt)
        put("sessionId", sessionId)
        put("sessionTitle", sessionTitle)
        put("course", course)
        put("noteCount", noteCount)
        put("doubtCount", doubtCount)
        put("sessionsJson", sessionsJson)
        put("byteSize", byteSize)
        put("trimmed", trimmed)
        put("scrollOffset", scrollOffset)
        put("distributedSessionId", distributedSessionId)
        put("checksum", checksum)
        put("note", note)
        put("authSalt", authSalt)
        put("auth", auth)
    }
}

data class RelayLogItem(
    val time: String = "",
    val from: String = "",
    val to: String = "",
    val mode: String = "",
    val noteCount: Int = 0,
    val byteSize: Int = 0,
    val result: String = "",
    val channel: String = RelayChannel.LOCAL
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("time", time)
        put("from", from)
        put("to", to)
        put("mode", mode)
        put("noteCount", noteCount)
        put("byteSize", byteSize)
        put("result", result)
        put("channel", channel)
    }

    companion object {
        fun fromJson(o: JsonObject): RelayLogItem = RelayLogItem(
            time = o.string("time"),
            from = o.string("from"),
            to = o.string("to"),
            mode = o.string("mode"),
            noteCount = o.int("noteCount", 0),
            byteSize = o.int("byteSize", 0),
            result = o.string("result"),
            channel = o.string("channel", RelayChannel.LOCAL)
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

    /** 防重放 / 试错计数的串行锁：避免并发导入与并发计数互相覆盖。 */
    private val stateMutex = Mutex()

    /** 配对码试错记录：按载荷指纹绑定，重复入队或重启应用都不会清零。 */
    private data class AttemptEntry(val fingerprint: String, val count: Int, val updatedAt: Long)

    fun logModeLabel(mode: String): String = when (mode) {
        RelayLogMode.RECEIVE -> t(R.string.relay_receive_relay)
        RelayLogMode.SEND -> t(R.string.relay_send_relay)
        else -> ""
    }

    fun isReceiveLog(mode: String): Boolean = mode == RelayLogMode.RECEIVE

    fun logResultLabel(result: String): String = when (result) {
        RelayLogResult.PACKED -> t(R.string.relay_packaged)
        RelayLogResult.TRIMMED -> t(R.string.relay_over_limit_cross_device_sync)
        RelayLogResult.RESTORED -> t(R.string.relay_restored)
        RelayLogResult.WAITING_SYNC -> t(R.string.relay_waiting_for_cross_device_sync)
        RelayLogResult.ID_ONLY -> t(R.string.relay_id_only)
        else -> ""
    }

    fun logChannelLabel(channel: String): String = when (channel) {
        RelayChannel.WIFI -> t(R.string.relay_wi_fi)
        RelayChannel.BLUETOOTH -> t(R.string.relay_bluetooth)
        RelayChannel.NFC -> t(R.string.relay_nfc)
        RelayChannel.SHARE -> t(R.string.relay_share_sheet)
        RelayChannel.FILE -> t(R.string.relay_file)
        RelayChannel.LOCAL -> t(R.string.relay_this_device)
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

    fun build(sessions: List<StudySession>, activeId: String, scrollOffset: Long = 0L): RelayPackage {
        val now = System.currentTimeMillis()
        val session = findSession(sessions, activeId)
        val packList = if (session != null) listOf(session) else emptyList()
        val fullJson = if (packList.isNotEmpty()) SessionStore.encode(packList) else "[]"
        val fullBytes = byteSize(fullJson)
        val base = RelayPackage(
            version = RELAY_PACKAGE_VERSION,
            packageId = "relay_" + now.toString(),
            createdAt = now,
            sessionId = session?.id ?: "",
            sessionTitle = session?.title ?: "",
            course = session?.course ?: "",
            noteCount = session?.noteCount() ?: 0,
            doubtCount = session?.doubtCount() ?: 0,
            scrollOffset = if (scrollOffset > 0) scrollOffset else 0L,
            sessionsJson = fullJson,
            checksum = checksumOf(fullJson),
            byteSize = fullBytes
        )
        if (fullJson.length > RELAY_MAX_JSON_CHARS || fullBytes + RELAY_WANT_MARGIN > RELAY_MAX_FRAME_BYTES) {
            // 超出协议/分帧上限：直接降级为索引包，避免发送端生成接收端必然拒绝的数据。
            // 保留 checksum（内容指纹）以便接收端仍能校验配对码签名。
            return base.copy(
                sessionsJson = "",
                trimmed = true,
                note = t(R.string.relay_notes_exceed_the_single_package_limit) +
                    t(R.string.relay_media_assets_keep_source_paths_only)
            )
        }
        val wantBytes = byteSize(toJson(base))
        return if (wantBytes + RELAY_WANT_MARGIN > RELAY_LIMIT_BYTES) {
            base.copy(
                trimmed = true,
                note = t(R.string.relay_note_data) + base.byteSize.toString() + t(R.string.relay_bytes_exceeding_the_100kb_limit) +
                    t(R.string.relay_full_content_can_be_transferred_via) +
                    t(R.string.relay_media_assets_keep_source_paths_only)
            )
        } else {
            base.copy(
                trimmed = false,
                note = t(R.string.relay_full_notes_packaged) + base.byteSize.toString() + t(R.string.relay_bytes_within_the_100kb_limit) +
                    t(R.string.relay_media_assets_keep_source_paths_only)
            )
        }
    }

    fun toJson(pkg: RelayPackage): String = pkg.toJson().toString()

    /** 仅会话索引包：不带完整笔记内容，用于超限分享 / NFC 16KB 降级；保留内容指纹与配对码签名。 */
    fun toIndexJson(pkg: RelayPackage): String = toJson(pkg.copy(sessionsJson = "", trimmed = true))

    fun toWantJson(pkg: RelayPackage): String {
        if (!pkg.trimmed) return toJson(pkg)
        return toIndexJson(pkg)
    }

    /**
     * 配对码签名的原文：包元数据 + 内容指纹（checksum）。
     * 不含 note / trimmed / sessionsJson，三者在完整包与索引包之间会变化，
     * 而 checksum 覆盖完整 sessionsJson，因此内容被替换后签名必然失效。
     */
    fun authPayload(pkg: RelayPackage): String = listOf(
        pkg.version.toString(),
        pkg.packageId,
        pkg.createdAt.toString(),
        pkg.sessionId,
        pkg.sessionTitle,
        pkg.course,
        pkg.noteCount.toString(),
        pkg.doubtCount.toString(),
        pkg.byteSize.toString(),
        pkg.scrollOffset.toString(),
        pkg.distributedSessionId,
        pkg.checksum
    ).joinToString("\u0000")

    /** 用配对码为包签名，返回带 authSalt / auth 的新包。 */
    fun sign(pkg: RelayPackage, code: String): RelayPackage {
        val salt = RelayPairing.newSalt()
        return pkg.copy(authSalt = salt, auth = RelayPairing.sign(code, salt, authPayload(pkg)))
    }

    /** 包是否带有配对码签名（老版本或被剥离签名的包为 false）。 */
    fun hasAuth(pkg: RelayPackage): Boolean = pkg.auth.isNotEmpty() && pkg.authSalt.isNotEmpty()

    /** 校验配对码签名；配对码错误或内容被篡改返回 false。 */
    fun verifyAuth(pkg: RelayPackage, code: String): Boolean {
        if (!hasAuth(pkg)) return false
        return RelayPairing.verify(code, pkg.authSalt, authPayload(pkg), pkg.auth)
    }

    fun fromJson(json: String): RelayPackage? {
        if (json.isEmpty() || json.length > RELAY_MAX_JSON_CHARS * 2) return null
        val raw = parseJsonObject(json) ?: return null
        val version = raw.numberStrictOrNull("version")?.toInt() ?: return null
        if (version != RELAY_PACKAGE_VERSION) return null
        val stringFields = listOf(
            "packageId", "sessionId", "sessionTitle", "course",
            "sessionsJson", "checksum", "note", "distributedSessionId"
        )
        for (f in stringFields) if (raw.stringStrictOrNull(f) == null) return null
        val createdAt = raw.numberStrictOrNull("createdAt") ?: return null
        val noteCount = raw.numberStrictOrNull("noteCount") ?: return null
        val doubtCount = raw.numberStrictOrNull("doubtCount") ?: return null
        val byteSize = raw.numberStrictOrNull("byteSize") ?: return null
        val scrollOffset = raw.numberStrictOrNull("scrollOffset") ?: return null
        if (!createdAt.isFinite() || !noteCount.isFinite() || !doubtCount.isFinite() ||
            !byteSize.isFinite() || !scrollOffset.isFinite()
        ) return null
        val trimmed = raw.booleanStrictOrNull("trimmed") ?: return null
        if (createdAt <= 0 || noteCount < 0 || doubtCount < 0 || byteSize < 0 || scrollOffset < 0) return null
        val sessionsJson = raw.string("sessionsJson")
        if (sessionsJson.length > RELAY_MAX_JSON_CHARS) return null
        val checksum = raw.string("checksum")
        if (sessionsJson.isNotEmpty()) {
            if (checksum.isEmpty() || checksum != checksumOf(sessionsJson)) return null
        }
        return RelayPackage(
            version = version,
            packageId = raw.string("packageId"),
            createdAt = createdAt.toLong(),
            sessionId = raw.string("sessionId"),
            sessionTitle = raw.string("sessionTitle"),
            course = raw.string("course"),
            noteCount = noteCount.toInt(),
            doubtCount = doubtCount.toInt(),
            sessionsJson = sessionsJson,
            byteSize = byteSize.toInt(),
            trimmed = trimmed,
            scrollOffset = scrollOffset.toLong(),
            distributedSessionId = raw.string("distributedSessionId"),
            checksum = checksum,
            note = raw.string("note"),
            authSalt = raw.string("authSalt"),
            auth = raw.string("auth")
        )
    }

    suspend fun savePackage(pkg: RelayPackage): Boolean =
        SettingsStore.putString(KEY_RELAY_PACKAGE, toJson(pkg))

    suspend fun loadPackage(): RelayPackage? {
        val json = SettingsStore.getString(KEY_RELAY_PACKAGE, "")
        val pkg = fromJson(json) ?: return null
        if (System.currentTimeMillis() - pkg.createdAt > RELAY_PACKAGE_MAX_AGE_MS) return null
        return pkg
    }

    fun decodeSessions(json: String): List<StudySession>? {
        if (json.isEmpty() || json.length > RELAY_MAX_JSON_CHARS) return null
        return try {
            SessionStore.decode(json)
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
        var result = local
        for (inc in incoming) {
            if (inc.id.isEmpty()) continue
            val targetIndex = result.indexOfFirst { it.id == inc.id }
            result = if (targetIndex < 0) {
                result + inc.copy(device = deviceLabel)
            } else {
                result.toMutableList().also { it[targetIndex] = mergeSession(result[targetIndex], inc, deviceLabel) }
            }
        }
        return result
    }

    private fun mergeSession(local: StudySession, incoming: StudySession, deviceLabel: String): StudySession {
        val incomingIds = HashSet<String>()
        val mergedNotes = ArrayList<NoteItem>(incoming.notes.size + local.notes.size)
        for (note in incoming.notes) {
            incomingIds.add(note.id)
            mergedNotes.add(mergeNote(local.findNote(note.id), note))
        }
        for (note in local.notes) {
            if (!incomingIds.contains(note.id)) mergedNotes.add(note)
        }
        return StudySession(
            id = local.id,
            title = if (incoming.title.isNotEmpty()) incoming.title else local.title,
            course = if (incoming.course.isNotEmpty()) incoming.course else local.course,
            createdAt = if (local.createdAt > 0) local.createdAt else incoming.createdAt,
            device = deviceLabel,
            scene = if (incoming.scene.isNotEmpty()) SceneUtil.normalize(incoming.scene) else local.scene,
            notes = mergedNotes
        )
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

    // ===== 防重放：记录已导入过的 packageId =====

    /** 该 packageId 是否已经导入过（重复包必须拒绝）。标记存在 Room meta，与落库同事务维护。 */
    suspend fun isImported(packageId: String): Boolean {
        if (packageId.isEmpty()) return false
        return stateMutex.withLock {
            val backend = Storage.backend() ?: return@withLock false
            try {
                StoreMeta.importedIds(backend).any { it == packageId }
            } catch (e: Exception) {
                FlowLog.e("RelayService", "读取已导入包列表失败", e)
                false
            }
        }
    }

    /**
     * 单独记录 packageId 已导入（仅「只恢复会话索引」这类不落库的导入使用）。
     * 需要落库的导入请走 SessionStore.save(sessions, markImportedPackageId)，两边同事务。
     */
    suspend fun markImported(packageId: String): Boolean {
        if (packageId.isEmpty()) return false
        return stateMutex.withLock {
            val backend = Storage.backend() ?: return@withLock false
            try {
                backend.transaction { StoreMeta.markImportedInTransaction(backend, packageId) }
                true
            } catch (e: Exception) {
                FlowLog.e("RelayService", "记录已导入包失败", e)
                false
            }
        }
    }

    // ===== 配对码试错计数：按载荷指纹绑定并持久化 =====

    /** 该载荷已用掉的配对码试错次数；过期记录（超过接力包有效期）视为 0。 */
    suspend fun failedAttempts(fingerprint: String): Int {
        if (fingerprint.isEmpty()) return 0
        return stateMutex.withLock { readAttempts(fingerprint) }
    }

    /** 记录一次配对码错误，返回累计次数。 */
    suspend fun recordFailedAttempt(fingerprint: String): Int {
        if (fingerprint.isEmpty()) return 0
        return stateMutex.withLock {
            try {
                val now = System.currentTimeMillis()
                val entries = readAttemptEntries()
                    .filter { now - it.updatedAt <= RELAY_PACKAGE_MAX_AGE_MS }
                    .toMutableList()
                val index = entries.indexOfFirst { it.fingerprint == fingerprint }
                val next = if (index >= 0) {
                    AttemptEntry(fingerprint, entries[index].count + 1, now)
                } else {
                    AttemptEntry(fingerprint, 1, now)
                }
                if (index >= 0) entries[index] = next else entries.add(0, next)
                while (entries.size > RELAY_MAX_TRACKED_ENTRIES) entries.removeAt(entries.size - 1)
                SettingsStore.putString(
                    KEY_RELAY_CODE_ATTEMPTS,
                    entries.joinToString("\n") {
                        it.fingerprint + RELAY_ATTEMPT_FIELD_SEP + it.count + RELAY_ATTEMPT_FIELD_SEP + it.updatedAt
                    }
                )
                next.count
            } catch (e: Exception) {
                0
            }
        }
    }

    private suspend fun readAttempts(fingerprint: String): Int {
        val now = System.currentTimeMillis()
        return readAttemptEntries()
            .firstOrNull { it.fingerprint == fingerprint && now - it.updatedAt <= RELAY_PACKAGE_MAX_AGE_MS }
            ?.count ?: 0
    }

    private suspend fun readAttemptEntries(): List<AttemptEntry> {
        val raw = SettingsStore.getString(KEY_RELAY_CODE_ATTEMPTS, "")
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<AttemptEntry>()
        for (line in raw.split("\n")) {
            if (line.isEmpty()) continue
            val parts = line.split(RELAY_ATTEMPT_FIELD_SEP)
            if (parts.size != 3) continue
            val count = parts[1].toIntOrNull() ?: continue
            val updatedAt = parts[2].toLongOrNull() ?: continue
            if (parts[0].isEmpty() || count <= 0) continue
            out.add(AttemptEntry(parts[0], count, updatedAt))
        }
        return out
    }

    private fun toLogItems(json: String): List<RelayLogItem> {
        val result = ArrayList<RelayLogItem>()
        val arr = parseJsonArray(json) ?: return result
        for (o in arr.objects()) {
            result.add(RelayLogItem.fromJson(o))
        }
        return result
    }

    private fun logsToJson(logs: List<RelayLogItem>): String = buildJsonArray {
        for (l in logs) add(l.toJson())
    }.toString()

    suspend fun appendLog(item: RelayLogItem): Boolean {
        return logMutex.withLock {
            try {
                val json = SettingsStore.getString(KEY_RELAY_LOG, "[]")
                var logs = toLogItems(json).toMutableList()
                logs.add(0, item)
                if (logs.size > 20) logs = logs.take(20).toMutableList()
                SettingsStore.putString(KEY_RELAY_LOG, logsToJson(logs))
            } catch (e: Exception) {
                false
            }
        }
    }

    suspend fun loadLogs(): List<RelayLogItem> {
        val json = SettingsStore.getString(KEY_RELAY_LOG, "[]")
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
                val json = SettingsStore.getString(KEY_RELAY_LOG, "[]")
                val logs = toLogItems(json).toMutableList()
                if (index < 0 || index >= logs.size) return@withLock false
                logs.removeAt(index)
                SettingsStore.putString(KEY_RELAY_LOG, logsToJson(logs))
            } catch (e: Exception) {
                false
            }
        }
    }
}
