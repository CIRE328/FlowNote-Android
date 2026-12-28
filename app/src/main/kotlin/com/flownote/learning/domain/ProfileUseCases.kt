package com.flownote.learning.domain

import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.LLMMessage
import com.flownote.learning.model.LLMResult
import com.flownote.learning.model.LLMToolSpec
import com.flownote.learning.model.LearnerProfile
import com.flownote.learning.model.LearnerProfileStore
import com.flownote.learning.model.ProfileSnapshotStore
import com.flownote.learning.model.StudySession

/**
 * 学习者画像用例：把画像快照、校准覆盖、反馈记录与画像问答的模型调用从界面层收拢到一处。
 *
 * 只做薄封装：参数、返回值、suspend 属性与调用顺序与原界面调用完全一致，
 * 编排与回滚仍留在界面（本阶段不改行为），后续阶段再逐步下沉。
 */
class ProfileUseCases(private val editor: SessionEditor) {

    /** 强制重算并落盘画像快照。 */
    suspend fun refreshProfile(sessions: List<StudySession> = editor.currentSessions): LearnerProfile =
        ProfileSnapshotStore.refresh(sessions)

    /** 取画像快照（必要时按会话重算），不强制落盘。 */
    suspend fun resolveProfile(sessions: List<StudySession> = editor.currentSessions): LearnerProfile =
        ProfileSnapshotStore.resolve(sessions)

    /** 保存学习偏好（VARK）人工校准值。 */
    suspend fun saveVarkOverride(value: String): Boolean = LearnerProfileStore.saveOverrideWithVersion(value)

    /** 清除学习偏好人工校准，恢复按采集内容推断。 */
    suspend fun clearVarkOverride(): Boolean = LearnerProfileStore.clearOverrideWithVersion()

    /** 记录画像问答引用维度的「有用 / 没用」反馈。 */
    suspend fun applyFeedback(dimKeys: List<String>, useful: Boolean): Boolean =
        LearnerProfileStore.applyFeedback(dimKeys, useful)

    /** 重置画像校准与反馈。 */
    suspend fun resetProfile(): Boolean = LearnerProfileStore.reset()

    /** 读取当前云端模型配置。 */
    suspend fun loadLlmConfig(): LLMConfig = LLMConfigService.load()

    /** 该功能开关在当前配置下是否启用。 */
    fun isFeatureEnabled(config: LLMConfig, key: String): Boolean = LLMConfigService.isFeatureEnabled(config, key)

    /** 当前配置是否可发起云端调用（开关 + 必填项齐全）。 */
    fun isLlmReady(config: LLMConfig): Boolean = LLMConfigService.ready(config)

    /** 画像问答的云端对话（不启用 JSON 模式、不带工具）。 */
    suspend fun chat(
        messages: List<LLMMessage>,
        config: LLMConfig,
        jsonMode: Boolean = false,
        tools: List<LLMToolSpec> = emptyList(),
        cancelKey: String = ""
    ): LLMResult = CloudLLMService.chat(messages, config, jsonMode, tools, cancelKey)

    /** 按取消键取消进行中的画像问答请求。 */
    fun cancelChat(key: String) = CloudLLMService.cancel(key)
}
