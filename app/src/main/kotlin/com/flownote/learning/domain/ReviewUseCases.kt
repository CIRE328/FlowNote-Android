package com.flownote.learning.domain

import android.content.Context
import com.flownote.learning.model.NotificationService
import com.flownote.learning.model.ReviewCard
import com.flownote.learning.model.ReviewCardStore
import com.flownote.learning.model.ReviewReminderScheduler
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.StudySession

/**
 * 复习用例：把复习卡片存储、复习提醒通知与设置键读写从界面层收拢到一处。
 *
 * 只做薄封装：参数、返回值、suspend 属性与调用顺序与原界面调用完全一致，
 * 编排与回滚仍留在界面（本阶段不改行为），后续阶段再逐步下沉。
 */
class ReviewUseCases(private val editor: SessionEditor) {

    /** 按当前会话快照同步生成/刷新复习卡片列表。 */
    suspend fun syncCards(sessions: List<StudySession> = editor.currentSessions): List<ReviewCard> =
        ReviewCardStore.sync(sessions)

    /** 删除单张复习卡片（成功返回 true）。 */
    suspend fun removeCard(card: ReviewCard): Boolean = ReviewCardStore.removeCard(card)

    /** 记录错题卡：知识点卡首次「需巩固」时生成，错题卡再次「需巩固」时累计错误次数并恢复激活。 */
    suspend fun recordMistake(card: ReviewCard, reason: String, now: Long = System.currentTimeMillis()): ReviewCard? =
        ReviewCardStore.recordMistake(card, reason, now)

    /** 攻克错题：归档错题卡，不再出现在错题列表与待复习统计。 */
    suspend fun resolveMistake(cardId: String, now: Long = System.currentTimeMillis()): ReviewCard? =
        ReviewCardStore.resolveMistake(cardId, now)

    /** 发送「待复习」本地通知，返回是否发送成功。 */
    fun publishReviewReminder(context: Context, count: Int): Boolean =
        NotificationService.publishReviewReminder(context, count)

    /** 读取设置键（复习掌握度 / 复习次数 / 推送开关 / 小组件计数等）。 */
    suspend fun getSetting(key: String, default: String = ""): String = SettingsStore.getString(key, default)

    /** 写入设置键，返回是否落盘成功。 */
    suspend fun putSetting(key: String, value: String): Boolean = SettingsStore.putString(key, value)

    /** 数据变化后重排复习提醒自动通知（高频调用在内部合并成一次）。 */
    suspend fun rescheduleReminder(context: Context, sessions: List<StudySession>) =
        ReviewReminderScheduler.reschedule(context, sessionsSnapshot = sessions)
}
