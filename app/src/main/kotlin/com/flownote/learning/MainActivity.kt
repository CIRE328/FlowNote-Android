package com.flownote.learning

import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.FlowLog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.text.TextUtilsCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.lifecycleScope
import com.flownote.learning.model.I18nService
import java.util.Locale
import com.flownote.learning.model.KEY_THEME_MODE
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.ThemeModeService
import com.flownote.learning.ui.FlowNoteTheme
import com.flownote.learning.vm.AppViewModel
import com.flownote.learning.ui.main.MainScreen
import com.flownote.learning.widget.ReviewWidgetProvider
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val vm: AppViewModel by viewModels { AppContainer.viewModelFactory }
    private var lastNightMode: Int = -1
    private var lastLocales: String = ""

    /** 桌面小组件点击「继续复习」时跳转到采集页；消费后在 Intent 上打标记，避免 Activity 重建时重复触发。 */
    private fun consumeCapturePageRequest(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_CAPTURE_REQUEST_CONSUMED, false)) return
        if (intent.action == ReviewWidgetProvider.ACTION_OPEN_CAPTURE_PAGE) {
            vm.requestCapturePage()
            intent.putExtra(EXTRA_CAPTURE_REQUEST_CONSUMED, true)
        }
    }

    /** Activity 自身的资源按进程内当前语言包装，切换语言时不重建 Activity，仅重组界面文案。 */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(I18nService.localizedContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.attachActivity(this)
        lastNightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        lastLocales = resources.configuration.locales.toLanguageTags()
        // 界面先行：立即挂载 Compose 内容，会话数据加载与小组件/接力包处理放到后台协程，
        // 首帧不再等待存储读取完成。
        lifecycleScope.launch { applyLaunchWindowBackground() }
        setContent {
            // 读取当前生效语言快照：语言切换（含系统应用语言设置）时驱动重组与布局方向更新。
            val languageTag = I18nService.currentLanguage()
            val layoutDirection = if (
                TextUtilsCompat.getLayoutDirectionFromLocale(Locale.forLanguageTag(languageTag.ifEmpty { "en-US" })) ==
                ViewCompat.LAYOUT_DIRECTION_RTL
            ) LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                FlowNoteTheme {
                    MainScreen()
                }
            }
        }
        consumeCapturePageRequest(intent)
        lifecycleScope.launch {
            vm.init()
            vm.refreshReviewWidget()
            // 界面已展示，再在后台解析外部分享/NFC 接力包并弹出确认框，避免冷启动无界面阻塞。
            vm.handleRelayIntent(intent, applicationContext)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeCapturePageRequest(intent)
        lifecycleScope.launch {
            vm.handleRelayIntent(intent, applicationContext)
        }
    }

    override fun onResume() {
        super.onResume()
        // 壁纸/系统主题可能已变化，回到前台时同步刷新小组件配色；
        // 短时间内重复回前台（切通知栏、权限弹窗等）不重复做全量同步。
        vm.refreshReviewWidget(WIDGET_REFRESH_MIN_INTERVAL_MS)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 系统「应用语言」或系统语言变化：刷新进程内语言状态，不重建 Activity。
        I18nService.onSystemConfigurationChanged()
        vm.syncLanguageFromI18n()
        // 只有影响配色/文案的配置真正变化（深浅色、语言）才刷新小组件，滑动分屏等不触发。
        val night = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val locales = newConfig.locales.toLanguageTags()
        if (night == lastNightMode && locales == lastLocales) return
        lastNightMode = night
        lastLocales = locales
        vm.refreshReviewWidget(WIDGET_REFRESH_MIN_INTERVAL_MS)
    }

    /** 在首帧前按已保存的深浅色模式设置窗口背景，减少手动深浅色与系统不一致时的启动闪色。 */
    private suspend fun applyLaunchWindowBackground() {
        try {
            val mode = ThemeModeService.parse(SettingsStore.getString(KEY_THEME_MODE, ThemeModeService.SYSTEM))
            val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val dark = when (mode) {
                ThemeModeService.DARK -> true
                ThemeModeService.LIGHT -> false
                else -> systemDark
            }
            window.setBackgroundDrawable(ColorDrawable(if (dark) 0xFF141218.toInt() else 0xFFFEF7FF.toInt()))
        } catch (e: Exception) {
            FlowLog.w("MainActivity", "swallowed exception", e)
        }

    }

    companion object {
        private const val EXTRA_CAPTURE_REQUEST_CONSUMED = "flownote_capture_request_consumed"
        /** onResume / 配置变化触发的小组件刷新最小间隔，避免重复全量对账。 */
        private const val WIDGET_REFRESH_MIN_INTERVAL_MS = 5_000L
    }
}
