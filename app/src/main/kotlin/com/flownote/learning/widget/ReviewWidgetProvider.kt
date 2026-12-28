package com.flownote.learning.widget

import com.flownote.learning.model.FlowLog
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.widget.RemoteViews
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.toArgb
import com.flownote.learning.MainActivity
import com.flownote.learning.R
import com.flownote.learning.model.AIService
import com.flownote.learning.model.ColorSchemeService
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.KEY_THEME_MODE
import com.flownote.learning.model.ReviewCardStore
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.ThemeModeService
import com.flownote.learning.ui.generateMaterialScheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ReviewWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAsync(context) { updateWidgets(it, appWidgetManager, appWidgetIds.toList()) }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        updateAsync(context) { updateAll(it) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateAsync(context) { updateWidgets(it, appWidgetManager, listOf(appWidgetId)) }
    }

    /** 刷新需要读 DataStore（挂起），用 goAsync 延展广播生命周期，避免主线程阻塞。 */
    private fun updateAsync(context: Context, block: suspend (Context) -> Unit) {
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                block(app)
            } catch (e: Exception) {
                FlowLog.w("ReviewWidgetProvider", "swallowed exception", e)
            }

finally {
                try {
                    pending.finish()
                } catch (e: Exception) {
                    FlowLog.w("ReviewWidgetProvider", "swallowed exception", e)
                }

            }
        }
    }

    companion object {
        /** 点击桌面小组件「继续复习」时携带的显式动作：由 MainActivity 消费后跳转到采集页。 */
        const val ACTION_OPEN_CAPTURE_PAGE = "com.flownote.learning.action.OPEN_CAPTURE_PAGE"
        private const val KEY_PENDING = "widget_pending_count"

        private val textIds = intArrayOf(
            R.id.widget_title, R.id.widget_lang_tag, R.id.widget_count,
            R.id.widget_due_label, R.id.widget_hint
        )

        suspend fun computeDueCount(sessionsSnapshot: List<StudySession>? = null): Int {
            return try {
                // 调用方已持有会话快照时直接复用，避免重复全库读取
                val sessions = sessionsSnapshot ?: SessionStore.load()
                if (sessions.isNotEmpty()) {
                    val stored = ReviewCardStore.loadAllOrNull()
                    val cards = when {
                        // 读不到卡片时沿用上一次写入的计数，不能把「读失败」显示成 0
                        stored == null -> return SettingsStore.getString(KEY_PENDING, "0").toIntOrNull() ?: 0
                        stored.isNotEmpty() -> stored.filter { !it.resolved }
                        // 应用尚未对账落盘时兜底：仅按已入库笔记生成知识点卡。
                        else -> sessions.flatMap { AIService.generateReviewCards(it.notes) }
                    }
                    val schedules = ReviewScheduler.parseAll(SettingsStore.getString(ReviewScheduler.KEY_SCHEDULE, ""))
                    val now = System.currentTimeMillis()
                    cards.count { ReviewScheduler.isDue(schedules[it.id]?.dueAt ?: 0L, now) }
                } else {
                    SettingsStore.getString(KEY_PENDING, "0").toIntOrNull() ?: 0
                }
            } catch (e: Exception) {
                0
            }
        }

        /** 解析与 App 内部一致的容器色/内容色：跟随浅色/深色设置以及莫奈/自定义取色。 */
        private suspend fun resolvePalette(context: Context): Pair<Int, Int> {
            val themeMode = ThemeModeService.parse(SettingsStore.getString(KEY_THEME_MODE, ThemeModeService.SYSTEM))
            val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val dark = when (themeMode) {
                ThemeModeService.LIGHT -> false
                ThemeModeService.DARK -> true
                else -> systemDark
            }
            val scheme = try {
                val colorMode = ColorSchemeService.normalizeMode(
                    SettingsStore.getString(ColorSchemeService.KEY_COLOR_MODE, "")
                )
                if (colorMode == ColorSchemeService.MODE_CUSTOM) {
                    val seed = SettingsStore.getString(ColorSchemeService.KEY_SEED_COLOR, "")
                        .toLongOrNull()?.toInt() ?: ColorSchemeService.DEFAULT_SEED_COLOR
                    generateMaterialScheme(seed, dark)
                } else if (dark) {
                    dynamicDarkColorScheme(context)
                } else {
                    dynamicLightColorScheme(context)
                }
            } catch (e: Exception) {
                if (dark) darkColorScheme() else lightColorScheme()
            }
            return scheme.secondaryContainer.toArgb() to scheme.onSecondaryContainer.toArgb()
        }

        suspend fun updateAll(context: Context, sessionsSnapshot: List<StudySession>? = null) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, ReviewWidgetProvider::class.java))
            updateWidgets(context, manager, ids.toList(), sessionsSnapshot)
        }

        /**
         * 批量刷新：到期数量与配色对所有小组件相同，只计算一次
         * （原先每个 widget id 各做一次全库读取 + 卡片生成）。
         */
        private suspend fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            widgetIds: List<Int>,
            sessionsSnapshot: List<StudySession>? = null
        ) {
            if (widgetIds.isEmpty()) return
            val count = computeDueCount(sessionsSnapshot)
            val palette = try {
                resolvePalette(context)
            } catch (e: Exception) {
                FlowLog.w("ReviewWidgetProvider", "swallowed exception", e)
                null
            }
            for (id in widgetIds) {
                updateWidget(context, manager, id, count, palette)
            }
        }

        private suspend fun updateWidget(
            context: Context,
            manager: AppWidgetManager,
            widgetId: Int,
            count: Int,
            palette: Pair<Int, Int>?
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_review)
            val res = I18nService.resources(context)
            if (palette != null) {
                val (container, onContainer) = palette
                views.setInt(R.id.widget_bg_tint, "setBackgroundColor", container)
                for (id in textIds) {
                    views.setTextColor(id, onContainer)
                }
            }

            views.setTextViewText(R.id.widget_title, res.getString(R.string.widget_title))
            views.setTextViewText(R.id.widget_count, count.toString())
            views.setTextViewText(R.id.widget_lang_tag, res.getString(R.string.widget_tag_default))
            views.setTextViewText(R.id.widget_due_label, res.getString(R.string.widget_due_default))
            views.setTextViewText(R.id.widget_hint, res.getString(R.string.widget_hint_default))
            views.setContentDescription(
                R.id.widget_root,
                res.getString(R.string.widget_content_description, count)
            )
            val intent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN_CAPTURE_PAGE
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            }
            val pending = PendingIntent.getActivity(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pending)
            manager.updateAppWidget(widgetId, views)
        }
    }
}
