@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.flownote.learning.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flownote.learning.model.ColorSchemeService
import com.flownote.learning.model.DataResetService
import com.flownote.learning.model.HapticService
import com.flownote.learning.model.I18nService
import com.flownote.learning.model.LANG_EN
import com.flownote.learning.model.LANG_ZH
import com.flownote.learning.model.ThemeModeService
import com.flownote.learning.model.normalizeLanguage
import com.flownote.learning.model.t
import kotlinx.coroutines.launch

private const val APP_VERSION = "1.7.0"

@Composable
fun TipsPanel() {
    val c = flowColors()
    val lang = AppState.language
    val steps = listOf(
        Triple("1", "采集", "在「采集」页选择或新建一个学习会话，标明课堂或课下，再拍照识别、语音转写或手写批注；内容自动存入当前会话的笔记。"),
        Triple("2", "放入资料库", "在「笔记」页逐条「放入资料库」；未入库笔记可先点「修正笔记」保存修正（不会自动入库），确认无误后再点击「放入资料库」。只有入库的笔记才参与画像并进入资料库，可随时撤销。"),
        Triple("3", "复习", "在「复习」页由已入库笔记生成知识点卡，需巩固/答错会生成错题卡；到达复习时间自动发送提醒；反馈会回流画像。"),
        Triple("4", "画像", "在「画像」页查看八维饼图；学习规划问答引用本机画像快照，可校准学习偏向。"),
        Triple("5", "资料与目标", "在「资料」页添加或导入资料、本地搜索并按画像整理（分类可改），设置定期目标生成个性化计划。"),
        Triple("6", "接入", "右上角菜单「设置」里的「在线大模型」填写服务地址、Key 与模型名即可使用云端能力；联网搜索默认用必应 RSS，可单独开关。")
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(t("快速上手"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))
        for ((no, title, desc) in steps) {
            Row(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier.size(24.dp).clip(MaterialTheme.shapes.small).background(c.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(no, style = MaterialTheme.typography.titleSmall, color = c.onPrimary)
                }
                Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(t(title), style = MaterialTheme.typography.bodyMedium, color = c.text)
                    Text(t(desc), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        Text(
            t("提示：识别结果来自端侧 AI，可能存在误差，请以确认后的内容为准；") +
                t("云端回答、疑点、整理结果与计划均为 AI 推断，界面已逐处标注来源，请自行判断。") +
                t("未接入云端时不会发起任何网络请求。"),
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPanel() {
    val c = flowColors()
    val context = LocalContext.current
    val toast = rememberToast()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    val lang = AppState.language
    val sessions = AppState.sessions
    val themeMode = AppState.themeMode
    val colorMode = AppState.colorMode
    val seedColor = AppState.seedColor
    val hapticEnabled = AppState.hapticEnabled

    var confirmClearAll by remember { mutableStateOf(false) }
    var confirmClearLearning by remember { mutableStateOf(false) }
    var languageDialog by remember { mutableStateOf<String?>(null) }
    var showColorPicker by remember { mutableStateOf(false) }

    val totalNotes = sessions.sumOf { it.notes.size }
    val correctedCount = sessions.sumOf { s -> s.notes.count { it.hasHistory() } }
    val doubtCount = sessions.sumOf { it.doubtCount() }

    fun chooseTheme(mode: String) {
        val normalized = ThemeModeService.parse(mode)
        val prev = AppState.themeMode
        AppState.updateThemeMode(normalized)
        AppState.scope.launch {
            val saved = ThemeModeService.save(normalized)
            if (!saved) {
                AppState.updateThemeMode(prev)
                toast(t("设置保存失败，请重试"))
            } else {
                AppState.refreshReviewWidget()
            }
        }
    }

    fun chooseLanguage(value: String) {
        val next = normalizeLanguage(value)
        if (next == AppState.language) return
        languageDialog = next
    }

    fun chooseHaptic(enabled: Boolean) {
        val prev = AppState.hapticEnabled
        if (prev == enabled) return
        AppState.updateHapticEnabled(enabled)
        // 打开时立刻给一次触感确认；关闭时调用会被 FlowHaptics 总开关拦截。
        if (enabled) haptics.toggle()
        AppState.scope.launch {
            val saved = HapticService.save(enabled)
            if (!saved) {
                AppState.updateHapticEnabled(prev)
                toast(t("设置保存失败，请重试"))
            }
        }
    }

    fun chooseColorMode(mode: String) {
        AppState.scope.launch {
            val saved = AppState.updateColorMode(mode)
            if (!saved) {
                toast(t("取色设置保存失败，请重试"))
                return@launch
            }
        }
    }

    fun chooseSeed(color: Int) {
        AppState.scope.launch {
            val saved = AppState.updateSeedColor(color)
            if (!saved) {
                toast(t("取色设置保存失败，请重试"))
                return@launch
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(t("设置"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))

        LlmSettingsPanel()

        FlowDivider(Modifier.padding(vertical = 16.dp))

        // 外观
        Text(t("外观"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 4.dp))
        Text(t("默认跟随系统，也可手动指定浅色或深色。"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 12.dp))
        FlowSegmented(
            options = listOf(
                t("跟随系统") to ThemeModeService.SYSTEM,
                t("浅色") to ThemeModeService.LIGHT,
                t("深色") to ThemeModeService.DARK
            ),
            selected = themeMode,
            onSelect = { chooseTheme(it) }
        )

        // Material You 取色方式：默认莫奈取色，可选自定义颜色
        Spacer(Modifier.height(16.dp))
        Text(t("取色方式"), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(bottom = 8.dp))
        FlowSegmented(
            options = listOf(
                t("莫奈取色") to ColorSchemeService.MODE_MONET,
                t("自定义颜色") to ColorSchemeService.MODE_CUSTOM
            ),
            selected = colorMode,
            onSelect = { chooseColorMode(it) }
        )
        Text(
            if (colorMode == ColorSchemeService.MODE_CUSTOM) t("从下方调色盘或色相/饱和度/亮度中选择主色")
            else t("默认跟随壁纸动态取色（Material You）"),
            style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 8.dp)
        )
        AnimatedVisibility(
            visible = colorMode == ColorSchemeService.MODE_CUSTOM,
            enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                fadeIn(animationSpec = motion.fastEffectsSpec()),
            exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                fadeOut(animationSpec = motion.fastEffectsSpec())
        ) {
            Column {
                Spacer(Modifier.height(10.dp))
                Text(t("预设颜色"), style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.fillMaxWidth())
                FlowRow(modifier = Modifier.fillMaxWidth().padding(top = 4.dp).selectableGroup()) {
                    for (preset in MATERIAL_PRESET_COLORS) {
                        val selected = (preset and 0xFFFFFF) == (seedColor and 0xFFFFFF)
                        val hex = ColorUtils.hexString(preset)
                        val interaction = remember { MutableInteractionSource() }
                        val borderWidth by animateDpAsState(
                            targetValue = if (selected) 3.dp else 1.dp,
                            animationSpec = motion.fastEffectsSpec(),
                            label = "presetBorder"
                        )
                        // 48dp 触控目标 + 32dp 色块，符合 M3 最小可点击目标要求，并提供单选/色值语义
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .pressScale(interaction, pressedScale = 0.88f)
                                .clip(CircleShape)
                                .selectable(
                                    selected = selected,
                                    interactionSource = interaction,
                                    indication = LocalIndication.current,
                                    role = Role.RadioButton
                                ) { haptics.tick(); chooseSeed(preset) }
                                .semantics { contentDescription = hex },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(preset))
                                    .border(
                                        borderWidth,
                                        if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                                        CircleShape
                                    )
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(seedColor))
                            .border(1.dp, c.divider, CircleShape)
                    )
                    Column(modifier = Modifier.padding(start = 10.dp).weight(1f)) {
                        Text(t("当前颜色"), style = MaterialTheme.typography.labelSmall, color = c.textHint)
                        Text(ColorUtils.hexString(seedColor), style = MaterialTheme.typography.bodyMedium, color = c.text)
                    }
                    FlowButton(
                        t("选择颜色"), { showColorPicker = true }, height = 34.dp,
                        bg = c.primaryLight, fg = c.onPrimaryLight, fontSize = 12
                    )
                }
            }
        }

        FlowDivider(Modifier.padding(vertical = 16.dp))

        // 触感反馈：上层统一控制 FlowHaptics 是否执行震动
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(t("触感反馈"), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(
                    t("点击按钮、切换开关、录音、手写与裁剪等操作时提供轻微震动（受系统触感反馈设置影响）"),
                    style = MaterialTheme.typography.labelSmall, color = c.textHint, modifier = Modifier.padding(top = 2.dp)
                )
            }
            FlowSwitch(hapticEnabled, { chooseHaptic(it) })
        }

        FlowDivider(Modifier.padding(vertical = 16.dp))

        // 语言
        Text(t("语言"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 4.dp))
        Text(t("选择界面显示语言，切换后需重启应用生效。"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 12.dp))
        FlowSegmented(
            options = listOf("简体中文" to LANG_ZH, "English" to LANG_EN),
            selected = lang,
            onSelect = { chooseLanguage(it) }
        )

        FlowDivider(Modifier.padding(vertical = 16.dp))

        // 使用统计
        Text(t("使用统计"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 8.dp))
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            SettingStat(t("会话"), sessions.size, Modifier.weight(1f))
            SettingStat(t("笔记"), totalNotes, Modifier.weight(1f))
            SettingStat(t("已修正"), correctedCount, Modifier.weight(1f))
            SettingStat(t("存疑"), doubtCount, Modifier.weight(1f))
        }

        FlowDivider(Modifier.padding(vertical = 16.dp))

        // 数据管理
        Text(t("数据管理"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 4.dp))
        Text(
            t("两档清除都只作用于本机，都需要二次确认。"),
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 12.dp)
        )
        FlowButton(
            t("清除所有信息"), { confirmClearAll = true }, modifier = Modifier.fillMaxWidth(), height = 42.dp,
            bg = c.danger, fg = c.onDanger, fontSize = 12
        )
        Text(
            t("清空本机全部数据：笔记与已确认入库记录、接力记录、复习进度、画像与快照、") +
                t("资料库、目标与计划、云端与检索配置。"),
            style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp)
        )
        FlowButton(
            t("删除笔记、接力与复习进度"), { confirmClearLearning = true }, modifier = Modifier.fillMaxWidth(), height = 42.dp,
            bg = c.card, fg = c.danger, borderColor = c.danger, fontSize = 12
        )
        Text(
            t("只删学习过程数据；资料库、目标与计划、画像校准、云端配置会保留。"),
            style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
        )
    }

    if (confirmClearAll) {
        FlowDialog(
            title = t("清除所有信息"),
            message = t("将清空本机全部数据：所有笔记与已确认入库记录、接力记录、复习进度、") +
                t("学习者画像与快照、资料库、目标与计划、云端大模型与检索配置及密钥。") +
                t("清除成功后程序会自动重启，是否继续？"),
            confirmText = t("确认清除"),
            onConfirm = {
                confirmClearAll = false
                AppState.scope.launch {
                    val ok = DataResetService.clearAllInformation(context)
                    if (ok) {
                        AppState.updateThemeMode(ThemeModeService.SYSTEM)
                        AppState.resetRuntimeState()
                        AppState.restartApp(context)
                    } else {
                        toast(t("清除失败，请稍后重试"))
                    }
                }
            },
            onDismiss = { confirmClearAll = false },
            dismissText = t("取消"),
            danger = true
        )
    }

    if (confirmClearLearning) {
        FlowDialog(
            title = t("删除笔记、接力与复习进度"),
            message = t("将删除本机所有笔记（含已确认入库记录）、接力记录与复习进度，不可恢复；") +
                t("资料库、目标与计划、画像校准、云端配置会保留。是否继续？"),
            confirmText = t("确认删除"),
            onConfirm = {
                confirmClearLearning = false
                AppState.scope.launch {
                    val ok = DataResetService.clearLearningData(context)
                    if (ok) {
                        AppState.resetRuntimeState()
                        toast(t("已删除笔记、接力与复习进度"))
                    } else {
                        toast(t("删除失败，请稍后重试"))
                    }
                }
            },
            onDismiss = { confirmClearLearning = false },
            dismissText = t("取消"),
            danger = true
        )
    }

    languageDialog?.let { next ->
        FlowDialog(
            title = t("需要重新启动应用"),
            message = t("切换语言需要重新启动应用才能生效，是否立即重启？"),
            confirmText = t("确定"),
            onConfirm = {
                languageDialog = null
                AppState.scope.launch {
                    val saved = I18nService.save(next)
                    if (!saved) {
                        toast(t("设置保存失败，请重试"))
                        return@launch
                    }
                    AppState.restartApp(context)
                }
            },
            onDismiss = { languageDialog = null },
            dismissText = t("取消")
        )
    }

    if (showColorPicker) {
        ColorPickerDialog(
            initialColor = seedColor,
            onConfirm = { color ->
                showColorPicker = false
                chooseSeed(color)
            },
            onDismiss = { showColorPicker = false }
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val c = flowColors()
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.width(80.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun SettingStat(label: String, value: Int, modifier: Modifier) {
    val c = flowColors()
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedNumber(value = value, style = MaterialTheme.typography.titleLarge, color = c.primary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp))
    }
}

private data class HelpTopic(val key: String, val title: String, val body: String)

@Composable
fun HelpPanel() {
    val c = flowColors()
    val lang = AppState.language
    val haptics = rememberFlowHaptics()
    var openKey by remember { mutableStateOf("") }
    val topics = listOf(
        HelpTopic(
            "capture", t("采集与识别"),
            t("开始采集前，先在「采集」页选择或新建一个学习会话，并标明是课堂还是课下。之后用拍照识别、相册选图、实时语音转写、录音、手写批注、导入文档或音视频等方式记录的内容，都会进入当前会话的笔记。") + "\n\n" +
                t("拍照识别、相册选图与手写批注三者互斥，同一时间只能进行其中一个；实时语音转写和录音互斥，且都会通过麦克风前台服务显示常驻通知，切到后台或打开系统相机/相册时仍可持续采集。实时语音转写使用系统本地语音识别（支持中文、英文），识别文字实时写入笔记；录音只保存完整音频并在笔记页显示播放/暂停与录音时长，保存后可点击「转写为文字」转为文字，优先调用在线大模型，不可用时尝试系统离线音频文件转写，仍不可用会提示先配置在线大模型。转写后音频文件会继续保留，可随时回放。") + "\n\n" +
                t("打开「采集后翻译」后，云端大模型会生成译文笔记。课下可以导入 PDF、Word、PPT 文档和音视频：文档由端侧解析文字，音视频内容转写需要云端大模型支持。未开启云端时不会发起请求，也不会生成假内容。")
        ),
        HelpTopic(
            "notes", t("笔记与确认入库"),
            t("每条笔记都会显示创建时间（精确到分钟）、来源、置信度、场景和核对状态。点击采集页的「最近采集」记录可以直接跳到笔记页对应位置；长按采集页的记录只会把它从最近采集列表移除，不会删除笔记。") + "\n\n" +
                t("在笔记页点「放入资料库」后，这条记录才会参与画像统计，并同步进入资料库；未入库的笔记可以先点「修正笔记」保存修正，修正不会自动入库，确认无误后再手动点击「放入资料库」。入库后可以随时撤销，修正历史会保留；已入库笔记可在资料库中编辑，正文变更会同步回笔记。") + "\n\n" +
                t("每条笔记都有「AI 优化笔记」按钮：会调用云端大模型润色文字、梳理条理，并在应用前让你预览和修改；应用后会作为一次修正保存并入库。开启联网搜索时，还会参考联网检索到的公开资料来帮助澄清术语。")
        ),
        HelpTopic(
            "relay", t("跨设备接力"),
            t("跨设备接力会打包当前会话的笔记，可以在任意两台安装了 FlowNote 的 Android 设备之间传递，不区分手机、平板或电脑。") + "\n\n" +
                t("支持 Wi-Fi 直连、同一 Wi-Fi 局域网、蓝牙、NFC 碰一碰或标签、系统分享，以及导出和导入 JSON 文件。接力包有 100KB 大小约束，超出时只传会话索引；图片、音频等媒体文件本体不会随接力包迁移。") + "\n\n" +
                t("接力记录会精确到分钟显示。长按某条接力记录可以只删除这条记录，不会影响已经接收或发送的数据；如果这次没有实际收到笔记内容，也不会写入最近记录。")
        ),
        HelpTopic(
            "review", t("复习与间隔重复"),
            t("知识点卡只由已确认或已修正入库的笔记按原子知识点生成（长笔记拆成多张），并按定义、过程、对比、挖空等类型出题；待确认或低置信度笔记不会直接变成错题卡。卡片下方的「查看答案」「需巩固」「已掌握」三个按钮可以帮你快速自测。") + "\n\n" +
                t("标记「已掌握」后会按 1 天、3 天、之后逐步拉长间隔来安排下次复习（上限 365 天）；标记「需巩固」会在 1 小时后再次出现，并把这处知识点记为错题卡。同一张卡短时间内重复评分不会重复推进排期。打开「只看今日到期」可以专注今天要复习的卡片；打开复习提醒后，到达复习时间会自动发送系统通知（也可手动立即发送），桌面小组件也会显示待复习数量。")
        ),
        HelpTopic(
            "profile", t("画像与规划问答"),
            t("画像由已确认入库的笔记、资料库里的资料和你的复习反馈在本机统计生成，不是云端推断。它包含学习偏向、课程分布、知识点、薄弱环节、掌握度、学习时段、课堂与课下分布和资料偏好八个维度，每个维度的「数据口径」会说明数据来源。") + "\n\n" +
                t("画像以快照形式保存在本机；和云端对话时只发送简短的画像摘要，不会上传原始笔记。样本少于 3 条时结果可能不够稳定，学习偏向也可以手动校准。")
        ),
        HelpTopic(
            "doubt", t("疑难发现"),
            t("在笔记页点「结合画像找疑点」，系统会结合你的画像找出这条笔记里可能容易混淆或出错的地方，并必须引用笔记原文中的原句，引用不上的结果会被丢弃。") + "\n\n" +
                t("开启联网搜索时，还会参考公开网页资料帮助判断。你采纳的疑点会把笔记标为待确认（待确认笔记需手动确认入库后才会生成知识点卡）；忽略或采纳都会让画像权重做相应调整。云端不可用时会自动改用本机规则分析，并如实标注来源。")
        ),
        HelpTopic(
            "material", t("资料整理"),
            t("资料库支持粘贴文字，也支持导入 PDF、Word、PPT、TXT、MD 文件并解析成文字。资料库顶部有本地搜索框，只搜索本机资料库里的内容，不会联网。") + "\n\n" +
                t("只有你手动添加或导入的资料，以及在笔记页确认入库的笔记，才会出现在资料库里；没入库的笔记不会出现在这里。在资料库里删除一条来自笔记的资料，等同于回到笔记页撤销入库：资料库记录会移除，笔记本身仍然保留。") + "\n\n" +
                t("点「一键分类资料」后，云端大模型会结合画像整理分类并核对每一条资料；云端不可用时会自动改用本机关键词聚簇和抽取式摘要。联网搜索默认使用必应 RSS，可以在设置里打开或关闭；需要时也可以打开自定义检索端点。所有分类结果都需要你确认后才会保存。")
        ),
        HelpTopic(
            "goal", t("目标与计划"),
            t("在「资料」页的「目标与计划」里可以添加定期目标，填写周期、科目、场景和每次可投入的时长。云端大模型会结合画像生成分「课堂内」和「课下」两部分的计划；云端不可用时会用本机排期算法根据到期复习、未确认笔记和新资料来安排。生成过的计划会保存在本机，可以随时回看。")
        ),
        HelpTopic(
            "llm", t("在线大模型与技能编排"),
            t("在「设置 → 在线大模型」里填写兼容 OpenAI 协议的服务地址、API Key 和模型名后即可使用云端能力，例如翻译、疑点分析、资料整理、目标计划、画像问答和笔记 AI 优化。总开关或单项功能关闭时不会发出对应的网络请求。") + "\n\n" +
                t("API Key 使用 Android 系统安全存储（Keystore）加密后保存在本机，不会写入明文；设置页会显示密钥是否已安全保存，随时可以清除。") + "\n\n" +
                t("画像问答支持端侧技能辅助：云端模型可以请求调用本机的文字识别、分词统计、朗读等能力，涉及实际动作时会先弹窗请你确认；模型不支持工具调用时会自动改回普通文本回答。")
        ),
        HelpTopic(
            "ai", t("AI 能力来源与数据说明"),
            t("端侧能力（优先在本机运行）：ML Kit 离线文字识别（端侧失败且已配置云端时会回退云端视觉识别并上传图片）、Android 系统语音识别与朗读、手写画板。Android 无内置中文 NLP，分词/实体抽取在已配置云端且对应功能开关开启时由云端完成并上传文本。识别结果可能有误差，请以你确认后的内容为准。") + "\n\n" +
                t("云端能力（需要你自己配置 API）：学习规划问答、疑点发现、资料整理、目标计划、外文摘要、翻译、语音文件转写和笔记优化。所有云端生成的内容都会在界面上标注「云端生成」。") + "\n\n" +
                t("联网搜索默认使用必应 RSS，也可以选择自定义检索端点；关闭联网搜索后不会发起任何联网检索请求。会话、笔记、修正历史、接力记录、复习进度、画像快照、资料库和目标计划都保存在本机。") + "\n\n" +
                t("「设置」中的数据清除都只作用于本机并需要二次确认：「清除所有信息」会清空全部本机数据；「删除笔记、接力与复习进度」只删除学习过程数据，保留资料库、目标计划、画像校准和配置。")
        )
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(t("功能说明"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))
        Column(modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(c.card)) {
            for ((index, item) in topics.withIndex()) {
                val open = openKey == item.key
                val rotation by animateFloatAsState(
                    targetValue = if (open) 180f else 0f,
                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                    label = "helpArrow"
                )
                val rowInteraction = remember { MutableInteractionSource() }
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScale(rowInteraction, pressedScale = 0.98f)
                            .heightIn(min = 56.dp)
                            .clickable(
                                interactionSource = rowInteraction,
                                indication = LocalIndication.current,
                                role = Role.Button,
                                onClickLabel = if (open) t("收起") else t("展开")
                            ) {
                                haptics.tick()
                                openKey = if (openKey == item.key) "" else item.key
                            }
                            .semantics { stateDescription = if (open) t("已展开") else t("已折叠") }
                            .padding(horizontal = 16.dp)
                    ) {
                        Text(item.title, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
                        Icon(
                            imageVector = Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = c.textHint,
                            modifier = Modifier.size(20.dp).rotate(rotation)
                        )
                    }
                    AnimatedVisibility(
                        visible = open,
                        enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                            fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                        exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                            fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
                    ) {
                        Text(
                            item.body, style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                        )
                    }
                    if (index < topics.size - 1) FlowDivider(Modifier.padding(start = 16.dp))
                }
            }
        }
    }
}

@Composable
fun AboutPanel() {
    val c = flowColors()
    val lang = AppState.language
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(t("关于"), style = MaterialTheme.typography.titleMedium, color = c.text, modifier = Modifier.padding(bottom = 12.dp))
        Text(t("接力式 AI 学习流"), style = MaterialTheme.typography.titleLarge, color = c.primary)
        Text(t("FlowNote · 让学习跨设备不中断"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
        AboutRow(t("版本"), APP_VERSION)
        AboutRow(
            t("核心能力"),
            t("OCR / 语音 / 朗读 / 手写批注、跨设备接力、八维画像与饼图（本机快照）、确认入库数据库、资料整理与目标计划、课堂/课下场景、云端大模型规划问答与疑点发现")
        )
        FlowDivider(Modifier.padding(vertical = 16.dp))
        Text(
            t("第二十届全国大学生软件创新大赛作品，赛题一：AI 赋能学习生产力——面向移动终端的场景创新"),
            style = MaterialTheme.typography.bodySmall, color = c.textHint, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
    }
}

@Composable
private fun AboutRow(label: String, value: String) {
    val c = flowColors()
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.width(80.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.weight(1f))
    }
}
