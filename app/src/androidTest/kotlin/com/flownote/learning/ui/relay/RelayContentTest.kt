package com.flownote.learning.ui.relay

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownote.learning.R
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.t
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 接力屏 Content 无状态渲染：配对码卡片显示与「重新生成」回调。 */
@RunWith(AndroidJUnit4::class)
class RelayContentTest {

    @get:Rule
    val rule = createComposeRule()

    private val session = StudySession(
        id = "s-test", title = "高等数学 · 第 3 讲", course = "高等数学",
        createdAt = 1_767_000_000_000L, device = "Test", scene = StudyScene.IN_CLASS
    )

    @Test
    fun pairingCode_shownAndRegenerateEmitsCallback() {
        var rotated = false
        rule.setContent {
            MaterialTheme {
                RelayContent(
                    state = RelayUiState(pairingCode = "8F3KQ2", pairingRemainingMin = 4L),
                    channels = androidx.compose.runtime.remember { RelayChannelState() },
                    draft = androidx.compose.runtime.remember { RelayDraftState() },
                    currentSession = session,
                    continueDevice = "",
                    relayStatus = "",
                    onAction = {},
                    onShare = {},
                    onExport = {},
                    onImport = {},
                    onRotatePairing = { rotated = true },
                    onStartP2pHost = {},
                    onDiscoverP2p = {},
                    onSendP2p = {},
                    onStartWifiHost = {},
                    onDiscoverWifi = {},
                    onSendWifi = {},
                    onStartBtReceive = {},
                    onRefreshBt = {},
                    onSendBt = {},
                    onToggleNfc = {},
                    onWriteNfcTag = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.relaypairing_pairing_code_title)).assertExists()
        rule.onNodeWithText("8F3 KQ2").assertExists()
        rule.onNodeWithText(t(R.string.relaypairing_regenerate)).performClick()
        rule.waitForIdle()
        assertTrue(rotated)
    }
}
