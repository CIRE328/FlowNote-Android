package com.flownote.learning.ui.main

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownote.learning.R
import com.flownote.learning.model.t
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 主界面 Content：底部导航的五个页签标题都在（默认落在采集页）。 */
@RunWith(AndroidJUnit4::class)
class MainContentTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun defaultState_showsBottomNavigationLabels() {
        rule.setContent {
            MaterialTheme {
                MainContent(
                    state = MainUiState(),
                    draft = MainDraftState(),
                    onAction = {},
                    onTick = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.capture_capture)).assertExists()
        rule.onNodeWithText(t(R.string.apppanels_notes)).assertExists()
        rule.onNodeWithText(t(R.string.main_materials)).assertExists()
        rule.onNodeWithText(t(R.string.review_review)).assertExists()
        rule.onNodeWithText(t(R.string.main_profile)).assertExists()
    }
}
