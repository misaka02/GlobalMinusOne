package com.example.globalminusone.ui.panel.customcard

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.customcard.BuiltInCustomCardTemplates
import com.example.globalminusone.data.customcard.CustomCardInstallRecord
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.PanelCustomCardImportResult
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.file.launchCustomCardFileImportPicker
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.editor.ComponentEditDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AddComponentCustomCardSubPage(
    repository: MinusOneRepository,
    accent: Color,
    primaryText: Color,
    secondaryText: Color,
    itemBg: Color,
    itemBorderColor: Color,
    onAdd: (ComponentItem, String) -> Boolean,
    onDismissModal: () -> Unit = {},
    targetPageId: String? = null,
    targetContainerId: String? = null,
    beforeComponentId: String? = null,
    targetGridCell: Pair<Int, Int>? = null,
    initialImport: PanelCustomCardImportResult? = null,
    onConsumeInitialImport: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalPanelPalette.current
    var installingSamples by remember { mutableStateOf(false) }
    val store = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val storeRevision by CustomCardStoreRegistry.revision.collectAsState()
    val cards by produceState<List<CustomCardInstallRecord>>(emptyList(), storeRevision) {
        value = withContext(Dispatchers.IO) { store.listInstalled().filter { it.meta.enabled } }
    }
    var showGuide by remember { mutableStateOf(false) }
    var pasteMode by remember { mutableStateOf(false) }
    var importedResult by remember { mutableStateOf<PanelCustomCardImportResult?>(null) }
    var committingImport by remember { mutableStateOf(false) }
    var previewCardId by remember { mutableStateOf<String?>(null) }
    var previewStaged by remember { mutableStateOf<StagedCustomCardPackage?>(null) }
    val previewColors = remember(palette.isDark, accent) { previewCardColors(palette.isDark, accent) }
    val previewWeb = remember(palette.isDark, accent) { previewWebTokens(palette.isDark, accent) }

    BindCustomCardImportAndPreviewEffects(
        initialImport = initialImport,
        previewCardId = previewCardId,
        storeRevision = storeRevision,
        store = store,
        onConsumeInitialImport = onConsumeInitialImport,
        onImportReady = { incoming -> importedResult = incoming; pasteMode = true },
        onPreviewLoad = { previewStaged = it }
    )
    val toolbarBusy = committingImport || installingSamples
    fun installSamplesWithToast() {
        launchBuiltInTemplatesInstall(
            blocked = toolbarBusy,
            scope = scope,
            store = store,
            context = context,
            onBusyChange = { installingSamples = it }
        )
    }
    CustomCardSubPageLayout(
        pasteMode = pasteMode,
        toolbarBusy = toolbarBusy,
        showGuide = showGuide,
        cards = cards,
        store = store,
        repository = repository,
        listColors = CustomCardListColors(accent, primaryText, secondaryText, itemBg, itemBorderColor),
        previewCardId = previewCardId,
        previewStaged = previewStaged,
        previewPalette = previewColors,
        previewWebTokens = previewWeb,
        importedResult = importedResult,
        committingImport = committingImport,
        installingSamples = installingSamples,
        onCommittingImportChange = { committingImport = it },
        onTogglePaste = {
            if (pasteMode) importedResult = null
            pasteMode = !pasteMode
        },
        onImportFile = {
            onDismissModal()
            launchCustomCardFileImportPicker(context, targetPageId, targetContainerId, beforeComponentId, targetGridCell)
        },
        onOpenGuide = { showGuide = true },
        onDismissGuide = { showGuide = false },
        onTogglePreview = { id -> previewCardId = if (previewCardId == id) null else id },
        onExitPaste = { pasteMode = false; importedResult = null },
        onAdd = onAdd,
        onInstallSamples = ::installSamplesWithToast
    )
}

private fun launchBuiltInTemplatesInstall(
    blocked: Boolean,
    scope: kotlinx.coroutines.CoroutineScope,
    store: CustomCardPackageStore,
    context: android.content.Context,
    onBusyChange: (Boolean) -> Unit
) {
    if (blocked) return
    onBusyChange(true)
    scope.launch {
        try {
            val res = withContext(Dispatchers.IO) { installBuiltInTemplatesDetailed(store) }
            Toast.makeText(context, formatBuiltInTemplatesInstallToast(res), Toast.LENGTH_SHORT).show()
        } finally {
            onBusyChange(false)
        }
    }
}

@Composable
private fun CustomCardSubPageLayout(
    pasteMode: Boolean,
    toolbarBusy: Boolean,
    showGuide: Boolean,
    cards: List<CustomCardInstallRecord>,
    store: CustomCardPackageStore,
    repository: MinusOneRepository,
    listColors: CustomCardListColors,
    previewCardId: String?,
    previewStaged: StagedCustomCardPackage?,
    previewPalette: com.example.globalminusone.ui.panel.cards.CardColorPalette,
    previewWebTokens: com.example.globalminusone.system.customcard.WebCardThemeTokens,
    importedResult: PanelCustomCardImportResult?,
    committingImport: Boolean,
    installingSamples: Boolean,
    onCommittingImportChange: (Boolean) -> Unit,
    onTogglePaste: () -> Unit,
    onImportFile: () -> Unit,
    onOpenGuide: () -> Unit,
    onDismissGuide: () -> Unit,
    onTogglePreview: (String) -> Unit,
    onExitPaste: () -> Unit,
    onAdd: (ComponentItem, String) -> Boolean,
    onInstallSamples: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CustomCardModalTopToolbar(
                pasteMode = pasteMode,
                enabled = !toolbarBusy,
                onTogglePaste = { if (!toolbarBusy) onTogglePaste() },
                onImportFile = { if (!toolbarBusy) onImportFile() },
                onGuideClick = { if (!toolbarBusy) onOpenGuide() }
            )
            CustomCardSubPageBody(
                pasteMode = pasteMode, cards = cards, store = store, repository = repository,
                listColors = listColors, previewCardId = previewCardId, previewStaged = previewStaged,
                previewPalette = previewPalette, previewWebTokens = previewWebTokens,
                importedResult = importedResult, committingImport = committingImport,
                onCommittingImportChange = onCommittingImportChange, onTogglePreview = onTogglePreview,
                onExitPaste = onExitPaste, onAdd = onAdd, onInstallSamples = onInstallSamples,
                installingSamples = installingSamples, modifier = Modifier.weight(1f)
            )
        }
        if (showGuide) {
            CustomCardPanelGuideDialog(onInstallSamples, onDismissGuide, busy = toolbarBusy)
        }
    }
}

@Composable
private fun BindCustomCardImportAndPreviewEffects(
    initialImport: PanelCustomCardImportResult?, previewCardId: String?, storeRevision: Long,
    store: CustomCardPackageStore, onConsumeInitialImport: () -> Unit,
    onImportReady: (PanelCustomCardImportResult) -> Unit, onPreviewLoad: (StagedCustomCardPackage?) -> Unit
) {
    val context = LocalContext.current
    val latestConsume by rememberUpdatedState(onConsumeInitialImport)
    val latestImportReady by rememberUpdatedState(onImportReady)
    val latestPreviewLoad by rememberUpdatedState(onPreviewLoad)
    LaunchedEffect(initialImport) {
        val incoming = initialImport ?: return@LaunchedEffect
        latestConsume()
        if (incoming.cancelled) Toast.makeText(context, "已取消导入卡片文件", Toast.LENGTH_SHORT).show()
        else latestImportReady(incoming)
    }
    LaunchedEffect(previewCardId, storeRevision) {
        val targetId = previewCardId
        val loaded = if (targetId == null) null else withContext(Dispatchers.IO) {
            store.loadCard(targetId)?.let(::stageLoadedCardForPreview)
        }
        latestPreviewLoad(loaded)
    }
}

@Composable
private fun CustomCardSubPageBody(
    pasteMode: Boolean, cards: List<CustomCardInstallRecord>, store: CustomCardPackageStore,
    repository: MinusOneRepository, listColors: CustomCardListColors, previewCardId: String?,
    previewStaged: StagedCustomCardPackage?, previewPalette: com.example.globalminusone.ui.panel.cards.CardColorPalette,
    previewWebTokens: com.example.globalminusone.system.customcard.WebCardThemeTokens, importedResult: PanelCustomCardImportResult?,
    committingImport: Boolean,
    onCommittingImportChange: (Boolean) -> Unit,
    onTogglePreview: (String) -> Unit, onExitPaste: () -> Unit, onAdd: (ComponentItem, String) -> Boolean,
    onInstallSamples: () -> Unit, modifier: Modifier = Modifier, installingSamples: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var importCommitError by remember(pasteMode, importedResult) { mutableStateOf<String?>(null) }
    when {
        pasteMode -> CustomCardInspectAndPreviewPanel(
            store = store, colors = previewPalette, webTokens = previewWebTokens,
            confirmLabel = "导入并添加到面板",
            busy = committingImport,
            submitError = importCommitError,
            onClearSubmitError = { importCommitError = null },
            onCancel = {
                if (!committingImport) {
                    importCommitError = null
                    onExitPaste()
                }
            },
            initialStaged = importedResult?.staged,
            initialRawCode = importedResult?.rawText.orEmpty(),
            initialError = importedResult?.errorMessage,
            initialFileName = importedResult?.fileName.orEmpty(),
            onConfirm = { staged ->
                if (committingImport) return@CustomCardInspectAndPreviewPanel
                onCommittingImportChange(true)
                importCommitError = null
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { store.commitImport(staged) }
                            .onSuccess { rec ->
                                val added = addCustomCardComponent(rec.manifest, onAdd)
                                if (added) {
                                    importCommitError = null
                                    onExitPaste()
                                } else {
                                    val msg = "卡片已导入到本地库，但添加到当前面板失败（布局可能已锁定或目标已失效）"
                                    importCommitError = msg
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                            .onFailure { err ->
                                val msg = formatCustomCardImportCommitError(err)
                                AppRuntimeLogStore.warn(
                                    RuntimeLogCategory.CUSTOM_CARD,
                                    "PANEL_CARD_IMPORT_COMMIT_FAIL",
                                    "${staged.manifest.id}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                                )
                                importCommitError = msg
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                    } finally {
                        onCommittingImportChange(false)
                    }
                }
            },
            modifier = modifier
        )
        cards.isEmpty() -> CustomCardEmptyTemplatesBox(
            listColors.primaryText, listColors.secondaryText, listColors.itemBg, listColors.itemBorderColor,
            onInstallSamples, installingSamples
        )
        else -> CustomCardInstalledList(
            cards = cards, colors = listColors, previewCardId = previewCardId, previewStaged = previewStaged,
            previewPalette = previewPalette, previewWebTokens = previewWebTokens, repository = repository,
            onTogglePreview = onTogglePreview, onAdd = onAdd, onInstallSamples = onInstallSamples,
            installingSamples = installingSamples, modifier = modifier
        )
    }
}

private data class CustomCardListColors(
    val accent: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val itemBg: Color,
    val itemBorderColor: Color
)

@Composable
private fun CustomCardInstalledList(
    cards: List<CustomCardInstallRecord>,
    colors: CustomCardListColors,
    previewCardId: String?,
    previewStaged: StagedCustomCardPackage?,
    previewPalette: com.example.globalminusone.ui.panel.cards.CardColorPalette,
    previewWebTokens: com.example.globalminusone.system.customcard.WebCardThemeTokens,
    repository: MinusOneRepository,
    onTogglePreview: (String) -> Unit,
    onAdd: (ComponentItem, String) -> Boolean,
    onInstallSamples: () -> Unit,
    modifier: Modifier = Modifier,
    installingSamples: Boolean = false
) {
    val context = LocalContext.current
    val missingSamples = remember(cards) {
        val ids = cards.map { it.manifest.id }.toSet()
        BuiltInCustomCardTemplates.extendedAll.any { it.id !in ids }
    }
    fun tryAddToPanel(manifest: CustomCardManifest) {
        if (!addCustomCardComponent(manifest, onAdd)) {
            Toast.makeText(context, "添加自定义卡片失败，布局可能已锁定或目标已失效", Toast.LENGTH_SHORT).show()
        }
    }
    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(cards, key = { it.manifest.id }) { record ->
            val showingPreview = previewCardId == record.manifest.id
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InstalledCustomCardRow(
                    record = record,
                    previewing = showingPreview,
                    colors = colors,
                    onTogglePreview = { onTogglePreview(record.manifest.id) },
                    onSelect = { tryAddToPanel(record.manifest) }
                )
                if (showingPreview && previewStaged != null && previewStaged.manifest.id == record.manifest.id) {
                    CustomCardLivePreviewBox(
                        staged = previewStaged,
                        colors = previewPalette,
                        webTokens = previewWebTokens,
                        repository = repository
                    )
                    com.example.globalminusone.ui.shared.GmoTonalButton(
                        tone = com.example.globalminusone.ui.shared.GmoButtonTone.PRIMARY,
                        onClick = { tryAddToPanel(record.manifest) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("添加到当前面板", fontSize = 12.sp) }
                }
            }
        }
        if (missingSamples) {
            item {
                com.example.globalminusone.ui.shared.GmoTextButton(
                    enabled = !installingSamples,
                    contentColor = colors.accent,
                    onClick = onInstallSamples
                ) {
                    Text(if (installingSamples) "正在安装官方示例…" else "补全官方示例（含 HTML/JS 示例）", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun CustomCardModalTopToolbar(
    pasteMode: Boolean,
    enabled: Boolean = true,
    onTogglePaste: () -> Unit,
    onImportFile: () -> Unit,
    onGuideClick: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.example.globalminusone.ui.shared.GmoTonalButton(
            enabled = enabled,
            tone = com.example.globalminusone.ui.shared.GmoButtonTone.ACCENT_SOFT,
            onClick = onTogglePaste,
            modifier = Modifier.weight(1.1f)
        ) {
            Text(if (pasteMode) "返回列表" else "粘贴并预览", fontSize = 11.sp, maxLines = 1)
        }
        com.example.globalminusone.ui.shared.GmoTonalButton(
            enabled = enabled,
            onClick = onImportFile,
            modifier = Modifier.weight(1f)
        ) {
            Text("导入文件", fontSize = 11.sp, maxLines = 1)
        }
        com.example.globalminusone.ui.shared.GmoTonalButton(
            enabled = enabled,
            onClick = onGuideClick,
            modifier = Modifier.weight(1f)
        ) {
            Text("指南/提示词", fontSize = 11.sp, maxLines = 1)
        }
    }
}

@Composable
private fun CustomCardEmptyTemplatesBox(
    primaryText: Color,
    secondaryText: Color,
    itemBg: Color,
    @Suppress("UNUSED_PARAMETER") itemBorderColor: Color,
    onInstallSamples: () -> Unit,
    installingSamples: Boolean = false
) {
    Surface(
        color = itemBg,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("尚未安装自定义卡片", color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "可直接点击「粘贴并预览」导入 AI 生成代码，或一键安装 5 个官方示例。",
                color = secondaryText,
                fontSize = 11.sp
            )
            com.example.globalminusone.ui.shared.GmoTonalButton(
                enabled = !installingSamples,
                tone = com.example.globalminusone.ui.shared.GmoButtonTone.ACCENT_SOFT,
                onClick = onInstallSamples
            ) {
                Text(if (installingSamples) "正在安装官方示例…" else "安装 5 个官方示例卡片")
            }
        }
    }
}

@Composable
private fun InstalledCustomCardRow(
    record: CustomCardInstallRecord,
    previewing: Boolean,
    colors: CustomCardListColors,
    onTogglePreview: () -> Unit,
    onSelect: () -> Unit
) {
    val runtimeTag = if (record.manifest.runtime == CustomCardRuntime.WEBVIEW) "HTML/JS" else "JSON"
    val gmo = com.example.globalminusone.theme.GmoTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onSelect),
        color = if (previewing) gmo.accentSoft else colors.itemBg,
        border = if (previewing) BorderStroke(1.dp, gmo.accentRing) else null,
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Rounded.Code, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "${record.manifest.name} · v${record.manifest.version} [$runtimeTag]",
                    color = colors.primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    record.manifest.description.ifBlank { record.manifest.id },
                    color = colors.secondaryText, fontSize = 11.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            com.example.globalminusone.ui.shared.GmoTextButton(onClick = onTogglePreview, contentColor = colors.accent) {
                Text(if (previewing) "收起" else "预览", fontSize = 11.sp)
            }
            Icon(Icons.Rounded.Add, contentDescription = "添加", tint = colors.accent, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun CustomCardPropertyEditorSection(
    draft: ComponentEditDraft,
    accent: Color,
    track: Color,
    textPrimary: Color,
    textSecondary: Color,
    onSyncLive: () -> Unit
) {
    val context = LocalContext.current
    val store = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val storeRevision by CustomCardStoreRegistry.revision.collectAsState()
    val installed by produceState<List<CustomCardInstallRecord>>(emptyList(), storeRevision) {
        value = withContext(Dispatchers.IO) { store.listInstalled() }
    }
    val activeManifest = installed.firstOrNull { it.manifest.id == draft.customCardId }?.manifest
    val currentProps = remember(activeManifest, draft.customCardPropsJson) {
        activeManifest?.let { DeclarativeTemplateEvaluator.mergeProps(it, draft.customCardPropsJson) }.orEmpty()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text("自定义卡片绑定", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        installed.forEach { rec ->
            CustomCardBindOptionRow(
                rec = rec,
                selected = rec.manifest.id == draft.customCardId,
                accent = accent,
                track = track,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onClick = {
                    draft.customCardId = rec.manifest.id
                    if (draft.titleText.isBlank() || draft.titleText == ComponentType.CUSTOM_CARD.label) {
                        draft.titleText = rec.manifest.name
                    }
                    onSyncLive()
                }
            )
        }
        activeManifest?.let { manifest ->
            CustomCardPropFieldsList(manifest, currentProps, accent, track, textPrimary, textSecondary) { nextJson ->
                draft.customCardPropsJson = nextJson
                onSyncLive()
            }
        }
    }
}

@Composable
private fun CustomCardBindOptionRow(
    rec: CustomCardInstallRecord,
    selected: Boolean,
    accent: Color,
    track: Color,
    textPrimary: Color,
    textSecondary: Color,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick),
        color = if (selected) accent.copy(alpha = 0.16f) else track,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                rec.manifest.name,
                color = if (selected) accent else textPrimary, fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(rec.manifest.id, color = textSecondary, fontSize = 10.sp)
        }
    }
}

@Composable
private fun CustomCardPropFieldsList(
    manifest: CustomCardManifest,
    currentProps: Map<String, String>,
    accent: Color,
    track: Color,
    textPrimary: Color,
    textSecondary: Color,
    onEncodedChange: (String) -> Unit
) {
    manifest.propsSchema.forEach { field ->
        Text(field.label, color = textSecondary, fontSize = 10.sp)
        Surface(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)), color = track) {
            Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp).heightIn(min = 24.dp)) {
                BasicTextField(
                    value = currentProps[field.key].orEmpty(),
                    onValueChange = { updated ->
                        val next = currentProps.toMutableMap().apply { put(field.key, updated) }
                        onEncodedChange(DeclarativeTemplateEvaluator.encodeProps(next))
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = textPrimary, fontSize = 12.sp),
                    cursorBrush = SolidColor(accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

internal fun addCustomCardComponent(m: CustomCardManifest, onAdd: (ComponentItem, String) -> Boolean): Boolean =
    onAdd(
        ComponentItem(
            type = ComponentType.CUSTOM_CARD,
            title = m.name,
            showTitle = false,
            w = m.defaultW,
            h = m.defaultH,
            customCardId = m.id
        ),
        "已添加自定义卡片「${m.name}」"
    )

internal data class BuiltInTemplatesInstallResult(
    val installedCount: Int,
    val failedCount: Int,
    val lastError: String? = null
)

internal fun formatBuiltInTemplatesInstallToast(result: BuiltInTemplatesInstallResult): String = when {
    result.installedCount > 0 && result.failedCount == 0 -> "已安装 ${result.installedCount} 个官方示例卡片"
    result.installedCount > 0 -> "已安装 ${result.installedCount} 个官方示例，${result.failedCount} 个安装失败"
    else -> "安装官方示例失败${result.lastError?.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()}"
}

internal fun installBuiltInTemplatesDetailed(store: CustomCardPackageStore): BuiltInTemplatesInstallResult {
    var installed = 0
    var failed = 0
    var lastError: String? = null
    for (tpl in BuiltInCustomCardTemplates.extendedAll) {
        val inspectRes = store.inspectPackage(tpl.rawContent.toByteArray(Charsets.UTF_8), tpl.fileName)
        val staged = inspectRes.getOrElse { err ->
            failed++
            lastError = err.message ?: err.javaClass.simpleName
            AppRuntimeLogStore.warn(RuntimeLogCategory.CUSTOM_CARD, "BUILTIN_TEMPLATE_INSPECT_FAIL", "${tpl.id}: $lastError")
            continue
        }
        val commitRes = store.commitImport(staged)
        if (commitRes.isSuccess) {
            installed++
        } else {
            failed++
            val err = commitRes.exceptionOrNull()
            lastError = err?.message ?: err?.javaClass?.simpleName ?: "写入失败"
            AppRuntimeLogStore.warn(RuntimeLogCategory.CUSTOM_CARD, "BUILTIN_TEMPLATE_COMMIT_FAIL", "${tpl.id}: $lastError")
        }
    }
    return BuiltInTemplatesInstallResult(installed, failed, lastError)
}
