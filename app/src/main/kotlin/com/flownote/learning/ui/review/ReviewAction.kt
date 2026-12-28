package com.flownote.learning.ui.review

import com.flownote.learning.model.ReviewCard

/**
 * 复习屏用户意图：界面只发出 Action，业务协程与用例调用全部由 ViewModel 启动。
 */
sealed interface ReviewAction {

    /**
     * 界面进入组合：回到一个全新状态，并在会话 / 数据版本变化时重新同步卡片。
     *
     * @param instanceId 界面实例编号：主界面用 AnimatedContent 切换页签，动画窗口内新旧两个实例会同时存在，
     *                    编号用于让过期实例的 [Leave] 不会取消新实例刚建立的订阅。
     */
    data class Enter(val instanceId: Long) : ReviewAction

    /** 界面离开组合：停止订阅与到期时钟推进；只有当前实例的离开才会真正生效。 */
    data class Leave(val instanceId: Long) : ReviewAction

    /**
     * 给卡片评分。
     *
     * @param card 被评分的卡片
     * @param level 掌握度：1 需巩固 / 3 已掌握（与原实现一致，只用这两档）
     */
    data class MarkMastery(val card: ReviewCard, val level: Int) : ReviewAction

    /** 删除单张卡片。 */
    data class DeleteCard(val card: ReviewCard) : ReviewAction

    /** 清空掌握度 / 复习次数 / 排期并按最新会话重新生成卡片。 */
    data object Regenerate : ReviewAction

    /** 切换复习提醒总开关。 */
    data class SetPushEnabled(val enabled: Boolean) : ReviewAction

    /** 用户点击「立即发送复习提醒」：开关关闭或缺少通知权限时由 ViewModel 提示 / 拉起权限申请。 */
    data object SendReminder : ReviewAction

    /** 通知权限申请结果：已授权则立即发送提醒，否则提示未授权。 */
    data class NotificationPermissionResult(val granted: Boolean) : ReviewAction
}
