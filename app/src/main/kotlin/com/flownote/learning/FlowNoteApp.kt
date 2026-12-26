package com.flownote.learning

import android.app.Application
import android.content.Context
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.SecretStore
import com.flownote.learning.model.SettingsStore
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class FlowNoteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        SettingsStore.init(this)
        SecretStore.init(this)
        I18nService.init(this)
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
