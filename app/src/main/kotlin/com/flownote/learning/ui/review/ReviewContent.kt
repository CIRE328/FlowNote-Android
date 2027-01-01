package com.flownote.learning.ui.review

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.CardKind
import com.flownote.learning.model.ReviewCard
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.t
import com.flownote.learning.ui.AnimatedNumber
import com.flownote.learning.ui.CardBox
import com.flownote.learning.ui.FlowButton
import com.flownote.learning.ui.FlowDivider
import com.flownote.learning.ui.FlowSwitch
import com.flownote.learning.ui.NativeVerticalScrollbar
import com.flownote.learning.ui.TagChip
import com.flownote.learning.ui.flowColors
import com.flownote.learning.ui.screenBottomPadding
import com.flownote.learning.ui.screenTopPadding

/**
 * 复习屏无状态内容：只接收 [ReviewUiState]、草稿态容器与回调。
 *
 * 不持有视图模型引用、不调存储 / 服务、不起业务协程；所有可变输入都来自参数。
 * 草稿态（「仅看待复习」开关、答案展开项）由 [ReviewDraftState] 传入，这里只读值并回写。
 * 触感反馈与一次性事件落地在 [ReviewScreen] 里完成。
 */
@Composable
fun ReviewContent(
    state: ReviewUiState,
    draft: ReviewDraftState,
    onAction: (ReviewAction) -> Unit,
    onToggleAnswer: (String) -> Unit,
    onDueOnlyChange: (Boolean) -> Unit,
    onGoNotes: () -> Unit
) {
    val c = flowColors()
    val schedules = state.schedules
    val now = state.now

    fun isDue(card: ReviewCard): Boolean = ReviewScheduler.isDue(schedules[card.id]?.dueAt ?: 0L, now)

    fun filterDue(list: List<ReviewCard>): List<ReviewCard> = if (!draft.dueOnly) list else list.filter { isDue(it) }

    fun dueCount(): Int = state.cards.count { !it.resolved && isDue(it) }

    val activeCards = remember(state.cards, state.cardsRev) { state.cards.filter { !it.resolved } }
    val reviewCards = remember(activeCards, schedules, state.cardsRev) {
        activeCards.filter { it.kind != CardKind.WRONG }.sortedBy { schedules[it.id]?.dueAt ?: 0L }
    }
    val wrongCards = remember(activeCards, schedules, state.cardsRev) {
        activeCards.filter { it.kind == CardKind.WRONG }.sortedBy { schedules[it.id]?.dueAt ?: 0L }
    }
    val masteredCount = remember(activeCards, state.cardsRev, state.masteryById) {
        activeCards.count { (state.masteryById[it.id] ?: 0) >= 3 }
    }
    val dueWrongCards = remember(wrongCards, schedules, draft.dueOnly, now, state.cardsRev) { filterDue(wrongCards) }
    val dueReviewCards = remember(reviewCards, schedules, draft.dueOnly, now, state.cardsRev) { filterDue(reviewCards) }

    val listState = rememberLazyListState()
    Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = screenTopPadding(), bottom = screenBottomPadding()
            )
        ) {
            // 复习概览
            item(key = "overview") {
                ReviewOverviewItem(dueCount(), reviewCards.size, wrongCards.size, masteredCount)
                Spacer(Modifier.height(12.dp))
            }

            // 控制区
            item(key = "controls") {
                ReviewControlsItem(
                    dueCount = dueCount(),
                    dueOnly = draft.dueOnly,
                    pushEnabled = state.pushEnabled,
                    reminderBusy = state.reminderBusy,
                    onDueOnlyChange = onDueOnlyChange,
                    onPushEnabledChange = { if (it != state.pushEnabled) onAction(ReviewAction.SetPushEnabled(it)) },
                    onSendReminder = { onAction(ReviewAction.SendReminder) }
                )
                Spacer(Modifier.height(12.dp))
            }

            // 今日卡片标题
            item(key = "title") {
                ReviewTitleItem(
                    regenerating = state.regenerating,
                    masteryBusy = state.masteryBusyIds.isNotEmpty(),
                    onRegenerate = { onAction(ReviewAction.Regenerate) }
                )
            }

            if (dueWrongCards.isNotEmpty()) {
                item(key = "wrongHeader") { ReviewGroupTitle(t(R.string.review_mistake_cards)) }
                items(dueWrongCards, key = { "wrong_${it.id}" }) { card ->
                    ReviewCardListItem(
                        card = card,
                        isWrong = true,
                        due = isDue(card),
                        answerShown = draft.expandedIds.contains(card.id),
                        busy = state.masteryBusyIds.contains(card.id),
                        mastery = state.masteryById[card.id] ?: 0,
                        deleting = state.deletingIds.contains(card.id),
                        dueText = ReviewScheduler.dueText(schedules[card.id]?.dueAt ?: 0L, now),
                        onToggleAnswer = { onToggleAnswer(card.id) },
                        onMastery = { level -> onAction(ReviewAction.MarkMastery(card, level)) },
                        onDelete = { onAction(ReviewAction.DeleteCard(card)) }
                    )
                }
            }
            if (dueReviewCards.isNotEmpty()) {
                item(key = "reviewHeader") { ReviewGroupTitle(t(R.string.review_review_cards)) }
                items(dueReviewCards, key = { "review_${it.id}" }) { card ->
                    ReviewCardListItem(
                        card = card,
                        isWrong = false,
                        due = isDue(card),
                        answerShown = draft.expandedIds.contains(card.id),
                        busy = state.masteryBusyIds.contains(card.id),
                        mastery = state.masteryById[card.id] ?: 0,
                        deleting = state.deletingIds.contains(card.id),
                        dueText = ReviewScheduler.dueText(schedules[card.id]?.dueAt ?: 0L, now),
                        onToggleAnswer = { onToggleAnswer(card.id) },
                        onMastery = { level -> onAction(ReviewAction.MarkMastery(card, level)) },
                        onDelete = { onAction(ReviewAction.DeleteCard(card)) }
                    )
                }
            }
            if (activeCards.isNotEmpty() && filterDue(activeCards).isEmpty()) {
                item(key = "emptyDue") { ReviewEmptyDueItem() }
            }
            if (activeCards.isEmpty()) {
                item(key = "emptyAll") { ReviewEmptyAllItem(onGoNotes) }
            }
        }
        NativeVerticalScrollbar(listState)
    }
}

/** 复习概览卡：待复习 / 知识点卡 / 错题卡 / 已掌握四项统计。 */
@Composable
private fun ReviewOverviewItem(dueCount: Int, reviewCount: Int, wrongCount: Int, masteredCount: Int) {
    val c = flowColors()
    CardBox {
        Row(modifier = Modifier.fillMaxWidth()) {
            ReviewStat(t(R.string.review_due_today_2), dueCount, c.warning, Modifier.weight(1f))
            ReviewStat(t(R.string.review_review), reviewCount, c.primary, Modifier.weight(1f))
            ReviewStat(t(R.string.review_mistakes), wrongCount, c.danger, Modifier.weight(1f))
            ReviewStat(t(R.string.data_mastered), masteredCount, c.success, Modifier.weight(1f))
        }
    }
}

/** 控制区：「仅看待复习」开关 + 复习提醒总开关 + 立即发送提醒按钮。 */
@Composable
private fun ReviewControlsItem(
    dueCount: Int,
    dueOnly: Boolean,
    pushEnabled: Boolean,
    reminderBusy: Boolean,
    onDueOnlyChange: (Boolean) -> Unit,
    onPushEnabledChange: (Boolean) -> Unit,
    onSendReminder: () -> Unit
) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme
    CardBox(animateSize = true) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Text(t(R.string.review_due_today_only), style = MaterialTheme.typography.bodyMedium, color = c.text)
                TagChip(dueCount.toString(), c.onWarningLight, c.warningLight, Modifier.padding(start = 6.dp))
            }
            FlowSwitch(dueOnly, { onDueOnlyChange(it) })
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
            FlowSwitch(pushEnabled, { onPushEnabledChange(it) })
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
                    t(R.string.review_send_review_reminder_now), onSendReminder, modifier = Modifier.fillMaxWidth(), height = 36.dp,
                    bg = c.primaryLight, fg = c.onPrimaryLight, enabled = !reminderBusy,
                    icon = Icons.Rounded.NotificationsActive, iconSize = 14.dp
                )
            }
        }
    }
}

/** 今日卡片标题行 + 重新生成按钮。 */
@Composable
private fun ReviewTitleItem(regenerating: Boolean, masteryBusy: Boolean, onRegenerate: () -> Unit) {
    val c = flowColors()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(t(R.string.review_today_s_cards), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
        FlowButton(
            t(R.string.profile_regenerate),
            onRegenerate,
            bg = c.primaryLight, fg = c.onPrimaryLight, height = 32.dp, radius = 8.dp, horizontalPadding = 10.dp,
            icon = Icons.Rounded.Refresh, iconSize = 14.dp,
            enabled = !regenerating && !masteryBusy
        )
    }
}

/** 列表项外层：列表项进出场 / 位移动画 + 卡片本体 + 底部间距。 */
@Composable
private fun LazyItemScope.ReviewCardListItem(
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
    val motion = MaterialTheme.motionScheme
    Column(
        modifier = Modifier.animateItem(
            fadeInSpec = motion.fastEffectsSpec(),
            placementSpec = motion.defaultSpatialSpec<IntOffset>(),
            fadeOutSpec = motion.fastEffectsSpec()
        )
    ) {
        ReviewCardItem(
            card = card,
            isWrong = isWrong,
            due = due,
            answerShown = answerShown,
            busy = busy,
            mastery = mastery,
            deleting = deleting,
            dueText = dueText,
            onToggleAnswer = onToggleAnswer,
            onMastery = onMastery,
            onDelete = onDelete
        )
        Spacer(Modifier.height(12.dp))
    }
}

/** 单张复习卡片：题型标签 + 到期文案 + 掌握度 + 问题 / 答案 + 评分与删除按钮。 */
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
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(MaterialTheme.shapes.small).background(c.subCard).padding(8.dp)
                    )
                    Text(t(R.string.components_source) + card.sourceRef, style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 6.dp))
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
                    onToggleAnswer,
                    modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                    bg = c.primaryLight, fg = c.onPrimaryLight,
                    icon = if (answerShown) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, iconSize = 16.dp
                )
                Spacer(Modifier.width(6.dp))
                FlowButton(
                    t(R.string.data_needs_review),
                    { onMastery(1) },
                    modifier = Modifier.weight(1f), height = 40.dp, fontSize = 11, horizontalPadding = 8.dp,
                    bg = c.warningLight, fg = c.onWarningLight,
                    enabled = !busy, icon = Icons.Rounded.Autorenew, iconSize = 15.dp
                )
                Spacer(Modifier.width(6.dp))
                FlowButton(
                    if (isWrong) t(R.string.review_resolved) else t(R.string.data_mastered),
                    { onMastery(3) },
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
                    onDelete,
                    height = 32.dp, fontSize = 11, horizontalPadding = 10.dp,
                    bg = c.dangerLight, fg = c.onDangerLight,
                    enabled = !deleting && !busy,
                    icon = Icons.Rounded.Delete, iconSize = 14.dp
                )
            }
        }
    }
}

/** 今日无到期卡片的空态。 */
@Composable
private fun ReviewEmptyDueItem() {
    val c = flowColors()
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp)) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = c.success,
            modifier = Modifier.width(36.dp).height(36.dp)
        )
        Text(t(R.string.review_no_cards_due_today), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(top = 8.dp))
        Text(t(R.string.review_turn_off_due_today_only_to_see_all), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
    }
}

/** 没有任何复习卡片的空态：引导去笔记页核对。 */
@Composable
private fun ReviewEmptyAllItem(onGoNotes: () -> Unit) {
    val c = flowColors()
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 48.dp)) {
        Icon(
            imageVector = Icons.Rounded.StarBorder,
            contentDescription = null,
            tint = c.divider,
            modifier = Modifier.width(42.dp).height(42.dp)
        )
        Text(t(R.string.review_no_review_cards), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(top = 12.dp))
        Text(t(R.string.review_confirm_or_correct_at_least_one_note), style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
        FlowButton(
            t(R.string.review_verify_on_notes_page), onGoNotes, modifier = Modifier.width(160.dp), height = 38.dp,
            icon = Icons.AutoMirrored.Rounded.ArrowForward, iconSize = 15.dp
        )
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

/**
 * 预览：假 UiState。
 *
 * 注意：文案走 [t]，预览进程若未初始化多语言服务会抛 IllegalStateException（与前三屏一致，未为此改动 model）。
 */
@Preview(showBackground = true, widthDp = 360)
@Composable
private fun ReviewContentPreview() {
    MaterialTheme {
        ReviewContent(
            state = ReviewUiState(
                cards = listOf(
                    ReviewCard(
                        id = "card-1",
                        question = "Compose 里 Modifier 的顺序为什么影响结果？",
                        answer = "每个 Modifier 只修改自己这一层的约束与绘制，顺序不同等于包装顺序不同。",
                        sourceNoteId = "note-1",
                        sourceRef = "《Compose 实战》第 3 节",
                        kind = CardKind.REVIEW
                    ),
                    ReviewCard(
                        id = "wrong-1",
                        question = "Room 迁移失败时应该怎么处理？",
                        answer = "回滚到旧版本并保留原库文件，避免破坏用户数据。",
                        sourceNoteId = "note-2",
                        sourceRef = "《数据层笔记》",
                        kind = CardKind.WRONG,
                        errorReason = "需巩固时未答出",
                        wrongCount = 2
                    )
                ),
                masteryById = mapOf("card-1" to 3, "wrong-1" to 1),
                countsById = mapOf("card-1" to 2, "wrong-1" to 1),
                now = 1_767_000_000_000L
            ),
            draft = rememberReviewDraftState(),
            onAction = {},
            onToggleAnswer = {},
            onDueOnlyChange = {},
            onGoNotes = {}
        )
    }
}
