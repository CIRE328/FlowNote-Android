package com.flownote.learning.domain

import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.RELAY_LIMIT_BYTES
import com.flownote.learning.model.RELAY_PACKAGE_MAX_AGE_MS
import com.flownote.learning.model.RelayCrypto
import com.flownote.learning.model.RelayLogItem
import com.flownote.learning.model.RelayPackage
import com.flownote.learning.model.RelayPairing
import com.flownote.learning.model.RelayService
import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.StudySession

/**
 * 接力用例：把接力包的打包 / 签名 / 验签 / 持久化、配对码读写与接力日志读写从界面层收拢到一处。
 *
 * 本阶段为薄封装：参数、返回值、suspend 属性与调用顺序都与原界面层调用逐字一致，
 * 真正的实现仍在 [RelayService] / [RelayPairing] / [SessionStore] 内，配对试错与防重放语义不变。
 */
class RelayUseCases(private val editor: SessionEditor) {

    // ===== 协议常量 =====

    /** 单个接力包的体积上限（100 KB）。 */
    val limitBytes: Int get() = RELAY_LIMIT_BYTES

    /** 接力包有效期（7 天），同时也是配对码试错记录的过期窗口。 */
    val packageMaxAgeMs: Long get() = RELAY_PACKAGE_MAX_AGE_MS

    /** 接收端单个接力包允许的配对码试错次数，超过即作废。 */
    val maxPairingAttempts: Int get() = RelayPairing.MAX_ATTEMPTS

    // ===== 配对码 =====

    /** 当前生效的配对码；未生成或已过期返回 null。 */
    fun currentPairingCode(): String? = RelayPairing.current()

    /** 当前配对码剩余有效时间（毫秒）；无有效码返回 0。 */
    fun pairingRemainingMs(): Long = RelayPairing.remainingMs()

    /** 重新生成并启用一个新的配对码。 */
    fun rotatePairingCode(): String = RelayPairing.rotate()

    // ===== 打包 / 签名 / 验签 =====

    /** 将会话列表编码为接力传输用的 JSON 文本。 */
    fun encodeSessions(sessions: List<StudySession>): String = SessionStore.encode(sessions)

    /** 文本内容指纹（FNV-1a），用于判断会话内容是否已变化。 */
    fun checksumOf(text: String): String = RelayService.checksumOf(text)

    /** 文本的 UTF-8 字节数。 */
    fun byteSize(text: String): Int = RelayService.byteSize(text)

    /** 按当前会话打包（超限自动降级为索引包）。 */
    fun build(sessions: List<StudySession>, activeId: String, scrollOffset: Long = 0L): RelayPackage =
        RelayService.build(sessions, activeId, scrollOffset)

    /** 用配对码为包签名，返回带 authSalt / auth 的新包。 */
    fun sign(pkg: RelayPackage, code: String): RelayPackage = RelayService.sign(pkg, code)

    /** 校验配对码签名；配对码错误或内容被篡改返回 false。 */
    fun verifyAuth(pkg: RelayPackage, code: String): Boolean = RelayService.verifyAuth(pkg, code)

    /** 接力包序列化为 JSON 文本。 */
    fun toJson(pkg: RelayPackage): String = RelayService.toJson(pkg)

    // ===== 包持久化 =====

    /** 保存最近一次发出的接力包。 */
    suspend fun savePackage(pkg: RelayPackage): Boolean = RelayService.savePackage(pkg)

    /** 读取最近一次发出的接力包；不存在或已过期返回 null。 */
    suspend fun loadPackage(): RelayPackage? = RelayService.loadPackage()

    // ===== 防重放 / 配对码试错计数 =====

    /** 该 packageId 是否已经导入过（重复包必须拒绝）。 */
    suspend fun isImported(packageId: String): Boolean = RelayService.isImported(packageId)

    /** 单独记录 packageId 已导入（仅「只恢复会话索引」这类不落库的导入使用）。 */
    suspend fun markImported(packageId: String): Boolean = RelayService.markImported(packageId)

    /** 该载荷已用掉的配对码试错次数；过期记录视为 0。 */
    suspend fun failedAttempts(fingerprint: String): Int = RelayService.failedAttempts(fingerprint)

    /** 记录一次配对码错误，返回累计次数。 */
    suspend fun recordFailedAttempt(fingerprint: String): Int = RelayService.recordFailedAttempt(fingerprint)

    /** 会话列表中是否已存在该会话 id。 */
    fun hasSession(sessions: List<StudySession>, sessionId: String): Boolean =
        RelayService.hasSession(sessions, sessionId)

    // ===== 接力日志 =====

    /** 读取接力日志（最多保留最近 20 条）。 */
    suspend fun loadLogs(): List<RelayLogItem> = RelayService.loadLogs()

    /** 追加一条接力日志。 */
    suspend fun appendLog(item: RelayLogItem): Boolean = RelayService.appendLog(item)

    /** 仅删除一条接力日志记录，不改动会话、笔记或已传输的数据。 */
    suspend fun removeLogAt(index: Int): Boolean = RelayService.removeLogAt(index)

    /** 日志时间格式化。 */
    fun formatTime(ts: Long): String = RelayService.formatTime(ts)

    /** 日志方向文案（发送 / 接收）。 */
    fun logModeLabel(mode: String): String = RelayService.logModeLabel(mode)

    /** 日志通道文案（Wi-Fi / 蓝牙 / NFC / 分享 / 文件 / 本机）。 */
    fun logChannelLabel(channel: String): String = RelayService.logChannelLabel(channel)

    /** 日志结果文案（已打包 / 超限 / 已恢复 …）。 */
    fun logResultLabel(result: String): String = RelayService.logResultLabel(result)

    /** 该日志是否为接收方向。 */
    fun isReceiveLog(mode: String): Boolean = RelayService.isReceiveLog(mode)

    // ===== 接收端解析 / 密文信封 =====

    /** 载荷是否为配对码密封的密文信封（传输通道只允许密文）。 */
    fun isEnvelope(text: String): Boolean = RelayCrypto.isEnvelope(text)

    /** 载荷指纹：试错次数按它绑定并持久化，重复入队或重启都无法重置。 */
    fun fingerprint(text: String): String = RelayCrypto.fingerprint(text)

    /** 用配对码解封密文信封；配对码错误返回 null。 */
    fun openEnvelope(code: String, envelope: String): String? = RelayCrypto.open(code, envelope)

    /** 解析接力包 JSON；结构非法返回 null。 */
    fun fromJson(json: String): RelayPackage? = RelayService.fromJson(json)

    /** 包是否带有签名材料（未签名的包一律拒绝）。 */
    fun hasAuth(pkg: RelayPackage): Boolean = RelayService.hasAuth(pkg)

    /** 还原包内会话；包损坏返回 null。 */
    fun restoreSessions(pkg: RelayPackage): List<StudySession>? = RelayService.restoreSessions(pkg)

    /** 把外来会话合并进本地快照。 */
    fun mergeSessions(
        local: List<StudySession>,
        incoming: List<StudySession>,
        deviceLabel: String
    ): List<StudySession> = RelayService.mergeSessions(local, incoming, deviceLabel)

    /**
     * 合并结果与「已导入」标记在同一事务落库：崩溃不会留下「笔记已存、标记没写」的窗口。
     * 落盘失败必须返回 false——返回 true 会被记为已导入，同一包再也无法重试。
     */
    suspend fun saveMergedSessions(sessions: List<StudySession>, markImportedPackageId: String): Boolean =
        SessionStore.save(sessions, markImportedPackageId)

    /** 合并后同步确认库，返回是否同步成功。 */
    suspend fun syncConfirmedFromSessions(sessions: List<StudySession>): Boolean =
        ConfirmedNoteStore.syncFromSessions(sessions)
}
