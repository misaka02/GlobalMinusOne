package com.example.globalminusone.ui.shared

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.ResolvedAiTarget
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import kotlinx.coroutines.CoroutineScope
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
        runCatchingCancellable {
            withContext(Dispatchers.IO) { AiModelPoolStore.ensureLoaded(context, fallbackSaConfig) }
        }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.AI_AGENT,
                "AI_MODEL_POOL_LOAD_FAIL",
                err.message.orEmpty().take(120)
            )
        }
    }
    val active = remember(pool, slot) { AiModelPoolPolicy.resolveActiveTarget(pool, slot) }
    val allChoices = remember(pool, slot) { AiModelPoolPolicy.buildFlatModelChoices(pool, slot) }
    var pickerOpen by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }

    QuickModelSwitcherBarRow(
        slot = slot,
        active = active,
        compact = compact,
        switching = switching,
        onOpenPicker = { if (!switching) pickerOpen = true },
        onOpenManagePool = onOpenManagePool,
        modifier = modifier
    )
    if (pickerOpen) {
        SearchableAiModelPickerModal(
            slot = slot,
            choices = allChoices,
            active = active,
            busy = switching,
            dismissOnSelect = false,
            onDismiss = { if (!switching) pickerOpen = false },
            onManage = onOpenManagePool,
            onSelect = { target ->
                if (switching) return@SearchableAiModelPickerModal
                switching = true
                launchQuickModelSwitch(
                    scope = scope,
                    context = context,
                    slot = slot,
                    target = target,
                    onSaved = { pickerOpen = false },
                    onFinished = { switching = false }
                )
            }
        )
    }
}

@Composable
private fun QuickModelSwitcherBarRow(
    slot: AiUsageSlot,
    active: ResolvedAiTarget?,
    compact: Boolean,
    switching: Boolean,
    onOpenPicker: () -> Unit,
    onOpenManagePool: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gmo = GmoTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onOpenPicker,
            enabled = !switching,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            color = gmo.surfaceWell,
            contentColor = gmo.textPrimary
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = if (compact) 6.dp else 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = active?.let { "${it.profile.name} · ${it.model}" } ?: "未配置${slot.label}模型（点此选择）",
                    fontSize = if (compact) 11.5.sp else 12.5.sp,
                    color = gmo.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.Rounded.ArrowDropDown, "切换模型", Modifier.size(16.dp), tint = gmo.textSecondary)
            }
        }
        GmoTextButton(enabled = !switching, onClick = onOpenManagePool, contentColor = gmo.accentText) {
            Text("模型池", fontSize = if (compact) 11.sp else 12.sp)
        }
    }
}

private fun launchQuickModelSwitch(
    scope: CoroutineScope,
    context: Context,
    slot: AiUsageSlot,
    target: ResolvedAiTarget,
    onSaved: () -> Unit,
    onFinished: () -> Unit
) {
    scope.launch {
        try {
            val result = runCatchingCancellable {
                withContext(Dispatchers.IO) {
                    AiModelPoolStore.selectActiveModel(context, slot, target.profile.id, target.model)
                }
            }
            result.onSuccess { saved ->
                if (saved) {
                    onSaved()
                } else {
                    Toast.makeText(context, "切换模型失败：未能保存配置，请重试", Toast.LENGTH_SHORT).show()
                }
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AI_MODEL_QUICK_SWITCH_FAIL",
                    err.message.orEmpty().take(120)
                )
                Toast.makeText(context, "切换模型失败：${err.message ?: "请重试"}", Toast.LENGTH_SHORT).show()
            }
        } finally {
            onFinished()
        }
    }
}

@Composable
internal fun AiModelPoolDialog(
    fallbackSaConfig: ScreenAssistantConfig?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    targetSlot: AiUsageSlot = AiUsageSlot.AGENT
) {
    var hasUnsavedDraft by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val requestDismiss: () -> Unit = {
        when {
            busy -> Unit
            hasUnsavedDraft -> confirmDiscard = true
            else -> onDismiss()
        }
    }
    WorkspaceDialogFrame(
        title = "共享 AI 模型与接口池",
        subtitle = "AI 管家、识屏翻译、视觉 OCR 共用模型池（当前启用目标：${targetSlot.label}）",
        onDismiss = requestDismiss,
        dismissOnClickOutside = !busy && !hasUnsavedDraft,
        confirmButton = { GmoTextButton(enabled = !busy, onClick = requestDismiss) { Text("完成") } }
    ) {
        AiModelPoolEditorBody(
            fallbackSaConfig = fallbackSaConfig,
            modifier = modifier,
            targetSlot = targetSlot,
            onDirtyStateChange = { hasUnsavedDraft = it },
            onBusyStateChange = { busy = it }
        )
    }
    if (confirmDiscard) {
        WorkspaceUnsavedChangesDialog(
            title = "放弃未保存的接口草稿？",
            message = "下方接口编辑表单仍有未点「保存并设为当前」的修改，关闭后将丢失这些草稿。",
            onDiscard = { confirmDiscard = false; onDismiss() },
            onKeepEditing = { confirmDiscard = false }
        )
    }
}

@Composable
internal fun AiModelPoolEditorBody(
    fallbackSaConfig: ScreenAssistantConfig?,
    modifier: Modifier = Modifier,
    targetSlot: AiUsageSlot = AiUsageSlot.AGENT,
    onDirtyStateChange: ((Boolean) -> Unit)? = null,
    onBusyStateChange: ((Boolean) -> Unit)? = null,
    confirmDialogHost: @Composable (spec: GmoConfirmSpec, busy: Boolean, onDismiss: () -> Unit) -> Unit = { spec, isBusy, dismiss ->
        WorkspaceConfirmDialog(spec = spec, busy = isBusy, onDismiss = dismiss)
    }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pool by AiModelPoolStore.config.collectAsState()
    AiModelPoolStore.rememberFallbackSaConfig(fallbackSaConfig)
    val initialDraft = remember(targetSlot) {
        AiProfileDraft(supportsVision = targetSlot == AiUsageSlot.VISION_OCR)
    }
    var baselineDraft by remember(targetSlot) { mutableStateOf(initialDraft) }
    var draft by remember(targetSlot) { mutableStateOf(initialDraft) }
    var busy by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf("") }
    var pendingDeleteProfile by remember { mutableStateOf<AiProviderProfile?>(null) }
    var pendingDraftSwitch by remember { mutableStateOf<PendingAiPoolDraftSwitch?>(null) }
    val latestTargetSlot by rememberUpdatedState(targetSlot)
    LaunchedEffect(context, fallbackSaConfig) {
        runCatchingCancellable {
            withContext(Dispatchers.IO) { AiModelPoolStore.ensureLoaded(context, fallbackSaConfig) }
        }.onFailure { err ->
            val detail = err.message.orEmpty().ifBlank { err.javaClass.simpleName }
            AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AI_MODEL_POOL_LOAD_FAIL", detail.take(120))
            statusBanner = "加载模型池配置失败：$detail"
        }
    }
    val isDirty = isAiProfileDraftDirty(draft, baselineDraft)
    val latestOnDirtyStateChange by rememberUpdatedState(onDirtyStateChange)
    val latestOnBusyStateChange by rememberUpdatedState(onBusyStateChange)
    LaunchedEffect(isDirty) { latestOnDirtyStateChange?.invoke(isDirty) }
    DisposableEffect(Unit) {
        onDispose {
            if (busy) latestOnBusyStateChange?.invoke(false)
        }
    }
    val updateBusy: (Boolean) -> Unit = { next ->
        if (busy != next) {
            busy = next
            latestOnBusyStateChange?.invoke(next)
        }
    }
    val runAsync: (suspend () -> Unit) -> Unit = { block ->
        if (!busy) {
            updateBusy(true)
            launchAiPoolAsyncOp(scope, { statusBanner = it }, { updateBusy(false) }, block)
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AiModelPoolEditorList(
            context = context,
            pool = pool,
            targetSlot = targetSlot,
            draft = draft,
            busy = busy,
            onDraftChange = { draft = it },
            onBaselineChange = { baselineDraft = it },
            onRequestDraftSwitch = { switchingToNewOrPreset, applySwitch ->
                dispatchDraftSwitch(
                    busy = busy,
                    draft = draft,
                    baseline = baselineDraft,
                    switchingToNewOrPreset = switchingToNewOrPreset,
                    applySwitch = applySwitch
                ) { pendingDraftSwitch = it }
            },
            onRequestDelete = { pendingDeleteProfile = it },
            onStatus = { statusBanner = it },
            isSlotCurrent = { captured -> latestTargetSlot == captured },
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 400.dp),
            runAsync = runAsync
        )
        if (statusBanner.isNotBlank()) AiPoolStatusBanner(statusBanner)
    }
    val activeConfirm = resolveAiPoolEditorConfirm(
        pendingDraftSwitch = pendingDraftSwitch,
        pendingDeleteProfile = pendingDeleteProfile,
        onClearDraftSwitch = { pendingDraftSwitch = null },
        onClearDelete = { pendingDeleteProfile = null },
        onConfirmDelete = { target ->
            val opSlot = targetSlot
            runAsync {
                val (deleted, nextDraft, nextBaseline) = deleteProfileAndReconcileDraft(
                    context, target, draft, baselineDraft, opSlot
                )
                if (deleted) {
                    if (latestTargetSlot == opSlot) {
                        draft = nextDraft
                        baselineDraft = nextBaseline
                    }
                    statusBanner = "已删除：${target.name}"
                } else {
                    statusBanner = "删除失败：未能保存配置，请重试"
                }
            }
        }
    )
    activeConfirm?.let { (spec, onDismissConfirm) ->
        confirmDialogHost(spec, busy, onDismissConfirm)
    }
}

internal enum class AiPoolDraftSwitchConfirmKind {
    NONE,
    UNSAVED_DRAFT,
    EXIT_EXISTING_PROFILE_FOR_PRESET
}

internal fun resolveAiPoolDraftSwitchConfirmKind(
    draft: AiProfileDraft,
    baseline: AiProfileDraft,
    switchingToNewOrPreset: Boolean
): AiPoolDraftSwitchConfirmKind = when {
    isAiProfileDraftDirty(draft, baseline) -> AiPoolDraftSwitchConfirmKind.UNSAVED_DRAFT
    switchingToNewOrPreset && draft.editingId.isNotBlank() -> AiPoolDraftSwitchConfirmKind.EXIT_EXISTING_PROFILE_FOR_PRESET
    else -> AiPoolDraftSwitchConfirmKind.NONE
}

private data class PendingAiPoolDraftSwitch(
    val kind: AiPoolDraftSwitchConfirmKind,
    val editingProfileName: String,
    val applySwitch: () -> Unit
)

private fun dispatchDraftSwitch(
    busy: Boolean,
    draft: AiProfileDraft,
    baseline: AiProfileDraft,
    switchingToNewOrPreset: Boolean,
    applySwitch: () -> Unit,
    onPendingSwitch: (PendingAiPoolDraftSwitch) -> Unit
) {
    if (busy) return
    when (val kind = resolveAiPoolDraftSwitchConfirmKind(draft, baseline, switchingToNewOrPreset)) {
        AiPoolDraftSwitchConfirmKind.NONE -> applySwitch()
        AiPoolDraftSwitchConfirmKind.UNSAVED_DRAFT,
        AiPoolDraftSwitchConfirmKind.EXIT_EXISTING_PROFILE_FOR_PRESET -> onPendingSwitch(
            PendingAiPoolDraftSwitch(kind, draft.name.trim().ifBlank { "已有接口" }, applySwitch)
        )
    }
}

private suspend fun deleteProfileAndReconcileDraft(
    context: Context,
    target: AiProviderProfile,
    currentDraft: AiProfileDraft,
    currentBaseline: AiProfileDraft,
    targetSlot: AiUsageSlot
): Triple<Boolean, AiProfileDraft, AiProfileDraft> {
    val deleted = withContext(Dispatchers.IO) { AiModelPoolStore.deleteProfile(context, target.id) }
    if (!deleted) return Triple(false, currentDraft, currentBaseline)
    val nextDraft = resetDraftIfEditingDeleted(currentDraft, target.id, targetSlot)
    val nextBaseline = if (nextDraft.editingId.isEmpty() && currentBaseline.editingId == target.id) {
        nextDraft
    } else {
        currentBaseline
    }
    return Triple(true, nextDraft, nextBaseline)
}

internal suspend fun enablePoolProfileAction(
    context: Context,
    profile: AiProviderProfile,
    targetSlot: AiUsageSlot
): String {
    if (targetSlot == AiUsageSlot.VISION_OCR && !profile.supportsVision) {
        return "「${profile.name}」未开启多模态识图，请先编辑并启用识图后再设为${targetSlot.label}"
    }
    val model = profile.selectedModel.ifBlank { profile.models.firstOrNull().orEmpty() }
    val saved = withContext(Dispatchers.IO) {
        AiModelPoolStore.selectActiveModel(context, targetSlot, profile.id, model)
    }
    return if (saved) {
        "已切换当前${targetSlot.label}为 ${profile.name} · $model"
    } else {
        "切换失败：未能保存${targetSlot.label}配置，请重试"
    }
}

private fun launchAiPoolAsyncOp(
    scope: CoroutineScope,
    onError: (String) -> Unit,
    onFinished: () -> Unit,
    block: suspend () -> Unit
) {
    scope.launch {
        try {
            runCatchingCancellable { block() }.onFailure { err ->
                val detail = err.message.orEmpty().ifBlank { err.javaClass.simpleName }
                AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AI_MODEL_POOL_OP_FAIL", detail.take(120))
                onError("操作失败：$detail")
            }
        } finally {
            onFinished()
        }
    }
}

private fun resolveAiPoolEditorConfirm(
    pendingDraftSwitch: PendingAiPoolDraftSwitch?,
    pendingDeleteProfile: AiProviderProfile?,
    onClearDraftSwitch: () -> Unit,
    onClearDelete: () -> Unit,
    onConfirmDelete: (AiProviderProfile) -> Unit
): Pair<GmoConfirmSpec, () -> Unit>? = when {
    pendingDraftSwitch != null -> when (pendingDraftSwitch.kind) {
        AiPoolDraftSwitchConfirmKind.EXIT_EXISTING_PROFILE_FOR_PRESET -> GmoConfirmSpec(
            title = "切换为新建预设接口？",
            message = "当前正在编辑已保存接口「${pendingDraftSwitch.editingProfileName}」。套用预设将退出当前编辑，改为新建空密钥接口（不会删除原接口），确定继续吗？",
            confirmLabel = "切换并新建",
            cancelLabel = "继续编辑",
            destructive = false,
            onConfirm = pendingDraftSwitch.applySwitch
        ) to onClearDraftSwitch
        else -> GmoConfirmSpec(
            title = "放弃当前未保存的接口草稿？",
            message = "切换编辑目标或套用预设将覆盖当前尚未保存的草稿输入。",
            confirmLabel = "放弃并切换",
            cancelLabel = "继续编辑",
            destructive = true,
            onConfirm = pendingDraftSwitch.applySwitch
        ) to onClearDraftSwitch
    }
    pendingDeleteProfile != null -> GmoConfirmSpec(
        title = "删除已保存的 AI 接口？",
        message = "确定要删除接口「${pendingDeleteProfile.name}」及其保存的密钥吗？删除后无法恢复。",
        confirmLabel = "确认删除",
        destructive = true,
        instanceKey = pendingDeleteProfile.id,
        onConfirm = { onConfirmDelete(pendingDeleteProfile) }
    ) to onClearDelete
    else -> null
}

@NonRestartableComposable
@Composable
private fun AiModelPoolEditorList(
    context: android.content.Context,
    pool: com.example.globalminusone.data.ai.AiModelPoolConfig,
    targetSlot: AiUsageSlot,
    draft: AiProfileDraft,
    busy: Boolean,
    onDraftChange: (AiProfileDraft) -> Unit,
    onBaselineChange: (AiProfileDraft) -> Unit,
    onRequestDraftSwitch: (switchingToNewOrPreset: Boolean, applySwitch: () -> Unit) -> Unit,
    onRequestDelete: (AiProviderProfile) -> Unit,
    onStatus: (String) -> Unit,
    isSlotCurrent: (AiUsageSlot) -> Boolean,
    modifier: Modifier = Modifier,
    runAsync: (suspend () -> Unit) -> Unit
) {
    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SavedProfilesList(
                profiles = pool.profiles,
                activeId = resolvePoolActiveProfileId(pool, targetSlot),
                busy = busy,
                onEdit = { p ->
                    onRequestDraftSwitch(false) {
                        val loaded = profileToDraft(p)
                        onDraftChange(loaded)
                        onBaselineChange(loaded)
                        onStatus("正在编辑：${p.name}")
                    }
                },
                onEnable = { p ->
                    runAsync {
                        onStatus(enablePoolProfileAction(context, p, targetSlot))
                    }
                },
                onDelete = onRequestDelete
            )
        }
        item { GmoHairlineDivider() }
        item {
            AiProfileDraftFields(
                draft = draft,
                enabled = !busy,
                onDraftChange = onDraftChange,
                onNewBlankDraft = { blank ->
                    onRequestDraftSwitch(true) {
                        onDraftChange(blank)
                        onBaselineChange(blank)
                    }
                },
                onSelectPresetDraft = { presetDraft ->
                    onRequestDraftSwitch(true) {
                        onDraftChange(presetDraft)
                    }
                }
            )
        }
        item {
            AiProfileEditorActions(
                busy = busy,
                onFetch = {
                    val opSlot = targetSlot
                    val opDraft = draft
                    runAsync {
                        applyFetchModelsForDraft(context, opDraft).let { (nextDraft, msg) ->
                            if (nextDraft != null && isSlotCurrent(opSlot)) onDraftChange(nextDraft)
                            onStatus(msg)
                        }
                    }
                },
                onTest = {
                    val opDraft = draft
                    runAsync {
                        val key = opDraft.apiKey.ifBlank {
                            withContext(Dispatchers.IO) { AiModelPoolStore.getApiKey(context, opDraft.editingId) }
                        }
                        onStatus(testAiEndpointConnectivity(opDraft.baseUrl, key, resolveDraftTargetModel(opDraft)))
                    }
                },
                onSave = {
                    val opSlot = targetSlot
                    val opDraft = draft
                    runAsync {
                        saveDraftProfileAction(context, opDraft, opSlot).let { (savedDraft, msg) ->
                            if (savedDraft != null && isSlotCurrent(opSlot)) {
                                onDraftChange(savedDraft)
                                onBaselineChange(savedDraft)
                            }
                            onStatus(msg)
                        }
                    }
                }
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SavedProfilesList(
    profiles: List<AiProviderProfile>,
    activeId: String,
    busy: Boolean,
    onEdit: (AiProviderProfile) -> Unit,
    onEnable: (AiProviderProfile) -> Unit,
    onDelete: (AiProviderProfile) -> Unit
) {
    if (profiles.isEmpty()) return
    val gmo = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("已保存接口 (${profiles.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = gmo.textPrimary)
        profiles.forEach { p ->
            SavedProfileCard(p, p.id == activeId, busy, { onEdit(p) }, { onEnable(p) }, { onDelete(p) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun AiProfileEditorActions(
    busy: Boolean,
    onFetch: () -> Unit,
    onTest: () -> Unit,
    onSave: () -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        PoolActionPill(if (busy) "处理中" else "拉取 /models", enabled = !busy, primary = false, onClick = onFetch)
        PoolActionPill("测试连通", enabled = !busy, primary = false, onClick = onTest)
        PoolActionPill("保存并设为当前", enabled = !busy, primary = true, onClick = onSave)
    }
}

@NonRestartableComposable
@Composable
private fun PoolActionPill(
    label: String,
    enabled: Boolean,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = if (primary) gmo.ctaPrimaryBg else gmo.surfaceControl,
        modifier = modifier
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
            color = when {
                !enabled -> gmo.textMuted
                primary -> gmo.ctaPrimaryFg
                else -> gmo.textPrimary
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp)
        )
    }
}

@Composable
private fun AiProfileDraftFields(
    draft: AiProfileDraft,
    enabled: Boolean,
    onDraftChange: (AiProfileDraft) -> Unit,
    onNewBlankDraft: (AiProfileDraft) -> Unit,
    onSelectPresetDraft: (AiProfileDraft) -> Unit
) {
    val gmo = GmoTheme.colors
    var keyVisible by remember { mutableStateOf(false) }
    val parsedModels = remember(draft.modelsText) {
        draft.modelsText.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
    val fieldShape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AiProfilePresetBar(
            draft = draft,
            enabled = enabled,
            onNewBlankDraft = onNewBlankDraft,
            onSelectPresetDraft = onSelectPresetDraft
        )
        GmoTextField(
            value = draft.name,
            onValueChange = { onDraftChange(draft.copy(name = it)) },
            label = { Text("显示名称", fontSize = 11.5.sp) },
            singleLine = true,
            enabled = enabled,
            shape = fieldShape,
            colors = gmo,
            modifier = Modifier.fillMaxWidth()
        )
        GmoTextField(
            value = draft.baseUrl,
            onValueChange = { onDraftChange(draft.copy(baseUrl = it)) },
            label = { Text("Base URL (https://.../v1)", fontSize = 11.5.sp) },
            singleLine = true,
            enabled = enabled,
            shape = fieldShape,
            colors = gmo,
            modifier = Modifier.fillMaxWidth()
        )
        GmoTextField(
            value = draft.apiKey,
            onValueChange = { onDraftChange(draft.copy(apiKey = it)) },
            label = { Text(if (draft.editingId.isNotEmpty()) "API Key（留空保持原密钥）" else "API Key", fontSize = 11.5.sp) },
            singleLine = true,
            enabled = enabled,
            shape = fieldShape,
            colors = gmo,
            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { keyVisible = !keyVisible }, enabled = enabled, modifier = Modifier.size(32.dp)) {
                    Icon(if (keyVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "显示/隐藏密钥", Modifier.size(16.dp))
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        GmoTextField(
            value = draft.modelsText,
            onValueChange = { onDraftChange(draft.copy(modelsText = it)) },
            label = { Text("模型列表（逗号或换行分隔）", fontSize = 11.5.sp) },
            maxLines = 3,
            enabled = enabled,
            shape = fieldShape,
            colors = gmo,
            modifier = Modifier.fillMaxWidth()
        )
        AiProfileModelChipsRow(parsedModels, draft.selectedModel) { picked ->
            if (enabled) onDraftChange(switchDraftSelectedModel(draft, picked))
        }
        AiModelPriceFields(draft, onDraftChange, enabled = enabled)
        AiProfileCapabilityToggles(draft, enabled = enabled, onDraftChange = onDraftChange)
    }
}

@NonRestartableComposable
@Composable
private fun AiProfilePresetBar(
    draft: AiProfileDraft,
    enabled: Boolean,
    onNewBlankDraft: (AiProfileDraft) -> Unit,
    onSelectPresetDraft: (AiProfileDraft) -> Unit
) {
    val gmo = GmoTheme.colors
    val selectedPreset = AiModelPoolPolicy.providerPresets.firstOrNull {
        draft.baseUrl.trim().equals(it.baseUrl, ignoreCase = true)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("快速预设 / 新增编辑接口", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = gmo.textPrimary)
            GmoTextButton(
                enabled = enabled,
                contentColor = gmo.accentText,
                onClick = {
                    onNewBlankDraft(
                        AiProfileDraft(
                            editingId = "", name = "", baseUrl = "https://", apiKey = "",
                            modelsText = "", selectedModel = "", supportsVision = true
                        )
                    )
                }
            ) { Text("+ 新建空白接口", fontSize = 11.5.sp) }
        }
        GmoHorizontalPresetRail(
            items = AiModelPoolPolicy.providerPresets.map { GmoPresetChipItem(value = it, label = it.name) },
            selected = selectedPreset,
            onSelect = { preset ->
                if (!enabled) return@GmoHorizontalPresetRail
                onSelectPresetDraft(
                    AiProfileDraft(
                        editingId = "", name = preset.name, baseUrl = preset.baseUrl, apiKey = "",
                        modelsText = preset.suggestedModels.joinToString(", "),
                        selectedModel = preset.suggestedModels.firstOrNull().orEmpty(),
                        supportsVision = preset.supportsVision, supportsTools = preset.supportsTools
                    )
                )
            },
            colors = gmo
        )
    }
}

@NonRestartableComposable
@Composable
private fun AiProfileModelChipsRow(
    models: List<String>,
    selectedModel: String,
    onSelect: (String) -> Unit
) {
    if (models.isEmpty()) return
    GmoHorizontalPresetRail(
        items = models.map { GmoPresetChipItem(value = it, label = it) },
        selected = selectedModel.takeIf { it in models },
        onSelect = onSelect
    )
}

@NonRestartableComposable
@Composable
private fun AiProfileCapabilityToggles(
    draft: AiProfileDraft,
    enabled: Boolean,
    onDraftChange: (AiProfileDraft) -> Unit
) {
    val gmo = GmoTheme.colors
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("视觉识图", fontSize = 11.5.sp, color = gmo.textPrimary)
            GmoCompactSwitch(checked = draft.supportsVision, enabled = enabled, onCheckedChange = { onDraftChange(draft.copy(supportsVision = it)) }, colors = gmo)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("工具调用", fontSize = 11.5.sp, color = gmo.textPrimary)
            GmoCompactSwitch(checked = draft.supportsTools, enabled = enabled, onCheckedChange = { onDraftChange(draft.copy(supportsTools = it)) }, colors = gmo)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun SavedProfileCard(
    profile: AiProviderProfile,
    isAgentActive: Boolean,
    busy: Boolean,
    onEdit: () -> Unit,
    onUseForAgent: () -> Unit,
    onDelete: () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        border = if (isAgentActive) BorderStroke(1.dp, gmo.accentRing) else null
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(profile.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = gmo.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${profile.selectedModel.ifBlank { profile.models.firstOrNull().orEmpty() }} · ${profile.baseUrl}",
                        fontSize = 11.sp, color = gmo.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                if (isAgentActive) {
                    Surface(shape = RoundedCornerShape(999.dp), color = gmo.accentSoft) {
                        Text(
                            "当前使用",
                            fontSize = 10.sp,
                            color = gmo.accentText,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PoolActionPill("设为当前", enabled = !busy, primary = true, onClick = onUseForAgent)
                PoolActionPill("编辑", enabled = !busy, primary = false, onClick = onEdit)
                GmoDestructivePill(label = "删除", enabled = !busy, onClick = onDelete, colors = gmo)
            }
        }
    }
}
