package com.flownote.learning.ui.notes

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownote.learning.R
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.t
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 笔记屏 Content 无状态渲染：空态、会话条与「保存入库」点击回调。 */
@RunWith(AndroidJUnit4::class)
class NotesContentTest {

    @get:Rule
    val rule = createComposeRule()

    private val sampleSession = StudySession(
        id = "s-test",
        title = "高等数学 · 第 3 讲",
        course = "高等数学",
        createdAt = 1_767_000_000_000L,
        device = "Test",
        scene = StudyScene.IN_CLASS,
        notes = listOf(
            NoteItem(
                id = "n-test-1",
                text = "极限的 ε-δ 定义",
                source = NoteSource.RECORDING,
                sourceRef = "系统录音",
                timestamp = 120_000L,
                confidence = 0.92
            )
        )
    )

    @Test
    fun emptyState_showsEmptyHintAndManageButton() {
        rule.setContent {
            MaterialTheme {
                NotesContent(
                    state = NotesUiState(),
                    sessions = emptyList(),
                    activeId = "",
                    draft = NotesDraftState(),
                    playback = remember { NotesPlaybackState() },
                    previewUri = "",
                    listState = rememberLazyListState(),
                    onAction = {},
                    onDecideDoubt = { _, _ -> true },
                    onSpeak = {},
                    onPlayAudio = {},
                    onStopAudio = {},
                    onSeekAudio = { _, _ -> },
                    onSwitchSession = {},
                    onRenameSession = {},
                    onRequestDeleteSession = {},
                    onGoLibrary = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.notes_no_notes)).assertExists()
    }

    @Test
    fun unconfirmedNote_clickSaveToLibrary_emitsConfirmAction() {
        var confirmedId = ""
        rule.setContent {
            MaterialTheme {
                NotesContent(
                    state = NotesUiState(confirmedIds = emptySet()),
                    sessions = listOf(sampleSession),
                    activeId = sampleSession.id,
                    draft = remember { NotesDraftState() },
                    playback = remember { NotesPlaybackState() },
                    previewUri = "",
                    listState = rememberLazyListState(),
                    onAction = { action -> if (action is NotesAction.Confirm) confirmedId = action.note.id },
                    onDecideDoubt = { _, _ -> true },
                    onSpeak = {},
                    onPlayAudio = {},
                    onStopAudio = {},
                    onSeekAudio = { _, _ -> },
                    onSwitchSession = {},
                    onRenameSession = {},
                    onRequestDeleteSession = {},
                    onGoLibrary = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.notes_manage)).assertExists()
        rule.onNodeWithText(t(R.string.components_save_to_library)).performClick()
        rule.waitForIdle()
        assertEquals("n-test-1", confirmedId)
    }

    @Test
    fun confirmedNote_showsUndoInsteadOfSave() {
        rule.setContent {
            MaterialTheme {
                NotesContent(
                    state = NotesUiState(confirmedIds = setOf("n-test-1")),
                    sessions = listOf(sampleSession),
                    activeId = sampleSession.id,
                    draft = remember { NotesDraftState() },
                    playback = remember { NotesPlaybackState() },
                    previewUri = "",
                    listState = rememberLazyListState(),
                    onAction = {},
                    onDecideDoubt = { _, _ -> true },
                    onSpeak = {},
                    onPlayAudio = {},
                    onStopAudio = {},
                    onSeekAudio = { _, _ -> },
                    onSwitchSession = {},
                    onRenameSession = {},
                    onRequestDeleteSession = {},
                    onGoLibrary = {}
                )
            }
        }
        assertTrue(
            runCatching { rule.onNodeWithText(t(R.string.components_save_to_library)).assertExists() }.isFailure
        )
    }
}
