package com.flownote.learning.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownote.learning.R
import com.flownote.learning.model.t
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 设置面板 Content 无状态渲染：外观 / 语言 / 数据管理区块与清库入口都在。 */
@RunWith(AndroidJUnit4::class)
class SettingsContentTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun defaultState_showsCoreSections() {
        rule.setContent {
            MaterialTheme {
                SettingsContent(
                    state = SettingsUiState(
                        language = "zh",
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
                    draft = SettingsDraftState(),
                    onAction = {},
                    onPickPresetColor = {},
                    onChooseHaptic = {},
                    llmSettings = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.apppanels_settings)).assertExists()
        rule.onNodeWithText(t(R.string.apppanels_appearance)).assertExists()
        rule.onNodeWithText(t(R.string.apppanels_language)).assertExists()
        rule.onNodeWithText(t(R.string.apppanels_clear_all_information)).assertExists()
    }
}
