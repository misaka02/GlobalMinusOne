package com.example.globalminusone.ui.panel.agent

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.shared.GmoButtonTone
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoTextButton
import com.example.globalminusone.ui.shared.GmoTonalButton
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.filterAndGroupAgentSessions
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.ResolvedAiTarget
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.shared.AiModelPoolEditorBody
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.SearchableAiModelPickerModal
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class AgentModelSwitchOutcome(
    val succeeded: Boolean,
    val startedNewSession: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Atomically persists an active agent model selection before optionally opening a new chat.
 * Persistence failures never clear or fork the user's current conversation.
 */
internal suspend fun executeActiveAgentModelSwitch(
    startNewSession: Boolean,
    selectModel: suspend () -> Boolean,
    onStartNewSession: () -> Unit
): AgentModelSwitchOutcome = runCatchingCancellable {
    val saved = selectModel()
    if (!saved) {
        AgentModelSwitchOutcome(
            succeeded = false,
            startedNewSession = false,
            errorMessage = "切换模型失败：未能保存配置，请重试"
        )
    } else {
        if (startNewSession) onStartNewSession()
        AgentModelSwitchOutcome(succeeded = true, startedNewSession = startNewSession)
    }
}.getOrElse { err ->
    val detail = err.message.orEmpty().ifBlank { err.javaClass.simpleName }
    AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AGENT_MODEL_SWITCH_FAIL", detail.take(120))
    AgentModelSwitchOutcome(
        succeeded = false,
        startedNewSession = false,
        errorMessage = "切换模型失败：$detail"
    )
}

internal fun shouldPromptCrossProviderSwitch(
    active: ResolvedAiTarget?,
    next: ResolvedAiTarget,
    hasMessages: Boolean
): Boolean = active != null && next.profile.id != active.profile.id && hasMessages

@Composable
internal fun ActiveModelSelectorPill(
    saConfig: ScreenAssistantConfig,
    onOpenModelPool: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val pool by AiModelPoolStore.config.collectAsState()
    LaunchedEffect(context, saConfig) {
        runCatchingCancellable {
            withContext(Dispatchers.IO) { AiModelPoolStore.ensureLoaded(context, saConfig) }
        }.onFailure { err ->
            AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AGENT_MODEL_LOAD_FAIL", err.message.orEmpty().take(120))
        }
    }
    val active = remember(pool) { AiModelPoolPolicy.resolveActiveTarget(pool, AiUsageSlot.AGENT) }
    val allChoices = remember(pool) { AiModelPoolPolicy.buildFlatModelChoices(pool, AiUsageSlot.AGENT) }
    var pickerOpen by remember { mutableStateOf(false) }
    var pendingProviderSwitch by remember { mutableStateOf<ResolvedAiTarget?>(null) }
    var switching by remember { mutableStateOf(false) }

    ModelSelectorPillChip(
        active = active,
        enabled = !switching,
        onClick = { if (!switching) pickerOpen = true },
        modifier = modifier
    )
    when {
        pendingProviderSwitch != null -> CrossProviderSwitchConfirmDialog(
            target = pendingProviderSwitch,
            busy = switching,
            onDismiss = { if (!switching) pendingProviderSwitch = null }
        ) { next, newChat ->
            if (!switching) {
                switching = true
                launchActiveModelSwitch(scope, context, appContext, next, newChat, { pendingProviderSwitch = null }) {
                    switching = false
                }
            }
        }
        pickerOpen -> SearchableAiModelPickerModal(
            slot = AiUsageSlot.AGENT,
            choices = allChoices,
            active = active,
            busy = switching,
            dismissOnSelect = false,
            onDismiss = { if (!switching) pickerOpen = false },
            onManage = { if (!switching) onOpenModelPool() },
            onSelect = { target ->
                if (!switching) {
                    switching = true
                    launchModelPickerSelection(
                        scope = scope,
                        context = context,
                        appContext = appContext,
                        active = active,
                        target = target,
                        onRequireCrossProviderConfirm = {
                            switching = false
                            pickerOpen = false
                            pendingProviderSwitch = target
                        },
                        onSwitched = { pickerOpen = false },
                        onFinished = { switching = false }
                    )
                }
            },
            dialogHost = { title, subtitle, onDialogDismiss, onDialogManage, body ->
                ActiveModelPickerDialogHost(title, subtitle, switching, onDialogDismiss, onDialogManage, body)
            }
        )
    }
}

private fun launchActiveModelSwitch(
    scope: kotlinx.coroutines.CoroutineScope,
    context: android.content.Context,
    appContext: android.content.Context,
    target: ResolvedAiTarget,
    startNewSession: Boolean,
    onSwitched: () -> Unit,
    onFinished: () -> Unit
) {
    scope.launch {
        try {
            val outcome = executeActiveAgentModelSwitch(
                startNewSession = startNewSession,
                selectModel = {
                    withContext(Dispatchers.IO) {
                        AiModelPoolStore.selectActiveModel(appContext, AiUsageSlot.AGENT, target.profile.id, target.model)
                    }
                },
                onStartNewSession = { SelfAgentOrchestrator.startNewSession(appContext) }
            )
            if (outcome.succeeded) {
                onSwitched()
            } else {
                Toast.makeText(
                    context,
                    outcome.errorMessage ?: "切换模型失败：未能保存配置，请重试",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } finally {
            onFinished()
        }
    }
}

private fun launchModelPickerSelection(
    scope: kotlinx.coroutines.CoroutineScope,
    context: android.content.Context,
    appContext: android.content.Context,
    active: ResolvedAiTarget?,
    target: ResolvedAiTarget,
    onRequireCrossProviderConfirm: () -> Unit,
    onSwitched: () -> Unit,
    onFinished: () -> Unit
) {
    scope.launch {
        val promptCross = runCatchingCancellable {
            SelfAgentOrchestrator.ensureSessionsLoaded(appContext)
            shouldPromptCrossProviderSwitch(active, target, SelfAgentOrchestrator.messages.value.isNotEmpty())
        }.getOrElse { err ->
            AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AGENT_SESSION_CHECK_FAIL", err.message.orEmpty().take(120))
            false
        }
        if (promptCross) {
            onRequireCrossProviderConfirm()
        } else {
            launchActiveModelSwitch(scope, context, appContext, target, false, onSwitched, onFinished)
        }
    }
}

@Composable
private fun ActiveModelPickerDialogHost(
    title: String,
    subtitle: String,
    switching: Boolean,
    onDialogDismiss: () -> Unit,
    onDialogManage: () -> Unit,
    body: @Composable () -> Unit
) {
    if (com.example.globalminusone.ui.panel.LocalPanelModalHostOrNull.current != null) {
        com.example.globalminusone.ui.panel.PanelAlertDialog(
            onDismissRequest = onDialogDismiss,
            dismissOnClickOutside = !switching,
            title = { Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = body,
            confirmButton = {
                GmoTextButton(enabled = !switching, onClick = { onDialogDismiss(); onDialogManage() }) {
                    Text("管理模型池")
                }
            },
            dismissButton = {
                GmoTextButton(enabled = !switching, onClick = onDialogDismiss) { Text("取消") }
            },
            allowScrollableChrome = false
        )
    } else {
        WorkspaceDialogFrame(
            title = title,
            subtitle = subtitle,
            onDismiss = onDialogDismiss,
            dismissOnClickOutside = !switching,
            dismissOnBackPress = !switching,
            confirmButton = {
                GmoTonalButton(
                    enabled = !switching,
                    tone = GmoButtonTone.PRIMARY,
                    onClick = { onDialogDismiss(); onDialogManage() }
                ) { Text("管理模型池") }
            },
            dismissButton = {
                GmoTextButton(enabled = !switching, onClick = onDialogDismiss) { Text("取消") }
            }
        ) { body() }
    }
}

@NonRestartableComposable
@Composable
private fun ModelSelectorPillChip(
    active: ResolvedAiTarget?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceWell,
        contentColor = gmo.textPrimary
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (!enabled) "正在切换模型…" else active?.let { "${it.profile.name} · ${it.model}" } ?: "配置模型",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) gmo.textPrimary else gmo.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(Icons.Rounded.ArrowDropDown, "切换模型", Modifier.size(16.dp), tint = gmo.textSecondary)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun CrossProviderSwitchConfirmDialog(
    target: ResolvedAiTarget?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (ResolvedAiTarget, Boolean) -> Unit
) {
    target ?: return
    val body = "当前对话已有上下文记录。继续留在当前会话并发送消息时，会将历史对话一并发送给新服务商「${target.profile.name}」。建议开启新对话隔离历史。"
    if (com.example.globalminusone.ui.panel.LocalPanelModalHostOrNull.current != null) {
        com.example.globalminusone.ui.panel.PanelAlertDialog(
            onDismissRequest = onDismiss,
            dismissOnClickOutside = !busy,
            title = { Text("切换至其他模型服务商") },
            text = { Text(body) },
            confirmButton = {
                GmoTonalButton(enabled = !busy, tone = GmoButtonTone.PRIMARY, onClick = { onConfirm(target, true) }) {
                    Text(if (busy) "切换中…" else "开启新对话")
                }
            },
            dismissButton = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    GmoTextButton(enabled = !busy, onClick = onDismiss) { Text("取消") }
                    GmoTextButton(enabled = !busy, onClick = { onConfirm(target, false) }) { Text("保留当前对话") }
                }
            }
        )
    } else {
        WorkspaceDialogFrame(
            title = "切换至其他模型服务商",
            onDismiss = onDismiss,
            dismissOnClickOutside = !busy,
            dismissOnBackPress = !busy,
            confirmButton = {
                GmoTonalButton(enabled = !busy, tone = GmoButtonTone.PRIMARY, onClick = { onConfirm(target, true) }) {
                    Text(if (busy) "切换中…" else "开启新对话")
                }
            },
            dismissButton = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    GmoTextButton(enabled = !busy, onClick = onDismiss) { Text("取消") }
                    GmoTextButton(enabled = !busy, onClick = { onConfirm(target, false) }) { Text("保留当前对话") }
                }
            }
        ) { Text(body) }
    }
}

@Composable
internal fun AgentMoreActionSheet(
    windowActions: AgentWindowChromeActions,
    onOpenOverlay: (AgentActiveOverlay) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gmo = GmoTheme.colors
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.34f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .imePadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
        val sheetMaxHeight = (maxHeight * 0.85f).coerceAtLeast(160.dp).coerceAtMost(460.dp)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = sheetMaxHeight)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}),
            shape = RoundedCornerShape(topStart = GmoMetricsDp.SHEET_RADIUS.dp, topEnd = GmoMetricsDp.SHEET_RADIUS.dp),
            color = gmo.sheetBg,
            contentColor = gmo.textPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MoreActionSheetRow(Icons.Rounded.History, "历史对话", "查看、切换或删除过往会话") {
                    onDismiss(); onOpenOverlay(AgentActiveOverlay.SESSIONS)
                }
                MoreActionSheetRow(Icons.Rounded.Tune, "模型参数与思考强度", "调节思考档位、温度、最大输出与上下文长度") {
                    onDismiss(); onOpenOverlay(AgentActiveOverlay.PARAMS)
                }
                MoreActionSheetRow(Icons.Rounded.Settings, "模型池与接口设置", "新增接口、拉取 /models、单价与连通测试") {
                    onDismiss(); onOpenOverlay(AgentActiveOverlay.MODEL_POOL)
                }
                MoreActionSheetRow(Icons.Rounded.Shield, "隐私读取授权", "管理便签、待办、剪贴板与中转站读取") {
                    onDismiss(); onOpenOverlay(AgentActiveOverlay.PRIVACY)
                }
                MoreActionSheetRow(Icons.Rounded.Payments, "Tokens 与费用统计", "查看本会话与全局今日/本月/累计消耗") {
                    onDismiss(); onOpenOverlay(AgentActiveOverlay.USAGE_STATS)
                }
                windowActions.onToggleExpand?.let { toggle ->
                    MoreActionSheetRow(
                        icon = if (windowActions.isExpanded) Icons.Rounded.SwapVert else Icons.Rounded.GridView,
                        title = if (windowActions.isExpanded) "还原悬浮尺寸" else "展开为大窗",
                        subtitle = if (windowActions.isExpanded) "恢复上次悬浮窗大小" else "在面板内放大操作空间",
                        onClick = { onDismiss(); toggle() }
                    )
                }
                windowActions.onPopOutLarge?.let { popOut ->
                    MoreActionSheetRow(Icons.Rounded.OpenInNew, "在设置独立全屏页打开", "切换到主设置全屏工作区", { onDismiss(); popOut() })
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun MoreActionSheetRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        contentColor = gmo.textPrimary
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, Modifier.size(18.dp), tint = gmo.accent)
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = gmo.textPrimary)
                Text(
                    subtitle,
                    fontSize = 10.5.sp,
                    color = gmo.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun AgentOverlayScrimCard(
    title: String,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    dismissOnClickOutside: Boolean = !busy,
    content: @Composable () -> Unit
) {
    val gmo = GmoTheme.colors
    val scrimDismissEnabled = !busy && dismissOnClickOutside
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.42f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { if (scrimDismissEnabled) onDismiss() }
            )
            .imePadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
        val cardMaxHeight = (maxHeight - 24.dp).coerceAtLeast(160.dp).coerceAtMost(460.dp)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .heightIn(max = cardMaxHeight)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}),
            shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
            color = gmo.sheetBg,
            contentColor = gmo.textPrimary
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AgentOverlayScrimHeader(title = title, busy = busy, onDismiss = onDismiss)
                GmoHairlineDivider(colors = gmo)
                content()
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun AgentOverlayScrimHeader(
    title: String,
    busy: Boolean,
    onDismiss: () -> Unit
) {
    val gmo = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = gmo.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        GmoTextButton(enabled = !busy, contentColor = gmo.accentText, onClick = onDismiss) {
            Text(if (busy) "处理中…" else "关闭", fontSize = 12.sp)
        }
    }
}

@Composable
internal fun AgentSessionsOverlayBody(
    sessions: List<AgentSessionSummary>,
    activeSessionId: String,
    onNewSession: () -> Unit,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit
) {
    val gmo = GmoTheme.colors
    var searchQuery by remember { mutableStateOf("") }
    var pendingDeleteSession by remember { mutableStateOf<AgentSessionSummary?>(null) }
    val grouped = remember(sessions, searchQuery) { filterAndGroupAgentSessions(sessions, searchQuery) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SessionSearchBarRow(searchQuery, { searchQuery = it }, onNewSession)
        when {
            sessions.isEmpty() -> Text(
                "暂无已保存会话（发送消息后自动保存在本地）",
                fontSize = 12.sp,
                color = gmo.textSecondary,
                modifier = Modifier.padding(vertical = 12.dp)
            )
            grouped.isEmpty() -> Text(
                "未找到匹配「$searchQuery」的历史对话",
                fontSize = 12.sp,
                color = gmo.textSecondary,
                modifier = Modifier.padding(vertical = 12.dp)
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 310.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                grouped.forEach { (groupLabel, list) ->
                    item(key = "grp_$groupLabel") {
                        Text(
                            groupLabel, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
                            color = gmo.textSecondary, modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 1.dp)
                        )
                    }
                    items(list, key = { it.id }) { s ->
                        SessionHistoryRow(s, s.id == activeSessionId, { onSelectSession(s.id) }, { pendingDeleteSession = s })
                    }
                }
            }
        }
    }
    pendingDeleteSession?.let { target ->
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "删除 AI 会话记录？",
                message = "确定要删除「${target.title}」（共 ${target.messageCount} 条消息）吗？删除后无法恢复。",
                confirmLabel = "确认删除",
                destructive = true,
                instanceKey = target.id,
                onConfirm = { onDeleteSession(target.id) }
            ),
            onDismiss = { pendingDeleteSession = null }
        )
    }
}

@NonRestartableComposable
@Composable
private fun SessionSearchBarRow(
    query: String,
    onQueryChange: (String) -> Unit,
    onNewSession: () -> Unit
) {
    val gmo = GmoTheme.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        com.example.globalminusone.ui.shared.GmoTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("搜索对话标题或正文…", fontSize = 11.5.sp, color = gmo.textMuted) },
            leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(16.dp), tint = gmo.textSecondary) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Close, "清空", Modifier.size(14.dp), tint = gmo.textSecondary)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            colors = gmo,
            modifier = Modifier.weight(1f)
        )
        Surface(
            onClick = onNewSession,
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            color = gmo.surfaceControl,
            contentColor = gmo.textPrimary
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(Icons.Rounded.Add, null, Modifier.size(15.dp), tint = gmo.accent)
                Text("新对话", fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun SessionHistoryRow(
    summary: AgentSessionSummary,
    active: Boolean,
    onSelect: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val gmo = GmoTheme.colors
    val time = remember(summary.updatedAtMs) {
        SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(Date(summary.updatedAtMs))
    }
    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = if (active) gmo.accentSoft else gmo.surfaceCard,
        contentColor = gmo.textPrimary,
        border = if (active) BorderStroke(1.dp, gmo.accentRing) else null
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    summary.title,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (active) gmo.accentText else gmo.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (summary.lastPreview.isNotBlank()) {
                    Text(
                        summary.lastPreview,
                        fontSize = 11.sp,
                        color = gmo.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    "$time · ${summary.messageCount} 条消息",
                    fontSize = 10.sp,
                    color = gmo.textMuted
                )
            }
            IconButton(onClick = onRequestDelete, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.DeleteOutline, "删除", Modifier.size(16.dp), tint = gmo.destructive)
            }
        }
    }
}

@Composable
internal fun AgentPrivacyOverlayBody(
    privacy: AgentPrivacySettings,
    onUpdatePrivacy: (AgentPrivacySettings) -> Unit,
    hasMessages: Boolean = false,
    onStartFreshSession: (() -> Unit)? = null
) {
    val gmo = GmoTheme.colors
    var confirmClearSession by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            "默认全部关闭。仅当对应开关开启时，AI 才能读取该模块内容；API Key 永不开放读取。撤权仅停止后续读取并自动隔离撤权前历史上下文，已发给模型的内容无法撤回。",
            fontSize = 11.5.sp,
            color = gmo.textSecondary
        )
        GmoSectionCard(contentSpacing = 6.dp, colors = gmo) {
            PrivacyToggleRow("允许 AI 读取负一屏便签", privacy.allowReadNotes) {
                onUpdatePrivacy(privacy.copy(allowReadNotes = it))
            }
            GmoHairlineDivider(colors = gmo)
            PrivacyToggleRow("允许 AI 读取剪贴板历史", privacy.allowReadClipboard) {
                onUpdatePrivacy(privacy.copy(allowReadClipboard = it))
            }
            GmoHairlineDivider(colors = gmo)
            PrivacyToggleRow("允许 AI 读取待办清单", privacy.allowReadTodos) {
                onUpdatePrivacy(privacy.copy(allowReadTodos = it))
            }
            GmoHairlineDivider(colors = gmo)
            PrivacyToggleRow("允许 AI 读取临时中转站", privacy.allowReadStash) {
                onUpdatePrivacy(privacy.copy(allowReadStash = it))
            }
        }
        if (hasMessages && onStartFreshSession != null) {
            GmoTonalButton(
                onClick = { confirmClearSession = true },
                tone = GmoButtonTone.DESTRUCTIVE,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("清空历史上下文并开启新对话", fontSize = 12.sp)
            }
        }
    }
    if (confirmClearSession && onStartFreshSession != null) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "清空当前对话上下文？",
                message = "将清空当前会话上下文并开启全新对话，确定继续吗？",
                confirmLabel = "确认清空",
                destructive = true,
                onConfirm = onStartFreshSession
            ),
            onDismiss = { confirmClearSession = false }
        )
    }
}

@NonRestartableComposable
@Composable
private fun PrivacyToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val gmo = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.5.sp, color = gmo.textPrimary, modifier = Modifier.weight(1f))
        GmoCompactSwitch(checked = checked, onCheckedChange = onChange, colors = gmo)
    }
}

@NonRestartableComposable
@Composable
internal fun AgentModelPoolOverlayBody(
    saConfig: ScreenAssistantConfig,
    onDirtyStateChange: ((Boolean) -> Unit)? = null,
    onBusyStateChange: ((Boolean) -> Unit)? = null
) {
    Box(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
        AiModelPoolEditorBody(
            fallbackSaConfig = saConfig,
            onDirtyStateChange = onDirtyStateChange,
            onBusyStateChange = onBusyStateChange,
            confirmDialogHost = { spec, isBusy, dismiss ->
                PanelConfirmDialog(spec = spec, busy = isBusy, onDismiss = dismiss)
            }
        )
    }
}
