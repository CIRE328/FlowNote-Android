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
import com.flownote.learning.R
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
            Text(t(R.string.doubt_doubt_suggestions), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.weight(1f))
            FlowButton(
                t(R.string.components_close), onClose, bg = c.card, fg = c.textSecondary,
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
                    result.source.ifEmpty { if (result.degraded) t(R.string.doubtdiscovery_on_device_rules_learning_statistics_2) else t(R.string.doubt_cloud_generated_ai_inference) },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (result.degraded) c.warning else c.primary, modifier = Modifier.weight(1f)
                )
                Text(t(R.string.doubt_pending) + remaining.size.toString() + t(R.string.edgeskill_items), style = MaterialTheme.typography.labelSmall, color = c.textHint)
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
                t(R.string.doubt_no_doubts_locatable_in_the_original_text),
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
                            t(R.string.doubt_based_on_dimensions) + ProfileDim.label(item.dimension),
                            style = MaterialTheme.typography.labelSmall, color = c.accent, modifier = Modifier.padding(top = 8.dp)
                        )
                        Text(item.reason, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
                        Text(t(R.string.doubt_suggestion) + item.suggestion, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
                        Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                            FlowButton(
                                t(R.string.doubt_ignore),
                                { decide(item, false) },
                                modifier = Modifier.weight(1f), height = 30.dp, bg = c.card, fg = c.textSecondary,
                                borderColor = c.divider, fontSize = 11, enabled = pendingId.isEmpty()
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowButton(
                                t(R.string.doubt_adopt_mark_to_confirm),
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
