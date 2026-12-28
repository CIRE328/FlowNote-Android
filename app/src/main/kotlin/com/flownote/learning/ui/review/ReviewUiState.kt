package com.flownote.learning.ui.review

import androidx.compose.runtime.Immutable
import com.flownote.learning.model.ReviewCard
import com.flownote.learning.model.ReviewSchedule

/**
 * 复习屏业务态快照：只放由 ViewModel 持有的业务数据与忙碌态。
 *
 * 草稿态（「仅看待复习」开关、答案展开项）留在 Composable 层（[ReviewDraftState]），不进这里；
 * 高频瞬态（列表滚动位置、展开 / 收起与列表项动画进度）也保持原位，不进这里。
 *
 * 掌握度 / 复习次数以独立不可变 map 作为唯一 UI 数据源，避免 [ReviewCard] 上的同名字段
 * 在重组时被缓存 / 交替读取，保证「展开 / 收起答案」只影响答案显示、不会改动掌握状态
 * （与原实现一致）。
 */
@Immutable
data class ReviewUiState(
    /** 当前全部复习卡片（含已攻克归档的错题卡，界面按 resolved 过滤）。 */
    val cards: List<ReviewCard> = emptyList(),
    /** 卡片排期表（cardId → 排期）。 */
    val schedules: Map<String, ReviewSchedule> = emptyMap(),
    /** 卡片掌握度（0 未复习 / 1 需巩固 / 2 基本掌握 / 3 已掌握）。 */
    val masteryById: Map<String, Int> = emptyMap(),
    /** 卡片累计复习次数：界面不渲染，仅供评分与失败回滚使用。 */
    val countsById: Map<String, Int> = emptyMap(),
    /** 复习提醒总开关（关闭后不再自动提醒、隐藏「立即发送提醒」按钮）。 */
    val pushEnabled: Boolean = true,
    /** 正在评分中的卡片 id（对应原实现 masteryBusyIds）。 */
    val masteryBusyIds: Set<String> = emptySet(),
    /** 正在删除中的卡片 id（对应原实现 deletingIds）。 */
    val deletingIds: Set<String> = emptySet(),
    /** 重新生成进行中（对应原实现 regenerating）。 */
    val regenerating: Boolean = false,
    /** 手动发送提醒进行中（对应原实现 reminderBusy）。 */
    val reminderBusy: Boolean = false,
    /** 卡片列表缓存版本号：卡片对象被删除 / 替换时递增，显式驱动派生列表刷新（对应原实现 cardsRev）。 */
    val cardsRev: Int = 0,
    /** 到期判定用的时钟快照：进入界面时取当前时间，之后每 30 秒推进一次（对应原实现 clockTick）。 */
    val now: Long = System.currentTimeMillis()
)

/**
 * 复习屏一次性事件：由 ViewModel 发出、界面单次消费，不塞进 [ReviewUiState]。
 *
 * 草稿态归 Composable 所有，因此异步结果对答案展开项的重置也走这里。
 */
sealed interface ReviewEvent {

    /** 弹出提示。 */
    data class Toast(val message: String) : ReviewEvent

    /** 重新生成完成：界面收起全部已展开的答案（对应原实现 regenerateCards 里的 showAnswer = emptyMap()）。 */
    data object ResetExpanded : ReviewEvent

    /** 卡片删除成功：界面收起该卡的答案（对应原实现 deleteCard 里的 showAnswer - card.id）。 */
    data class CollapseCard(val cardId: String) : ReviewEvent

    /** 需要申请通知权限后才能手动发送提醒：界面拉起系统权限申请。 */
    data object RequestNotificationPermission : ReviewEvent
}
