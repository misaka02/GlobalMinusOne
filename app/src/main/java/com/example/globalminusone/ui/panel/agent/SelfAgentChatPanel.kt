package com.example.globalminusone.ui.panel.agent

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.agent.AgentBubbleActions
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.ai.AiCaptureMode
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.launch

/** Ground-up editorial Self-Agent & Offline Diagnostics workspace shared across Settings, Window & SubPanel. */
@Composable
internal fun SelfAgentChatPanel(
    repository: MinusOneRepository,
    modifier: Modifier = Modifier,
    initialShowDiagnostics: Boolean = false,
    compact: Boolean = false,
    returnTarget: AiCaptureReturnTarget = AiCaptureReturnTarget.SETTINGS_AI,
    callbacks: AgentChatCallbacks = AgentChatCallbacks()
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
    val deliveredCapture by ScreenCaptureAiBridge.deliveredAttachment.collectAsState()
    val panelAiWindow by ScreenCaptureAiBridge.panelAiWindow.collectAsState()

    var showDiagnostics by remember(initialShowDiagnostics) { mutableStateOf(initialShowDiagnostics) }
    var activeOverlay by remember { mutableStateOf(AgentActiveOverlay.NONE) }
    var inputText by remember { mutableStateOf("") }
    var pendingAttachment by remember { mutableStateOf<CapturedScreenAttachment?>(null) }

    LaunchedEffect(context) { SelfAgentOrchestrator.ensureSessionsLoaded(context); SelfAgentOrchestrator.loadPrivacy(context) }
    LaunchedEffect(deliveredCapture) {
        if (deliveredCapture != null) { pendingAttachment = ScreenCaptureAiBridge.consumeDeliveredAttachment(); showDiagnostics = false }
    }
    LaunchedEffect(panelAiWindow.requestToken) {
        ScreenCaptureAiBridge.consumePanelAiPrefill().takeIf { it.isNotEmpty() }?.let { inputText = it; showDiagnostics = false }
    }

    fun submitQuery(prompt: String) {
        val text = prompt.trim()
        if (busy || (text.isEmpty() && pendingAttachment == null)) return
        val att = pendingAttachment; pendingAttachment = null; inputText = ""
        scope.launch { SelfAgentOrchestrator.sendUserMessage(context, repository, text, att) }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            AgentSlimTopBar(
                saConfig = saConfig, showDiagnostics = showDiagnostics,
                onSelectMode = { showDiagnostics = it },
                onNewChat = { SelfAgentOrchestrator.startNewSession(context) },
                onOpenOverlay = { activeOverlay = it },
                onPopOutLarge = callbacks.onPopOutLargeWindow
            )
            SelfAgentMainStage(
                repository = repository,
                showDiagnostics = showDiagnostics,
                compact = compact,
                returnTarget = returnTarget,
                callbacks = callbacks,
                uiState = AgentStageUiState(inputText, pendingAttachment, messages, busy, undoSnap?.description),
                onInputChange = { inputText = it },
                onAttachmentChange = { pendingAttachment = it },
                onSubmit = { showDiagnostics = false; submitQuery(it) },
                modifier = Modifier.weight(1f)
            )
        }
        if (activeOverlay != AgentActiveOverlay.NONE) {
            AgentActiveOverlayHost(context, activeOverlay, sessions, activeSessionId, privacy, saConfig) {
                activeOverlay = AgentActiveOverlay.NONE
            }
        }
    }
}

private data class AgentStageUiState(
    val inputText: String,
    val pendingAttachment: CapturedScreenAttachment?,
    val messages: List<com.example.globalminusone.data.agent.AgentChatUiMessage>,
    val busy: Boolean,
    val undoTitle: String?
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
    Column(modifier = modifier.fillMaxSize()) {
        AgentConversationArea(
            repository = repository,
            messages = uiState.messages,
            busy = uiState.busy,
            undoTitle = uiState.undoTitle,
            onStarterClick = onSubmit,
            onUndo = {
                val res = SelfAgentOrchestrator.undoLastMutation(context, repository)
                Toast.makeText(context, res.getOrElse { it.message ?: "撤销失败" }, Toast.LENGTH_SHORT).show()
            },
            bubbleActions = AgentBubbleActions(
                onConfirmActions = { id ->
                    scope.launch { SelfAgentOrchestrator.confirmMessageActions(context, repository, id, callbacks.onOpenPanelPod) }
                },
                onDismissActions = SelfAgentOrchestrator::dismissMessageActions,
                onRegenerateLast = { scope.launch { SelfAgentOrchestrator.regenerateLastReply(context, repository) } },
                isLastAssistant = false,
                isBusy = uiState.busy
            ),
            modifier = Modifier.weight(1f)
        )
        AgentModernComposer(
            inputText = uiState.inputText,
            onInputChange = onInputChange,
            busy = uiState.busy,
            attachment = uiState.pendingAttachment,
            onCaptureAction = { mode ->
                handleAgentCaptureAction(context, mode, returnTarget, callbacks.onBeforeCaptureLaunch) {
                    onAttachmentChange(it)
                }
            },
            onPrimaryOrClear = { clearOnly ->
                when {
                    clearOnly -> onAttachmentChange(null)
                    uiState.busy -> SelfAgentOrchestrator.stopActiveGeneration()
                    else -> onSubmit(uiState.inputText)
                }
            }
        )
    }
}

private fun handleAgentCaptureAction(
    context: Context,
    mode: AiCaptureMode?,
    returnTarget: AiCaptureReturnTarget,
    onBeforeCaptureLaunch: () -> Unit,
    onAttach: (CapturedScreenAttachment) -> Unit
) {
    if (mode == null) {
        val snap = ScreenCaptureAiBridge.latestSnapshot.value
        if (snap == null) Toast.makeText(context, "暂无近期截屏或识屏结果", Toast.LENGTH_SHORT).show()
        else onAttach(snap)
    } else {
        onBeforeCaptureLaunch()
        ScreenCaptureAiBridge.requestCapture(mode, returnTarget)
        OverlayService.start(context, OverlayService.ACTION_REGION_SCREENSHOT)
    }
}

@Composable
private fun AgentActiveOverlayHost(
    context: Context,
    overlay: AgentActiveOverlay,
    sessions: List<AgentSessionSummary>,
    activeSessionId: String,
    privacy: AgentPrivacySettings,
    saConfig: ScreenAssistantConfig,
    onDismiss: () -> Unit
) {
    val title = when (overlay) {
        AgentActiveOverlay.SESSIONS -> "历史会话 (${sessions.size})"
        AgentActiveOverlay.PRIVACY -> "隐私与模块读取授权"
        AgentActiveOverlay.MODEL_POOL -> "模型池与接口管理"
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
            AgentActiveOverlay.PRIVACY -> AgentPrivacyOverlayBody(privacy) {
                SelfAgentOrchestrator.updatePrivacy(context, it)
            }
            AgentActiveOverlay.MODEL_POOL -> AgentModelPoolOverlayBody(saConfig)
            AgentActiveOverlay.NONE -> {}
        }
    }
}
