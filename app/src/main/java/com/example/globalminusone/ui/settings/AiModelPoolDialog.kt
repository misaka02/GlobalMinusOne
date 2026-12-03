package com.example.globalminusone.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.ui.AppIcons as Icons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AiModelQuickSwitcherBar(
    slot: AiUsageSlot,
    fallbackSaConfig: ScreenAssistantConfig?,
    onOpenManagePool: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pool by AiModelPoolStore.config.collectAsState()
    AiModelPoolStore.rememberFallbackSaConfig(fallbackSaConfig)
    LaunchedEffect(context, fallbackSaConfig) {
        withContext(Dispatchers.IO) { AiModelPoolStore.ensureLoaded(context, fallbackSaConfig) }
    }
    val active = remember(pool, slot) { AiModelPoolPolicy.resolveActiveTarget(pool, slot) }
    val allChoices = remember(pool, slot) { AiModelPoolPolicy.buildFlatModelChoices(pool, slot) }
    var pickerOpen by remember { mutableStateOf(false) }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.weight(1f).clickable { pickerOpen = true },
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = if (compact) 6.dp else 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = active?.let { "${it.profile.name} · ${it.model}" } ?: "未配置${slot.label}模型（点此选择）",
                    fontSize = if (compact) 11.5.sp else 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.Rounded.ArrowDropDown, "切换模型", Modifier.size(16.dp))
            }
        }
        TextButton(onClick = onOpenManagePool) {
            Text("模型池", fontSize = if (compact) 11.sp else 12.sp)
        }
    }
    if (pickerOpen) {
        SearchableAiModelPickerModal(
            slot = slot,
            choices = allChoices,
            active = active,
            onDismiss = { pickerOpen = false },
            onManage = onOpenManagePool,
            onSelect = { target ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        AiModelPoolStore.selectActiveModel(context, slot, target.profile.id, target.model)
                    }
                }
            }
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
    AiModelPoolStore.rememberFallbackSaConfig(fallbackSaConfig)
    LaunchedEffect(context, fallbackSaConfig) {
        withContext(Dispatchers.IO) { AiModelPoolStore.ensureLoaded(context, fallbackSaConfig) }
    }

    var draft by remember { mutableStateOf(AiProfileDraft()) }
    var busy by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf("") }
    fun runAsync(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            try { block() } finally { busy = false }
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 400.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                PoolSavedProfilesSection(
                    profiles = pool.profiles,
                    activeId = pool.activeAgentProfileId,
                    onEdit = { p -> draft = profileToDraft(p); statusBanner = "正在编辑：${p.name}" },
                    runPoolAction = { status, block ->
                        runAsync { withContext(Dispatchers.IO) { block() }; statusBanner = status }
                    },
                    onEnableModel = { p, m -> AiModelPoolStore.selectActiveModel(context, AiUsageSlot.AGENT, p.id, m) },
                    onDeleteProfile = { p -> AiModelPoolStore.deleteProfile(context, p.id) }
                )
            }
            item { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
            item { AiProfileDraftFields(draft, onDraftChange = { draft = it }) }
            item {
                AiProfileEditorActions(
                    busy = busy,
                    onFetch = {
                        runAsync {
                            applyFetchModelsForDraft(context, draft).let { draft = it.first ?: draft; statusBanner = it.second }
                        }
                    },
                    onTest = {
                        runAsync {
                            val key = draft.apiKey.ifBlank {
                                withContext(Dispatchers.IO) { AiModelPoolStore.getApiKey(context, draft.editingId) }
                            }
                            statusBanner = testAiEndpointConnectivity(draft.baseUrl, key, resolveDraftTargetModel(draft))
                        }
                    },
                    onSave = {
                        runAsync {
                            saveDraftProfileAction(context, draft).let { draft = it.first ?: draft; statusBanner = it.second }
                        }
                    }
                )
            }
        }
        if (statusBanner.isNotBlank()) AiPoolStatusBanner(statusBanner)
    }
}

@Composable
private fun PoolSavedProfilesSection(
    profiles: List<AiProviderProfile>,
    activeId: String,
    onEdit: (AiProviderProfile) -> Unit,
    runPoolAction: (String, () -> Unit) -> Unit,
    onEnableModel: (AiProviderProfile, String) -> Unit,
    onDeleteProfile: (AiProviderProfile) -> Unit
) {
    SavedProfilesList(
        profiles = profiles,
        activeId = activeId,
        onEdit = onEdit,
        onEnable = { p ->
            val m = p.selectedModel.ifBlank { p.models.firstOrNull().orEmpty() }
            runPoolAction("已切换当前 AI 管家为 ${p.name} · $m") { onEnableModel(p, m) }
        },
        onDelete = { p -> runPoolAction("已删除：${p.name}") { onDeleteProfile(p) } }
    )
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
        profiles.forEach { p ->
            SavedProfileCard(p, p.id == activeId, { onEdit(p) }, { onEnable(p) }, { onDelete(p) })
        }
    }
}

@Composable
private fun AiProfileEditorActions(
    busy: Boolean,
    onFetch: () -> Unit,
    onTest: () -> Unit,
    onSave: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(enabled = !busy, onClick = onFetch, modifier = Modifier.weight(1f)) {
            Text(if (busy) "处理中" else "拉取 /models", fontSize = 11.5.sp, maxLines = 1)
        }
        OutlinedButton(enabled = !busy, onClick = onTest, modifier = Modifier.weight(1f)) {
            Text("测试连通", fontSize = 11.5.sp, maxLines = 1)
        }
        FilledTonalButton(enabled = !busy, onClick = onSave, modifier = Modifier.weight(1.1f)) {
            Text("保存并设为当前", fontSize = 11.5.sp, maxLines = 1)
        }
    }
}

@Composable
private fun AiProfileDraftFields(draft: AiProfileDraft, onDraftChange: (AiProfileDraft) -> Unit) {
    var keyVisible by remember { mutableStateOf(false) }
    val parsedModels = remember(draft.modelsText) {
        draft.modelsText.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AiProfilePresetBar(draft, onDraftChange)
        OutlinedTextField(
            value = draft.name,
            onValueChange = { onDraftChange(draft.copy(name = it)) },
            label = { Text("显示名称", fontSize = 11.5.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = draft.baseUrl,
            onValueChange = { onDraftChange(draft.copy(baseUrl = it)) },
            label = { Text("Base URL (https://.../v1)", fontSize = 11.5.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = draft.apiKey,
            onValueChange = { onDraftChange(draft.copy(apiKey = it)) },
            label = { Text(if (draft.editingId.isNotEmpty()) "API Key（留空保持原密钥）" else "API Key", fontSize = 11.5.sp) },
            singleLine = true,
            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { keyVisible = !keyVisible }, modifier = Modifier.size(32.dp)) {
                    Icon(if (keyVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "显示/隐藏密钥", Modifier.size(16.dp))
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = draft.modelsText,
            onValueChange = { onDraftChange(draft.copy(modelsText = it)) },
            label = { Text("模型列表（逗号或换行分隔）", fontSize = 11.5.sp) },
            maxLines = 3,
            modifier = Modifier.fillMaxWidth()
        )
        AiProfileModelChipsRow(parsedModels, draft.selectedModel) { picked ->
            onDraftChange(draft.copy(selectedModel = picked))
        }
        AiModelPriceFields(draft, onDraftChange)
        AiProfileCapabilityToggles(draft, onDraftChange)
    }
}

@Composable
private fun AiProfilePresetBar(draft: AiProfileDraft, onDraftChange: (AiProfileDraft) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("快速预设 / 新增编辑接口", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = {
                onDraftChange(
                    AiProfileDraft(
                        editingId = "", name = "", baseUrl = "https://", apiKey = "",
                        modelsText = "", selectedModel = "", supportsVision = true
                    )
                )
            }) { Text("+ 新建空白接口", fontSize = 11.5.sp) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(AiModelPoolPolicy.providerPresets, key = { it.id }) { preset ->
                FilterChip(
                    selected = draft.baseUrl.trim().equals(preset.baseUrl, true),
                    onClick = {
                        onDraftChange(
                            AiProfileDraft(
                                editingId = "", name = preset.name, baseUrl = preset.baseUrl, apiKey = "",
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
    }
}

@Composable
private fun AiProfileModelChipsRow(
    models: List<String>,
    selectedModel: String,
    onSelect: (String) -> Unit
) {
    if (models.isEmpty()) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(models, key = { it }) { m ->
            FilterChip(
                selected = m == selectedModel,
                onClick = { onSelect(m) },
                label = { Text(m, fontSize = 11.sp) }
            )
        }
    }
}

@Composable
private fun AiProfileCapabilityToggles(draft: AiProfileDraft, onDraftChange: (AiProfileDraft) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("视觉识图", fontSize = 11.5.sp)
            Switch(checked = draft.supportsVision, onCheckedChange = { onDraftChange(draft.copy(supportsVision = it)) })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("工具调用", fontSize = 11.5.sp)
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
        border = BorderStroke(0.7.dp, border)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(profile.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${profile.selectedModel.ifBlank { profile.models.firstOrNull().orEmpty() }} · ${profile.baseUrl}",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                if (isAgentActive) {
                    Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                        Text(
                            "当前使用",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(onClick = onUseForAgent, modifier = Modifier.weight(1f)) {
                    Text("设为当前", fontSize = 11.sp)
                }
                OutlinedButton(onClick = onEdit, modifier = Modifier.weight(1f)) {
                    Text("编辑", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(0.9f)
                ) {
                    Text("删除", fontSize = 11.sp)
                }
            }
        }
    }
}
