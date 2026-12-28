package com.flownote.learning.di

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.flownote.learning.domain.CaptureUseCases
import com.flownote.learning.domain.GoalUseCases
import com.flownote.learning.domain.MaterialUseCases
import com.flownote.learning.domain.MediaUseCases
import com.flownote.learning.domain.NoteUseCases
import com.flownote.learning.domain.ProfileUseCases
import com.flownote.learning.domain.RelayUseCases
import com.flownote.learning.domain.ReviewUseCases
import com.flownote.learning.domain.SessionRepository
import com.flownote.learning.domain.SessionUseCases
import com.flownote.learning.domain.SettingsUseCases
import com.flownote.learning.vm.AppState
import com.flownote.learning.vm.AppViewModel
import com.flownote.learning.vm.CaptureViewModel
import com.flownote.learning.vm.GoalViewModel
import com.flownote.learning.vm.LlmSettingsViewModel
import com.flownote.learning.vm.MainViewModel
import com.flownote.learning.vm.MaterialViewModel
import com.flownote.learning.vm.NotesViewModel
import com.flownote.learning.vm.ProfileViewModel
import com.flownote.learning.vm.RelayViewModel
import com.flownote.learning.vm.ReviewViewModel
import com.flownote.learning.vm.SettingsViewModel

/**
 * 应用级依赖容器（手动 DI）。
 *
 * 数据层（Room 数据库 + 各 Store object、DataStore 设置）是进程内单例，由
 * [com.flownote.learning.data.Storage.init] 与 SettingsStore 在 Application 启动时初始化；
 * 会话状态由 [sessionRepository] 单例持有，用例层统一绑定到它，
 * 全局界面状态由 [appState] 单例持有（[AppViewModel] 与各屏级 ViewModel 共享同一份）；
 * ViewModel 统一由 [viewModelFactory] 创建，避免在 Composable / ViewModel 里 `new` 用例并散落依赖。
 */
object AppContainer {

    /** 进程内唯一的 Application 引用（由 FlowNoteApp.onCreate 注入）：供 [AppState] 与 ViewModel 工厂使用。 */
    lateinit var appContext: Application
        private set

    /** 在 Application 启动时注入 Context（必须在首次访问 [appState] / [viewModelFactory] 之前调用）。 */
    fun init(application: Application) {
        appContext = application
    }

    /** 进程内唯一的会话仓库：所有用例层与各屏 ViewModel 共享同一份会话状态。 */
    val sessionRepository: SessionRepository by lazy { SessionRepository() }

    /** 进程内唯一的全局界面状态（原 FlowNoteViewModel 的全局部分）。 */
    val appState: AppState by lazy { AppState(appContext) }

    /** 笔记用例（单例，绑定到 [sessionRepository]）。 */
    val noteUseCases: NoteUseCases by lazy { NoteUseCases(sessionRepository) }

    /** 会话用例（单例，绑定到 [sessionRepository]）。 */
    val sessionUseCases: SessionUseCases by lazy { SessionUseCases(sessionRepository) }

    /** 沙箱文件读写用例（无状态）。 */
    val mediaUseCases: MediaUseCases by lazy { MediaUseCases() }

    /** 采集用例（语音 / 录音 / 导入 / 转写 / 翻译）。 */
    val captureUseCases: CaptureUseCases by lazy { CaptureUseCases(sessionRepository) }

    /** 资料库用例。 */
    val materialUseCases: MaterialUseCases by lazy { MaterialUseCases(sessionRepository) }

    /** 接力用例（打包 / 签名 / 配对 / 合并 / 日志）。 */
    val relayUseCases: RelayUseCases by lazy { RelayUseCases(sessionRepository) }

    /** 复习用例。 */
    val reviewUseCases: ReviewUseCases by lazy { ReviewUseCases(sessionRepository) }

    /** 学习者画像用例。 */
    val profileUseCases: ProfileUseCases by lazy { ProfileUseCases(sessionRepository) }

    /** 目标与日历用例。 */
    val goalUseCases: GoalUseCases by lazy { GoalUseCases(sessionRepository) }

    /** 设置用例（模型配置 / 联网搜索 / 主题 / 触感 / 语言 / 清库）。 */
    val settingsUseCases: SettingsUseCases by lazy { SettingsUseCases(sessionRepository) }

    /**
     * 显式 ViewModel 工厂：各 ViewModel 只依赖 Application（其余依赖统一从容器单例取），
     * 屏幕通过 `viewModel(factory = AppContainer.viewModelFactory)` 创建，不依赖隐式反射工厂。
     */
    val viewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val app = appContext
            val created: ViewModel = when {
                modelClass.isAssignableFrom(AppViewModel::class.java) -> AppViewModel(app)
                modelClass.isAssignableFrom(GoalViewModel::class.java) -> GoalViewModel(app)
                modelClass.isAssignableFrom(LlmSettingsViewModel::class.java) -> LlmSettingsViewModel(app)
                modelClass.isAssignableFrom(ProfileViewModel::class.java) -> ProfileViewModel(app)
                modelClass.isAssignableFrom(ReviewViewModel::class.java) -> ReviewViewModel(app)
                modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(app)
                modelClass.isAssignableFrom(MainViewModel::class.java) -> MainViewModel(app)
                modelClass.isAssignableFrom(MaterialViewModel::class.java) -> MaterialViewModel(app)
                modelClass.isAssignableFrom(NotesViewModel::class.java) -> NotesViewModel(app)
                modelClass.isAssignableFrom(RelayViewModel::class.java) -> RelayViewModel(app)
                modelClass.isAssignableFrom(CaptureViewModel::class.java) -> CaptureViewModel(app)
                else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
            return created as T
        }
    }
}
