package com.flownote.learning.vm

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.CardKind
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.ReviewCard
import com.flownote.learning.model.ReviewReminderScheduler
import com.flownote.learning.model.ReviewSchedule
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.int
import com.flownote.learning.model.parseJsonObject
import com.flownote.learning.model.t
import com.flownote.learning.ui.review.ReviewAction
import com.flownote.learning.ui.review.ReviewEvent
import com.flownote.learning.ui.review.ReviewUiState
import com.flownote.learning.widget.ReviewWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.floor
import kotlin.time.Duration.Companion.seconds

/**
 * 复习屏 ViewModel：复习数据对账、判分、调度与提醒。
 *
 * 阶段 3 拆分自原 `FlowNoteViewModel` 的对应分段；全局状态通过 `app`（AppContainer.appState 单例）共享。
 */
class ReviewViewModel(application: Application) : AndroidViewModel(application) {
    private val app = AppContainer.appState

    private val reviewUseCases = AppContainer.reviewUseCases

    // ───────────── 复习屏（阶段 2 · 第四屏） ─────────────
    // 界面只发 ReviewAction、只读 reviewUiState；业务协程与用例调用全部在这里启动。
    // 草稿态（「仅看待复习」开关、答案展开项）留在 Composable，异步结果对它的回写走 reviewEvents。

    private val _reviewUiState = MutableStateFlow(ReviewUiState())

    /** 复习屏业务态快照：界面只订阅这一个流。 */
    val reviewUiState: StateFlow<ReviewUiState> = _reviewUiState.asStateFlow()

    private val reviewEventChannel = Channel<ReviewEvent>(Channel.BUFFERED)

    /** 复习屏一次性事件（toast / 草稿回写 / 通知权限申请），由界面单次消费。 */
    val reviewEvents: Flow<ReviewEvent> = reviewEventChannel.receiveAsFlow()

    /** 卡片加载序号：并发加载时递增，用于丢弃过期结果（对应原实现 loadSeqRef）。 */
    private var reviewLoadSeq = 0

    /** 进入 / 离开界面各递增一次；过期协程据此跳过状态写入与事件投递，避免污染下一次进入时的初始态。 */
    private var reviewEpoch = 0

    /** 当前界面实例编号：只有它自己的 Leave 才会真正停止订阅（AnimatedContent 动画窗口内新旧实例并存）。 */
    private var reviewInstanceId = 0L

    private var reviewObserveJob: Job? = null

    private var reviewTickJob: Job? = null

    /** 掌握度 / 复习次数 / 排期落盘互斥锁（对应原实现 saveMutex）。 */
    private val reviewSaveMutex = Mutex()

    private data class ReviewLoadedState(
        val pushStr: String,
        val mastery: Map<String, Int>,
        val counts: Map<String, Int>,
        val schedules: Map<String, ReviewSchedule>
    )

    /** 复习屏统一入口：把用户意图翻译成用例调用。 */
    fun onAction(action: ReviewAction) {
        when (action) {
            is ReviewAction.Enter -> reviewEnter(action.instanceId)
            is ReviewAction.Leave -> reviewLeave(action.instanceId)
            is ReviewAction.MarkMastery -> reviewMarkMastery(action.card, action.level)
            is ReviewAction.DeleteCard -> reviewDeleteCard(action.card)
            ReviewAction.Regenerate -> reviewRegenerate()
            is ReviewAction.SetPushEnabled -> reviewSetPushEnabled(action.enabled)
            ReviewAction.SendReminder -> reviewSendReminder()
            is ReviewAction.NotificationPermissionResult -> reviewNotificationPermissionResult(action.granted)
        }
    }

    /**
     * 进入界面：回到一个全新状态，并在会话 / 数据版本变化时重新同步卡片。
     *
     * 幂等：新实例进入时先取消旧订阅再重建——不能用「已有订阅则 return」去重，
     * 否则 AnimatedContent 动画窗口内的新实例会停在空状态。
     */
    private fun reviewEnter(instanceId: Long) {
        reviewObserveJob?.cancel()
        reviewObserveJob = null
        reviewTickJob?.cancel()
        reviewTickJob = null
        reviewInstanceId = instanceId
        reviewEpoch++
        reviewLoadSeq++
        _reviewUiState.value = ReviewUiState()
        val epoch = reviewEpoch
        reviewObserveJob = viewModelScope.launch {
            combine(app.sessions, app.dataRev) { _, _ -> Unit }.collect {
                try {
                    reviewRefreshCards()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 异常数据兜底，避免进入复习页时因解析/生卡异常闪退。
                    FlowLog.w("ReviewScreen", "review data fallback", e)
                }
            }
        }
        reviewTickJob = viewModelScope.launch {
            while (true) {
                delay(30.seconds)
                if (epoch != reviewEpoch) return@launch
                _reviewUiState.update { it.copy(now = System.currentTimeMillis()) }
            }
        }
    }

    /** 离开界面：停止订阅与到期时钟推进；过期实例的离开不会取消新实例刚建立的订阅。 */
    private fun reviewLeave(instanceId: Long) {
        if (instanceId != reviewInstanceId) return
        reviewInstanceId = 0L
        reviewEpoch++
        reviewLoadSeq++
        reviewObserveJob?.cancel()
        reviewObserveJob = null
        reviewTickJob?.cancel()
        reviewTickJob = null
    }

    private fun reviewAppContext(): Context = getApplication<Application>().applicationContext

    private fun reviewToast(message: String) {
        reviewEventChannel.trySend(ReviewEvent.Toast(message))
    }

    /** 事件只在界面仍处于本次进入期内投递：离开后的异步结果直接丢弃，不缓存到下次进入。 */
    private fun reviewSendIfActive(epoch: Int, event: ReviewEvent) {
        if (epoch == reviewEpoch) reviewEventChannel.trySend(event)
    }

    /** 同步卡片、设置与排期并刷新界面状态；并发或离开界面后的结果直接丢弃。 */
    private suspend fun reviewRefreshCards() {
        val seq = ++reviewLoadSeq
        val epoch = reviewEpoch
        val sessionsNow = app.sessions.value
        val loadedPair = withContext(Dispatchers.Default) {
            val all = reviewUseCases.syncCards(sessionsNow)
            val pushStr = reviewUseCases.getSetting("review_push_enabled", "true")
            val masteryJson = reviewUseCases.getSetting("review_mastery", "{}")
            val mastery = HashMap<String, Int>()
            val masteryObj = parseJsonObject(masteryJson)
            if (masteryObj != null) {
                for ((k, v) in masteryObj) {
                    val p = v as? JsonPrimitive ?: continue
                    if (p.isString) continue
                    val d = p.content.toDoubleOrNull() ?: continue
                    if (d.isFinite() && floor(d) == d && d >= 0 && d <= 3) mastery[k] = d.toInt()
                }
            }
            val countsJson = reviewUseCases.getSetting("review_counts_v1", "{}")
            val counts = HashMap<String, Int>()
            val countsObj = parseJsonObject(countsJson)
            if (countsObj != null) {
                for ((k, v) in countsObj) {
                    val p = v as? JsonPrimitive ?: continue
                    if (p.isString) continue
                    val d = p.content.toDoubleOrNull() ?: continue
                    if (d.isFinite() && floor(d) == d && d > 0) counts[k] = d.toInt()
                }
            }
            val loadedSchedules = ReviewScheduler.loadAll()
            ReviewLoadedState(pushStr, mastery, counts, loadedSchedules) to all
        }
        if (seq != reviewLoadSeq) return
        if (epoch != reviewEpoch) return
        val (loaded, all) = loadedPair
        _reviewUiState.update {
            it.copy(
                pushEnabled = loaded.pushStr != "false",
                cards = all,
                masteryById = loaded.mastery,
                countsById = loaded.counts,
                schedules = loaded.schedules,
                now = System.currentTimeMillis(),
                cardsRev = it.cardsRev + 1
            )
        }
        reviewSyncWidgetCount()
    }

    /** 把待复习数写进设置并刷新桌面小组件与提醒排期（后台线程，失败只记日志）。 */
    private fun reviewSyncWidgetCount() {
        val state = _reviewUiState.value
        val count = state.cards.count {
            !it.resolved && ReviewScheduler.isDue(state.schedules[it.id]?.dueAt ?: 0L, System.currentTimeMillis())
        }
        val app = reviewAppContext()
        viewModelScope.launch(Dispatchers.IO) {
            reviewUseCases.putSetting("widget_pending_count", count.toString())
            withContext(Dispatchers.Main) {
                try {
                    ReviewWidgetProvider.updateAll(app)
                } catch (e: Exception) {
                    FlowLog.w("ReviewScreen", "swallowed exception", e)
                }
            }
            try {
                ReviewReminderScheduler.reschedule(app)
            } catch (e: Exception) {
                FlowLog.w("ReviewScreen", "swallowed exception", e)
            }
        }
    }

    /** 合并写入掌握度：只覆盖本次评分的键，其余键保持磁盘旧值。 */
    private suspend fun reviewPersistMastery(masters: Map<String, Int>): Boolean {
        val json = withContext(Dispatchers.Default) {
            val raw = reviewUseCases.getSetting("review_mastery", "{}")
            val map = LinkedHashMap<String, Int>()
            val parsed = parseJsonObject(raw)
            if (parsed != null) {
                for ((k, _) in parsed) {
                    val v = parsed.int(k, 0)
                    if (v > 0) map[k] = v
                }
            }
            for ((k, v) in masters) if (v > 0) map[k] = v
            buildJsonObject { for ((k, v) in map) put(k, v) }.toString()
        }
        return reviewUseCases.putSetting("review_mastery", json)
    }

    /** 合并写入复习次数：只覆盖本次评分的键，其余键保持磁盘旧值。 */
    private suspend fun reviewPersistReviewCounts(counts: Map<String, Int>): Boolean {
        val json = withContext(Dispatchers.Default) {
            val raw = reviewUseCases.getSetting("review_counts_v1", "{}")
            val map = LinkedHashMap<String, Int>()
            val parsed = parseJsonObject(raw)
            if (parsed != null) {
                for ((k, _) in parsed) {
                    val v = parsed.int(k, 0)
                    if (v > 0) map[k] = v
                }
            }
            for ((k, v) in counts) if (v > 0) map[k] = v
            buildJsonObject { for ((k, v) in map) put(k, v) }.toString()
        }
        return reviewUseCases.putSetting("review_counts_v1", json)
    }

    /** 重新生成：清空已保存的掌握度、复习次数与排期，新生成的卡片统一从「未复习」开始。 */
    private suspend fun reviewRegenerateCards(epoch: Int) {
        val cleared = reviewSaveMutex.withLock {
            val okDisk = withContext(Dispatchers.IO) {
                val masteryOk = reviewUseCases.putSetting("review_mastery", "{}")
                val countsOk = reviewUseCases.putSetting("review_counts_v1", "{}")
                val scheduleOk = ReviewScheduler.clear()
                masteryOk && countsOk && scheduleOk
            }
            if (!okDisk) return@withLock false
            if (epoch == reviewEpoch) {
                _reviewUiState.update { it.copy(masteryById = emptyMap(), countsById = emptyMap(), schedules = emptyMap()) }
                reviewSendIfActive(epoch, ReviewEvent.ResetExpanded)
            }
            reviewRefreshCards()
            true
        }
        if (!cleared) reviewSendIfActive(epoch, ReviewEvent.Toast(t(R.string.review_failed_to_regenerate_please_retry)))
    }

    /** 重新生成按钮：与原实现一致，清空成功与否都会给出「已按最新核对内容重新生成」提示。 */
    private fun reviewRegenerate() {
        val state = _reviewUiState.value
        if (state.regenerating || state.masteryBusyIds.isNotEmpty()) return
        val epoch = reviewEpoch
        _reviewUiState.update { it.copy(regenerating = true) }
        viewModelScope.launch {
            try {
                reviewRegenerateCards(epoch)
                reviewSendIfActive(epoch, ReviewEvent.Toast(t(R.string.review_regenerated_from_the_latest_verified)))
            } finally {
                if (epoch == reviewEpoch) _reviewUiState.update { it.copy(regenerating = false) }
            }
        }
    }

    /** 删除单张卡片：存储与排期都清掉才算成功，否则提示失败并重新同步。 */
    private fun reviewDeleteCard(card: ReviewCard) {
        val state = _reviewUiState.value
        if (state.deletingIds.contains(card.id) || state.masteryBusyIds.contains(card.id)) return
        val epoch = reviewEpoch
        _reviewUiState.update { it.copy(deletingIds = it.deletingIds + card.id) }
        viewModelScope.launch {
            try {
                val removed = reviewUseCases.removeCard(card)
                val purged = if (removed) ReviewScheduler.purgeCardIds(listOf(card.id)) else false
                if (!removed || !purged) {
                    reviewSendIfActive(epoch, ReviewEvent.Toast(t(R.string.review_failed_to_delete_card_please_retry)))
                    reviewRefreshCards()
                    return@launch
                }
                if (epoch == reviewEpoch) {
                    _reviewUiState.update {
                        it.copy(
                            masteryById = it.masteryById - card.id,
                            countsById = it.countsById - card.id,
                            schedules = it.schedules - card.id,
                            cards = it.cards.filter { c -> c.id != card.id },
                            cardsRev = it.cardsRev + 1
                        )
                    }
                    reviewSendIfActive(epoch, ReviewEvent.CollapseCard(card.id))
                }
                app.refreshReviewWidget()
            } finally {
                if (epoch == reviewEpoch) _reviewUiState.update { it.copy(deletingIds = it.deletingIds - card.id) }
            }
        }
    }

    /** 给卡片评分：先乐观更新界面，再落盘掌握度 / 次数 / 排期，失败时整体回滚。 */
    private fun reviewMarkMastery(card: ReviewCard, level: Int) {
        val now = System.currentTimeMillis()
        val state = _reviewUiState.value
        val prevSchedule = state.schedules[card.id]
        if (ReviewScheduler.isRecentlyReviewed(prevSchedule, now)) {
            reviewToast(t(R.string.review_this_card_was_rated_again_within_a))
            return
        }
        if (state.masteryBusyIds.contains(card.id)) return
        val epoch = reviewEpoch
        val prevMastery = state.masteryById[card.id] ?: 0
        val prevReviewCount = state.countsById[card.id] ?: 0
        val nextCount = prevReviewCount + 1
        val quality = if (level >= 3) 5 else 2
        val next = ReviewScheduler.grade(card.id, prevSchedule, quality, now)
        _reviewUiState.update {
            it.copy(
                schedules = it.schedules + (card.id to next),
                masteryById = it.masteryById + (card.id to level),
                countsById = it.countsById + (card.id to nextCount),
                masteryBusyIds = it.masteryBusyIds + card.id
            )
        }
        viewModelScope.launch {
            try {
                var storeCard: ReviewCard? = null
                reviewSaveMutex.withLock {
                    val prevMasteryRaw = reviewUseCases.getSetting("review_mastery", "{}")
                    val prevCountsRaw = reviewUseCases.getSetting("review_counts_v1", "{}")
                    val prevScheduleMap = ReviewScheduler.loadAll()
                    val masteryOk = reviewPersistMastery(mapOf(card.id to level))
                    val countsOk = reviewPersistReviewCounts(mapOf(card.id to nextCount))
                    val latest = prevScheduleMap.toMutableMap()
                    latest[card.id] = next
                    val scheduleOk = if (countsOk) ReviewScheduler.saveAll(latest) else false
                    if (!masteryOk || !countsOk || !scheduleOk) {
                        // 多键写入失败时恢复磁盘旧值，避免“掌握度已存但次数/排期未存”的半提交。
                        if (masteryOk) reviewUseCases.putSetting("review_mastery", prevMasteryRaw)
                        if (countsOk) reviewUseCases.putSetting("review_counts_v1", prevCountsRaw)
                        if (scheduleOk) ReviewScheduler.saveAll(prevScheduleMap)
                        throw IllegalStateException("save review state failed")
                    }
                    if (level < 3) {
                        // 真实错误证据：知识点卡首次「需巩固」生成错题卡；错题卡再次「需巩固」累计错误次数并恢复激活。
                        val reason = if (card.kind == CardKind.REVIEW) t(R.string.review_not_recalled_when_marked_needs_review) else t(R.string.review_mistake_card_not_recalled_again)
                        val mistake = reviewUseCases.recordMistake(card, reason, now)
                            ?: throw IllegalStateException("save mistake card failed")
                        storeCard = mistake
                    } else if (card.kind == CardKind.WRONG) {
                        // 攻克错题：归档，不再出现在错题列表与待复习统计；再次出错会自动恢复。
                        val resolved = reviewUseCases.resolveMistake(card.id, now)
                            ?: throw IllegalStateException("resolve mistake card failed")
                        storeCard = resolved
                    }
                }
                val updated = storeCard
                if (updated != null && epoch == reviewEpoch) {
                    _reviewUiState.update { current ->
                        val idx = current.cards.indexOfFirst { it.id == updated.id }
                        val nextCards = if (idx >= 0) {
                            current.cards.toMutableList().also { it[idx] = updated }
                        } else {
                            current.cards + updated
                        }
                        current.copy(cards = nextCards, cardsRev = current.cardsRev + 1)
                    }
                }
                if (epoch == reviewEpoch) reviewSyncWidgetCount() else app.refreshReviewWidget()
                reviewSendIfActive(
                    epoch,
                    ReviewEvent.Toast(
                        when {
                            level >= 3 && card.kind == CardKind.WRONG ->
                                t(R.string.review_mistake_resolved_scheduled_next_review) + ReviewScheduler.dueText(next.dueAt, now)
                            level >= 3 ->
                                t(R.string.review_mastered_scheduled_next_review) + ReviewScheduler.dueText(next.dueAt, now)
                            card.kind == CardKind.REVIEW ->
                                t(R.string.review_needs_review_added_to_mistake_cards) + ReviewScheduler.dueText(next.dueAt, now) + t(R.string.review_review_again)
                            else ->
                                t(R.string.review_needs_review_scheduled) + ReviewScheduler.dueText(next.dueAt, now) + t(R.string.review_review_again)
                        }
                    )
                )
            } catch (e: Exception) {
                if (epoch == reviewEpoch) {
                    _reviewUiState.update { current ->
                        val rolledMastery = current.masteryById.toMutableMap()
                        if (prevMastery > 0) rolledMastery[card.id] = prevMastery else rolledMastery.remove(card.id)
                        val rolledCounts = current.countsById.toMutableMap()
                        if (prevReviewCount > 0) rolledCounts[card.id] = prevReviewCount else rolledCounts.remove(card.id)
                        val rolledBack = current.schedules.toMutableMap()
                        if (prevSchedule != null) rolledBack[card.id] = prevSchedule else rolledBack.remove(card.id)
                        current.copy(masteryById = rolledMastery, countsById = rolledCounts, schedules = rolledBack)
                    }
                }
                app.refreshReviewWidget()
                reviewSendIfActive(epoch, ReviewEvent.Toast(t(R.string.review_failed_to_save_mastery_please_try_again)))
            } finally {
                if (epoch == reviewEpoch) _reviewUiState.update { it.copy(masteryBusyIds = it.masteryBusyIds - card.id) }
            }
        }
    }

    /** 切换复习提醒总开关：落盘失败时回滚开关并提示。 */
    private fun reviewSetPushEnabled(isOn: Boolean) {
        val state = _reviewUiState.value
        if (isOn == state.pushEnabled) return
        val epoch = reviewEpoch
        _reviewUiState.update { it.copy(pushEnabled = isOn) }
        val app = reviewAppContext()
        viewModelScope.launch {
            val saved = reviewUseCases.putSetting("review_push_enabled", if (isOn) "true" else "false")
            if (!saved) {
                if (epoch == reviewEpoch) _reviewUiState.update { it.copy(pushEnabled = !isOn) }
                reviewSendIfActive(epoch, ReviewEvent.Toast(t(R.string.apppanels_failed_to_save_settings_please_try)))
                return@launch
            }
            try {
                withContext(Dispatchers.IO) {
                    ReviewReminderScheduler.reschedule(app)
                }
            } catch (e: Exception) {
                FlowLog.w("ReviewScreen", "swallowed exception", e)
            }
        }
    }

    /** 「立即发送复习提醒」：忙碌 / 开关关闭 / 缺通知权限时分别拦截，顺序与原实现一致。 */
    private fun reviewSendReminder() {
        val state = _reviewUiState.value
        if (state.reminderBusy) return
        if (!state.pushEnabled) {
            reviewToast(t(R.string.review_review_reminders_are_off_turn_on_the))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(reviewAppContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            reviewEventChannel.trySend(ReviewEvent.RequestNotificationPermission)
            return
        }
        reviewDoSendReminder()
    }

    /** 通知权限申请结果：已授权立即发送，未授权提示（对应原实现权限回调）。 */
    private fun reviewNotificationPermissionResult(granted: Boolean) {
        if (granted) reviewDoSendReminder()
        else reviewToast(t(R.string.review_notification_permission_not_granted))
    }

    private fun reviewDoSendReminder() {
        val state = _reviewUiState.value
        if (state.reminderBusy) return
        val epoch = reviewEpoch
        _reviewUiState.update { it.copy(reminderBusy = true) }
        val app = reviewAppContext()
        viewModelScope.launch {
            try {
                val current = _reviewUiState.value
                val pending = current.cards.count {
                    !it.resolved && ReviewScheduler.isDue(current.schedules[it.id]?.dueAt ?: 0L, System.currentTimeMillis())
                }
                if (pending <= 0) {
                    reviewSendIfActive(epoch, ReviewEvent.Toast(t(R.string.review_nothing_due_for_review_right_now)))
                    return@launch
                }
                val sent = reviewUseCases.publishReviewReminder(app, pending)
                if (sent) {
                    try {
                        withContext(Dispatchers.IO) {
                            ReviewReminderScheduler.recordManualSend(app)
                        }
                    } catch (e: Exception) {
                        FlowLog.w("ReviewScreen", "swallowed exception", e)
                    }
                }
                reviewSendIfActive(
                    epoch,
                    ReviewEvent.Toast(
                        if (sent) t(R.string.review_review_reminder_sent) + pending + t(R.string.review_to_consolidate)
                        else t(R.string.review_failed_to_send_notification)
                    )
                )
            } catch (e: Exception) {
                reviewSendIfActive(epoch, ReviewEvent.Toast(t(R.string.review_failed_to_send_review_reminder_please)))
            } finally {
                if (epoch == reviewEpoch) _reviewUiState.update { it.copy(reminderBusy = false) }
            }
        }
    }
}
