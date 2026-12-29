package com.flownote.learning.ui.capture

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownote.learning.R
import com.flownote.learning.model.LanguageOption
import com.flownote.learning.model.t
import com.flownote.learning.ui.FlowHaptics
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 采集屏 Content 无状态渲染：无会话引导、主按钮「拍照识别」回调。 */
@RunWith(AndroidJUnit4::class)
class CaptureContentTest {

    @get:Rule
    val rule = createComposeRule()

    private val noopHaptics = FlowHaptics(object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
    })

    @Test
    fun emptySessions_showsCreateSessionHint() {
        rule.setContent {
            MaterialTheme {
                CaptureContent(
                    state = CaptureUiState(),
                    draft = CaptureDraftState(),
                    sessions = emptyList(),
                    activeId = "",
                    voiceActive = false,
                    voiceMode = "",
                    voicePaused = false,
                    voiceText = "",
                    voiceLanguage = "zh-CN",
                    recordElapsedMs = 0L,
                    captureHiddenIds = emptySet(),
                    haptics = noopHaptics,
                    onAction = {},
                    onCamera = {},
                    onGallery = {},
                    onDocumentImport = {},
                    onMediaImport = {},
                    onToggleRealtime = {},
                    onToggleRecording = {},
                    onOpenCreateSession = {},
                    onOpenEditSession = {},
                    onOpenHandwriting = {},
                    onSelectVoiceLanguage = {},
                    onMarkDoubt = {},
                    onOpenNote = {},
                    onGoNotes = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.capture_no_study_session_yet)).assertExists()
    }

    @Test
    fun mainButton_clickEmitsCameraCallback() {
        var cameraRequested = false
        rule.setContent {
            MaterialTheme {
                CaptureContent(
                    state = CaptureUiState(),
                    draft = remember { CaptureDraftState() },
                    sessions = emptyList(),
                    activeId = "",
                    voiceActive = false,
                    voiceMode = "",
                    voicePaused = false,
                    voiceText = "",
                    voiceLanguage = "zh-CN",
                    recordElapsedMs = 0L,
                    captureHiddenIds = emptySet(),
                    haptics = noopHaptics,
                    onAction = {},
                    onCamera = { cameraRequested = true },
                    onGallery = {},
                    onDocumentImport = {},
                    onMediaImport = {},
                    onToggleRealtime = {},
                    onToggleRecording = {},
                    onOpenCreateSession = {},
                    onOpenEditSession = {},
                    onOpenHandwriting = {},
                    onSelectVoiceLanguage = {},
                    onMarkDoubt = {},
                    onOpenNote = {},
                    onGoNotes = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.capture_photo_recognition)).performClick()
        rule.waitForIdle()
        assertTrue(cameraRequested)
    }

    @Test
    fun voiceLanguageDropdown_defaultsToFollowDeviceAndEmitsSelectedTag() {
        var selected = ""
        rule.setContent {
            MaterialTheme {
                CaptureContent(
                    state = CaptureUiState(
                        voiceLanguageOptions = listOf(
                            LanguageOption("en-US", "English", localizedLabel = "英语"),
                            LanguageOption("de-DE", "Deutsch", localizedLabel = "德语", incomplete = true)
                        )
                    ),
                    draft = remember { CaptureDraftState() },
                    sessions = emptyList(),
                    activeId = "",
                    voiceActive = false,
                    voiceMode = "",
                    voicePaused = false,
                    voiceText = "",
                    voiceLanguage = "",
                    recordElapsedMs = 0L,
                    captureHiddenIds = emptySet(),
                    haptics = noopHaptics,
                    onAction = {},
                    onCamera = {},
                    onGallery = {},
                    onDocumentImport = {},
                    onMediaImport = {},
                    onToggleRealtime = {},
                    onToggleRecording = {},
                    onOpenCreateSession = {},
                    onOpenEditSession = {},
                    onOpenHandwriting = {},
                    onSelectVoiceLanguage = { selected = it },
                    onMarkDoubt = {},
                    onOpenNote = {},
                    onGoNotes = {}
                )
            }
        }
        // 默认显示「跟随设备语言」；点击后从下拉中选择 Deutsch
        rule.onAllNodesWithText(t(R.string.language_follow_system))[0].performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Deutsch").performClick()
        rule.waitForIdle()
        assertTrue(selected == "de-DE")
    }
}
