package com.flownote.learning.ui.profile

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownote.learning.R
import com.flownote.learning.model.LearnerProfile
import com.flownote.learning.model.ProfileDim
import com.flownote.learning.model.ProfileDimension
import com.flownote.learning.model.ProfileSlice
import com.flownote.learning.model.t
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 学习者画像屏 Content 无状态渲染：摘要、维度区块与学习规划问答。 */
@RunWith(AndroidJUnit4::class)
class ProfileContentTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun profileWithVarkDimension_showsCoreSections() {
        val profile = LearnerProfile(
            generatedAt = 1_767_000_000_000L,
            sessionCount = 3,
            noteCount = 42,
            dimensions = listOf(
                ProfileDimension(
                    key = ProfileDim.VARK,
                    label = "学习偏好",
                    slices = listOf(
                        ProfileSlice(label = "视觉", count = 6, ratio = 0.6),
                        ProfileSlice(label = "听觉", count = 4, ratio = 0.4)
                    ),
                    inferred = true,
                    evidence = "近 10 次采集中 6 次以图像为主",
                    weight = 1.0
                )
            ),
            varkOverride = "",
            sampleEnough = true,
            summary = "样本充足，画像已按最近采集内容更新。",
            confirmedNoteCount = 12,
            materialCount = 5
        )
        rule.setContent {
            MaterialTheme {
                ProfileContent(
                    state = ProfileUiState(profile = profile),
                    draft = ProfileDraftState(),
                    onAction = {},
                    onSelectDimension = {},
                    onToggleEvidence = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.profile_profile_summary)).assertExists()
        rule.onNodeWithText(t(R.string.profile_calibrate_learning_preference)).assertExists()
        rule.onNodeWithText(t(R.string.profile_study_planning_q_a)).assertExists()
    }
}
