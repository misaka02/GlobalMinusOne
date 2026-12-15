package com.example.globalminusone.ui.panel.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.filterAndGroupAgentSessions
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.ResolvedAiTarget
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.settings.AiModelPoolEditorBody
import com.example.globalminusone.ui.settings.SearchableAiModelPickerModal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    LaunchedEffect(context, saConfig) { withContext(Dispatchers.IO) { AiModelPoolStore.ensureLoaded(context, saConfig) } }
    val active = remember(pool) { AiModelPoolPolicy.resolveActiveTarget(pool, AiUsageSlot.AGENT) }
    val allChoices = remember(pool) { AiModelPoolPolicy.buildFlatModelChoices(pool, AiUsageSlot.AGENT) }
    var pickerOpen by remember { mutableStateOf(false) }
    var pendingProviderSwitch by remember { mutableStateOf<ResolvedAiTarget?>(null) }

    ModelSelectorPillChip(active = active, onClick = { pickerOpen = true }, modifier = modifier)
    when {
        pendingProviderSwitch != null -> CrossProviderSwitchConfirmDialog(
            target = pendingProviderSwitch,
            onDismiss = { pendingProviderSwitch = null }
        ) { next, newChat ->
            pendingProviderSwitch = null
            scope.launch {
                withContext(Dispatchers.IO) {
                    AiModelPoolStore.selectActiveModel(appContext, AiUsageSlot.AGENT, next.profile.id, next.model)
                }
                if (newChat) SelfAgentOrchestrator.startNewSession(appContext)
            }
        }
        pickerOpen -> SearchableAiModelPickerModal(
            slot = AiUsageSlot.AGENT,
            choices = allChoices,
            active = active,
            onDismiss = { pickerOpen = false },
            onManage = onOpenModelPool,
            onSelect = { t ->
                pickerOpen = false
                scope.launch {
                    SelfAgentOrchestrator.ensureSessionsLoaded(appContext)
                    val hasMessages = SelfAgentOrchestrator.messages.value.isNotEmpty()
                    if (shouldPromptCrossProviderSwitch(active, t, hasMessages)) {
                        pendingProviderSwitch = t
                    } else {
                        withContext(Dispatchers.IO) {
                            AiModelPoolStore.selectActiveModel(appContext, AiUsageSlot.AGENT, t.profile.id, t.model)
                        }
                    }
                }
            }
        )
    }
}

@NonRestartableComposable
@Composable
private fun ModelSelectorPillChip(
    active: ResolvedAiTarget?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = active?.let { "${it.profile.name} · ${it.model}" } ?: "配置模型",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(Icons.Rounded.ArrowDropDown, "切换模型", Modifier.size(16.dp))
        }
    }
}

@NonRestartableComposable
@Composable
private fun CrossProviderSwitchConfirmDialog(
    target: ResolvedAiTarget?,
    onDismiss: () -> Unit,
    onConfirm: (ResolvedAiTarget, Boolean) -> Unit
) {
    target ?: return
    val body = "当前对话已有上下文记录。继续留在当前会话并发送消息时，会将历史对话一并发送给新服务商「${target.profile.name}」。建议开启新对话隔离历史。"
    if (com.example.globalminusone.ui.panel.LocalPanelModalHostOrNull.current != null) {
        com.example.globalminusone.ui.panel.PanelAlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("切换至其他模型服务商") },
            text = { Text(body) },
            confirmButton = { TextButton(onClick = { onConfirm(target, true) }) { Text("开启新对话") } },
            dismissButton = {
                Row {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    TextButton(onClick = { onConfirm(target, false) }) { Text("保留当前对话") }
                }
            }
        )
    } else {
        com.example.globalminusone.ui.settings.WorkspaceDialogFrame(
            title = "切换至其他模型服务商",
            onDismiss = onDismiss,
            confirmButton = { TextButton(onClick = { onConfirm(target, true) }) { Text("开启新对话") } },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("取消") }
                TextButton(onClick = { onConfirm(target, false) }) { Text("保留当前对话") }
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
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.28f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}),
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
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
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(
                    subtitle,
                    fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.42f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
                .heightIn(max = 460.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("关闭", fontSize = 12.sp) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                content()
            }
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
    var searchQuery by remember { mutableStateOf("") }
    val grouped = remember(sessions, searchQuery) { filterAndGroupAgentSessions(sessions, searchQuery) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SessionSearchBarRow(searchQuery, { searchQuery = it }, onNewSession)
        when {
            sessions.isEmpty() -> Text(
                "暂无已保存会话（发送消息后自动保存在本地）",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )
            grouped.isEmpty() -> Text(
                "未找到匹配「$searchQuery」的历史对话",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp, bottom = 1.dp)
                        )
                    }
                    items(list, key = { it.id }) { s ->
                        SessionHistoryRow(s, s.id == activeSessionId, { onSelectSession(s.id) }, { onDeleteSession(s.id) })
                    }
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SessionSearchBarRow(
    query: String,
    onQueryChange: (String) -> Unit,
    onNewSession: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("搜索对话标题或正文…", fontSize = 11.5.sp) },
            leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(16.dp)) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Close, "清空", Modifier.size(14.dp))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.weight(1f)
        )
        FilledTonalButton(onClick = onNewSession) {
            Icon(Icons.Rounded.Add, null, Modifier.size(15.dp))
            Text(" 新对话", fontSize = 11.5.sp)
        }
    }
}

@Composable
private fun SessionHistoryRow(
    summary: AgentSessionSummary,
    active: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    val time = remember(summary.updatedAtMs) {
        SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(Date(summary.updatedAtMs))
    }
    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(10.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(summary.title, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (summary.lastPreview.isNotBlank()) {
                    Text(
                        summary.lastPreview,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    "$time · ${summary.messageCount} 条消息",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.DeleteOutline, "删除", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@NonRestartableComposable
@Composable
internal fun AgentPrivacyOverlayBody(
    privacy: AgentPrivacySettings,
    onUpdatePrivacy: (AgentPrivacySettings) -> Unit,
    hasMessages: Boolean = false,
    onStartFreshSession: (() -> Unit)? = null
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "默认全部关闭。仅当对应开关开启时，AI 才能读取该模块内容；API Key 永不开放读取。撤权仅停止后续读取并自动隔离撤权前历史上下文，已发给模型的内容无法撤回。",
            fontSize = 11.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        PrivacyToggleRow("允许 AI 读取负一屏便签", privacy.allowReadNotes) {
            onUpdatePrivacy(privacy.copy(allowReadNotes = it))
        }
        PrivacyToggleRow("允许 AI 读取剪贴板历史", privacy.allowReadClipboard) {
            onUpdatePrivacy(privacy.copy(allowReadClipboard = it))
        }
        PrivacyToggleRow("允许 AI 读取待办清单", privacy.allowReadTodos) {
            onUpdatePrivacy(privacy.copy(allowReadTodos = it))
        }
        PrivacyToggleRow("允许 AI 读取临时中转站", privacy.allowReadStash) {
            onUpdatePrivacy(privacy.copy(allowReadStash = it))
        }
        if (hasMessages && onStartFreshSession != null) {
            FilledTonalButton(onClick = onStartFreshSession, modifier = Modifier.fillMaxWidth()) {
                Text("清空历史上下文并开启新对话", fontSize = 12.sp)
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun PrivacyToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.5.sp)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@NonRestartableComposable
@Composable
internal fun AgentModelPoolOverlayBody(saConfig: ScreenAssistantConfig) {
    Box(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
        AiModelPoolEditorBody(fallbackSaConfig = saConfig)
    }
}
