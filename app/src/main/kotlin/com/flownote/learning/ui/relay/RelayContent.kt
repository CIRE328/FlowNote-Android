package com.flownote.learning.ui.relay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.di.AppContainer
import com.flownote.learning.model.BtPeer
import com.flownote.learning.model.P2pPeer
import com.flownote.learning.model.RelayChannel
import com.flownote.learning.model.RelayLogItem
import com.flownote.learning.model.RelayLogMode
import com.flownote.learning.model.RelayLogResult
import com.flownote.learning.model.StudySession
import com.flownote.learning.model.WifiPeer
import com.flownote.learning.model.t
import com.flownote.learning.ui.AnimatedPlacementColumn
import com.flownote.learning.ui.CardBox
import com.flownote.learning.ui.FlowButton
import com.flownote.learning.ui.FlowDialog
import com.flownote.learning.ui.FlowDivider
import com.flownote.learning.ui.FlowWavyProgress
import com.flownote.learning.ui.NativeVerticalScrollbar
import com.flownote.learning.ui.SmallLoading
import com.flownote.learning.ui.TagChip
import com.flownote.learning.ui.flowColors
import com.flownote.learning.ui.screenBottomPadding
import com.flownote.learning.ui.screenTopPadding

/**
 * 接力屏设备通道状态（高频瞬态 / 平台状态）：
 * Wi-Fi Direct、Wi-Fi 局域网、蓝牙、NFC 的开关、搜索、发送与对端列表。
 *
 * 不走 UiState：通道回调直接来自系统 API（带 Activity 生命周期），由 [RelayScreen] 的平台编排持有。
 */
@Stable
class RelayChannelState {
    var channelStatus by mutableStateOf("")

    var p2pSupported by mutableStateOf(false)
    var p2pHosting by mutableStateOf(false)
    var p2pSearching by mutableStateOf(false)
    var p2pSendingAddr by mutableStateOf("")
    var p2pPeers by mutableStateOf<List<P2pPeer>>(emptyList())

    var wifiHosting by mutableStateOf(false)
    var wifiSearching by mutableStateOf(false)
    var wifiSending by mutableStateOf(false)
    var wifiPeers by mutableStateOf<List<WifiPeer>>(emptyList())

    var btDevices by mutableStateOf<List<BtPeer>>(emptyList())
    var btReceiving by mutableStateOf(false)
    var btSendingAddr by mutableStateOf("")
    var btLocalName by mutableStateOf("")
    var btSupported by mutableStateOf(false)
    var btEnabled by mutableStateOf(false)

    var nfcOn by mutableStateOf(false)
    var nfcWriting by mutableStateOf(false)
    var nfcStarting by mutableStateOf(false)
    var nfcStatus by mutableStateOf("")
    var nfcSupported by mutableStateOf(false)
    var nfcEnabled by mutableStateOf(false)

    /** 四通道互斥：任意一个通道处于选中/接收/搜索/发送/NFC 就绪状态时，其他三个通道不可点击。 */
    val activeChannel: String
        get() = when {
            p2pHosting || p2pSearching || p2pSendingAddr.isNotEmpty() -> "p2p"
            wifiHosting || wifiSearching || wifiSending -> "wifi"
            btReceiving || btSendingAddr.isNotEmpty() -> "bt"
            nfcOn || nfcWriting || nfcStarting -> "nfc"
            else -> ""
        }

    fun otherChannelActive(channel: String): Boolean = activeChannel.isNotEmpty() && activeChannel != channel
}

/** 接力屏草稿态：日志展开开关与删除确认目标（保持原 remember 语义）。 */
@Stable
class RelayDraftState {
    var showAllLogs by mutableStateOf(false)
    var logDeleteTarget by mutableStateOf<RelayLogItem?>(null)
}

private fun displayDevice(value: String): String = when (value) {
    "", "phone", "tablet", "pc", "default", "2in1" -> t(R.string.relay_device)
    else -> value
}

/**
 * 接力屏无状态内容：只接收 UiState + 通道 / 草稿态 + 回调，不引用 ViewModel。
 */
@Composable
fun RelayContent(
    state: RelayUiState,
    channels: RelayChannelState,
    draft: RelayDraftState,
    currentSession: StudySession,
    continueDevice: String,
    relayStatus: String,
    onAction: (RelayAction) -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onRotatePairing: () -> Unit,
    onStartP2pHost: () -> Unit,
    onDiscoverP2p: () -> Unit,
    onSendP2p: (P2pPeer) -> Unit,
    onStartWifiHost: () -> Unit,
    onDiscoverWifi: () -> Unit,
    onSendWifi: (WifiPeer) -> Unit,
    onStartBtReceive: () -> Unit,
    onRefreshBt: () -> Unit,
    onSendBt: (BtPeer) -> Unit,
    onToggleNfc: () -> Unit,
    onWriteNfcTag: () -> Unit
) {
    val c = flowColors()
    val logs = state.logs

    val pageScroll = rememberScrollState()
    Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(pageScroll)
                .padding(start = 16.dp, end = 16.dp, top = screenTopPadding(), bottom = screenBottomPadding())
        ) {
            // 当前任务卡
            CardBox {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    TagChip(
                        if (currentSession.course.isNotEmpty()) currentSession.course else t(R.string.relay_current_session),
                        c.primary, c.primaryLight, Modifier.padding(end = 8.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    if (continueDevice.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = c.success,
                            modifier = Modifier.padding(end = 4.dp).width(14.dp).height(14.dp)
                        )
                        Text(continueDevice, style = MaterialTheme.typography.labelSmall, color = c.success)
                    }
                }
                Text(currentSession.title, style = MaterialTheme.typography.titleLarge, color = c.text, modifier = Modifier.fillMaxWidth())
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(t(R.string.relay_notes) + currentSession.noteCount(), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    Text(" · ", style = MaterialTheme.typography.bodySmall, color = c.textHint)
                    Text(t(R.string.relay_doubts) + currentSession.doubtCount(), style = MaterialTheme.typography.bodySmall, color = c.warning)
                }
                Text(
                    t(R.string.relay_from_the_content_selected_in_notes),
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textHint,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                )
            }
            Spacer(Modifier.height(12.dp))

            // 临时配对码：所有发送通道共用，接收方必须输入同一码才能导入。
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(t(R.string.relaypairing_pairing_code_title), style = MaterialTheme.typography.titleMedium, color = c.text)
                    Spacer(Modifier.weight(1f))
                    FlowButton(
                        t(R.string.relaypairing_regenerate),
                        { onRotatePairing() },
                        height = 34.dp,
                        fontSize = 11,
                        bg = c.primaryLight,
                        fg = c.onPrimaryLight
                    )
                }
                Text(
                    if (state.pairingCode.isEmpty()) t(R.string.relaypairing_code_expired_regenerate)
                    else state.pairingCode.chunked(3).joinToString(" "),
                    style = MaterialTheme.typography.headlineMedium,
                    color = if (state.pairingCode.isEmpty()) c.warning else c.primary,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                )
                Text(
                    t(R.string.relaypairing_tell_the_receiver_this_code),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                )
                if (state.pairingCode.isNotEmpty()) {
                    Text(
                        t(R.string.relaypairing_code_expires_in_0_min, state.pairingRemainingMin.toString()),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textHint,
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            AnimatedVisibility(
                visible = continueDevice.isNotEmpty() || relayStatus.isNotEmpty() || state.packageInfo.isNotEmpty(),
                enter = expandVertically(animationSpec = MaterialTheme.motionScheme.fastSpatialSpec()) +
                    fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.fastSpatialSpec()) +
                    fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased)
                            .background(c.primaryLight).padding(14.dp)
                    ) {
                        if (relayStatus.isNotEmpty()) {
                            Text(relayStatus, style = MaterialTheme.typography.bodyMedium, color = c.primary, modifier = Modifier.fillMaxWidth())
                        }
                        if (state.packageInfo.isNotEmpty()) {
                            Text(
                                state.packageInfo, style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                            )
                        }
                    }
                }
            }

            // ===== 多通道接力 =====
            CardBox {
                Text(t(R.string.relay_multi_channel_relay), style = MaterialTheme.typography.titleMedium, color = c.text)
                Text(
                    t(R.string.relay_pick_or_discover_nearby_devices_phone),
                    style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp)
                )
                Text(
                    t(R.string.relay_start_receiving_first_then_discover),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                )

                // Wi-Fi 直连（Wi-Fi Direct）
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased)
                        .background(c.subCard).padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TagChip("Wi-Fi Direct", c.onPrimary, c.primary)
                        Text(
                            t(R.string.relay_wi_fi_direct_no_router_needed), style = MaterialTheme.typography.bodyMedium,
                            color = c.text, modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    if (!channels.p2pSupported) {
                        Text(
                            t(R.string.wifidirectrelay_wi_fi_direct_is_not_supported_on_this),
                            style = MaterialTheme.typography.bodySmall, color = c.textHint,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    } else {
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            val p2pBusy = channels.p2pHosting || channels.p2pSearching ||
                                channels.p2pSendingAddr.isNotEmpty() || channels.otherChannelActive("p2p")
                            FlowButton(
                                t(R.string.relay_wi_fi_direct_receive), { onStartP2pHost() },
                                modifier = Modifier.weight(1f),
                                height = 42.dp, fontSize = 11, enabled = !p2pBusy,
                                bg = if (channels.p2pHosting) c.primaryLight else c.card,
                                fg = if (channels.p2pHosting) c.primary else c.textSecondary, borderColor = c.divider
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowButton(
                                t(R.string.relay_wi_fi_direct_send), { onDiscoverP2p() },
                                modifier = Modifier.weight(1f),
                                height = 42.dp, fontSize = 11, enabled = !p2pBusy,
                                bg = c.primaryLight, fg = c.onPrimaryLight
                            )
                        }
                        if (channels.p2pHosting || channels.p2pSearching) {
                            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SmallLoading(size = 16.dp)
                                    Text(
                                        if (channels.p2pHosting) t(R.string.relay_waiting) else t(R.string.relay_searching),
                                        style = MaterialTheme.typography.labelSmall, color = c.textSecondary,
                                        modifier = Modifier.padding(start = 8.dp)
                                    )
                                }
                                FlowWavyProgress(
                                    progress = null,
                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                    color = c.primary,
                                    trackColor = c.card
                                )
                            }
                        }
                        AnimatedPlacementColumn(items = channels.p2pPeers, keyOf = { it.address }) { peer ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(peer.name, style = MaterialTheme.typography.bodySmall, color = c.text)
                                    Text(peer.address, style = MaterialTheme.typography.labelSmall, color = c.textHint)
                                }
                                FlowButton(
                                    if (channels.p2pSendingAddr == peer.address) t(R.string.relay_sending) else t(R.string.relay_send),
                                    { onSendP2p(peer) }, height = 34.dp, fontSize = 11,
                                    enabled = channels.p2pSendingAddr.isEmpty() && !channels.p2pHosting &&
                                        !channels.p2pSearching && !channels.otherChannelActive("p2p")
                                )
                            }
                        }
                    }
                }

                // 同一 Wi-Fi 局域网（NSD + TCP）
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased)
                        .background(c.subCard).padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TagChip(t(R.string.relay_wi_fi), c.onPrimaryLight, c.primaryLight)
                        Text(
                            t(R.string.relay_same_wi_fi_lan), style = MaterialTheme.typography.bodyMedium, color = c.text,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        val wifiBusy = channels.wifiHosting || channels.wifiSearching || channels.wifiSending ||
                            channels.otherChannelActive("wifi")
                        FlowButton(
                            t(R.string.relay_wi_fi_receive_host), { onStartWifiHost() }, modifier = Modifier.weight(1f),
                            height = 42.dp, fontSize = 11, enabled = !wifiBusy,
                            bg = if (channels.wifiHosting) c.primaryLight else c.card,
                            fg = if (channels.wifiHosting) c.primary else c.textSecondary, borderColor = c.divider
                        )
                        Spacer(Modifier.width(8.dp))
                        FlowButton(
                            t(R.string.relay_wi_fi_send_discover_host), { onDiscoverWifi() }, modifier = Modifier.weight(1f),
                            height = 42.dp, fontSize = 11, enabled = !wifiBusy,
                            bg = c.primaryLight, fg = c.onPrimaryLight
                        )
                    }
                    if (channels.wifiHosting || channels.wifiSearching || channels.wifiSending) {
                        Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SmallLoading(size = 16.dp)
                                Text(
                                    if (channels.wifiHosting) t(R.string.relay_waiting)
                                    else if (channels.wifiSearching) t(R.string.relay_searching)
                                    else t(R.string.relay_sending),
                                    style = MaterialTheme.typography.labelSmall, color = c.textSecondary,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                            FlowWavyProgress(
                                progress = null,
                                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                color = c.primary,
                                trackColor = c.card
                            )
                        }
                    }
                    AnimatedPlacementColumn(items = channels.wifiPeers, keyOf = { it.host + ":" + it.port }) { peer ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(peer.name, style = MaterialTheme.typography.bodySmall, color = c.text)
                                Text(peer.host + ":" + peer.port, style = MaterialTheme.typography.labelSmall, color = c.textHint)
                            }
                            FlowButton(
                                t(R.string.relay_send), { onSendWifi(peer) }, height = 34.dp, fontSize = 11,
                                enabled = !channels.wifiSending && !channels.wifiHosting && !channels.wifiSearching &&
                                    !channels.otherChannelActive("wifi")
                            )
                        }
                    }
                }

                // 蓝牙（RFCOMM）
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased)
                        .background(c.subCard).padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TagChip(t(R.string.relay_bluetooth), c.onPrimaryLight, c.primaryLight)
                        Text(
                            t(R.string.relay_paired_devices_direct), style = MaterialTheme.typography.bodyMedium,
                            color = c.text, modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    if (!channels.btSupported) {
                        Text(
                            t(R.string.relaychannel_bluetooth_is_not_supported_on_this),
                            style = MaterialTheme.typography.bodySmall, color = c.textHint,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    } else if (!channels.btEnabled) {
                        Text(
                            t(R.string.relaychannel_bluetooth_is_off_enable_bluetooth_first),
                            style = MaterialTheme.typography.bodySmall, color = c.textHint,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    } else {
                        if (channels.btLocalName.isNotEmpty()) {
                            Text(
                                t(R.string.relay_local_bluetooth_name_0, channels.btLocalName),
                                style = MaterialTheme.typography.labelSmall, color = c.textSecondary,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            FlowButton(
                                t(R.string.relay_bluetooth_receive_wait), { onStartBtReceive() },
                                modifier = Modifier.weight(1f),
                                height = 42.dp, fontSize = 11, enabled = !channels.btReceiving && !channels.otherChannelActive("bt"),
                                bg = if (channels.btReceiving) c.primaryLight else c.card,
                                fg = if (channels.btReceiving) c.primary else c.textSecondary, borderColor = c.divider
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowButton(
                                t(R.string.relay_refresh_devices), { onRefreshBt() },
                                modifier = Modifier.weight(1f), height = 42.dp, fontSize = 11,
                                enabled = !channels.otherChannelActive("bt"),
                                bg = c.primaryLight, fg = c.onPrimaryLight
                            )
                        }
                        if (channels.btReceiving) {
                            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SmallLoading(size = 16.dp)
                                    Text(
                                        t(R.string.relay_waiting), style = MaterialTheme.typography.labelSmall,
                                        color = c.textSecondary, modifier = Modifier.padding(start = 8.dp)
                                    )
                                }
                                FlowWavyProgress(
                                    progress = null,
                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                    color = c.primary,
                                    trackColor = c.card
                                )
                            }
                        }
                        if (channels.btDevices.isEmpty()) {
                            Text(
                                t(R.string.relay_no_paired_bluetooth_devices_pair_them),
                                style = MaterialTheme.typography.labelSmall, color = c.textHint,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        } else {
                            AnimatedPlacementColumn(items = channels.btDevices, keyOf = { it.address }) { device ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(device.name, style = MaterialTheme.typography.bodySmall, color = c.text)
                                        Text(device.address, style = MaterialTheme.typography.labelSmall, color = c.textHint)
                                    }
                                    FlowButton(
                                        if (channels.btSendingAddr == device.address) t(R.string.relay_sending) else t(R.string.relay_send),
                                        { onSendBt(device) }, height = 34.dp, fontSize = 11,
                                        enabled = channels.btSendingAddr.isEmpty() && !channels.otherChannelActive("bt")
                                    )
                                }
                            }
                        }
                    }
                }

                // NFC（HCE + ReaderMode + NDEF 标签）
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased)
                        .background(c.subCard).padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TagChip("NFC", c.onPrimaryLight, c.primaryLight)
                        Text(
                            t(R.string.relay_tap_tags), style = MaterialTheme.typography.bodyMedium, color = c.text,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    if (!channels.nfcSupported) {
                        Text(
                            t(R.string.relay_nfc_is_not_supported_on_this_device),
                            style = MaterialTheme.typography.bodySmall, color = c.textHint,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    } else if (!channels.nfcEnabled) {
                        Text(
                            t(R.string.relay_nfc_is_off_enable_nfc_in_system_settings),
                            style = MaterialTheme.typography.bodySmall, color = c.textHint,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    } else {
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            FlowButton(
                                if (channels.nfcOn) t(R.string.relay_disable_nfc_tap) else t(R.string.relay_enable_nfc_tap),
                                { onToggleNfc() },
                                modifier = Modifier.weight(1f), height = 42.dp, fontSize = 11,
                                bg = if (channels.nfcOn) c.primary else c.card,
                                fg = if (channels.nfcOn) c.onPrimary else c.textSecondary,
                                borderColor = if (channels.nfcOn) c.primary else c.divider,
                                enabled = !channels.otherChannelActive("nfc")
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowButton(
                                if (channels.nfcWriting) t(R.string.relay_waiting_for_an_nfc_tag_to_write)
                                else t(R.string.relay_write_nfc_tag),
                                { onWriteNfcTag() },
                                modifier = Modifier.weight(1f), height = 42.dp, fontSize = 11,
                                bg = c.primaryLight, fg = c.onPrimaryLight,
                                enabled = !channels.nfcWriting && !channels.otherChannelActive("nfc")
                            )
                        }
                    }
                    if (channels.nfcStatus.isNotEmpty()) {
                        Text(
                            channels.nfcStatus, style = MaterialTheme.typography.labelSmall, color = c.textSecondary,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                    if (channels.nfcWriting) {
                        FlowWavyProgress(
                            progress = null,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            color = c.primary,
                            trackColor = c.card
                        )
                    }
                }

                if (channels.channelStatus.isNotEmpty()) {
                    Text(
                        t(R.string.relay_channel) + t(R.string.punct_colon) + channels.channelStatus,
                        style = MaterialTheme.typography.bodySmall, color = c.accent,
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            // 分享 / 导出 / 导入（自动打包当前会话）
            FlowButton(
                t(R.string.relay_share_relay_package), { onShare() }, modifier = Modifier.fillMaxWidth(),
                height = 44.dp, fontSize = 13, bold = true,
                bg = c.card, fg = c.primary, borderColor = c.divider, icon = Icons.Rounded.Share, iconSize = 16.dp
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                FlowButton(
                    t(R.string.relay_export_json_file), { onExport() }, modifier = Modifier.weight(1f),
                    height = 44.dp, fontSize = 13, bold = true,
                    bg = c.primaryLight, fg = c.onPrimaryLight, icon = Icons.Rounded.Upload, iconSize = 16.dp
                )
                Spacer(Modifier.width(8.dp))
                FlowButton(
                    t(R.string.relay_import_json_file), { onImport() },
                    modifier = Modifier.weight(1f), height = 44.dp, fontSize = 13, bold = true,
                    bg = c.accentLight, fg = c.onAccentLight, icon = Icons.Rounded.Download, iconSize = 16.dp
                )
            }
            Spacer(Modifier.height(12.dp))

            if (logs.isNotEmpty()) {
                CardBox {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Text(
                            t(R.string.relay_relay_history), style = MaterialTheme.typography.titleMedium,
                            color = c.text, modifier = Modifier.weight(1f)
                        )
                        if (logs.size > 3) {
                            FlowButton(
                                if (draft.showAllLogs) t(R.string.apppanels_collapse)
                                else t(R.string.relay_all) + logs.size + t(R.string.edgeskill_items),
                                { draft.showAllLogs = !draft.showAllLogs }, bg = c.primaryLight, fg = c.onPrimaryLight,
                                height = 32.dp, horizontalPadding = 10.dp
                            )
                        }
                    }
                    for ((index, item) in logs.withIndex()) {
                        AnimatedVisibility(
                            visible = draft.showAllLogs || index < 3,
                            enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                                fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                            exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                                fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
                        ) {
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .combinedClickable(
                                            onClick = {},
                                            onLongClick = { draft.logDeleteTarget = item },
                                            onClickLabel = t(R.string.relay_view_relay_log),
                                            onLongClickLabel = t(R.string.relay_delete_relay_log),
                                            role = androidx.compose.ui.semantics.Role.Button
                                        )
                                        .padding(vertical = 7.dp)
                                ) {
                                    TagChip(
                                        AppContainer.relayUseCases.logModeLabel(item.mode),
                                        if (AppContainer.relayUseCases.isReceiveLog(item.mode)) c.onPrimary else c.onAccent,
                                        if (AppContainer.relayUseCases.isReceiveLog(item.mode)) c.primary else c.accent
                                    )
                                    if (item.channel != RelayChannel.LOCAL) {
                                        TagChip(
                                            AppContainer.relayUseCases.logChannelLabel(item.channel), c.onAccentLight,
                                            c.accentLight, Modifier.padding(start = 6.dp)
                                        )
                                    }
                                    Text(
                                        displayDevice(item.from) + " → " + displayDevice(item.to) +
                                            " · " + item.noteCount + t(R.string.edgeskill_items) + " · " + item.byteSize + "B",
                                        style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(start = 8.dp).weight(1f)
                                    )
                                    Text(item.time, style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(start = 6.dp))
                                }
                                FlowDivider(color = c.divider.copy(alpha = 0.5f))
                            }
                        }
                    }
                    if (logs.isNotEmpty()) {
                        Text(
                            t(R.string.relay_long_press_an_entry_to_delete_it),
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textHint,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                        )
                    }
                }
            }
        }
        NativeVerticalScrollbar(pageScroll)
    }

    draft.logDeleteTarget?.let { target ->
        FlowDialog(
            title = t(R.string.relay_delete_relay_log),
            message = t(R.string.relay_this_only_deletes_this_log_entry_and),
            confirmText = t(R.string.capture_delete),
            onConfirm = {
                draft.logDeleteTarget = null
                val index = state.logs.indexOf(target)
                if (index >= 0) onAction(RelayAction.DeleteLog(index))
            },
            onDismiss = { draft.logDeleteTarget = null },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun RelayContentPreview() {
    val session = StudySession(
        id = "s-preview", title = "高等数学 · 第 3 讲", course = "高等数学",
        createdAt = 1_767_000_000_000L, device = "Preview"
    )
    val channels = remember {
        RelayChannelState().apply {
            p2pSupported = true
            wifiHosting = true
            btSupported = true
            btEnabled = true
            btLocalName = "Pixel 9"
            nfcSupported = true
            nfcEnabled = true
            channelStatus = "等待接收…"
            p2pPeers = listOf(P2pPeer("Pixel 8", "aa:bb:cc:dd:ee:ff", 0))
            btDevices = listOf(BtPeer("ThinkPad", "11:22:33:44:55:66"))
        }
    }
    MaterialTheme {
        RelayContent(
            state = RelayUiState(
                logs = listOf(
                    RelayLogItem("10:21", "Pixel 9", "Pixel 8", RelayLogMode.SEND, 12, 2048, RelayLogResult.PACKED, RelayChannel.WIFI)
                ),
                packageInfo = "当前接力包：12 条笔记，2.0 KB（占 100KB 上限的 2%）",
                pairingCode = "8F3KQ2",
                pairingRemainingMin = 4L
            ),
            channels = channels,
            draft = remember { RelayDraftState() },
            currentSession = session,
            continueDevice = "",
            relayStatus = "",
            onAction = {},
            onShare = {},
            onExport = {},
            onImport = {},
            onRotatePairing = {},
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
