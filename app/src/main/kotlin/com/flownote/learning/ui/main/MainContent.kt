package com.flownote.learning.ui.main

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.flownote.learning.R
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.t
import com.flownote.learning.ui.AboutPanel
import com.flownote.learning.ui.BottomSheetBox
import com.flownote.learning.ui.CaptureFabMenu
import com.flownote.learning.ui.FlowIconButton
import com.flownote.learning.ui.FlowTextField
import com.flownote.learning.ui.FullScreenImagePreview
import com.flownote.learning.ui.HelpPanel
import com.flownote.learning.ui.InfoDialog
import com.flownote.learning.ui.capture.CaptureFabBridge
import com.flownote.learning.ui.capture.CaptureScreen
import com.flownote.learning.ui.LibraryScreen
import com.flownote.learning.ui.LocalScreenBottomPadding
import com.flownote.learning.ui.LocalScreenTopPadding
import com.flownote.learning.ui.LocalSharedTransitionScope
import com.flownote.learning.ui.SnackbarManager
import com.flownote.learning.ui.TipsPanel
import com.flownote.learning.ui.flowColors
import com.flownote.learning.ui.isDarkFlow
import com.flownote.learning.ui.notes.NotesScreen
import com.flownote.learning.ui.profile.ProfileScreen
import com.flownote.learning.ui.relay.RelayScreen
import com.flownote.learning.ui.review.ReviewScreen
import com.flownote.learning.ui.settings.SettingsScreen
import com.flownote.learning.vm.PendingRelayImport
import kotlinx.coroutines.CancellationException

private val PAGE_TITLE_RES = listOf(
    R.string.main_learning_capture,
    R.string.main_structured_notes,
    R.string.main_materials_goals,
    R.string.main_review_loop,
    R.string.main_learner_profile,
    R.string.apppanels_cross_device_relay
)
private val TAB_LABEL_RES = listOf(
    R.string.capture_capture,
    R.string.apppanels_notes,
    R.string.main_materials,
    R.string.review_review,
    R.string.main_profile
)

/**
 * 主界面无状态内容：只接收 [MainUiState]、草稿态容器与回调。
 *
 * 不持有视图模型引用、不调存储 / 服务、不起业务协程；所有可变输入都来自参数。
 * 草稿态（菜单 / FAB / 侧栏开关、接力弹窗输入）由 [MainDraftState] 传入，这里只读值并回写。
 *
 * 各子屏入口（采集 / 笔记 / 资料 / 复习 / 画像 / 接力 / 设置 / 入门 / 帮助 / 关于）
 * 全部原样保留在这里调用，位置与原实现一致。
 */
@Composable
fun MainContent(
    state: MainUiState,
    draft: MainDraftState,
    onAction: (MainAction) -> Unit,
    onTick: () -> Unit
) {
    val view = LocalView.current
    val dark = isDarkFlow()
    val fabBridge = remember { CaptureFabBridge() }
    var relayBackProgress by remember { mutableFloatStateOf(0f) }
    var lastPreviewUri by remember { mutableStateOf("") }
    val previewUri = state.previewImageUri
    LaunchedEffect(previewUri) {
        if (previewUri.isNotEmpty()) lastPreviewUri = previewUri
    }
    val shownPreviewUri = if (previewUri.isNotEmpty()) previewUri else lastPreviewUri
    val motion = MaterialTheme.motionScheme
    val fadeSpec = motion.fastEffectsSpec<Float>()
    val showRelay = state.showRelay
    val currentPage = if (showRelay) 5 else state.currentTab
    val selectTab: (Int) -> Unit = { index -> onAction(MainAction.SelectTab(index)) }

    // 预测性返回：接力页随返回手势进度缩放/右移并淡出，取消手势则回弹。
    PredictiveBackHandler(enabled = showRelay && previewUri.isEmpty()) { progress ->
        try {
            progress.collect { event ->
                relayBackProgress = event.progress
            }
            relayBackProgress = 0f
            onAction(MainAction.CloseRelay)
        } catch (e: CancellationException) {
            relayBackProgress = 0f
            throw e
        }
    }

    // 快捷采集 FAB 返回键优先收起菜单；离开采集页时自动收起。
    BackHandler(enabled = draft.captureFabOpen) { draft.captureFabOpen = false }

    // 全屏图片预览打开时，系统返回键只关闭预览并回到打开前的页面，不退出应用。
    BackHandler(enabled = previewUri.isNotEmpty()) { onAction(MainAction.ClosePreview) }

    LaunchedEffect(currentPage) {
        if (currentPage != 0) draft.captureFabOpen = false
    }

    LaunchedEffect(dark) {
        try {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
        } catch (e: Exception) {
            FlowLog.w("MainScreen", "swallowed exception", e)
        }

    }

    LaunchedEffect(state.capturePageRequest) {
        if (state.capturePageRequest > 0) {
            // 桌面小组件点击：显式跳转到采集页（Tab 0），并关闭接力浮层、菜单与面板
            draft.panelType = null
            draft.menuOpen = false
            onAction(MainAction.ConsumeCapturePageRequest)
        }
    }

    // Snackbar 展示与界面生命周期绑定：组合期内收集最新消息，避免全局常驻协程。
    LaunchedEffect(Unit) {
        SnackbarManager.messages.collect { message ->
            if (SnackbarManager.hostState.currentSnackbarData?.visuals?.message == message) return@collect
            SnackbarManager.hostState.currentSnackbarData?.dismiss()
            SnackbarManager.hostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        val sharedScope = this
        CompositionLocalProvider(LocalSharedTransitionScope provides sharedScope) {
            Box(modifier = Modifier.fillMaxSize()) {
                MainScaffold(
                    currentPage = currentPage,
                    showRelay = showRelay,
                    draft = draft,
                    fabBridge = fabBridge,
                    relayBackProgress = { relayBackProgress },
                    onTick = onTick,
                    onAction = onAction,
                    selectTab = selectTab
                )

                // 图片全屏预览：与 NoteCard 缩略图共享元素（sharedElement）+ 淡入淡出。
                AnimatedVisibility(
                    visible = previewUri.isNotEmpty(),
                    modifier = Modifier.fillMaxSize(),
                    enter = fadeIn(animationSpec = fadeSpec),
                    exit = fadeOut(animationSpec = fadeSpec)
                ) {
                    FullScreenImagePreview(
                        uri = shownPreviewUri,
                        onClose = { onAction(MainAction.ClosePreview) },
                        sharedTransitionScope = sharedScope,
                        animatedVisibilityScope = this@AnimatedVisibility
                    )
                }
            }
        }
    }

    draft.panelType?.let { type ->
        MainSidePanel(type = type, onDismiss = { draft.panelType = null })
    }

    if (state.storageUnavailable && !state.storageWarningDismissed) {
        InfoDialog(
            title = t(R.string.storage_unavailable_title),
            message = t(R.string.storage_unavailable_message),
            buttonText = t(R.string.components_got_it),
            onDismiss = { onAction(MainAction.DismissStorageWarning) }
        )
    }

    val pending = state.pendingRelayImport
    if (pending != null) {
        RelayConfirmDialog(
            pending = pending,
            sourceLabel = state.pendingRelaySourceLabel,
            draft = draft,
            onConfirm = { code -> onAction(MainAction.ConfirmRelayImport(code)) },
            onDismiss = { onAction(MainAction.DismissRelayImport) }
        )
    }
}

/**
 * 主界面骨架：顶栏 / 底部导航 / 快捷采集 FAB / 页签内容。
 *
 * 顶栏折叠滚动行为在这里创建（原实现在 MainScreen 顶层创建，等价）。
 */
@Composable
private fun MainScaffold(
    currentPage: Int,
    showRelay: Boolean,
    draft: MainDraftState,
    fabBridge: CaptureFabBridge,
    relayBackProgress: () -> Float,
    onTick: () -> Unit,
    onAction: (MainAction) -> Unit,
    selectTab: (Int) -> Unit
) {
    val c = flowColors()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = c.bg,
        contentColor = c.text,
        snackbarHost = { SnackbarHost(SnackbarManager.hostState) },
        floatingActionButton = {
            // 仅采集页显示快捷采集悬浮菜单；交给 Scaffold 槽位自动避让底部导航栏与 Snackbar。
            if (!showRelay && currentPage == 0 && fabBridge.registered) {
                CaptureFabMenu(
                    expanded = draft.captureFabOpen,
                    onExpandedChange = { draft.captureFabOpen = it },
                    voiceActive = fabBridge.voiceActive,
                    realtimeActive = fabBridge.realtimeActive,
                    recordingActive = fabBridge.recordingActive,
                    onCamera = { fabBridge.onCamera() },
                    onGallery = { fabBridge.onGallery() },
                    onRealtime = { fabBridge.onRealtime() },
                    onRecord = { fabBridge.onRecord() },
                    onHandwriting = { fabBridge.onHandwriting() }
                )
            }
        },
        topBar = {
            MediumFlexibleTopAppBar(
                title = { MainTopBarTitle(currentPage = currentPage) },
                navigationIcon = {
                    if (showRelay) {
                        FlowIconButton(onClick = { onTick(); onAction(MainAction.CloseRelay) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = t(R.string.main_back),
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                },
                actions = {
                    MainTopBarActions(
                        showRelay = showRelay,
                        menuOpen = draft.menuOpen,
                        onOpenRelay = { onTick(); onAction(MainAction.OpenRelay) },
                        onOpenMenu = { onTick(); draft.menuOpen = true },
                        onDismissMenu = { draft.menuOpen = false },
                        onPickPanel = { type ->
                            draft.menuOpen = false
                            draft.panelType = type
                        }
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = c.bg,
                    scrolledContainerColor = c.bg
                ),
                scrollBehavior = scrollBehavior
            )
        },
        bottomBar = {
            MainBottomBar(currentPage = currentPage, onTick = onTick, onSelectTab = selectTab)
        }
    ) { innerPadding ->
        MainPageHost(
            page = currentPage,
            innerPadding = innerPadding,
            fabBridge = fabBridge,
            relayBackProgress = relayBackProgress,
            onGoNotes = { selectTab(1) },
            onGoLibrary = { selectTab(2) },
            onGoReview = { selectTab(3) }
        )
    }
}

/** 顶栏标题：按当前页切换，带上下滑动 + 淡入淡出。 */
@Composable
private fun MainTopBarTitle(currentPage: Int) {
    val motion = MaterialTheme.motionScheme
    val fadeSpec = motion.fastEffectsSpec<Float>()
    AnimatedContent(
        targetState = currentPage,
        transitionSpec = {
            val up = targetState > initialState
            (slideInVertically(animationSpec = motion.defaultSpatialSpec<IntOffset>()) { h -> if (up) h / 2 else -h / 2 } +
                fadeIn(animationSpec = fadeSpec))
                .togetherWith(
                    slideOutVertically(animationSpec = motion.fastSpatialSpec<IntOffset>()) { h -> if (up) -h / 2 else h / 2 } +
                        fadeOut(animationSpec = fadeSpec)
                )
        },
        contentAlignment = Alignment.CenterStart,
        label = "topBarTitle"
    ) { page ->
        Text(
            t(PAGE_TITLE_RES[page]),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 顶栏操作区：接力入口（接力页打开时隐藏）+ 更多菜单。 */
@Composable
private fun MainTopBarActions(
    showRelay: Boolean,
    menuOpen: Boolean,
    onOpenRelay: () -> Unit,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onPickPanel: (String) -> Unit
) {
    if (!showRelay) {
        FlowIconButton(onClick = onOpenRelay) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = t(R.string.apppanels_cross_device_relay),
                modifier = Modifier.size(24.dp)
            )
        }
    }
    Box(modifier = Modifier.padding(end = 4.dp)) {
        FlowIconButton(onClick = onOpenMenu) {
            Icon(
                imageVector = Icons.Rounded.Menu,
                contentDescription = t(R.string.main_more_menu),
                modifier = Modifier.size(24.dp)
            )
        }
        DropdownMenuPopup(
            expanded = menuOpen,
            onDismissRequest = onDismissMenu
        ) {
            val items = listOf(
                Triple("settings", t(R.string.apppanels_settings), Icons.Rounded.Settings),
                Triple("tips", t(R.string.apppanels_getting_started), Icons.Rounded.Lightbulb),
                Triple("help", t(R.string.apppanels_features), Icons.Rounded.Info),
                Triple("about", t(R.string.apppanels_about), Icons.AutoMirrored.Rounded.HelpOutline)
            )
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                for ((index, item) in items.withIndex()) {
                    val (type, label, icon) = item
                    DropdownMenuItem(
                        onClick = { onPickPanel(type) },
                        text = { Text(label) },
                        shape = MenuDefaults.itemShape(index, items.size).shape,
                        leadingIcon = { Icon(icon, contentDescription = null) }
                    )
                }
            }
        }
    }
}

/**
 * 底部导航：五个页签。
 *
 * M3E ShortNavigationBar：带弹性指示器与新版图标/标签过渡。
 * 注意：不要给 ShortNavigationBar 传 fillMaxWidth()——Surface 会把最小宽度约束传给内部 Layout，
 * 导致每个 item 被 constrain 成整屏宽度，只能看到第一个 Tab。Scaffold 的松散约束已足够让它铺满宽度。
 */
@Composable
private fun MainBottomBar(
    currentPage: Int,
    onTick: () -> Unit,
    onSelectTab: (Int) -> Unit
) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme
    val fadeSpec = motion.fastEffectsSpec<Float>()
    ShortNavigationBar(containerColor = c.bg) {
        for (index in 0 until 5) {
            val selected = currentPage == index
            val icon: ImageVector = when (index) {
                0 -> if (selected) Icons.Filled.CameraAlt else Icons.Outlined.CameraAlt
                1 -> if (selected) Icons.Filled.Description else Icons.Outlined.Description
                2 -> if (selected) Icons.Filled.Folder else Icons.Outlined.Folder
                3 -> if (selected) Icons.Filled.Star else Icons.Outlined.Star
                else -> if (selected) Icons.Filled.Person else Icons.Outlined.Person
            }
            ShortNavigationBarItem(
                selected = selected,
                onClick = {
                    if (!selected) onTick()
                    onSelectTab(index)
                },
                icon = {
                    AnimatedContent(
                        targetState = icon,
                        transitionSpec = {
                            (fadeIn(animationSpec = fadeSpec) +
                                scaleIn(animationSpec = motion.fastSpatialSpec<Float>(), initialScale = 0.6f))
                                .togetherWith(
                                    fadeOut(animationSpec = fadeSpec) +
                                        scaleOut(animationSpec = motion.fastSpatialSpec<Float>(), targetScale = 0.6f)
                                )
                        },
                        label = "navIcon"
                    ) { vec ->
                        Icon(
                            imageVector = vec,
                            contentDescription = t(TAB_LABEL_RES[index])
                        )
                    }
                },
                label = { Text(t(TAB_LABEL_RES[index]), maxLines = 1) }
            )
        }
    }
}

/**
 * 页签内容宿主：注入页面上下留白（顶栏 / 底部导航 / 键盘）并做页签切换动画。
 *
 * [relayBackProgress] 以 lambda 传入：读取必须发生在 graphicsLayer 的绘制阶段，
 * 否则预测性返回手势的每一帧都会触发整页重组（与原实现一致）。
 */
@Composable
private fun MainPageHost(
    page: Int,
    innerPadding: PaddingValues,
    fabBridge: CaptureFabBridge,
    relayBackProgress: () -> Float,
    onGoNotes: () -> Unit,
    onGoLibrary: () -> Unit,
    onGoReview: () -> Unit
) {
    val motion = MaterialTheme.motionScheme
    val fadeSpec = motion.fastEffectsSpec<Float>()
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    // 键盘动画期间 insets 每帧变化：用 derivedStateOf 仅在可见性真正翻转时通知重组。
    val imeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }
    // innerPadding 的顶部会随顶栏折叠每帧变化：底部值只在真正变化时才需要通知重组；
    // 顶部偏移交给布局阶段的 topAppBarContentInset，避免整页组合与滚动内容重排。
    val bottomInset = innerPadding.calculateBottomPadding()
    CompositionLocalProvider(
        LocalScreenTopPadding provides 12.dp,
        // 键盘弹出时只避让页面内容，底部导航栏留在键盘下方，不随 IME 抬起。
        LocalScreenBottomPadding provides if (imeVisible) 12.dp else bottomInset + 12.dp
    ) {
        Box(modifier = Modifier.fillMaxSize().imePadding()) {
            AnimatedContent(
                targetState = page,
                modifier = Modifier.fillMaxSize().topAppBarContentInset(innerPadding),
                transitionSpec = {
                    // M3E fade-through：缩放 + 淡入淡出 + 轻微方向位移，空间曲线使用 expressive 弹簧。
                    val forward = targetState > initialState
                    val spatial = motion.defaultSpatialSpec<Float>()
                    val spatialOffset = motion.defaultSpatialSpec<IntOffset>()
                    (fadeIn(animationSpec = fadeSpec) +
                        scaleIn(animationSpec = spatial, initialScale = 0.94f) +
                        slideInHorizontally(animationSpec = spatialOffset) { fullWidth ->
                            if (forward) fullWidth / 10 else -fullWidth / 10
                        })
                        .togetherWith(
                            fadeOut(animationSpec = fadeSpec) +
                                scaleOut(animationSpec = motion.fastSpatialSpec<Float>(), targetScale = 0.96f) +
                                slideOutHorizontally(animationSpec = motion.fastSpatialSpec<IntOffset>()) { fullWidth ->
                                    if (forward) -fullWidth / 14 else fullWidth / 14
                                }
                        )
                },
                label = "pageContent"
            ) { target ->
                MainPageContent(
                    page = target,
                    fabBridge = fabBridge,
                    relayBackProgress = relayBackProgress,
                    onGoNotes = onGoNotes,
                    onGoLibrary = onGoLibrary,
                    onGoReview = onGoReview
                )
            }
        }
    }
}

/** 页签内容：各子屏入口按页签分发（接力页带预测性返回手势的缩放 / 位移 / 淡出）。 */
@Composable
private fun MainPageContent(
    page: Int,
    fabBridge: CaptureFabBridge,
    relayBackProgress: () -> Float,
    onGoNotes: () -> Unit,
    onGoLibrary: () -> Unit,
    onGoReview: () -> Unit
) {
    when (page) {
        0 -> CaptureScreen(onGoNotes = onGoNotes, fabBridge = fabBridge)
        1 -> NotesScreen(onGoLibrary = onGoLibrary)
        2 -> LibraryScreen()
        3 -> ReviewScreen(onGoNotes = onGoNotes)
        4 -> ProfileScreen()
        else -> Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val progress = relayBackProgress()
                    alpha = 1f - 0.35f * progress
                    translationX = size.width * 0.18f * progress
                    scaleX = 1f - 0.06f * progress
                    scaleY = 1f - 0.06f * progress
                }
        ) {
            RelayScreen(onGoReview = onGoReview)
        }
    }
}

/** 更多菜单打开的侧栏面板：设置 / 入门 / 帮助 / 关于。 */
@Composable
private fun MainSidePanel(type: String, onDismiss: () -> Unit) {
    BottomSheetBox(onDismiss = onDismiss) {
        val panelHeight = when (type) {
            "about" -> 0.52f
            "tips" -> 0.72f
            else -> 0.92f
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(panelHeight)
        ) {
            when (type) {
                "settings" -> SettingsScreen()
                "tips" -> TipsPanel()
                "help" -> HelpPanel()
                else -> AboutPanel()
            }
        }
    }
}

/**
 * 接力待确认弹窗：来源 / 会话信息 + 配对码输入。
 *
 * 输入与错误提示来自 [MainDraftState]（绑定在 [pending] 上，包换新时整体作废）；
 * 确认与取消都只发 Action，解封 / 验签 / 合并与结果分支全部在 ViewModel 里按原实现执行。
 */
@Composable
private fun RelayConfirmDialog(
    pending: PendingRelayImport,
    sourceLabel: String,
    draft: MainDraftState,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val code = draft.relayCode(pending)
    val codeError = draft.relayCodeError(pending)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(R.string.main_relay_package_received), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column {
                Text(
                    if (pending.encrypted) {
                        // 传输通道投递的是密文信封，解封前拿不到会话标题与笔记数，只提示来源与所需操作
                        t(R.string.main_encrypted_relay_package_received_hint, sourceLabel)
                    } else {
                        t(
                            R.string.main_source_session_notes_import_and_merge,
                            sourceLabel,
                            pending.sessionTitle.ifEmpty { t(R.string.main_untitled_session) },
                            pending.noteCount.toString()
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(12.dp))
                FlowTextField(
                    value = code,
                    onValueChange = { next -> draft.setRelayCode(pending, next) },
                    placeholder = t(R.string.relaypairing_enter_code_hint),
                    keyboardType = KeyboardType.Number
                )
                if (codeError.isNotEmpty()) {
                    Text(
                        codeError,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(code) },
                enabled = code.length == 6,
                shapes = ButtonDefaults.shapes()
            ) {
                Text(t(R.string.main_import))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(t(R.string.apppanels_cancel))
            }
        }
    )
}

/**
 * 在布局阶段读取 Scaffold 的顶部内边距，使顶栏折叠动画只触发局部布局与重新放置，
 * 不在组合阶段改变页面内边距，避免每帧整页重组和滚动内容重排。
 */
private fun Modifier.topAppBarContentInset(paddingValues: PaddingValues): Modifier =
    layout { measurable, constraints ->
        val top = paddingValues.calculateTopPadding().roundToPx()
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val contentHeight = (height - top).coerceAtLeast(0)
        val placeable = measurable.measure(Constraints.fixed(width, contentHeight))
        layout(width, height) {
            placeable.place(0, top)
        }
    }

/**
 * 主界面预览（假 UiState）。
 *
 * 风险提示：各子屏入口自带 viewModel() 与 t()，Android Studio 的预览进程里没有 ViewModelStoreOwner，
 * I18nService 也可能抛 IllegalStateException——预览运行时会失败（编译不受影响）。
 * 按约定不为此改 model/、也不在 ui 里注入多语言测试后门。
 */
@Preview(showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun MainContentPreview() {
    MaterialTheme {
        MainContent(
            state = MainUiState(
                currentTab = 0,
                showRelay = false,
                previewImageUri = "",
                capturePageRequest = 0,
                pendingRelayImport = null,
                pendingRelaySourceLabel = "",
                storageUnavailable = false,
                storageWarningDismissed = true
            ),
            draft = MainDraftState(),
            onAction = {},
            onTick = {}
        )
    }
}
