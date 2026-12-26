@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.flownote.learning.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.content.ContextCompat
import com.flownote.learning.R
import com.flownote.learning.model.CardKind
import com.flownote.learning.model.NotificationService
import com.flownote.learning.model.ReviewCard
import com.flownote.learning.model.ReviewCardStore
import com.flownote.learning.model.ReviewReminderScheduler
import com.flownote.learning.model.ReviewSchedule
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.t
import com.flownote.learning.widget.ReviewWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.flownote.learning.model.parseJsonObject
import com.flownote.learning.model.int

@Composable
fun ReviewScreen(onGoNotes: () -> Unit) {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val vm: FlowNoteViewModel = viewModel()
    val rev by vm.rev.collectAsState()
    val dataRev by vm.dataRev.collectAsState()

    var cards by remember { mutableStateOf<List<ReviewCard>>(emptyList()) }
    var schedules by remember { mutableStateOf<Map<String, ReviewSchedule>>(emptyMap()) }
    var pushEnabled by remember { mutableStateOf(true) }
    var showAnswer by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    // 掌握度/复习次数以独立不可变 map 作为唯一 UI 数据源，避免可变 ReviewCard 字段
    // 在重组时被缓存/交替读取，保证「展开/收起答案」只影响答案显示、不会改动掌握状态。
    var masteryById by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var countsById by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var dueOnly by remember { mutableStateOf(false) }
    var masteryBusyIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deletingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var regenerating by remember { mutableStateOf(false) }
    // 用递增版本号显式驱动卡片列表缓存刷新（卡片对象被删除/替换时）。
    var cardsRev by remember { mutableStateOf(0) }
    var reminderBusy by remember { mutableStateOf(false) }
    var clockTick by remember { mutableStateOf(System.currentTimeMillis()) }
    val saveMutex = remember { Mutex() }
    val loadSeqRef = remember { intArrayOf(0) }

    fun scheduleOf(card: ReviewCard): ReviewSchedule? = schedules[card.id]

    fun dueAt(card: ReviewCard): Long = scheduleOf(card)?.dueAt ?: 0L

    fun isDue(card: ReviewCard): Boolean = ReviewScheduler.isDue(dueAt(card), clockTick)

    fun dueCount(): Int = cards.count { !it.resolved && isDue(it) }

    fun filterDue(list: List<ReviewCard>): List<ReviewCard> = if (!dueOnly) list else list.filter { isDue(it) }

    fun syncWidgetCount() {
        val count = cards.count { !it.resolved && ReviewScheduler.isDue(dueAt(it), System.currentTimeMillis()) }
        val appContext = context.applicationContext
        vm.viewModelScope.launch(Dispatchers.IO) {
            SettingsStore.putString("widget_pending_count", count.toString())
            withContext(Dispatchers.Main) {
                try {
                    ReviewWidgetProvider.updateAll(appContext)
                } catch (e: Exception) {
                }
            }
            try {
                ReviewReminderScheduler.reschedule(appContext)
            } catch (e: Exception) {
            }
        }
    }

    suspend fun persistMastery(masters: Map<String, Int>): Boolean {
        val json = withContext(Dispatchers.Default) {
            val raw = SettingsStore.getString("review_mastery", "{}")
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
        return SettingsStore.putString("review_mastery", json)
    }

    suspend fun persistReviewCounts(counts: Map<String, Int>): Boolean {
        val json = withContext(Dispatchers.Default) {
            val raw = SettingsStore.getString("review_counts_v1", "{}")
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
        return SettingsStore.putString("review_counts_v1", json)
    }

    suspend fun refreshCards() {
        val seq = ++loadSeqRef[0]
        val sessionsNow = vm.sessions.value
        val loadedPair = withContext(Dispatchers.Default) {
            val all = ReviewCardStore.sync(sessionsNow)
            val pushStr = SettingsStore.getString("review_push_enabled", "true")
            val masteryJson = SettingsStore.getString("review_mastery", "{}")
            val mastery = HashMap<String, Int>()
            val masteryObj = parseJsonObject(masteryJson)
            if (masteryObj != null) {
                for ((k, v) in masteryObj) {
                    val p = v as? JsonPrimitive ?: continue
                    if (p.isString) continue
                    val d = p.content.toDoubleOrNull() ?: continue
                    if (d.isFinite() && Math.floor(d) == d && d >= 0 && d <= 3) mastery[k] = d.toInt()
                }
            }
            val countsJson = SettingsStore.getString("review_counts_v1", "{}")
            val counts = HashMap<String, Int>()
            val countsObj = parseJsonObject(countsJson)
            if (countsObj != null) {
                for ((k, v) in countsObj) {
                    val p = v as? JsonPrimitive ?: continue
                    if (p.isString) continue
                    val d = p.content.toDoubleOrNull() ?: continue
                    if (d.isFinite() && Math.floor(d) == d && d > 0) counts[k] = d.toInt()
                }
            }
            val loadedSchedules = ReviewScheduler.loadAll()
            ReviewLoadedState(pushStr, mastery, counts, loadedSchedules) to all
        }
        if (seq != loadSeqRef[0]) return
        val (loaded, all) = loadedPair
        pushEnabled = loaded.pushStr != "false"
        cards = all
        masteryById = loaded.mastery
        countsById = loaded.counts
        schedules = loaded.schedules
        clockTick = System.currentTimeMillis()
        cardsRev++
        syncWidgetCount()
    }

    suspend fun regenerateCards() {
        // 重新生成：清空已保存的掌握度、复习次数与排期，新生成的卡片统一从「未复习」开始。
        val cleared = saveMutex.withLock {
            val okDisk = withContext(Dispatchers.IO) {
                val masteryOk = SettingsStore.putString("review_mastery", "{}")
                val countsOk = SettingsStore.putString("review_counts_v1", "{}")
                val scheduleOk = ReviewScheduler.clear()
                masteryOk && countsOk && scheduleOk
            }
            if (!okDisk) return@withLock false
            masteryById = emptyMap()
            countsById = emptyMap()
            schedules = emptyMap()
            showAnswer = emptyMap()
            refreshCards()
            true
        }
        if (!cleared) {
            toast(t(R.string.review_failed_to_regenerate_please_retry))
        }
    }

    fun deleteCard(card: ReviewCard) {
        if (deletingIds.contains(card.id) || masteryBusyIds.contains(card.id)) return
        deletingIds = deletingIds + card.id
        vm.viewModelScope.launch {
            try {
                val removed = ReviewCardStore.removeCard(card)
                val purged = if (removed) ReviewScheduler.purgeCardIds(listOf(card.id)) else false
                if (!removed || !purged) {
                    toast(t(R.string.review_failed_to_delete_card_please_retry))
                    refreshCards()
                    return@launch
                }
                masteryById = masteryById - card.id
                countsById = countsById - card.id
                schedules = schedules - card.id
                showAnswer = showAnswer - card.id
                cards = cards.filter { it.id != card.id }
                cardsRev++
                vm.refreshReviewWidget()
            } finally {
                deletingIds = deletingIds - card.id
            }
        }
    }

    LaunchedEffect(rev, dataRev) {
        try {
            refreshCards()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // 异常数据兜底，避免进入复习页时因解析/生卡异常闪退。
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30000)
            clockTick = System.currentTimeMillis()
        }
    }

    fun markMastery(card: ReviewCard, level: Int) {
        val now = System.currentTimeMillis()
        val prevSchedule = scheduleOf(card)
        if (ReviewScheduler.isRecentlyReviewed(prevSchedule, now)) {
            toast(t(R.string.review_this_card_was_rated_again_within_a_short))
            return
        }
        if (masteryBusyIds.contains(card.id)) return
        masteryBusyIds = masteryBusyIds + card.id
        val prevMastery = masteryById[card.id] ?: 0
        val prevReviewCount = countsById[card.id] ?: 0
        val nextCount = prevReviewCount + 1
        val quality = if (level >= 3) 5 else 2
        val next = ReviewScheduler.grade(card.id, prevSchedule, quality, now)
        schedules = schedules + (card.id to next)
        masteryById = masteryById + (card.id to level)
        countsById = countsById + (card.id to nextCount)
        vm.viewModelScope.launch {
            try {
                var storeCard: ReviewCard? = null
                saveMutex.withLock {
                    val prevMasteryRaw = SettingsStore.getString("review_mastery", "{}")
                    val prevCountsRaw = SettingsStore.getString("review_counts_v1", "{}")
                    val prevScheduleMap = ReviewScheduler.loadAll()
                    val masteryOk = persistMastery(mapOf(card.id to level))
                    val countsOk = persistReviewCounts(mapOf(card.id to nextCount))
                    val latest = prevScheduleMap.toMutableMap()
                    latest[card.id] = next
                    val scheduleOk = if (countsOk) ReviewScheduler.saveAll(latest) else false
                    if (!masteryOk || !countsOk || !scheduleOk) {
                        // 多键写入失败时恢复磁盘旧值，避免“掌握度已存但次数/排期未存”的半提交。
                        if (masteryOk) SettingsStore.putString("review_mastery", prevMasteryRaw)
                        if (countsOk) SettingsStore.putString("review_counts_v1", prevCountsRaw)
                        if (scheduleOk) ReviewScheduler.saveAll(prevScheduleMap)
                        throw IllegalStateException("save review state failed")
                    }
                    if (level < 3) {
                        // 真实错误证据：知识点卡首次「需巩固」生成错题卡；错题卡再次「需巩固」累计错误次数并恢复激活。
                        val reason = if (card.kind == CardKind.REVIEW) t(R.string.review_not_recalled_when_marked_needs_review) else t(R.string.review_mistake_card_not_recalled_again)
                        val mistake = ReviewCardStore.recordMistake(card, reason, now)
                            ?: throw IllegalStateException("save mistake card failed")
                        storeCard = mistake
                    } else if (card.kind == CardKind.WRONG) {
                        // 攻克错题：归档，不再出现在错题列表与待复习统计；再次出错会自动恢复。
                        val resolved = ReviewCardStore.resolveMistake(card.id, now)
                            ?: throw IllegalStateException("resolve mistake card failed")
                        storeCard = resolved
                    }
                }
                val updated = storeCard
                if (updated != null) {
                    val idx = cards.indexOfFirst { it.id == updated.id }
                    if (idx >= 0) {
                        val nextList = cards.toMutableList()
                        nextList[idx] = updated
                        cards = nextList
                    } else {
                        cards = cards + updated
                    }
                    cardsRev++
                }
                syncWidgetCount()
                toast(
                    when {
                        level >= 3 && card.kind == CardKind.WRONG ->
                            t(R.string.review_mistake_resolved_scheduled_next_review) + ReviewScheduler.dueText(next.dueAt, now)
                        level >= 3 -> t(R.string.review_mastered_scheduled_next_review) + ReviewScheduler.dueText(next.dueAt, now)
                        card.kind == CardKind.REVIEW ->
                            t(R.string.review_needs_review_added_to_mistake_cards_sche) + ReviewScheduler.dueText(next.dueAt, now) + t(R.string.review_review_again)
                        else -> t(R.string.review_needs_review_scheduled) + ReviewScheduler.dueText(next.dueAt, now) + t(R.string.review_review_again)
                    }
                )
            } catch (e: Exception) {
                val rolledMastery = masteryById.toMutableMap()
                if (prevMastery > 0) rolledMastery[card.id] = prevMastery else rolledMastery.remove(card.id)
                masteryById = rolledMastery
                val rolledCounts = countsById.toMutableMap()
                if (prevReviewCount > 0) rolledCounts[card.id] = prevReviewCount else rolledCounts.remove(card.id)
                countsById = rolledCounts
                val rolledBack = schedules.toMutableMap()
                if (prevSchedule != null) rolledBack[card.id] = prevSchedule else rolledBack.remove(card.id)
                schedules = rolledBack
                vm.refreshReviewWidget()
                toast(t(R.string.review_failed_to_save_mastery_please_try_again))
            } finally {
                masteryBusyIds = masteryBusyIds - card.id
            }
        }
    }

    fun setPushEnabled(isOn: Boolean) {
        if (isOn == pushEnabled) return
        pushEnabled = isOn
        val appContext = context.applicationContext
        vm.viewModelScope.launch {
            val saved = SettingsStore.putString("review_push_enabled", if (isOn) "true" else "false")
            if (!saved) {
                pushEnabled = !isOn
                toast(t(R.string.apppanels_failed_to_save_settings_please_try_again))
                return@launch
            }
            try {
                withContext(Dispatchers.IO) {
                    ReviewReminderScheduler.reschedule(appContext)
                }
            } catch (e: Exception) {
            }
        }
    }

    fun doSendReminder() {
        if (reminderBusy) return
        reminderBusy = true
        vm.viewModelScope.launch {
            try {
                val pending = cards.count { !it.resolved && ReviewScheduler.isDue(dueAt(it), System.currentTimeMillis()) }
                if (pending <= 0) {
                    toast(t(R.string.review_nothing_due_for_review_right_now))
                    return@launch
                }
                val sent = NotificationService.publishReviewReminder(context, pending)
                if (sent) {
                    try {
                        withContext(Dispatchers.IO) {
                            ReviewReminderScheduler.recordManualSend(context.applicationContext)
                        }
                    } catch (e: Exception) {
                    }
                }
                toast(if (sent) t(R.string.review_review_reminder_sent) + pending + t(R.string.review_to_consolidate) else t(R.string.review_failed_to_send_notification))
            } catch (e: Exception) {
                toast(t(R.string.review_failed_to_send_review_reminder_please_tr))
            } finally {
                reminderBusy = false
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) doSendReminder() else toast(t(R.string.review_notification_permission_not_granted))
    }

    fun sendReminder() {
        if (reminderBusy) return
        if (!pushEnabled) {
            toast(t(R.string.review_review_reminders_are_off_turn_on_the_swi))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        doSendReminder()
    }

    val activeCards = remember(cards, cardsRev) { cards.filter { !it.resolved } }
    val reviewCards = remember(activeCards, schedules, cardsRev) {
        activeCards.filter { it.kind != CardKind.WRONG }.sortedBy { schedules[it.id]?.dueAt ?: 0L }
    }
    val wrongCards = remember(activeCards, schedules, cardsRev) {
        activeCards.filter { it.kind == CardKind.WRONG }.sortedBy { schedules[it.id]?.dueAt ?: 0L }
    }
    val masteredCount = remember(activeCards, cardsRev, masteryById) {
        activeCards.count { (masteryById[it.id] ?: 0) >= 3 }
    }
    val dueWrongCards = remember(wrongCards, schedules, dueOnly, clockTick, cardsRev) { filterDue(wrongCards) }
    val dueReviewCards = remember(reviewCards, schedules, dueOnly, clockTick, cardsRev) { filterDue(reviewCards) }

    Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
        LazyColumn(
            state = rememberLazyListState(),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = screenTopPadding(), bottom = screenBottomPadding()
            )
        ) {
            // 复习概览
            item(key = "overview") {
                CardBox {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        ReviewStat(t(R.string.review_due_today_2), dueCount(), c.warning, Modifier.weight(1f))
                        ReviewStat(t(R.string.review_review), reviewCards.size, c.primary, Modifier.weight(1f))
                        ReviewStat(t(R.string.review_mistakes), wrongCards.size, c.danger, Modifier.weight(1f))
                        ReviewStat(t(R.string.data_mastered), masteredCount, c.success, Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // 控制区
            item(key = "controls") {
                CardBox(animateSize = true) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Text(t(R.string.review_due_today_only), style = MaterialTheme.typography.bodyMedium, color = c.text)
                            TagChip(dueCount().toString(), c.onWarningLight, c.warningLight, Modifier.padding(start = 6.dp))
                        }
                        FlowSwitch(dueOnly, { haptics.toggle(); dueOnly = it })
                    }
                    FlowDivider(Modifier.padding(vertical = 8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(t(R.string.notification_review_reminders), style = MaterialTheme.typography.bodyMedium, color = c.text)
                            Text(
                                if (pushEnabled) t(R.string.review_on_automatic_notification_when_due) else t(R.string.review_turned_off_reminders_stopped),
                                style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        FlowSwitch(pushEnabled, { if (it != pushEnabled) { haptics.toggle(); setPushEnabled(it) } })
                    }
                    AnimatedVisibility(
                        visible = pushEnabled,
                        enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                            fadeIn(animationSpec = motion.fastEffectsSpec()),
                        exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                            fadeOut(animationSpec = motion.fastEffectsSpec())
                    ) {
                        Column {
                            Spacer(Modifier.height(12.dp))
                            FlowButton(
                                t(R.string.review_send_review_reminder_now), { haptics.tick(); sendReminder() }, modifier = Modifier.fillMaxWidth(), height = 36.dp,
                                bg = c.primaryLight, fg = c.onPrimaryLight, enabled = !reminderBusy,
                                icon = Icons.Rounded.NotificationsActive, iconSize = 14.dp
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // 今日卡片标题
            item(key = "title") {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Text(t(R.string.review_today_s_cards), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                    FlowButton(
                        t(R.string.profile_regenerate),
                        {
                            if (!regenerating && masteryBusyIds.isEmpty()) {
                                haptics.tick()
                                regenerating = true
                                vm.viewModelScope.launch {
                                    try {
                                        regenerateCards()
                                        toast(t(R.string.review_regenerated_from_the_latest_verified_res))
                                    } finally {
                                        regenerating = false
                                    }
                                }
                            }
                        },
                        bg = c.primaryLight, fg = c.onPrimaryLight, height = 32.dp, radius = 8.dp, horizontalPadding = 10.dp,
                        icon = Icons.Rounded.Refresh, iconSize = 14.dp,
                        enabled = !regenerating && masteryBusyIds.isEmpty()
                    )
                }
            }

            if (dueWrongCards.isNotEmpty()) {
                item(key = "wrongHeader") { ReviewGroupTitle(t(R.string.review_mistake_cards)) }
                items(dueWrongCards, key = { "wrong_${it.id}" }) { card ->
                    Column(
                        modifier = Modifier.animateItem(
                            fadeInSpec = motion.fastEffectsSpec(),
                            placementSpec = motion.defaultSpatialSpec<IntOffset>(),
                            fadeOutSpec = motion.fastEffectsSpec()
                        )
                    ) {
                        ReviewCardItem(card, true, isDue(card), showAnswer[card.id] == true, masteryBusyIds.contains(card.id),
                            mastery = masteryById[card.id] ?: 0,
                            deleting = deletingIds.contains(card.id),
                            dueText = ReviewScheduler.dueText(schedules[card.id]?.dueAt ?: 0L, clockTick),
                            onToggleAnswer = { showAnswer = showAnswer + (card.id to !(showAnswer[card.id] == true)) },
                            onMastery = { level -> markMastery(card, level) },
                            onDelete = { deleteCard(card) })
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
            if (dueReviewCards.isNotEmpty()) {
                item(key = "reviewHeader") { ReviewGroupTitle(t(R.string.review_review_cards)) }
                items(dueReviewCards, key = { "review_${it.id}" }) { card ->
                    Column(
                        modifier = Modifier.animateItem(
                            fadeInSpec = motion.fastEffectsSpec(),
                            placementSpec = motion.defaultSpatialSpec<IntOffset>(),
                            fadeOutSpec = motion.fastEffectsSpec()
                        )
                    ) {
                        ReviewCardItem(card, false, isDue(card), showAnswer[card.id] == true, masteryBusyIds.contains(card.id),
                            mastery = masteryById[card.id] ?: 0,
                            deleting = deletingIds.contains(card.id),
                            dueText = ReviewScheduler.dueText(schedules[card.id]?.dueAt ?: 0L, clockTick),
                            onToggleAnswer = { showAnswer = showAnswer + (card.id to !(showAnswer[card.id] == true)) },
                            onMastery = { level -> markMastery(card, level) },
                            onDelete = { deleteCard(card) })
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
            if (activeCards.isNotEmpty() && filterDue(activeCards).isEmpty()) {
                item(key = "emptyDue") {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = c.success,
                            modifier = Modifier.width(36.dp).height(36.dp)
                        )
                        Text(t(R.string.review_no_cards_due_today), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(top = 8.dp))
                        Text(t(R.string.review_turn_off_due_today_only_to_see_all_cards), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            if (activeCards.isEmpty()) {
                item(key = "emptyAll") {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 48.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.StarBorder,
                            contentDescription = null,
                            tint = c.divider,
                            modifier = Modifier.width(42.dp).height(42.dp)
                        )
                        Text(t(R.string.review_no_review_cards), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(top = 12.dp))
                        Text(t(R.string.review_confirm_or_correct_at_least_one_note_fir), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
                        FlowButton(
                            t(R.string.review_verify_on_notes_page), onGoNotes, modifier = Modifier.width(160.dp), height = 38.dp,
                            icon = Icons.AutoMirrored.Rounded.ArrowForward, iconSize = 15.dp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewStat(label: String, value: Int, color: Color, modifier: Modifier) {
    val c = flowColors()
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedNumber(value = value, style = MaterialTheme.typography.headlineSmall, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun ReviewGroupTitle(title: String) {
    val c = flowColors()
    Text(
        title, style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp)
    )
}

@Composable
private fun ReviewCardItem(
    card: ReviewCard,
    isWrong: Boolean,
    due: Boolean,
    answerShown: Boolean,
    busy: Boolean,
    mastery: Int,
    deleting: Boolean,
    dueText: String,
    onToggleAnswer: () -> Unit,
    onMastery: (Int) -> Unit,
    onDelete: () -> Unit
) {
    val c = flowColors()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = CardDefaults.shape,
        colors = CardDefaults.outlinedCardColors(containerColor = c.card, contentColor = c.text),
        border = BorderStroke(1.dp, if (isWrong) c.danger else c.divider)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                TagChip(if (isWrong) t(R.string.review_mistakes) else t(R.string.review_key_point), if (isWrong) c.onDanger else c.onPrimary, if (isWrong) c.danger else c.primary)
                Spacer(Modifier.weight(1f))
                Text(dueText, style = MaterialTheme.typography.labelSmall, color = if (due) c.primary else c.textHint, modifier = Modifier.padding(end = 8.dp))
                Text(card.masteryLabel(mastery), style = MaterialTheme.typography.labelSmall, color = if (mastery >= 3) c.success else c.warning)
            }
            Text(card.question, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.fillMaxWidth())
            AnimatedVisibility(
                visible = answerShown,
                enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                    fadeIn(animationSpec = motion.fastEffectsSpec()),
                exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                    fadeOut(animationSpec = motion.fastEffectsSpec())
            ) {
                Column {
                    Text(
                        card.answer, style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(MaterialTheme.shapes.small).background(c.bg).padding(8.dp)
                    )
                    Text(t(R.string.components_source) + com.flownote.learning.model.sanitizeSourceRef(card.sourceRef), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 6.dp))
                    if (isWrong && card.errorReason.isNotEmpty()) {
                        Text(
                            t(R.string.review_reason_0_1_time_s_in_total, card.errorReason, card.wrongCount.toString()),
                            style = MaterialTheme.typography.labelSmall, color = c.danger,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                FlowButton(
                    if (answerShown) t(R.string.review_hide_answer) else t(R.string.review_show_answer),
                    { haptics.tick(); onToggleAnswer() },
                    modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                    bg = c.primaryLight, fg = c.onPrimaryLight,
                    icon = if (answerShown) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, iconSize = 16.dp
                )
                Spacer(Modifier.width(6.dp))
                FlowButton(
                    t(R.string.data_needs_review),
                    { haptics.tick(); onMastery(1) },
                    modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                    bg = c.warningLight, fg = c.onWarningLight,
                    enabled = !busy, icon = Icons.Rounded.Autorenew, iconSize = 15.dp
                )
                Spacer(Modifier.width(6.dp))
                FlowButton(
                    if (isWrong) t(R.string.review_resolved) else t(R.string.data_mastered),
                    { haptics.confirm(); onMastery(3) },
                    modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                    bg = c.success, fg = c.onSuccess,
                    enabled = !busy, icon = Icons.Rounded.Check, iconSize = 15.dp
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.End
            ) {
                FlowButton(
                    t(R.string.review_delete_card),
                    { haptics.reject(); onDelete() },
                    height = 32.dp, fontSize = 11, horizontalPadding = 10.dp,
                    bg = c.dangerLight, fg = c.onDangerLight,
                    enabled = !deleting && !busy,
                    icon = Icons.Rounded.Delete, iconSize = 14.dp
                )
            }
        }
    }
}

private data class ReviewLoadedState(
    val pushStr: String,
    val mastery: Map<String, Int>,
    val counts: Map<String, Int>,
    val schedules: Map<String, ReviewSchedule>
)
