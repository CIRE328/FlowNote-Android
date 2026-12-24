package com.flownote.learning.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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
import com.flownote.learning.model.ReviewCardStore
import com.flownote.learning.model.ReviewScheduler
import com.flownote.learning.model.StorageService
import com.flownote.learning.model.ThemeModeService
import com.flownote.learning.ui.generateMaterialScheme

class ReviewWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateWidget(context, appWidgetManager, id)
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        updateAll(context)
    }

    companion object {
        /** 点击桌面小组件「继续复习」时携带的显式动作：由 MainActivity 消费后跳转到采集页。 */
        const val ACTION_OPEN_CAPTURE_PAGE = "com.flownote.learning.action.OPEN_CAPTURE_PAGE"
        /** 兼容上一版本小组件已发出的 PendingIntent。 */
        const val ACTION_OPEN_CAPTURE_PAGE_LEGACY = "com.flownote.learning.action.OPEN_DEFAULT_PAGE"
        private const val STORE_NAME = "flownote_store"
        private const val KEY_SESSIONS = "sessions_json"
        private const val KEY_SCHEDULE = "review_schedule_v1"
        private const val KEY_PENDING = "widget_pending_count"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_COLOR_MODE = "color_mode"
        private const val KEY_SEED_COLOR = "seed_color"

        private val textIds = intArrayOf(
            R.id.widget_title, R.id.widget_lang_tag, R.id.widget_count,
            R.id.widget_due_label, R.id.widget_hint
        )

        fun computeDueCount(context: Context): Int {
            return try {
                val prefs = context.getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)
                val sessionsJson = prefs.getString(KEY_SESSIONS, "") ?: ""
                if (sessionsJson.isNotEmpty()) {
                    val stored = ReviewCardStore.parseAll(prefs.getString(ReviewCardStore.KEY_CARDS, "") ?: "")
                    val cards = if (stored.isNotEmpty()) {
                        stored.filter { !it.resolved }
                    } else {
                        // 应用尚未对账落盘时兜底：仅按已入库笔记生成知识点卡。
                        StorageService.decodeSessions(sessionsJson).flatMap { AIService.generateReviewCards(it.notes) }
                    }
                    val schedules = ReviewScheduler.parseAll(prefs.getString(KEY_SCHEDULE, "") ?: "")
                    val now = System.currentTimeMillis()
                    cards.count { ReviewScheduler.isDue(schedules[it.id]?.dueAt ?: 0L, now) }
                } else {
                    (prefs.getString(KEY_PENDING, "0") ?: "0").toIntOrNull() ?: 0
                }
            } catch (e: Exception) {
                0
            }
        }

        /** 解析与 App 内部一致的容器色/内容色：跟随浅色/深色设置以及莫奈/自定义取色。 */
        private fun resolvePalette(context: Context, prefs: SharedPreferences): Pair<Int, Int> {
            val themeMode = ThemeModeService.parse(prefs.getString(KEY_THEME_MODE, ThemeModeService.SYSTEM) ?: ThemeModeService.SYSTEM)
            val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val dark = when (themeMode) {
                ThemeModeService.LIGHT -> false
                ThemeModeService.DARK -> true
                else -> systemDark
            }
            val scheme = try {
                val colorMode = ColorSchemeService.normalizeMode(prefs.getString(KEY_COLOR_MODE, "") ?: "")
                if (colorMode == ColorSchemeService.MODE_CUSTOM) {
                    val seed = prefs.getString(KEY_SEED_COLOR, "")?.toLongOrNull()?.toInt()
                        ?: ColorSchemeService.DEFAULT_SEED_COLOR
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

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, ReviewWidgetProvider::class.java))
            for (id in ids) {
                updateWidget(context, manager, id)
            }
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_review)
            val prefs = try {
                context.getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)
            } catch (e: Exception) {
                null
            }
            val count = computeDueCount(context)
            val en = try {
                prefs?.getString("language", "zh-CN") == "en-US"
            } catch (e: Exception) {
                false
            }
            if (prefs != null) {
                try {
                    val (container, onContainer) = resolvePalette(context, prefs)
                    views.setInt(R.id.widget_bg_tint, "setBackgroundColor", container)
                    for (id in textIds) {
                        views.setTextColor(id, onContainer)
                    }
                } catch (e: Exception) {
                }
            }
            views.setTextViewText(R.id.widget_count, count.toString())
            views.setTextViewText(R.id.widget_lang_tag, if (en) "Review" else context.getString(R.string.widget_tag_default))
            views.setTextViewText(R.id.widget_due_label, if (en) "due" else context.getString(R.string.widget_due_default))
            views.setTextViewText(R.id.widget_hint, if (en) "Tap to continue →" else context.getString(R.string.widget_hint_default))
            views.setContentDescription(
                R.id.widget_root,
                if (en) "FlowNote: $count due for review. Tap to open Capture."
                else "FlowNote：$count 张待复习，点击进入采集页"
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

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: android.os.Bundle) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateWidget(context, appWidgetManager, appWidgetId)
    }
}
