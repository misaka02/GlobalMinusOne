package com.example.globalminusone.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.policy.PanelOpenPageChoice
import com.example.globalminusone.data.policy.ScenarioPodChoice
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.ScenarioTriggerProtection
import com.example.globalminusone.data.policy.buildPanelOpenPageChoices
import com.example.globalminusone.data.policy.buildScenarioPodChoices
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice

@Composable
internal fun AppPickerDialog(
    title: String,
    initialSelected: Set<String>,
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var selectedSet by remember { mutableStateOf(initialSelected) }
    var searchQuery by remember { mutableStateOf("") }
    var appList by remember { mutableStateOf<List<AppItemInfo>>(emptyList()) }
    var loadingApps by remember { mutableStateOf(true) }

    LaunchedEffect(context) {
        loadingApps = true
        val installed = com.example.globalminusone.system.AppAndIntentLauncher.getInstalledApps(context)
        appList = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            installed.map { AppItemInfo(packageName = it.packageName, label = it.label) }
                .distinctBy { it.packageName }
                .sortedBy { it.label }
        }
        loadingApps = false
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
            FilledTonalButton(onClick = { onConfirm(selectedSet) }) {
                Text("保存 (${selectedSet.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    ) {
        Column(modifier = Modifier.height(370.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !selectedOnly,
                    onClick = { selectedOnly = false },
                    label = { Text("全部 (${appList.size})", fontSize = 11.5.sp) }
                )
                FilterChip(
                    selected = selectedOnly,
                    onClick = { selectedOnly = true },
                    label = { Text("仅看已选 (${selectedSet.size})", fontSize = 11.5.sp) }
                )
            }
            if (loadingApps) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("正在加载应用列表…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (filtered.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("未找到匹配应用", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    val bg = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainerLow
    val border = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(0.6.dp, border)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = checked, onCheckedChange = { onToggle() })
            Spacer(modifier = Modifier.width(4.dp))
            Column {
                Text(text = item.label, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                Text(text = item.packageName, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal data class ScenarioRuleDraft(
    val selectedApp: InstalledAppInfo? = null,
    val useAllApps: Boolean = false,
    val volume: Float = 50f,
    val brightness: Float = 60f,
    val query: String = "",
    val targetPageId: String = "",
    val targetPodComponentId: String = "",
    val triggerProtection: ScenarioTriggerProtection = ScenarioTriggerProtection.NORMAL,
    val systemCondition: ScenarioSystemCondition = ScenarioSystemCondition.ANY
)

@Composable
internal fun ScenarioModeManageDialog(
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val (pages, subPanels, scenarioModes) = repository.collectStateSlice {
        Triple(it.pages, it.subPanels, it.advancedConfig.scenarioModes)
    }.value
    val scopeState = remember(pages, subPanels) { GlobalMinusOneState(pages = pages, subPanels = subPanels) }
    val pageChoices = remember(scopeState) { buildPanelOpenPageChoices(scopeState) }
    val pageLabels = remember(pageChoices) { pageChoices.associate { it.pageId to it.label } }
    val podChoices = remember(scopeState) { buildScenarioPodChoices(scopeState) }
    val podLabels = remember(podChoices) { podChoices.associate { it.componentId to it.label } }
    var addingRule by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var loadingApps by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(ScenarioRuleDraft()) }

    LaunchedEffect(addingRule) {
        if (addingRule && apps.isEmpty()) {
            loadingApps = true
            apps = AppAndIntentLauncher.getInstalledApps(context)
            loadingApps = false
        }
    }

    WorkspaceDialogFrame(
        title = if (addingRule) "新增情景规则" else "应用情景模式",
        subtitle = if (addingRule) "设置应用专属音量、亮度、呼出页与默认浮舱" else "进入指定应用自动调节亮度、音量、默认页与默认浮舱",
        onDismiss = onDismiss,
        dismissButton = {
            if (addingRule) TextButton(onClick = { addingRule = false }) { Text("返回列表") }
            else FilledTonalButton(onClick = { addingRule = true }) { Text("＋ 新增规则") }
        },
        confirmButton = {
            if (addingRule) {
                val canSave = if (draft.useAllApps) draft.systemCondition != ScenarioSystemCondition.ANY else draft.selectedApp != null
                FilledTonalButton(enabled = canSave, onClick = {
                    val pkg = if (draft.useAllApps) "*" else (draft.selectedApp?.packageName ?: return@FilledTonalButton)
                    val label = if (draft.useAllApps) draft.systemCondition.label else (draft.selectedApp?.label ?: pkg)
                    val newRule = ScenarioModeItem(
                        packageName = pkg, appLabel = label,
                        volumePercent = draft.volume.toInt().coerceIn(0, 100),
                        brightnessPercent = draft.brightness.toInt().coerceIn(0, 100),
                        enabled = true, targetPageId = draft.targetPageId,
                        targetPodComponentId = draft.targetPodComponentId,
                        triggerProtection = draft.triggerProtection,
                        systemCondition = draft.systemCondition
                    )
                    repository.updateAdvancedConfig { cfg ->
                        val filtered = cfg.scenarioModes.filterNot {
                            it.packageName == pkg && it.systemCondition == draft.systemCondition
                        }
                        cfg.copy(scenarioModes = filtered + newRule)
                    }
                    addingRule = false
                    draft = ScenarioRuleDraft()
                }) { Text("保存规则") }
            } else {
                TextButton(onClick = onDismiss) { Text("完成") }
            }
        }
    ) {
        if (addingRule) {
            ScenarioRuleAddContent(apps, loadingApps, pageChoices, podChoices, draft) { draft = it }
        } else {
            ScenarioRuleListContent(scenarioModes, pageLabels, podLabels) { target ->
                repository.updateAdvancedConfig { cfg ->
                    cfg.copy(
                        scenarioModes = cfg.scenarioModes.filterNot {
                            it.packageName == target.packageName && it.systemCondition == target.systemCondition
                        }
                    )
                }
            }
        }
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            resolveScenarioDraftHeader(draft), fontSize = 13.sp, fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary
        )
        ScenarioSystemConditionRow(
            selected = draft.systemCondition, useAllApps = draft.useAllApps,
            onSelectCondition = { onDraftChange(draft.copy(systemCondition = it)) },
            onToggleAllApps = { all -> onDraftChange(draft.copy(useAllApps = all, selectedApp = if (all) null else draft.selectedApp)) }
        )
        Text("音量 ${draft.volume.toInt()}% · 亮度 ${draft.brightness.toInt()}%", fontSize = 12.sp)
        Slider(value = draft.volume, onValueChange = { onDraftChange(draft.copy(volume = it)) }, valueRange = 0f..100f)
        Slider(value = draft.brightness, onValueChange = { onDraftChange(draft.copy(brightness = it)) }, valueRange = 0f..100f)
        ScenarioPageTargetRow(pageChoices, draft.targetPageId) { onDraftChange(draft.copy(targetPageId = it)) }
        if (podChoices.isNotEmpty()) {
            ScenarioPodTargetRow(podChoices, draft.targetPodComponentId) { onDraftChange(draft.copy(targetPodComponentId = it)) }
        }
        ScenarioProtectionRow(draft.triggerProtection) { onDraftChange(draft.copy(triggerProtection = it)) }
        OutlinedTextField(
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
    pageChoices: List<PanelOpenPageChoice>,
    podChoices: List<ScenarioPodChoice>,
    draft: ScenarioRuleDraft,
    onDraftChange: (ScenarioRuleDraft) -> Unit
) {
    val filteredApps = remember(draft.query, apps) {
        val q = draft.query.trim()
        if (q.isEmpty()) apps
        else apps.filter { it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true) }
    }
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
                    Text("正在加载应用列表…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            filteredApps.isEmpty() -> item(key = "apps_empty") {
                Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                    Text("未找到匹配应用", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            else -> items(filteredApps, key = { it.packageName }) { app ->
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
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            FilterChip(
                selected = selectedPageId.isEmpty(),
                onClick = { onSelect("") },
                label = { Text("不切换页面", fontSize = 11.sp) }
            )
        }
        items(pageChoices, key = { it.pageId }) { choice ->
            FilterChip(
                selected = selectedPageId == choice.pageId,
                onClick = { onSelect(choice.pageId) },
                label = { Text(choice.label, fontSize = 11.sp) }
            )
        }
    }
}

@Composable
private fun ScenarioPodTargetRow(
    podChoices: List<ScenarioPodChoice>,
    selectedPodId: String,
    onSelect: (String) -> Unit
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            FilterChip(
                selected = selectedPodId.isEmpty(),
                onClick = { onSelect("") },
                label = { Text("不弹浮舱", fontSize = 11.sp) }
            )
        }
        items(podChoices, key = { it.componentId }) { choice ->
            FilterChip(
                selected = selectedPodId == choice.componentId,
                onClick = { onSelect(choice.componentId) },
                label = { Text(choice.label, fontSize = 11.sp) }
            )
        }
    }
}

@Composable
private fun ScenarioProtectionRow(
    selected: ScenarioTriggerProtection,
    onSelect: (ScenarioTriggerProtection) -> Unit
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(ScenarioTriggerProtection.entries, key = { it.name }) { mode ->
            FilterChip(
                selected = selected == mode,
                onClick = { onSelect(mode) },
                label = { Text(mode.label, fontSize = 11.sp) }
            )
        }
    }
}

@Composable
private fun ScenarioRuleListContent(
    list: List<ScenarioModeItem>,
    pageLabels: Map<String, String>,
    podLabels: Map<String, String>,
    onDelete: (ScenarioModeItem) -> Unit
) {
    Column(modifier = Modifier.height(240.dp)) {
        if (list.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("暂未配置任何情景规则，点击下方“新增规则”添加", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list, key = { "${it.packageName}::${it.systemCondition.name}" }) { item ->
                    val pageNote = item.targetPageId.takeIf { it.isNotBlank() }?.let { id -> pageLabels[id] ?: "指定页" }
                    val podNote = item.targetPodComponentId.takeIf { it.isNotBlank() }?.let { id -> podLabels[id] ?: "指定浮舱" }
                    val protNote = item.triggerProtection.takeIf { it != ScenarioTriggerProtection.NORMAL }?.shortLabel
                    val condNote = item.systemCondition.takeIf { it != ScenarioSystemCondition.ANY }?.label
                    val summary = "音量:${item.volumePercent}% · 亮度:${item.brightnessPercent}%" +
                        (condNote?.let { " · 条件:$it" } ?: "") +
                        (pageNote?.let { " · 呼出:$it" } ?: "") +
                        (podNote?.let { " · 浮舱:$it" } ?: "") +
                        (protNote?.let { " · 防误触:$it" } ?: "")
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(item.appLabel, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                Text(summary, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { onDelete(item) }) {
                                Icon(Icons.DeleteOutline, contentDescription = "删除", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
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
    val presetColors = listOf(
        Pair("经典暖黄", 0x26FFB100L),
        Pair("琥珀蜜色", 0x26FFA000L),
        Pair("晚霞暖橙", 0x26FF8000L),
        Pair("护眼淡绿", 0x2680FF80L),
        Pair("深色浓黄", 0x33FFB100L)
    )
    WorkspaceDialogFrame(
        title = "选择全局护眼色",
        subtitle = "点选预设立即启用并实时叠加护眼遮罩",
        onDismiss = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().height(42.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Box(Modifier.fillMaxWidth().background(Color(currentColor)), contentAlignment = Alignment.Center) {
                Text("当前护眼滤镜效果示例 · 阅读文本", fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(presetColors, key = { it.second }) { (name, hex) ->
                EyeProtectionColorOptionRow(name = name, hex = hex, selected = currentColor == hex) {
                    onSelect(hex)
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
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(13.dp),
        color = bg,
        border = BorderStroke(if (selected) 1.dp else 0.6.dp, border)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color(hex or 0xFF000000L))
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = name,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            if (selected) Icon(Icons.Check, contentDescription = "已选", tint = MaterialTheme.colorScheme.primary)
        }
    }
}
