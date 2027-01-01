package com.flownote.learning.ui.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.flownote.learning.R
import com.flownote.learning.model.LearnerProfile
import com.flownote.learning.model.ProfileDim
import com.flownote.learning.model.ProfileDimension
import com.flownote.learning.model.ProfileEngine
import com.flownote.learning.model.ProfileSlice
import com.flownote.learning.model.t
import com.flownote.learning.model.tp
import com.flownote.learning.ui.CardBox
import com.flownote.learning.ui.FlowButton
import com.flownote.learning.ui.FlowDialog
import com.flownote.learning.ui.FlowFilterChip
import com.flownote.learning.ui.FlowSegmented
import com.flownote.learning.ui.FlowSwitch
import com.flownote.learning.ui.FlowTextField
import com.flownote.learning.ui.NativeVerticalScrollbar
import com.flownote.learning.ui.PieChart
import com.flownote.learning.ui.SmallWavyLoading
import com.flownote.learning.ui.StateScoped
import com.flownote.learning.ui.TagChip
import com.flownote.learning.ui.flowColors
import com.flownote.learning.ui.screenBottomPadding
import com.flownote.learning.ui.screenTopPadding
import kotlin.math.roundToLong

/**
 * 画像屏无状态内容：只接收 [ProfileUiState]、草稿态容器与回调。
 *
 * 不持有视图模型引用、不调存储 / 服务、不起业务协程；所有可变输入都来自参数。
 * 草稿态（选中维度 / 扇区、展开项、输入框文本、弹窗开关）由 [ProfileDraftState] 传入，这里只读值并回写。
 */
@Composable
fun ProfileContent(
    state: ProfileUiState,
    draft: ProfileDraftState,
    onAction: (ProfileAction) -> Unit,
    onSelectDimension: (Int) -> Unit,
    onToggleEvidence: () -> Unit
) {
    val c = flowColors()
    val profile = state.profile
    val dim = profile.dimensions.getOrNull(draft.dimIndex)

    val pageScroll = rememberScrollState()
    Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(pageScroll)
                .padding(start = 16.dp, end = 16.dp, top = screenTopPadding(), bottom = screenBottomPadding())
        ) {
            // 概览卡
            ProfileSummaryCard(
                profile = profile,
                onRefresh = { onAction(ProfileAction.Refresh) },
                onRequestReset = { draft.resetConfirm = true }
            )
            Spacer(Modifier.height(12.dp))

            // 维度切换
            ProfileDimensionChips(
                dimensions = profile.dimensions,
                dimIndex = draft.dimIndex,
                onSelect = onSelectDimension
            )

            // 饼图卡片 + VARK 校准：与原实现一致，选中维度不存在时两块都不展示
            if (dim != null) {
                ProfilePieCard(
                    dim = dim,
                    varkOverride = profile.varkOverride,
                    selectedSlice = draft.selectedSlice,
                    showEvidence = draft.showEvidence,
                    onSliceTap = { draft.selectedSlice = it },
                    onToggleEvidence = onToggleEvidence
                )
                Spacer(Modifier.height(12.dp))

                ProfileVarkCard(
                    varkOverride = profile.varkOverride,
                    busy = state.profileBusy,
                    onApply = { value -> onAction(ProfileAction.ApplyVarkOverride(value)) }
                )
                Spacer(Modifier.height(12.dp))
            }

            // 学习规划问答
            ProfileQaSection(
                state = state,
                draft = draft,
                onAction = onAction
            )
        }
        NativeVerticalScrollbar(pageScroll)
    }

    ProfileDialogs(
        state = state,
        draft = draft,
        onAction = onAction
    )
}

/** 概览卡：画像摘要 + 样本不足提示 + 刷新 / 重置按钮。 */
@Composable
private fun ProfileSummaryCard(
    profile: LearnerProfile,
    onRefresh: () -> Unit,
    onRequestReset: () -> Unit
) {
    val c = flowColors()
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(t(R.string.profile_profile_summary), style = MaterialTheme.typography.labelSmall, color = c.primary, modifier = Modifier.weight(1f))
            Text(
                t(R.string.profile_stats_full, profile.confirmedNoteCount.toString(), profile.materialCount.toString()),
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
                Text(t(R.string.profile_fewer_than_samples_profile_is_for), style = MaterialTheme.typography.labelSmall, color = c.warning, modifier = Modifier.padding(start = 6.dp))
            }
        }
        Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
            FlowButton(
                t(R.string.profile_refresh_profile),
                onRefresh,
                modifier = Modifier.weight(1f), height = 34.dp, bg = c.primaryLight, fg = c.onPrimaryLight,
                icon = Icons.Rounded.Refresh, iconSize = 14.dp
            )
            Spacer(Modifier.width(8.dp))
            FlowButton(
                t(R.string.profile_reset_calibration), onRequestReset, modifier = Modifier.weight(1f), height = 34.dp,
                bg = c.card, fg = c.danger, borderColor = c.divider,
                icon = Icons.Rounded.RestartAlt, iconSize = 14.dp
            )
        }
    }
}

/** 维度切换芯片行。 */
@Composable
private fun ProfileDimensionChips(
    dimensions: List<ProfileDimension>,
    dimIndex: Int,
    onSelect: (Int) -> Unit
) {
    FlowRow(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        for ((index, dim) in dimensions.withIndex()) {
            FlowFilterChip(
                selected = dimIndex == index,
                onClick = { onSelect(index) },
                label = { Text(dim.label) },
                modifier = Modifier.padding(end = 8.dp, bottom = 8.dp)
            )
        }
    }
}

/** 饼图卡片：维度标题 + 饼图 + 选中扇区来源详情 + 数据依据展开。 */
@Composable
private fun ProfilePieCard(
    dim: ProfileDimension,
    varkOverride: String,
    selectedSlice: Int,
    showEvidence: Boolean,
    onSliceTap: (Int) -> Unit,
    onToggleEvidence: () -> Unit
) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Text(dim.label, style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.weight(1f))
            when {
                dim.key == ProfileDim.VARK && varkOverride.isNotEmpty() ->
                    TagChip(t(R.string.profile_user_calibrated), c.onPrimaryLight, c.primaryLight)
                dim.inferred -> TagChip(t(R.string.profile_inferred_calibratable_2), c.onWarningLight, c.warningLight)
                else -> TagChip(t(R.string.profile_direct_statistics), c.onSuccessLight, c.successLight)
            }
        }
        if (dim.slices.isNotEmpty()) {
            PieChart(slices = dim.slices, centerLabel = dim.slices.sumOf { it.count }.toString(), onSliceTap = onSliceTap)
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
                        tp(
                            R.plurals.plural_profile_slice,
                            slice.count,
                            slice.label,
                            slice.count.toString(),
                            (slice.ratio * 100).roundToLong().toString() + "%"
                        ),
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
                        onToggleEvidence, height = 28.dp, radius = 8.dp,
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
                            .background(c.subCard)
                            .padding(8.dp)
                    )
                }
            }
        }
    }
}

/** 学习偏好（VARK）人工校准卡。 */
@Composable
private fun ProfileVarkCard(
    varkOverride: String,
    busy: Boolean,
    onApply: (String) -> Unit
) {
    val c = flowColors()
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Text(t(R.string.profile_calibrate_learning_preference), style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
            Text(
                if (varkOverride.isNotEmpty()) t(R.string.profile_calibrated_to) + ProfileEngine.varkLabel(varkOverride)
                else t(R.string.profile_follow_inferred),
                style = MaterialTheme.typography.labelSmall, color = c.primary
            )
        }
        FlowSegmented(
            options = listOf(t(R.string.profile_auditory_a) to "A", t(R.string.profile_visual_v) to "V", t(R.string.profile_read_write_r) to "R"),
            selected = varkOverride,
            enabled = !busy,
            onSelect = { value -> onApply(value) }
        )
        Text(
            if (varkOverride.isNotEmpty())
                t(R.string.profile_calibration_is_in_effect_as_the_dominant)
            else t(R.string.profile_currently_inferred_from_the_capture),
            style = MaterialTheme.typography.labelSmall, color = c.textSecondary,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
        Spacer(Modifier.height(8.dp))
        FlowButton(
            t(R.string.profile_restore_default_inference_by_capture),
            { onApply("") },
            modifier = Modifier.fillMaxWidth(), height = 32.dp, radius = 8.dp, fontSize = 11,
            bg = if (varkOverride.isEmpty()) c.bg else c.primaryLight,
            fg = if (varkOverride.isEmpty()) c.textHint else c.onPrimaryLight,
            enabled = !busy && varkOverride.isNotEmpty(),
            icon = Icons.Rounded.RestartAlt, iconSize = 14.dp
        )
    }
}

/** 学习规划问答区：标题 + 技能开关 + 输入框 + 操作按钮 + 进度 / 引用 / 错误 / 结果卡。 */
@Composable
private fun ProfileQaSection(
    state: ProfileUiState,
    draft: ProfileDraftState,
    onAction: (ProfileAction) -> Unit
) {
    val c = flowColors()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) {
        Text(t(R.string.profile_study_planning_q_a), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.weight(1f))
        TagChip(t(R.string.doubtdiscovery_cloud_generated), c.onPrimaryLight, c.primaryLight)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(MaterialTheme.shapes.small).background(c.card).padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(t(R.string.profile_enable_on_device_skill_assistance), style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.weight(1f))
        FlowSwitch(draft.useSkills, { draft.useSkills = it })
    }
    Spacer(Modifier.height(8.dp))
    StateScoped({ draft.question }) { questionValue ->
        FlowTextField(
            value = questionValue, onValueChange = { draft.question = it },
            placeholder = t(R.string.profile_e_g_how_should_i_plan_this_week_s_review), minHeight = 44.dp, fontSize = 14, bg = c.card,
            modifier = Modifier.padding(bottom = 8.dp)
        )
    }
    if (state.answering) {
        Row(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            FlowButton(
                t(R.string.profile_regenerate), { onAction(ProfileAction.Ask(draft.question, draft.useSkills)) }, modifier = Modifier.weight(1f), height = 44.dp, fontSize = 14, bold = true,
                bg = c.primaryLight, fg = c.onPrimaryLight,
                icon = Icons.Rounded.Refresh, iconSize = 15.dp
            )
            Spacer(Modifier.width(8.dp))
            FlowButton(
                t(R.string.profile_cancel_request), { onAction(ProfileAction.CancelAsk) }, modifier = Modifier.width(104.dp), height = 44.dp, fontSize = 14,
                bg = c.dangerLight, fg = c.onDangerLight,
                icon = Icons.Rounded.Close, iconSize = 15.dp
            )
        }
    } else {
        FlowButton(
            t(R.string.profile_generate_planning_advice), { onAction(ProfileAction.Ask(draft.question, draft.useSkills)) }, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            height = 44.dp, fontSize = 14, bold = true,
            icon = Icons.Rounded.AutoAwesome, iconSize = 16.dp
        )
    }
    AnimatedVisibility(
        visible = state.answering && state.answerStage.isNotEmpty(),
        enter = fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
        exit = fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            SmallWavyLoading(size = 18.dp)
            Text(state.answerStage, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(start = 6.dp))
        }
    }
    if (state.answerCitation.isNotEmpty()) {
        Text(state.answerCitation, style = MaterialTheme.typography.labelSmall, color = c.accent, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
    }
    AnimatedVisibility(
        visible = state.answerError.isNotEmpty(),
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
            Text(state.answerError, style = MaterialTheme.typography.bodySmall, color = c.danger, modifier = Modifier.padding(top = 4.dp))
            Text(t(R.string.profile_check_the_configuration_in_the_top), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 4.dp))
        }
    }
    AnimatedVisibility(
        visible = state.answer.isNotEmpty(),
        enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
            fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
        exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
            fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
    ) {
        Column {
            ProfileQaAnswerCard(
                answer = state.answer,
                answerSkills = state.answerSkills,
                feedbackDone = state.feedbackDone,
                feedbackText = state.feedbackText,
                onFeedback = { useful -> onAction(ProfileAction.GiveFeedback(useful)) }
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** 问答结果卡：云端生成的建议正文 + 技能说明 + 有用 / 没用反馈。 */
@Composable
private fun ProfileQaAnswerCard(
    answer: String,
    answerSkills: String,
    feedbackDone: Boolean,
    feedbackText: String,
    onFeedback: (Boolean) -> Unit
) {
    val c = flowColors()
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
                if (feedbackDone) t(R.string.profile_feedback_sent) else t(R.string.profile_useful), { onFeedback(true) },
                modifier = Modifier.weight(1f), height = 34.dp,
                bg = if (feedbackDone) c.bg else c.success, fg = if (feedbackDone) c.textHint else c.onSuccess,
                enabled = !feedbackDone,
                icon = Icons.Rounded.ThumbUp, iconSize = 14.dp
            )
            Spacer(Modifier.width(8.dp))
            FlowButton(
                t(R.string.profile_not_useful), { onFeedback(false) }, modifier = Modifier.weight(1f), height = 34.dp,
                bg = c.bg, fg = c.textSecondary, enabled = !feedbackDone,
                icon = Icons.Rounded.ThumbDown, iconSize = 14.dp
            )
        }
        if (feedbackText.isNotEmpty()) {
            Text(feedbackText, style = MaterialTheme.typography.labelSmall, color = c.success, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
    }
}

/** 两个弹窗：重置校准确认、端侧技能执行确认。 */
@Composable
private fun ProfileDialogs(
    state: ProfileUiState,
    draft: ProfileDraftState,
    onAction: (ProfileAction) -> Unit
) {
    if (draft.resetConfirm) {
        FlowDialog(
            title = t(R.string.profile_reset_calibration),
            message = t(R.string.profile_this_will_clear_the_learning_style),
            confirmText = t(R.string.profile_reset),
            onConfirm = {
                draft.resetConfirm = false
                onAction(ProfileAction.ResetProfile)
            },
            onDismiss = { draft.resetConfirm = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
    }

    if (state.pendingSkillConfirm.isNotEmpty()) {
        val combined = state.pendingSkillConfirm
        val title = combined.substringBefore("|")
        val skillName = combined.substringAfter("|")
        FlowDialog(
            title = t(R.string.profile_confirm_on_device_skill_execution),
            message = t(R.string.profile_skill_confirm_full, title, skillName),
            confirmText = t(R.string.profile_allow),
            dismissText = t(R.string.profile_deny),
            onConfirm = { onAction(ProfileAction.ResolveSkillConfirm(true)) },
            onDismiss = { onAction(ProfileAction.ResolveSkillConfirm(false)) }
        )
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun ProfileContentPreview() {
    MaterialTheme {
        ProfileContent(
            state = ProfileUiState(
                profile = LearnerProfile(
                    generatedAt = 1_767_000_000_000L,
                    sessionCount = 3,
                    noteCount = 42,
                    dimensions = listOf(
                        ProfileDimension(
                            key = ProfileDim.VARK,
                            label = "学习偏好",
                            slices = listOf(
                                ProfileSlice(label = "视觉", count = 6, ratio = 0.6),
                                ProfileSlice(label = "听觉", count = 4, ratio = 0.4)
                            ),
                            inferred = true,
                            evidence = "近 10 次采集中 6 次以图像 / 板书为主",
                            weight = 1.0
                        ),
                        ProfileDimension(
                            key = ProfileDim.COURSE,
                            label = "课程分布",
                            slices = listOf(ProfileSlice(label = "Android", count = 8, ratio = 1.0)),
                            inferred = false,
                            evidence = "按会话所属课程统计",
                            weight = 1.0
                        )
                    ),
                    varkOverride = "V",
                    sampleEnough = true,
                    summary = "样本充足，画像已按最近采集内容更新。",
                    confirmedNoteCount = 12,
                    materialCount = 5
                ),
                answer = "第 1 天：复盘 Row / Column 约束；第 2 天：练习 Modifier 顺序。",
                answerCitation = "依据：学习偏好、课程分布",
                answerSkills = "已调用端侧技能：edge_ocr",
                feedbackText = "",
                pendingSkillConfirm = ""
            ),
            draft = rememberProfileDraftState(),
            onAction = {},
            onSelectDimension = {},
            onToggleEvidence = {}
        )
    }
}
