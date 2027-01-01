package com.flownote.learning.vm

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.lifecycle.viewModelScope
import com.flownote.learning.MainActivity
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.data.Storage
import com.flownote.learning.data.StorageState
import com.flownote.learning.domain.NoteUseCases
import com.flownote.learning.domain.SessionRepository
import com.flownote.learning.domain.SessionUseCases
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LANG_FOLLOW_SYSTEM
import com.flownote.learning.model.NotificationService
import com.flownote.learning.model.NfcRelayChannel
import com.flownote.learning.model.RelayChannel
import com.flownote.learning.model.RelayLogItem
import com.flownote.learning.model.RelayLogMode
import com.flownote.learning.model.RelayLogResult
import com.flownote.learning.model.RelayPackage
import com.flownote.learning.model.SpeechSession
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.VoiceRecordingSession
import com.flownote.learning.model.currentLanguagePreference
import com.flownote.learning.model.normalizeLanguage
import com.flownote.learning.model.t
import com.flownote.learning.model.tp
import com.flownote.learning.widget.ReviewWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

/** 资料整理请求的取消键前缀：每次请求拼上自增序号，避免旧请求在取消后被后续请求「复活」。 */
internal const val MATERIAL_ORGANIZE_CANCEL_KEY = "material_organize"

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
 * 应用级共享状态（原 FlowNoteViewModel 的全局部分）：
 * 会话仓库委托、语言 / 主题 / 配色 / 触感开关、存储状态、数据版本信号、接力待确认包与日志刷新、
 * 语音采集会话句柄、笔记阅读位置、小组件刷新与清库重置。
 *
 * 进程内单例，由 [com.flownote.learning.di.AppContainer.appState] 持有；
 * AppViewModel 与各屏级 ViewModel 共享同一实例，因此跨屏状态（当前会话、数据版本、接力状态等）始终一致。
 */
class AppState(private val application: Application) {

    /** 应用级协程作用域：状态在进程存活期间常驻（不随某个 ViewModel 清理而取消）。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)


    /** 会话状态与持久化的唯一持有者（进程内单例）；本 ViewModel 只做委托。 */
    private val sessionRepository: SessionRepository = AppContainer.sessionRepository

    // 用例层入口：ViewModel 只调用用例，不直接接触 Store / Service。
    private val settingsUseCases = AppContainer.settingsUseCases
    private val mediaUseCases = AppContainer.mediaUseCases
    private val materialUseCases = AppContainer.materialUseCases
    private val reviewUseCases = AppContainer.reviewUseCases
    private val captureUseCases = AppContainer.captureUseCases
    private val relayUseCases = AppContainer.relayUseCases
    private val goalUseCases = AppContainer.goalUseCases

    val sessions: StateFlow<List<StudySession>> = sessionRepository.sessions

    val activeId: StateFlow<String> = sessionRepository.activeId

    /** 语言偏好：空串 = 跟随设备语言；否则为显式选择的 BCP-47 tag。 */
    private val _language = MutableStateFlow(LANG_FOLLOW_SYSTEM)
    val language: StateFlow<String> = _language.asStateFlow()

    /** 实际生效语言（跟随系统解析后的结果）；系统语言变化时也会发射，用于刷新语言目录显示名等派生状态。 */
    private val _effectiveLanguage = MutableStateFlow(I18nService.currentLanguage())
    val effectiveLanguage: StateFlow<String> = _effectiveLanguage.asStateFlow()

    private val _themeMode = MutableStateFlow(settingsUseCases.SYSTEM)
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    /** 触感反馈总开关：默认开启；关闭后 FlowHaptics 的所有震动调用直接跳过。 */
    private val _hapticEnabled = MutableStateFlow(true)
    val hapticEnabled: StateFlow<Boolean> = _hapticEnabled.asStateFlow()

    private val _colorMode = MutableStateFlow(settingsUseCases.MODE_MONET)
    val colorMode: StateFlow<String> = _colorMode.asStateFlow()

    private val _seedColor = MutableStateFlow(settingsUseCases.DEFAULT_SEED_COLOR)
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

    /** 语音转写语言偏好：空串 = 跟随设备语言；否则为 BCP-47 tag，与界面语言互相独立。 */
    private val _voiceLanguage = MutableStateFlow(LANG_FOLLOW_SYSTEM)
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
        private set

    @Volatile
    var recordSession: VoiceRecordingSession? = null
        private set

    @Volatile
    var voiceTargetSessionId: String = ""
        private set

    @Volatile
    var voiceStarting: Boolean = false
        private set

    @Volatile
    var voiceStopping: Boolean = false
        private set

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
    val noteUseCases: NoteUseCases by lazy { AppContainer.noteUseCases }
    val sessionUseCases: SessionUseCases by lazy { AppContainer.sessionUseCases }

    val currentSessions: List<StudySession> get() = sessionRepository.currentSessions

    fun publishSessions(sessions: List<StudySession>) {
        sessionRepository.publishSessions(sessions)
    }

    fun attachActivity(activity: Activity) {
        activityRef = WeakReference(activity)
    }

    suspend fun init() {
        updateLanguage(currentLanguagePreference())
        val mode = settingsUseCases.loadThemeMode()
        updateThemeMode(mode)
        _hapticEnabled.value = settingsUseCases.loadHapticEnabled()
        _colorMode.value = settingsUseCases.loadColorMode()
        _seedColor.value = settingsUseCases.loadSeedColor()

        // 存储读取与列表组装（groupBy/映射）都在 IO 线程完成，避免冷启动时占用主线程。
        val (saved, lastActive, hiddenRaw) = withContext(Dispatchers.IO) {
            val loaded = sessionRepository.loadFromStore()
            Triple(
                loaded,
                settingsUseCases.getSetting("flownote_active_id", ""),
                settingsUseCases.getSetting("flownote_capture_hidden", "")
            )
        }
        sessionRepository.updateSessions(saved)
        if (saved.isNotEmpty()) {
            // 打开应用默认恢复上一次使用的会话（「上一个会话」），不存在时回落到最新会话
            sessionRepository.updateActiveId(if (saved.any { it.id == lastActive }) lastActive else saved[0].id)
        }
        withContext(Dispatchers.IO) { backfillConfirmedMaterials(saved) }
        _captureHiddenIds.value = hiddenRaw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    private suspend fun backfillConfirmedMaterials(sessions: List<StudySession>) {
        try {
            val records = materialUseCases.allConfirmed()
            if (records.isEmpty()) return
            // 对每条已确认记录对账镜像：补齐缺失或缺少 mirrorNoteId/lang/createdAt 的镜像。
            for (r in records) {
                for (s in sessions) {
                    val found = s.notes.firstOrNull { it.id == r.noteId }
                    if (found != null) {
                        materialUseCases.ensureMaterialFromNote(found, r.course, r.scene, s.createdAt, s.id)
                        break
                    }
                }
            }
        } catch (e: Exception) {
            FlowLog.w("FlowNoteViewModel", "swallowed exception", e)
        }
    }

    fun updateSessions(list: List<StudySession>) {
        sessionRepository.updateSessions(list)
    }

    /**
     * 会话唯一写入入口：委托给 [SessionRepository]，持久化成功后才替换内存状态。
     * 持久化失败时返回 false 且不改变任何状态，由调用方回滚其它存储。
     */
    suspend fun commitSessions(transform: (List<StudySession>) -> List<StudySession>): Boolean =
        sessionRepository.commitSessions(transform)

    fun updateActiveId(id: String) {
        sessionRepository.updateActiveId(id)
        scope.launch { settingsUseCases.putSetting("flownote_active_id", id) }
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
        scope.launch {
            settingsUseCases.putSetting("flownote_capture_hidden", next.joinToString("\n"))
        }
    }

    fun updateLanguage(lang: String) {
        // 只同步界面语言偏好，不重置语音转写语言（两者已解耦）。
        _language.value = normalizeLanguage(lang)
        _effectiveLanguage.value = I18nService.currentLanguage()
        NotificationService.syncChannels(application)
    }

    /** 系统「应用语言」设置变化后，把 I18nService 的最新偏好同步给各屏订阅者。 */
    fun syncLanguageFromI18n() {
        _language.value = currentLanguagePreference()
        _effectiveLanguage.value = I18nService.currentLanguage()
        NotificationService.syncChannels(application)
    }

    fun updateThemeMode(mode: String) {
        _themeMode.value = settingsUseCases.parseThemeMode(mode)
    }

    fun updateHapticEnabled(enabled: Boolean) {
        _hapticEnabled.value = enabled
    }

    /** 取色模式与种子色写入串行化，避免快速切换时旧请求晚完成把状态覆盖回自定义模式。 */
    suspend fun updateColorMode(mode: String): Boolean = colorSettingsMutex.withLock {
        val normalized = settingsUseCases.normalizeColorMode(mode)
        val saved = settingsUseCases.saveColorMode(normalized)
        if (!saved) return@withLock false
        _colorMode.value = normalized
        refreshReviewWidget()
        true
    }

    suspend fun updateSeedColor(color: Int): Boolean = colorSettingsMutex.withLock {
        val opaque = (0xFF000000L or (color.toLong() and 0xFFFFFFL)).toInt()
        val saved = settingsUseCases.saveSeedColor(opaque)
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
        _voiceLanguage.value = normalizeLanguage(value)
    }

    /** 传给识别器的实际语音语言：未指定时跟随设备语言。 */
    fun effectiveVoiceLanguage(): String = I18nService.resolveSpeechLanguage(_voiceLanguage.value)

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
        val app = application
        val sessionsSnapshot = sessionRepository.currentSessions
        scope.launch(Dispatchers.IO) {
            try {
                try {
                    reviewUseCases.syncCards(sessionsSnapshot)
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
                    reviewUseCases.rescheduleReminder(app, sessionsSnapshot)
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
        settingsUseCases.putSetting("flownote_notes_offset", notesOffset.toString())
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
        voiceSession?.let { scope.launch { it.cancel() } }
        voiceSession = null
        try {
            recordSession?.cancel()
        } catch (e: Exception) {
            FlowLog.w("FlowNoteViewModel", "swallowed exception", e)
        }
        recordSession = null
        try {
            captureUseCases.stopVoiceCaptureService(application)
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
        sessionRepository.reset()
        _continueDevice.value = ""
        _relayStatus.value = ""
        notesOffset = 0
        notesIndex = 0
        _pendingScroll.value = 0
        refreshReviewWidget()
        scope.launch {
            settingsUseCases.putSetting("flownote_active_id", "")
            settingsUseCases.putSetting("flownote_capture_hidden", "")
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
                        mediaUseCases.readUriTextLimited(context, uri.toString(), 2 * 1024 * 1024)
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
        if (relayUseCases.isEnvelope(text)) {
            // 试错次数已用尽的密文载荷不再进入弹窗（重复入队无法重置计数）
            val sealedFingerprint = withContext(Dispatchers.Default) { relayUseCases.fingerprint(text) }
            if (relayUseCases.failedAttempts(sealedFingerprint) >= relayUseCases.maxPairingAttempts) {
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
        val pkg = withContext(Dispatchers.Default) { relayUseCases.fromJson(text) } ?: run {
            updateRelayStatus(t(R.string.app_relay_package_data_is_corrupted_and))
            return false
        }
        if (System.currentTimeMillis() - pkg.createdAt > relayUseCases.packageMaxAgeMs) {
            updateRelayStatus(t(R.string.relaypairing_package_expired))
            return false
        }
        if (!relayUseCases.hasAuth(pkg)) {
            updateRelayStatus(t(R.string.relaypairing_package_not_signed))
            return false
        }
        // 防重放：同一个 packageId 只允许导入一次
        if (relayUseCases.isImported(pkg.packageId)) {
            updateRelayStatus(t(R.string.main_failed_to_import_relay_package))
            return false
        }
        // 试错次数已用尽的载荷不再进入弹窗（重复入队无法重置计数）
        val fingerprint = withContext(Dispatchers.Default) { relayUseCases.fingerprint(text) }
        if (relayUseCases.failedAttempts(fingerprint) >= relayUseCases.maxPairingAttempts) {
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
        val fingerprint = withContext(Dispatchers.Default) { relayUseCases.fingerprint(pending.raw) }
        if (relayUseCases.failedAttempts(fingerprint) >= relayUseCases.maxPairingAttempts) {
            _pendingRelayImport.value = null
            updateRelayStatus(t(R.string.relaypairing_too_many_attempts))
            return RelayConfirmResult.Rejected
        }
        // 密文信封必须先用配对码解封；解不开就是配对码错误，绝不按明文处理
        val plaintext = if (pending.encrypted) {
            withContext(Dispatchers.Default) { relayUseCases.openEnvelope(code, pending.raw) }
        } else {
            pending.raw
        }
        if (plaintext == null) return recordWrongCode(fingerprint)
        val pkg = withContext(Dispatchers.Default) { relayUseCases.fromJson(plaintext) }
        if (pkg == null) {
            _pendingRelayImport.value = null
            updateRelayStatus(t(R.string.app_relay_package_data_is_corrupted_and))
            return RelayConfirmResult.Rejected
        }
        if (System.currentTimeMillis() - pkg.createdAt > relayUseCases.packageMaxAgeMs) {
            _pendingRelayImport.value = null
            updateRelayStatus(t(R.string.relaypairing_package_expired))
            return RelayConfirmResult.Rejected
        }
        if (!relayUseCases.hasAuth(pkg)) {
            _pendingRelayImport.value = null
            updateRelayStatus(t(R.string.relaypairing_package_not_signed))
            return RelayConfirmResult.Rejected
        }
        val verified = withContext(Dispatchers.Default) { relayUseCases.verifyAuth(pkg, code) }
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
        if (relayUseCases.isImported(pkg.packageId)) {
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
        val used = relayUseCases.recordFailedAttempt(fingerprint)
        if (used >= relayUseCases.maxPairingAttempts) {
            _pendingRelayImport.value = null
            updateRelayStatus(t(R.string.relaypairing_too_many_attempts))
            return RelayConfirmResult.Rejected
        }
        return RelayConfirmResult.WrongCode(relayUseCases.maxPairingAttempts - used)
    }

    /**
     * 合并已通过配对码验签的接力包（解析与验签由 [queueIncomingRelay] / [confirmPendingRelayImport] 完成）。
     */
    private suspend fun applyRelayPackage(pkg: RelayPackage, channel: String, peerName: String): Boolean {
        return relayMutex.withLock {
            val localName = localDeviceName()
            val restored = withContext(Dispatchers.Default) { relayUseCases.restoreSessions(pkg) }
            if (restored != null && restored.isNotEmpty()) {
                val baseSessions = sessionRepository.currentSessions
                val merged = withContext(Dispatchers.Default) {
                    relayUseCases.mergeSessions(baseSessions, restored, localName)
                }
                // 「已导入」标记与笔记落库在同一个事务里提交：崩溃也不会留下「笔记已存、标记没写」的窗口。
                if (!relayUseCases.saveMergedSessions(merged, pkg.packageId)) {
                    // 落盘失败必须返回 false：返回 true 会被记为「已导入」，同一包再也无法重试。
                    updateRelayStatus(t(R.string.app_receive_failed_failed_to_save_locally))
                    return@withLock false
                }
                updateSessions(merged)
                val synced = relayUseCases.syncConfirmedFromSessions(merged)
                if (relayUseCases.hasSession(merged, pkg.sessionId)) updateActiveId(pkg.sessionId)
                if (pkg.scrollOffset > 0) applyPendingScroll(pkg.scrollOffset.toInt())
                updateContinueDevice(t(R.string.app_continued_on_0, localName))
                val restoredNoteCount = restored.sumOf { it.notes.size }
                updateRelayStatus(
                    if (synced) tp(R.plurals.plural_notes_restored, restoredNoteCount, restoredNoteCount.toString())
                    else t(R.string.app_notes_restored_but_syncing_the_confirmed)
                )
                refreshReviewWidget()
                // 只有实际恢复了笔记内容才写入最近接力记录；没有实质性接收到内容不记录
                val receivedCount = restored.sumOf { it.notes.size }
                if (receivedCount > 0) {
                    relayUseCases.appendLog(
                        RelayLogItem(
                            relayUseCases.formatTime(System.currentTimeMillis()),
                            peerName.ifEmpty { t(R.string.app_other_device) }, localDeviceName(),
                            RelayLogMode.RECEIVE, pkg.noteCount, pkg.byteSize, RelayLogResult.RESTORED, channel
                        )
                    )
                }
                return@withLock true
            }
            // 仅会话索引（NFC 超限裁剪 / 分享裁剪等）：切换会话并如实提示，不写入最近记录
            if (relayUseCases.hasSession(sessionRepository.currentSessions, pkg.sessionId)) updateActiveId(pkg.sessionId)
            updateContinueDevice(t(R.string.app_continued_on_0, localName))
            updateRelayStatus(t(R.string.app_only_session_index_restored_the_package))
            // 这条路径不写会话数据，没有可绑定的事务，单独记录已导入即可
            relayUseCases.markImported(pkg.packageId)
            true
        }
    }


    // ── 语音采集会话句柄 / 启停标记的显式读写入口（供 CaptureViewModel 转接，避免外部直接改写字段） ──
    val voiceSessionValue: SpeechSession? get() = voiceSession
    fun setVoiceSession(session: SpeechSession?) { voiceSession = session }
    val recordSessionValue: VoiceRecordingSession? get() = recordSession
    fun setRecordSession(session: VoiceRecordingSession?) { recordSession = session }
    val voiceTargetSessionIdValue: String get() = voiceTargetSessionId
    fun setVoiceTargetSessionId(id: String) { voiceTargetSessionId = id }
    val voiceStartingValue: Boolean get() = voiceStarting
    fun setVoiceStarting(value: Boolean) { voiceStarting = value }
    val voiceStoppingValue: Boolean get() = voiceStopping
    fun setVoiceStopping(value: Boolean) { voiceStopping = value }

}
