@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.flownote.learning.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.EdgeSkillRegistry
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.LearnerProfile
import com.flownote.learning.model.LearnerProfileStore
import com.flownote.learning.model.ProfileDim
import com.flownote.learning.model.ProfileDimension
import com.flownote.learning.model.ProfileEngine
import com.flownote.learning.model.ProfileSnapshotStore
import com.flownote.learning.model.PromptBuilder
import com.flownote.learning.model.SkillContext
import com.flownote.learning.model.SkillOrchestrator
import com.flownote.learning.model.SkillRunOptions
import com.flownote.learning.model.SnapshotInfo
import com.flownote.learning.model.t
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

private fun emptyProfile(): LearnerProfile = LearnerProfile(
    generatedAt = 0, sessionCount = 0, noteCount = 0, dimensions = emptyList(),
    varkOverride = "", feedback = emptyMap(), sampleEnough = false,
    summary = t("正在生成画像…"), confirmedNoteCount = 0, materialCount = 0, compact = ""
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen() {
    val c = flowColors()
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val sessions = AppState.sessions
    val rev = AppState.rev
    val lang = AppState.language
    val dataRev = AppState.dataRev
    val profileEnterRev = AppState.profileEnterRev

    var profile by remember { mutableStateOf(emptyProfile()) }
    var dimIndex by remember { mutableStateOf(0) }
    var selectedSlice by remember { mutableStateOf(-1) }
    var showEvidence by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableStateOf(0) }
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var answerCitation by remember { mutableStateOf("") }
    var answerSkills by remember { mutableStateOf("") }
    var answerError by remember { mutableStateOf("") }
    var answering by remember { mutableStateOf(false) }
    var answerStage by remember { mutableStateOf("") }
    var feedbackText by remember { mutableStateOf("") }
    var feedbackDone by remember { mutableStateOf(false) }
    var profileBusy by remember { mutableStateOf(false) }
    var feedbackBusy by remember { mutableStateOf(false) }
    var lastDims by remember { mutableStateOf<List<String>>(emptyList()) }
    var useSkills by remember { mutableStateOf(true) }
    var snapshotInfo by remember { mutableStateOf(SnapshotInfo(false, 0, "", 0)) }
    var resetConfirm by remember { mutableStateOf(false) }
    var pendingConfirm by remember { mutableStateOf<Pair<String, CompletableDeferred<Boolean>>?>(null) }

    val qaSeqRef = remember { intArrayOf(0) }
    val qaCancelKeyRef = remember { arrayOf("") }
    val loadSeqRef = remember { intArrayOf(0) }

    fun currentDim(): ProfileDimension? {
        val dims = profile.dimensions
        if (dimIndex < 0 || dimIndex >= dims.size) return null
        return dims[dimIndex]
    }

    suspend fun loadProfile(force: Boolean, auto: Boolean) {
        val seq = ++loadSeqRef[0]
        val p = if (force || auto) ProfileSnapshotStore.refresh(AppState.sessions) else ProfileSnapshotStore.resolve(AppState.sessions)
        if (seq != loadSeqRef[0]) return
        val info = ProfileSnapshotStore.info()
        if (seq != loadSeqRef[0]) return
        profile = p
        snapshotInfo = info
        selectedSlice = -1
        showEvidence = false
        refreshKey++
    }

    LaunchedEffect(rev, dataRev) { loadProfile(false, false) }
    LaunchedEffect(profileEnterRev) { if (profileEnterRev > 0) loadProfile(false, true) }

    fun applyVarkOverride(value: String) {
        if (profileBusy) return
        profileBusy = true
        AppState.scope.launch {
            try {
                val saved = if (value.isEmpty()) LearnerProfileStore.clearOverrideWithVersion()
                else LearnerProfileStore.saveOverrideWithVersion(value)
                if (!saved) throw IllegalStateException("save override failed")
                loadProfile(false, false)
                toast(
                    if (value.isEmpty()) t("已恢复默认推断")
                    else t("已校准学习偏向：") + ProfileEngine.varkLabel(value)
                )
            } catch (e: Exception) {
                toast(t("校准失败，请重试"))
            } finally {
                profileBusy = false
            }
        }
    }

    fun ask() {
        val q = question.trim()
        if (q.isEmpty()) {
            toast(t("请输入你的学习规划问题"))
            return
        }
        if (qaCancelKeyRef[0].isNotEmpty()) CloudLLMService.cancel(qaCancelKeyRef[0])
        val seq = qaSeqRef[0] + 1
        qaSeqRef[0] = seq
        val cancelKey = "profile_qa_$seq"
        qaCancelKeyRef[0] = cancelKey
        answering = true
        answerStage = ""
        answer = ""
        answerError = ""
        answerCitation = ""
        answerSkills = ""
        feedbackText = ""
        feedbackDone = false
        AppState.scope.launch {
            try {
                val config = LLMConfigService.load()
                if (seq != qaSeqRef[0]) return@launch
                if (!LLMConfigService.isFeatureEnabled(config, "profileQA")) {
                    val reason = if (!config.enabled) t("云端大模型已关闭")
                    else if (!LLMConfigService.ready(config)) t("在线大模型尚未配置好")
                    else t("画像问答与技能编排已在「详细功能设置」中关闭")
                    toast(reason + t("，无法发起问答"))
                    answering = false
                    return@launch
                }
                val p = ProfileSnapshotStore.resolve(AppState.sessions)
                if (seq != qaSeqRef[0]) return@launch
                profile = p
                val bundle = PromptBuilder.plan(q, p)
                lastDims = bundle.usedDimensions
                answerCitation = bundle.citation
                if (useSkills) {
                    val ctx = SkillContext(AppState.sessions, AppState.activeId)
                    val options = SkillRunOptions(
                        onProgress = { stage -> if (seq == qaSeqRef[0]) answerStage = stage },
                        cancelKey = cancelKey,
                        confirmSideEffect = { skillName, title ->
                            val deferred = CompletableDeferred<Boolean>()
                            pendingConfirm = Pair(title + "|" + skillName, deferred)
                            deferred.await()
                        }
                    )
                    val run = SkillOrchestrator.run(PromptBuilder.planSystem(p, bundle.usedDimensions), q, config, ctx, options)
                    if (seq != qaSeqRef[0]) return@launch
                    if (run.ok) {
                        answer = run.answer
                        answerSkills = if (run.calledSkills.isNotEmpty()) {
                            t("本次调用端侧技能：") + run.calledSkills.joinToString("、") + (if (run.degraded) t("（部分降级）") else "")
                        } else {
                            if (run.degraded) t("模型未调用端侧技能，已降级为纯文本回答") else t("本次未调用端侧技能")
                        }
                    } else {
                        answerError = run.error
                    }
                } else {
                    val result = CloudLLMService.chat(bundle.messages, config, false, emptyList(), cancelKey)
                    if (seq != qaSeqRef[0]) return@launch
                    if (result.ok) {
                        answer = result.content
                        answerSkills = t("本次未启用端侧技能编排")
                    } else {
                        answerError = result.error
                    }
                }
            } catch (e: Exception) {
                if (seq == qaSeqRef[0]) answerError = t("请求异常，请稍后重试")
            } finally {
                if (seq == qaSeqRef[0]) {
                    answering = false
                    answerStage = ""
                }
            }
        }
    }

    fun cancelAsk() {
        if (!answering) return
        qaSeqRef[0]++
        pendingConfirm?.let { (_, deferred) ->
            if (!deferred.isCompleted) deferred.complete(false)
        }
        pendingConfirm = null
        if (qaCancelKeyRef[0].isNotEmpty()) {
            CloudLLMService.cancel(qaCancelKeyRef[0])
            qaCancelKeyRef[0] = ""
        }
        answering = false
        answerStage = ""
        answerError = ""
        toast(t("已取消本次提问"))
    }

    DisposableEffect(Unit) {
        onDispose {
            // 离开画像页/Activity 销毁时取消请求并释放等待确认弹窗的协程，避免永久挂起。
            qaSeqRef[0]++
            pendingConfirm?.let { (_, deferred) ->
                if (!deferred.isCompleted) deferred.complete(false)
            }
            pendingConfirm = null
            if (qaCancelKeyRef[0].isNotEmpty()) CloudLLMService.cancel(qaCancelKeyRef[0])
        }
    }

    fun giveFeedback(useful: Boolean) {
        if (feedbackDone) {
            toast(t("本次回答已反馈"))
            return
        }
        if (feedbackBusy) return
        if (lastDims.isEmpty()) {
            feedbackDone = true
            feedbackText = t("本次回答未引用画像维度，未调整权重")
            return
        }
        feedbackBusy = true
        AppState.scope.launch {
            try {
                val saved = LearnerProfileStore.applyFeedback(lastDims, useful)
                if (!saved) throw IllegalStateException("record feedback failed")
                feedbackDone = true
                feedbackText = if (useful) t("已记录：该建议有用，相关维度权重上调") else t("已记录：该建议无用，相关维度权重下调")
                loadProfile(false, false)
            } catch (e: Exception) {
                toast(t("反馈记录失败，请重试"))
            } finally {
                feedbackBusy = false
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = screenTopPadding(), bottom = screenBottomPadding())
        ) {
            // 概览卡
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(t("画像摘要"), style = MaterialTheme.typography.labelSmall, color = c.primary, modifier = Modifier.weight(1f))
                    Text(
                        t("已确认 ") + profile.confirmedNoteCount + t(" · 资料 ") + profile.materialCount,
                        style = MaterialTheme.typography.labelSmall, color = c.textHint
                    )
                }
                Text(profile.summary, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                if (!profile.sampleEnough) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(c.warningLight)
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = c.warning,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(t("样本不足 3 条，画像仅供参考"), style = MaterialTheme.typography.labelSmall, color = c.warning, modifier = Modifier.padding(start = 6.dp))
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    FlowButton(
                        t("刷新画像"),
                        {
                            AppState.scope.launch {
                                loadProfile(true, false)
                                toast(t("画像已重新统计并保存到本机"))
                            }
                        },
                        modifier = Modifier.weight(1f), height = 34.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                        icon = Icons.Rounded.Refresh, iconSize = 14.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    FlowButton(
                        t("重置校准"), { resetConfirm = true }, modifier = Modifier.weight(1f), height = 34.dp,
                        bg = c.card, fg = c.danger, borderColor = c.divider,
                        icon = Icons.Rounded.RestartAlt, iconSize = 14.dp
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            // 维度切换
            FlowRow(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                for ((index, dim) in profile.dimensions.withIndex()) {
                    FlowFilterChip(
                        selected = dimIndex == index,
                        onClick = {
                            if (dimIndex != index) {
                                haptics.tick()
                                dimIndex = index
                                selectedSlice = -1
                                showEvidence = false
                                refreshKey++
                            }
                        },
                        label = { Text(dim.label) },
                        modifier = Modifier.padding(end = 8.dp, bottom = 8.dp)
                    )
                }
            }

            // 饼图卡片
            val dim = currentDim()
            if (dim != null) {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Text(dim.label, style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.weight(1f))
                        when {
                            dim.key == ProfileDim.VARK && profile.varkOverride.isNotEmpty() ->
                                TagChip(t("用户校准"), c.onPrimaryLight, c.primaryLight)
                            dim.inferred -> TagChip(t("推断值 · 可校准"), c.onWarningLight, c.warningLight)
                            else -> TagChip(t("直接统计"), c.onSuccessLight, c.successLight)
                        }
                    }
                    if (dim.slices.isNotEmpty()) {
                        PieChart(slices = dim.slices, centerLabel = dim.slices.sumOf { it.count }.toString()) { selectedSlice = it }
                    } else {
                        Text(
                            t("该维度暂无数据"), style = MaterialTheme.typography.bodySmall, color = c.textHint, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp)
                        )
                    }
                    AnimatedVisibility(
                        visible = selectedSlice in dim.slices.indices,
                        enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                            fadeIn(animationSpec = motion.fastEffectsSpec()),
                        exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                            fadeOut(animationSpec = motion.fastEffectsSpec())
                    ) {
                        val slice = dim.slices.getOrNull(selectedSlice)
                        if (slice != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(c.accentLight)
                                    .padding(12.dp)
                            ) {
                                Text(t("来源明细"), style = MaterialTheme.typography.labelSmall, color = c.accent)
                                Text(
                                    slice.label + "：" + slice.count + t(" 条，占 ") + Math.round(slice.ratio * 100) + "%",
                                    style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.padding(top = 4.dp)
                                )
                                Text(t("口径：") + dim.evidence, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                    AnimatedVisibility(
                        visible = selectedSlice !in dim.slices.indices,
                        enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                            fadeIn(animationSpec = motion.fastEffectsSpec()),
                        exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                            fadeOut(animationSpec = motion.fastEffectsSpec())
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                FlowButton(
                                    if (showEvidence) t("收起数据口径") else t("查看数据口径"),
                                    { haptics.tick(); showEvidence = !showEvidence }, height = 28.dp, radius = 8.dp,
                                    bg = c.primaryLight, fg = c.onPrimaryLight, horizontalPadding = 10.dp
                                )
                                Spacer(Modifier.weight(1f))
                                Text(t("点击扇区可查看来源"), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                            }
                            AnimatedVisibility(
                                visible = showEvidence,
                                enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                                    fadeIn(animationSpec = motion.fastEffectsSpec()),
                                exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                                    fadeOut(animationSpec = motion.fastEffectsSpec())
                            ) {
                                Text(
                                    dim.evidence, style = MaterialTheme.typography.labelSmall, color = c.textSecondary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp)
                                        .clip(MaterialTheme.shapes.small)
                                        .background(c.bg)
                                        .padding(8.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))

                // VARK 校准
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Text(t("校准学习偏向"), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                        Text(
                            if (profile.varkOverride.isNotEmpty()) t("已校准为 ") + ProfileEngine.varkLabel(profile.varkOverride)
                            else t("跟随推断值"),
                            style = MaterialTheme.typography.labelSmall, color = c.primary
                        )
                    }
                    FlowSegmented(
                        options = listOf(t("听觉型 A") to "A", t("视觉型 V") to "V", t("读写型 R") to "R"),
                        selected = profile.varkOverride,
                        enabled = !profileBusy,
                        onSelect = { value -> applyVarkOverride(value) }
                    )
                    Text(
                        if (profile.varkOverride.isNotEmpty())
                            t("校准已作为主导偏向生效，饼图、画像摘要与规划问答均按校准结果生效；原始记录方式统计保留在数据口径中。")
                        else t("当前按已确认入库笔记的记录方式推断；选择任一偏向会真正改写学习偏向结果。"),
                        style = MaterialTheme.typography.labelSmall, color = c.textSecondary,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowButton(
                        t("恢复默认推断（按记录方式）"),
                        { applyVarkOverride("") },
                        modifier = Modifier.fillMaxWidth(), height = 32.dp, radius = 8.dp, fontSize = 11,
                        bg = if (profile.varkOverride.isEmpty()) c.bg else c.primaryLight,
                        fg = if (profile.varkOverride.isEmpty()) c.textHint else c.onPrimaryLight,
                        enabled = !profileBusy && profile.varkOverride.isNotEmpty(),
                        icon = Icons.Rounded.RestartAlt, iconSize = 14.dp
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            // 学习规划问答
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) {
                Text(t("学习规划问答"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.weight(1f))
                TagChip(t("云端生成"), c.onPrimaryLight, c.primaryLight)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(MaterialTheme.shapes.small).background(c.card).padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(t("启用端侧技能辅助"), style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.weight(1f))
                FlowSwitch(useSkills, { useSkills = it })
            }
            Spacer(Modifier.height(8.dp))
            StateScoped({ question }) { questionValue ->
                FlowTextField(
                    value = questionValue, onValueChange = { question = it },
                    placeholder = t("例如：我该怎么安排本周复习？"), minHeight = 44.dp, fontSize = 14, bg = c.card,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            if (answering) {
                Row(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                    FlowButton(
                        t("重新生成"), { ask() }, modifier = Modifier.weight(1f), height = 44.dp, fontSize = 14, bold = true,
                        bg = c.primaryLight, fg = c.onPrimaryLight,
                        icon = Icons.Rounded.Refresh, iconSize = 15.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    FlowButton(
                        t("取消请求"), { cancelAsk() }, modifier = Modifier.width(104.dp), height = 44.dp, fontSize = 14,
                        bg = c.dangerLight, fg = c.onDangerLight,
                        icon = Icons.Rounded.Close, iconSize = 15.dp
                    )
                }
            } else {
                FlowButton(
                    t("生成规划建议"), { ask() }, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    height = 44.dp, fontSize = 14, bold = true,
                    icon = Icons.Rounded.AutoAwesome, iconSize = 16.dp
                )
            }
            AnimatedVisibility(
                visible = answering && answerStage.isNotEmpty(),
                enter = fadeIn(animationSpec = motion.fastEffectsSpec()),
                exit = fadeOut(animationSpec = motion.fastEffectsSpec())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    SmallWavyLoading(size = 18.dp)
                    Text(answerStage, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(start = 6.dp))
                }
            }
            if (answerCitation.isNotEmpty()) {
                Text(answerCitation, style = MaterialTheme.typography.labelSmall, color = c.accent, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
            }
            AnimatedVisibility(
                visible = answerError.isNotEmpty(),
                enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                    fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                    fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(c.dangerLight)
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = c.danger,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(t("云端生成失败"), style = MaterialTheme.typography.labelSmall, color = c.danger, modifier = Modifier.padding(start = 6.dp))
                    }
                    Text(answerError, style = MaterialTheme.typography.bodySmall, color = c.danger, modifier = Modifier.padding(top = 4.dp))
                    Text(t("请到右上角菜单「设置 → 在线大模型」检查配置后重试"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
                }
            }
            AnimatedVisibility(
                visible = answer.isNotEmpty(),
                enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                    fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                    fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
            ) {
                Column {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(t("云端生成 · AI 建议"), style = MaterialTheme.typography.labelSmall, color = c.primary, modifier = Modifier.weight(1f))
                        Text(t("非端侧推理"), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                    }
                    Text(answer, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    if (answerSkills.isNotEmpty()) {
                        Text(answerSkills, style = MaterialTheme.typography.labelSmall, color = c.accent, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                    Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        FlowButton(
                            if (feedbackDone) t("已反馈") else t("有用"), { giveFeedback(true) },
                            modifier = Modifier.weight(1f), height = 34.dp,
                            bg = if (feedbackDone) c.bg else c.success, fg = if (feedbackDone) c.textHint else c.onSuccess,
                            enabled = !feedbackDone,
                            icon = Icons.Rounded.ThumbUp, iconSize = 14.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        FlowButton(
                            t("无用"), { giveFeedback(false) }, modifier = Modifier.weight(1f), height = 34.dp,
                            bg = c.bg, fg = c.textSecondary, enabled = !feedbackDone,
                            icon = Icons.Rounded.ThumbDown, iconSize = 14.dp
                        )
                    }
                    if (feedbackText.isNotEmpty()) {
                        Text(feedbackText, style = MaterialTheme.typography.labelSmall, color = c.success, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                }
            }
        }
    }

    if (resetConfirm) {
        FlowDialog(
            title = t("重置校准"),
            message = t("将清除学习偏向校准与全部画像反馈并重新统计，确定重置吗？"),
            confirmText = t("重置"),
            onConfirm = {
                resetConfirm = false
                if (!profileBusy) {
                    profileBusy = true
                    AppState.scope.launch {
                        try {
                            val ok = LearnerProfileStore.reset()
                            if (!ok) throw IllegalStateException("reset profile failed")
                            loadProfile(false, false)
                            toast(t("已重置画像校准与反馈"))
                        } catch (e: Exception) {
                            toast(t("重置失败，请重试"))
                        } finally {
                            profileBusy = false
                        }
                    }
                }
            },
            onDismiss = { resetConfirm = false },
            dismissText = t("取消"),
            danger = true
        )
    }

    pendingConfirm?.let { (combined, deferred) ->
        val title = combined.substringBefore("|")
        val skillName = combined.substringAfter("|")
        FlowDialog(
            title = t("确认执行端侧技能"),
            message = t("模型请求调用「") + title + "」（" + skillName + t("），该操作会在本机产生实际动作。是否允许执行？"),
            confirmText = t("允许"),
            dismissText = t("拒绝"),
            onConfirm = {
                pendingConfirm = null
                if (!deferred.isCompleted) deferred.complete(true)
            },
            onDismiss = {
                pendingConfirm = null
                if (!deferred.isCompleted) deferred.complete(false)
            }
        )
    }
}
