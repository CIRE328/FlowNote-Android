package com.flownote.learning.ui

import androidx.compose.runtime.Composable
import com.flownote.learning.ui.goal.GoalScreen

/**
 * 目标面板旧入口：实现已全部迁到 [GoalScreen] / GoalContent / GoalUiState / GoalAction（ui/goal/）。
 *
 * 这里只保留 LibraryScreen 仍在使用的符号，不再持有任何状态、协程或 ViewModel 字段。
 */
@Composable
fun GoalPanelContent() {
    GoalScreen()
}
