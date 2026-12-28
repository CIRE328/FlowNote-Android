package com.flownote.learning.ui.main

/**
 * 主界面用户意图：界面只发出 Action，业务协程与用例调用全部由 ViewModel 启动。
 */
sealed interface MainAction {

    /**
     * 界面进入组合：重建业务态快照订阅。
     *
     * @param instanceId 界面实例编号：配置变化等场景下新旧实例并存时，
     *                    用它区分「谁才是当前实例」，过期实例的 [Leave] 不会停掉新实例刚建立的订阅。
     */
    data class Enter(val instanceId: Long) : MainAction

    /** 界面离开组合：停止订阅；只有当前实例的离开才会真正生效。 */
    data class Leave(val instanceId: Long) : MainAction

    /**
     * 切换页签：关闭接力页，并在切到资料页 / 画像页时递增对应的进入版本号
     * （与原实现 selectTab 逐字一致：index == 2 → bumpLibraryEnterRev，index == 4 → bumpProfileEnterRev）。
     */
    data class SelectTab(val index: Int) : MainAction

    /** 打开接力页（顶栏「跨设备接力」按钮）。 */
    data object OpenRelay : MainAction

    /** 关闭接力页（顶栏返回按钮、预测性返回手势完成）。 */
    data object CloseRelay : MainAction

    /** 关闭图片全屏预览（返回键、下拉关闭、点击关闭）。 */
    data object ClosePreview : MainAction

    /**
     * 消费「跳到采集页」信号：回到采集页、关闭接力页并清零信号。
     *
     * 侧栏面板与更多菜单的收起属于草稿态，由界面在发出本 Action 之前完成（顺序与原实现一致）。
     */
    data object ConsumeCapturePageRequest : MainAction

    /** 关闭存储不可用告警。 */
    data object DismissStorageWarning : MainAction

    /** 取消接力包导入（弹窗关闭）。 */
    data object DismissRelayImport : MainAction

    /**
     * 输入配对码确认导入：解封 + 验签通过才合并。
     *
     * 结果按原实现三分支处理：成功 / 被拒 → 全局提示，配对码错误 → 弹窗保持打开并提示剩余次数。
     */
    data class ConfirmRelayImport(val code: String) : MainAction
}
