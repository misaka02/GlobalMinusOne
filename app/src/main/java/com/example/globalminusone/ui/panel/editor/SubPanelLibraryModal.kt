package com.example.globalminusone.ui.panel.editor

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoDestructivePill
import com.example.globalminusone.ui.shared.GmoFooterBar
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.gmoDragPeekChromeFade

internal enum class SubPanelLibraryBackAction {
    DISMISS_RENAME_DIALOG,
    DISMISS_DELETE_DIALOG,
    DISMISS_MODAL
}

internal fun resolveSubPanelLibraryBackAction(
    hasRenameDialog: Boolean,
    hasDeleteDialog: Boolean
): SubPanelLibraryBackAction = when {
    hasRenameDialog -> SubPanelLibraryBackAction.DISMISS_RENAME_DIALOG
    hasDeleteDialog -> SubPanelLibraryBackAction.DISMISS_DELETE_DIALOG
    else -> SubPanelLibraryBackAction.DISMISS_MODAL
}

/**
 * Synchronous single-use mutex preventing rapid double-taps across the template row and its
 * "选用" pill from invoking `createSubPanelFromLibrary` twice before the picker modal closes.
 */
internal class SubPanelTemplateSelectionGate {
    private var inFlight: Boolean = false
    private var consumed: Boolean = false

    val isLocked: Boolean
        get() = inFlight || consumed

    fun tryAcquire(): Boolean {
        if (inFlight || consumed) return false
        inFlight = true
        return true
    }

    fun complete(succeeded: Boolean) {
        inFlight = false
        if (succeeded) consumed = true
    }

    inline fun runGuarded(action: () -> Boolean): Boolean {
        if (!tryAcquire()) return false
        var succeeded = false
        return try {
            succeeded = action()
            succeeded
        } finally {
            complete(succeeded)
        }
    }
}

@Composable
internal fun SubPanelLibraryModal(
    repository: MinusOneRepository,
    pickerMode: Boolean,
    onSelectTemplate: ((SubPanelTemplate) -> Boolean)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalPanelPalette.current
    val tokens = currentPanelOverlayTokens(palette)
    val colors = GmoTheme.colors
    val library by repository.collectStateSlice { it.subPanelLibrary }
    var renamingTemplate by remember { mutableStateOf<SubPanelTemplate?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deletingTemplate by remember { mutableStateOf<SubPanelTemplate?>(null) }
    val selectionGate = remember { SubPanelTemplateSelectionGate() }
    var selectionLocked by remember { mutableStateOf(false) }
    val handleSelectTemplate: (SubPanelTemplate) -> Unit = { tpl ->
        val callback = onSelectTemplate
        if (callback != null) {
            selectionLocked = true
            try {
                selectionGate.runGuarded { callback(tpl) }
            } finally {
                selectionLocked = selectionGate.isLocked
            }
        }
    }
    PropertyModalBack {
        when (resolveSubPanelLibraryBackAction(renamingTemplate != null, deletingTemplate != null)) {
            SubPanelLibraryBackAction.DISMISS_RENAME_DIALOG -> renamingTemplate = null
            SubPanelLibraryBackAction.DISMISS_DELETE_DIALOG -> deletingTemplate = null
            SubPanelLibraryBackAction.DISMISS_MODAL -> onDismiss()
        }
    }

    InspectorSheetContainer(
        config = InspectorSheetConfig(
            title = if (pickerMode) "从子面板仓库选择" else "子面板仓库管理",
            subtitle = if (pickerMode) "选中模板后按模板配置与分页新建子面板并关联"
            else "共 ${library.size} 个子面板模板",
            showPeekToggle = false,
            allowAutoPeek = false
        ),
        accent = tokens.accent,
        tokens = tokens,
        onDismiss = onDismiss
    ) {
        val onShowHint = LocalInspectorHintHandler.current
        Column(modifier = Modifier.weight(1f, fill = false)) {
            SubPanelLibraryListContent(
                library = library,
                pickerMode = pickerMode,
                selectionEnabled = pickerMode && !selectionLocked,
                colors = colors,
                onSelectTemplate = handleSelectTemplate,
                onRename = { tpl -> renamingTemplate = tpl; renameText = tpl.name },
                onDelete = { tpl -> deletingTemplate = tpl },
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(Modifier.height(10.dp))
            GmoFooterBar(
                primaryLabel = "完成",
                onPrimaryClick = onDismiss,
                onShowHint = onShowHint,
                colors = colors
            )
        }
    }

    SubPanelLibraryActionDialogs(
        context = context,
        repository = repository,
        colors = colors,
        renamingTemplate = renamingTemplate,
        renameText = renameText,
        deletingTemplate = deletingTemplate,
        onRenameTextChange = { renameText = it },
        onDismissRename = { renamingTemplate = null },
        onDismissDelete = { deletingTemplate = null }
    )
}

@Composable
private fun SubPanelLibraryListContent(
    library: List<SubPanelTemplate>,
    pickerMode: Boolean,
    selectionEnabled: Boolean,
    colors: GmoColors,
    onSelectTemplate: (SubPanelTemplate) -> Unit,
    onRename: (SubPanelTemplate) -> Unit,
    onDelete: (SubPanelTemplate) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier) {
        if (library.isEmpty()) {
            GmoSectionCard(colors = colors) {
                Text(
                    text = "仓库暂无子面板模板。\n请先进入任意子面板设置，点击「存入子面板仓库」。",
                    style = GmoTypography.hint,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(library, key = { it.id }) { tpl ->
                    SubPanelTemplateRow(
                        tpl = tpl,
                        pickerMode = pickerMode,
                        selectionEnabled = selectionEnabled,
                        colors = colors,
                        onSelectTemplate = onSelectTemplate,
                        onRename = { onRename(tpl) },
                        onDelete = { onDelete(tpl) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SubPanelLibraryActionDialogs(
    context: android.content.Context,
    repository: MinusOneRepository,
    colors: GmoColors,
    renamingTemplate: SubPanelTemplate?,
    renameText: String,
    deletingTemplate: SubPanelTemplate?,
    onRenameTextChange: (String) -> Unit,
    onDismissRename: () -> Unit,
    onDismissDelete: () -> Unit
) {
    renamingTemplate?.let { target ->
        SubPanelTemplateRenameDialog(
            renameText = renameText,
            colors = colors,
            onRenameTextChange = onRenameTextChange,
            onConfirm = {
                val ok = repository.renameSubPanelTemplate(target.id, renameText)
                if (!ok) Toast.makeText(context, "名称不能为空", Toast.LENGTH_SHORT).show() else onDismissRename()
            },
            onDismiss = onDismissRename
        )
    }

    deletingTemplate?.let { target ->
        SubPanelTemplateDeleteDialog(
            templateName = target.name,
            colors = colors,
            onConfirm = {
                if (repository.deleteSubPanelTemplate(target.id)) {
                    onDismissDelete()
                } else {
                    Toast.makeText(context, "删除模板失败，请检查布局锁定后重试", Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = onDismissDelete
        )
    }
}

@Composable
private fun SubPanelTemplateRenameDialog(
    renameText: String,
    colors: GmoColors,
    onRenameTextChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名子面板模板") },
        text = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                    .background(colors.surfaceWell)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (renameText.isEmpty()) Text("输入模板名称", color = colors.textMuted, fontSize = 12.5.sp)
                BasicTextField(
                    value = renameText,
                    onValueChange = onRenameTextChange,
                    singleLine = true,
                    textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.sp),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("保存", color = colors.accentText) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = colors.textSecondary) } }
    )
}

@Composable
private fun SubPanelTemplateDeleteDialog(
    templateName: String,
    colors: GmoColors,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除模板「$templateName」？") },
        text = { Text("仅从子面板仓库移除该模板，已创建的子面板不受影响。", color = colors.textSecondary) },
        confirmButton = { GmoDestructivePill(label = "删除", onClick = onConfirm, colors = colors) },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = colors.textSecondary) } }
    )
}

@Composable
private fun SubPanelTemplateRow(
    tpl: SubPanelTemplate,
    pickerMode: Boolean,
    selectionEnabled: Boolean,
    colors: GmoColors,
    onSelectTemplate: (SubPanelTemplate) -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val geomText = if (tpl.config.inheritGeometry) "继承尺寸" else "${tpl.config.panelWidthPercent}%×${tpl.config.panelHeightPercent}%"
    GmoSectionCard(
        modifier = Modifier
            .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
            .clickable(enabled = selectionEnabled) { onSelectTemplate(tpl) },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        colors = colors
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tpl.name,
                    style = GmoTypography.rowLabel,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${tpl.pages.size} 页 · ${tpl.cardCount()} 个组件 · $geomText",
                    style = GmoTypography.hint,
                    color = colors.textSecondary
                )
            }
            if (pickerMode) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                        .background(colors.accentSoft)
                        .clickable(enabled = selectionEnabled) { onSelectTemplate(tpl) }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text("选用", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accentText)
                }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                    .background(colors.surfaceControl)
                    .clickable(onClick = onRename)
            ) {
                Icon(Icons.Rounded.Edit, "重命名", Modifier.size(15.dp), tint = colors.textSecondary)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                    .background(colors.destructiveSoft)
                    .clickable(onClick = onDelete)
            ) {
                Icon(Icons.Rounded.Delete, "删除模板", Modifier.size(15.dp), tint = colors.destructive)
            }
        }
    }
}

private fun rollbackOrphanSubPanel(
    repository: MinusOneRepository,
    created: SubPanelConfig,
    reason: String,
    onRollbackFailed: ((SubPanelConfig) -> Unit)?
) {
    val rolledBack = runCatching { repository.deleteSubPanel(created.id) }.getOrDefault(false)
    if (!rolledBack) {
        com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.warn(
            com.example.globalminusone.data.diagnostics.RuntimeLogCategory.STORAGE,
            "SUB_PANEL_ROLLBACK_DELETE_FAIL",
            "Failed to remove orphan sub-panel ${created.id} after $reason"
        )
        onRollbackFailed?.invoke(created)
    }
}

internal fun linkCreatedSubPanelWithRollback(
    repository: MinusOneRepository,
    draft: ComponentEditDraft,
    created: SubPanelConfig,
    syncLive: () -> Boolean,
    onRollbackFailed: ((SubPanelConfig) -> Unit)? = null
): Boolean {
    val prevSubId = draft.subPanelId
    val prevTitle = draft.titleText
    var linked = false
    try {
        draft.subPanelId = created.id
        if (draft.titleText == "子面板" || draft.titleText.isBlank()) draft.titleText = created.name
        linked = syncLive()
        return linked
    } finally {
        if (!linked) {
            draft.subPanelId = prevSubId
            draft.titleText = prevTitle
            rollbackOrphanSubPanel(repository, created, "link failure", onRollbackFailed)
        }
    }
}

/**
 * Shared mutex for [SubPanelEntryLinkSection] combining [SubPanelTemplateSelectionGate]
 * (single creation per edit session across blank & library creation so rapid or cross-button
 * taps never leave orphan sub-panels) with in-flight/picker exclusion against existing chips.
 */
internal class SubPanelEntryLinkGate {
    private val creationGate = SubPanelTemplateSelectionGate()
    var inFlight by mutableStateOf(false)
        private set
    var libraryPickerOpen by mutableStateOf(false)
        private set
    var creationLocked by mutableStateOf(false)
        private set

    val canSelectExisting: Boolean
        get() = !inFlight && !libraryPickerOpen

    val canCreateSubPanel: Boolean
        get() = !inFlight && !libraryPickerOpen && !creationLocked

    fun tryOpenLibraryPicker(): Boolean {
        if (!canCreateSubPanel) return false
        libraryPickerOpen = true
        return true
    }

    fun dismissLibraryPicker() {
        if (!inFlight) libraryPickerOpen = false
    }

    fun runCreateBlank(action: () -> Boolean): Boolean {
        if (!canCreateSubPanel) return false
        inFlight = true
        return try {
            creationGate.runGuarded(action)
        } finally {
            creationLocked = creationGate.isLocked
            inFlight = false
        }
    }

    fun runCreateFromLibrary(action: () -> Boolean): Boolean {
        if (inFlight || !libraryPickerOpen || creationLocked) return false
        inFlight = true
        var succeeded = false
        return try {
            succeeded = creationGate.runGuarded(action)
            succeeded
        } finally {
            creationLocked = creationGate.isLocked
            if (succeeded) libraryPickerOpen = false
            inFlight = false
        }
    }

    fun runSelectExisting(action: () -> Boolean): Boolean {
        if (!canSelectExisting) return false
        inFlight = true
        return try {
            action()
        } finally {
            inFlight = false
        }
    }
}

@Composable
internal fun SubPanelEntryLinkSection(
    draft: ComponentEditDraft,
    repository: MinusOneRepository,
    syncLive: () -> Boolean
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val (subPanels, librarySize) = repository.collectStateSlice { it.subPanels to it.subPanelLibrary.size }.value
    val currentSub = subPanels.firstOrNull { it.id == draft.subPanelId }
    val linkGate = remember(draft) { SubPanelEntryLinkGate() }

    fun linkCreatedSubPanel(created: SubPanelConfig, successToast: String? = null): Boolean {
        val linked = linkCreatedSubPanelWithRollback(
            repository = repository,
            draft = draft,
            created = created,
            syncLive = syncLive,
            onRollbackFailed = { orphan ->
                Toast.makeText(
                    context,
                    "关联失败，且新建子面板「${orphan.name}」未能自动清理，请手动检查",
                    Toast.LENGTH_LONG
                ).show()
            }
        )
        if (linked) {
            successToast?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
        }
        return linked
    }

    val statusSubtitle = currentSub?.let {
        val geom = if (it.inheritGeometry) "继承主面板尺寸" else "${it.panelWidthPercent}%×${it.panelHeightPercent}%"
        "当前指向：${it.name}（$geom）"
    } ?: "未关联子面板，可连接已有、新建或从仓库选用"

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "关联子面板", subtitle = statusSubtitle)
        GmoSectionCard(colors = colors) {
            Row(
                modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                subPanels.forEach { sp ->
                    val selected = draft.subPanelId == sp.id
                    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
                    val ringMod = if (selected) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
                    Box(
                        modifier = Modifier
                            .heightIn(min = 32.dp)
                            .clip(shape)
                            .background(if (selected) colors.accentSoft else colors.surfaceWell)
                            .then(ringMod)
                            .clickable(enabled = linkGate.canSelectExisting) {
                                linkGate.runSelectExisting {
                                    val prevSubId = draft.subPanelId
                                    val prevTitle = draft.titleText
                                    var synced = false
                                    try {
                                        draft.subPanelId = sp.id
                                        if (draft.titleText == "子面板" || draft.titleText.isBlank()) draft.titleText = sp.name
                                        synced = syncLive()
                                        synced
                                    } finally {
                                        if (!synced) {
                                            draft.subPanelId = prevSubId
                                            draft.titleText = prevTitle
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = sp.name,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) colors.accentText else colors.textSecondary
                        )
                    }
                }
                val createEnabled = linkGate.canCreateSubPanel
                Box(
                    modifier = Modifier
                        .heightIn(min = 32.dp)
                        .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                        .background(if (createEnabled) colors.accentSoft else colors.surfaceWell)
                        .clickable(enabled = createEnabled) {
                            linkGate.runCreateBlank {
                                val created = repository.createSubPanel("子面板")
                                if (created != null) {
                                    linkCreatedSubPanel(created)
                                } else {
                                    Toast.makeText(context, "编辑未解锁或已达子面板上限", Toast.LENGTH_SHORT).show()
                                    false
                                }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (linkGate.creationLocked) "已新建关联" else "＋新建空白",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (createEnabled) colors.accentText else colors.textMuted
                    )
                }
                Box(
                    modifier = Modifier
                        .heightIn(min = 32.dp)
                        .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                        .background(if (createEnabled) colors.surfaceControl else colors.surfaceWell)
                        .clickable(enabled = createEnabled) { linkGate.tryOpenLibraryPicker() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "从仓库选择 ($librarySize)",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (createEnabled) colors.textPrimary else colors.textMuted
                    )
                }
            }
        }
    }

    if (linkGate.libraryPickerOpen) {
        SubPanelLibraryModal(
            repository = repository,
            pickerMode = true,
            onSelectTemplate = { tpl ->
                linkGate.runCreateFromLibrary {
                    val created = repository.createSubPanelFromLibrary(tpl.id)
                    if (created != null) {
                        linkCreatedSubPanel(created, "已从仓库创建并关联「${created.name}」")
                    } else {
                        Toast.makeText(context, "创建失败，请检查锁定状态或数量上限", Toast.LENGTH_SHORT).show()
                        false
                    }
                }
            },
            onDismiss = { linkGate.dismissLibraryPicker() }
        )
    }
}

internal fun createSubPanelAndPlaceEntry(
    repository: MinusOneRepository,
    create: () -> SubPanelConfig?,
    successMessage: (SubPanelConfig) -> String,
    onAddEntry: (ComponentItem, String) -> Boolean,
    onRollbackFailed: ((SubPanelConfig) -> Unit)? = null
): Boolean {
    val created = create() ?: return false
    val entry = ComponentItem(
        type = ComponentType.SUB_PANEL_ENTRY,
        title = created.name,
        subPanelId = created.id,
        w = ComponentType.SUB_PANEL_ENTRY.defaultW,
        h = ComponentType.SUB_PANEL_ENTRY.defaultH
    )
    var placed = false
    try {
        placed = onAddEntry(entry, successMessage(created))
        return placed
    } finally {
        if (!placed) {
            rollbackOrphanSubPanel(repository, created, "entry placement failure", onRollbackFailed)
        }
    }
}

@Composable
internal fun SubPanelAddEntrySubPage(
    repository: MinusOneRepository,
    onAddEntry: (ComponentItem, String) -> Boolean
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val (pages, subPanels, subPanelLibrary) = repository.collectStateSlice {
        Triple(it.pages, it.subPanels, it.subPanelLibrary)
    }.value
    var showManageLibrary by remember { mutableStateOf(false) }
    val actionGate = remember { SubPanelTemplateSelectionGate() }
    var actionLocked by remember { mutableStateOf(false) }

    fun runGuardedEntryAction(action: () -> Boolean): Boolean {
        actionLocked = true
        return try {
            actionGate.runGuarded(action)
        } finally {
            actionLocked = actionGate.isLocked
        }
    }

    val notifyRollbackFailed: (SubPanelConfig) -> Unit = { orphan ->
        Toast.makeText(
            context,
            "添加入口失败，且新建子面板「${orphan.name}」未能自动清理，请手动检查",
            Toast.LENGTH_LONG
        ).show()
    }

    fun createBlank() {
        runGuardedEntryAction {
            var createdSub: SubPanelConfig? = null
            val ok = createSubPanelAndPlaceEntry(
                repository = repository,
                create = { repository.createSubPanel("子面板").also { createdSub = it } },
                successMessage = { "已新建并添加子面板「${it.name}」" },
                onAddEntry = onAddEntry,
                onRollbackFailed = notifyRollbackFailed
            )
            if (!ok && createdSub == null) {
                Toast.makeText(context, "编辑未解锁或已达子面板上限", Toast.LENGTH_SHORT).show()
            }
            ok
        }
    }

    fun linkExisting(sp: SubPanelConfig) {
        runGuardedEntryAction {
            onAddEntry(
                ComponentItem(
                    type = ComponentType.SUB_PANEL_ENTRY,
                    title = sp.name,
                    subPanelId = sp.id,
                    w = ComponentType.SUB_PANEL_ENTRY.defaultW,
                    h = ComponentType.SUB_PANEL_ENTRY.defaultH
                ),
                "已添加入口「${sp.name}」"
            )
        }
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 42.dp)
                    .clip(RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp))
                    .background(colors.ctaPrimaryBg)
                    .clickable(enabled = !actionLocked, onClick = ::createBlank)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text("＋ 新建空白子面板并添加入口", style = GmoTypography.ctaLabel, color = colors.ctaPrimaryFg)
            }
        }
        item {
            GmoSectionCaption(
                title = "从子面板仓库选用（${subPanelLibrary.size}）",
                modifier = Modifier.padding(top = 4.dp),
                trailing = if (subPanelLibrary.isNotEmpty()) {
                    {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                                .background(colors.accentSoft)
                                .clickable(enabled = !actionLocked) { showManageLibrary = true }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("管理仓库", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.accentText)
                        }
                    }
                } else null
            )
        }
        if (subPanelLibrary.isEmpty()) {
            item {
                GmoSectionCard(colors = colors) {
                    Text(
                        text = "仓库暂无模板，可在子面板配置弹窗点击「存入子面板仓库」。",
                        style = GmoTypography.hint,
                        color = colors.textSecondary
                    )
                }
            }
        } else {
            items(subPanelLibrary, key = { "lib_${it.id}" }) { tpl ->
                SubPanelEntryActionRow(
                    title = tpl.name,
                    subtitle = "${tpl.pages.size} 页 · ${tpl.cardCount()} 个组件",
                    actionLabel = "选用创建",
                    enabled = !actionLocked,
                    colors = colors
                ) {
                    runGuardedEntryAction {
                        var createdSub: SubPanelConfig? = null
                        val ok = createSubPanelAndPlaceEntry(
                            repository = repository,
                            create = { repository.createSubPanelFromLibrary(tpl.id).also { createdSub = it } },
                            successMessage = { "已从仓库添加子面板「${it.name}」" },
                            onAddEntry = onAddEntry,
                            onRollbackFailed = notifyRollbackFailed
                        )
                        if (!ok && createdSub == null) {
                            Toast.makeText(context, "创建失败，请检查锁定状态或数量上限", Toast.LENGTH_SHORT).show()
                        }
                        ok
                    }
                }
            }
        }
        if (subPanels.isNotEmpty()) {
            item {
                GmoSectionCaption(
                    title = "连接到已有子面板（${subPanels.size}）",
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            items(subPanels, key = { "existing_${it.id}" }) { sp ->
                val pageCount = pages.count { it.subPanelId == sp.id }
                SubPanelEntryActionRow(
                    title = sp.name,
                    subtitle = "已有子面板 · $pageCount 页",
                    actionLabel = "直接连接",
                    enabled = !actionLocked,
                    colors = colors
                ) { linkExisting(sp) }
            }
        }
    }

    if (showManageLibrary) {
        SubPanelLibraryModal(
            repository = repository,
            pickerMode = false,
            onDismiss = { showManageLibrary = false }
        )
    }
}

@Composable
private fun SubPanelEntryActionRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    enabled: Boolean = true,
    colors: GmoColors,
    onClick: () -> Unit
) {
    GmoSectionCard(
        modifier = Modifier
            .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        colors = colors
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = colors.textPrimary, style = GmoTypography.rowLabel, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = colors.textSecondary, style = GmoTypography.hint)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                    .background(colors.accentSoft)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(actionLabel, color = colors.accentText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
