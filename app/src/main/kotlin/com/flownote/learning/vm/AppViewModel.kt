package com.flownote.learning.vm

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.StudySession
import kotlinx.coroutines.flow.StateFlow

/**
 * 应用级 ViewModel（阶段 3 拆分自原 `FlowNoteViewModel` 的全局部分）：
 * 只对外暴露全局状态的只读入口与 Activity 生命周期钩子，真正的状态与逻辑在进程内单例 [AppState] 里，
 * 各屏级 ViewModel 通过 [AppContainer.appState] 共享同一份，因此无需改任何 UseCase 签名。
 */
class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val state: AppState get() = AppContainer.appState

    val sessions: StateFlow<List<StudySession>> get() = state.sessions
    val activeId: StateFlow<String> get() = state.activeId
    val language: StateFlow<String> get() = state.language
    val effectiveLanguage: StateFlow<String> get() = state.effectiveLanguage
    val themeMode: StateFlow<String> get() = state.themeMode
    val hapticEnabled: StateFlow<Boolean> get() = state.hapticEnabled
    val colorMode: StateFlow<String> get() = state.colorMode
    val seedColor: StateFlow<Int> get() = state.seedColor
    val storageState get() = state.storageState
    val storageWarningDismissed: StateFlow<Boolean> get() = state.storageWarningDismissed
    val pendingRelayImport: StateFlow<PendingRelayImport?> get() = state.pendingRelayImport

    fun attachActivity(activity: Activity) = state.attachActivity(activity)

    fun syncLanguageFromI18n() = state.syncLanguageFromI18n()

    suspend fun init() = state.init()

    fun refreshReviewWidget(minIntervalMs: Long = 0L) = state.refreshReviewWidget(minIntervalMs)

    suspend fun handleRelayIntent(intent: Intent?, context: Context? = null): Boolean =
        state.handleRelayIntent(intent, context)

    fun requestCapturePage() = state.requestCapturePage()

    fun dismissPendingRelayImport() = state.dismissPendingRelayImport()
}
