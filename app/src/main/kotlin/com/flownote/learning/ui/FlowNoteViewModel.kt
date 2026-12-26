package com.flownote.learning.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownote.learning.MainActivity
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.domain.NoteUseCases
import com.flownote.learning.domain.SessionEditor
import com.flownote.learning.domain.SessionUseCases
import com.flownote.learning.model.ColorSchemeService
import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.DeviceService
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.HapticService
import com.flownote.learning.model.LANG_ZH
import com.flownote.learning.model.MaterialStore
import com.flownote.learning.model.NfcRelayChannel
import com.flownote.learning.model.RelayChannel
import com.flownote.learning.model.RelayLogItem
import com.flownote.learning.model.RelayLogMode
import com.flownote.learning.model.RelayLogResult
import com.flownote.learning.model.RelayPackage
import com.flownote.learning.model.RelayService
import com.flownote.learning.model.RELAY_PACKAGE_MAX_AGE_MS
import com.flownote.learning.model.ReviewCardStore
import com.flownote.learning.model.ReviewReminderScheduler
import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.SpeechSession
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.ThemeModeService
import com.flownote.learning.model.VoiceCaptureService
import com.flownote.learning.model.VoiceRecordingSession
import com.flownote.learning.model.currentLanguage
import com.flownote.learning.model.normalizeLanguage
import com.flownote.learning.model.t
import com.flownote.learning.widget.ReviewWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/** NfcAdapter.ACTION_TAG_DISCOVERED 已弃用但清单仍在监听，这里保留等价的动作名。 */
private const val NFC_ACTION_TAG_DISCOVERED = "android.nfc.action.TAG_DISCOVERED"

data class PendingRelayImport(
    val raw: String,
    val channel: String,
    val sessionTitle: String,
    val noteCount: Int
)

/**
 * 应用级状态：界面通过 StateFlow 订阅，协程统一走 viewModelScope。
 * 语音/录音会话句柄与滚动位置保持为普通字段，避免高频回调触发重组。
 */
class FlowNoteViewModel(application: Application) : AndroidViewModel(application), SessionEditor {

    private val _sessions = MutableStateFlow<List<StudySession>>(emptyList())
    val sessions: StateFlow<List<StudySession>> = _sessions.asStateFlow()

    private val _activeId = MutableStateFlow("")
    val activeId: StateFlow<String> = _activeId.asStateFlow()

    private val _language = MutableStateFlow(LANG_ZH)
    val language: StateFlow<String> = _language.asStateFlow()

    private val _themeMode = MutableStateFlow(ThemeModeService.SYSTEM)
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    /** 触感反馈总开关：默认开启；关闭后 FlowHaptics 的所有震动调用直接跳过。 */
    private val _hapticEnabled = MutableStateFlow(true)
    val hapticEnabled: StateFlow<Boolean> = _hapticEnabled.asStateFlow()

    private val _colorMode = MutableStateFlow(ColorSchemeService.MODE_MONET)
    val colorMode: StateFlow<String> = _colorMode.asStateFlow()

    private val _seedColor = MutableStateFlow(ColorSchemeService.DEFAULT_SEED_COLOR)
    val seedColor: StateFlow<Int> = _seedColor.asStateFlow()

    private val _continueDevice = MutableStateFlow("")
    val continueDevice: StateFlow<String> = _continueDevice.asStateFlow()

    private val _relayStatus = MutableStateFlow("")
    val relayStatus: StateFlow<String> = _relayStatus.asStateFlow()

    private val _pendingScroll = MutableStateFlow(0)
    val pendingScroll: StateFlow<Int> = _pendingScroll.asStateFlow()

    private val _dataRev = MutableStateFlow(0)
    val dataRev: StateFlow<Int> = _dataRev.asStateFlow()

    private val _profileEnterRev = MutableStateFlow(0)
    val profileEnterRev: StateFlow<Int> = _profileEnterRev.asStateFlow()

    private val _libraryEnterRev = MutableStateFlow(0)
    val libraryEnterRev: StateFlow<Int> = _libraryEnterRev.asStateFlow()

    /** 桌面小组件点击「继续复习」时递增，要求主界面跳转到采集页并关闭浮层。 */
    private val _capturePageRequest = MutableStateFlow(0)
    val capturePageRequest: StateFlow<Int> = _capturePageRequest.asStateFlow()

    /** 采集页点击某条记录后，笔记页需要滚动定位到的笔记 id。 */
    private val _pendingNoteId = MutableStateFlow("")
    val pendingNoteId: StateFlow<String> = _pendingNoteId.asStateFlow()

    /** 采集页「最近采集」里被用户手动移除的记录（仅隐藏采集记录，不删除笔记）。 */
    private val _captureHiddenIds = MutableStateFlow<Set<String>>(emptySet())
    val captureHiddenIds: StateFlow<Set<String>> = _captureHiddenIds.asStateFlow()

    /** 外部分享/深链/NFC 收到的待确认接力包，必须经用户确认后才合并写入。 */
    private val _pendingRelayImport = MutableStateFlow<PendingRelayImport?>(null)
    val pendingRelayImport: StateFlow<PendingRelayImport?> = _pendingRelayImport.asStateFlow()

    /** 图片全屏预览：由主界面统一承载，配合 SharedTransitionLayout 做缩略图到全屏的共享元素转场。 */
    private val _previewImageUri = MutableStateFlow("")
    val previewImageUri: StateFlow<String> = _previewImageUri.asStateFlow()

    // 采集页语音会话：提升到应用级，切换 Tab 不打断正在进行的语音采集
    private val _voiceActive = MutableStateFlow(false)
    val voiceActive: StateFlow<Boolean> = _voiceActive.asStateFlow()

    private val _voicePaused = MutableStateFlow(false)
    val voicePaused: StateFlow<Boolean> = _voicePaused.asStateFlow()

    private val _voiceText = MutableStateFlow("")
    val voiceText: StateFlow<String> = _voiceText.asStateFlow()

    /** "zh-CN" / "en-US"；默认与界面语言一致，保持系统端侧识别可用 */
    private val _voiceLanguage = MutableStateFlow("zh-CN")
    val voiceLanguage: StateFlow<String> = _voiceLanguage.asStateFlow()

    /** 当前语音采集模式："" 无 / "realtime" 实时语音转写 / "record" 纯录音 */
    private val _voiceMode = MutableStateFlow("")
    val voiceMode: StateFlow<String> = _voiceMode.asStateFlow()

    private val _recordElapsedMs = MutableStateFlow(0L)
    val recordElapsedMs: StateFlow<Long> = _recordElapsedMs.asStateFlow()

    var voiceSession: SpeechSession? = null
    var recordSession: VoiceRecordingSession? = null
    var voiceTargetSessionId: String = ""
    var voiceStarting: Boolean = false
    var voiceStopping: Boolean = false

    var notesOffset: Int = 0
        private set

    /** 笔记懒列表恢复位置：首个可见项索引（与 notesOffset 组合使用）。 */
    var notesIndex: Int = 0
        private set

    private val relayMutex = Mutex()
    private val colorSettingsMutex = Mutex()
    private var activityRef: WeakReference<Activity>? = null
    private val widgetRefreshLock = Any()
    private var widgetRefreshRunning = false
    private var widgetRefreshQueued = false
    private var lastWidgetRefreshAt = 0L

    /** 用例层入口（由依赖容器创建并绑定到本 ViewModel 的会话状态）。 */
    val noteUseCases: NoteUseCases by lazy { AppContainer.noteUseCases(this) }
    val sessionUseCases: SessionUseCases by lazy { AppContainer.sessionUseCases(this) }

    override val currentSessions: List<StudySession> get() = _sessions.value

    override fun publishSessions(sessions: List<StudySession>) {
        _sessions.value = sessions
    }

    fun attachActivity(activity: Activity) {
        activityRef = WeakReference(activity)
    }

    suspend fun init() {
        updateLanguage(currentLanguage())
        val mode = ThemeModeService.load()
        updateThemeMode(mode)
        _hapticEnabled.value = HapticService.load()
        _colorMode.value = ColorSchemeService.loadMode()
        _seedColor.value = ColorSchemeService.loadSeed()

        // 存储读取与列表组装（groupBy/映射）都在 IO 线程完成，避免冷启动时占用主线程。
        val (saved, lastActive, hiddenRaw) = withContext(Dispatchers.IO) {
            val loaded = SessionStore.load()
            Triple(
                loaded,
                SettingsStore.getString("flownote_active_id", ""),
                SettingsStore.getString("flownote_capture_hidden", "")
            )
        }
        _sessions.value = saved
        if (saved.isNotEmpty()) {
            // 打开应用默认恢复上一次使用的会话（「上一个会话」），不存在时回落到最新会话
            _activeId.value = if (saved.any { it.id == lastActive }) lastActive else saved[0].id
        }
        withContext(Dispatchers.IO) { backfillConfirmedMaterials(saved) }
        _captureHiddenIds.value = hiddenRaw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    private suspend fun backfillConfirmedMaterials(sessions: List<StudySession>) {
        try {
            val records = ConfirmedNoteStore.all()
            if (records.isEmpty()) return
            // 对每条已确认记录对账镜像：补齐缺失或缺少 mirrorNoteId/lang/createdAt 的镜像。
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
            FlowLog.w("FlowNoteViewModel", "swallowed exception", e)
        }
    }

    fun updateSessions(list: List<StudySession>) {
        _sessions.value = list
    }

    /**
     * 会话唯一写入入口：按变换计算新快照并持久化，成功后替换内存状态。
     * 持久化失败时返回 false 且不改变任何状态，由调用方回滚其它存储。
     */
    override suspend fun commitSessions(transform: (List<StudySession>) -> List<StudySession>): Boolean {
        val next = transform(_sessions.value)
        if (next === _sessions.value) return true
        if (!SessionStore.save(next)) return false
        _sessions.value = next
        return true
    }

    fun updateActiveId(id: String) {
        _activeId.value = id
        viewModelScope.launch { SettingsStore.putString("flownote_active_id", id) }
    }

    fun requestOpenNote(noteId: String) {
        _pendingNoteId.value = noteId
    }

    fun consumePendingNoteId() {
        _pendingNoteId.value = ""
    }

    fun hideCaptureRecord(noteId: String) {
        if (noteId.isEmpty()) return
        val next = _captureHiddenIds.value + noteId
        _captureHiddenIds.value = next
        viewModelScope.launch {
            SettingsStore.putString("flownote_capture_hidden", next.joinToString("\n"))
        }
    }

    fun updateLanguage(lang: String) {
        val normalized = normalizeLanguage(lang)
        _language.value = normalized
        _voiceLanguage.value = if (normalized == "en-US") "en-US" else "zh-CN"
    }

    fun updateThemeMode(mode: String) {
        _themeMode.value = ThemeModeService.parse(mode)
    }

    fun updateHapticEnabled(enabled: Boolean) {
        _hapticEnabled.value = enabled
    }

    /** 取色模式与种子色写入串行化，避免快速切换时旧请求晚完成把状态覆盖回自定义模式。 */
    suspend fun updateColorMode(mode: String): Boolean = colorSettingsMutex.withLock {
        val normalized = ColorSchemeService.normalizeMode(mode)
        val saved = ColorSchemeService.saveMode(normalized)
        if (!saved) return@withLock false
        _colorMode.value = normalized
        refreshReviewWidget()
        true
    }

    suspend fun updateSeedColor(color: Int): Boolean = colorSettingsMutex.withLock {
        val opaque = (0xFF000000L or (color.toLong() and 0xFFFFFFL)).toInt()
        val saved = ColorSchemeService.saveSeed(opaque)
        if (!saved) return@withLock false
        _seedColor.value = opaque
        refreshReviewWidget()
        true
    }

    fun updateRelayStatus(status: String) {
        _relayStatus.value = status
    }

    fun requestCapturePage() {
        _capturePageRequest.value = _capturePageRequest.value + 1
    }

    fun consumeCapturePageRequest() {
        _capturePageRequest.value = 0
    }

    fun bumpLibraryEnterRev() {
        _libraryEnterRev.value = _libraryEnterRev.value + 1
    }

    fun bumpProfileEnterRev() {
        _profileEnterRev.value = _profileEnterRev.value + 1
    }

    fun setVoiceActive(value: Boolean) {
        _voiceActive.value = value
    }

    fun setVoicePaused(value: Boolean) {
        _voicePaused.value = value
    }

    fun setVoiceText(value: String) {
        _voiceText.value = value
    }

    fun setVoiceLanguage(value: String) {
        _voiceLanguage.value = value
    }

    fun setVoiceMode(value: String) {
        _voiceMode.value = value
    }

    fun setRecordElapsedMs(value: Long) {
        _recordElapsedMs.value = value
    }

    fun setPreviewImageUri(value: String) {
        _previewImageUri.value = value
    }

    /**
     * 刷新桌面小组件待复习数与主题配色，并在数据变化后重排复习提醒自动通知（后台线程执行避免阻塞主线程）。
     * - 刷新进行中再次请求只记一次待执行，结束后补跑一次，避免并发重复对账；
     * - [minIntervalMs] > 0 时，距上次刷新不足该间隔直接跳过（供 onResume / 配置变化等非数据变更触发使用）。
     */
    fun refreshReviewWidget(minIntervalMs: Long = 0L) {
        val now = System.currentTimeMillis()
        synchronized(widgetRefreshLock) {
            if (minIntervalMs > 0L && now - lastWidgetRefreshAt < minIntervalMs) return
            if (widgetRefreshRunning) {
                widgetRefreshQueued = true
                return
            }
            widgetRefreshRunning = true
            lastWidgetRefreshAt = now
        }
        val app = getApplication<Application>()
        val sessionsSnapshot = _sessions.value
        viewModelScope.launch(Dispatchers.IO) {
            try {
                try {
                    ReviewCardStore.sync(sessionsSnapshot)
                } catch (e: Exception) {
                    FlowLog.w("FlowNoteViewModel", "同步复习卡片失败", e)
                }
                try {
                    withContext(Dispatchers.Main) {
                        ReviewWidgetProvider.updateAll(app)
                    }
                } catch (e: Exception) {
                    FlowLog.w("FlowNoteViewModel", "刷新桌面小组件失败", e)
                }
                try {
                    ReviewReminderScheduler.reschedule(app)
                } catch (e: Exception) {
                    FlowLog.w("FlowNoteViewModel", "重排复习提醒失败", e)
                }
            } finally {
                var rerun = false
                synchronized(widgetRefreshLock) {
                    widgetRefreshRunning = false
                    if (widgetRefreshQueued) {
                        widgetRefreshQueued = false
                        rerun = true
                    }
                }
                if (rerun) refreshReviewWidget()
            }
        }
    }

    suspend fun persistNotesOffset() {
        SettingsStore.putString("flownote_notes_offset", notesOffset.toString())
    }

    fun updateContinueDevice(text: String) {
        _continueDevice.value = text
    }

    fun updateNotesPosition(index: Int, offset: Int) {
        notesIndex = index
        notesOffset = offset
    }

    fun applyPendingScroll(offset: Int) {
        _pendingScroll.value = offset
    }

    fun consumePendingScroll() {
        _pendingScroll.value = 0
    }

    fun resetRuntimeState() {
        voiceSession?.let { viewModelScope.launch { it.cancel() } }
        voiceSession = null
        try {
            recordSession?.cancel()
        } catch (e: Exception) {
            FlowLog.w("FlowNoteViewModel", "swallowed exception", e)
        }
        recordSession = null
        try {
            VoiceCaptureService.stop(getApplication())
        } catch (e: Exception) {
            FlowLog.w("FlowNoteViewModel", "swallowed exception", e)
        }
        _voiceActive.value = false
        _voicePaused.value = false
        _voiceText.value = ""
        _voiceMode.value = ""
        _recordElapsedMs.value = 0L
        voiceStarting = false
        voiceStopping = false
        voiceTargetSessionId = ""
        _pendingNoteId.value = ""
        _pendingRelayImport.value = null
        _previewImageUri.value = ""
        _captureHiddenIds.value = emptySet()
        _sessions.value = emptyList()
        _activeId.value = ""
        _continueDevice.value = ""
        _relayStatus.value = ""
        notesOffset = 0
        notesIndex = 0
        _pendingScroll.value = 0
        refreshReviewWidget()
        viewModelScope.launch {
            SettingsStore.putString("flownote_active_id", "")
            SettingsStore.putString("flownote_capture_hidden", "")
        }
        _dataRev.value = _dataRev.value + 1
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
            FlowLog.w("FlowNoteViewModel", "swallowed exception", e)
        }
    }

    fun localDeviceName(): String = try {
        Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
    } catch (e: Exception) {
        "Android"
    }

    /** 处理来自 Android 分享 / 深度链接 / JSON 文件 / NFC NDEF 的接力包。 */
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
            NfcAdapter.ACTION_NDEF_DISCOVERED, NFC_ACTION_TAG_DISCOVERED -> {
                channel = RelayChannel.NFC
                val messages = IntentCompat.getParcelableArrayExtra(
                    intent, NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java
                )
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
        _pendingRelayImport.value = PendingRelayImport(
            raw = raw,
            channel = channel,
            sessionTitle = pkg.sessionTitle,
            noteCount = pkg.noteCount
        )
        return true
    }

    fun dismissPendingRelayImport() {
        _pendingRelayImport.value = null
    }

    suspend fun confirmPendingRelayImport(): Boolean {
        val pending = _pendingRelayImport.value ?: return false
        _pendingRelayImport.value = null
        val ok = applyIncomingRelayJson(pending.raw, pending.channel)
        if (!ok) updateRelayStatus(t(R.string.app_relay_package_data_is_corrupted_and))
        return ok
    }

    /**
     * 多通道统一入口：把任一通道（分享 / Wi-Fi / 蓝牙 / NFC / 深度链接）收到的接力包 JSON
     * 解析、校验、合并恢复并记录日志。返回是否已处理。
     */
    suspend fun applyIncomingRelayJson(raw: String?, channel: String = RelayChannel.LOCAL, peerName: String = ""): Boolean {
        if (raw.isNullOrBlank()) return false
        return relayMutex.withLock {
            val pkg: RelayPackage = withContext(Dispatchers.Default) { RelayService.fromJson(raw.trim()) } ?: run {
                FlowLog.w("FlowNoteViewModel", "relay parse failed: " + raw.take(200))
                return@withLock false
            }
            if (System.currentTimeMillis() - pkg.createdAt > RELAY_PACKAGE_MAX_AGE_MS) return@withLock false
            val localName = localDeviceName()
            val restored = withContext(Dispatchers.Default) { RelayService.restoreSessions(pkg) }
            if (restored != null && restored.isNotEmpty()) {
                val baseSessions = _sessions.value
                val merged = withContext(Dispatchers.Default) {
                    RelayService.mergeSessions(baseSessions, restored, localName)
                }
                if (!SessionStore.save(merged)) {
                    updateRelayStatus(t(R.string.app_receive_failed_failed_to_save_locally))
                    return@withLock true
                }
                updateSessions(merged)
                val synced = ConfirmedNoteStore.syncFromSessions(merged)
                if (RelayService.hasSession(merged, pkg.sessionId)) updateActiveId(pkg.sessionId)
                if (pkg.scrollOffset > 0) applyPendingScroll(pkg.scrollOffset.toInt())
                updateContinueDevice(t(R.string.app_continued_on_0, localName))
                updateRelayStatus(
                    if (synced) t(R.string.app_restored_0_notes_from_another_device, restored.sumOf { it.notes.size }.toString())
                    else t(R.string.app_notes_restored_but_syncing_the_confirmed)
                )
                refreshReviewWidget()
                // 只有实际恢复了笔记内容才写入最近接力记录；没有实质性接收到内容不记录
                val receivedCount = restored.sumOf { it.notes.size }
                if (receivedCount > 0) {
                    RelayService.appendLog(
                        RelayLogItem(
                            RelayService.formatTime(System.currentTimeMillis()),
                            peerName.ifEmpty { t(R.string.app_other_device) }, localDeviceName(),
                            RelayLogMode.RECEIVE, pkg.noteCount, pkg.byteSize, RelayLogResult.RESTORED, channel
                        )
                    )
                }
                return@withLock true
            }
            // 仅会话索引（NFC 超限裁剪 / 分享裁剪等）：切换会话并如实提示，不写入最近记录
            if (RelayService.hasSession(_sessions.value, pkg.sessionId)) updateActiveId(pkg.sessionId)
            updateContinueDevice(t(R.string.app_continued_on_0, localName))
            updateRelayStatus(t(R.string.app_only_session_index_restored_the_package))
            true
        }
    }
}
