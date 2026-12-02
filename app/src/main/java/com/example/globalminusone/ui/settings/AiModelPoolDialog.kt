package com.example.globalminusone.ui.settings

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.ResolvedAiTarget
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.SharedAiLlmClient
import com.example.globalminusone.ui.AppIcons as Icons
import kotlinx.coroutines.launch
import java.util.UUID

private data class AiProfileDraft(
    val editingId: String = "",
    val name: String = "DeepSeek",
    val baseUrl: String = "https://api.deepseek.com/v1",
    val apiKey: String = "",
    val modelsText: String = "deepseek-chat, deepseek-reasoner",
    val selectedModel: String = "deepseek-chat",
    val supportsVision: Boolean = false,
    val supportsTools: Boolean = true
)

/** Compact dynamic model switcher bar usable in AI chat header, Screen Assistant settings, or floating pods. */
@Composable
internal fun AiModelQuickSwitcherBar(
    slot: AiUsageSlot,
    fallbackSaConfig: ScreenAssistantConfig?,
    onOpenManagePool: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val context = LocalContext.current
    val pool by AiModelPoolStore.config.collectAsState()
    LaunchedEffect(context, fallbackSaConfig) { AiModelPoolStore.ensureLoaded(context, fallbackSaConfig) }
    val active = remember(pool, slot) { AiModelPoolPolicy.resolveActiveTarget(pool, slot) }
    val allChoices = remember(pool, slot) { AiModelPoolPolicy.buildFlatModelChoices(pool, slot) }
    var menuExpanded by remember { mutableStateOf(false) }
    val padV = if (compact) 6.dp else 8.dp
    val label = active?.let { "${it.model} · ${it.profile.name}" } ?: "未配置模型（点此添加接口）"

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.weight(1f)) {
            Surface(
                onClick = { if (allChoices.isEmpty()) onOpenManagePool() else menuExpanded = true },
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = padV),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        label, fontSize = if (compact) 11.5.sp else 12.5.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    Icon(Icons.Rounded.ArrowDropDown, "切换模型", modifier = Modifier.size(18.dp))
                }
            }
            AiModelSwitcherMenu(menuExpanded, allChoices, active, { menuExpanded = false }, onOpenManagePool) { c ->
                AiModelPoolStore.selectActiveModel(context, slot, c.profile.id, c.model)
                menuExpanded = false
            }
        }
        OutlinedButton(onClick = onOpenManagePool) { Text(if (compact) "模型池" else "配置模型池", fontSize = 11.5.sp) }
    }
}

@Composable
private fun AiModelSwitcherMenu(
    expanded: Boolean,
    choices: List<ResolvedAiTarget>,
    active: ResolvedAiTarget?,
    onDismiss: () -> Unit,
    onManage: () -> Unit,
    onSelect: (ResolvedAiTarget) -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        choices.forEach { choice ->
            val selected = active?.profile?.id == choice.profile.id && active.model == choice.model
            val mark = if (selected) "✓ " else ""
            DropdownMenuItem(
                text = { Text("$mark${choice.model} (${choice.profile.name})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                onClick = { onSelect(choice) }
            )
        }
        DropdownMenuItem(
            text = { Text("+ 管理接口与模型池…", color = MaterialTheme.colorScheme.primary) },
            onClick = { onDismiss(); onManage() }
        )
    }
}

@Composable
internal fun AiModelPoolDialog(
    fallbackSaConfig: ScreenAssistantConfig?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    WorkspaceDialogFrame(
        title = "共享 AI 模型与接口池",
        subtitle = "AI 管家、识屏翻译、视觉 OCR 共用模型池，按需随时切换",
        onDismiss = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } }
    ) {
        AiModelPoolEditorBody(fallbackSaConfig = fallbackSaConfig, modifier = modifier)
    }
}

@Composable
internal fun AiModelPoolEditorBody(
    fallbackSaConfig: ScreenAssistantConfig?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pool by AiModelPoolStore.config.collectAsState()
    LaunchedEffect(context, fallbackSaConfig) { AiModelPoolStore.ensureLoaded(context, fallbackSaConfig) }

    var draft by remember { mutableStateOf(AiProfileDraft()) }
    var fetchBusy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SavedProfilesList(pool.profiles, pool.activeAgentProfileId,
            onEdit = { p ->
                draft = AiProfileDraft(
                    p.id, p.name, p.baseUrl, AiModelPoolStore.getApiKey(context, p.id),
                    p.models.joinToString(", "), p.selectedModel, p.supportsVision, p.supportsTools
                )
                statusMsg = null
            },
            onEnable = { p ->
                val m = p.selectedModel.ifBlank { p.models.firstOrNull().orEmpty() }
                AiModelPoolStore.selectActiveModel(context, AiUsageSlot.AGENT, p.id, m)
                Toast.makeText(context, "AI 管家已切为 ${m.ifBlank { p.name }}", Toast.LENGTH_SHORT).show()
            },
            onDelete = { p -> AiModelPoolStore.deleteProfile(context, p.id) }
        )
        AiProfileDraftFields(draft = draft, onDraftChange = { draft = it })
        AiProfileEditorActions(
            fetchEnabled = !fetchBusy && draft.baseUrl.isNotBlank(),
            onFetch = {
                fetchBusy = true; statusMsg = "正在拉取 /models…"
                scope.launch {
                    val res = SharedAiLlmClient.fetchAvailableModels(draft.baseUrl, draft.apiKey)
                    fetchBusy = false
                    res.onSuccess { list ->
                        if (list.isEmpty()) statusMsg = "接口返回空列表，请手动填写模型名"
                        else {
                            draft = draft.copy(
                                modelsText = list.joinToString(", "),
                                selectedModel = draft.selectedModel.ifBlank { list.first() }
                            )
                            statusMsg = "已拉取 ${list.size} 个模型"
                        }
                    }.onFailure { statusMsg = "拉取失败：${it.message}" }
                }
            },
            onSave = {
                saveDraftProfile(context, draft, onSaved = { next, msg -> draft = next; statusMsg = msg })
            }
        )
        statusMsg?.let { Text(it, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary) }
    }
}

private fun saveDraftProfile(
    context: android.content.Context,
    draft: AiProfileDraft,
    onSaved: (AiProfileDraft, String) -> Unit
) {
    val urlCheck = AiModelPoolPolicy.validateEndpointSyntactic(draft.baseUrl)
    if (urlCheck.isFailure) {
        onSaved(draft, urlCheck.exceptionOrNull()?.message ?: "接口地址无效")
        return
    }
    val parsed = draft.modelsText.split(',', '\n', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val sel = draft.selectedModel.trim().ifBlank { parsed.firstOrNull().orEmpty() }
    val id = draft.editingId.ifBlank { "ai_${UUID.randomUUID().toString().take(8)}" }
    val allModels = (parsed + sel).filter { it.isNotBlank() }.distinct()
    val prof = AiProviderProfile(id, draft.name, draft.baseUrl, allModels, sel, draft.supportsVision, draft.supportsTools)
    if (AiModelPoolStore.upsertProfile(context, prof, draft.apiKey)) {
        AiModelPoolStore.selectActiveModel(context, AiUsageSlot.AGENT, id, sel)
        onSaved(draft.copy(editingId = id), "已保存并设为当前：$sel")
    } else {
        onSaved(draft, "加密保存 API Key 失败")
    }
}

@Composable
private fun SavedProfilesList(
    profiles: List<AiProviderProfile>,
    activeId: String,
    onEdit: (AiProviderProfile) -> Unit,
    onEnable: (AiProviderProfile) -> Unit,
    onDelete: (AiProviderProfile) -> Unit
) {
    if (profiles.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("已保存接口 (${profiles.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        profiles.forEach { prof ->
            SavedProfileCard(prof, activeId == prof.id, { onEdit(prof) }, { onEnable(prof) }, { onDelete(prof) })
        }
    }
}

@Composable
private fun AiProfileEditorActions(fetchEnabled: Boolean, onFetch: () -> Unit, onSave: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = fetchEnabled, onClick = onFetch) { Text("拉取 /models") }
        FilledTonalButton(onClick = onSave) { Text("保存并设为当前") }
    }
}

@Composable
private fun AiProfileDraftFields(draft: AiProfileDraft, onDraftChange: (AiProfileDraft) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("快速预设 / 新增编辑接口", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(AiModelPoolPolicy.providerPresets, key = { it.id }) { preset ->
                FilterChip(
                    selected = draft.baseUrl.trim().equals(preset.baseUrl, true),
                    onClick = {
                        onDraftChange(
                            draft.copy(
                                editingId = "", name = preset.name, baseUrl = preset.baseUrl,
                                modelsText = preset.suggestedModels.joinToString(", "),
                                selectedModel = preset.suggestedModels.firstOrNull().orEmpty(),
                                supportsVision = preset.supportsVision, supportsTools = preset.supportsTools
                            )
                        )
                    },
                    label = { Text(preset.name, fontSize = 11.sp) }
                )
            }
        }
        OutlinedTextField(
            draft.name, { onDraftChange(draft.copy(name = it)) },
            label = { Text("接口名称") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            draft.baseUrl, { onDraftChange(draft.copy(baseUrl = it)) },
            label = { Text("Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            draft.apiKey, { onDraftChange(draft.copy(apiKey = it)) }, label = { Text("API Key（本地加密存储）") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            draft.modelsText, { onDraftChange(draft.copy(modelsText = it)) },
            label = { Text("可选模型列表（逗号分隔）") }, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            draft.selectedModel, { onDraftChange(draft.copy(selectedModel = it)) },
            label = { Text("默认模型名（支持手填）") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("支持图片多模态 (Vision)", fontSize = 12.sp)
            Switch(checked = draft.supportsVision, onCheckedChange = { onDraftChange(draft.copy(supportsVision = it)) })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("支持原生 Tool Calling", fontSize = 12.sp)
            Switch(checked = draft.supportsTools, onCheckedChange = { onDraftChange(draft.copy(supportsTools = it)) })
        }
    }
}

@Composable
private fun SavedProfileCard(
    profile: AiProviderProfile,
    isAgentActive: Boolean,
    onEdit: () -> Unit,
    onUseForAgent: () -> Unit,
    onDelete: () -> Unit
) {
    val border = if (isAgentActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, border)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("${profile.name} (${profile.models.size} 模型)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    profile.baseUrl, fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onUseForAgent) { Text(if (isAgentActive) "当前" else "启用", fontSize = 11.sp) }
            TextButton(onClick = onEdit) { Text("编辑", fontSize = 11.sp) }
            TextButton(onClick = onDelete) { Text("删", fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }
        }
    }
}
