package com.flownote.learning

import android.app.Application
import android.content.Context
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.SecretStore
import com.flownote.learning.model.SettingsStore
import com.flownote.learning.model.WifiRelayChannel
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class FlowNoteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        SettingsStore.init(this)
        SecretStore.init(this)
        I18nService.init(this)
        try {
            WifiRelayChannel.startNetworkTracking(this)
        } catch (e: Exception) {
        }
        try {
            PDFBoxResourceLoader.init(this)
        } catch (e: Exception) {
        }
    }

    companion object {
        lateinit var appContext: Context
            private set
    }
}
