package com.example.globalminusone.ui.settings

import android.content.Context
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.service.overlay.OverlayStartReceipt
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalFocusManager
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.motion.SettingsScreenTransition
import com.example.globalminusone.ui.shared.GmoTabItem
import com.example.globalminusone.ui.shared.GmoUnderlineTabBar
import com.example.globalminusone.ui.shared.LocalSettingsMotionMs

private data class WorkspaceShellSlice(
    val editMode: Boolean,
    val serviceEnabled: Boolean,
    val modalMenuMs: Int
)

@Stable
internal class WorkspaceRouteController(initialDest: MainWorkspaceDestination, initialRaw: String?) {
    var activeTab by mutableStateOf(initialDest.tab)
    var triggerSegment by mutableStateOf(initialDest.triggerSegment)
    var toolsSegment by mutableStateOf(initialDest.toolsSegment)
    var showAbout by mutableStateOf(initialDest.showAbout)
    var showDiagnostics by mutableStateOf(initialDest.showDiagnostics)
    var searchOpen by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var permissionsExpanded by mutableStateOf(initialDest.expandPermissions)
    var showTutorial by mutableStateOf(initialDest.showTutorial)
    var lastNonce by mutableLongStateOf(0L)
    var forceExpandOcrToken by mutableLongStateOf(if (initialDest.toolsSegment == ToolsSegment.SCREEN) 1L else 0L)
    var autoLaunchImportToken by mutableLongStateOf(if (initialRaw == "CONFIG_IMPORT_PAGE") 1L else 0L)
    var autoLaunchCustomCardImportToken by mutableLongStateOf(if (initialRaw == "CUSTOM_CARDS_IMPORT") 1L else 0L)
    var pendingGroup by mutableStateOf("")
    var pendingJumpNonce by mutableLongStateOf(0L)
    var pendingAiPrompt by mutableStateOf("")
    var pendingAiPromptNonce by mutableLongStateOf(0L)
    var lastAppliedInitialScreen by mutableStateOf<String?>(null)

    fun hasDismissibleLayer(includeTab: Boolean = true, includeTutorial: Boolean = false): Boolean =
        showDiagnostics || showAbout || searchOpen ||
            (includeTutorial && showTutorial) ||
            (includeTab && activeTab != MainWorkspaceTab.OVERVIEW)

    fun dismissTopLayer(includeTutorial: Boolean = false): Boolean = when {
        showDiagnostics -> { closeDiagnostics(); true }
        showAbout -> { showAbout = false; true }
        searchOpen -> { closeSearch(); true }
        includeTutorial && showTutorial -> { showTutorial = false; true }
        activeTab != MainWorkspaceTab.OVERVIEW -> { activeTab = MainWorkspaceTab.OVERVIEW; true }
        else -> false
    }

    fun openDiagnostics(fromAbout: Boolean = false) {
        closeSearch()
        showTutorial = false
        if (!fromAbout) showAbout = false
        showDiagnostics = true
    }

    fun closeDiagnostics() {
        showDiagnostics = false
        if (pendingGroup == "DIAGNOSTICS") pendingGroup = ""
    }

    fun openAbout() {
        closeDiagnostics()
        closeSearch()
        showTutorial = false
        showAbout = true
    }

    fun openSearch() {
        closeDiagnostics()
        showAbout = false
        showTutorial = false
        searchOpen = true
    }

    fun closeSearch() {
        searchOpen = false
        searchQuery = ""
    }

    fun openTutorial() {
        closeDiagnostics()
        showAbout = false
        closeSearch()
        showTutorial = true
    }

    fun openAiAgentWithPrompt(prompt: String = "") {
        val normalized = prompt.trim()
        closeDiagnostics()
        showAbout = false
        closeSearch()
        showTutorial = false
        activeTab = MainWorkspaceTab.TOOLS
        toolsSegment = ToolsSegment.AI_AGENT
        pendingGroup = ""
        pendingJumpNonce += 1L
        if (normalized.isNotEmpty()) {
            pendingAiPrompt = normalized
            pendingAiPromptNonce += 1L
        }
    }

    fun consumePendingAiPrompt() {
        pendingAiPrompt = ""
    }

    fun consumePendingGroup(handledNonce: Long = pendingJumpNonce) {
        if (pendingGroup.isNotEmpty() && handledNonce == pendingJumpNonce) {
            pendingGroup = ""
        }
    }

    fun selectTab(tab: MainWorkspaceTab) {
        if (activeTab != tab) {
            pendingGroup = ""
            activeTab = tab
        }
    }

    fun selectTriggerSegment(segment: TriggerSegment) {
        if (triggerSegment != segment) {
            pendingGroup = ""
            triggerSegment = segment
        }
    }

    fun selectToolsSegment(segment: ToolsSegment) {
        if (toolsSegment != segment) {
            pendingGroup = ""
            toolsSegment = segment
        }
    }

    fun consumeCustomCardImportToken() {
        autoLaunchCustomCardImportToken = 0L
    }

    fun consumeBackupImportToken() {
        autoLaunchImportToken = 0L
    }

    fun applyInitialScreenIfNeeded(initialScreen: String?, hasNavigationRequest: Boolean): Boolean {
        if (hasNavigationRequest) return false
        val normalized = initialScreen?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (normalized == lastAppliedInitialScreen) return false
        lastAppliedInitialScreen = normalized
        applyRoute(normalized)
        return true
    }

    fun markInitialScreenConsumed(initialScreen: String?) {
        val normalized = initialScreen?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if (lastAppliedInitialScreen == null) lastAppliedInitialScreen = normalized
    }

    fun applyRoute(screen: String, group: String = "", expandOcr: Boolean = false) {
        val dest = resolveWorkspaceDestination(screen)
        activeTab = dest.tab
        triggerSegment = dest.triggerSegment
        toolsSegment = dest.toolsSegment
        showAbout = dest.showAbout
        showDiagnostics = dest.showDiagnostics
        closeSearch()
        showTutorial = dest.showTutorial
        if (dest.expandPermissions) permissionsExpanded = true
        pendingGroup = when {
            group.isNotEmpty() -> group
            screen == "SCREEN_ASSISTANT" -> "OCR"
            screen == "DIAGNOSTICS" -> "DIAGNOSTICS"
            screen == "CUSTOM_CARDS" || screen == "CUSTOM_CARDS_IMPORT" -> "自定义卡片"
            else -> ""
        }
        pendingJumpNonce += 1L
        if (expandOcr || screen == "SCREEN_ASSISTANT") forceExpandOcrToken += 1L
        if (screen == "CONFIG_IMPORT_PAGE") autoLaunchImportToken += 1L
        if (screen == "CUSTOM_CARDS_IMPORT") autoLaunchCustomCardImportToken += 1L
    }

    companion object {
        val Saver = listSaver<WorkspaceRouteController, Any>(
            save = { c ->
                listOf(
                    c.activeTab.name, c.triggerSegment.name, c.toolsSegment.name,
                    c.showAbout, c.searchOpen, c.searchQuery, c.permissionsExpanded,
                    c.showTutorial, c.lastNonce, c.forceExpandOcrToken, c.autoLaunchImportToken,
                    c.pendingGroup, c.pendingJumpNonce, c.autoLaunchCustomCardImportToken,
                    c.lastAppliedInitialScreen.orEmpty(), c.showDiagnostics,
                    c.pendingAiPrompt, c.pendingAiPromptNonce
                )
            },
            restore = { saved ->
                val tab = MainWorkspaceTab.entries.firstOrNull { it.name == saved.getOrNull(0) as? String }
                    ?: MainWorkspaceTab.OVERVIEW
                val ctrl = WorkspaceRouteController(MainWorkspaceDestination(tab), null)
                ctrl.triggerSegment = TriggerSegment.entries.firstOrNull { it.name == saved.getOrNull(1) as? String }
                    ?: TriggerSegment.GESTURE
                ctrl.toolsSegment = ToolsSegment.entries.firstOrNull { it.name == saved.getOrNull(2) as? String }
                    ?: ToolsSegment.SCREEN
                ctrl.showAbout = saved.getOrNull(3) as? Boolean ?: false
                ctrl.searchOpen = saved.getOrNull(4) as? Boolean ?: false
                ctrl.searchQuery = saved.getOrNull(5) as? String ?: ""
                ctrl.permissionsExpanded = saved.getOrNull(6) as? Boolean ?: false
                ctrl.showTutorial = saved.getOrNull(7) as? Boolean ?: false
                ctrl.lastNonce = saved.getOrNull(8) as? Long ?: 0L
                ctrl.forceExpandOcrToken = saved.getOrNull(9) as? Long ?: 0L
                ctrl.autoLaunchImportToken = saved.getOrNull(10) as? Long ?: 0L
                ctrl.pendingGroup = saved.getOrNull(11) as? String ?: ""
                ctrl.pendingJumpNonce = saved.getOrNull(12) as? Long ?: 0L
                ctrl.autoLaunchCustomCardImportToken = saved.getOrNull(13) as? Long ?: 0L
                ctrl.lastAppliedInitialScreen = (saved.getOrNull(14) as? String)?.ifEmpty { null }
                ctrl.showDiagnostics = saved.getOrNull(15) as? Boolean ?: false
                ctrl.pendingAiPrompt = saved.getOrNull(16) as? String ?: ""
                ctrl.pendingAiPromptNonce = saved.getOrNull(17) as? Long ?: 0L
                ctrl
            }
        )
    }
}

@Composable
internal fun MainWorkspaceShell(
    repository: MinusOneRepository,
    initialScreen: String? = null,
    navigationRequest: SettingsNavigationRequest? = null,
    onConsumeNavigationRequest: (Long) -> Unit = {},
    onReturnToPanel: () -> Unit = {}
) {
    val shellSlice by repository.collectStateSlice {
        WorkspaceShellSlice(
            editMode = it.editMode,
            serviceEnabled = it.triggerConfig.serviceEnabled,
            modalMenuMs = it.themeConfig.resolvedModalMenuMs()
        )
    }
    val initialRaw = navigationRequest?.screen ?: initialScreen
    val controller = rememberSaveable(saver = WorkspaceRouteController.Saver) {
        WorkspaceRouteController(resolveWorkspaceDestination(initialRaw ?: "MAIN"), null)
    }

    val latestConsumeNav by androidx.compose.runtime.rememberUpdatedState(onConsumeNavigationRequest)
    LaunchedEffect(navigationRequest) {
        if (SettingsNavigationPolicy.shouldApply(navigationRequest, controller.lastNonce)) {
            navigationRequest?.let { req ->
                controller.lastNonce = req.nonce
                controller.applyRoute(req.screen)
                controller.markInitialScreenConsumed(initialScreen)
                latestConsumeNav(req.nonce)
            }
        }
    }
    LaunchedEffect(initialScreen) {
        controller.applyInitialScreenIfNeeded(initialScreen, navigationRequest != null)
    }

    if (shellSlice.editMode) {
        EditDraftBlockingScreen(repository = repository, onReturnToPanel = onReturnToPanel)
        return
    }
    MainWorkspaceContent(
        shellSlice = shellSlice,
        repository = repository,
        controller = controller
    )
}

@Composable
private fun MainWorkspaceContent(
    shellSlice: WorkspaceShellSlice,
    repository: MinusOneRepository,
    controller: WorkspaceRouteController
) {
    val focusManager = LocalFocusManager.current
    BackHandler(enabled = controller.hasDismissibleLayer(includeTab = true, includeTutorial = true)) {
        focusManager.clearFocus(force = true)
        controller.dismissTopLayer(includeTutorial = true)
    }

    val permissions = rememberOverviewPermissions()
    val serviceReady by repository.isOverlayServiceRunning.collectAsState()
    val isServiceRunning = shellSlice.serviceEnabled && permissions.canDrawOverlays && serviceReady

    CompositionLocalProvider(LocalSettingsMotionMs provides shellSlice.modalMenuMs) {
        MainWorkspaceViewport(
            modalMenuMs = shellSlice.modalMenuMs,
            repository = repository,
            controller = controller,
            permissions = permissions,
            isServiceRunning = isServiceRunning
        )
    }
}

@Composable
private fun WorkspaceAdaptiveSubPageContainer(content: @Composable () -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        val cap = TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(maxWidth.value).contentMaxWidthDp
        Box(if (cap != null) Modifier.widthIn(max = cap.dp).fillMaxSize() else Modifier.fillMaxSize()) {
            content()
        }
    }
}

@Composable
private fun MainWorkspaceViewport(
    modalMenuMs: Int,
    repository: MinusOneRepository,
    controller: WorkspaceRouteController,
    permissions: OverviewPermissionStatus,
    isServiceRunning: Boolean
) {
    val focusManager = LocalFocusManager.current
    val tabStateHolder = rememberSaveableStateHolder()
    val hasEscape = controller.hasDismissibleLayer(includeTab = true, includeTutorial = true)
    Box(
        Modifier.fillMaxSize().workspaceEscapeKeyHandler(hasEscape) {
            focusManager.clearFocus(force = true)
            controller.dismissTopLayer(includeTutorial = true)
        }
    ) {
        when {
            controller.showDiagnostics -> WorkspaceAdaptiveSubPageContainer {
                Column(Modifier.fillMaxSize()) {
                    SubPageTopBar(title = "运行诊断与离线日志", onBack = { controller.closeDiagnostics() })
                    com.example.globalminusone.ui.panel.agent.RuntimeDiagnosticsPanel(
                        repository = repository,
                        onAskAiToAnalyze = { prompt ->
                            controller.openAiAgentWithPrompt(prompt)
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                }
            }
            controller.showAbout -> WorkspaceAdaptiveSubPageContainer {
                AboutSettingsScreen(
                    repository = repository,
                    onBack = { controller.showAbout = false },
                    onOpenDiagnostics = { controller.openDiagnostics(fromAbout = true) }
                )
            }
            controller.searchOpen -> WorkspaceSearchOverlay(
                query = controller.searchQuery,
                onQueryChange = { controller.searchQuery = it },
                onClose = { controller.closeSearch() },
                onSelectEntry = { entry ->
                    controller.closeSearch()
                    controller.applyRoute(entry.targetScreen, entry.targetGroup, entry.expandOcrSection)
                }
            )
            else -> MainWorkspaceScaffold(
                tabStateHolder = tabStateHolder,
                modalMenuMs = modalMenuMs,
                repository = repository,
                controller = controller,
                permissions = permissions,
                isServiceRunning = isServiceRunning
            )
        }
    }
}

@Composable
private fun MainWorkspaceScaffold(
    tabStateHolder: SaveableStateHolder,
    modalMenuMs: Int,
    repository: MinusOneRepository,
    controller: WorkspaceRouteController,
    permissions: OverviewPermissionStatus,
    isServiceRunning: Boolean
) {
    WorkspaceAdaptiveScaffoldHost(
        activeTab = controller.activeTab,
        onSelectTab = { controller.selectTab(it) },
        onOpenSearch = { controller.openSearch() }
    ) {
        SettingsScreenTransition(targetScreen = controller.activeTab.name, animMs = modalMenuMs) { name ->
            val targetTab = MainWorkspaceTab.entries.firstOrNull { it.name == name } ?: MainWorkspaceTab.OVERVIEW
            tabStateHolder.SaveableStateProvider(key = "main_tab_${targetTab.name}") {
                WorkspaceActiveTabBody(
                    tab = targetTab,
                    tabStateHolder = tabStateHolder,
                    modalMenuMs = modalMenuMs,
                    repository = repository, controller = controller,
                    permissions = permissions, isServiceRunning = isServiceRunning
                )
            }
        }
    }
    if (controller.showTutorial) TutorialDialog(onDismiss = { controller.showTutorial = false })
}

@Composable
private fun WorkspaceActiveTabBody(
    tab: MainWorkspaceTab,
    tabStateHolder: SaveableStateHolder,
    modalMenuMs: Int,
    repository: MinusOneRepository,
    controller: WorkspaceRouteController,
    permissions: OverviewPermissionStatus,
    isServiceRunning: Boolean
) {
    when (tab) {
        MainWorkspaceTab.OVERVIEW -> MainOverviewTab(
            repository = repository,
            isServiceRunning = isServiceRunning,
            permissions = permissions,
            permissionsExpanded = controller.permissionsExpanded,
            onTogglePermissions = { controller.permissionsExpanded = !controller.permissionsExpanded },
            onCollapsePermissions = { controller.permissionsExpanded = false },
            onOpenTab = { controller.selectTab(it) },
            onOpenAiAgent = { diagnostics ->
                if (diagnostics) {
                    controller.openDiagnostics()
                } else {
                    controller.openAiAgentWithPrompt()
                }
            },
            onOpenBackupTools = {
                controller.selectTab(MainWorkspaceTab.TOOLS)
                controller.selectToolsSegment(ToolsSegment.BACKUP)
            },
            onOpenTutorial = { controller.openTutorial() },
            onOpenAbout = { controller.openAbout() },
            modalMenuMs = modalMenuMs
        )
        MainWorkspaceTab.TRIGGER -> WorkspaceTriggerTab(
            repository = repository,
            stateHolder = tabStateHolder,
            segment = controller.triggerSegment,
            pendingGroup = controller.pendingGroup,
            pendingJumpNonce = controller.pendingJumpNonce,
            onConsumePendingGroup = { controller.consumePendingGroup(it) },
            onSelectSegment = { controller.selectTriggerSegment(it) }
        )
        MainWorkspaceTab.APPEARANCE -> WorkspaceAppearanceTab(
            repository = repository,
            initialGroup = controller.pendingGroup,
            jumpNonce = controller.pendingJumpNonce,
            onConsumePendingGroup = { controller.consumePendingGroup(it) }
        )
        MainWorkspaceTab.TOOLS -> WorkspaceToolsTab(
            repository = repository,
            stateHolder = tabStateHolder,
            segment = controller.toolsSegment,
            onSelectSegment = { controller.selectToolsSegment(it) },
            pendingGroup = controller.pendingGroup,
            pendingJumpNonce = controller.pendingJumpNonce,
            onConsumePendingGroup = { controller.consumePendingGroup(it) },
            pendingAiPrompt = controller.pendingAiPrompt,
            pendingAiPromptNonce = controller.pendingAiPromptNonce,
            onConsumePendingAiPrompt = { controller.consumePendingAiPrompt() },
            forceExpandOcrToken = controller.forceExpandOcrToken,
            autoLaunchImportToken = controller.autoLaunchImportToken,
            onConsumeBackupImportToken = { controller.consumeBackupImportToken() },
            autoLaunchCustomCardImportToken = controller.autoLaunchCustomCardImportToken,
            onConsumeCustomCardImportToken = { controller.consumeCustomCardImportToken() },
            onBackRoot = { controller.selectTab(MainWorkspaceTab.OVERVIEW) }
        )
    }
}

@Composable
private fun WorkspaceTriggerTab(
    repository: MinusOneRepository,
    stateHolder: SaveableStateHolder,
    segment: TriggerSegment,
    pendingGroup: String,
    pendingJumpNonce: Long,
    onConsumePendingGroup: (Long) -> Unit,
    onSelectSegment: (TriggerSegment) -> Unit
) {
    val latestSelectSegment by androidx.compose.runtime.rememberUpdatedState(onSelectSegment)
    val latestConsume by androidx.compose.runtime.rememberUpdatedState(onConsumePendingGroup)
    LaunchedEffect(pendingGroup, pendingJumpNonce) {
        if (pendingGroup == "悬浮球") {
            latestSelectSegment(TriggerSegment.BALL)
            latestConsume(pendingJumpNonce)
        }
    }
    Column(Modifier.fillMaxSize()) {
        WorkspaceSegmentedBar(TriggerSegment.entries, segment, { it.label }, onSelectSegment)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            stateHolder.SaveableStateProvider(key = "trigger_seg_${segment.name}") {
                when (segment) {
                    TriggerSegment.GESTURE -> WorkspaceGestureSection(
                        repository = repository,
                        initialGroup = pendingGroup,
                        jumpNonce = pendingJumpNonce,
                        onConsumePendingGroup = onConsumePendingGroup,
                        onNavigateToBall = { onSelectSegment(TriggerSegment.BALL) }
                    )
                    TriggerSegment.BALL -> WorkspaceBallSection(
                        repository = repository,
                        initialGroup = pendingGroup,
                        jumpNonce = pendingJumpNonce,
                        onConsumePendingGroup = onConsumePendingGroup
                    )
                    TriggerSegment.BEHAVIOR -> WorkspaceBehaviorSection(
                        repository = repository,
                        initialGroup = pendingGroup,
                        jumpNonce = pendingJumpNonce,
                        onConsumePendingGroup = onConsumePendingGroup
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkspaceToolsTab(
    repository: MinusOneRepository,
    stateHolder: SaveableStateHolder,
    segment: ToolsSegment,
    onSelectSegment: (ToolsSegment) -> Unit,
    pendingGroup: String,
    pendingJumpNonce: Long,
    onConsumePendingGroup: (Long) -> Unit,
    pendingAiPrompt: String,
    pendingAiPromptNonce: Long,
    onConsumePendingAiPrompt: () -> Unit,
    forceExpandOcrToken: Long,
    autoLaunchImportToken: Long,
    onConsumeBackupImportToken: () -> Unit,
    autoLaunchCustomCardImportToken: Long,
    onConsumeCustomCardImportToken: () -> Unit,
    onBackRoot: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        WorkspaceSegmentedBar(ToolsSegment.entries, segment, { it.label }, onSelectSegment)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(LocalEmbeddedSettingsTab provides true) {
                stateHolder.SaveableStateProvider(key = "tools_seg_${segment.name}") {
                    when (segment) {
                        ToolsSegment.SCREEN -> ScreenAssistantSettingsScreen(
                            repository = repository,
                            forceExpandOcrToken = forceExpandOcrToken,
                            initialExpandedGroup = pendingGroup,
                            jumpNonce = pendingJumpNonce,
                            onConsumePendingGroup = onConsumePendingGroup,
                            onBack = onBackRoot
                        )
                        ToolsSegment.AI_AGENT -> Box(Modifier.fillMaxSize().imePadding()) {
                            val settingsContext = LocalContext.current
                            com.example.globalminusone.ui.panel.agent.SelfAgentChatPanel(
                                repository = repository,
                                initialShowDiagnostics = pendingGroup == "DIAGNOSTICS",
                                initialPrefillPrompt = pendingAiPrompt,
                                prefillNonce = pendingAiPromptNonce,
                                onConsumePrefillPrompt = onConsumePendingAiPrompt,
                                callbacks = com.example.globalminusone.ui.panel.agent.AgentChatCallbacks(
                                    onOpenPanelPod = { target ->
                                        launchPanelPodFromSettings(settingsContext, repository, target)
                                    }
                                ),
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        ToolsSegment.EXTEND -> WorkspaceExtendSection(
                            repository = repository,
                            initialGroup = pendingGroup,
                            jumpNonce = pendingJumpNonce,
                            onConsumePendingGroup = onConsumePendingGroup,
                            autoLaunchCustomCardImportToken = autoLaunchCustomCardImportToken,
                            onConsumeCustomCardImportToken = onConsumeCustomCardImportToken
                        )
                        ToolsSegment.BACKUP -> ConfigSettingsScreen(
                            repository = repository,
                            autoLaunchPageImportToken = autoLaunchImportToken,
                            onConsumePageImportToken = onConsumeBackupImportToken,
                            onBack = onBackRoot
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> WorkspaceSegmentedBar(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    val tabs = remember(options) { options.map { GmoTabItem(label = labelOf(it)) } }
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)
    GmoUnderlineTabBar(
        tabs = tabs,
        selectedIndex = selectedIndex,
        onSelect = { idx -> options.getOrNull(idx)?.let(onSelect) },
        modifier = Modifier.padding(horizontal = 14.dp)
    )
}

internal fun launchPanelPodFromSettings(
    context: Context,
    repository: MinusOneRepository,
    target: String,
    canDrawOverlays: () -> Boolean = { Settings.canDrawOverlays(context) },
    dispatchOpenPanel: (Long) -> OverlayStartReceipt = { token ->
        OverlayService.dispatch(
            context = context,
            action = OverlayService.ACTION_OPEN_PANEL,
            silentOnReject = true,
            pendingPodToken = token
        )
    },
    onFeedback: (String) -> Unit = { msg ->
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
): Boolean = launchPanelPodWithPolicy(
    repository = repository,
    target = target,
    canDrawOverlays = canDrawOverlays,
    dispatchOpenPanel = dispatchOpenPanel,
    onFeedback = onFeedback
)

internal fun launchPanelPodWithPolicy(
    repository: MinusOneRepository,
    target: String,
    canDrawOverlays: () -> Boolean,
    dispatchOpenPanel: (Long) -> OverlayStartReceipt,
    onFeedback: (String) -> Unit
): Boolean {
    val cleanTarget = target.trim()
    if (cleanTarget.isEmpty()) return false
    if (!canDrawOverlays()) {
        onFeedback("请先开启悬浮窗权限后再从此处打开面板浮舱")
        return false
    }
    if (!repository.state.value.triggerConfig.serviceEnabled) {
        onFeedback("请先开启全局负一屏服务后再打开面板浮舱")
        return false
    }
    val token = ScreenCaptureAiBridge.requestOpenPanelPod(cleanTarget)
    if (token <= 0L) return false
    val receipt = dispatchOpenPanel(token)
    if (receipt.accepted) return true
    ScreenCaptureAiBridge.clearPendingPanelPod(token)
    val failureMessage = when (receipt) {
        OverlayStartReceipt.MISSING_PERMISSION -> "请先开启悬浮窗权限后再从此处打开面板浮舱"
        OverlayStartReceipt.SERVICE_DISABLED -> "请先开启全局负一屏服务后再打开面板浮舱"
        OverlayStartReceipt.REQUEST_REJECTED -> "无法启动悬浮窗服务，请检查服务状态后重试"
        OverlayStartReceipt.ALREADY_SHOWN, OverlayStartReceipt.REQUEST_ACCEPTED -> ""
    }
    if (failureMessage.isNotEmpty()) onFeedback(failureMessage)
    return false
}
