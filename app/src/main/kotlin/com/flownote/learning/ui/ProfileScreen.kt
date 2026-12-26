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
import androidx.compose.runtime.collectAsState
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
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.R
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
    summary = t(R.string.profile_generating_profile), confirmedNoteCount = 0, materialCount = 0, compact = ""
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen() {
    val c = flowColors()
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val vm: FlowNoteViewModel = viewModel()
    val rev by vm.rev.collectAsState()
    val dataRev by vm.dataRev.collectAsState()
    val profileEnterRev by vm.profileEnterRev.collectAsState()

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
        val p = if (force || auto) ProfileSnapshotStore.refresh(vm.sessions.value) else ProfileSnapshotStore.resolve(vm.sessions.value)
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
        vm.viewModelScope.launch {
            try {
                val saved = if (value.isEmpty()) LearnerProfileStore.clearOverrideWithVersion()
                else LearnerProfileStore.saveOverrideWithVersion(value)
                if (!saved) throw IllegalStateException("save override failed")
                loadProfile(false, false)
                toast(
                    if (value.isEmpty()) t(R.string.profile_restored_default_inference)
                    else t(R.string.profile_learning_preference_calibrated) + ProfileEngine.varkLabel(value)
                )
            } catch (e: Exception) {
                toast(t(R.string.profile_calibration_failed_please_try_again))
            } finally {
                profileBusy = false
            }
        }
    }

    fun ask() {
        val q = question.trim()
        if (q.isEmpty()) {
            toast(t(R.string.profile_enter_your_study_plan_question))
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
        vm.viewModelScope.launch {
            try {
                val config = LLMConfigService.load()
                if (seq != qaSeqRef[0]) return@launch
                if (!LLMConfigService.isFeatureEnabled(config, "profileQA")) {
                    val reason = if (!config.enabled) t(R.string.doubtdiscovery_cloud_llm_is_off)
                    else if (!LLMConfigService.ready(config)) t(R.string.doubtdiscovery_online_llm_is_not_configured_yet)
                    else t(R.string.skill_profile_q_a_and_skill_orchestration_are)
                    toast(reason + t(R.string.profile_cannot_start_q_a))
                    answering = false
                    return@launch
                }
                val p = ProfileSnapshotStore.resolve(vm.sessions.value)
                if (seq != qaSeqRef[0]) return@launch
                profile = p
                val bundle = PromptBuilder.plan(q, p)
                lastDims = bundle.usedDimensions
                answerCitation = bundle.citation
                if (useSkills) {
                    val ctx = SkillContext(vm.sessions.value, vm.activeId.value)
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
                            t(R.string.profile_on_device_skills_used) + run.calledSkills.joinToString("、") + (if (run.degraded) t(R.string.profile_partially_degraded) else "")
                        } else {
                            if (run.degraded) t(R.string.profile_the_model_didn_t_invoke_on_device_skills) else t(R.string.profile_no_on_device_skills_used)
                        }
                    } else {
                        answerError = run.error
                    }
                } else {
                    val result = CloudLLMService.chat(bundle.messages, config, false, emptyList(), cancelKey)
                    if (seq != qaSeqRef[0]) return@launch
                    if (result.ok) {
                        answer = result.content
                        answerSkills = t(R.string.profile_on_device_skill_orchestration_not_enable)
                    } else {
                        answerError = result.error
                    }
                }
            } catch (e: Exception) {
                if (seq == qaSeqRef[0]) answerError = t(R.string.profile_request_error_please_retry_later)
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
        toast(t(R.string.profile_this_question_was_cancelled))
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
            toast(t(R.string.profile_feedback_recorded_for_this_answer))
            return
        }
        if (feedbackBusy) return
        if (lastDims.isEmpty()) {
            feedbackDone = true
            feedbackText = t(R.string.profile_this_answer_did_not_cite_profile_dimensi)
            return
        }
        feedbackBusy = true
        vm.viewModelScope.launch {
            try {
                val saved = LearnerProfileStore.applyFeedback(lastDims, useful)
                if (!saved) throw IllegalStateException("record feedback failed")
                feedbackDone = true
                feedbackText = if (useful) t(R.string.profile_recorded_suggestion_marked_useful_relate) else t(R.string.profile_recorded_suggestion_marked_not_useful_re)
                loadProfile(false, false)
            } catch (e: Exception) {
                toast(t(R.string.profile_failed_to_record_feedback_please_try_aga))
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
                    Text(t(R.string.profile_profile_summary), style = MaterialTheme.typography.labelSmall, color = c.primary, modifier = Modifier.weight(1f))
                    Text(
                        t(R.string.profile_confirmed) + profile.confirmedNoteCount + t(R.string.profile_materials) + profile.materialCount,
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
                        Text(t(R.string.profile_fewer_than_3_samples_profile_is_for_refe), style = MaterialTheme.typography.labelSmall, color = c.warning, modifier = Modifier.padding(start = 6.dp))
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    FlowButton(
                        t(R.string.profile_refresh_profile),
                        {
                            vm.viewModelScope.launch {
                                loadProfile(true, false)
                                toast(t(R.string.profile_profile_recomputed_and_saved_locally))
                            }
                        },
                        modifier = Modifier.weight(1f), height = 34.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                        icon = Icons.Rounded.Refresh, iconSize = 14.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    FlowButton(
                        t(R.string.profile_reset_calibration), { resetConfirm = true }, modifier = Modifier.weight(1f), height = 34.dp,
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
                                TagChip(t(R.string.profile_user_calibrated), c.onPrimaryLight, c.primaryLight)
                            dim.inferred -> TagChip(t(R.string.profile_inferred_calibratable_2), c.onWarningLight, c.warningLight)
                            else -> TagChip(t(R.string.profile_direct_statistics), c.onSuccessLight, c.successLight)
                        }
                    }
                    if (dim.slices.isNotEmpty()) {
                        PieChart(slices = dim.slices, centerLabel = dim.slices.sumOf { it.count }.toString()) { selectedSlice = it }
                    } else {
                        Text(
                            t(R.string.profile_no_data_for_this_dimension), style = MaterialTheme.typography.bodySmall, color = c.textHint, textAlign = TextAlign.Center,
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
                                Text(t(R.string.profile_source_details), style = MaterialTheme.typography.labelSmall, color = c.accent)
                                Text(
                                    slice.label + "：" + slice.count + t(R.string.profile_items) + Math.round(slice.ratio * 100) + "%",
                                    style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.padding(top = 4.dp)
                                )
                                Text(t(R.string.profile_basis) + dim.evidence, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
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
                                    if (showEvidence) t(R.string.profile_hide_data_basis) else t(R.string.profile_view_data_basis),
                                    { haptics.tick(); showEvidence = !showEvidence }, height = 28.dp, radius = 8.dp,
                                    bg = c.primaryLight, fg = c.onPrimaryLight, horizontalPadding = 10.dp
                                )
                                Spacer(Modifier.weight(1f))
                                Text(t(R.string.pie_tap_a_slice_to_view_sources), style = MaterialTheme.typography.labelSmall, color = c.textHint)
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
                        Text(t(R.string.profile_calibrate_learning_preference), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                        Text(
                            if (profile.varkOverride.isNotEmpty()) t(R.string.profile_calibrated_to) + ProfileEngine.varkLabel(profile.varkOverride)
                            else t(R.string.profile_follow_inferred),
                            style = MaterialTheme.typography.labelSmall, color = c.primary
                        )
                    }
                    FlowSegmented(
                        options = listOf(t(R.string.profile_auditory_a) to "A", t(R.string.profile_visual_v) to "V", t(R.string.profile_read_write_r) to "R"),
                        selected = profile.varkOverride,
                        enabled = !profileBusy,
                        onSelect = { value -> applyVarkOverride(value) }
                    )
                    Text(
                        if (profile.varkOverride.isNotEmpty())
                            t(R.string.profile_calibration_is_in_effect_as_the_dominant)
                        else t(R.string.profile_currently_inferred_from_the_capture_meth),
                        style = MaterialTheme.typography.labelSmall, color = c.textSecondary,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowButton(
                        t(R.string.profile_restore_default_inference_by_capture_met),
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
                Text(t(R.string.profile_study_planning_q_a), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.weight(1f))
                TagChip(t(R.string.doubtdiscovery_cloud_generated), c.onPrimaryLight, c.primaryLight)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(MaterialTheme.shapes.small).background(c.card).padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(t(R.string.profile_enable_on_device_skill_assistance), style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.weight(1f))
                FlowSwitch(useSkills, { useSkills = it })
            }
            Spacer(Modifier.height(8.dp))
            StateScoped({ question }) { questionValue ->
                FlowTextField(
                    value = questionValue, onValueChange = { question = it },
                    placeholder = t(R.string.profile_e_g_how_should_i_plan_this_week_s_review), minHeight = 44.dp, fontSize = 14, bg = c.card,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            if (answering) {
                Row(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                    FlowButton(
                        t(R.string.profile_regenerate), { ask() }, modifier = Modifier.weight(1f), height = 44.dp, fontSize = 14, bold = true,
                        bg = c.primaryLight, fg = c.onPrimaryLight,
                        icon = Icons.Rounded.Refresh, iconSize = 15.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    FlowButton(
                        t(R.string.profile_cancel_request), { cancelAsk() }, modifier = Modifier.width(104.dp), height = 44.dp, fontSize = 14,
                        bg = c.dangerLight, fg = c.onDangerLight,
                        icon = Icons.Rounded.Close, iconSize = 15.dp
                    )
                }
            } else {
                FlowButton(
                    t(R.string.profile_generate_planning_advice), { ask() }, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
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
                        Text(t(R.string.profile_cloud_generation_failed), style = MaterialTheme.typography.labelSmall, color = c.danger, modifier = Modifier.padding(start = 6.dp))
                    }
                    Text(answerError, style = MaterialTheme.typography.bodySmall, color = c.danger, modifier = Modifier.padding(top = 4.dp))
                    Text(t(R.string.profile_check_the_configuration_in_the_top_right), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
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
                        Text(t(R.string.profile_cloud_generated_ai_suggestion), style = MaterialTheme.typography.labelSmall, color = c.primary, modifier = Modifier.weight(1f))
                        Text(t(R.string.profile_not_on_device_inference), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                    }
                    Text(answer, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    if (answerSkills.isNotEmpty()) {
                        Text(answerSkills, style = MaterialTheme.typography.labelSmall, color = c.accent, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                    Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        FlowButton(
                            if (feedbackDone) t(R.string.profile_feedback_sent) else t(R.string.profile_useful), { giveFeedback(true) },
                            modifier = Modifier.weight(1f), height = 34.dp,
                            bg = if (feedbackDone) c.bg else c.success, fg = if (feedbackDone) c.textHint else c.onSuccess,
                            enabled = !feedbackDone,
                            icon = Icons.Rounded.ThumbUp, iconSize = 14.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        FlowButton(
                            t(R.string.profile_not_useful), { giveFeedback(false) }, modifier = Modifier.weight(1f), height = 34.dp,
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
            title = t(R.string.profile_reset_calibration),
            message = t(R.string.profile_this_will_clear_the_learning_style_calib),
            confirmText = t(R.string.profile_reset),
            onConfirm = {
                resetConfirm = false
                if (!profileBusy) {
                    profileBusy = true
                    vm.viewModelScope.launch {
                        try {
                            val ok = LearnerProfileStore.reset()
                            if (!ok) throw IllegalStateException("reset profile failed")
                            loadProfile(false, false)
                            toast(t(R.string.profile_profile_calibration_and_feedback_reset))
                        } catch (e: Exception) {
                            toast(t(R.string.profile_failed_to_reset_please_try_again))
                        } finally {
                            profileBusy = false
                        }
                    }
                }
            },
            onDismiss = { resetConfirm = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }

    pendingConfirm?.let { (combined, deferred) ->
        val title = combined.substringBefore("|")
        val skillName = combined.substringAfter("|")
        FlowDialog(
            title = t(R.string.profile_confirm_on_device_skill_execution),
            message = t(R.string.profile_the_model_requested_to_call) + title + "」（" + skillName + t(R.string.profile_this_action_performs_real_operations_on),
            confirmText = t(R.string.profile_allow),
            dismissText = t(R.string.profile_deny),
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
