package com.example.globalminusone.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.backup.*
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun BackupExportOptionsDialog(
    state: GlobalMinusOneState,
    onDismiss: () -> Unit,
    installedCustomCardCount: Int = 0,
    onConfirm: (BackupExportMode, Set<String>, Boolean, Boolean) -> Unit
) {
    var mode by remember { mutableStateOf(BackupExportMode.FULL) }
    var selectedPages by remember(state.pages) {
        mutableStateOf(
            setOfNotNull(state.pages.getOrNull(state.currentPageIndex)?.id ?: state.pages.firstOrNull()?.id)
        )
    }
    var includeCustomCards by remember { mutableStateOf(true) }
    var includeCustomCardStorage by remember { mutableStateOf(false) }
    WorkspaceDialogFrame(
        title = "选择导出范围",
        subtitle = "支持全量备份或按页面增量导出",
        onDismiss = onDismiss,
        confirmButton = {
            SyncActionButton(
                "导出为 ZIP",
                {
                    val exportCards = mode != BackupExportMode.SETTINGS_ONLY && includeCustomCards
                    val exportStorage = exportCards && includeCustomCardStorage
                    onConfirm(mode, selectedPages, exportCards, exportStorage)
                },
                enabled = mode != BackupExportMode.SELECTED_PAGES || selectedPages.isNotEmpty(),
                style = SYNC_BTN_FILLED
            )
        },
        dismissButton = { SyncActionButton("取消", onDismiss, style = SYNC_BTN_TEXT) }
    ) {
        Column(
            Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BackupExportMode.values().forEach { candidate ->
                WorkspaceDialogChoiceRow(
                    label = candidate.label,
                    selected = mode == candidate,
                    onClick = { mode = candidate }
                )
            }
            if (mode != BackupExportMode.SETTINGS_ONLY && installedCustomCardCount > 0) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                ModuleCheckbox("包含自定义卡片包（$installedCustomCardCount 张）", includeCustomCards) {
                    includeCustomCards = it
                }
                if (includeCustomCards) {
                    ModuleCheckbox("同时包含卡片私有存储数据（含设置/计数，默认不含）", includeCustomCardStorage) {
                        includeCustomCardStorage = it
                    }
                }
            }
            if (mode == BackupExportMode.SELECTED_PAGES) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                Text(
                    "勾选要导出的页面（含关联子面板与图片资源）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                state.pages.forEach { page ->
                    val checked = page.id in selectedPages
                    val scopeTag = if (page.subPanelId.isEmpty()) "主面板" else "子面板"
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            selectedPages = if (checked) selectedPages - page.id else selectedPages + page.id
                        }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { on -> selectedPages = if (on) selectedPages + page.id else selectedPages - page.id }
                        )
                        Column(Modifier.padding(start = 4.dp)) {
                            Text(page.name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "$scopeTag · ${page.layoutType.label} · ${page.components.size} 卡片",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BackupRestoreOptionsDialog(
    backup: DecodedNativeBackup,
    currentState: GlobalMinusOneState,
    busy: Boolean,
    restoreAllowed: Boolean,
    defaultPageAppendOnly: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (BackupImportSelection) -> Unit
) {
    val incoming = backup.payload.state
    val isSettingsOnly = backup.payload.isSettingsOnlyExport()
    val hasBrowserModule = backup.payload.includesBrowserData()
    val hasProfilesModule = backup.payload.includesProfiles()
    val hasCompanionModule = backup.payload.companionPreferences.isNotEmpty()
    val hasAiSessionsModule = backup.payload.aiSessionsJson.isNotBlank()
    val hasCustomCards = backup.payload.customCardPackages.isNotEmpty()
    val hasCustomCardStorage = remember(backup) {
        backup.payload.customCardStates.values.any { it.hasEffectiveStorageSnapshot() }
    }
    var fullReplace by remember(backup, defaultPageAppendOnly) { mutableStateOf(!defaultPageAppendOnly) }
    var importTheme by remember(backup, defaultPageAppendOnly) { mutableStateOf(!defaultPageAppendOnly) }
    var importTriggers by remember(backup, defaultPageAppendOnly) { mutableStateOf(!defaultPageAppendOnly) }
    var importBrowser by remember(backup, defaultPageAppendOnly) {
        mutableStateOf(!defaultPageAppendOnly && hasBrowserModule)
    }
    var importProfiles by remember(backup, defaultPageAppendOnly) {
        mutableStateOf(!defaultPageAppendOnly && hasProfilesModule)
    }
    var importCompanion by remember(backup, defaultPageAppendOnly) {
        mutableStateOf(!defaultPageAppendOnly && hasCompanionModule)
    }
    var importAiSessions by remember(backup, defaultPageAppendOnly) {
        mutableStateOf(!defaultPageAppendOnly && hasAiSessionsModule)
    }
    var importCustomCards by remember(backup) { mutableStateOf(hasCustomCards) }
    var includeCustomCardStorage by remember(backup) { mutableStateOf(hasCustomCardStorage) }
    var selectedPages by remember(backup, isSettingsOnly) {
        mutableStateOf(if (isSettingsOnly) emptySet() else incoming.pages.map { it.id }.toSet())
    }
    var pageImportMode by remember(backup, defaultPageAppendOnly) {
        mutableStateOf(
            when {
                isSettingsOnly || defaultPageAppendOnly -> PageImportMode.APPEND
                incoming.pages.size == 1 && currentState.pages.size > 1 -> PageImportMode.APPEND
                else -> PageImportMode.REPLACE_ALL
            }
        )
    }
    var applySourceGeometry by remember(backup, defaultPageAppendOnly) { mutableStateOf(!defaultPageAppendOnly) }
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val hostProfile = remember(config.screenWidthDp, config.screenHeightDp, config.smallestScreenWidthDp) {
        ScreenFormFactorPolicy.resolveFromDp(
            config.screenWidthDp.toFloat(),
            config.screenHeightDp.toFloat(),
            config.smallestScreenWidthDp.toFloat()
        )
    }
    val assessment = remember(incoming, backup.payload.exportSummary, hostProfile) {
        CrossFormFactorBackupAdapter.assess(incoming, backup.payload.exportSummary, hostProfile)
    }
    val installedPackages by produceState<Set<String>>(emptySet(), backup) {
        value = withContext(Dispatchers.IO) { resolveInstalledPackageNames(context) }
    }
    val missingApps = remember(incoming, installedPackages, assessment.isCrossFormFactor) {
        CrossFormFactorBackupAdapter.inspectMissingApps(incoming, installedPackages, crossDevice = true)
    }
    val showCrossFormFactorCard = assessment.isCrossFormFactor ||
        (hostProfile.isLargeScreen && !assessment.hasExplicitSourceMetrics)
    var crossMode by remember(backup, assessment.isCrossFormFactor) {
        mutableStateOf(
            if (assessment.isCrossFormFactor) BackupCrossFormFactorMode.SMART_ADAPT
            else BackupCrossFormFactorMode.EXACT_CLONE
        )
    }
    var skipMissingApps by remember(backup) { mutableStateOf(false) }
    var skipInvalidWidgets by remember(backup) { mutableStateOf(false) }

    val compatibilityIssues = remember(incoming, currentState, selectedPages, fullReplace, isSettingsOnly) {
        val checkedPages = when {
            isSettingsOnly -> incoming.pages.take(0).map { it.id }.toSet()
            fullReplace -> incoming.pages.map { it.id }.toSet()
            else -> selectedPages
        }
        if (isSettingsOnly && checkedPages.isEmpty()) analyzeBackupCompatibility(incoming, currentState, setOf("__settings_only__"))
        else analyzeBackupCompatibility(incoming, currentState, checkedPages)
    }
    LaunchedEffect(compatibilityIssues) {
        if (compatibilityIssues.isNotEmpty()) applySourceGeometry = false
    }

    WorkspaceDialogFrame(
        title = "确认导入备份",
        subtitle = "支持一键完整导入或按模块/页面选取",
        onDismiss = { if (!busy) onDismiss() },
        dismissOnClickOutside = !busy,
        confirmButton = {
            val hasSelectedModules = fullReplace || importTheme || importTriggers ||
                (hasBrowserModule && importBrowser) || (hasProfilesModule && importProfiles) ||
                (hasCompanionModule && importCompanion) || (hasAiSessionsModule && importAiSessions) ||
                (hasCustomCards && importCustomCards) || (!isSettingsOnly && selectedPages.isNotEmpty())
            FilledTonalButton(
                enabled = !busy && restoreAllowed && hasSelectedModules,
                onClick = {
                    val sel = if (fullReplace) {
                        BackupImportSelection(
                            importThemeAndPanel = true,
                            importTriggersAndBall = true,
                            importBrowserData = hasBrowserModule,
                            importProfiles = hasProfilesModule,
                            importCustomCards = hasCustomCards,
                            includeCustomCardStorage = hasCustomCards && hasCustomCardStorage,
                            selectedPageIds = if (isSettingsOnly) emptySet() else incoming.pages.map { it.id }.toSet(),
                            pageImportMode = if (isSettingsOnly) PageImportMode.APPEND else PageImportMode.REPLACE_ALL,
                            applySourcePanelGeometry = applySourceGeometry,
                            restoreFullUserData = backup.payload.isFullBackupExport(),
                            importCompanionSettings = hasCompanionModule,
                            importAiSessions = hasAiSessionsModule,
                            crossFormFactorMode = crossMode,
                            skipMissingApps = skipMissingApps && missingApps.missingComponentCount > 0,
                            skipInvalidWidgets = skipInvalidWidgets && missingApps.invalidWidgetCount > 0
                        )
                    } else {
                        BackupImportSelection(
                            importThemeAndPanel = importTheme,
                            importTriggersAndBall = importTriggers,
                            importBrowserData = hasBrowserModule && importBrowser,
                            importProfiles = hasProfilesModule && importProfiles,
                            importCustomCards = hasCustomCards && importCustomCards,
                            includeCustomCardStorage = hasCustomCards && importCustomCards && includeCustomCardStorage,
                            selectedPageIds = if (isSettingsOnly) emptySet() else selectedPages,
                            pageImportMode = if (isSettingsOnly) PageImportMode.APPEND else pageImportMode,
                            applySourcePanelGeometry = applySourceGeometry,
                            restoreFullUserData = false,
                            importCompanionSettings = hasCompanionModule && importCompanion,
                            importAiSessions = hasAiSessionsModule && importAiSessions,
                            crossFormFactorMode = crossMode,
                            skipMissingApps = skipMissingApps && missingApps.missingComponentCount > 0,
                            skipInvalidWidgets = skipInvalidWidgets && missingApps.invalidWidgetCount > 0
                        )
                    }
                    onConfirm(sel)
                }
            ) { Text(if (fullReplace) "一键替换" else "导入所选项") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } }
    ) {
        Column(
            Modifier.heightIn(max = 390.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(true to "一键完整导入", false to "自定义部分/单页导入").forEach { (isFull, label) ->
                        FilterChip(
                            selected = fullReplace == isFull,
                            onClick = { fullReplace = isFull },
                            label = { Text(label, fontSize = 12.sp) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                val customCardSummary = if (hasCustomCards) "、${backup.payload.customCardPackages.size} 张自定义卡片" else ""
                Text(
                    when {
                        isSettingsOnly ->
                            "此备份仅包含主题外观与手势配置；导入时将保留您现有的页面、子面板、浏览器数据与方案库。"
                        !backup.payload.isFullBackupExport() ->
                            "选页备份：${incoming.pages.size} 页、${backup.assets.size} 个图片文件$customCardSummary；" +
                                "导入时将保留您本机浏览器数据与方案库。"
                        else ->
                            "备份内容：${incoming.pages.size} 页、${incoming.profiles.size} 个方案、" +
                                "${backup.assets.size} 个图片文件$customCardSummary；" +
                                "备份面板尺寸 ${incoming.themeConfig.panelWidthPercent}%×" +
                                "${incoming.themeConfig.panelHeightPercent}%。"
                    },
                    style = MaterialTheme.typography.bodySmall
                )

                if (showCrossFormFactorCard || missingApps.hasAnyFindings) {
                    BackupCrossFormFactorSection(
                        assessment = assessment,
                        showCrossFormFactorCard = showCrossFormFactorCard,
                        missingApps = missingApps,
                        selectedMode = crossMode,
                        skipMissingApps = skipMissingApps,
                        skipInvalidWidgets = skipInvalidWidgets,
                        onSelectMode = { crossMode = it },
                        onToggleSkipMissingApps = { skipMissingApps = it },
                        onToggleSkipInvalidWidgets = { skipInvalidWidgets = it }
                    )
                }

                if (compatibilityIssues.isNotEmpty() && !showCrossFormFactorCard) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFFFF4E5),
                        border = BorderStroke(1.dp, Color(0xFFE6A23C))
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("面板尺寸/网格不适配提醒", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8A5300))
                            compatibilityIssues.forEach { issue ->
                                Text("• ${issue.title}：${issue.detail}", fontSize = 11.sp, color = Color(0xFF6E4700))
                            }
                        }
                    }
                    Column {
                        Row(
                            Modifier.fillMaxWidth().clickable { applySourceGeometry = false },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = !applySourceGeometry, onClick = { applySourceGeometry = false })
                            Text("保留当前设备的面板尺寸与位置", fontSize = 12.sp)
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable { applySourceGeometry = true },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = applySourceGeometry, onClick = { applySourceGeometry = true })
                            Text("同步采用备份中的面板尺寸与位置", fontSize = 12.sp)
                        }
                    }
                }

                if (!fullReplace) {
                    HorizontalDivider()
                    Text("导入模块", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    ModuleCheckbox("主题外观与面板风格", importTheme) { importTheme = it }
                    ModuleCheckbox("边缘手势区与悬浮球配置", importTriggers) { importTriggers = it }
                    if (hasBrowserModule) {
                        ModuleCheckbox("浏览器书签 / 历史 / 设置", importBrowser) { importBrowser = it }
                    }
                    if (hasProfilesModule) {
                        ModuleCheckbox("配置方案库", importProfiles) { importProfiles = it }
                    }
                    if (hasCompanionModule) {
                        ModuleCheckbox("AI 接口池/隐私及小窗辅助设置（不含密钥）", importCompanion) { importCompanion = it }
                    }
                    if (hasAiSessionsModule) {
                        ModuleCheckbox("AI 历史对话记录", importAiSessions) { importAiSessions = it }
                    }
                    if (!hasBrowserModule || !hasProfilesModule) {
                        Text(
                            "未包含的模块（如浏览器数据/方案库）将自动保留本机现状。",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (hasCustomCards) {
                        ModuleCheckbox("自定义卡片包（${backup.payload.customCardPackages.size} 张）", importCustomCards) {
                            importCustomCards = it
                        }
                        if (importCustomCards && hasCustomCardStorage) {
                            ModuleCheckbox("恢复自定义卡片私有存储数据", includeCustomCardStorage) {
                                includeCustomCardStorage = it
                            }
                        }
                    }

                    if (!isSettingsOnly) {
                        HorizontalDivider()
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "选择导入页面（${selectedPages.size}/${incoming.pages.size}）",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Row {
                                TextButton(
                                    onClick = { selectedPages = incoming.pages.map { it.id }.toSet() }
                                ) { Text("全选", fontSize = 11.sp) }
                                TextButton(onClick = { selectedPages = emptySet() }) { Text("全不选", fontSize = 11.sp) }
                            }
                        }
                        if (selectedPages.isNotEmpty()) {
                            PageImportMode.values().forEach { m ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { pageImportMode = m },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(selected = pageImportMode == m, onClick = { pageImportMode = m })
                                    Text(m.label, fontSize = 12.sp)
                                }
                            }
                        }
                        incoming.pages.forEach { page ->
                            PageSelectRow(page, page.id in selectedPages) { checked ->
                                selectedPages = if (checked) selectedPages + page.id else selectedPages - page.id
                            }
                        }
                    }
                }

                backup.payload.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ModuleCheckbox(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
    }
}

@NonRestartableComposable
@Composable
private fun PageSelectRow(page: PageConfig, checked: Boolean, onChange: (Boolean) -> Unit) {
    val scope = if (page.subPanelId.isEmpty()) "主面板" else "子面板"
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Column(Modifier.padding(start = 4.dp)) {
            Text(page.name, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text("$scope · ${page.layoutType.label} · ${page.components.size} 卡片", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
