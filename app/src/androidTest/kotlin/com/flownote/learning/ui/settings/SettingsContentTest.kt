package com.flownote.learning.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownote.learning.R
import com.flownote.learning.model.LanguageOption
import com.flownote.learning.model.t
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 设置面板 Content 无状态渲染：外观 / 语言下拉 / 数据管理区块与清库入口都在。 */
@RunWith(AndroidJUnit4::class)
class SettingsContentTest {

    @get:Rule
    val rule = createComposeRule()

    private fun render(
        state: SettingsUiState = SettingsUiState(
            language = "",
            languages = listOf(
                LanguageOption("en-US", "English", localizedLabel = "英语"),
                LanguageOption("de-DE", "Deutsch", localizedLabel = "德语", incomplete = true)
            ),
            themeMode = "system",
            colorMode = "monet",
            seedColor = 0xFF6750A4.toInt(),
            hapticEnabled = true,
            themeSystem = "system",
            themeLight = "light",
            themeDark = "dark",
            colorModeMonet = "monet",
            colorModeCustom = "custom",
            presetColors = listOf(0xFF6750A4.toInt()),
            sessionCount = 3,
            noteCount = 42,
            correctedCount = 7,
            doubtCount = 2
        ),
        onAction: (SettingsAction) -> Unit = {}
    ) {
        rule.setContent {
            MaterialTheme {
                SettingsContent(
                    state = state,
                    draft = SettingsDraftState(),
                    onAction = onAction,
                    onPickPresetColor = {},
                    onChooseHaptic = {},
                    llmSettings = {}
                )
            }
        }
    }

    @Test
    fun defaultState_showsCoreSections() {
        render()
        rule.onNodeWithText(t(R.string.apppanels_settings)).assertExists()
        rule.onNodeWithText(t(R.string.apppanels_appearance)).assertExists()
        rule.onNodeWithText(t(R.string.apppanels_language)).assertExists()
        rule.onNodeWithText(t(R.string.apppanels_clear_all_information)).assertExists()
    }

    @Test
    fun languageDropdown_showsFollowDeviceAndEmitsSelectedTag() {
        var chosen = ""
        render(onAction = { action -> if (action is SettingsAction.ChooseLanguage) chosen = action.value })
        // 默认为「跟随设备语言」：下拉按钮显示该文案
        rule.onNodeWithText(t(R.string.language_follow_system)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Deutsch").assertExists()
        rule.onNodeWithText("德语").assertExists()
        rule.onNodeWithText("Deutsch").performClick()
        rule.waitForIdle()
        assertEquals("de-DE", chosen)
    }

    @Test
    fun incompleteLanguage_reusesExistingDescriptionSlotForNotice() {
        render(
            state = SettingsUiState(
                language = "de-DE",
                languages = listOf(LanguageOption("de-DE", "Deutsch", incomplete = true)),
                languageIncomplete = true,
                themeMode = "system",
                colorMode = "monet",
                seedColor = 0xFF6750A4.toInt(),
                hapticEnabled = true,
                themeSystem = "system",
                themeLight = "light",
                themeDark = "dark",
                colorModeMonet = "monet",
                colorModeCustom = "custom",
                presetColors = listOf(0xFF6750A4.toInt())
            )
        )
        rule.onNodeWithText(t(R.string.apppanels_language_incomplete_notice)).assertExists()
        rule.onNodeWithText(t(R.string.apppanels_choose_the_display_language)).assertDoesNotExist()
    }
}
