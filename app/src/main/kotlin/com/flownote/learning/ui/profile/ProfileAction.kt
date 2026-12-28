package com.flownote.learning.ui.profile

/**
 * 画像屏用户意图：界面只发出 Action，业务协程与用例调用全部由 ViewModel 启动。
 */
sealed interface ProfileAction {

    /** 界面进入组合：回到一个全新状态，并在会话 / 数据版本 / 进入信号变化时重新加载画像。 */
    data object Enter : ProfileAction

    /** 界面离开组合：取消进行中的问答、释放等待确认的弹窗并停止订阅。 */
    data object Leave : ProfileAction

    /** 强制重算画像并落盘。 */
    data object Refresh : ProfileAction

    /** 重置画像校准与反馈（弹窗确认后发出）。 */
    data object ResetProfile : ProfileAction

    /** 保存 / 清除学习偏好（VARK）人工校准值；空串表示恢复按采集内容推断。 */
    data class ApplyVarkOverride(val value: String) : ProfileAction

    /**
     * 发起学习规划问答。
     *
     * @param question 输入框原文（草稿态，由界面带上，ViewModel 只做 trim 与校验）
     * @param useSkills 是否启用端侧技能编排
     */
    data class Ask(val question: String, val useSkills: Boolean) : ProfileAction

    /** 取消进行中的问答。 */
    data object CancelAsk : ProfileAction

    /** 用户对端侧技能执行确认弹窗的答复。 */
    data class ResolveSkillConfirm(val allow: Boolean) : ProfileAction

    /** 对本次问答记录「有用 / 没用」反馈。 */
    data class GiveFeedback(val useful: Boolean) : ProfileAction
}
