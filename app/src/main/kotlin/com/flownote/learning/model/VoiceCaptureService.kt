package com.flownote.learning.model

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.flownote.learning.MainActivity
import com.flownote.learning.R

/**
 * 语音采集前台服务（microphone 类型）：
 * 实时语音转写与纯录音启动时开启常驻通知，保证应用退到后台、打开系统相机/相册或系统文件选择器时仍可继续采集。
 */
class VoiceCaptureService : Service() {
    companion object {
        const val MODE_REALTIME = "realtime"
        const val MODE_RECORD = "record"
        private const val CHANNEL_ID = "flownote_voice_capture"
        private const val NOTIF_ID = 1002
        private const val ACTION_START = "com.flownote.learning.action.VOICE_CAPTURE_START"

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var activeMode: String = ""
            private set

        @Volatile
        private var desiredRunning: Boolean = false

        private fun appContext(context: Context): Context = context.applicationContext

        private fun ensureChannel(context: Context) {
            try {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                val existing = manager.getNotificationChannel(CHANNEL_ID)
                val importance = existing?.importance ?: NotificationManager.IMPORTANCE_LOW
                // 重建同 id 渠道以刷新语言切换后的名称与描述；importance 保持用户当前设置。
                val channel = NotificationChannel(
                    CHANNEL_ID, t(R.string.voicecapture_voice_capture), importance
                ).apply {
                    description = t(R.string.voicecapture_ongoing_notification_while_live)
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
                manager.createNotificationChannel(channel)
            } catch (e: Exception) {
                FlowLog.w("VoiceCaptureService", "swallowed exception", e)
            }

        }

        /** 供语言切换后主动刷新语音采集通知渠道名称与描述。 */
        fun refreshChannel(context: Context) {
            ensureChannel(appContext(context))
        }

        private fun buildNotification(context: Context, title: String, text: String): Notification {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context, 1002, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pending)
                .build()
        }

        private fun startCapture(context: Context, mode: String) {
            val app = appContext(context)
            desiredRunning = true
            val intent = Intent(app, VoiceCaptureService::class.java).apply {
                action = ACTION_START
                putExtra("mode", mode)
            }
            try {
                ContextCompat.startForegroundService(app, intent)
            } catch (e: Exception) {
                desiredRunning = false
                // 应用不在前台等场景无法启动前台服务时，不阻断前台采集。
            }
        }

        fun startRealtime(context: Context) = startCapture(context, MODE_REALTIME)

        fun startRecording(context: Context) = startCapture(context, MODE_RECORD)

        /** 更新常驻通知文案（如录音暂停/继续）。 */
        @SuppressLint("MissingPermission")
        fun update(context: Context, title: String, text: String = t(R.string.voicecapture_tap_to_return_to_flownote)) {
            if (!running) return
            val app = appContext(context)
            try {
                ensureChannel(app)
                if (!NotificationService.hasPermission(app)) return
                val notification = buildNotification(app, title, text)
                NotificationManagerCompat.from(app).notify(NOTIF_ID, notification)
            } catch (e: Exception) {
                FlowLog.w("VoiceCaptureService", "swallowed exception", e)
            }

        }

        fun stop(context: Context) {
            val app = appContext(context)
            desiredRunning = false
            running = false
            activeMode = ""
            try {
                app.stopService(Intent(app, VoiceCaptureService::class.java))
            } catch (e: Exception) {
                FlowLog.w("VoiceCaptureService", "swallowed exception", e)
            }

            try {
                NotificationManagerCompat.from(app).cancel(NOTIF_ID)
            } catch (e: Exception) {
                FlowLog.w("VoiceCaptureService", "swallowed exception", e)
            }

        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) {
            if (!desiredRunning) {
                stopSelf()
                return START_NOT_STICKY
            }
            val mode = if (intent.getStringExtra("mode") == MODE_RECORD) MODE_RECORD else MODE_REALTIME
            activeMode = mode
            ensureChannel(this)
            val title = if (mode == MODE_RECORD) t(R.string.voicecapture_recording) else t(R.string.voicecapture_live_transcription_in_progress)
            val notification = buildNotification(this, title, t(R.string.voicecapture_tap_to_return_to_flownote))
            try {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                running = true
            } catch (e: Exception) {
                running = false
                try {
                    stopSelf()
                } catch (ignored: Exception) {
                    FlowLog.w("VoiceCaptureService", "swallowed exception", ignored)
                }

            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        activeMode = ""
        desiredRunning = false
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            FlowLog.w("VoiceCaptureService", "swallowed exception", e)
        }

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
