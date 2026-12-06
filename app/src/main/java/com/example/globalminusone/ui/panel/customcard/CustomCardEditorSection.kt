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
import com.example.globalminusone.system.file.launchCustomCardFileImportPicker
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.editor.ComponentEditDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Suppress("LongParameterList")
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
    val palette = LocalPanelPalette.current
    val store = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val storeRevision by CustomCardStoreRegistry.revision.collectAsState()
    val cards by produceState<List<CustomCardInstallRecord>>(emptyList(), storeRevision) {
        value = withContext(Dispatchers.IO) { store.listInstalled().filter { it.meta.enabled } }
    }
    var showGuide by remember { mutableStateOf(false) }
    var pasteMode by remember { mutableStateOf(false) }
    var importedResult by remember { mutableStateOf<PanelCustomCardImportResult?>(null) }
    var previewCardId by remember { mutableStateOf<String?>(null) }
    var previewStaged by remember { mutableStateOf<StagedCustomCardPackage?>(null) }
    val previewColors = remember(palette.isDark, accent) { previewCardColors(palette.isDark, accent) }
    val previewWeb = remember(palette.isDark, accent) { previewWebTokens(palette.isDark, accent) }

    val latestConsumeImport by rememberUpdatedState(onConsumeInitialImport)
    LaunchedEffect(initialImport) {
        val incoming = initialImport ?: return@LaunchedEffect
        latestConsumeImport()
        if (incoming.cancelled) {
            Toast.makeText(context, "已取消导入卡片文件", Toast.LENGTH_SHORT).show()
        } else {
            importedResult = incoming
            pasteMode = true
        }
    }

    LaunchedEffect(previewCardId, storeRevision) {
        val targetId = previewCardId
        previewStaged = if (targetId == null) null else withContext(Dispatchers.IO) {
            store.loadCard(targetId)?.let(::stageLoadedCardForPreview)
        }
    }
    fun installSamplesWithToast() {
        val count = installBuiltInTemplates(store)
        Toast.makeText(context, "已安装 $count 个官方示例卡片", Toast.LENGTH_SHORT).show()
    }
    fun requestImportFile() {
        onDismissModal()
        launchCustomCardFileImportPicker(
            context = context,
            pageId = targetPageId,
            targetContainerId = targetContainerId,
            beforeId = beforeComponentId,
            targetGridCell = targetGridCell
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CustomCardModalTopToolbar(
                pasteMode = pasteMode,
                onTogglePaste = {
                    if (pasteMode) importedResult = null
                    pasteMode = !pasteMode
                },
                onImportFile = ::requestImportFile,
                onGuideClick = { showGuide = true }
            )
            CustomCardSubPageBody(
                pasteMode = pasteMode, cards = cards, store = store, repository = repository,
                listColors = CustomCardListColors(accent, primaryText, secondaryText, itemBg, itemBorderColor),
                previewCardId = previewCardId, previewStaged = previewStaged, previewPalette = previewColors,
                previewWebTokens = previewWeb, importedResult = importedResult,
                onTogglePreview = { id -> previewCardId = if (previewCardId == id) null else id },
                onExitPaste = { pasteMode = false; importedResult = null },
                onAdd = onAdd, onInstallSamples = ::installSamplesWithToast, modifier = Modifier.weight(1f)
            )
        }
        if (showGuide) {
            CustomCardPanelGuideDialog(onInstallSamples = ::installSamplesWithToast, onDismiss = { showGuide = false })
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun CustomCardSubPageBody(
    pasteMode: Boolean,
    cards: List<CustomCardInstallRecord>,
    store: CustomCardPackageStore,
    repository: MinusOneRepository,
    listColors: CustomCardListColors,
    previewCardId: String?,
    previewStaged: StagedCustomCardPackage?,
    previewPalette: com.example.globalminusone.ui.panel.cards.CardColorPalette,
    previewWebTokens: com.example.globalminusone.system.customcard.WebCardThemeTokens,
    importedResult: PanelCustomCardImportResult?,
    onTogglePreview: (String) -> Unit,
    onExitPaste: () -> Unit,
    onAdd: (ComponentItem, String) -> Boolean,
    onInstallSamples: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    when {
        pasteMode -> CustomCardInspectAndPreviewPanel(
            store = store, colors = previewPalette, webTokens = previewWebTokens,
            confirmLabel = "导入并添加到面板", onCancel = onExitPaste,
            initialStaged = importedResult?.staged,
            initialRawCode = importedResult?.rawText.orEmpty(),
            initialError = importedResult?.errorMessage,
            initialFileName = importedResult?.fileName.orEmpty(),
            onConfirm = { staged ->
                scope.launch {
                    withContext(Dispatchers.IO) { store.commitImport(staged) }
                        .onSuccess { rec -> onExitPaste(); addCustomCardComponent(rec.manifest, onAdd) }
                        .onFailure { Toast.makeText(context, "导入失败：${it.message}", Toast.LENGTH_SHORT).show() }
                }
            },
            modifier = modifier
        )
        cards.isEmpty() -> CustomCardEmptyTemplatesBox(
            listColors.primaryText, listColors.secondaryText, listColors.itemBg, listColors.itemBorderColor, onInstallSamples
        )
        else -> CustomCardInstalledList(
            cards = cards, colors = listColors, previewCardId = previewCardId, previewStaged = previewStaged,
            previewPalette = previewPalette, previewWebTokens = previewWebTokens, repository = repository,
            onTogglePreview = onTogglePreview, onAdd = onAdd, onInstallSamples = onInstallSamples, modifier = modifier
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
    modifier: Modifier = Modifier
) {
    val missingSamples = remember(cards) {
        val ids = cards.map { it.manifest.id }.toSet()
        BuiltInCustomCardTemplates.extendedAll.any { it.id !in ids }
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
                    onSelect = { addCustomCardComponent(record.manifest, onAdd) }
                )
                if (showingPreview && previewStaged != null && previewStaged.manifest.id == record.manifest.id) {
                    CustomCardLivePreviewBox(
                        staged = previewStaged,
                        colors = previewPalette,
                        webTokens = previewWebTokens,
                        repository = repository
                    )
                    Button(
                        onClick = { addCustomCardComponent(record.manifest, onAdd) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("添加到当前面板", fontSize = 12.sp) }
                }
            }
        }
        if (missingSamples) {
            item {
                TextButton(onClick = onInstallSamples) {
                    Text("补全官方示例（含 HTML/JS 示例）", color = colors.accent, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun CustomCardModalTopToolbar(
    pasteMode: Boolean,
    onTogglePaste: () -> Unit,
    onImportFile: () -> Unit,
    onGuideClick: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = onTogglePaste, modifier = Modifier.weight(1.1f)) {
            Text(if (pasteMode) "返回列表" else "粘贴并预览", fontSize = 11.sp, maxLines = 1)
        }
        OutlinedButton(onClick = onImportFile, modifier = Modifier.weight(1f)) {
            Text("导入文件", fontSize = 11.sp, maxLines = 1)
        }
        OutlinedButton(onClick = onGuideClick, modifier = Modifier.weight(1f)) {
            Text("指南/提示词", fontSize = 11.sp, maxLines = 1)
        }
    }
}

@Composable
private fun CustomCardEmptyTemplatesBox(
    primaryText: Color,
    secondaryText: Color,
    itemBg: Color,
    itemBorderColor: Color,
    onInstallSamples: () -> Unit
) {
    Surface(
        color = itemBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.8.dp, itemBorderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("尚未安装自定义卡片", color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "可直接点击「粘贴并预览」导入 AI 生成代码，或一键安装 5 个官方示例。",
                color = secondaryText,
                fontSize = 11.sp
            )
            FilledTonalButton(onClick = onInstallSamples) {
                Text("安装 5 个官方示例卡片")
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
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onSelect),
        color = colors.itemBg,
        border = BorderStroke(0.8.dp, if (previewing) colors.accent else colors.itemBorderColor),
        shape = RoundedCornerShape(10.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Rounded.Code, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${record.manifest.name} · v${record.manifest.version} [$runtimeTag]",
                    color = colors.primaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = record.manifest.description.ifBlank { record.manifest.id },
                    color = colors.secondaryText,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onTogglePreview) {
                Text(if (previewing) "收起" else "预览", color = colors.accent, fontSize = 11.sp)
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
                text = rec.manifest.name,
                color = if (selected) accent else textPrimary,
                fontSize = 12.sp,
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

private fun addCustomCardComponent(m: CustomCardManifest, onAdd: (ComponentItem, String) -> Boolean) {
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
}

internal fun installBuiltInTemplates(store: CustomCardPackageStore): Int {
    var count = 0
    for (tpl in BuiltInCustomCardTemplates.extendedAll) {
        val staged = store.inspectPackage(tpl.rawContent.toByteArray(Charsets.UTF_8), tpl.fileName).getOrNull() ?: continue
        if (store.commitImport(staged).isSuccess) count++
    }
    return count
}
