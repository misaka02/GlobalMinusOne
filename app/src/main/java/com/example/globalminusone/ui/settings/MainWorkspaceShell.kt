package com.example.globalminusone.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalFocusManager
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.motion.SettingsScreenTransition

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
    var lastAppliedInitialScreen by mutableStateOf<String?>(null)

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
        if (dest.expandPermissions) permissionsExpanded = true
        if (dest.showTutorial) showTutorial = true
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
                    c.lastAppliedInitialScreen.orEmpty()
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
                ctrl.showAbout = saved[3] as Boolean
                ctrl.searchOpen = saved[4] as Boolean
                ctrl.searchQuery = saved[5] as String
                ctrl.permissionsExpanded = saved[6] as Boolean
                ctrl.showTutorial = saved[7] as Boolean
                ctrl.lastNonce = saved[8] as Long
                ctrl.forceExpandOcrToken = saved[9] as Long
                ctrl.autoLaunchImportToken = saved[10] as Long
                ctrl.pendingGroup = saved[11] as String
                ctrl.pendingJumpNonce = saved[12] as Long
                ctrl.autoLaunchCustomCardImportToken = saved.getOrNull(13) as? Long ?: 0L
                ctrl.lastAppliedInitialScreen = (saved.getOrNull(14) as? String)?.ifEmpty { null }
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

    BackHandler(enabled = controller.searchOpen || controller.showAbout || controller.activeTab != MainWorkspaceTab.OVERVIEW) {
        when {
            controller.searchOpen -> {
                controller.searchOpen = false
                controller.searchQuery = ""
            }
            controller.showAbout -> controller.showAbout = false
            else -> controller.activeTab = MainWorkspaceTab.OVERVIEW
        }
    }

    val permissions = rememberOverviewPermissions()
    val serviceReady by repository.isOverlayServiceRunning.collectAsState()
    val isServiceRunning = shellSlice.serviceEnabled && permissions.canDrawOverlays && serviceReady

    MainWorkspaceViewport(
        modalMenuMs = shellSlice.modalMenuMs,
        repository = repository,
        controller = controller,
        permissions = permissions,
        isServiceRunning = isServiceRunning
    )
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
    val hasEscape = controller.showTutorial || controller.searchOpen || controller.showAbout ||
        controller.activeTab != MainWorkspaceTab.OVERVIEW
    Box(
        Modifier.fillMaxSize().workspaceEscapeKeyHandler(hasEscape) {
            focusManager.clearFocus(force = true)
            when {
                controller.showTutorial -> controller.showTutorial = false
                controller.searchOpen -> { controller.searchOpen = false; controller.searchQuery = "" }
                controller.showAbout -> controller.showAbout = false
                controller.activeTab != MainWorkspaceTab.OVERVIEW -> controller.activeTab = MainWorkspaceTab.OVERVIEW
            }
        }
    ) {
        when {
            controller.showAbout -> BoxWithConstraints(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding(),
                contentAlignment = Alignment.TopCenter
            ) {
                val cap = TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(maxWidth.value).contentMaxWidthDp
                Box(if (cap != null) Modifier.widthIn(max = cap.dp).fillMaxSize() else Modifier.fillMaxSize()) {
                    AboutSettingsScreen(repository = repository, onBack = { controller.showAbout = false })
                }
            }
            controller.searchOpen -> WorkspaceSearchOverlay(
                query = controller.searchQuery,
                onQueryChange = { controller.searchQuery = it },
                onClose = { controller.searchOpen = false; controller.searchQuery = "" },
                onSelectEntry = { entry ->
                    controller.searchOpen = false; controller.searchQuery = ""
                    controller.applyRoute(entry.targetScreen, entry.targetGroup, entry.expandOcrSection)
                }
            )
            else -> MainWorkspaceScaffold(modalMenuMs, repository, controller, permissions, isServiceRunning)
        }
    }
}

@Composable
private fun MainWorkspaceScaffold(
    modalMenuMs: Int, repository: MinusOneRepository, controller: WorkspaceRouteController,
    permissions: OverviewPermissionStatus, isServiceRunning: Boolean
) {
    WorkspaceAdaptiveScaffoldHost(
        activeTab = controller.activeTab,
        onSelectTab = { controller.activeTab = it },
        onOpenSearch = { controller.searchOpen = true }
    ) {
        SettingsScreenTransition(targetScreen = controller.activeTab.name, animMs = modalMenuMs) { name ->
            WorkspaceActiveTabBody(
                tab = MainWorkspaceTab.entries.firstOrNull { it.name == name } ?: MainWorkspaceTab.OVERVIEW,
                repository = repository, controller = controller,
                permissions = permissions, isServiceRunning = isServiceRunning
            )
        }
    }
    if (controller.showTutorial) TutorialDialog(onDismiss = { controller.showTutorial = false })
}

@Suppress("LongParameterList")
@Composable
private fun WorkspaceActiveTabBody(
    tab: MainWorkspaceTab,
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
            onOpenTab = { controller.activeTab = it },
            onOpenAiAgent = { diagnostics ->
                controller.activeTab = MainWorkspaceTab.TOOLS
                controller.toolsSegment = ToolsSegment.AI_AGENT
                controller.pendingGroup = if (diagnostics) "DIAGNOSTICS" else ""
                controller.pendingJumpNonce += 1L
            },
            onOpenBackupTools = {
                controller.activeTab = MainWorkspaceTab.TOOLS
                controller.toolsSegment = ToolsSegment.BACKUP
            },
            onOpenTutorial = { controller.showTutorial = true },
            onOpenAbout = { controller.showAbout = true }
        )
        MainWorkspaceTab.TRIGGER -> WorkspaceTriggerTab(
            repository = repository,
            segment = controller.triggerSegment,
            pendingGroup = controller.pendingGroup,
            pendingJumpNonce = controller.pendingJumpNonce,
            onSelectSegment = { controller.triggerSegment = it }
        )
        MainWorkspaceTab.APPEARANCE -> WorkspaceAppearanceTab(
            repository = repository,
            initialGroup = controller.pendingGroup,
            jumpNonce = controller.pendingJumpNonce
        )
        MainWorkspaceTab.TOOLS -> WorkspaceToolsTab(
            repository = repository,
            segment = controller.toolsSegment,
            onSelectSegment = { controller.toolsSegment = it },
            pendingGroup = controller.pendingGroup,
            pendingJumpNonce = controller.pendingJumpNonce,
            forceExpandOcrToken = controller.forceExpandOcrToken,
            autoLaunchImportToken = controller.autoLaunchImportToken,
            onConsumeBackupImportToken = { controller.consumeBackupImportToken() },
            autoLaunchCustomCardImportToken = controller.autoLaunchCustomCardImportToken,
            onConsumeCustomCardImportToken = { controller.consumeCustomCardImportToken() },
            onBackRoot = { controller.activeTab = MainWorkspaceTab.OVERVIEW }
        )
    }
}

@Composable
private fun WorkspaceTriggerTab(
    repository: MinusOneRepository,
    segment: TriggerSegment,
    pendingGroup: String,
    pendingJumpNonce: Long,
    onSelectSegment: (TriggerSegment) -> Unit
) {
    val latestSelectSegment by androidx.compose.runtime.rememberUpdatedState(onSelectSegment)
    LaunchedEffect(pendingGroup, pendingJumpNonce) {
        if (pendingGroup == "悬浮球") latestSelectSegment(TriggerSegment.BALL)
    }
    Column(Modifier.fillMaxSize()) {
        WorkspaceSegmentedBar(TriggerSegment.entries, segment, { it.label }, onSelectSegment)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (segment) {
                TriggerSegment.GESTURE -> WorkspaceGestureSection(
                    repository = repository,
                    initialGroup = pendingGroup,
                    jumpNonce = pendingJumpNonce,
                    onNavigateToBall = { onSelectSegment(TriggerSegment.BALL) }
                )
                TriggerSegment.BALL -> WorkspaceBallSection(
                    repository = repository,
                    initialGroup = pendingGroup,
                    jumpNonce = pendingJumpNonce
                )
                TriggerSegment.BEHAVIOR -> WorkspaceBehaviorSection(
                    repository = repository,
                    initialGroup = pendingGroup,
                    jumpNonce = pendingJumpNonce
                )
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun WorkspaceToolsTab(
    repository: MinusOneRepository,
    segment: ToolsSegment,
    onSelectSegment: (ToolsSegment) -> Unit,
    pendingGroup: String,
    pendingJumpNonce: Long,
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
                when (segment) {
                    ToolsSegment.SCREEN -> ScreenAssistantSettingsScreen(
                        repository = repository,
                        forceExpandOcrToken = forceExpandOcrToken,
                        initialExpandedGroup = pendingGroup,
                        jumpNonce = pendingJumpNonce,
                        onBack = onBackRoot
                    )
                    ToolsSegment.AI_AGENT -> Box(Modifier.fillMaxSize().imePadding()) {
                        com.example.globalminusone.ui.panel.agent.SelfAgentChatPanel(
                            repository = repository,
                            initialShowDiagnostics = pendingGroup == "DIAGNOSTICS",
                            callbacks = com.example.globalminusone.ui.panel.agent.AgentChatCallbacks(
                                onOpenPanelPod = { false }
                            ),
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    ToolsSegment.EXTEND -> WorkspaceExtendSection(
                        repository = repository,
                        initialGroup = pendingGroup,
                        jumpNonce = pendingJumpNonce,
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

@Composable
private fun <T> WorkspaceSegmentedBar(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { option ->
                WorkspaceSegmentChip(
                    label = labelOf(option),
                    active = option == selected,
                    onClick = { onSelect(option) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun WorkspaceSegmentChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (active) MaterialTheme.colorScheme.surfaceContainerLowest else Color.Transparent
    val fg = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val weight = if (active) FontWeight.SemiBold else FontWeight.Medium
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 36.dp),
        shape = RoundedCornerShape(10.dp),
        color = bg,
        shadowElevation = if (active) 1.dp else 0.dp
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(label, fontSize = 12.5.sp, fontWeight = weight, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
