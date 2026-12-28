package com.flownote.learning

import com.flownote.learning.model.FlowLog
import android.app.Application
import android.content.Context
import com.flownote.learning.data.Storage
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.SecretStore
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.WifiRelayChannel
import com.flownote.learning.ui.trimLocalBitmapCache
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class FlowNoteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        // 供 AppContainer.appState（全局界面状态）与 ViewModel 工厂使用。
        AppContainer.init(this)
        // 语言最先恢复：后续初始化（含后台迁移/桌面小组件）取文案时立即使用正确语言。
        I18nService.init(this)
        SettingsStore.init(this)
        Storage.init(this)
        SecretStore.init(this)
        try {
            WifiRelayChannel.startNetworkTracking(this)
        } catch (e: Exception) {
            FlowLog.w("FlowNoteApp", "swallowed exception", e)
        }

        try {
            PDFBoxResourceLoader.init(this)
        } catch (e: Exception) {
            FlowLog.w("FlowNoteApp", "swallowed exception", e)
        }

    }

    companion object {
        lateinit var appContext: Context
            private set

        /**
         * 原 `ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW`（值 10）。
         * 该常量自 API 35 起标记弃用（运行态内存分级不再可靠），但本项目需要保留
         * 「内存吃紧即释放缩略图缓存」的既有行为，故以私有常量保留原阈值，行为不变。
         */
        private const val TRIM_LEVEL_RUNNING_LOW = 10
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 内存吃紧时释放缩略图位图缓存（32MB），避免后台被系统回收。
        if (level >= TRIM_LEVEL_RUNNING_LOW) {
            trimLocalBitmapCache()
        }
    }
}
