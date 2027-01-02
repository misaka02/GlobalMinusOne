package com.example.globalminusone.ui.settings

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
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.backup.*
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.state.BackupExportPagesSlice
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.data.style.resolveGmoAccentTokens
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogChoiceRow
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun BackupExportOptionsDialog(
    exportSlice: BackupExportPagesSlice,
    onDismiss: () -> Unit,
    installedCustomCardCount: Int = 0,
    onConfirm: (BackupExportMode, Set<String>, Boolean, Boolean) -> Unit
) {
    var mode by remember { mutableStateOf(BackupExportMode.FULL) }
    var selectedPages by remember(exportSlice.pages) {
        mutableStateOf(
            setOfNotNull(exportSlice.pages.getOrNull(exportSlice.currentPageIndex)?.id ?: exportSlice.pages.firstOrNull()?.id)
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
                GmoHairlineDivider(modifier = Modifier.padding(vertical = 2.dp))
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
                GmoHairlineDivider(modifier = Modifier.padding(vertical = 2.dp))
                Text(
                    "勾选要导出的页面（含关联子面板与图片资源）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                exportSlice.pages.forEach { page ->
                    val checked = page.id in selectedPages
                    val scopeTag = if (page.subPanelId.isEmpty()) "主面板" else "子面板"
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            selectedPages = if (checked) selectedPages - page.id else selectedPages + page.id
                        }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        com.example.globalminusone.ui.shared.GmoCheckbox(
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
    hostDimensions: BackupHostDimensions,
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
                incoming.pages.size == 1 && hostDimensions.pageCount > 1 -> PageImportMode.APPEND
                else -> PageImportMode.REPLACE_ALL
            }
        )
    }
    var applySourceGeometry by remember(backup, defaultPageAppendOnly) {
        mutableStateOf(resolveInitialBackupGeometryFlag(defaultPageAppendOnly))
    }
    var userOverrodeGeometry by remember(backup, defaultPageAppendOnly) { mutableStateOf(false) }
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
    val showCrossFormFactorCard = assessment.isCrossFormFactor
    var crossMode by remember(backup, assessment.isCrossFormFactor) {
        mutableStateOf(
            if (assessment.isCrossFormFactor) BackupCrossFormFactorMode.SMART_ADAPT
            else BackupCrossFormFactorMode.EXACT_CLONE
        )
    }
    var skipMissingApps by remember(backup) { mutableStateOf(false) }
    var skipInvalidWidgets by remember(backup) { mutableStateOf(false) }

    val compatibilityIssues = remember(incoming, hostDimensions, selectedPages, fullReplace, isSettingsOnly) {
        val checkedPages = when {
            isSettingsOnly -> incoming.pages.take(0).map { it.id }.toSet()
            fullReplace -> incoming.pages.map { it.id }.toSet()
            else -> selectedPages
        }
        if (isSettingsOnly && checkedPages.isEmpty()) analyzeBackupCompatibility(incoming, hostDimensions, setOf("__settings_only__"))
        else analyzeBackupCompatibility(incoming, hostDimensions, checkedPages)
    }

    val dialogCopy = resolveBackupRestoreDialogCopy(
        isSettingsOnly = isSettingsOnly,
        isFullBackup = backup.payload.isFullBackupExport(),
        fullReplace = fullReplace
    )
    var pendingFullReplaceSelection by remember(backup) { mutableStateOf<BackupImportSelection?>(null) }
    var fullReplaceConfirmNonce by remember(backup) { mutableLongStateOf(0L) }
    LaunchedEffect(restoreAllowed) {
        if (!restoreAllowed) pendingFullReplaceSelection = null
    }
    val showSameFormFactorGeometryChoice = compatibilityIssues.isNotEmpty() && !showCrossFormFactorCard
    val effectiveApplySourceGeometry = resolveEffectiveBackupGeometryFlag(
        showCrossFormFactorCard = showCrossFormFactorCard,
        crossMode = crossMode,
        applySourceGeometry = applySourceGeometry,
        importThemeAndPanel = fullReplace || importTheme,
        allowExplicitGeometryWithoutTheme = showSameFormFactorGeometryChoice && userOverrodeGeometry
    )

    WorkspaceDialogFrame(
        title = "确认导入备份",
        subtitle = dialogCopy.subtitle,
        onDismiss = {
            if (!busy) {
                pendingFullReplaceSelection = null
                onDismiss()
            }
        },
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
                            includeCustomCardStorage = hasCustomCards && hasCustomCardStorage && includeCustomCardStorage,
                            selectedPageIds = if (isSettingsOnly) emptySet() else incoming.pages.map { it.id }.toSet(),
                            pageImportMode = if (isSettingsOnly) PageImportMode.APPEND else PageImportMode.REPLACE_ALL,
                            applySourcePanelGeometry = effectiveApplySourceGeometry,
                            restoreFullUserData = backup.payload.isFullBackupExport(),
                            importCompanionSettings = hasCompanionModule,
                            importAiSessions = hasAiSessionsModule,
                            crossFormFactorMode = crossMode,
                            skipMissingApps = skipMissingApps && missingApps.missingComponentCount > 0,
                            skipInvalidWidgets = skipInvalidWidgets && missingApps.invalidWidgetCount > 0
                        )
                    } else {
                        val effectivePageIds = if (isSettingsOnly) emptySet() else selectedPages
                        BackupImportSelection(
                            importThemeAndPanel = importTheme,
                            importTriggersAndBall = importTriggers,
                            importBrowserData = hasBrowserModule && importBrowser,
                            importProfiles = hasProfilesModule && importProfiles,
                            importCustomCards = hasCustomCards && importCustomCards,
                            includeCustomCardStorage = hasCustomCards && importCustomCards && includeCustomCardStorage,
                            selectedPageIds = effectivePageIds,
                            pageImportMode = resolveEffectiveCustomPageImportMode(isSettingsOnly, effectivePageIds, pageImportMode),
                            applySourcePanelGeometry = effectiveApplySourceGeometry,
                            restoreFullUserData = false,
                            importCompanionSettings = hasCompanionModule && importCompanion,
                            importAiSessions = hasAiSessionsModule && importAiSessions,
                            crossFormFactorMode = crossMode,
                            skipMissingApps = skipMissingApps && missingApps.missingComponentCount > 0,
                            skipInvalidWidgets = skipInvalidWidgets && missingApps.invalidWidgetCount > 0
                        )
                    }
                    if (isDestructiveBackupPageReplace(isSettingsOnly, sel)) {
                        fullReplaceConfirmNonce += 1L
                        pendingFullReplaceSelection = sel
                    } else {
                        onConfirm(sel)
                    }
                }
            ) { Text(if (busy) "导入中…" else dialogCopy.confirmButtonLabel) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = {
                pendingFullReplaceSelection = null
                onDismiss()
            }) { Text("取消") }
        }
    ) {
        Column(
            Modifier.heightIn(max = 390.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
                val colors = GmoTheme.colors
                GmoSegmentedControl(
                    options = listOf(
                        GmoSegmentOption(true, dialogCopy.fullModeChipLabel, enabled = !busy),
                        GmoSegmentOption(false, dialogCopy.customModeChipLabel, enabled = !busy)
                    ),
                    selected = fullReplace,
                    onSelect = { isFull ->
                        if (!busy && fullReplace != isFull) {
                            fullReplace = isFull
                            applySourceGeometry = resolveModeSwitchGeometryFlag(
                                switchingToFullReplace = isFull,
                                current = applySourceGeometry,
                                userOverrodeGeometry = userOverrodeGeometry
                            )
                        }
                    },
                    colors = colors
                )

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
                        enabled = !busy,
                        onSelectMode = { crossMode = it },
                        onToggleSkipMissingApps = { skipMissingApps = it },
                        onToggleSkipInvalidWidgets = { skipInvalidWidgets = it }
                    )
                }

                if (showSameFormFactorGeometryChoice) {
                    val amber = resolveGmoAccentTokens(GmoAccentPreset.AMBER, isDark = colors.isDark)
                    Surface(
                        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                        color = Color(amber.softArgb)
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("面板尺寸/网格不适配提醒", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(amber.textArgb))
                            compatibilityIssues.forEach { issue ->
                                Text("• ${issue.title}：${issue.detail}", fontSize = 11.sp, color = colors.textSecondary)
                            }
                        }
                    }
                    Column {
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !busy) {
                                applySourceGeometry = false
                                userOverrodeGeometry = true
                            },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            com.example.globalminusone.ui.shared.GmoRadioButton(
                                selected = !effectiveApplySourceGeometry,
                                enabled = !busy,
                                onClick = {
                                    applySourceGeometry = false
                                    userOverrodeGeometry = true
                                }
                            )
                            Text("保留当前设备的面板尺寸与位置", fontSize = 12.sp)
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !busy) {
                                applySourceGeometry = true
                                userOverrodeGeometry = true
                            },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            com.example.globalminusone.ui.shared.GmoRadioButton(
                                selected = effectiveApplySourceGeometry,
                                enabled = !busy,
                                onClick = {
                                    applySourceGeometry = true
                                    userOverrodeGeometry = true
                                }
                            )
                            Text("同步采用备份中的面板尺寸与位置", fontSize = 12.sp)
                        }
                    }
                }

                if (fullReplace && hasCustomCards && hasCustomCardStorage) {
                    ModuleCheckbox(
                        "同时恢复自定义卡片私有存储数据（取消勾选可仅导入卡片包、保留空白或本机数据）",
                        includeCustomCardStorage,
                        enabled = !busy
                    ) { includeCustomCardStorage = it }
                }

                if (!fullReplace) {
                    GmoHairlineDivider(colors = colors)
                    Text("导入模块", style = MaterialTheme.typography.labelMedium, color = colors.accentText)
                    ModuleCheckbox("主题外观与面板风格", importTheme, enabled = !busy) { checked ->
                        importTheme = checked
                        if (!checked) userOverrodeGeometry = false
                    }
                    ModuleCheckbox("边缘手势区与悬浮球配置", importTriggers, enabled = !busy) { importTriggers = it }
                    if (hasBrowserModule) {
                        ModuleCheckbox("浏览器书签 / 历史 / 设置", importBrowser, enabled = !busy) { importBrowser = it }
                    }
                    if (hasProfilesModule) {
                        ModuleCheckbox("配置方案库", importProfiles, enabled = !busy) { importProfiles = it }
                    }
                    if (hasCompanionModule) {
                        ModuleCheckbox("AI 接口池/隐私及小窗辅助设置（不含密钥）", importCompanion, enabled = !busy) { importCompanion = it }
                    }
                    if (hasAiSessionsModule) {
                        ModuleCheckbox("AI 历史对话记录", importAiSessions, enabled = !busy) { importAiSessions = it }
                    }
                    if (!hasBrowserModule || !hasProfilesModule) {
                        Text(
                            "未包含的模块（如浏览器数据/方案库）将自动保留本机现状。",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (hasCustomCards) {
                        ModuleCheckbox("自定义卡片包（${backup.payload.customCardPackages.size} 张）", importCustomCards, enabled = !busy) {
                            importCustomCards = it
                        }
                        if (importCustomCards && hasCustomCardStorage) {
                            ModuleCheckbox("恢复自定义卡片私有存储数据", includeCustomCardStorage, enabled = !busy) {
                                includeCustomCardStorage = it
                            }
                        }
                    }

                    if (!isSettingsOnly) {
                        GmoHairlineDivider(colors = colors)
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "选择导入页面（${selectedPages.size}/${incoming.pages.size}）",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accentText
                            )
                            Row {
                                TextButton(
                                    enabled = !busy,
                                    onClick = { selectedPages = incoming.pages.map { it.id }.toSet() }
                                ) { Text("全选", fontSize = 11.sp) }
                                TextButton(enabled = !busy, onClick = { selectedPages = emptySet() }) { Text("全不选", fontSize = 11.sp) }
                            }
                        }
                        if (selectedPages.isNotEmpty()) {
                            PageImportMode.values().forEach { m ->
                                Row(
                                    Modifier.fillMaxWidth().clickable(enabled = !busy) { pageImportMode = m },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    com.example.globalminusone.ui.shared.GmoRadioButton(
                                        selected = pageImportMode == m,
                                        enabled = !busy,
                                        onClick = { pageImportMode = m }
                                    )
                                    Text(m.label, fontSize = 12.sp)
                                }
                            }
                        }
                        incoming.pages.forEach { page ->
                            PageSelectRow(page, page.id in selectedPages, enabled = !busy) { checked ->
                                selectedPages = if (checked) selectedPages + page.id else selectedPages - page.id
                            }
                        }
                    }
                }

                if (!restoreAllowed) {
                    Text(
                        "当前布局已锁定或处于面板编辑模式，请先解除后再执行导入。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                backup.payload.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
    pendingFullReplaceSelection?.let { sel ->
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "确认全量替换当前页面与配置？",
                message = "此操作将用备份中的 ${sel.selectedPageIds.size} 个页面替换您当前面板的现有页面布局，建议提前备份当前配置。",
                confirmLabel = "确认替换导入",
                destructive = true,
                onConfirm = {
                    pendingFullReplaceSelection = null
                    onConfirm(sel)
                },
                instanceKey = fullReplaceConfirmNonce
            ),
            busy = busy,
            onDismiss = { if (!busy) pendingFullReplaceSelection = null }
        )
    }
}

internal data class BackupRestoreDialogCopy(
    val subtitle: String,
    val fullModeChipLabel: String,
    val customModeChipLabel: String,
    val confirmButtonLabel: String
)

internal fun resolveBackupRestoreDialogCopy(
    isSettingsOnly: Boolean,
    isFullBackup: Boolean,
    fullReplace: Boolean
): BackupRestoreDialogCopy = when {
    isSettingsOnly -> BackupRestoreDialogCopy(
        subtitle = "仅设置备份 · 保留现有页面、子面板与数据",
        fullModeChipLabel = "导入全部设置",
        customModeChipLabel = "按模块自选",
        confirmButtonLabel = if (fullReplace) "导入全部设置" else "导入所选设置"
    )
    !isFullBackup -> BackupRestoreDialogCopy(
        subtitle = "选页备份 · 可一键导入或按页面/模块自选",
        fullModeChipLabel = "导入备份全部内容",
        customModeChipLabel = "自定义部分/单页导入",
        confirmButtonLabel = if (fullReplace) "导入全部页面与设置" else "导入所选项"
    )
    else -> BackupRestoreDialogCopy(
        subtitle = "支持一键完整导入或按模块/页面选取",
        fullModeChipLabel = "一键完整导入",
        customModeChipLabel = "自定义部分/单页导入",
        confirmButtonLabel = if (fullReplace) "一键替换" else "导入所选项"
    )
}

internal fun resolveEffectiveCustomPageImportMode(
    isSettingsOnly: Boolean,
    selectedPageIds: Set<String>,
    selectedMode: PageImportMode
): PageImportMode = if (isSettingsOnly || selectedPageIds.isEmpty()) PageImportMode.APPEND else selectedMode

internal fun isDestructiveBackupPageReplace(
    isSettingsOnly: Boolean,
    selection: BackupImportSelection
): Boolean = !isSettingsOnly &&
    selection.selectedPageIds.isNotEmpty() &&
    selection.pageImportMode == PageImportMode.REPLACE_ALL

internal fun resolveInitialBackupGeometryFlag(defaultPageAppendOnly: Boolean): Boolean = !defaultPageAppendOnly

internal fun resolveEffectiveBackupGeometryFlag(
    showCrossFormFactorCard: Boolean,
    crossMode: BackupCrossFormFactorMode,
    applySourceGeometry: Boolean,
    importThemeAndPanel: Boolean,
    allowExplicitGeometryWithoutTheme: Boolean = false
): Boolean = if (showCrossFormFactorCard) {
    when (crossMode) {
        BackupCrossFormFactorMode.CONTENT_ONLY_KEEP_HOST_LAYOUT -> false
        BackupCrossFormFactorMode.SMART_ADAPT -> false
        BackupCrossFormFactorMode.EXACT_CLONE -> importThemeAndPanel
    }
} else {
    applySourceGeometry && (importThemeAndPanel || allowExplicitGeometryWithoutTheme)
}

internal fun resolveModeSwitchGeometryFlag(
    switchingToFullReplace: Boolean,
    current: Boolean,
    userOverrodeGeometry: Boolean = false
): Boolean = if (switchingToFullReplace && !userOverrodeGeometry) true else current

@NonRestartableComposable
@Composable
private fun ModuleCheckbox(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        com.example.globalminusone.ui.shared.GmoCheckbox(checked = checked, enabled = enabled, onCheckedChange = onChange)
        Text(label, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
    }
}

@NonRestartableComposable
@Composable
private fun PageSelectRow(page: PageConfig, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val scope = if (page.subPanelId.isEmpty()) "主面板" else "子面板"
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        com.example.globalminusone.ui.shared.GmoCheckbox(checked = checked, enabled = enabled, onCheckedChange = onChange)
        Column(Modifier.padding(start = 4.dp)) {
            Text(page.name, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text("$scope · ${page.layoutType.label} · ${page.components.size} 卡片", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
