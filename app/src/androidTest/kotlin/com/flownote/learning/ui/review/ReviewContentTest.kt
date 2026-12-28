package com.flownote.learning.ui.review

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownote.learning.R
import com.flownote.learning.model.t
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 复习屏 Content 无状态渲染：没有卡片时显示空态引导与「去笔记页核对」。 */
@RunWith(AndroidJUnit4::class)
class ReviewContentTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun emptyState_showsEmptyHints() {
        rule.setContent {
            MaterialTheme {
                ReviewContent(
                    state = ReviewUiState(),
                    draft = ReviewDraftState(),
                    onAction = {},
                    onToggleAnswer = {},
                    onDueOnlyChange = {},
                    onGoNotes = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.review_no_review_cards)).assertExists()
        rule.onNodeWithText(t(R.string.review_confirm_or_correct_at_least_one_note)).assertExists()
    }
}
