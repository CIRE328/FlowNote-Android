package com.flownote.learning

import com.flownote.learning.model.FlowLog
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import com.flownote.learning.data.Storage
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
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 内存吃紧时释放缩略图位图缓存（32MB），避免后台被系统回收。
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            trimLocalBitmapCache()
        }
    }
}
