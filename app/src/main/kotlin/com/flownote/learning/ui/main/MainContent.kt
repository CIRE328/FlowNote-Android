package com.flownote.learning.ui.main

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.flownote.learning.R
import com.flownote.learning.model.FlowLog
import com.flownote.learning.model.t
import com.flownote.learning.ui.AboutPanel
import com.flownote.learning.ui.CaptureFabMenu
import com.flownote.learning.ui.FlowDialog
import com.flownote.learning.ui.FlowIconButton
import com.flownote.learning.ui.FlowTextField
import com.flownote.learning.ui.FullScreenImagePreview
import com.flownote.learning.ui.HelpPanel
import com.flownote.learning.ui.InfoDialog
import com.flownote.learning.ui.capture.CaptureFabBridge
import com.flownote.learning.ui.capture.CaptureScreen
import com.flownote.learning.ui.capture.HandwritingScreen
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
    R.string.apppanels_cross_device_relay,
    R.string.apppanels_settings,
    R.string.apppanels_getting_started,
    R.string.apppanels_features,
    R.string.apppanels_about,
    R.string.capture_handwritten_notes
)
private val TAB_LABEL_RES = listOf(
    R.string.capture_capture,
    R.string.apppanels_notes,
    R.string.main_materials,
    R.string.review_review,
    R.string.main_profile
)

/** 更多菜单二级页的页号（接力页为 5，这里为 6~9）；key 与 [MainDraftState.panelType] 一致。 */
private fun panelPage(type: String): Int = when (type) {
    "settings" -> 6
    "tips" -> 7
    "help" -> 8
    else -> 9
}

/**
 * 主界面无状态内容：只接收 [MainUiState]、草稿态容器与回调。
 *
 * 不持有视图模型引用、不调存储 / 服务、不起业务协程；所有可变输入都来自参数。
 * 草稿态（菜单 / FAB / 二级页开关、接力弹窗输入）由 [MainDraftState] 传入，这里只读值并回写。
 *
 * 各子屏入口（采集 / 笔记 / 资料 / 复习 / 画像 / 接力 / 设置 / 入门 / 功能说明 / 关于）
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
    var secondaryBackProgress by remember { mutableFloatStateOf(0f) }
    var lastPreviewUri by remember { mutableStateOf("") }
    val previewUri = state.previewImageUri
    LaunchedEffect(previewUri) {
        if (previewUri.isNotEmpty()) lastPreviewUri = previewUri
    }
    val shownPreviewUri = if (previewUri.isNotEmpty()) previewUri else lastPreviewUri
    val motion = MaterialTheme.motionScheme
    val fadeSpec = motion.fastEffectsSpec<Float>()
    val showRelay = state.showRelay
    val panelPageIndex = draft.panelType?.let(::panelPage)
    val secondaryPage = when {
        showRelay -> 5
        panelPageIndex != null -> panelPageIndex
        draft.showHandwriting -> 10
        else -> null
    }
    val currentPage = secondaryPage ?: state.currentTab
    var confirmAbandonHandwriting by remember { mutableStateOf(false) }
    val dismissHandwriting: () -> Unit = {
        draft.showHandwriting = false
        draft.handwritingHasInk = false
        confirmAbandonHandwriting = false
    }
    val closeSecondary: () -> Unit = {
        when {
            secondaryPage == 10 && draft.handwritingHasInk -> confirmAbandonHandwriting = true
            secondaryPage == 10 -> dismissHandwriting()
            showRelay -> onAction(MainAction.CloseRelay)
            else -> draft.panelType = null
        }
    }
    val selectTab: (Int) -> Unit = { index -> onAction(MainAction.SelectTab(index)) }

    // 预测性返回：任意二级页（接力页、四个菜单页与手写页）随返回手势进度缩放/右移并淡出，取消手势则回弹。
    // 手写页有笔迹时不做预测性返回动画，改为通过普通返回手势弹出放弃确认框。
    PredictiveBackHandler(
        enabled = secondaryPage != null && previewUri.isEmpty() &&
            !(secondaryPage == 10 && draft.handwritingHasInk)
    ) { progress ->
        try {
            progress.collect { event ->
                secondaryBackProgress = event.progress
            }
            secondaryBackProgress = 0f
            closeSecondary()
        } catch (e: CancellationException) {
            secondaryBackProgress = 0f
            throw e
        }
    }

    BackHandler(enabled = secondaryPage == 10 && draft.handwritingHasInk && previewUri.isEmpty()) {
        confirmAbandonHandwriting = true
    }

    LaunchedEffect(draft.showHandwriting) {
        if (!draft.showHandwriting) {
            draft.handwritingHasInk = false
            confirmAbandonHandwriting = false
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
            // 桌面小组件点击：显式跳转到采集页（Tab 0），并关闭接力页、菜单页、手写页与更多菜单
            draft.panelType = null
            draft.menuOpen = false
            draft.showHandwriting = false
            draft.handwritingHasInk = false
            confirmAbandonHandwriting = false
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
                    secondaryPage = secondaryPage,
                    draft = draft,
                    fabBridge = fabBridge,
                    secondaryBackProgress = { secondaryBackProgress },
                    onTick = onTick,
                    onAction = onAction,
                    onCloseSecondary = closeSecondary,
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

    if (confirmAbandonHandwriting) {
        FlowDialog(
            title = t(R.string.llmsettings_not_saved_yet),
            message = t(R.string.handwriting_this_will_clear_all_handwriting_clear),
            confirmText = t(R.string.apppanels_ok),
            onConfirm = { dismissHandwriting() },
            onDismiss = { confirmAbandonHandwriting = false },
            dismissText = t(R.string.apppanels_cancel),
            danger = true
        )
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
    secondaryPage: Int?,
    draft: MainDraftState,
    fabBridge: CaptureFabBridge,
    secondaryBackProgress: () -> Float,
    onTick: () -> Unit,
    onAction: (MainAction) -> Unit,
    onCloseSecondary: () -> Unit,
    selectTab: (Int) -> Unit
) {
    val c = flowColors()
    val motion = MaterialTheme.motionScheme
    val barFadeSpec = motion.fastEffectsSpec<Float>()
    val barSlideSpec = motion.fastSpatialSpec<IntOffset>()
    val barVisible = secondaryPage == null
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    // 主页面保留可折叠顶栏；二级页刻意不挂滚动折叠行为，让返回按钮与标题固定在上方标题栏。
    val topBarScrollBehavior = if (secondaryPage == null) scrollBehavior else null
    Scaffold(
        modifier = Modifier.fillMaxSize().then(
            if (topBarScrollBehavior == null) Modifier
            else Modifier.nestedScroll(topBarScrollBehavior.nestedScrollConnection)
        ),
        containerColor = c.bg,
        contentColor = c.text,
        snackbarHost = { SnackbarHost(SnackbarManager.hostState) },
        floatingActionButton = {
            // 仅一级采集页显示快捷采集悬浮菜单；交给 Scaffold 槽位自动避让底部导航栏与 Snackbar。
            if (secondaryPage == null && currentPage == 0 && fabBridge.registered) {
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
            val topBarColors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                navigationIconContentColor = c.textSecondary,
                actionIconContentColor = c.textSecondary
            )
            // 主页面与二级页两套顶栏用 AnimatedContent 过渡，避免切换时顶栏按钮与标题瞬间消失/出现。
            AnimatedContent(
                targetState = secondaryPage != null,
                transitionSpec = {
                    (fadeIn(animationSpec = motion.fastEffectsSpec<Float>()) +
                        expandVertically(
                            animationSpec = motion.fastSpatialSpec<IntSize>(),
                            expandFrom = Alignment.Top,
                            clip = false
                        ))
                        .togetherWith(
                            fadeOut(animationSpec = motion.fastEffectsSpec<Float>()) +
                                shrinkVertically(
                                    animationSpec = motion.fastSpatialSpec<IntSize>(),
                                    shrinkTowards = Alignment.Top,
                                    clip = false
                                )
                        )
                },
                label = "topBar"
            ) { isSecondary ->
                if (isSecondary) {
                    // 二级页使用固定高度的标准顶栏：标题与返回按钮固定在顶部同一行，不随内容折叠/位移。
                    TopAppBar(
                        title = { MainTopBarTitle(currentPage = currentPage) },
                        navigationIcon = {
                            FlowIconButton(
                                onClick = { onTick(); onCloseSecondary() },
                                colors = IconButtonDefaults.iconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = t(R.string.main_back),
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        },
                        colors = topBarColors
                    )
                } else {
                    MediumFlexibleTopAppBar(
                        title = { MainTopBarTitle(currentPage = currentPage) },
                        actions = {
                            MainTopBarActions(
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
                        colors = topBarColors,
                        scrollBehavior = scrollBehavior
                    )
                }
            }
        },
        bottomBar = {
            // 二级页不显示底部页签栏：只做淡出 + 位移（不做高度动画，避免 innerPadding 每帧变化导致页面重排）。
            AnimatedVisibility(
                visible = barVisible,
                enter = fadeIn(animationSpec = barFadeSpec) +
                    slideInVertically(animationSpec = barSlideSpec) { fullHeight -> fullHeight / 2 },
                exit = fadeOut(animationSpec = barFadeSpec) +
                    slideOutVertically(animationSpec = barSlideSpec) { fullHeight -> fullHeight / 2 }
            ) {
                // 退出动画期间栏仍留在组合里：禁用点击并清空无障碍语义，避免点到正在淡出的隐藏 Tab。
                Box(
                    modifier = if (barVisible) Modifier else Modifier
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                                }
                            }
                        }
                        .clearAndSetSemantics {}
                ) {
                    MainBottomBar(currentPage = currentPage, onTick = onTick, onSelectTab = selectTab)
                }
            }
        }
    ) { innerPadding ->
        MainPageHost(
            page = currentPage,
            innerPadding = innerPadding,
            draft = draft,
            fabBridge = fabBridge,
            secondaryBackProgress = secondaryBackProgress,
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

/** 顶栏操作区：接力入口 + 更多菜单（仅一级页签显示）。 */
@Composable
private fun MainTopBarActions(
    menuOpen: Boolean,
    onOpenRelay: () -> Unit,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onPickPanel: (String) -> Unit
) {
    FlowIconButton(onClick = onOpenRelay) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.Send,
            contentDescription = t(R.string.apppanels_cross_device_relay),
            modifier = Modifier.size(24.dp)
        )
    }
    Box(modifier = Modifier.padding(end = 4.dp)) {
        FlowIconButton(onClick = onOpenMenu) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = t(R.string.main_more_menu),
                modifier = Modifier.size(24.dp)
            )
        }
        DropdownMenuPopup(
            expanded = menuOpen,
            onDismissRequest = onDismissMenu
        ) {
            val items = listOf(
                Triple("settings", t(R.string.apppanels_settings), Icons.Outlined.Settings),
                Triple("tips", t(R.string.apppanels_getting_started), Icons.Outlined.Lightbulb),
                Triple("help", t(R.string.apppanels_features), Icons.AutoMirrored.Outlined.MenuBook),
                Triple("about", t(R.string.apppanels_about), Icons.Outlined.Info)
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
    val motion = MaterialTheme.motionScheme
    val fadeSpec = motion.fastEffectsSpec<Float>()
    ShortNavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        for (index in 0 until 5) {
            val selected = currentPage == index
            val icon: ImageVector = when (index) {
                0 -> if (selected) Icons.Filled.CameraAlt else Icons.Outlined.CameraAlt
                1 -> if (selected) Icons.Filled.Description else Icons.Outlined.Description
                2 -> if (selected) Icons.Filled.Folder else Icons.Outlined.Folder
                3 -> if (selected) Icons.Filled.Star else Icons.Outlined.StarBorder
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
 * [secondaryBackProgress] 以 lambda 传入：读取必须发生在 graphicsLayer 的绘制阶段，
 * 否则预测性返回手势的每一帧都会触发整页重组（与原实现一致）。
 */
@Composable
private fun MainPageHost(
    page: Int,
    innerPadding: PaddingValues,
    draft: MainDraftState,
    fabBridge: CaptureFabBridge,
    secondaryBackProgress: () -> Float,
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
    // 二级页不显示底部页签栏；底部页签栏退场动画期间 innerPadding 仍短暂包含其高度，
    // 直接用系统导航栏 inset 计算二级页底部留白，避免手写页保存按钮等元素先上后下跳动。
    val navigationBarBottom = with(density) {
        WindowInsets.navigationBars.getBottom(this).toDp()
    }
    CompositionLocalProvider(LocalScreenTopPadding provides 12.dp) {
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
                val pageBottomInset = if (target >= 5) navigationBarBottom else bottomInset
                CompositionLocalProvider(
                    // 键盘弹出时只避让页面内容，底部导航栏留在键盘下方，不随 IME 抬起。
                    LocalScreenBottomPadding provides if (imeVisible) 12.dp else pageBottomInset + 12.dp
                ) {
                    MainPageContent(
                        page = target,
                        draft = draft,
                        fabBridge = fabBridge,
                        secondaryBackProgress = secondaryBackProgress,
                        onGoNotes = onGoNotes,
                        onGoLibrary = onGoLibrary,
                        onGoReview = onGoReview
                    )
                }
            }
        }
    }
}

/** 页签内容：各子屏入口按页签分发（二级页带预测性返回手势的缩放 / 位移 / 淡出）。 */
@Composable
private fun MainPageContent(
    page: Int,
    draft: MainDraftState,
    fabBridge: CaptureFabBridge,
    secondaryBackProgress: () -> Float,
    onGoNotes: () -> Unit,
    onGoLibrary: () -> Unit,
    onGoReview: () -> Unit
) {
    when (page) {
        0 -> CaptureScreen(
            onGoNotes = onGoNotes,
            fabBridge = fabBridge,
            handwritingOpen = draft.showHandwriting,
            onOpenHandwriting = {
                draft.handwritingHasInk = false
                draft.showHandwriting = true
            }
        )
        1 -> NotesScreen(onGoLibrary = onGoLibrary)
        2 -> LibraryScreen()
        3 -> ReviewScreen(onGoNotes = onGoNotes)
        4 -> ProfileScreen()
        else -> Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val progress = secondaryBackProgress()
                    alpha = 1f - 0.35f * progress
                    translationX = size.width * 0.18f * progress
                    scaleX = 1f - 0.06f * progress
                    scaleY = 1f - 0.06f * progress
                }
        ) {
            when (page) {
                5 -> RelayScreen(onGoReview = onGoReview)
                6 -> SettingsScreen()
                7 -> TipsPanel()
                8 -> HelpPanel()
                9 -> AboutPanel()
                10 -> HandwritingScreen(
                    onInkChanged = { draft.handwritingHasInk = it },
                    onClose = {
                        draft.showHandwriting = false
                        draft.handwritingHasInk = false
                    }
                )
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
