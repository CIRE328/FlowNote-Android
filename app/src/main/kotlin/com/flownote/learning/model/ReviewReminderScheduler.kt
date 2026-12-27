package com.flownote.learning.model

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * 复习提醒自动调度：
 * - 按最近到期卡片时间设置 AlarmManager 唤醒（setAndAllowWhileIdle，无需精确闹钟权限）；
 * - 到达复习时间且有到期卡片时由 [ReviewReminderReceiver] 自动调用 NotificationService 发通知；
 * - 已到期但未复习的卡片每 12 小时最多重复提醒一次，避免循环刷通知；
 * - 尊重「复习提醒」开关与通知权限；排期/笔记变化后由应用内调用 [reschedule] 重排。
 */
object ReviewReminderScheduler {
    const val ACTION_REVIEW_REMINDER = "com.flownote.learning.action.REVIEW_REMINDER"
    private const val KEY_PUSH = "review_push_enabled"
    const val KEY_LAST_FIRED = "review_reminder_last_fired_at"
    private const val REQUEST_CODE = 4301
    private const val REPEAT_INTERVAL_MS = 12L * 60L * 60L * 1000L
    private const val MIN_TRIGGER_DELAY_MS = 1000L
    private const val MAX_COALESCED_ROUNDS = 3

    private val rescheduleMutex = Mutex()

    @Volatile
    private var rescheduleCoalesced = false

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ReviewReminderReceiver::class.java).apply {
            action = ACTION_REVIEW_REMINDER
        }
        return PendingIntent.getBroadcast(
            context, REQUEST_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun cancel(context: Context) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            am.cancel(pendingIntent(context))
        } catch (e: Exception) {
            FlowLog.w("ReviewReminderScheduler", "swallowed exception", e)
        }

    }

    suspend fun reschedule(
        context: Context,
        now: Long = System.currentTimeMillis(),
        sessionsSnapshot: List<com.flownote.learning.model.StudySession>? = null
    ) {
        val appContext = context.applicationContext
        // 每次数据变化都会触发重排（读取全部会话 + 对账全部卡片），高频调用时合并成一次，
        // 避免连续写入时反复做全库读取。
        if (!rescheduleMutex.tryLock()) {
            rescheduleCoalesced = true
            return
        }
        try {
            var target = now
            var rounds = 0
            do {
                rescheduleCoalesced = false
                rescheduleOnce(appContext, target, sessionsSnapshot)
                target = System.currentTimeMillis()
                rounds++
            } while (rescheduleCoalesced && rounds < MAX_COALESCED_ROUNDS)
        } finally {
            rescheduleMutex.unlock()
        }
    }

    private suspend fun rescheduleOnce(
        appContext: Context,
        now: Long,
        sessionsSnapshot: List<com.flownote.learning.model.StudySession>? = null
    ) {
        try {
            if (SettingsStore.getString(KEY_PUSH, "true") == "false") {
                cancel(appContext)
                NotificationService.cancelReviewReminder(appContext)
                return
            }
            if (!NotificationService.hasPermission(appContext)) {
                cancel(appContext)
                return
            }
            val sessions = sessionsSnapshot ?: SessionStore.load()
            val cards = ReviewCardStore.sync(sessions, now).filter { !it.resolved }
            if (cards.isEmpty()) {
                cancel(appContext)
                NotificationService.cancelReviewReminder(appContext)
                return
            }
            val schedules = ReviewScheduler.loadAll()
            var hasOverdue = false
            var nextFuture: Long? = null
            for (card in cards) {
                val dueAt = schedules[card.id]?.dueAt ?: 0L
                if (ReviewScheduler.isDue(dueAt, now)) {
                    hasOverdue = true
                } else if (dueAt > 0 && (nextFuture == null || dueAt < nextFuture)) {
                    nextFuture = dueAt
                }
            }
            var triggerAt: Long? = nextFuture
            if (hasOverdue) {
                val lastFired = SettingsStore.getString(KEY_LAST_FIRED, "0").toLongOrNull() ?: 0L
                val repeatAt = if (lastFired > 0L) lastFired + REPEAT_INTERVAL_MS else now
                val overdueAt = if (repeatAt > now) repeatAt else now
                if (triggerAt == null || overdueAt < triggerAt) triggerAt = overdueAt
            } else {
                // 当前没有到期卡片：清除提醒记录与已有通知，下次到期时立即可触发。
                if (SettingsStore.getString(KEY_LAST_FIRED, "0") != "0") {
                    SettingsStore.putString(KEY_LAST_FIRED, "0")
                }
                NotificationService.cancelReviewReminder(appContext)
            }
            val target = triggerAt
            if (target == null) {
                cancel(appContext)
                return
            }
            val finalTarget = if (target <= now) now + MIN_TRIGGER_DELAY_MS else target
            val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, finalTarget, pendingIntent(appContext))
        } catch (e: Exception) {
            FlowLog.w("ReviewReminderScheduler", "swallowed exception", e)
        }

    }

    /** 闹钟到达：检查到期卡片数并自动发送通知，随后安排下一次提醒。 */
    suspend fun onAlarm(context: Context) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        try {
            if (SettingsStore.getString(KEY_PUSH, "true") == "false") {
                cancel(appContext)
                return
            }
            val sessions = SessionStore.load()
            val cards = ReviewCardStore.sync(sessions, now).filter { !it.resolved }
            val schedules = ReviewScheduler.loadAll()
            val pending = cards.count { ReviewScheduler.isDue(schedules[it.id]?.dueAt ?: 0L, now) }
            if (pending > 0) {
                if (NotificationService.hasPermission(appContext)) {
                    val sent = NotificationService.publishReviewReminder(appContext, pending)
                    if (sent) SettingsStore.putString(KEY_LAST_FIRED, now.toString())
                }
            } else {
                NotificationService.cancelReviewReminder(appContext)
            }
        } catch (e: Exception) {
            FlowLog.w("ReviewReminderScheduler", "swallowed exception", e)
        }

finally {
            reschedule(appContext)
        }
    }

    /** 手动发送提醒后记录发送时间，避免自动闹钟立刻重复提醒。 */
    suspend fun recordManualSend(context: Context, now: Long = System.currentTimeMillis()) {
        val appContext = context.applicationContext
        SettingsStore.putString(KEY_LAST_FIRED, now.toString())
        reschedule(appContext, now)
    }
}

class ReviewReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ReviewReminderScheduler.ACTION_REVIEW_REMINDER) return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                ReviewReminderScheduler.onAlarm(context.applicationContext)
            } finally {
                try {
                    pendingResult.finish()
                } catch (e: Exception) {
                    FlowLog.w("ReviewReminderScheduler", "swallowed exception", e)
                }

            }
        }
    }
}

class ReviewReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                ReviewReminderScheduler.reschedule(context.applicationContext)
            } finally {
                try {
                    pendingResult.finish()
                } catch (e: Exception) {
                    FlowLog.w("ReviewReminderScheduler", "swallowed exception", e)
                }

            }
        }
    }
}
