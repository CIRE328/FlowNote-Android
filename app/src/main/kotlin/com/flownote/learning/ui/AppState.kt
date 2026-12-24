package com.flownote.learning.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flownote.learning.MainActivity
import com.flownote.learning.model.AppStorage
import com.flownote.learning.model.ColorSchemeService
import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.DeviceService
import com.flownote.learning.model.DistributedSyncService
import com.flownote.learning.model.HapticService
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LANG_STORAGE_KEY
import com.flownote.learning.model.LANG_ZH
import com.flownote.learning.model.MaterialStore
import com.flownote.learning.model.NfcRelayChannel
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.RelayChannel
import com.flownote.learning.model.RelayLogItem
import com.flownote.learning.model.RelayLogMode
import com.flownote.learning.model.RelayLogResult
import com.flownote.learning.model.RelayPackage
import com.flownote.learning.model.RelayService
import com.flownote.learning.model.RELAY_PACKAGE_MAX_AGE_MS
import com.flownote.learning.model.ReviewCardStore
import com.flownote.learning.model.ReviewReminderScheduler
import com.flownote.learning.model.VoiceCaptureService
import com.flownote.learning.model.VoiceRecordingSession
import com.flownote.learning.model.SpeechSession
import com.flownote.learning.model.StorageService
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.ThemeModeService
import com.flownote.learning.model.normalizeLanguage
import com.flownote.learning.model.t
import com.flownote.learning.widget.ReviewWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

data class PendingRelayImport(
    val raw: String,
    val channel: String,
    val sessionTitle: String,
    val noteCount: Int
)

object AppState {
    var ready by mutableStateOf(false)
    var sessions by mutableStateOf<List<StudySession>>(emptyList())
        private set
    var activeId by mutableStateOf("")
        private set
    var rev by mutableStateOf(0)
    var language by mutableStateOf(LANG_ZH)
        private set
    var themeMode by mutableStateOf(ThemeModeService.SYSTEM)
        private set
    /** 触感反馈总开关：默认开启；关闭后 FlowHaptics 的所有震动调用直接跳过。 */
    var hapticEnabled by mutableStateOf(true)
        private set
    var colorMode by mutableStateOf(ColorSchemeService.MODE_MONET)
        private set
    var seedColor by mutableStateOf(ColorSchemeService.DEFAULT_SEED_COLOR)
        private set
    var continueDevice by mutableStateOf("")
        private set
    var relayStatus by mutableStateOf("")
        private set
    var pendingScroll by mutableStateOf(0)
    var notesOffset: Int = 0
        private set
    /** 笔记懒列表恢复位置：首个可见项索引（与 notesOffset 组合使用）。 */
    var notesIndex: Int = 0
        private set
    var dataRev by mutableStateOf(0)
    var profileEnterRev by mutableStateOf(0)
    var libraryEnterRev by mutableStateOf(0)
    /** 桌面小组件点击「继续复习」时递增，要求主界面跳转到采集页并关闭浮层。 */
    var capturePageRequest by mutableStateOf(0)
        private set
    var pendingDoSync by mutableStateOf("")
    /** 采集页点击某条记录后，笔记页需要滚动定位到的笔记 id。 */
    var pendingNoteId by mutableStateOf("")
        private set
    /** 采集页「最近采集」里被用户手动移除的记录（仅隐藏采集记录，不删除笔记）。 */
    var captureHiddenIds by mutableStateOf<Set<String>>(emptySet())
        private set
    /** 外部分享/深链/NFC 收到的待确认接力包，必须经用户确认后才合并写入。 */
    var pendingRelayImport by mutableStateOf<PendingRelayImport?>(null)
        private set
    /** 图片全屏预览：由主界面统一承载，配合 SharedTransitionLayout 做缩略图到全屏的共享元素转场。 */
    var previewImageUri by mutableStateOf("")
    private val relayMutex = Mutex()
    private val colorSettingsMutex = Mutex()

    // 采集页语音会话：提升到应用级，切换 Tab 不打断正在进行的语音采集
    var voiceActive by mutableStateOf(false)
    var voicePaused by mutableStateOf(false)
    var voiceText by mutableStateOf("")
    /** "zh-CN" / "en-US"；默认与界面语言一致，保持系统端侧识别可用 */
    var voiceLanguage by mutableStateOf("zh-CN")
    /** 当前语音采集模式："" 无 / "realtime" 实时语音转写 / "record" 纯录音 */
    var voiceMode by mutableStateOf("")
    var recordElapsedMs by mutableStateOf(0L)
    var voiceSession: SpeechSession? = null
    var recordSession: VoiceRecordingSession? = null
    var voiceTargetSessionId: String = ""
    var voiceStarting: Boolean = false
    var voiceStopping: Boolean = false

    val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var activityRef: WeakReference<Activity>? = null

    fun attachActivity(activity: Activity) {
        activityRef = WeakReference(activity)
    }

    fun currentActivity(): Activity? = activityRef?.get()

    suspend fun init(context: Context) {
        val lang = I18nService.load()
        updateLanguage(lang)
        val mode = ThemeModeService.load()
        updateThemeMode(mode)
        hapticEnabled = HapticService.load()
        colorMode = ColorSchemeService.loadMode()
        seedColor = ColorSchemeService.loadSeed()
        AppStorage.setOrCreate("flownote_continue_device", "")
        AppStorage.setOrCreate("flownote_relay_status", "")
        AppStorage.setOrCreate("flownote_notes_offset", 0L)
        AppStorage.setOrCreate("flownote_pending_scroll", 0)
        AppStorage.setOrCreate("flownote_pending_dosync", "")

        val saved = StorageService.loadSessions()
        sessions = saved
        AppStorage.setOrCreate("flownote_sessions", saved)
        if (saved.isNotEmpty()) {
            // 打开应用默认恢复上一次使用的会话（「上一个会话」），不存在时回落到最新会话
            val lastActive = StorageService.getString("flownote_active_id", "")
            activeId = if (saved.any { it.id == lastActive }) lastActive else saved[0].id
            AppStorage.setOrCreate("flownote_active_id", activeId)
        }
        backfillConfirmedMaterials(saved)
        val hiddenRaw = StorageService.getString("flownote_capture_hidden", "")
        captureHiddenIds = hiddenRaw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        ready = true
    }

    private suspend fun backfillConfirmedMaterials(sessions: List<StudySession>) {
        try {
            val records = ConfirmedNoteStore.all()
            if (records.isEmpty()) return
            // 对每条已确认记录对账镜像：既能补齐缺失镜像，也能迁移旧版缺 mirrorNoteId/lang/createdAt 的记录。
            for (r in records) {
                for (s in sessions) {
                    val found = s.notes.firstOrNull { it.id == r.noteId }
                    if (found != null) {
                        MaterialStore.ensureFromNote(found, r.course, r.scene, s.createdAt)
                        break
                    }
                }
            }
        } catch (e: Exception) {
        }
    }

    fun updateSessions(list: List<StudySession>) {
        sessions = ArrayList(list)
        AppStorage.setOrCreate("flownote_sessions", sessions)
        rev++
    }

    fun touchSessions() {
        sessions = ArrayList(sessions)
        AppStorage.setOrCreate("flownote_sessions", sessions)
        rev++
    }

    fun updateActiveId(id: String) {
        activeId = id
        AppStorage.setOrCreate("flownote_active_id", id)
        scope.launch { StorageService.putStringChecked("flownote_active_id", id) }
    }

    fun requestOpenNote(noteId: String) {
        pendingNoteId = noteId
    }

    fun consumePendingNoteId() {
        pendingNoteId = ""
    }

    fun hideCaptureRecord(noteId: String) {
        if (noteId.isEmpty()) return
        val next = captureHiddenIds + noteId
        captureHiddenIds = next
        scope.launch {
            StorageService.putStringChecked("flownote_capture_hidden", next.joinToString("\n"))
        }
    }

    fun updateLanguage(lang: String) {
        language = normalizeLanguage(lang)
        AppStorage.setOrCreate(LANG_STORAGE_KEY, language)
        voiceLanguage = if (language == "en-US") "en-US" else "zh-CN"
    }

    fun updateThemeMode(mode: String) {
        themeMode = ThemeModeService.parse(mode)
        AppStorage.setOrCreate("flownote_theme_mode", themeMode)
    }

    fun updateHapticEnabled(enabled: Boolean) {
        hapticEnabled = enabled
    }

    /** 取色模式与种子色写入串行化，避免快速切换时旧请求晚完成把状态覆盖回自定义模式。 */
    suspend fun updateColorMode(mode: String): Boolean = colorSettingsMutex.withLock {
        val normalized = ColorSchemeService.normalizeMode(mode)
        val saved = ColorSchemeService.saveMode(normalized)
        if (!saved) return@withLock false
        colorMode = normalized
        refreshReviewWidget()
        true
    }

    suspend fun updateSeedColor(color: Int): Boolean = colorSettingsMutex.withLock {
        val opaque = (0xFF000000L or (color.toLong() and 0xFFFFFFL)).toInt()
        val saved = ColorSchemeService.saveSeed(opaque)
        if (!saved) return@withLock false
        seedColor = opaque
        refreshReviewWidget()
        true
    }

    fun updateRelayStatus(status: String) {
        relayStatus = status
        AppStorage.setOrCreate("flownote_relay_status", status)
    }

    fun requestCapturePage() {
        capturePageRequest++
    }

    fun consumeCapturePageRequest() {
        capturePageRequest = 0
    }

    /** 刷新桌面小组件待复习数与主题配色，并在数据变化后重排复习提醒自动通知（后台线程执行避免阻塞主线程）。 */
    fun refreshReviewWidget() {
        val app = activityRef?.get()?.applicationContext ?: return
        val sessionsSnapshot = sessions
        scope.launch(Dispatchers.IO) {
            try {
                ReviewCardStore.sync(sessionsSnapshot)
            } catch (e: Exception) {
            }
            try {
                withContext(Dispatchers.Main) {
                    ReviewWidgetProvider.updateAll(app)
                }
            } catch (e: Exception) {
            }
            try {
                ReviewReminderScheduler.reschedule(app)
            } catch (e: Exception) {
            }
        }
    }

    suspend fun persistNotesOffset() {
        StorageService.putStringChecked("flownote_notes_offset", notesOffset.toString())
    }

    fun updateContinueDevice(text: String) {
        continueDevice = text
        AppStorage.setOrCreate("flownote_continue_device", text)
    }

    fun updateNotesOffset(offset: Int) {
        // 滚动过程中每帧都会回调，保持为普通字段，避免触发 Compose 快照写入与全局重组。
        notesOffset = offset
    }

    fun updateNotesPosition(index: Int, offset: Int) {
        notesIndex = index
        notesOffset = offset
    }

    fun applyPendingScroll(offset: Int) {
        pendingScroll = 0
        pendingScroll = offset
    }

    fun consumePendingScroll() {
        pendingScroll = 0
        AppStorage.setOrCreate("flownote_pending_scroll", 0)
    }

    fun resetRuntimeState() {
        voiceSession?.let { scope.launch { it.cancel() } }
        voiceSession = null
        try {
            recordSession?.cancel()
        } catch (e: Exception) {
        }
        recordSession = null
        activityRef?.get()?.applicationContext?.let { ctx ->
            try {
                VoiceCaptureService.stop(ctx)
            } catch (e: Exception) {
            }
        }
        voiceActive = false
        voicePaused = false
        voiceText = ""
        voiceMode = ""
        recordElapsedMs = 0L
        voiceStarting = false
        voiceStopping = false
        voiceTargetSessionId = ""
        pendingNoteId = ""
        pendingRelayImport = null
        previewImageUri = ""
        captureHiddenIds = emptySet()
        sessions = emptyList()
        activeId = ""
        continueDevice = ""
        relayStatus = ""
        notesOffset = 0
        notesIndex = 0
        pendingScroll = 0
        pendingDoSync = ""
        AppStorage.setOrCreate("flownote_sessions", emptyList<StudySession>())
        AppStorage.setOrCreate("flownote_active_id", "")
        AppStorage.setOrCreate("flownote_continue_device", "")
        AppStorage.setOrCreate("flownote_relay_status", "")
        AppStorage.setOrCreate("flownote_notes_offset", 0L)
        AppStorage.setOrCreate("flownote_pending_scroll", 0)
        AppStorage.setOrCreate("flownote_pending_dosync", "")
        DistributedSyncService.resetAll()
        refreshReviewWidget()
        scope.launch {
            StorageService.putStringChecked("flownote_active_id", "")
            StorageService.putStringChecked("flownote_capture_hidden", "")
        }
        dataRev++
    }

    fun restartApp(context: Context) {
        try {
            val activity = activityRef?.get()
            if (activity != null) {
                val intent = Intent(activity, MainActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                activity.startActivity(intent)
                activity.finishAffinity()
            } else {
                val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
                if (intent != null) {
                    intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    context.startActivity(intent)
                }
            }
        } catch (e: Exception) {
        }
    }

    fun localDeviceName(): String = try {
        Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
    } catch (e: Exception) {
        "Android"
    }

    /** 处理来自 Android 分享 / 深度链接 / JSON 文件 / NFC NDEF 的接力包。 */
    @Suppress("DEPRECATION")
    suspend fun handleRelayIntent(intent: Intent?, context: Context? = null): Boolean {
        if (intent == null) return false
        var channel = RelayChannel.SHARE
        val raw: String? = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> {
                val uri = intent.data
                if (uri != null && uri.scheme == "flownote") {
                    uri.getQueryParameter("package")
                } else if (uri != null && context != null) {
                    channel = RelayChannel.FILE
                    withContext(Dispatchers.IO) {
                        DeviceService.readUriTextLimited(context, uri.toString(), 2 * 1024 * 1024)
                    }
                } else null
            }
            NfcAdapter.ACTION_NDEF_DISCOVERED, NfcAdapter.ACTION_TAG_DISCOVERED -> {
                channel = RelayChannel.NFC
                @Suppress("DEPRECATION")
                val messages = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
                var payload: String? = null
                if (messages != null) {
                    for (item in messages) {
                        if (item is NdefMessage) {
                            payload = NfcRelayChannel.parseNdefMessage(item)
                            if (!payload.isNullOrEmpty()) break
                        }
                    }
                }
                payload
            }
            else -> intent.getStringExtra("relayPackage")
        }
        if (raw.isNullOrBlank()) return false
        val pkg = withContext(Dispatchers.Default) { RelayService.fromJson(raw.trim()) } ?: return false
        if (System.currentTimeMillis() - pkg.createdAt > RELAY_PACKAGE_MAX_AGE_MS) return false
        pendingRelayImport = PendingRelayImport(
            raw = raw,
            channel = channel,
            sessionTitle = pkg.sessionTitle,
            noteCount = pkg.noteCount
        )
        return true
    }

    fun dismissPendingRelayImport() {
        pendingRelayImport = null
    }

    suspend fun confirmPendingRelayImport(): Boolean {
        val pending = pendingRelayImport ?: return false
        pendingRelayImport = null
        val ok = applyIncomingRelayJson(pending.raw, pending.channel)
        if (!ok) updateRelayStatus(t("接力包数据异常，无法恢复，请重新发起接力"))
        return ok
    }

    /** 本地接力接收等调用方复用同一把锁，保证读-合并-落盘-刷新确认库的原子顺序。 */
    suspend fun <T> withRelayLock(block: suspend () -> T): T = relayMutex.withLock { block() }

    /**
     * 多通道统一入口：把任一通道（分享 / Wi-Fi / 蓝牙 / NFC / 深度链接）收到的接力包 JSON
     * 解析、校验、合并恢复并记录日志。返回是否已处理。
     */
    suspend fun applyIncomingRelayJson(raw: String?, channel: String = RelayChannel.LOCAL, peerName: String = ""): Boolean {
        if (raw.isNullOrBlank()) return false
        return relayMutex.withLock {
            val pkg: RelayPackage = withContext(Dispatchers.Default) { RelayService.fromJson(raw.trim()) } ?: run {
                android.util.Log.w("FlowNote", "relay parse failed: " + raw.take(200))
                return@withLock false
            }
            if (System.currentTimeMillis() - pkg.createdAt > RELAY_PACKAGE_MAX_AGE_MS) return@withLock false
            val localName = localDeviceName()
            val restored = withContext(Dispatchers.Default) { RelayService.restoreSessions(pkg) }
            if (restored != null && restored.isNotEmpty()) {
                val baseSessions = sessions
                val merged = withContext(Dispatchers.Default) {
                    RelayService.mergeSessions(baseSessions, restored, localName)
                }
                if (!StorageService.saveSessionsChecked(merged)) {
                    updateRelayStatus(t("接收失败：保存到本机失败，请稍后重试"))
                    return@withLock true
                }
                updateSessions(merged)
                val synced = ConfirmedNoteStore.syncFromSessions(merged)
                if (RelayService.hasSession(merged, pkg.sessionId)) updateActiveId(pkg.sessionId)
                if (pkg.scrollOffset > 0) applyPendingScroll(pkg.scrollOffset.toInt())
                updateContinueDevice(t("已在{0}接续", localName))
                updateRelayStatus(
                    if (synced) t("已从其他设备恢复 {0} 条笔记", restored.sumOf { it.notes.size }.toString())
                    else t("已恢复笔记，但确认库同步失败，请在笔记页重新确认")
                )
                refreshReviewWidget()
                // 只有实际恢复了笔记内容才写入最近接力记录；没有实质性接收到内容不记录
                val receivedCount = restored.sumOf { it.notes.size }
                if (receivedCount > 0) {
                    RelayService.appendLog(
                        RelayLogItem(
                            RelayService.formatTime(System.currentTimeMillis()),
                            peerName.ifEmpty { t("其他设备") }, localDeviceName(),
                            RelayLogMode.RECEIVE, pkg.noteCount, pkg.byteSize, RelayLogResult.RESTORED, channel
                        )
                    )
                }
                return@withLock true
            }
            // 仅会话索引（NFC 超限裁剪 / 分享裁剪等）：切换会话并如实提示，不写入最近记录
            if (RelayService.hasSession(sessions, pkg.sessionId)) updateActiveId(pkg.sessionId)
            updateContinueDevice(t("已在{0}接续", localName))
            updateRelayStatus(t("仅恢复会话索引，接力包未携带完整笔记"))
            true
        }
    }
}
