package com.example.globalminusone.ui.panel.agent

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.core.async.runCatchingCancellable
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
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.system.agent.AgentSendResult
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
import com.example.globalminusone.ui.panel.LocalPanelModalHostOrNull
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.panel.PanelBackEffect
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.cards.LocalPanelOpen
import com.example.globalminusone.ui.shared.GmoButtonTone
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoTextButton
import com.example.globalminusone.ui.shared.GmoTonalButton
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface PendingAgentOverlayAction {
    data class SwitchOverlay(val target: AgentActiveOverlay) : PendingAgentOverlayAction
    data object ToggleMoreMenu : PendingAgentOverlayAction
    data object StartNewChat : PendingAgentOverlayAction
    data class SelectMode(val showDiagnostics: Boolean) : PendingAgentOverlayAction
    data class CloseHostWindow(
        val onConfirmedClose: () -> Unit,
        val onRejected: () -> Unit
    ) : PendingAgentOverlayAction {
        constructor(onConfirmedClose: () -> Unit) : this(onConfirmedClose, {})
    }
}

@androidx.compose.runtime.Stable
internal class AgentHostCloseBridge {
    private var nextToken = 0L
    private var activeToken = 0L
    private var boundHandler: ((onConfirmedClose: () -> Unit, onRejected: () -> Unit) -> Unit)? = null
    internal var requestClose: (((() -> Unit)) -> Unit)? = null

    fun bind(handler: (onConfirmedClose: () -> Unit, onRejected: () -> Unit) -> Unit): Long {
        val token = ++nextToken
        activeToken = token
        boundHandler = handler
        return token
    }

    fun unbind(token: Long) {
        if (activeToken == token) {
            activeToken = 0L
            boundHandler = null
        }
    }

    fun requestHostClose(onConfirmedClose: () -> Unit) {
        requestHostClose(onConfirmedClose, onRejected = {})
    }

    fun requestHostClose(
        onConfirmedClose: () -> Unit,
        onRejected: () -> Unit
    ) {
        val outcomeHandler = boundHandler
        if (outcomeHandler != null) {
            outcomeHandler(onConfirmedClose, onRejected)
            return
        }
        val legacyHandler = requestClose
        if (legacyHandler != null) legacyHandler(onConfirmedClose) else onConfirmedClose()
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

internal enum class AgentPrefillDecision {
    IGNORE,
    APPLY_DIRECTLY,
    CONFIRM_OVERWRITE
}

internal fun resolveIncomingAgentPrefill(currentDraft: String, incomingPrefill: String): AgentPrefillDecision {
    val cleanIncoming = incomingPrefill.trim()
    if (cleanIncoming.isEmpty()) return AgentPrefillDecision.IGNORE
    val cleanCurrent = currentDraft.trim()
    return when {
        cleanCurrent.isEmpty() || cleanCurrent == cleanIncoming -> AgentPrefillDecision.APPLY_DIRECTLY
        else -> AgentPrefillDecision.CONFIRM_OVERWRITE
    }
}

internal fun resolveAgentOverlayBusyMessage(action: PendingAgentOverlayAction): String = when (action) {
    is PendingAgentOverlayAction.CloseHostWindow -> "正在保存模型配置，请稍候再关闭"
    else -> "正在处理模型池操作，请稍候"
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
    var submittingPrompt by remember { mutableStateOf(false) }
    var pendingDiscardAction by remember { mutableStateOf<PendingAgentOverlayAction?>(null) }
    var pendingPrefillPrompt by remember { mutableStateOf<String?>(null) }
    var lastBusyToastAtMs by remember { mutableLongStateOf(0L) }
    val showDiagnostics = externalShowDiagnostics ?: internalShowDiagnostics
    val activeOverlay = externalOverlay ?: internalOverlay
    val visibleReaderMsg = resolveVisibleAgentReaderMessage(readerTarget, messages)
    val draft = rememberSessionDraftState(activeSessionId)
    val effectiveBusy = busy || submittingPrompt
    val setDiag: (Boolean) -> Unit = { internalShowDiagnostics = it; onDiagnosticsChange(it) }
    val dismissPendingDiscard: () -> Unit = {
        val cancelled = pendingDiscardAction
        pendingDiscardAction = null
        (cancelled as? PendingAgentOverlayAction.CloseHostWindow)?.onRejected?.invoke()
    }
    val commitOverlay: (AgentActiveOverlay) -> Unit = { next ->
        if (next != AgentActiveOverlay.MODEL_POOL) {
            overlayDirty = false
            overlayBusy = false
            dismissPendingDiscard()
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
                (action as? PendingAgentOverlayAction.CloseHostWindow)?.onRejected?.invoke()
                lastBusyToastAtMs = showThrottledAgentBusyToast(context, lastBusyToastAtMs, action)
            }
            is AgentOverlayGuardDecision.RequireDiscardConfirm -> {
                dismissPendingDiscard()
                pendingDiscardAction = decision.pendingAction
            }
            is AgentOverlayGuardDecision.Proceed -> executeAction(decision.action)
        }
    }
    BindAgentHostCloseBridge(hostCloseBridge, dispatchOverlayAction)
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
            dismissPendingDiscard()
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
        setDiag = setDiag,
        onPrefillConflict = { incoming -> pendingPrefillPrompt = incoming }
    )
    AgentInternalBackEffect(
        hostVisible = hostVisible,
        hasOverlay = visibleReaderMsg != null || activeOverlay != AgentActiveOverlay.NONE || pendingPrefillPrompt != null,
        hasMoreMenu = moreMenuOpen,
        onDismissOverlay = {
            if (pendingPrefillPrompt != null) {
                pendingPrefillPrompt = null
            } else {
                handleAgentOverlayBack(
                    hasVisibleReader = visibleReaderMsg != null,
                    hasPendingDiscard = pendingDiscardAction != null,
                    overlayBusy = overlayBusy,
                    onClearReader = { readerTarget = null },
                    onCancelDiscard = dismissPendingDiscard,
                    onDismissOverlay = requestDismissOverlay
                )
            }
        },
        onDismissMoreMenu = { moreMenuOpen = false }
    )
    val visibleUndoTitle = undoSnap?.takeIf { it.targetSessionId.isBlank() || it.targetSessionId == activeSessionId }?.description
    val activeSessionTitle = sessions.firstOrNull { it.id == activeSessionId }?.title
        ?: com.example.globalminusone.system.agent.SelfAgentSessionStore.deriveTitle(messages)
    AgentPanelFrame(
        repository = repository, showDiagnostics = showDiagnostics, compact = compact, returnTarget = returnTarget,
        callbacks = callbacks, windowActions = windowActions, saConfig = saConfig,
        uiState = AgentStageUiState(draft.text, draft.attachment, messages, effectiveBusy, visibleUndoTitle, activeSessionId, activeSessionTitle),
        activeOverlay = activeOverlay, overlayBusy = overlayBusy, overlayDirty = overlayDirty,
        moreMenuOpen = moreMenuOpen, readerTarget = readerTarget, visibleReaderMsg = visibleReaderMsg,
        sessions = sessions, activeSessionId = activeSessionId, privacy = privacy,
        onInputChange = { draft.text = it },
        onAttachmentChange = { draft.attachment = it },
        onSubmit = { prompt ->
            val sid = SelfAgentOrchestrator.activeSessionId.value
            launchAgentPromptSubmit(
                prompt = prompt,
                busy = effectiveBusy,
                pendingAttachment = draft.attachment,
                draft = draft,
                submittedSessionId = sid,
                context = context,
                repository = repository,
                scope = scope,
                onSubmittingChange = { submittingPrompt = it },
                onAccepted = {
                    draft.clearSubmitted(sid)
                    setDiag(false)
                }
            )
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
    AgentPanelPendingDialogs(
        pendingDiscardAction = pendingDiscardAction,
        overlayBusy = overlayBusy,
        pendingPrefillPrompt = pendingPrefillPrompt,
        draft = draft,
        onConfirmDiscard = { actionToRun ->
            pendingDiscardAction = null
            executeAction(actionToRun)
        },
        onDismissDiscard = dismissPendingDiscard,
        onSetDiag = setDiag,
        onClearPendingPrefill = { pendingPrefillPrompt = null }
    )
}

private fun showThrottledAgentBusyToast(
    context: Context,
    lastToastAtMs: Long,
    action: PendingAgentOverlayAction
): Long {
    val now = SystemClock.elapsedRealtime()
    if (now - lastToastAtMs >= 1_200L) {
        Toast.makeText(context, resolveAgentOverlayBusyMessage(action), Toast.LENGTH_SHORT).show()
        return now
    }
    return lastToastAtMs
}

@Composable
private fun BindAgentHostCloseBridge(
    hostCloseBridge: AgentHostCloseBridge?,
    dispatchOverlayAction: (PendingAgentOverlayAction) -> Unit
) {
    val latestDispatch by rememberUpdatedState(dispatchOverlayAction)
    DisposableEffect(hostCloseBridge) {
        val token = hostCloseBridge?.bind { onConfirmed, onRejected ->
            latestDispatch(PendingAgentOverlayAction.CloseHostWindow(onConfirmed, onRejected))
        }
        onDispose {
            if (hostCloseBridge != null && token != null) hostCloseBridge.unbind(token)
        }
    }
}

@Composable
private fun AgentPanelPendingDialogs(
    pendingDiscardAction: PendingAgentOverlayAction?,
    overlayBusy: Boolean,
    pendingPrefillPrompt: String?,
    draft: SessionDraftState,
    onConfirmDiscard: (PendingAgentOverlayAction) -> Unit,
    onDismissDiscard: () -> Unit,
    onSetDiag: (Boolean) -> Unit,
    onClearPendingPrefill: () -> Unit
) {
    pendingDiscardAction?.let { actionToRun ->
        AgentDiscardOverlayConfirmDialog(
            busy = overlayBusy,
            onConfirm = { onConfirmDiscard(actionToRun) },
            onDismiss = onDismissDiscard
        )
    }
    pendingPrefillPrompt?.let { incoming ->
        AgentPrefillConflictDialog(
            incomingPrompt = incoming,
            onReplace = {
                draft.switchTo(SelfAgentOrchestrator.activeSessionId.value)
                draft.text = incoming
                onSetDiag(false)
                onClearPendingPrefill()
            },
            onAppend = {
                draft.switchTo(SelfAgentOrchestrator.activeSessionId.value)
                draft.text = if (draft.text.isBlank()) incoming else "${draft.text.trimEnd()}\n\n$incoming"
                onSetDiag(false)
                onClearPendingPrefill()
            },
            onKeepCurrent = onClearPendingPrefill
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
    setDiag: (Boolean) -> Unit,
    onPrefillConflict: (String) -> Unit
) {
    val latestSetDiag by rememberUpdatedState(setDiag)
    val latestConsumePrefill by rememberUpdatedState(onConsumePrefillPrompt)
    val latestPrefillConflict by rememberUpdatedState(onPrefillConflict)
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
            draft.switchTo(activeId)
            if (targetSid == activeId) {
                draft.attachment = item
                latestSetDiag(false)
            } else {
                draft.attachBySession[targetSid] = item
            }
        }
    }
    LaunchedEffect(requestToken, sessionsReady) {
        if (sessionsReady) {
            ScreenCaptureAiBridge.consumePanelAiPrefill().takeIf { it.isNotEmpty() }?.let { incoming ->
                applyIncomingPrefillToDraft(draft, incoming, latestSetDiag, latestPrefillConflict)
            }
        }
    }
    LaunchedEffect(initialPrefillPrompt, prefillNonce, sessionsReady) {
        if (sessionsReady && initialPrefillPrompt.isNotBlank()) {
            applyIncomingPrefillToDraft(draft, initialPrefillPrompt, latestSetDiag, latestPrefillConflict)
            latestConsumePrefill()
        }
    }
}

private fun applyIncomingPrefillToDraft(
    draft: SessionDraftState,
    incoming: String,
    setDiag: (Boolean) -> Unit,
    onPrefillConflict: (String) -> Unit
) {
    draft.switchTo(SelfAgentOrchestrator.activeSessionId.value)
    when (resolveIncomingAgentPrefill(draft.text, incoming)) {
        AgentPrefillDecision.IGNORE -> Unit
        AgentPrefillDecision.APPLY_DIRECTLY -> {
            draft.text = incoming
            setDiag(false)
        }
        AgentPrefillDecision.CONFIRM_OVERWRITE -> onPrefillConflict(incoming)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentPrefillConflictDialog(
    incomingPrompt: String,
    onReplace: () -> Unit,
    onAppend: () -> Unit,
    onKeepCurrent: () -> Unit
) {
    val preview = incomingPrompt.trim().replace('\n', ' ').take(80)
    val body = "输入框中已有尚未发送的草稿，外部请求预填：\n「$preview${if (incomingPrompt.trim().length > 80) "…" else ""}」\n\n请选择处理方式："
    if (LocalPanelModalHostOrNull.current != null) {
        PanelAlertDialog(
            onDismissRequest = onKeepCurrent,
            title = { Text("保留现有输入草稿？") },
            text = { Text(body) },
            confirmButton = {
                GmoTonalButton(tone = GmoButtonTone.PRIMARY, onClick = onAppend) { Text("追加到末尾") }
            },
            dismissButton = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    GmoTextButton(onClick = onKeepCurrent) { Text("保留当前") }
                    GmoTextButton(onClick = onReplace) { Text("替换草稿") }
                }
            }
        )
    } else {
        WorkspaceDialogFrame(
            title = "保留现有输入草稿？",
            onDismiss = onKeepCurrent,
            confirmButton = {
                GmoTonalButton(tone = GmoButtonTone.PRIMARY, onClick = onAppend) { Text("追加到末尾") }
            },
            dismissButton = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    GmoTextButton(onClick = onKeepCurrent) { Text("保留当前") }
                    GmoTextButton(onClick = onReplace) { Text("替换草稿") }
                }
            }
        ) { Text(body) }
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
        switchTo(activeSessionIdProvider())
        textBySession.remove(submittedId)
        attachBySession.remove(submittedId)
        if (lastSessionId == submittedId) clearCurrent()
    }

    /**
     * Losslessly restores a failed submission's text and attachment for [submittedId]
     * without overwriting any newer content the user already typed or attached.
     */
    fun restoreIfEmpty(
        submittedId: String,
        submittedText: String,
        submittedAttachment: CapturedScreenAttachment?
    ) {
        switchTo(activeSessionIdProvider())
        if (lastSessionId == submittedId) {
            if (text.isEmpty() && submittedText.isNotEmpty()) text = submittedText
            if (attachment == null && submittedAttachment != null) attachment = submittedAttachment
        } else {
            if (textBySession[submittedId].isNullOrEmpty() && submittedText.isNotEmpty()) {
                textBySession[submittedId] = submittedText
            }
            if (attachBySession[submittedId] == null && submittedAttachment != null) {
                attachBySession[submittedId] = submittedAttachment
            }
        }
    }

    fun pruneDeletedSessions(validSessionIds: Set<String>) {
        switchTo(activeSessionIdProvider())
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
    val state = remember { SessionDraftState { SelfAgentOrchestrator.activeSessionId.value } }
    LaunchedEffect(activeSessionId) { state.switchTo(activeSessionId) }
    return state
}

internal suspend fun executeAgentPromptSubmitWithDraftProtection(
    prompt: String,
    pendingAttachment: CapturedScreenAttachment?,
    submittedSessionId: String,
    draft: SessionDraftState,
    onAccepted: () -> Unit,
    sendAction: suspend (cleanText: String, attachment: CapturedScreenAttachment?, onTurnAccepted: () -> Unit) -> AgentSendResult
): AgentSendResult? {
    val cleanText = prompt.trim()
    if (cleanText.isEmpty() && pendingAttachment == null) return null
    var accepted = false
    val result = runCatchingCancellable {
        sendAction(cleanText, pendingAttachment) {
            accepted = true
            onAccepted()
        }
    }.getOrElse { err ->
        AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AGENT_SUBMIT_FAIL", err.message.orEmpty().take(120))
        if (accepted) draft.restoreIfEmpty(submittedSessionId, prompt, pendingAttachment)
        return AgentSendResult(
            outcome = com.example.globalminusone.system.agent.AgentSendOutcome.FAILED_PRECONDITION,
            acceptedIntoConversation = accepted,
            errorMessage = err.message ?: "发送失败"
        )
    }
    if (!result.succeeded) {
        draft.restoreIfEmpty(submittedSessionId, prompt, pendingAttachment)
    }
    return result
}

private fun launchAgentPromptSubmit(
    prompt: String,
    busy: Boolean,
    pendingAttachment: CapturedScreenAttachment?,
    draft: SessionDraftState,
    submittedSessionId: String,
    context: Context,
    repository: MinusOneRepository,
    scope: kotlinx.coroutines.CoroutineScope,
    onSubmittingChange: (Boolean) -> Unit,
    onAccepted: () -> Unit
) {
    val text = prompt.trim()
    if (busy || (text.isEmpty() && pendingAttachment == null)) return
    onSubmittingChange(true)
    scope.launch {
        try {
            val res = executeAgentPromptSubmitWithDraftProtection(
                prompt = prompt,
                pendingAttachment = pendingAttachment,
                submittedSessionId = submittedSessionId,
                draft = draft,
                onAccepted = onAccepted,
                sendAction = { cleanText, attachment, notifyAccepted ->
                    SelfAgentOrchestrator.sendUserMessage(
                        context = context,
                        repository = repository,
                        userText = cleanText,
                        attachment = attachment,
                        onTurnAccepted = {
                            scope.launch(Dispatchers.Main.immediate) { notifyAccepted() }
                        }
                    )
                }
            )
            if (res != null && !res.succeeded && !res.acceptedIntoConversation && !res.errorMessage.isNullOrBlank()) {
                withContext(Dispatchers.Main.immediate) {
                    Toast.makeText(context, "已保留草稿：${res.errorMessage}", Toast.LENGTH_LONG).show()
                }
            }
        } finally {
            onSubmittingChange(false)
        }
    }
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
