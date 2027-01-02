package com.example.globalminusone.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.PanelOpenPageChoice
import com.example.globalminusone.data.policy.ScenarioPodChoice
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.ScenarioTriggerProtection
import com.example.globalminusone.data.policy.buildPanelOpenPageChoices
import com.example.globalminusone.data.policy.buildScenarioPodChoices
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogChoiceRow
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame

@Composable
internal fun AppPickerDialog(
    title: String,
    initialSelected: Set<String>,
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    var selectedSet by remember { mutableStateOf(initialSelected) }
    var searchQuery by remember { mutableStateOf("") }
    var appList by remember { mutableStateOf<List<AppItemInfo>>(emptyList()) }
    var loadingApps by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadRetryNonce by remember { mutableLongStateOf(0L) }

    LaunchedEffect(context, loadRetryNonce) {
        loadingApps = true
        loadError = null
        try {
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatchingCancellable {
                    normalizeScenarioAppCatalog(AppAndIntentLauncher.getInstalledApps(context))
                        .map { AppItemInfo(packageName = it.packageName, label = it.label) }
                }
            }
            loaded.onSuccess { list ->
                appList = list
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OVERLAY,
                    "APP_PICKER_LOAD_FAIL",
                    err.message ?: err.javaClass.simpleName
                )
                loadError = "读取应用列表失败，请重试"
            }
        } finally {
            loadingApps = false
        }
    }

    var selectedOnly by remember { mutableStateOf(false) }

    val filtered = remember(searchQuery, selectedOnly, selectedSet, appList) {
        appList.filter { app ->
            val matchText = searchQuery.isBlank() ||
                app.label.contains(searchQuery, ignoreCase = true) ||
                app.packageName.contains(searchQuery, ignoreCase = true)
            matchText && (!selectedOnly || app.packageName in selectedSet)
        }
    }

    WorkspaceDialogFrame(
        title = title,
        subtitle = "已选 ${selectedSet.size} 个应用",
        onDismiss = onDismiss,
        confirmButton = {
            FilledTonalButton(
                onClick = { onConfirm(selectedSet) },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.ctaPrimaryBg,
                    contentColor = colors.ctaPrimaryFg
                )
            ) {
                Text("保存 (${selectedSet.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = colors.textSecondary) }
        }
    ) {
        Column(modifier = Modifier.height(370.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            com.example.globalminusone.ui.shared.GmoTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("搜索应用名称或包名...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "清空搜索", modifier = Modifier.size(16.dp))
                        }
                    }
                } else null,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            GmoSegmentedControl(
                options = listOf(
                    GmoSegmentOption(false, "全部 (${appList.size})"),
                    GmoSegmentOption(true, "仅看已选 (${selectedSet.size})")
                ),
                selected = selectedOnly,
                onSelect = { selectedOnly = it },
                colors = colors
            )
            if (loadingApps) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("正在加载应用列表…", fontSize = 13.sp, color = colors.textSecondary)
                }
            } else if (loadError != null) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(loadError.orEmpty(), fontSize = 13.sp, color = colors.destructive)
                    TextButton(onClick = { loadRetryNonce++ }) {
                        Text("重新加载", color = colors.accentText)
                    }
                }
            } else if (filtered.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("未找到匹配应用", fontSize = 13.sp, color = colors.textSecondary)
                }
            } else {
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(filtered, key = { it.packageName }) { item ->
                        AppPickerSelectableRow(item, item.packageName in selectedSet) {
                            selectedSet = if (item.packageName in selectedSet) {
                                selectedSet - item.packageName
                            } else {
                                selectedSet + item.packageName
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppPickerSelectableRow(item: AppItemInfo, checked: Boolean, onToggle: () -> Unit) {
    val colors = GmoTheme.colors
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val bg = if (checked) colors.accentSoft else colors.surfaceWell
    val ringMod = if (checked) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
    Surface(
        onClick = onToggle,
        shape = shape,
        color = bg,
        modifier = Modifier.fillMaxWidth().then(ringMod)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            com.example.globalminusone.ui.shared.GmoCheckbox(checked = checked, onCheckedChange = { onToggle() })
            Spacer(modifier = Modifier.width(4.dp))
            Column {
                Text(text = item.label, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                Text(text = item.packageName, fontSize = 11.sp, color = colors.textSecondary)
            }
        }
    }
}

internal data class ScenarioRuleDraft(
    val selectedApp: InstalledAppInfo? = null,
    val useAllApps: Boolean = false,
    val volume: Float = 50f,
    val brightness: Float = 60f,
    val enabled: Boolean = true,
    val query: String = "",
    val targetPageId: String = "",
    val targetPodComponentId: String = "",
    val triggerProtection: ScenarioTriggerProtection = ScenarioTriggerProtection.NORMAL,
    val systemCondition: ScenarioSystemCondition = ScenarioSystemCondition.ANY
)

internal fun scenarioRuleToDraft(rule: ScenarioModeItem): ScenarioRuleDraft = ScenarioRuleDraft(
    selectedApp = if (rule.packageName == "*") null else InstalledAppInfo(rule.packageName, rule.appLabel, icon = null),
    useAllApps = rule.packageName == "*",
    volume = rule.volumePercent.coerceIn(0, 100).toFloat(),
    brightness = rule.brightnessPercent.coerceIn(0, 100).toFloat(),
    enabled = rule.enabled,
    targetPageId = rule.targetPageId,
    targetPodComponentId = rule.targetPodComponentId,
    triggerProtection = rule.triggerProtection,
    systemCondition = rule.systemCondition
)

internal fun scenarioRuleListItemKey(index: Int, item: ScenarioModeItem): String =
    "${item.packageName}::${item.systemCondition.name}#$index"

internal fun normalizeScenarioAppCatalog(raw: List<InstalledAppInfo>): List<InstalledAppInfo> {
    val byPackage = LinkedHashMap<String, InstalledAppInfo>(raw.size)
    for (entry in raw) {
        val pkg = entry.packageName.trim()
        if (pkg.isEmpty()) continue
        val label = entry.label.trim().ifBlank { pkg }
        val normalized = if (pkg == entry.packageName && label == entry.label) entry else entry.copy(packageName = pkg, label = label)
        val existing = byPackage[pkg]
        if (existing == null || (existing.label == pkg && label != pkg)) {
            byPackage[pkg] = normalized
        }
    }
    return byPackage.values.sortedWith(
        compareBy<InstalledAppInfo>({ it.label.lowercase(java.util.Locale.ROOT) }, { it.packageName })
    )
}

internal fun buildScenarioAppLazyKeys(apps: List<InstalledAppInfo>): List<String> {
    val seen = HashMap<String, Int>(apps.size)
    return apps.map { app ->
        val base = app.packageName.trim().ifEmpty { app.label.ifBlank { "app" } }
        val count = seen[base] ?: 0
        seen[base] = count + 1
        if (count == 0) base else "$base#$count"
    }
}

internal fun hasScenarioDraftUnsavedChanges(
    initial: ScenarioRuleDraft,
    current: ScenarioRuleDraft
): Boolean =
    initial.selectedApp?.packageName != current.selectedApp?.packageName ||
        initial.useAllApps != current.useAllApps ||
        initial.volume.toInt() != current.volume.toInt() ||
        initial.brightness.toInt() != current.brightness.toInt() ||
        initial.enabled != current.enabled ||
        initial.targetPageId != current.targetPageId ||
        initial.targetPodComponentId != current.targetPodComponentId ||
        initial.triggerProtection != current.triggerProtection ||
        initial.systemCondition != current.systemCondition

private fun describeScenarioRuleKey(
    packageName: String,
    appLabel: String,
    condition: ScenarioSystemCondition
): String {
    val targetLabel = if (packageName == "*") "全局" else appLabel.ifBlank { packageName }
    return if (condition == ScenarioSystemCondition.ANY) targetLabel else "$targetLabel · ${condition.label}"
}

internal fun buildScenarioCollisionConfirmMessage(
    existing: List<ScenarioModeItem>,
    replacement: ScenarioModeItem,
    editingOriginalKey: Pair<String, ScenarioSystemCondition>?
): String? {
    val newKey = replacement.packageName to replacement.systemCondition
    if (editingOriginalKey != null && newKey == editingOriginalKey) return null
    val collided = existing.firstOrNull { (it.packageName to it.systemCondition) == newKey } ?: return null
    val targetDesc = describeScenarioRuleKey(collided.packageName, collided.appLabel, collided.systemCondition)
    if (editingOriginalKey == null) {
        return "已存在「$targetDesc」的同条件规则，保存将覆盖原规则配置。"
    }
    val originalRule = existing.firstOrNull { (it.packageName to it.systemCondition) == editingOriginalKey }
    val origDesc = if (originalRule != null) {
        describeScenarioRuleKey(originalRule.packageName, originalRule.appLabel, originalRule.systemCondition)
    } else {
        describeScenarioRuleKey(editingOriginalKey.first, editingOriginalKey.first, editingOriginalKey.second)
    }
    return "您正在将原规则「$origDesc」改为「$targetDesc」，但目标条件已存在规则「$targetDesc」。继续保存将同时移除原规则并覆盖目标规则（合并为 1 条），确定继续吗？"
}

private enum class ScenarioDiscardAction {
    RETURN_TO_LIST,
    CLOSE_DIALOG
}

private data class PendingScenarioOverwrite(
    val replacement: ScenarioModeItem,
    val message: String
)

internal fun applyScenarioRuleWriteOutcome(
    saved: Boolean,
    onSuccess: () -> Unit,
    onFailure: () -> Unit
): Boolean {
    if (saved) onSuccess() else onFailure()
    return saved
}

internal fun upsertScenarioRuleList(
    existing: List<ScenarioModeItem>,
    newRule: ScenarioModeItem,
    editingOriginalKey: Pair<String, ScenarioSystemCondition>? = null
): List<ScenarioModeItem> {
    val newKey = newRule.packageName to newRule.systemCondition
    val withoutDuplicates = existing.filterNot { item ->
        val k = item.packageName to item.systemCondition
        k == newKey || (editingOriginalKey != null && k == editingOriginalKey)
    }
    return withoutDuplicates + newRule
}

@Composable
private fun rememberScenarioAppCatalog(
    context: android.content.Context,
    active: Boolean
): Triple<List<InstalledAppInfo>, Boolean, Pair<String?, () -> Unit>> {
    var apps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var loadingApps by remember { mutableStateOf(false) }
    var appsLoadError by remember { mutableStateOf<String?>(null) }
    var appsRetryNonce by remember { mutableLongStateOf(0L) }

    LaunchedEffect(active, appsRetryNonce) {
        if (!active || (apps.isNotEmpty() && appsLoadError == null)) return@LaunchedEffect
        loadingApps = true
        appsLoadError = null
        try {
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatchingCancellable {
                    normalizeScenarioAppCatalog(AppAndIntentLauncher.getInstalledApps(context))
                }
            }
            loaded.onSuccess { list ->
                apps = list
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OVERLAY,
                    "SCENARIO_APP_LOAD_FAIL",
                    err.message ?: err.javaClass.simpleName
                )
                appsLoadError = "读取应用列表失败，请重试"
            }
        } finally {
            loadingApps = false
        }
    }
    return Triple(apps, loadingApps, appsLoadError to { appsRetryNonce++ })
}

@androidx.compose.runtime.Stable
private class ScenarioModeFormController {
    var editingForm by mutableStateOf(false)
    var editingOriginalKey by mutableStateOf<Pair<String, ScenarioSystemCondition>?>(null)
    var initialDraft by mutableStateOf(ScenarioRuleDraft())
    var draft by mutableStateOf(ScenarioRuleDraft())
    var pendingDiscardAction by mutableStateOf<ScenarioDiscardAction?>(null)

    val isEditingExisting: Boolean get() = editingForm && editingOriginalKey != null

    fun openNew() {
        editingOriginalKey = null
        ScenarioRuleDraft().also { initialDraft = it; draft = it }
        editingForm = true
    }

    fun openEdit(target: ScenarioModeItem) {
        editingOriginalKey = target.packageName to target.systemCondition
        scenarioRuleToDraft(target).also { initialDraft = it; draft = it }
        editingForm = true
    }

    fun resetToList() {
        editingForm = false
        editingOriginalKey = null
        initialDraft = ScenarioRuleDraft()
        draft = ScenarioRuleDraft()
        pendingDiscardAction = null
    }

    fun executeDiscard(action: ScenarioDiscardAction, onDismiss: () -> Unit) {
        if (action == ScenarioDiscardAction.RETURN_TO_LIST) resetToList() else onDismiss()
    }

    fun requestDiscard(action: ScenarioDiscardAction, onDismiss: () -> Unit) {
        if (!editingForm || !hasScenarioDraftUnsavedChanges(initialDraft, draft)) {
            executeDiscard(action, onDismiss)
        } else {
            pendingDiscardAction = action
        }
    }
}

@Composable
internal fun ScenarioModeManageDialog(
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val (pages, subPanels, scenarioModes) = repository.collectStateSlice {
        Triple(it.pages, it.subPanels, it.advancedConfig.scenarioModes)
    }.value
    val pageChoices = remember(pages, subPanels) { buildPanelOpenPageChoices(pages, subPanels) }
    val pageLabels = remember(pageChoices) { pageChoices.associate { it.pageId to it.label } }
    val podChoices = remember(pages) { buildScenarioPodChoices(pages) }
    val podLabels = remember(podChoices) { podChoices.associate { it.componentId to it.label } }
    val form = remember { ScenarioModeFormController() }
    var pendingDeleteRule by remember { mutableStateOf<ScenarioModeItem?>(null) }
    var pendingOverwrite by remember { mutableStateOf<PendingScenarioOverwrite?>(null) }
    val (apps, loadingApps, errorAndRetry) = rememberScenarioAppCatalog(context, form.editingForm)

    fun commitRule(newRule: ScenarioModeItem) {
        val saved = repository.updateAdvancedConfig { cfg ->
            cfg.copy(scenarioModes = upsertScenarioRuleList(cfg.scenarioModes, newRule, form.editingOriginalKey))
        }
        applyScenarioRuleWriteOutcome(
            saved = saved,
            onSuccess = form::resetToList,
            onFailure = {
                Toast.makeText(context, "保存情景规则失败（可能布局已锁定或存储受限）", Toast.LENGTH_SHORT).show()
            }
        )
    }

    fun handleSaveDraft() {
        val newRule = buildScenarioRuleFromDraft(form.draft) ?: return
        val collisionMsg = buildScenarioCollisionConfirmMessage(scenarioModes, newRule, form.editingOriginalKey)
        if (collisionMsg != null) pendingOverwrite = PendingScenarioOverwrite(newRule, collisionMsg) else commitRule(newRule)
    }

    WorkspaceDialogFrame(
        title = resolveScenarioDialogTitle(form.editingForm, form.isEditingExisting),
        subtitle = if (form.editingForm) "设置应用专属音量、亮度、呼出页与浮舱" else "进入指定应用自动调节亮度、音量与默认页",
        onDismiss = { form.requestDiscard(ScenarioDiscardAction.CLOSE_DIALOG, onDismiss) },
        dismissOnClickOutside = !form.editingForm,
        dismissButton = {
            ScenarioDialogDismissAction(form.editingForm, colors.textSecondary, colors.surfaceControl, colors.textPrimary) {
                if (form.editingForm) {
                    form.requestDiscard(ScenarioDiscardAction.RETURN_TO_LIST, onDismiss)
                } else {
                    form.openNew()
                }
            }
        },
        confirmButton = {
            ScenarioDialogConfirmAction(
                addingRule = form.editingForm,
                isEditingExisting = form.isEditingExisting,
                draft = form.draft,
                colors = colors,
                onDismiss = onDismiss,
                onSaveDraft = ::handleSaveDraft
            )
        }
    ) {
        if (form.editingForm) {
            ScenarioRuleAddContent(
                apps = apps,
                loadingApps = loadingApps,
                loadError = errorAndRetry.first,
                onRetryLoadApps = errorAndRetry.second,
                pageChoices = pageChoices,
                podChoices = podChoices,
                draft = form.draft,
                onDraftChange = { form.draft = it }
            )
        } else {
            ScenarioRuleListContent(
                list = scenarioModes,
                pageLabels = pageLabels,
                podLabels = podLabels,
                onToggleEnabled = { target, enabled -> toggleScenarioRuleWithFeedback(context, repository, target, enabled) },
                onEdit = form::openEdit,
                onDelete = { pendingDeleteRule = it }
            )
        }
    }
    ScenarioRuleConfirmDialogs(
        pendingDelete = pendingDeleteRule,
        pendingOverwrite = pendingOverwrite,
        pendingDiscard = form.pendingDiscardAction,
        onDismissDelete = { pendingDeleteRule = null },
        onConfirmDelete = { target -> deleteScenarioRuleWithFeedback(context, repository, target) },
        onDismissOverwrite = { pendingOverwrite = null },
        onConfirmOverwrite = ::commitRule,
        onDismissDiscard = { form.pendingDiscardAction = null },
        onConfirmDiscard = { action -> form.executeDiscard(action, onDismiss) }
    )
}

private fun toggleScenarioRuleWithFeedback(
    context: android.content.Context,
    repository: MinusOneRepository,
    target: ScenarioModeItem,
    enabled: Boolean
) {
    val saved = repository.updateAdvancedConfig { cfg ->
        cfg.copy(
            scenarioModes = cfg.scenarioModes.map { item ->
                if (item.packageName == target.packageName && item.systemCondition == target.systemCondition) {
                    item.copy(enabled = enabled)
                } else {
                    item
                }
            }
        )
    }
    if (!saved) {
        Toast.makeText(context, "更新情景规则开关失败（可能布局已锁定或存储受限）", Toast.LENGTH_SHORT).show()
    }
}

private fun deleteScenarioRuleWithFeedback(
    context: android.content.Context,
    repository: MinusOneRepository,
    target: ScenarioModeItem
) {
    val deleted = repository.updateAdvancedConfig { cfg ->
        cfg.copy(
            scenarioModes = cfg.scenarioModes.filterNot {
                it.packageName == target.packageName && it.systemCondition == target.systemCondition
            }
        )
    }
    if (!deleted) {
        Toast.makeText(context, "删除情景规则失败（可能布局已锁定或存储受限）", Toast.LENGTH_SHORT).show()
    }
}

private fun buildScenarioRuleFromDraft(draft: ScenarioRuleDraft): ScenarioModeItem? {
    val pkg = if (draft.useAllApps) "*" else (draft.selectedApp?.packageName ?: return null)
    val label = if (draft.useAllApps) draft.systemCondition.label else (draft.selectedApp?.label ?: pkg)
    return ScenarioModeItem(
        packageName = pkg,
        appLabel = label,
        volumePercent = draft.volume.toInt().coerceIn(0, 100),
        brightnessPercent = draft.brightness.toInt().coerceIn(0, 100),
        enabled = draft.enabled,
        targetPageId = draft.targetPageId,
        targetPodComponentId = draft.targetPodComponentId,
        triggerProtection = draft.triggerProtection,
        systemCondition = draft.systemCondition
    )
}

@Composable
private fun ScenarioDialogDismissAction(
    addingRule: Boolean,
    secondaryColor: Color,
    controlBg: Color,
    primaryText: Color,
    onToggleAdding: () -> Unit
) {
    if (addingRule) {
        TextButton(onClick = onToggleAdding) { Text("返回列表", color = secondaryColor) }
    } else {
        FilledTonalButton(
            onClick = onToggleAdding,
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = controlBg, contentColor = primaryText)
        ) { Text("＋ 新增规则") }
    }
}

@Composable
private fun ScenarioDialogConfirmAction(
    addingRule: Boolean,
    isEditingExisting: Boolean,
    draft: ScenarioRuleDraft,
    colors: com.example.globalminusone.theme.GmoColors,
    onDismiss: () -> Unit,
    onSaveDraft: () -> Unit
) {
    if (!addingRule) {
        TextButton(onClick = onDismiss) { Text("完成", color = colors.accentText) }
        return
    }
    val canSave = if (draft.useAllApps) draft.systemCondition != ScenarioSystemCondition.ANY else draft.selectedApp != null
    FilledTonalButton(
        enabled = canSave,
        onClick = onSaveDraft,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = colors.ctaPrimaryBg,
            contentColor = colors.ctaPrimaryFg
        )
    ) { Text(if (isEditingExisting) "保存修改" else "保存规则") }
}

@Composable
private fun ScenarioRuleConfirmDialogs(
    pendingDelete: ScenarioModeItem?,
    pendingOverwrite: PendingScenarioOverwrite?,
    pendingDiscard: ScenarioDiscardAction?,
    onDismissDelete: () -> Unit,
    onConfirmDelete: (ScenarioModeItem) -> Unit,
    onDismissOverwrite: () -> Unit,
    onConfirmOverwrite: (ScenarioModeItem) -> Unit,
    onDismissDiscard: () -> Unit,
    onConfirmDiscard: (ScenarioDiscardAction) -> Unit
) {
    pendingDelete?.let { target ->
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "删除情景规则？",
                message = "确定要删除「${target.appLabel}」的自动情景规则吗？",
                confirmLabel = "确认删除",
                destructive = true,
                onConfirm = { onConfirmDelete(target) }
            ),
            onDismiss = onDismissDelete
        )
    }
    pendingOverwrite?.let { overwrite ->
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "覆盖已有情景规则？",
                message = overwrite.message,
                confirmLabel = "确认覆盖",
                destructive = true,
                onConfirm = { onConfirmOverwrite(overwrite.replacement) }
            ),
            onDismiss = onDismissOverwrite
        )
    }
    pendingDiscard?.let { action ->
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "放弃未保存的修改？",
                message = "当前情景规则有未保存的编辑内容，离开后将丢失这些修改。",
                confirmLabel = "确认放弃",
                destructive = true,
                onConfirm = { onConfirmDiscard(action) }
            ),
            onDismiss = onDismissDiscard
        )
    }
}

private fun resolveScenarioDraftHeader(draft: ScenarioRuleDraft): String = when {
    draft.useAllApps && draft.systemCondition == ScenarioSystemCondition.ANY -> "全局条件需选具体状态（充电/蓝牙/横屏/夜间）："
    draft.useAllApps -> "触发条件：全局 · ${draft.systemCondition.label}"
    else -> draft.selectedApp?.let { "已选应用：${it.label}" } ?: "请先点选下方应用（或切为全局条件）："
}

internal fun selectScenarioDraftApp(
    draft: ScenarioRuleDraft,
    app: InstalledAppInfo
): ScenarioRuleDraft = draft.copy(selectedApp = app, useAllApps = false)

@Composable
private fun ScenarioRuleDraftControls(
    pageChoices: List<PanelOpenPageChoice>,
    podChoices: List<ScenarioPodChoice>,
    draft: ScenarioRuleDraft,
    onDraftChange: (ScenarioRuleDraft) -> Unit
) {
    val colors = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            resolveScenarioDraftHeader(draft),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = colors.accentText
        )
        ScenarioSystemConditionRow(
            selected = draft.systemCondition,
            useAllApps = draft.useAllApps,
            onSelectCondition = { onDraftChange(draft.copy(systemCondition = it)) },
            onToggleAllApps = { all -> onDraftChange(draft.copy(useAllApps = all, selectedApp = if (all) null else draft.selectedApp)) }
        )
        GmoSlimSliderRow(
            label = "媒体音量",
            value = draft.volume,
            valueRange = 0f..100f,
            valueText = "${draft.volume.toInt()}%",
            onValueChange = { onDraftChange(draft.copy(volume = it)) },
            dragPeekEnabled = false,
            colors = colors
        )
        GmoSlimSliderRow(
            label = "屏幕亮度",
            value = draft.brightness,
            valueRange = 0f..100f,
            valueText = "${draft.brightness.toInt()}%",
            onValueChange = { onDraftChange(draft.copy(brightness = it)) },
            dragPeekEnabled = false,
            colors = colors
        )
        ScenarioPageTargetRow(pageChoices, draft.targetPageId) { onDraftChange(draft.copy(targetPageId = it)) }
        if (podChoices.isNotEmpty()) {
            ScenarioPodTargetRow(podChoices, draft.targetPodComponentId) { onDraftChange(draft.copy(targetPodComponentId = it)) }
        }
        ScenarioProtectionRow(draft.triggerProtection) { onDraftChange(draft.copy(triggerProtection = it)) }
        com.example.globalminusone.ui.shared.GmoTextField(
            value = draft.query, onValueChange = { onDraftChange(draft.copy(query = it)) },
            placeholder = { Text("搜索应用名称或包名…") },
            leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)) },
            trailingIcon = if (draft.query.isNotEmpty()) {
                {
                    IconButton({ onDraftChange(draft.copy(query = "")) }, Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, "清空搜索", Modifier.size(16.dp))
                    }
                }
            } else null,
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
    }
}

@Composable
private fun ScenarioRuleAddContent(
    apps: List<InstalledAppInfo>,
    loadingApps: Boolean,
    loadError: String?,
    onRetryLoadApps: () -> Unit,
    pageChoices: List<PanelOpenPageChoice>,
    podChoices: List<ScenarioPodChoice>,
    draft: ScenarioRuleDraft,
    onDraftChange: (ScenarioRuleDraft) -> Unit
) {
    val colors = GmoTheme.colors
    val deduplicatedApps = remember(apps) { normalizeScenarioAppCatalog(apps) }
    val filteredApps = remember(draft.query, deduplicatedApps) {
        val q = draft.query.trim()
        if (q.isEmpty()) deduplicatedApps
        else deduplicatedApps.filter { it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true) }
    }
    val itemKeys = remember(filteredApps) { buildScenarioAppLazyKeys(filteredApps) }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item(key = "scenario_draft_controls") {
            ScenarioRuleDraftControls(pageChoices, podChoices, draft, onDraftChange)
        }
        when {
            loadingApps -> item(key = "apps_loading") {
                Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                    Text("正在加载应用列表…", fontSize = 13.sp, color = colors.textSecondary)
                }
            }
            loadError != null -> item(key = "apps_error") {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(loadError, fontSize = 12.5.sp, color = colors.destructive)
                    TextButton(onClick = onRetryLoadApps) {
                        Text("重新加载", color = colors.accentText)
                    }
                }
            }
            filteredApps.isEmpty() -> item(key = "apps_empty") {
                Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                    Text("未找到匹配应用", fontSize = 12.sp, color = colors.textSecondary)
                }
            }
            else -> itemsIndexed(filteredApps, key = { idx, _ -> itemKeys[idx] }) { _, app ->
                WorkspaceDialogChoiceRow(
                    label = app.label, subtitle = app.packageName,
                    selected = draft.selectedApp?.packageName == app.packageName,
                    onClick = { onDraftChange(selectScenarioDraftApp(draft, app)) }
                )
            }
        }
    }
}

@Composable
private fun ScenarioPageTargetRow(
    pageChoices: List<PanelOpenPageChoice>,
    selectedPageId: String,
    onSelect: (String) -> Unit
) {
    val items = remember(pageChoices) {
        listOf(GmoPresetChipItem("", "不切换页面")) + pageChoices.map { GmoPresetChipItem(it.pageId, it.label) }
    }
    GmoHorizontalPresetRail(items = items, selected = selectedPageId, onSelect = onSelect)
}

@Composable
private fun ScenarioPodTargetRow(
    podChoices: List<ScenarioPodChoice>,
    selectedPodId: String,
    onSelect: (String) -> Unit
) {
    val items = remember(podChoices) {
        listOf(GmoPresetChipItem("", "不弹浮舱")) + podChoices.map { GmoPresetChipItem(it.componentId, it.label) }
    }
    GmoHorizontalPresetRail(items = items, selected = selectedPodId, onSelect = onSelect)
}

@Composable
private fun ScenarioProtectionRow(
    selected: ScenarioTriggerProtection,
    onSelect: (ScenarioTriggerProtection) -> Unit
) {
    val items = remember { ScenarioTriggerProtection.entries.map { GmoPresetChipItem(it, it.label) } }
    GmoHorizontalPresetRail(items = items, selected = selected, onSelect = onSelect)
}

private fun resolveScenarioDialogTitle(editingForm: Boolean, isEditingExisting: Boolean): String = when {
    isEditingExisting -> "编辑情景规则"
    editingForm -> "新增情景规则"
    else -> "应用情景模式"
}

private fun formatScenarioRuleSummary(
    item: ScenarioModeItem,
    pageLabels: Map<String, String>,
    podLabels: Map<String, String>
): String {
    val pageNote = item.targetPageId.takeIf { it.isNotBlank() }?.let { id -> pageLabels[id] ?: "指定页" }
    val podNote = item.targetPodComponentId.takeIf { it.isNotBlank() }?.let { id -> podLabels[id] ?: "指定浮舱" }
    val protNote = item.triggerProtection.takeIf { it != ScenarioTriggerProtection.NORMAL }?.shortLabel
    val condNote = item.systemCondition.takeIf { it != ScenarioSystemCondition.ANY }?.label
    return buildList {
        if (!item.enabled) add("已暂停")
        add("音量:${item.volumePercent}%")
        add("亮度:${item.brightnessPercent}%")
        condNote?.let { add("条件:$it") }
        pageNote?.let { add("呼出:$it") }
        podNote?.let { add("浮舱:$it") }
        protNote?.let { add("防误触:$it") }
    }.joinToString(" · ")
}

@Composable
private fun ScenarioRuleListContent(
    list: List<ScenarioModeItem>,
    pageLabels: Map<String, String>,
    podLabels: Map<String, String>,
    onToggleEnabled: (ScenarioModeItem, Boolean) -> Unit,
    onEdit: (ScenarioModeItem) -> Unit,
    onDelete: (ScenarioModeItem) -> Unit
) {
    val colors = GmoTheme.colors
    Column(modifier = Modifier.height(260.dp)) {
        if (list.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("暂未配置任何情景规则，点击下方“新增规则”添加", color = colors.textSecondary, fontSize = 13.sp)
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(list, key = { idx, item -> scenarioRuleListItemKey(idx, item) }) { _, item ->
                    ScenarioRuleItemCard(
                        item = item,
                        summary = formatScenarioRuleSummary(item, pageLabels, podLabels),
                        onToggleEnabled = { onToggleEnabled(item, it) },
                        onEdit = { onEdit(item) },
                        onDelete = { onDelete(item) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ScenarioRuleItemCard(
    item: ScenarioModeItem,
    summary: String,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.surfaceWell,
        modifier = Modifier.alpha(if (item.enabled) 1f else 0.65f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(item.appLabel, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                Text(summary, fontSize = 11.5.sp, color = colors.textSecondary)
            }
            TextButton(onClick = onEdit) {
                Text("编辑", color = colors.accentText, fontSize = 12.sp)
            }
            GmoCompactSwitch(checked = item.enabled, onCheckedChange = onToggleEnabled, colors = colors)
            IconButton(onClick = onDelete) {
                Icon(Icons.DeleteOutline, contentDescription = "删除", tint = colors.destructive)
            }
        }
    }
}

@Composable
internal fun EyeProtectionColorDialog(
    currentColor: Long,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GmoTheme.colors
    val presetColors = listOf(
        Pair("经典暖黄", 0x26FFB100L),
        Pair("琥珀蜜色", 0x26FFA000L),
        Pair("晚霞暖橙", 0x26FF8000L),
        Pair("护眼淡绿", 0x2680FF80L),
        Pair("深色浓黄", 0x33FFB100L)
    )
    var selectedColor by remember(currentColor) { mutableLongStateOf(currentColor) }
    val hasChanges = selectedColor != currentColor
    WorkspaceDialogFrame(
        title = "选择全局护眼色",
        subtitle = "在下方预览滤镜色调，点「应用」后保存生效",
        onDismiss = onDismiss,
        dismissOnClickOutside = !hasChanges,
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = colors.textSecondary) } },
        confirmButton = {
            FilledTonalButton(
                onClick = { onSelect(selectedColor); onDismiss() },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.ctaPrimaryBg,
                    contentColor = colors.ctaPrimaryFg
                )
            ) { Text("应用") }
        }
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().height(42.dp),
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            color = colors.surfaceWell
        ) {
            Box(Modifier.fillMaxWidth().background(Color(selectedColor)), contentAlignment = Alignment.Center) {
                Text("当前护眼滤镜效果示例 · 阅读文本", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(presetColors, key = { it.second }) { (name, hex) ->
                EyeProtectionColorOptionRow(name = name, hex = hex, selected = selectedColor == hex) {
                    selectedColor = hex
                }
            }
        }
    }
}

@Composable
private fun EyeProtectionColorOptionRow(
    name: String,
    hex: Long,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = GmoTheme.colors
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val bg = if (selected) colors.accentSoft else colors.surfaceWell
    val ringMod = if (selected) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
    Surface(
        onClick = onClick,
        shape = shape,
        color = bg,
        modifier = Modifier.fillMaxWidth().then(ringMod)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(hex or 0xFF000000L))
                    .border(0.6.dp, colors.hairline, CircleShape)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = name,
                fontSize = 13.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) colors.accentText else colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            if (selected) Icon(Icons.Check, contentDescription = "已选", tint = colors.accentText)
        }
    }
}
