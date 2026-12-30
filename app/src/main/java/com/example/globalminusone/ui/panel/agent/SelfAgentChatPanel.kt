package com.example.globalminusone.ui.panel.agent

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.agent.AgentBubbleActions
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentReaderTab
import com.example.globalminusone.data.agent.AgentReaderTarget
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.resolveEffectiveCapabilities
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.ai.AiCaptureMode
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.AiLivePricingStore
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.ai.launchAiAttachmentPicker
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.ui.panel.PanelBackEffect
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.cards.LocalPanelOpen
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import kotlinx.coroutines.launch

internal sealed interface PendingAgentOverlayAction {
    data class SwitchOverlay(val target: AgentActiveOverlay) : PendingAgentOverlayAction
    data object ToggleMoreMenu : PendingAgentOverlayAction
    data object StartNewChat : PendingAgentOverlayAction
    data class SelectMode(val showDiagnostics: Boolean) : PendingAgentOverlayAction
    data class CloseHostWindow(val onConfirmedClose: () -> Unit) : PendingAgentOverlayAction
}

@androidx.compose.runtime.Stable
internal class AgentHostCloseBridge {
    internal var requestClose: (((() -> Unit)) -> Unit)? = null

    fun requestHostClose(onConfirmedClose: () -> Unit) {
        val handler = requestClose
        if (handler != null) handler(onConfirmedClose) else onConfirmedClose()
    }
}

internal sealed interface AgentOverlayGuardDecision {
    data object BlockedBusy : AgentOverlayGuardDecision
    data class RequireDiscardConfirm(val pendingAction: PendingAgentOverlayAction) : AgentOverlayGuardDecision
    data class Proceed(val action: PendingAgentOverlayAction) : AgentOverlayGuardDecision
}

internal fun resolveAgentOverlayTransition(
    currentOverlay: AgentActiveOverlay,
    overlayBusy: Boolean,
    overlayDirty: Boolean,
    action: PendingAgentOverlayAction
): AgentOverlayGuardDecision {
    val leavesModelPool = currentOverlay == AgentActiveOverlay.MODEL_POOL && when (action) {
        is PendingAgentOverlayAction.SwitchOverlay -> action.target != AgentActiveOverlay.MODEL_POOL
        PendingAgentOverlayAction.ToggleMoreMenu,
        PendingAgentOverlayAction.StartNewChat,
        is PendingAgentOverlayAction.SelectMode,
        is PendingAgentOverlayAction.CloseHostWindow -> true
    }
    if (!leavesModelPool) return AgentOverlayGuardDecision.Proceed(action)
    return when {
        overlayBusy -> AgentOverlayGuardDecision.BlockedBusy
        overlayDirty -> AgentOverlayGuardDecision.RequireDiscardConfirm(action)
        else -> AgentOverlayGuardDecision.Proceed(action)
    }
}

internal fun resolveVisibleAgentReaderMessage(
    readerTarget: AgentReaderTarget?,
    messages: List<AgentChatUiMessage>
): AgentChatUiMessage? = readerTarget?.let { tgt -> messages.firstOrNull { it.id == tgt.messageId } }

/** Ground-up editorial Self-Agent & Offline Diagnostics workspace shared across Settings, Window & SubPanel. */
@Composable
internal fun SelfAgentChatPanel(
    repository: MinusOneRepository,
    modifier: Modifier = Modifier,
    initialShowDiagnostics: Boolean = false,
    initialPrefillPrompt: String = "",
    prefillNonce: Long = 0L,
    onConsumePrefillPrompt: () -> Unit = {},
    compact: Boolean = false,
    returnTarget: AiCaptureReturnTarget = AiCaptureReturnTarget.SETTINGS_AI,
    callbacks: AgentChatCallbacks = AgentChatCallbacks(),
    windowActions: AgentWindowChromeActions = AgentWindowChromeActions(),
    externalShowDiagnostics: Boolean? = null,
    onDiagnosticsChange: (Boolean) -> Unit = {},
    externalOverlay: AgentActiveOverlay? = null,
    onOverlayChange: (AgentActiveOverlay) -> Unit = {},
    hostCloseBridge: AgentHostCloseBridge? = null,
    hostVisible: Boolean = true
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saConfig by repository.collectStateSlice { it.advancedConfig.screenAssistantConfig }
    val messages by SelfAgentOrchestrator.messages.collectAsState()
    val busy by SelfAgentOrchestrator.isBusy.collectAsState()
    val privacy by SelfAgentOrchestrator.privacy.collectAsState()
    val undoSnap by SelfAgentOrchestrator.undoSnapshot.collectAsState()
    val sessions by SelfAgentOrchestrator.sessions.collectAsState()
    val activeSessionId by SelfAgentOrchestrator.activeSessionId.collectAsState()
    val sessionsReady by SelfAgentOrchestrator.sessionsReady.collectAsState()
    val deliveredCapture by ScreenCaptureAiBridge.deliveredAttachment.collectAsState()
    val panelAiWindow by ScreenCaptureAiBridge.panelAiWindow.collectAsState()

    var internalShowDiagnostics by remember(initialShowDiagnostics) { mutableStateOf(initialShowDiagnostics) }
    var internalOverlay by remember { mutableStateOf(AgentActiveOverlay.NONE) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var readerTarget by remember { mutableStateOf<AgentReaderTarget?>(null) }
    var overlayDirty by remember { mutableStateOf(false) }
    var overlayBusy by remember { mutableStateOf(false) }
    var pendingDiscardAction by remember { mutableStateOf<PendingAgentOverlayAction?>(null) }
    val showDiagnostics = externalShowDiagnostics ?: internalShowDiagnostics
    val activeOverlay = externalOverlay ?: internalOverlay
    val visibleReaderMsg = resolveVisibleAgentReaderMessage(readerTarget, messages)
    val draft = rememberSessionDraftState(activeSessionId)
    val setDiag: (Boolean) -> Unit = { internalShowDiagnostics = it; onDiagnosticsChange(it) }
    val commitOverlay: (AgentActiveOverlay) -> Unit = { next ->
        if (next != AgentActiveOverlay.MODEL_POOL) {
            overlayDirty = false
            overlayBusy = false
            pendingDiscardAction = null
        }
        internalOverlay = next
        onOverlayChange(next)
    }
    val executeAction: (PendingAgentOverlayAction) -> Unit = { action ->
        executePendingAgentOverlayAction(
            action = action,
            context = context,
            draft = draft,
            moreMenuOpen = moreMenuOpen,
            onMoreMenuChange = { moreMenuOpen = it },
            onCommitOverlay = commitOverlay,
            onSetDiag = setDiag,
            onClearReaderTarget = { readerTarget = null }
        )
    }
    val dispatchOverlayAction: (PendingAgentOverlayAction) -> Unit = { action ->
        when (val decision = resolveAgentOverlayTransition(activeOverlay, overlayBusy, overlayDirty, action)) {
            AgentOverlayGuardDecision.BlockedBusy -> {
                if (action is PendingAgentOverlayAction.CloseHostWindow) {
                    Toast.makeText(context, "正在保存模型配置，请稍候", Toast.LENGTH_SHORT).show()
                }
            }
            is AgentOverlayGuardDecision.RequireDiscardConfirm -> pendingDiscardAction = decision.pendingAction
            is AgentOverlayGuardDecision.Proceed -> executeAction(decision.action)
        }
    }
    val latestDispatchOverlayAction by rememberUpdatedState(dispatchOverlayAction)
    DisposableEffect(hostCloseBridge) {
        if (hostCloseBridge != null) {
            hostCloseBridge.requestClose = { onConfirmed ->
                latestDispatchOverlayAction(PendingAgentOverlayAction.CloseHostWindow(onConfirmed))
            }
        }
        onDispose {
            if (hostCloseBridge != null) hostCloseBridge.requestClose = null
        }
    }
    val requestOverlaySwitch: (AgentActiveOverlay) -> Unit = { target ->
        dispatchOverlayAction(PendingAgentOverlayAction.SwitchOverlay(target))
    }
    val requestDismissOverlay: () -> Unit = { requestOverlaySwitch(AgentActiveOverlay.NONE) }

    BindAgentOverlayMaintenanceEffects(
        activeOverlay = activeOverlay,
        activeSessionId = activeSessionId,
        sessionsReady = sessionsReady,
        sessions = sessions,
        messages = messages,
        readerTarget = readerTarget,
        draft = draft,
        onResetModelPoolGuard = {
            overlayDirty = false
            overlayBusy = false
            pendingDiscardAction = null
        },
        onClearReaderTarget = { readerTarget = null }
    )
    BindAgentDraftEffects(
        context = context,
        sessionsReady = sessionsReady,
        deliveredCapture = deliveredCapture,
        requestToken = panelAiWindow.requestToken,
        initialPrefillPrompt = initialPrefillPrompt,
        prefillNonce = prefillNonce,
        onConsumePrefillPrompt = onConsumePrefillPrompt,
        draft = draft,
        setDiag = setDiag
    )
    AgentInternalBackEffect(
        hostVisible = hostVisible,
        hasOverlay = visibleReaderMsg != null || activeOverlay != AgentActiveOverlay.NONE,
        hasMoreMenu = moreMenuOpen,
        onDismissOverlay = {
            handleAgentOverlayBack(
                hasVisibleReader = visibleReaderMsg != null,
                hasPendingDiscard = pendingDiscardAction != null,
                overlayBusy = overlayBusy,
                onClearReader = { readerTarget = null },
                onCancelDiscard = { pendingDiscardAction = null },
                onDismissOverlay = requestDismissOverlay
            )
        },
        onDismissMoreMenu = { moreMenuOpen = false }
    )
    val visibleUndoTitle = undoSnap?.takeIf { it.targetSessionId.isBlank() || it.targetSessionId == activeSessionId }?.description
    val activeSessionTitle = sessions.firstOrNull { it.id == activeSessionId }?.title
        ?: com.example.globalminusone.system.agent.SelfAgentSessionStore.deriveTitle(messages)
    AgentPanelFrame(
        repository = repository, showDiagnostics = showDiagnostics, compact = compact, returnTarget = returnTarget,
        callbacks = callbacks, windowActions = windowActions, saConfig = saConfig,
        uiState = AgentStageUiState(draft.text, draft.attachment, messages, busy, visibleUndoTitle, activeSessionId, activeSessionTitle),
        activeOverlay = activeOverlay, overlayBusy = overlayBusy, overlayDirty = overlayDirty,
        moreMenuOpen = moreMenuOpen, readerTarget = readerTarget, visibleReaderMsg = visibleReaderMsg,
        sessions = sessions, activeSessionId = activeSessionId, privacy = privacy,
        onInputChange = { draft.text = it },
        onAttachmentChange = { draft.attachment = it },
        onSubmit = { prompt ->
            val sid = activeSessionId
            launchAgentPromptSubmit(prompt, busy, draft.attachment, context, repository, scope) {
                draft.clearSubmitted(sid); setDiag(false)
            }
        },
        onSelectMode = { diag -> dispatchOverlayAction(PendingAgentOverlayAction.SelectMode(diag)) },
        onNewChat = { dispatchOverlayAction(PendingAgentOverlayAction.StartNewChat) },
        onToggleMoreMenu = { dispatchOverlayAction(PendingAgentOverlayAction.ToggleMoreMenu) },
        onMoreMenuChange = { moreMenuOpen = it },
        onOverlayChange = requestOverlaySwitch,
        onRequestDismissOverlay = requestDismissOverlay,
        onOverlayDirtyChange = { overlayDirty = it },
        onOverlayBusyChange = { overlayBusy = it },
        onReaderTargetChange = { readerTarget = it },
        modifier = modifier
    )
    pendingDiscardAction?.let { actionToRun ->
        AgentDiscardOverlayConfirmDialog(
            busy = overlayBusy,
            onConfirm = {
                pendingDiscardAction = null
                executeAction(actionToRun)
            },
            onDismiss = { pendingDiscardAction = null }
        )
    }
}

private fun executePendingAgentOverlayAction(
    action: PendingAgentOverlayAction,
    context: Context,
    draft: SessionDraftState,
    moreMenuOpen: Boolean,
    onMoreMenuChange: (Boolean) -> Unit,
    onCommitOverlay: (AgentActiveOverlay) -> Unit,
    onSetDiag: (Boolean) -> Unit,
    onClearReaderTarget: () -> Unit
) {
    when (action) {
        is PendingAgentOverlayAction.SwitchOverlay -> {
            onMoreMenuChange(false)
            onCommitOverlay(action.target)
        }
        PendingAgentOverlayAction.ToggleMoreMenu -> {
            onCommitOverlay(AgentActiveOverlay.NONE)
            onMoreMenuChange(!moreMenuOpen)
        }
        PendingAgentOverlayAction.StartNewChat -> {
            onMoreMenuChange(false)
            onSetDiag(false)
            onCommitOverlay(AgentActiveOverlay.NONE)
            onClearReaderTarget()
            SelfAgentOrchestrator.startNewSession(context)
            draft.switchTo(SelfAgentOrchestrator.activeSessionId.value)
            draft.clearCurrent()
        }
        is PendingAgentOverlayAction.SelectMode -> {
            onMoreMenuChange(false)
            onCommitOverlay(AgentActiveOverlay.NONE)
            onSetDiag(action.showDiagnostics)
        }
        is PendingAgentOverlayAction.CloseHostWindow -> {
            onMoreMenuChange(false)
            onCommitOverlay(AgentActiveOverlay.NONE)
            onClearReaderTarget()
            action.onConfirmedClose()
        }
    }
}

private fun handleAgentOverlayBack(
    hasVisibleReader: Boolean,
    hasPendingDiscard: Boolean,
    overlayBusy: Boolean,
    onClearReader: () -> Unit,
    onCancelDiscard: () -> Unit,
    onDismissOverlay: () -> Unit
) {
    when {
        hasVisibleReader -> onClearReader()
        hasPendingDiscard -> if (!overlayBusy) onCancelDiscard()
        else -> onDismissOverlay()
    }
}

@Composable
private fun BindAgentOverlayMaintenanceEffects(
    activeOverlay: AgentActiveOverlay,
    activeSessionId: String,
    sessionsReady: Boolean,
    sessions: List<AgentSessionSummary>,
    messages: List<AgentChatUiMessage>,
    readerTarget: AgentReaderTarget?,
    draft: SessionDraftState,
    onResetModelPoolGuard: () -> Unit,
    onClearReaderTarget: () -> Unit
) {
    val latestResetGuard by rememberUpdatedState(onResetModelPoolGuard)
    val latestClearReader by rememberUpdatedState(onClearReaderTarget)
    LaunchedEffect(activeOverlay) {
        if (activeOverlay != AgentActiveOverlay.MODEL_POOL) latestResetGuard()
    }
    LaunchedEffect(activeSessionId, messages) {
        if (readerTarget != null && resolveVisibleAgentReaderMessage(readerTarget, messages) == null) {
            latestClearReader()
        }
    }
    LaunchedEffect(sessions, activeSessionId, sessionsReady) {
        if (sessionsReady) draft.pruneDeletedSessions(sessions.mapTo(HashSet()) { it.id } + activeSessionId)
    }
}

@Composable
private fun AgentDiscardOverlayConfirmDialog(
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    PanelConfirmDialog(
        spec = GmoConfirmSpec(
            title = "放弃未保存的接口草稿？",
            message = "模型池编辑表单仍有未点「保存并设为当前」的修改，离开后将丢失这些草稿。",
            confirmLabel = "放弃更改",
            cancelLabel = "继续编辑",
            destructive = true,
            onConfirm = onConfirm
        ),
        busy = busy,
        onDismiss = onDismiss
    )
}

@Composable
private fun BindAgentDraftEffects(
    context: Context,
    sessionsReady: Boolean,
    deliveredCapture: CapturedScreenAttachment?,
    requestToken: Long,
    initialPrefillPrompt: String,
    prefillNonce: Long,
    onConsumePrefillPrompt: () -> Unit,
    draft: SessionDraftState,
    setDiag: (Boolean) -> Unit
) {
    val latestSetDiag by rememberUpdatedState(setDiag)
    val latestConsumePrefill by rememberUpdatedState(onConsumePrefillPrompt)
    LaunchedEffect(context) {
        SelfAgentOrchestrator.ensureSessionsLoaded(context)
        SelfAgentOrchestrator.loadPrivacy(context)
        AiLivePricingStore.ensureLoaded(context)
        launch { AiLivePricingStore.refreshIfStale(context) }
    }
    LaunchedEffect(deliveredCapture, sessionsReady) {
        if (sessionsReady && deliveredCapture != null) {
            val item = ScreenCaptureAiBridge.consumeDeliveredAttachment() ?: return@LaunchedEffect
            val activeId = SelfAgentOrchestrator.activeSessionId.value
            val targetSid = item.targetSessionId.ifBlank { activeId }
            if (targetSid == activeId) {
                draft.switchTo(activeId)
                draft.attachment = item
                latestSetDiag(false)
            } else {
                draft.attachBySession[targetSid] = item
            }
        }
    }
    LaunchedEffect(requestToken, sessionsReady) {
        if (sessionsReady) {
            ScreenCaptureAiBridge.consumePanelAiPrefill().takeIf { it.isNotEmpty() }?.let {
                draft.switchTo(SelfAgentOrchestrator.activeSessionId.value)
                draft.text = it
                latestSetDiag(false)
            }
        }
    }
    LaunchedEffect(initialPrefillPrompt, prefillNonce, sessionsReady) {
        if (sessionsReady && initialPrefillPrompt.isNotBlank()) {
            draft.switchTo(SelfAgentOrchestrator.activeSessionId.value)
            draft.text = initialPrefillPrompt
            latestSetDiag(false)
            latestConsumePrefill()
        }
    }
}

internal class SessionDraftState(private val activeSessionIdProvider: () -> String) {
    private val textBySession = mutableStateMapOf<String, String>()
    internal val attachBySession = mutableStateMapOf<String, CapturedScreenAttachment?>()
    var lastSessionId by mutableStateOf(activeSessionIdProvider())
    var text by mutableStateOf("")
    var attachment by mutableStateOf<CapturedScreenAttachment?>(null)

    fun switchTo(nextSessionId: String) {
        if (lastSessionId == nextSessionId) return
        if (text.isNotEmpty()) textBySession[lastSessionId] = text else textBySession.remove(lastSessionId)
        if (attachment != null) attachBySession[lastSessionId] = attachment else attachBySession.remove(lastSessionId)
        lastSessionId = nextSessionId
        text = textBySession[nextSessionId].orEmpty()
        attachment = attachBySession[nextSessionId]
    }

    fun clearSubmitted(submittedId: String) {
        textBySession.remove(submittedId); attachBySession.remove(submittedId)
        if (activeSessionIdProvider() == submittedId) clearCurrent()
    }

    fun pruneDeletedSessions(validSessionIds: Set<String>) {
        textBySession.keys.toList().filter { it !in validSessionIds }.forEach { textBySession.remove(it) }
        attachBySession.keys.toList().filter { it !in validSessionIds }.forEach { attachBySession.remove(it) }
        if (lastSessionId !in validSessionIds && activeSessionIdProvider() != lastSessionId) {
            clearCurrent()
        }
    }

    fun clearCurrent() { text = ""; attachment = null }
}

@Composable
private fun rememberSessionDraftState(activeSessionId: String): SessionDraftState {
    val latestSessionId by rememberUpdatedState(activeSessionId)
    val state = remember { SessionDraftState { latestSessionId } }
    LaunchedEffect(activeSessionId) { state.switchTo(activeSessionId) }
    return state
}

private fun launchAgentPromptSubmit(
    prompt: String,
    busy: Boolean,
    pendingAttachment: CapturedScreenAttachment?,
    context: Context,
    repository: MinusOneRepository,
    scope: kotlinx.coroutines.CoroutineScope,
    onBeforeLaunch: () -> Unit
) {
    val text = prompt.trim()
    if (busy || (text.isEmpty() && pendingAttachment == null)) return
    onBeforeLaunch()
    scope.launch { SelfAgentOrchestrator.sendUserMessage(context, repository, text, pendingAttachment) }
}

@Composable
private fun AgentPanelFrame(
    repository: MinusOneRepository,
    showDiagnostics: Boolean,
    compact: Boolean,
    returnTarget: AiCaptureReturnTarget,
    callbacks: AgentChatCallbacks,
    windowActions: AgentWindowChromeActions,
    saConfig: ScreenAssistantConfig,
    uiState: AgentStageUiState,
    activeOverlay: AgentActiveOverlay,
    overlayBusy: Boolean,
    overlayDirty: Boolean,
    moreMenuOpen: Boolean,
    readerTarget: AgentReaderTarget?,
    visibleReaderMsg: AgentChatUiMessage?,
    sessions: List<AgentSessionSummary>,
    activeSessionId: String,
    privacy: AgentPrivacySettings,
    onInputChange: (String) -> Unit,
    onAttachmentChange: (CapturedScreenAttachment?) -> Unit,
    onSubmit: (String) -> Unit,
    onSelectMode: (Boolean) -> Unit,
    onNewChat: () -> Unit,
    onToggleMoreMenu: () -> Unit,
    onMoreMenuChange: (Boolean) -> Unit,
    onOverlayChange: (AgentActiveOverlay) -> Unit,
    onRequestDismissOverlay: () -> Unit,
    onOverlayDirtyChange: (Boolean) -> Unit,
    onOverlayBusyChange: (Boolean) -> Unit,
    onReaderTargetChange: (AgentReaderTarget?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val pool by AiModelPoolStore.config.collectAsState()
    val paramsBadge = remember(pool.generationParams) { formatReasoningEffortBadge(pool.generationParams) }
    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            SelfAgentMainStage(
                repository, showDiagnostics, compact, returnTarget, callbacks, uiState,
                onInputChange, onAttachmentChange, onSubmit,
                onOpenSessions = { onOverlayChange(AgentActiveOverlay.SESSIONS) },
                onOpenReader = { id, tab -> onReaderTargetChange(AgentReaderTarget(id, tab)) },
                modifier = Modifier.weight(1f)
            )
            AgentBottomDockBar(
                saConfig = saConfig, showDiagnostics = showDiagnostics, moreMenuOpen = moreMenuOpen,
                onSelectMode = onSelectMode, onNewChat = onNewChat,
                onOpenSessions = { onOverlayChange(AgentActiveOverlay.SESSIONS) },
                onToggleMoreMenu = onToggleMoreMenu,
                onOpenModelPool = { onOverlayChange(AgentActiveOverlay.MODEL_POOL) },
                paramsBadge = paramsBadge,
                onOpenParams = { onOverlayChange(AgentActiveOverlay.PARAMS) }
            )
        }
        if (moreMenuOpen) AgentMoreActionSheet(windowActions, onOverlayChange, onDismiss = { onMoreMenuChange(false) })
        if (activeOverlay != AgentActiveOverlay.NONE) {
            AgentActiveOverlayHost(
                context = context,
                overlay = activeOverlay,
                overlayBusy = overlayBusy,
                overlayDirty = overlayDirty,
                sessions = sessions,
                activeSessionId = activeSessionId,
                sessionMessages = uiState.messages,
                privacy = privacy,
                saConfig = saConfig,
                onClearReaderTarget = { onReaderTargetChange(null) },
                onOverlayDirtyChange = onOverlayDirtyChange,
                onOverlayBusyChange = onOverlayBusyChange,
                onDismiss = onRequestDismissOverlay
            )
        }
        if (readerTarget != null && visibleReaderMsg != null) {
            AgentReaderOverlay(
                message = visibleReaderMsg,
                initialTab = readerTarget.initialTab,
                onDismiss = { onReaderTargetChange(null) }
            )
        }
    }
}

internal fun resolveAgentInternalBackEnabled(
    hostVisible: Boolean,
    panelOpen: Boolean,
    hasOverlay: Boolean,
    hasMoreMenu: Boolean
): Pair<Boolean, Boolean> {
    val active = hostVisible && (hasOverlay || hasMoreMenu)
    return (panelOpen && active) to (!panelOpen && active)
}

@Composable
private fun AgentInternalBackEffect(
    hostVisible: Boolean,
    hasOverlay: Boolean,
    hasMoreMenu: Boolean,
    onDismissOverlay: () -> Unit,
    onDismissMoreMenu: () -> Unit
) {
    val panelOpen = LocalPanelOpen.current
    val (panelBackEnabled, activityBackEnabled) = resolveAgentInternalBackEnabled(
        hostVisible = hostVisible,
        panelOpen = panelOpen,
        hasOverlay = hasOverlay,
        hasMoreMenu = hasMoreMenu
    )
    val handleDismiss by rememberUpdatedState {
        if (hasOverlay) onDismissOverlay() else onDismissMoreMenu()
    }
    PanelBackEffect(
        priority = OverlayBackRegistry.PRIORITY_AGENT_OVERLAY,
        ownerKeyPrefix = "panel.ai_overlay",
        enabled = panelBackEnabled
    ) {
        handleDismiss()
        true
    }
    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(enabled = activityBackEnabled) { handleDismiss() }
    }
}

private class AgentStageUiState(
    val inputText: String,
    val pendingAttachment: CapturedScreenAttachment?,
    val messages: List<com.example.globalminusone.data.agent.AgentChatUiMessage>,
    val busy: Boolean,
    val undoTitle: String?,
    val activeSessionId: String = "",
    val activeSessionTitle: String = "当前对话"
)

@Composable
private fun SelfAgentMainStage(
    repository: MinusOneRepository,
    showDiagnostics: Boolean,
    compact: Boolean,
    returnTarget: AiCaptureReturnTarget,
    callbacks: AgentChatCallbacks,
    uiState: AgentStageUiState,
    onInputChange: (String) -> Unit,
    onAttachmentChange: (CapturedScreenAttachment?) -> Unit,
    onSubmit: (String) -> Unit,
    onOpenSessions: () -> Unit,
    onOpenReader: (Long, AgentReaderTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    if (showDiagnostics) {
        RuntimeDiagnosticsPanel(
            repository = repository,
            onAskAiToAnalyze = onSubmit,
            modifier = modifier,
            compact = compact
        )
        return
    }
    val actions = remember(uiState.busy, repository, callbacks, onOpenReader) {
        AgentBubbleActions(
            onConfirmActions = { id ->
                SelfAgentOrchestrator.launchConfirmMessageActions(context, repository, id, callbacks.onOpenPanelPod)
            },
            onDismissActions = { id -> SelfAgentOrchestrator.dismissMessageActions(id, context) },
            onRegenerateLast = { scope.launch { SelfAgentOrchestrator.regenerateLastReply(context, repository) } },
            isLastAssistant = false,
            isBusy = uiState.busy,
            onEditPrompt = { onInputChange(it) },
            onOpenReader = onOpenReader
        )
    }
    val pool by AiModelPoolStore.config.collectAsState()
    val visionOn = remember(pool) {
        val active = AiModelPoolPolicy.resolveActiveTarget(pool, AiUsageSlot.AGENT)
        active != null && resolveEffectiveCapabilities(active.profile, active.model).supportsVision
    }
    Column(modifier = modifier.fillMaxSize()) {
        AgentConversationArea(
            repository, uiState.activeSessionId, uiState.activeSessionTitle,
            uiState.messages, uiState.busy, uiState.undoTitle, onSubmit,
            onOpenSessions = onOpenSessions,
            onUndo = { scope.launch {
                val res = SelfAgentOrchestrator.undoLastMutation(context, repository)
                Toast.makeText(context, res.getOrElse { it.message ?: "撤销失败" }, Toast.LENGTH_SHORT).show()
            } },
            bubbleActions = actions, modifier = Modifier.weight(1f)
        )
        AgentModernComposer(
            inputText = uiState.inputText, onInputChange = onInputChange, busy = uiState.busy,
            attachment = uiState.pendingAttachment,
            onCaptureAction = { handleAgentCaptureAction(context, it, returnTarget, callbacks.onBeforeCaptureLaunch, onAttachmentChange) },
            onPrimaryOrClear = { submitOrStopComposer(it, uiState.busy, uiState.inputText, onAttachmentChange, onSubmit) },
            supportsVision = visionOn,
            onPasteClipboard = { pasteClipboardToComposer(context, uiState.inputText, onInputChange) }
        )
    }
}

private fun submitOrStopComposer(
    clearOnly: Boolean, busy: Boolean, text: String,
    onAttach: (CapturedScreenAttachment?) -> Unit, onSubmit: (String) -> Unit
) {
    if (clearOnly) onAttach(null) else if (busy) SelfAgentOrchestrator.stopActiveGeneration() else onSubmit(text)
}

private fun pasteClipboardToComposer(context: Context, currentText: String, onInputChange: (String) -> Unit) {
    val clip = com.example.globalminusone.system.readPrimaryClipTextSafely(context).trim()
    if (clip.isEmpty()) Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
    else onInputChange(if (currentText.isBlank()) clip else "$currentText\n$clip")
}

private fun handleAgentCaptureAction(
    context: Context,
    mode: AiCaptureMode?,
    returnTarget: AiCaptureReturnTarget,
    onBeforeCaptureLaunch: () -> Unit,
    onAttach: (CapturedScreenAttachment) -> Unit
) {
    when (mode) {
        null -> {
            val snap = ScreenCaptureAiBridge.latestSnapshot.value
            if (snap == null) Toast.makeText(context, "暂无近期截屏或识屏结果", Toast.LENGTH_SHORT).show()
            else onAttach(snap)
        }
        AiCaptureMode.LOCAL_IMAGE, AiCaptureMode.LOCAL_FILE -> {
            val sid = SelfAgentOrchestrator.activeSessionId.value
            if (returnTarget.isPanelOverlayTarget) onBeforeCaptureLaunch()
            launchAiAttachmentPicker(
                context, isImage = mode == AiCaptureMode.LOCAL_IMAGE, returnTarget = returnTarget, targetSessionId = sid
            )
        }
        AiCaptureMode.REGION_IMAGE, AiCaptureMode.REGION_OCR_TEXT -> {
            ScreenCaptureAiBridge.requestCapture(mode, returnTarget, targetSessionId = SelfAgentOrchestrator.activeSessionId.value)
            onBeforeCaptureLaunch()
            OverlayService.start(context, OverlayService.ACTION_REGION_SCREENSHOT)
        }
    }
}

@Composable
private fun AgentActiveOverlayHost(
    context: Context,
    overlay: AgentActiveOverlay,
    overlayBusy: Boolean,
    overlayDirty: Boolean,
    sessions: List<AgentSessionSummary>,
    activeSessionId: String,
    sessionMessages: List<AgentChatUiMessage>,
    privacy: AgentPrivacySettings,
    saConfig: ScreenAssistantConfig,
    onClearReaderTarget: () -> Unit,
    onOverlayDirtyChange: (Boolean) -> Unit,
    onOverlayBusyChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val title = when (overlay) {
        AgentActiveOverlay.SESSIONS -> "历史会话 (${sessions.size})"
        AgentActiveOverlay.PRIVACY -> "隐私与模块读取授权"
        AgentActiveOverlay.MODEL_POOL -> "模型池与接口管理"
        AgentActiveOverlay.USAGE_STATS -> "Tokens 与费用统计"
        AgentActiveOverlay.PARAMS -> "模型参数与思考强度"
        AgentActiveOverlay.NONE -> ""
    }
    AgentOverlayScrimCard(
        title = title,
        onDismiss = onDismiss,
        busy = overlayBusy,
        dismissOnClickOutside = !overlayBusy && !overlayDirty
    ) {
        when (overlay) {
            AgentActiveOverlay.SESSIONS -> AgentSessionsOverlayBody(
                sessions = sessions,
                activeSessionId = activeSessionId,
                onNewSession = { onClearReaderTarget(); SelfAgentOrchestrator.startNewSession(context); onDismiss() },
                onSelectSession = { onClearReaderTarget(); SelfAgentOrchestrator.switchSession(context, it); onDismiss() },
                onDeleteSession = { onClearReaderTarget(); SelfAgentOrchestrator.deleteSession(context, it) }
            )
            AgentActiveOverlay.PRIVACY -> AgentPrivacyOverlayBody(
                privacy = privacy,
                hasMessages = sessionMessages.isNotEmpty(),
                onUpdatePrivacy = { SelfAgentOrchestrator.updatePrivacy(context, it) },
                onStartFreshSession = { onClearReaderTarget(); SelfAgentOrchestrator.startNewSession(context); onDismiss() }
            )
            AgentActiveOverlay.MODEL_POOL -> AgentModelPoolOverlayBody(
                saConfig = saConfig,
                onDirtyStateChange = onOverlayDirtyChange,
                onBusyStateChange = onOverlayBusyChange
            )
            AgentActiveOverlay.USAGE_STATS -> AgentUsageOverlayBody(sessionMessages)
            AgentActiveOverlay.PARAMS -> AgentParamsOverlayBody()
            AgentActiveOverlay.NONE -> {}
        }
    }
}
