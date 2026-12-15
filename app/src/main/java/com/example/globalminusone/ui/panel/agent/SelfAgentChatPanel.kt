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
import com.example.globalminusone.ui.panel.PanelModalBackHandler
import com.example.globalminusone.ui.panel.cards.LocalPanelOpen
import kotlinx.coroutines.launch

/** Ground-up editorial Self-Agent & Offline Diagnostics workspace shared across Settings, Window & SubPanel. */
@Suppress("LongParameterList")
@Composable
internal fun SelfAgentChatPanel(
    repository: MinusOneRepository,
    modifier: Modifier = Modifier,
    initialShowDiagnostics: Boolean = false,
    compact: Boolean = false,
    returnTarget: AiCaptureReturnTarget = AiCaptureReturnTarget.SETTINGS_AI,
    callbacks: AgentChatCallbacks = AgentChatCallbacks(),
    windowActions: AgentWindowChromeActions = AgentWindowChromeActions(),
    externalShowDiagnostics: Boolean? = null,
    onDiagnosticsChange: (Boolean) -> Unit = {},
    externalOverlay: AgentActiveOverlay? = null,
    onOverlayChange: (AgentActiveOverlay) -> Unit = {}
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
    val showDiagnostics = externalShowDiagnostics ?: internalShowDiagnostics
    val activeOverlay = externalOverlay ?: internalOverlay
    val setDiag: (Boolean) -> Unit = { internalShowDiagnostics = it; onDiagnosticsChange(it) }
    val setOverlay: (AgentActiveOverlay) -> Unit = { internalOverlay = it; onOverlayChange(it) }
    val draft = rememberSessionDraftState(activeSessionId)

    LaunchedEffect(sessions, activeSessionId, sessionsReady) {
        if (sessionsReady) draft.pruneDeletedSessions(sessions.mapTo(HashSet()) { it.id } + activeSessionId)
    }
    BindAgentDraftEffects(context, sessionsReady, deliveredCapture, panelAiWindow.requestToken, draft, setDiag)
    AgentInternalBackEffect(
        readerTarget != null || activeOverlay != AgentActiveOverlay.NONE, moreMenuOpen,
        { if (readerTarget != null) readerTarget = null else setOverlay(AgentActiveOverlay.NONE) },
        { moreMenuOpen = false }
    )
    val visibleUndoTitle = undoSnap?.takeIf { it.targetSessionId.isBlank() || it.targetSessionId == activeSessionId }?.description
    val activeSessionTitle = sessions.firstOrNull { it.id == activeSessionId }?.title
        ?: com.example.globalminusone.system.agent.SelfAgentSessionStore.deriveTitle(messages)
    AgentPanelFrame(
        repository = repository, showDiagnostics = showDiagnostics, compact = compact, returnTarget = returnTarget,
        callbacks = callbacks, windowActions = windowActions, saConfig = saConfig,
        uiState = AgentStageUiState(draft.text, draft.attachment, messages, busy, visibleUndoTitle, activeSessionId, activeSessionTitle),
        activeOverlay = activeOverlay, moreMenuOpen = moreMenuOpen, readerTarget = readerTarget, sessions = sessions,
        activeSessionId = activeSessionId, privacy = privacy, onInputChange = { draft.text = it },
        onAttachmentChange = { draft.attachment = it },
        onSubmit = { prompt ->
            val sid = activeSessionId
            launchAgentPromptSubmit(prompt, busy, draft.attachment, context, repository, scope) {
                draft.clearSubmitted(sid); setDiag(false)
            }
        },
        onSelectMode = { moreMenuOpen = false; setDiag(it) },
        onNewChat = {
            moreMenuOpen = false; setDiag(false); setOverlay(AgentActiveOverlay.NONE); readerTarget = null
            SelfAgentOrchestrator.startNewSession(context)
            draft.switchTo(SelfAgentOrchestrator.activeSessionId.value); draft.clearCurrent()
        },
        onMoreMenuChange = { moreMenuOpen = it }, onOverlayChange = setOverlay,
        onReaderTargetChange = { readerTarget = it }, modifier = modifier
    )
}

@Suppress("LongParameterList")
@Composable
private fun BindAgentDraftEffects(
    context: Context,
    sessionsReady: Boolean,
    deliveredCapture: CapturedScreenAttachment?,
    requestToken: Long,
    draft: SessionDraftState,
    setDiag: (Boolean) -> Unit
) {
    val latestSetDiag by rememberUpdatedState(setDiag)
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

@Suppress("LongParameterList")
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

@Suppress("LongParameterList")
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
    moreMenuOpen: Boolean,
    readerTarget: AgentReaderTarget?,
    sessions: List<AgentSessionSummary>,
    activeSessionId: String,
    privacy: AgentPrivacySettings,
    onInputChange: (String) -> Unit,
    onAttachmentChange: (CapturedScreenAttachment?) -> Unit,
    onSubmit: (String) -> Unit,
    onSelectMode: (Boolean) -> Unit,
    onNewChat: () -> Unit,
    onMoreMenuChange: (Boolean) -> Unit,
    onOverlayChange: (AgentActiveOverlay) -> Unit,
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
                onOpenSessions = { onMoreMenuChange(false); onOverlayChange(AgentActiveOverlay.SESSIONS) },
                onOpenReader = { id, tab -> onReaderTargetChange(AgentReaderTarget(id, tab)) },
                modifier = Modifier.weight(1f)
            )
            AgentBottomDockBar(
                saConfig = saConfig, showDiagnostics = showDiagnostics, moreMenuOpen = moreMenuOpen,
                onSelectMode = onSelectMode, onNewChat = onNewChat,
                onOpenSessions = { onMoreMenuChange(false); onOverlayChange(AgentActiveOverlay.SESSIONS) },
                onToggleMoreMenu = { onOverlayChange(AgentActiveOverlay.NONE); onMoreMenuChange(!moreMenuOpen) },
                onOpenModelPool = { onMoreMenuChange(false); onOverlayChange(AgentActiveOverlay.MODEL_POOL) },
                paramsBadge = paramsBadge,
                onOpenParams = { onMoreMenuChange(false); onOverlayChange(AgentActiveOverlay.PARAMS) }
            )
        }
        if (moreMenuOpen) AgentMoreActionSheet(windowActions, onOverlayChange, onDismiss = { onMoreMenuChange(false) })
        if (activeOverlay != AgentActiveOverlay.NONE) {
            AgentActiveOverlayHost(context, activeOverlay, sessions, activeSessionId, uiState.messages, privacy, saConfig) {
                onOverlayChange(AgentActiveOverlay.NONE)
            }
        }
        val readerMsg = readerTarget?.let { tgt -> uiState.messages.firstOrNull { it.id == tgt.messageId } }
        if (readerTarget != null && readerMsg != null) {
            AgentReaderOverlay(
                message = readerMsg,
                initialTab = readerTarget.initialTab,
                onDismiss = { onReaderTargetChange(null) }
            )
        }
    }
}

@Composable
private fun AgentInternalBackEffect(
    hasOverlay: Boolean,
    hasMoreMenu: Boolean,
    onDismissOverlay: () -> Unit,
    onDismissMoreMenu: () -> Unit
) {
    val active = hasOverlay || hasMoreMenu
    val panelOpen = LocalPanelOpen.current
    val owner = remember { Any() }
    val handleDismiss by rememberUpdatedState {
        if (hasOverlay) onDismissOverlay() else onDismissMoreMenu()
    }
    DisposableEffect(panelOpen, active) {
        if (panelOpen && active) {
            PanelModalBackHandler.register(owner, PanelModalBackHandler.PRIORITY_DIALOG - 1) {
                handleDismiss()
                true
            }
        } else {
            PanelModalBackHandler.unregister(owner)
        }
        onDispose { PanelModalBackHandler.unregister(owner) }
    }
    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(enabled = !panelOpen && active) { handleDismiss() }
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

@Suppress("LongParameterList")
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

@Suppress("LongParameterList")
@Composable
private fun AgentActiveOverlayHost(
    context: Context,
    overlay: AgentActiveOverlay,
    sessions: List<AgentSessionSummary>,
    activeSessionId: String,
    sessionMessages: List<com.example.globalminusone.data.agent.AgentChatUiMessage>,
    privacy: AgentPrivacySettings,
    saConfig: ScreenAssistantConfig,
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
    AgentOverlayScrimCard(title = title, onDismiss = onDismiss) {
        when (overlay) {
            AgentActiveOverlay.SESSIONS -> AgentSessionsOverlayBody(
                sessions = sessions,
                activeSessionId = activeSessionId,
                onNewSession = { SelfAgentOrchestrator.startNewSession(context); onDismiss() },
                onSelectSession = { SelfAgentOrchestrator.switchSession(context, it); onDismiss() },
                onDeleteSession = { SelfAgentOrchestrator.deleteSession(context, it) }
            )
            AgentActiveOverlay.PRIVACY -> AgentPrivacyOverlayBody(
                privacy = privacy,
                hasMessages = sessionMessages.isNotEmpty(),
                onUpdatePrivacy = { SelfAgentOrchestrator.updatePrivacy(context, it) },
                onStartFreshSession = { SelfAgentOrchestrator.startNewSession(context); onDismiss() }
            )
            AgentActiveOverlay.MODEL_POOL -> AgentModelPoolOverlayBody(saConfig)
            AgentActiveOverlay.USAGE_STATS -> AgentUsageOverlayBody(sessionMessages)
            AgentActiveOverlay.PARAMS -> AgentParamsOverlayBody()
            AgentActiveOverlay.NONE -> {}
        }
    }
}
