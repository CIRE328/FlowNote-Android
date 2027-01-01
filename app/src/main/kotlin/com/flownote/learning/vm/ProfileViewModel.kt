package com.flownote.learning.vm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.ProfileEngine
import com.flownote.learning.model.PromptBuilder
import com.flownote.learning.model.SkillContext
import com.flownote.learning.model.SkillOrchestrator
import com.flownote.learning.model.SkillRunOptions
import com.flownote.learning.model.t
import com.flownote.learning.ui.profile.ProfileAction
import com.flownote.learning.ui.profile.ProfileEvent
import com.flownote.learning.ui.profile.ProfileUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 学习者画像屏 ViewModel：画像快照、VARK 校准、画像问答与反馈。
 *
 * 阶段 3 拆分自原 `FlowNoteViewModel` 的对应分段；全局状态通过 `app`（AppContainer.appState 单例）共享。
 */
class ProfileViewModel(application: Application) : AndroidViewModel(application) {
    private val app = AppContainer.appState

    private val profileUseCases = AppContainer.profileUseCases

    // ───────────── 学习者画像屏（阶段 2 · 第三屏） ─────────────
    // 界面只发 ProfileAction、只读 profileUiState；业务协程与用例调用全部在这里启动。
    // 草稿态（选中维度 / 扇区、展开项、输入框文本、弹窗开关）留在 Composable，界面随 Action 带上输入框原文。


    private val _profileUiState = MutableStateFlow(ProfileUiState())

    /** 画像屏业务态快照：界面只订阅这一个流。 */
    val profileUiState: StateFlow<ProfileUiState> = _profileUiState.asStateFlow()

    private val profileEventChannel = Channel<ProfileEvent>(Channel.BUFFERED)

    /** 画像屏一次性事件（toast / 选中项重置），由界面单次消费。 */
    val profileEvents: Flow<ProfileEvent> = profileEventChannel.receiveAsFlow()

    /** 画像加载序号：并发加载时递增，用于丢弃过期结果（对应原实现 loadSeqRef）。 */
    private var profileLoadSeq = 0

    /** 问答序号：发起新问题 / 取消 / 离开界面时递增，用于丢弃过期结果（对应原实现 qaSeqRef）。 */
    private var profileQaSeq = 0

    /** 当前问答请求的取消键（对应原实现 qaCancelKeyRef）。 */
    private var profileQaCancelKey = ""

    /** 进入 / 离开界面各递增一次；过期协程据此跳过状态写入与草稿回写，避免污染下一次进入时的初始态。 */
    private var profileEpoch = 0

    private var profileObserveJob: Job? = null

    private var profileEnterObserveJob: Job? = null

    /** 最近一次问答引用的画像维度：反馈按它写入（对应原实现 lastDims）。 */
    private var profileLastDims: List<String> = emptyList()

    /** 等待用户确认端侧技能执行的协程句柄（对应原实现 pendingConfirm 里的 deferred）。 */
    private var profilePendingConfirm: CompletableDeferred<Boolean>? = null

    /** 画像屏统一入口：把用户意图翻译成用例调用。 */
    fun onAction(action: ProfileAction) {
        when (action) {
            ProfileAction.Enter -> profileEnter()
            ProfileAction.Leave -> profileLeave()
            ProfileAction.Refresh -> profileRefresh()
            ProfileAction.ResetProfile -> profileReset()
            is ProfileAction.ApplyVarkOverride -> profileApplyVarkOverride(action.value)
            is ProfileAction.Ask -> profileAsk(action.question, action.useSkills)
            ProfileAction.CancelAsk -> profileCancelAsk()
            is ProfileAction.ResolveSkillConfirm -> profileResolveSkillConfirm(action.allow)
            is ProfileAction.GiveFeedback -> profileGiveFeedback(action.useful)
        }
    }

    /** 进入界面：与原实现一致，回到一个全新状态，并在会话 / 数据版本 / 进入信号变化时重新加载。 */
    private fun profileEnter() {
        if (profileObserveJob != null) return
        profileEpoch++
        profileLoadSeq++
        profileQaSeq++
        _profileUiState.value = ProfileUiState()
        profileObserveJob = viewModelScope.launch {
            combine(app.sessions, app.dataRev) { _, _ -> Unit }.collect { profileLoad(false, false) }
        }
        profileEnterObserveJob = viewModelScope.launch {
            app.profileEnterRev.collect { rev -> if (rev > 0) profileLoad(false, true) }
        }
    }

    /** 离开界面：取消进行中的问答、释放等待确认的弹窗并停止订阅（对应原实现 DisposableEffect 的 onDispose）。 */
    private fun profileLeave() {
        profileEpoch++
        profileLoadSeq++
        profileQaSeq++
        profilePendingConfirm?.let { deferred ->
            if (!deferred.isCompleted) deferred.complete(false)
        }
        profilePendingConfirm = null
        if (profileQaCancelKey.isNotEmpty()) {
            profileUseCases.cancelChat(profileQaCancelKey)
            profileQaCancelKey = ""
        }
        profileObserveJob?.cancel()
        profileObserveJob = null
        profileEnterObserveJob?.cancel()
        profileEnterObserveJob = null
    }

    /** 加载画像：强制 / 自动进入时重算并落盘，否则只取快照；并发或离开界面后的结果直接丢弃。 */
    private suspend fun profileLoad(force: Boolean, auto: Boolean) {
        val seq = ++profileLoadSeq
        val epoch = profileEpoch
        val p = if (force || auto) profileUseCases.refreshProfile(app.sessions.value)
        else profileUseCases.resolveProfile(app.sessions.value)
        if (seq != profileLoadSeq) return
        if (epoch != profileEpoch) return
        _profileUiState.update { it.copy(profile = p) }
        profileSendIfActive(epoch, ProfileEvent.ResetSelection)
    }

    private fun profileToast(message: String) {
        profileEventChannel.trySend(ProfileEvent.Toast(message))
    }

    /** 草稿回写事件：只在界面仍处于本次进入期内投递，离开后的结果直接丢弃。 */
    private fun profileSendIfActive(epoch: Int, event: ProfileEvent) {
        if (epoch == profileEpoch) profileEventChannel.trySend(event)
    }

    /** 强制重算画像并落盘（对应原实现刷新按钮）。 */
    private fun profileRefresh() {
        viewModelScope.launch {
            profileLoad(force = true, auto = false)
            profileToast(t(R.string.profile_profile_recomputed_and_saved_locally))
        }
    }

    /** 保存 / 清除学习偏好（VARK）人工校准。 */
    private fun profileApplyVarkOverride(value: String) {
        if (_profileUiState.value.profileBusy) return
        val epoch = profileEpoch
        _profileUiState.update { it.copy(profileBusy = true) }
        viewModelScope.launch {
            try {
                val saved = if (value.isEmpty()) profileUseCases.clearVarkOverride()
                else profileUseCases.saveVarkOverride(value)
                if (!saved) throw IllegalStateException("save override failed")
                profileLoad(false, false)
                profileToast(
                    if (value.isEmpty()) t(R.string.profile_restored_default_inference)
                    else t(R.string.profile_learning_preference_calibrated) + ProfileEngine.varkLabel(value)
                )
            } catch (e: Exception) {
                profileToast(t(R.string.profile_calibration_failed_please_try_again))
            } finally {
                if (epoch == profileEpoch) _profileUiState.update { it.copy(profileBusy = false) }
            }
        }
    }

    /** 重置画像校准与反馈。 */
    private fun profileReset() {
        if (_profileUiState.value.profileBusy) return
        val epoch = profileEpoch
        _profileUiState.update { it.copy(profileBusy = true) }
        viewModelScope.launch {
            try {
                val ok = profileUseCases.resetProfile()
                if (!ok) throw IllegalStateException("reset profile failed")
                profileLoad(false, false)
                profileToast(t(R.string.profile_profile_calibration_and_feedback_reset))
            } catch (e: Exception) {
                profileToast(t(R.string.profile_failed_to_reset_please_try_again))
            } finally {
                if (epoch == profileEpoch) _profileUiState.update { it.copy(profileBusy = false) }
            }
        }
    }

    /** 发起学习规划问答：配置校验 → 画像 → 提示词 → 端侧技能编排或纯云端对话。 */
    private fun profileAsk(question: String, useSkills: Boolean) {
        val q = question.trim()
        if (q.isEmpty()) {
            profileToast(t(R.string.profile_enter_your_study_plan_question))
            return
        }
        if (profileQaCancelKey.isNotEmpty()) profileUseCases.cancelChat(profileQaCancelKey)
        val seq = profileQaSeq + 1
        profileQaSeq = seq
        val cancelKey = "profile_qa_$seq"
        profileQaCancelKey = cancelKey
        _profileUiState.update {
            it.copy(
                answering = true,
                answerStage = "",
                answer = "",
                answerError = "",
                answerCitation = "",
                answerSkills = "",
                feedbackText = "",
                feedbackDone = false
            )
        }
        viewModelScope.launch {
            try {
                val config = profileUseCases.loadLlmConfig()
                if (seq != profileQaSeq) return@launch
                if (!profileUseCases.isFeatureEnabled(config, "profileQA")) {
                    val reason = if (!config.enabled) t(R.string.doubtdiscovery_cloud_llm_is_off)
                    else if (!profileUseCases.isLlmReady(config)) t(R.string.doubtdiscovery_online_llm_is_not_configured_yet)
                    else t(R.string.skill_profile_q_a_and_skill_orchestration)
                    profileToast(reason + t(R.string.profile_cannot_start_q_a))
                    _profileUiState.update { it.copy(answering = false) }
                    return@launch
                }
                val p = profileUseCases.resolveProfile(app.sessions.value)
                if (seq != profileQaSeq) return@launch
                _profileUiState.update { it.copy(profile = p) }
                val bundle = PromptBuilder.plan(q, p)
                profileLastDims = bundle.usedDimensions
                _profileUiState.update { it.copy(answerCitation = bundle.citation) }
                if (useSkills) {
                    val ctx = SkillContext(app.sessions.value, app.activeId.value)
                    val options = SkillRunOptions(
                        onProgress = { stage ->
                            if (seq == profileQaSeq) _profileUiState.update { it.copy(answerStage = stage) }
                        },
                        cancelKey = cancelKey,
                        confirmSideEffect = { skillName, title ->
                            val deferred = CompletableDeferred<Boolean>()
                            profilePendingConfirm = deferred
                            _profileUiState.update { it.copy(pendingSkillConfirm = title + "|" + skillName) }
                            deferred.await()
                        }
                    )
                    val run = SkillOrchestrator.run(
                        PromptBuilder.planSystem(p, bundle.usedDimensions), q, config, ctx, options
                    )
                    if (seq != profileQaSeq) return@launch
                    if (run.ok) {
                        _profileUiState.update {
                            it.copy(
                                answer = run.answer,
                                answerSkills = if (run.calledSkills.isNotEmpty()) {
                                    t(R.string.profile_on_device_skills_used) +
                                        run.calledSkills.joinToString(t(R.string.edgeskill_k641e74)) +
                                        (if (run.degraded) t(R.string.profile_partially_degraded) else "")
                                } else {
                                    if (run.degraded) t(R.string.profile_the_model_didn_t_invoke_on_device_skills)
                                    else t(R.string.profile_no_on_device_skills_used)
                                }
                            )
                        }
                    } else {
                        _profileUiState.update { it.copy(answerError = run.error) }
                    }
                } else {
                    val result = profileUseCases.chat(bundle.messages, config, false, emptyList(), cancelKey)
                    if (seq != profileQaSeq) return@launch
                    if (result.ok) {
                        _profileUiState.update {
                            it.copy(
                                answer = result.content,
                                answerSkills = t(R.string.profile_on_device_skill_orchestration_not)
                            )
                        }
                    } else {
                        _profileUiState.update { it.copy(answerError = result.error) }
                    }
                }
            } catch (e: Exception) {
                if (seq == profileQaSeq) {
                    _profileUiState.update { it.copy(answerError = t(R.string.profile_request_error_please_retry_later)) }
                }
            } finally {
                if (seq == profileQaSeq) _profileUiState.update { it.copy(answering = false, answerStage = "") }
            }
        }
    }

    /** 取消进行中的问答。 */
    private fun profileCancelAsk() {
        if (!_profileUiState.value.answering) return
        profileQaSeq++
        profilePendingConfirm?.let { deferred ->
            if (!deferred.isCompleted) deferred.complete(false)
        }
        profilePendingConfirm = null
        if (profileQaCancelKey.isNotEmpty()) {
            profileUseCases.cancelChat(profileQaCancelKey)
            profileQaCancelKey = ""
        }
        _profileUiState.update {
            it.copy(answering = false, answerStage = "", answerError = "", pendingSkillConfirm = "")
        }
        profileToast(t(R.string.profile_this_question_was_cancelled))
    }

    /** 用户答复端侧技能执行确认弹窗：关闭弹窗并唤醒等待中的问答协程。 */
    private fun profileResolveSkillConfirm(allow: Boolean) {
        val deferred = profilePendingConfirm
        profilePendingConfirm = null
        _profileUiState.update { it.copy(pendingSkillConfirm = "") }
        if (deferred != null && !deferred.isCompleted) deferred.complete(allow)
    }

    /** 记录本次问答的「有用 / 没用」反馈。 */
    private fun profileGiveFeedback(useful: Boolean) {
        val state = _profileUiState.value
        if (state.feedbackDone) {
            profileToast(t(R.string.profile_feedback_recorded_for_this_answer))
            return
        }
        if (state.feedbackBusy) return
        if (profileLastDims.isEmpty()) {
            _profileUiState.update {
                it.copy(feedbackDone = true, feedbackText = t(R.string.profile_this_answer_did_not_cite_profile))
            }
            return
        }
        val epoch = profileEpoch
        _profileUiState.update { it.copy(feedbackBusy = true) }
        viewModelScope.launch {
            try {
                val saved = profileUseCases.applyFeedback(profileLastDims, useful)
                if (!saved) throw IllegalStateException("record feedback failed")
                if (epoch != profileEpoch) return@launch
                _profileUiState.update {
                    it.copy(
                        feedbackDone = true,
                        feedbackText = if (useful) t(R.string.profile_recorded_suggestion_marked_useful)
                        else t(R.string.profile_recorded_suggestion_marked_not_useful)
                    )
                }
                profileLoad(false, false)
            } catch (e: Exception) {
                profileToast(t(R.string.profile_failed_to_record_feedback_please_try))
            } finally {
                if (epoch == profileEpoch) _profileUiState.update { it.copy(feedbackBusy = false) }
            }
        }
    }
}
