package com.example.globalminusone.ui.panel.editor

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.BackupCrossFormFactorMode
import com.example.globalminusone.data.backup.BackupExportMode
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.CrossFormFactorBackupAdapter
import com.example.globalminusone.data.backup.CustomCardBackupCodec
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.data.backup.PageImportMode
import com.example.globalminusone.data.backup.PanelBackupPageImportResult
import com.example.globalminusone.data.backup.isSettingsOnlyExport
import com.example.globalminusone.data.backup.scopeStateForExport
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.panels.PanelsIconStaging
import com.example.globalminusone.data.panels.PanelsImportArchive
import com.example.globalminusone.theme.SettingsTheme
import com.example.globalminusone.ui.motion.overlayScrim
import com.example.globalminusone.ui.motion.overlaySheetMotion
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.panelOverlayTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PanelBackupPageImportModal(
    importResult: PanelBackupPageImportResult,
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val palette = LocalPanelPalette.current
    val tokens = panelOverlayTokens(palette)
    PropertyModalBack { onDismiss() }

    SettingsTheme(darkTheme = palette.isDark) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .overlayScrim(Color.Black, 0.36f)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .overlaySheetMotion()
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                color = tokens.sheetBg,
                contentColor = tokens.textPrimary,
                border = BorderStroke(1.dp, tokens.border),
                shadowElevation = 10.dp,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Box(
                        Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp)
                            .size(width = 36.dp, height = 4.dp).clip(CircleShape).background(tokens.handle)
                    )
                    importResult.nativeBackup?.let { backup ->
                        NativeBackupPageImportBody(backup, repository, tokens.textSecondary, onDismiss)
                    } ?: importResult.panelsArchive?.let { panels ->
                        PanelsArchivePageImportBody(panels, repository, tokens.textSecondary, onDismiss)
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeBackupPageImportBody(
    backup: DecodedNativeBackup,
    repository: MinusOneRepository,
    secondaryText: Color,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val incoming = backup.payload.state
    val isSettingsOnly = backup.payload.isSettingsOnlyExport()
    val (assessment, showCrossToggle) = rememberPageImportCrossAssessment(backup)
    var smartAdaptPages by remember(backup, assessment.isCrossFormFactor) { mutableStateOf(assessment.isCrossFormFactor) }
    var selectedPages by remember(backup) {
        mutableStateOf(if (isSettingsOnly) emptySet() else incoming.pages.map { it.id }.toSet())
    }
    var pageMode by remember(backup) { mutableStateOf(PageImportMode.APPEND) }
    var busy by remember { mutableStateOf(false) }
    val pageRows = remember(incoming) { incoming.pages.map { it.id to "${it.name} (${it.layoutType.label})" } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("从备份文件导入页面", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        if (isSettingsOnly || incoming.pages.isEmpty()) {
            Text("该备份仅包含主题与设置，无页面可导入。", color = secondaryText, fontSize = 12.sp)
        } else {
            Text("已识别 ${incoming.pages.size} 个页面，默认追加到当前面板。", color = secondaryText, fontSize = 12.sp)
            NativePageCrossAdaptToggle(showCrossToggle, smartAdaptPages, secondaryText) { smartAdaptPages = it }
            NativePageImportModeGroup(pageMode) { pageMode = it }
            PanelImportPageCheckboxList(pageRows, selectedPages) { id, checked ->
                selectedPages = toggleSelectedId(selectedPages, id, checked)
            }
        }
        PanelImportActionBar(
            busy = busy,
            confirmEnabled = !isSettingsOnly && selectedPages.isNotEmpty(),
            confirmLabel = if (busy) "正在导入…" else "导入选中页面",
            onCancel = onDismiss,
            onConfirm = {
                val sel = buildNativePageImportSelection(incoming, selectedPages, pageMode, smartAdaptPages)
                busy = true
                scope.launch {
                    runNativePageImport(context, repository, backup, sel, onDismiss)
                    busy = false
                }
            }
        )
    }
}

private fun toggleSelectedId(current: Set<String>, id: String, checked: Boolean): Set<String> =
    if (checked) current + id else current - id

@Composable
private fun rememberPageImportCrossAssessment(
    backup: DecodedNativeBackup
): Pair<com.example.globalminusone.data.backup.CrossFormFactorAssessment, Boolean> {
    val config = LocalConfiguration.current
    val hostProfile = remember(config.screenWidthDp, config.screenHeightDp, config.smallestScreenWidthDp) {
        ScreenFormFactorPolicy.resolveFromDp(
            config.screenWidthDp.toFloat(), config.screenHeightDp.toFloat(), config.smallestScreenWidthDp.toFloat()
        )
    }
    val assessment = remember(backup.payload.state, backup.payload.exportSummary, hostProfile) {
        CrossFormFactorBackupAdapter.assess(backup.payload.state, backup.payload.exportSummary, hostProfile)
    }
    val showToggle = assessment.isCrossFormFactor || (hostProfile.isLargeScreen && !assessment.hasExplicitSourceMetrics)
    return assessment to showToggle
}

@NonRestartableComposable
@Composable
private fun NativePageCrossAdaptToggle(
    visible: Boolean,
    checked: Boolean,
    secondaryText: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    if (!visible) return
    Row(
        Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text("跨设备保布局适配（锁原网格列数，按当前面板宽等比缩放）", fontSize = 11.5.sp, color = secondaryText)
    }
}

private fun buildNativePageImportSelection(
    incoming: com.example.globalminusone.data.GlobalMinusOneState,
    selectedPages: Set<String>,
    pageMode: PageImportMode,
    smartAdaptPages: Boolean
): BackupImportSelection {
    val scoped = scopeStateForExport(incoming, BackupExportMode.SELECTED_PAGES, selectedPages)
    val neededCards = CustomCardBackupCodec.collectReferencedCardIds(scoped)
    return BackupImportSelection(
        importThemeAndPanel = false,
        importTriggersAndBall = false,
        importBrowserData = false,
        importProfiles = false,
        importCustomCards = neededCards.isNotEmpty(),
        includeCustomCardStorage = false,
        selectedPageIds = selectedPages,
        pageImportMode = pageMode,
        customCardIdsFilter = neededCards,
        crossFormFactorMode = if (smartAdaptPages) {
            BackupCrossFormFactorMode.SMART_ADAPT
        } else {
            BackupCrossFormFactorMode.EXACT_CLONE
        }
    )
}

@NonRestartableComposable
@Composable
private fun NativePageImportModeGroup(
    pageMode: PageImportMode,
    onSelect: (PageImportMode) -> Unit
) {
    PageImportMode.entries.filter { it != PageImportMode.REPLACE_ALL }.forEach { mode ->
        Row(
            Modifier.fillMaxWidth().clickable { onSelect(mode) },
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(selected = pageMode == mode, onClick = { onSelect(mode) })
            Text(mode.label, fontSize = 12.sp)
        }
    }
}

@Composable
private fun PanelImportPageCheckboxList(
    rows: List<Pair<String, String>>,
    selectedIds: Set<String>,
    onToggle: (String, Boolean) -> Unit
) {
    Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
        rows.forEach { (id, label) ->
            val checked = id in selectedIds
            Row(
                Modifier.fillMaxWidth().clickable { onToggle(id, !checked) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = checked, onCheckedChange = { onToggle(id, it) })
                Text(label, fontSize = 12.sp)
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun PanelImportActionBar(
    busy: Boolean,
    confirmEnabled: Boolean,
    confirmLabel: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(enabled = !busy, onClick = onCancel) { Text("取消") }
        FilledTonalButton(enabled = !busy && confirmEnabled, onClick = onConfirm) { Text(confirmLabel) }
    }
}

private suspend fun runNativePageImport(
    context: Context,
    repository: MinusOneRepository,
    backup: DecodedNativeBackup,
    selection: BackupImportSelection,
    onDone: () -> Unit
) {
    if (repository.state.value.editMode || repository.state.value.advancedConfig.layoutLocked) {
        Toast.makeText(context, "请先退出编辑并解锁布局后再导入页面", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        withContext(Dispatchers.IO) { NativeBackupStore(context, repository).restoreSelective(backup, selection) }
    }.onSuccess {
        Toast.makeText(context, "已从备份导入 ${selection.selectedPageIds.size} 个页面", Toast.LENGTH_SHORT).show()
        onDone()
    }.onFailure { err ->
        if (err is CancellationException) throw err
        Toast.makeText(context, err.message ?: "导入页面失败", Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun PanelsArchivePageImportBody(
    archive: PanelsImportArchive,
    repository: MinusOneRepository,
    secondaryText: Color,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedIds by remember(archive) { mutableStateOf(archive.pages.map { it.id.toString() }.toSet()) }
    var busy by remember { mutableStateOf(false) }
    val pageRows = remember(archive) { archive.pages.map { it.id.toString() to it.title.ifBlank { "Panels 页面 ${it.id}" } } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("导入 Panels (.bkp) 页面", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text("检测到 ${archive.pages.size} 个 Panels 页面，将追加到当前面板末尾。", color = secondaryText, fontSize = 12.sp)
        PanelImportPageCheckboxList(pageRows, selectedIds) { id, checked ->
            selectedIds = if (checked) selectedIds + id else selectedIds - id
        }
        Spacer(Modifier.height(4.dp))
        PanelImportActionBar(
            busy = busy,
            confirmEnabled = selectedIds.isNotEmpty(),
            confirmLabel = if (busy) "正在导入…" else "追加选中页面",
            onCancel = onDismiss,
            onConfirm = {
                busy = true
                scope.launch {
                    runPanelsPageImport(context, repository, archive, selectedIds, onDismiss)
                    busy = false
                }
            }
        )
    }
}

private suspend fun runPanelsPageImport(
    context: Context,
    repository: MinusOneRepository,
    archive: PanelsImportArchive,
    selectedIds: Set<String>,
    onDone: () -> Unit
) {
    val state = repository.state.value
    if (state.editMode || state.advancedConfig.layoutLocked) {
        Toast.makeText(context, "请先退出编辑并解锁布局后再导入页面", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        withContext(Dispatchers.IO) {
            PanelsIconStaging(context.filesDir, archive.iconAssets).use { icons ->
                val columns = repository.state.value.advancedConfig.gridColumns
                val pages = archive.pages.filter { it.id.toString() in selectedIds }.map {
                    archive.convertPage(it.id, iconUriFor = icons::uriFor, gridColumns = columns)
                }
                check(pages.isNotEmpty() && repository.appendImportedPages(pages)) {
                    "未导入：布局被锁定或配置保存失败"
                }
                icons.commit()
                pages.size
            }
        }
    }.onSuccess { count ->
        Toast.makeText(context, "已追加 $count 个 Panels 页面", Toast.LENGTH_SHORT).show()
        onDone()
    }.onFailure { err ->
        if (err is CancellationException) throw err
        Toast.makeText(context, err.message ?: "导入 Panels 页面失败", Toast.LENGTH_LONG).show()
    }
}
