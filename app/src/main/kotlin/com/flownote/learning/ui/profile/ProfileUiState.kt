package com.flownote.learning.ui.profile

import androidx.compose.runtime.Immutable
import com.flownote.learning.R
import com.flownote.learning.model.LearnerProfile
import com.flownote.learning.model.t

/** 画像尚未加载完成时的占位快照：字段与文案与原实现一致。 */
fun emptyProfile(): LearnerProfile = LearnerProfile(
    generatedAt = 0, sessionCount = 0, noteCount = 0, dimensions = emptyList(),
    varkOverride = "", feedback = emptyMap(), sampleEnough = false,
    summary = t(R.string.profile_generating_profile), confirmedNoteCount = 0, materialCount = 0, compact = ""
)

/**
 * 画像屏业务态快照：只放由 ViewModel 持有的业务数据与结果 / 忙碌态。
 *
 * 草稿态（输入框文本、选中维度 / 扇区、展开项、弹窗开关）留在 Composable 层（[ProfileDraftState]），不进这里；
 * 高频瞬态（整屏滚动位置、饼图动画进度）也保持原位，不进这里。
 */
@Immutable
data class ProfileUiState(
    /** 当前画像快照。 */
    val profile: LearnerProfile = emptyProfile(),
    /** 画像问答进行中。 */
    val answering: Boolean = false,
    /** 问答阶段文案（为空表示不展示进度条）。 */
    val answerStage: String = "",
    /** 问答结果正文（为空表示不展示结果卡）。 */
    val answer: String = "",
    /** 问答引用的画像维度说明。 */
    val answerCitation: String = "",
    /** 端侧技能编排说明。 */
    val answerSkills: String = "",
    /** 问答错误文案（为空表示不展示错误卡）。 */
    val answerError: String = "",
    /** 反馈结果提示文案。 */
    val feedbackText: String = "",
    /** 本次问答的反馈是否已记录。 */
    val feedbackDone: Boolean = false,
    /** 画像校准 / 重置进行中。 */
    val profileBusy: Boolean = false,
    /** 反馈记录进行中。 */
    val feedbackBusy: Boolean = false,
    /**
     * 等待用户确认的端侧技能执行：「标题|技能名」，为空表示没有待确认弹窗。
     *
     * 由问答协程写入、界面弹窗消费；确认结果通过 [ProfileAction.ResolveSkillConfirm] 回传。
     */
    val pendingSkillConfirm: String = ""
)

/**
 * 画像屏一次性事件：由 ViewModel 发出、界面单次消费，不塞进 [ProfileUiState]。
 *
 * 草稿态归 Composable 所有，因此异步结果对选中项的重置也走这里。
 */
sealed interface ProfileEvent {

    /** 弹出提示。 */
    data class Toast(val message: String) : ProfileEvent

    /** 画像重新加载完成：界面重置选中扇区并收起数据依据（对应原实现 loadProfile 里的两行写入）。 */
    data object ResetSelection : ProfileEvent
}
