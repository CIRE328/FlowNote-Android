package com.flownote.learning.ui

import androidx.compose.material3.MaterialTheme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flownote.learning.model.DoubtItem
import com.flownote.learning.model.DoubtResult
import com.flownote.learning.model.ProfileDim
import com.flownote.learning.model.t
import kotlinx.coroutines.launch

@Composable
fun DoubtPanel(result: DoubtResult, onDecide: suspend (DoubtItem, Boolean) -> Boolean, onClose: () -> Unit) {
    val c = flowColors()
    val scope = rememberCoroutineScope()
    val remaining = remember(result) { mutableStateListOf<DoubtItem>().also { it.addAll(result.items) } }
    var pendingId by remember { mutableStateOf("") }
    fun decide(item: DoubtItem, adopt: Boolean) {
        if (pendingId.isNotEmpty()) return
        pendingId = item.id
        scope.launch {
            val ok = onDecide(item, adopt)
            if (ok) remaining.remove(item)
            pendingId = ""
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)) {
            Text(t("疑难点建议"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.weight(1f))
            FlowButton(
                t("关闭"), onClose, bg = c.card, fg = c.textSecondary,
                height = 28.dp, radius = 8.dp, fontSize = 11, horizontalPadding = 10.dp, borderColor = c.divider
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .background(if (result.degraded) c.warningLight else c.primaryLight)
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    result.source.ifEmpty { if (result.degraded) t("端侧规则与学习统计") else t("云端生成 · AI 推断") },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (result.degraded) c.warning else c.primary, modifier = Modifier.weight(1f)
                )
                Text(t("待处理 ") + remaining.size.toString() + t(" 条"), style = MaterialTheme.typography.labelSmall, color = c.textHint)
            }
            if (result.citation.isNotEmpty()) {
                Text(result.citation, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
            }
            if (result.error.isNotEmpty()) {
                Text(
                    result.error, style = MaterialTheme.typography.labelSmall,
                    color = if (result.degraded) c.warning else c.danger, modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        if (remaining.isEmpty()) {
            Text(
                t("未发现可定位到原文的疑点。可稍后重试，或直接在笔记页手动标记。"),
                style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
            )
        } else {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                AnimatedPlacementColumn(items = remaining, keyOf = { it.id }) { item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .background(c.card)
                            .border(1.dp, c.divider, MaterialTheme.shapes.medium)
                            .padding(12.dp)
                    ) {
                        Text(
                            "\"" + item.quote + "\"", style = MaterialTheme.typography.bodyMedium, color = c.text,
                            modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(c.accentLight).padding(8.dp)
                        )
                        Text(
                            t("依据维度：") + ProfileDim.label(item.dimension),
                            style = MaterialTheme.typography.labelSmall, color = c.accent, modifier = Modifier.padding(top = 8.dp)
                        )
                        Text(item.reason, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
                        Text(t("建议：") + item.suggestion, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
                        Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                            FlowButton(
                                t("忽略"),
                                { decide(item, false) },
                                modifier = Modifier.weight(1f), height = 30.dp, bg = c.card, fg = c.textSecondary,
                                borderColor = c.divider, fontSize = 11, enabled = pendingId.isEmpty()
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowButton(
                                t("采纳 · 标记待确认"),
                                { decide(item, true) },
                                modifier = Modifier.weight(1f), height = 30.dp, bg = c.warning, fg = c.onWarning, fontSize = 11,
                                enabled = pendingId.isEmpty()
                            )
                        }
                    }
                }
            }
        }
    }
}
