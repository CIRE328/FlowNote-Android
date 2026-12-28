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
import com.flownote.learning.data.Storage
import com.flownote.learning.data.StorageState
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
import com.flownote.learning.model.RelayCrypto
import com.flownote.learning.model.RelayLogItem
import com.flownote.learning.model.RelayLogMode
import com.flownote.learning.model.RelayLogResult
import com.flownote.learning.model.RelayPackage
import com.flownote.learning.model.RelayPairing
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
    val peer: String,
    val sessionTitle: String,
    val noteCount: Int,
    /** [raw] 是否为配对码密封的密文信封（传输通道投递的都是密文，需在确认时解封）。 */
    val encrypted: Boolean = false
)

/** 接收端确认接力包的结果：配对码错误时弹窗保持打开并提示剩余次数。 */
sealed interface RelayConfirmResult {
    data object Imported : RelayConfirmResult
    data class WrongCode(val remainingAttempts: Int) : RelayConfirmResult
    /** 包未签名、已过期、试错次数用尽或保存失败：弹窗关闭。 */
    data object Rejected : RelayConfirmResult
}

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

    /** 本地存储状态：不可用时界面必须明确提示，而不是让读取失败表现为「数据被清空」。 */
    val storageState: StateFlow<StorageState> = Storage.state

    private val _storageWarningDismissed = MutableStateFlow(false)
    val storageWarningDismissed: StateFlow<Boolean> = _storageWarningDismissed.asStateFlow()

    fun dismissStorageWarning() {
        _storageWarningDismissed.value = true
    }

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

    /**
     * 语音/录音会话句柄：跨线程可见（识别回调来自独立线程）。
     * 启停的互斥由 [tryBeginVoiceTransition] / [endVoiceTransition] 保证，
     * 这两个布尔值只作为界面忙碌态的提示，不能当作并发守卫。
     */
    @Volatile
    var voiceSession: SpeechSession? = null

    @Volatile
    var recordSession: VoiceRecordingSession? = null

    @Volatile
    var voiceTargetSessionId: String = ""

    @Volatile
    var voiceStarting: Boolean = false

    @Volatile
    var voiceStopping: Boolean = false

    /** 语音启动/停止的互斥锁：任一过渡进行中时不再接受新的启动或停止请求。 */
    private val voiceTransitionMutex = Mutex()

    /** 原子抢占语音启停权；已有过渡在进行时返回 false。 */
    fun tryBeginVoiceTransition(): Boolean = voiceTransitionMutex.tryLock()

    fun endVoiceTransition() {
        voiceTransitionMutex.unlock()
    }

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
                        MaterialStore.ensureFromNote(found, r.course, r.scene, s.createdAt, s.id)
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
                        ReviewWidgetProvider.updateAll(app, sessionsSnapshot)
                    }
                } catch (e: Exception) {
                    FlowLog.w("FlowNoteViewModel", "刷新桌面小组件失败", e)
                }
                try {
                    ReviewReminderScheduler.reschedule(app, sessionsSnapshot = sessionsSnapshot)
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
        return queueIncomingRelay(raw.trim(), channel)
    }

    fun dismissPendingRelayImport() {
        _pendingRelayImport.value = null
    }

    /**
     * 任一通道收到接力包的统一入口：只做解析与结构校验并进入待确认状态，
     * 不写入任何数据；必须由用户输入正确配对码确认后才合并。
     *
     * 传输通道（Wi-Fi / 蓝牙 / NFC）只投递配对码密封的密文信封：此处不解封（接收端此刻
     * 没有配对码），只把信封原样挂起，解封在 [confirmPendingRelayImport] 输入配对码后完成。
     * 传输通道出现非密文载荷一律拒绝，不存在明文回退路径。
     */
    suspend fun queueIncomingRelay(raw: String?, channel: String = RelayChannel.LOCAL, peerName: String = ""): Boolean {
        if (raw.isNullOrBlank()) return false
        val text = raw.trim()
        if (RelayCrypto.isEnvelope(text)) {
            // 试错次数已用尽的密文载荷不再进入弹窗（重复入队无法重置计数）
            val sealedFingerprint = withContext(Dispatchers.Default) { RelayCrypto.fingerprint(text) }
            if (RelayService.failedAttempts(sealedFingerprint) >= RelayPairing.MAX_ATTEMPTS) {
                updateRelayStatus(t(R.string.relaypairing_too_many_attempts))
                return false
            }
            _pendingRelayImport.value = PendingRelayImport(
                raw = text,
                channel = channel,
                peer = peerName,
                sessionTitle = "",
                noteCount = 0,
                encrypted = true
            )
            return true
        }
        if (channel == RelayChannel.WIFI || channel == RelayChannel.BLUETOOTH || channel == RelayChannel.NFC) {
            updateRelayStatus(t(R.string.relaychannel_relay_data_was_incomplete_or_malformed))
            return false
        }
        val pkg = withContext(Dispatchers.Default) { RelayService.fromJson(text) } ?: run {
            updateRelayStatus(t(R.string.app_relay_package_data_is_corrupted_and))
            return false
        }
        if (System.currentTimeMillis() - pkg.createdAt > RELAY_PACKAGE_MAX_AGE_MS) {
            updateRelayStatus(t(R.string.relaypairing_package_expired))
            return false
        }
        if (!RelayService.hasAuth(pkg)) {
            updateRelayStatus(t(R.string.relaypairing_package_not_signed))
            return false
        }
        // 防重放：同一个 packageId 只允许导入一次
        if (RelayService.isImported(pkg.packageId)) {
            updateRelayStatus(t(R.string.main_failed_to_import_relay_package))
            return false
        }
        // 试错次数已用尽的载荷不再进入弹窗（重复入队无法重置计数）
        val fingerprint = withContext(Dispatchers.Default) { RelayCrypto.fingerprint(text) }
        if (RelayService.failedAttempts(fingerprint) >= RelayPairing.MAX_ATTEMPTS) {
            updateRelayStatus(t(R.string.relaypairing_too_many_attempts))
            return false
        }
        _pendingRelayImport.value = PendingRelayImport(
            raw = text,
            channel = channel,
            peer = peerName,
            sessionTitle = pkg.sessionTitle,
            noteCount = pkg.noteCount
        )
        return true
    }

    /**
     * 输入配对码确认导入：解封 + 验签通过才合并；配对码错误返回剩余次数，弹窗保持打开。
     * 试错次数按载荷指纹绑定并持久化，重复入队或重启应用都无法重置。
     */
    suspend fun confirmPendingRelayImport(code: String): RelayConfirmResult {
        val pending = _pendingRelayImport.value ?: return RelayConfirmResult.Rejected
        val fingerprint = withContext(Dispatchers.Default) { RelayCrypto.fingerprint(pending.raw) }
        if (RelayService.failedAttempts(fingerprint) >= RelayPairing.MAX_ATTEMPTS) {
            _pendingRelayImport.value = null
            updateRelayStatus(t(R.string.relaypairing_too_many_attempts))
            return RelayConfirmResult.Rejected
        }
        // 密文信封必须先用配对码解封；解不开就是配对码错误，绝不按明文处理
        val plaintext = if (pending.encrypted) {
            withContext(Dispatchers.Default) { RelayCrypto.open(code, pending.raw) }
        } else {
            pending.raw
        }
        if (plaintext == null) return recordWrongCode(fingerprint)
        val pkg = withContext(Dispatchers.Default) { RelayService.fromJson(plaintext) }
        if (pkg == null) {
            _pendingRelayImport.value = null
            updateRelayStatus(t(R.string.app_relay_package_data_is_corrupted_and))
            return RelayConfirmResult.Rejected
        }
        if (System.currentTimeMillis() - pkg.createdAt > RELAY_PACKAGE_MAX_AGE_MS) {
            _pendingRelayImport.value = null
            updateRelayStatus(t(R.string.relaypairing_package_expired))
            return RelayConfirmResult.Rejected
        }
        if (!RelayService.hasAuth(pkg)) {
            _pendingRelayImport.value = null
            updateRelayStatus(t(R.string.relaypairing_package_not_signed))
            return RelayConfirmResult.Rejected
        }
        val verified = withContext(Dispatchers.Default) { RelayService.verifyAuth(pkg, code) }
        if (!verified) {
            if (pending.encrypted) {
                // 能解封说明配对码正确，签名仍不匹配说明包被篡改：直接拒绝，不计入试错次数
                _pendingRelayImport.value = null
                updateRelayStatus(t(R.string.relaypairing_package_not_signed))
                return RelayConfirmResult.Rejected
            }
            return recordWrongCode(fingerprint)
        }
        // 防重放：同一个 packageId 只允许导入一次
        if (RelayService.isImported(pkg.packageId)) {
            _pendingRelayImport.value = null
            updateRelayStatus(t(R.string.main_failed_to_import_relay_package))
            return RelayConfirmResult.Rejected
        }
        _pendingRelayImport.value = null
        val ok = applyRelayPackage(pkg, pending.channel, pending.peer)
        if (!ok && relayStatus.value.isEmpty()) {
            // applyRelayPackage 失败时已写入更具体的原因，这里只兜底，避免覆盖
            updateRelayStatus(t(R.string.app_relay_package_data_is_corrupted_and))
        }
        return if (ok) RelayConfirmResult.Imported else RelayConfirmResult.Rejected
    }

    /** 记录一次配对码错误（按载荷指纹持久化），返回剩余次数或作废该包。 */
    private suspend fun recordWrongCode(fingerprint: String): RelayConfirmResult {
        val used = RelayService.recordFailedAttempt(fingerprint)
        if (used >= RelayPairing.MAX_ATTEMPTS) {
            _pendingRelayImport.value = null
            updateRelayStatus(t(R.string.relaypairing_too_many_attempts))
            return RelayConfirmResult.Rejected
        }
        return RelayConfirmResult.WrongCode(RelayPairing.MAX_ATTEMPTS - used)
    }

    /**
     * 合并已通过配对码验签的接力包（解析与验签由 [queueIncomingRelay] / [confirmPendingRelayImport] 完成）。
     */
    private suspend fun applyRelayPackage(pkg: RelayPackage, channel: String, peerName: String): Boolean {
        return relayMutex.withLock {
            val localName = localDeviceName()
            val restored = withContext(Dispatchers.Default) { RelayService.restoreSessions(pkg) }
            if (restored != null && restored.isNotEmpty()) {
                val baseSessions = _sessions.value
                val merged = withContext(Dispatchers.Default) {
                    RelayService.mergeSessions(baseSessions, restored, localName)
                }
                // 「已导入」标记与笔记落库在同一个事务里提交：崩溃也不会留下「笔记已存、标记没写」的窗口。
                if (!SessionStore.save(merged, pkg.packageId)) {
                    // 落盘失败必须返回 false：返回 true 会被记为「已导入」，同一包再也无法重试。
                    updateRelayStatus(t(R.string.app_receive_failed_failed_to_save_locally))
                    return@withLock false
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
            // 这条路径不写会话数据，没有可绑定的事务，单独记录已导入即可
            RelayService.markImported(pkg.packageId)
            true
        }
    }
}
