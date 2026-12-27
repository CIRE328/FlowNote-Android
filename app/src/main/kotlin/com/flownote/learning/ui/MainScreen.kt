package com.flownote.learning.ui

import com.flownote.learning.model.FlowLog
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flownote.learning.R
import com.flownote.learning.data.StorageState
import com.flownote.learning.model.RelayService
import com.flownote.learning.model.t
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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

@Composable
fun MainScreen() {
    val c = flowColors()
    val view = LocalView.current
    val dark = isDarkFlow()
    val vm: FlowNoteViewModel = viewModel()
    val haptics = rememberFlowHaptics()
    var currentTab by rememberSaveable { mutableStateOf(0) }
    var showRelay by rememberSaveable { mutableStateOf(false) }
    var panelType by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var captureFabOpen by remember { mutableStateOf(false) }
    val fabBridge = remember { CaptureFabBridge() }
    var relayBackProgress by remember { mutableFloatStateOf(0f) }
    var lastPreviewUri by remember { mutableStateOf("") }
    val previewUri by vm.previewImageUri.collectAsStateWithLifecycle()
    LaunchedEffect(previewUri) {
        if (previewUri.isNotEmpty()) lastPreviewUri = previewUri
    }
    val shownPreviewUri = if (previewUri.isNotEmpty()) previewUri else lastPreviewUri
    val motion = MaterialTheme.motionScheme
    val fadeSpec = motion.fastEffectsSpec<Float>()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val currentPage = if (showRelay) 5 else currentTab

    // 预测性返回：接力页随返回手势进度缩放/右移并淡出，取消手势则回弹。
    PredictiveBackHandler(enabled = showRelay && previewUri.isEmpty()) { progress ->
        try {
            progress.collect { event ->
                relayBackProgress = event.progress
            }
            relayBackProgress = 0f
            showRelay = false
        } catch (e: CancellationException) {
            relayBackProgress = 0f
            throw e
        }
    }

    // 快捷采集 FAB 返回键优先收起菜单；离开采集页时自动收起。
    BackHandler(enabled = captureFabOpen) { captureFabOpen = false }

    // 全屏图片预览打开时，系统返回键只关闭预览并回到打开前的页面，不退出应用。
    BackHandler(enabled = previewUri.isNotEmpty()) { vm.setPreviewImageUri("") }
    LaunchedEffect(currentPage) {
        if (currentPage != 0) captureFabOpen = false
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

    fun selectTab(index: Int) {
        currentTab = index
        showRelay = false
        if (index == 2) vm.bumpLibraryEnterRev()
        if (index == 4) vm.bumpProfileEnterRev()
    }

    fun openRelay() {
        showRelay = true
    }

    val capturePageRequest by vm.capturePageRequest.collectAsStateWithLifecycle()
    LaunchedEffect(capturePageRequest) {
        if (capturePageRequest > 0) {
            // 桌面小组件点击：显式跳转到采集页（Tab 0），并关闭接力浮层、菜单与面板
            currentTab = 0
            showRelay = false
            panelType = null
            menuOpen = false
            vm.consumeCapturePageRequest()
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
                Scaffold(
                    modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
                    containerColor = c.bg,
                    contentColor = c.text,
                    snackbarHost = { SnackbarHost(SnackbarManager.hostState) },
                    floatingActionButton = {
                        // 仅采集页显示快捷采集悬浮菜单；交给 Scaffold 槽位自动避让底部导航栏与 Snackbar。
                        if (!showRelay && currentPage == 0 && fabBridge.registered) {
                            CaptureFabMenu(
                                expanded = captureFabOpen,
                                onExpandedChange = { captureFabOpen = it },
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
                            title = {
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
                            },
                            navigationIcon = {
                                if (showRelay) {
                                    FlowIconButton(onClick = { haptics.tick(); showRelay = false }) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = t(R.string.main_back),
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                            },
                            actions = {
                                if (!showRelay) {
                                    FlowIconButton(onClick = { haptics.tick(); openRelay() }) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Send,
                                            contentDescription = t(R.string.apppanels_cross_device_relay),
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                                Box(modifier = Modifier.padding(end = 4.dp)) {
                                    FlowIconButton(onClick = { haptics.tick(); menuOpen = true }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Menu,
                                            contentDescription = t(R.string.main_more_menu),
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                    DropdownMenuPopup(
                                        expanded = menuOpen,
                                        onDismissRequest = { menuOpen = false }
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
                                                    onClick = {
                                                        menuOpen = false
                                                        panelType = type
                                                    },
                                                    text = { Text(label) },
                                                    shape = MenuDefaults.itemShape(index, items.size).shape,
                                                    leadingIcon = { Icon(icon, contentDescription = null) }
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = c.bg,
                                scrolledContainerColor = c.bg
                            ),
                            scrollBehavior = scrollBehavior
                        )
                    },
                    bottomBar = {
                        // M3E ShortNavigationBar：带弹性指示器与新版图标/标签过渡。
                        // 注意：不要给 ShortNavigationBar 传 fillMaxWidth()——Surface 会把最小宽度约束传给内部 Layout，
                        // 导致每个 item 被 constrain 成整屏宽度，只能看到第一个 Tab。Scaffold 的松散约束已足够让它铺满宽度。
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
                                        if (!selected) haptics.tick()
                                        selectTab(index)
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
                ) { innerPadding ->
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
                                targetState = currentPage,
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
                            ) { page ->
                                when (page) {
                                    0 -> CaptureScreen(onGoNotes = { selectTab(1) }, fabBridge = fabBridge)
                                    1 -> NotesScreen(onGoLibrary = { selectTab(2) })
                                    2 -> LibraryScreen()
                                    3 -> ReviewScreen(onGoNotes = { selectTab(1) })
                                    4 -> ProfileScreen()
                                    else -> Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                alpha = 1f - 0.35f * relayBackProgress
                                                translationX = size.width * 0.18f * relayBackProgress
                                                scaleX = 1f - 0.06f * relayBackProgress
                                                scaleY = 1f - 0.06f * relayBackProgress
                                            }
                                    ) {
                                        RelayScreen(onGoReview = { selectTab(3) })
                                    }
                                }
                            }
                        }
                    }
                }

                // 图片全屏预览：与 NoteCard 缩略图共享元素（sharedElement）+ 淡入淡出。
                AnimatedVisibility(
                    visible = previewUri.isNotEmpty(),
                    modifier = Modifier.fillMaxSize(),
                    enter = fadeIn(animationSpec = fadeSpec),
                    exit = fadeOut(animationSpec = fadeSpec)
                ) {
                    FullScreenImagePreview(
                        uri = shownPreviewUri,
                        onClose = { vm.setPreviewImageUri("") },
                        sharedTransitionScope = sharedScope,
                        animatedVisibilityScope = this@AnimatedVisibility
                    )
                }
            }
        }
    }

    panelType?.let { type ->
        BottomSheetBox(onDismiss = { panelType = null }) {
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
                    "settings" -> SettingsPanel()
                    "tips" -> TipsPanel()
                    "help" -> HelpPanel()
                    else -> AboutPanel()
                }
            }
        }
    }

    val pendingRelayImport by vm.pendingRelayImport.collectAsStateWithLifecycle()
    val storageState by vm.storageState.collectAsStateWithLifecycle()
    val storageWarningDismissed by vm.storageWarningDismissed.collectAsStateWithLifecycle()
    if (storageState == StorageState.UNAVAILABLE && !storageWarningDismissed) {
        InfoDialog(
            title = t(R.string.storage_unavailable_title),
            message = t(R.string.storage_unavailable_message),
            buttonText = t(R.string.components_got_it),
            onDismiss = { vm.dismissStorageWarning() }
        )
    }
    pendingRelayImport?.let { pending ->
        var code by remember(pending) { mutableStateOf("") }
        var codeError by remember(pending) { mutableStateOf("") }
        val sourceLabel = RelayService.logChannelLabel(pending.channel).ifEmpty { t(R.string.main_external_source) }
        AlertDialog(
            onDismissRequest = { vm.dismissPendingRelayImport() },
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
                        onValueChange = { next ->
                            code = next.filter { it.isDigit() }.take(6)
                            codeError = ""
                        },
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
                    onClick = {
                        vm.viewModelScope.launch {
                            when (val result = vm.confirmPendingRelayImport(code)) {
                                is RelayConfirmResult.Imported ->
                                    SnackbarManager.show(vm.relayStatus.value.ifEmpty { t(R.string.main_relay_package_imported) })
                                is RelayConfirmResult.WrongCode ->
                                    codeError = t(R.string.relaypairing_wrong_code_0_left, result.remainingAttempts.toString())
                                RelayConfirmResult.Rejected ->
                                    SnackbarManager.show(vm.relayStatus.value.ifEmpty { t(R.string.main_failed_to_import_relay_package) })
                            }
                        }
                    },
                    enabled = code.length == 6,
                    shapes = ButtonDefaults.shapes()
                ) {
                    Text(t(R.string.main_import))
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissPendingRelayImport() }, shapes = ButtonDefaults.shapes()) {
                    Text(t(R.string.apppanels_cancel))
                }
            }
        )
    }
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
