package com.flownote.learning

import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.flownote.learning.model.ThemeModeService
import com.flownote.learning.ui.AppState
import com.flownote.learning.ui.FlowNoteTheme
import com.flownote.learning.ui.MainScreen
import com.flownote.learning.widget.ReviewWidgetProvider
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /**
     * 桌面小组件点击「继续复习」要求跳转到采集页，而不是停留在复习页或上次所在页面。
     * 兼容三种入口：新动作、上一版本动作，以及旧版小组件发出、不带 action 的显式 Intent。
     * 消费后在 Intent 上打标记，避免 Activity 重建时重复触发跳转。
     */
    private fun consumeCapturePageRequest(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_CAPTURE_REQUEST_CONSUMED, false)) return
        val categories = intent.categories
        val isLauncher = categories != null && categories.contains(Intent.CATEGORY_LAUNCHER)
        val action = intent.action
        // 旧版小组件 PendingIntent 是不带 action 的显式 Intent（部分系统回调里 component/categories 也可能为空），
        // 只要不是桌面启动器的 ACTION_MAIN + CATEGORY_LAUNCHER，就按小组件/应用内重启处理并跳采集页。
        val fromWidget = action == ReviewWidgetProvider.ACTION_OPEN_CAPTURE_PAGE ||
            action == ReviewWidgetProvider.ACTION_OPEN_CAPTURE_PAGE_LEGACY ||
            (action == null && !isLauncher)
        if (fromWidget) {
            AppState.requestCapturePage()
            intent.putExtra(EXTRA_CAPTURE_REQUEST_CONSUMED, true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 最低支持 Android 12（API 31）：低于该版本的设备拒绝启动
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            setContent {
                FlowNoteTheme {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("FlowNote 需要 Android 12（API 31）及以上系统")
                    }
                }
            }
            return
        }
        enableEdgeToEdge()
        applyLaunchWindowBackground()
        AppState.attachActivity(this)
        lifecycleScope.launch {
            AppState.init(applicationContext)
            consumeCapturePageRequest(intent)
            // 用新动作刷新已存在的桌面小组件 PendingIntent，旧版组件也能走到采集页逻辑
            AppState.refreshReviewWidget()
            setContent {
                FlowNoteTheme {
                    MainScreen()
                }
            }
            // 先展示界面，再在后台解析外部分享/NFC 接力包并弹出确认框，避免冷启动主线程无界面阻塞。
            AppState.handleRelayIntent(intent, applicationContext)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeCapturePageRequest(intent)
        lifecycleScope.launch {
            AppState.handleRelayIntent(intent, applicationContext)
        }
    }

    override fun onResume() {
        super.onResume()
        // 壁纸/系统主题可能已变化，回到前台时同步刷新小组件配色
        AppState.refreshReviewWidget()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppState.refreshReviewWidget()
    }

    /** 在首帧前按已保存的深浅色模式设置窗口背景，减少手动深浅色与系统不一致时的启动闪色。 */
    private fun applyLaunchWindowBackground() {
        try {
            val prefs = getSharedPreferences("flownote_store", MODE_PRIVATE)
            val mode = ThemeModeService.parse(prefs.getString("theme_mode", ThemeModeService.SYSTEM) ?: ThemeModeService.SYSTEM)
            val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val dark = when (mode) {
                ThemeModeService.DARK -> true
                ThemeModeService.LIGHT -> false
                else -> systemDark
            }
            window.setBackgroundDrawable(ColorDrawable(if (dark) 0xFF141218.toInt() else 0xFFFEF7FF.toInt()))
        } catch (e: Exception) {
        }
    }

    companion object {
        private const val EXTRA_CAPTURE_REQUEST_CONSUMED = "flownote_capture_request_consumed"
    }
}
