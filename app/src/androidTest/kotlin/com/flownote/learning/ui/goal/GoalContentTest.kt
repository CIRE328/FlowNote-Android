package com.flownote.learning.ui.goal

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownote.learning.R
import com.flownote.learning.model.t
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 目标屏 Content 无状态渲染：空状态下的标题与引导文案。 */
@RunWith(AndroidJUnit4::class)
class GoalContentTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun emptyState_showsTitleAndHint() {
        rule.setContent {
            MaterialTheme {
                GoalContent(
                    state = GoalUiState(),
                    draft = GoalDraftState(),
                    onAction = {},
                    onRequestGenerate = {},
                    onToggleDone = {},
                    onRequestDeleteGoal = {},
                    onToggleExpanded = {},
                    onRequestAddPlanToCalendar = { _, _ -> },
                    onDeletePlan = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.goal_my_goals), substring = true).assertIsDisplayed()
        rule.onNodeWithText(t(R.string.goal_no_goals_yet_tap_new_goal_to_add_one)).assertIsDisplayed()
    }
}
