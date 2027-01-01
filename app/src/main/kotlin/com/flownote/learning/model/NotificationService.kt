package com.flownote.learning.model

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.flownote.learning.MainActivity
import com.flownote.learning.R

object NotificationService {
    private const val REVIEW_NOTIFICATION_ID = 1001
    private const val CHANNEL_ID = "flownote_review"
    private const val ACTION_OPEN_FROM_NOTIFICATION = "com.flownote.learning.action.OPEN_FROM_NOTIFICATION"

    fun hasPermission(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return false
        return true
    }

    private fun ensureChannel(context: Context): Boolean {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        val importance = existing?.importance ?: NotificationManager.IMPORTANCE_DEFAULT
        // 每次进入/切换语言都重新写入名称与描述，确保系统通知设置里的渠道文案跟随当前语言刷新。
        val channel = NotificationChannel(
            CHANNEL_ID, t(R.string.notification_review_reminders), importance
        ).apply {
            description = t(R.string.notification_flownote_relay_style_ai_learning_flow)
        }
        manager.createNotificationChannel(channel)
        if (existing != null && existing.importance == NotificationManager.IMPORTANCE_NONE) {
            // 用户手动禁用了该渠道，notify() 不会抛异常，必须主动返回失败。
            return false
        }
        return true
    }

    /** 语言切换或系统应用语言变化后刷新所有常驻通知渠道的本地化名称与描述。 */
    fun syncChannels(context: Context) {
        try {
            ensureChannel(context)
        } catch (e: Exception) {
            FlowLog.w("NotificationService", "syncChannels failed", e)
        }
        VoiceCaptureService.refreshChannel(context)
    }

    @SuppressLint("MissingPermission")
    fun publishReviewReminder(context: Context, count: Int): Boolean {
        return try {
            if (!hasPermission(context)) return false
            if (!ensureChannel(context)) return false
            val intent = Intent(context, MainActivity::class.java).apply {
                // 显式动作，避免被 MainActivity 误判为桌面小组件入口而重置到采集页
                action = ACTION_OPEN_FROM_NOTIFICATION
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(t(R.string.notification_review_reminders))
                .setContentText(tp(R.plurals.plural_review_cards_notification, count, count.toString()))
                .setSubText(t(R.string.notification_flownote_relay_style_ai_learning_flow))
                .setAutoCancel(true)
                .setContentIntent(pending)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            val manager = NotificationManagerCompat.from(context)
            manager.notify(REVIEW_NOTIFICATION_ID, notification)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun cancelReviewReminder(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(REVIEW_NOTIFICATION_ID)
        } catch (e: Exception) {
            FlowLog.w("NotificationService", "swallowed exception", e)
        }

    }
}
