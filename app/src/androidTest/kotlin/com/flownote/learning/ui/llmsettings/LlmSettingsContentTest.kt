package com.flownote.learning.ui.llmsettings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownote.learning.R
import com.flownote.learning.model.t
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 大模型设置屏 Content 无状态渲染：主开关、功能细项与联网搜索区块都在。 */
@RunWith(AndroidJUnit4::class)
class LlmSettingsContentTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun defaultState_showsCoreSections() {
        rule.setContent {
            MaterialTheme {
                LlmSettingsContent(
                    state = LlmSettingsUiState(),
                    draft = LlmSettingsDraftState(),
                    onAction = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.llmsettings_online_llm)).assertExists()
        rule.onNodeWithText(t(R.string.llmsettings_enable_cloud_llm)).assertExists()
        rule.onNodeWithText(t(R.string.llmsettings_web_search)).assertExists()
    }
}
