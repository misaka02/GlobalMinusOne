package com.example.globalminusone.ui.panel.editor

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.panelOverlayTokens
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer

@Composable
internal fun SubPanelLibraryModal(
    repository: MinusOneRepository,
    pickerMode: Boolean,
    onSelectTemplate: ((SubPanelTemplate) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalPanelPalette.current
    val tokens = panelOverlayTokens(palette)
    val library by repository.collectStateSlice { it.subPanelLibrary }
    var renamingTemplate by remember { mutableStateOf<SubPanelTemplate?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deletingTemplate by remember { mutableStateOf<SubPanelTemplate?>(null) }
    PropertyModalBack { onDismiss() }

    InspectorSheetContainer(
        config = InspectorSheetConfig(
            title = if (pickerMode) "从子面板仓库选择" else "子面板仓库管理",
            subtitle = if (pickerMode) "选中模板后将按模板配置与分页新建子面板并关联"
            else "共 ${library.size} 个子面板模板，可在子面板配置中随时存入",
            showPeekToggle = false,
            allowAutoPeek = false
        ),
        accent = palette.accent,
        tokens = tokens,
        onDismiss = onDismiss
    ) {
        Box(Modifier.weight(1f, fill = false).padding(top = 10.dp)) {
            if (library.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "仓库暂无子面板模板。\n请先进入任意子面板设置，点击「存入子面板仓库」。",
                        fontSize = 12.sp,
                        color = tokens.textSecondary
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(library, key = { it.id }) { tpl ->
                        SubPanelTemplateRow(tpl, pickerMode, tokens, onSelectTemplate, {
                            renamingTemplate = tpl; renameText = tpl.name
                        }) { deletingTemplate = tpl }
                    }
                }
            }
        }
    }

    renamingTemplate?.let { target ->
        PanelAlertDialog(
            onDismissRequest = { renamingTemplate = null },
            title = { Text("重命名子面板模板") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("模板名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val ok = repository.renameSubPanelTemplate(target.id, renameText)
                    if (!ok) Toast.makeText(context, "名称不能为空", Toast.LENGTH_SHORT).show() else renamingTemplate = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renamingTemplate = null }) { Text("取消") } }
        )
    }

    deletingTemplate?.let { target ->
        PanelAlertDialog(
            onDismissRequest = { deletingTemplate = null },
            title = { Text("删除模板「${target.name}」？") },
            text = { Text("仅从子面板仓库移除该模板，已创建的子面板不受影响。") },
            confirmButton = {
                TextButton(onClick = { repository.deleteSubPanelTemplate(target.id); deletingTemplate = null }) {
                    Text("删除", color = tokens.danger)
                }
            },
            dismissButton = { TextButton(onClick = { deletingTemplate = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun SubPanelTemplateRow(
    tpl: SubPanelTemplate,
    pickerMode: Boolean,
    tokens: PanelOverlayTokens,
    onSelectTemplate: ((SubPanelTemplate) -> Unit)?,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val geomText = if (tpl.config.inheritGeometry) "继承尺寸" else "${tpl.config.panelWidthPercent}%×${tpl.config.panelHeightPercent}%"
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = tokens.cardBg,
        border = BorderStroke(0.8.dp, tokens.border),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = pickerMode) {
            onSelectTemplate?.invoke(tpl)
        }
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    tpl.name,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text("${tpl.pages.size} 页 · ${tpl.cardCount()} 个组件 · $geomText", fontSize = 11.sp, color = tokens.textSecondary)
            }
            if (pickerMode) {
                TextButton(onClick = { onSelectTemplate?.invoke(tpl) }) { Text("选用", fontSize = 12.sp) }
            }
            IconButton(onClick = onRename, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.Edit, "重命名", Modifier.size(16.dp), tint = tokens.textSecondary)
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.Delete, "删除模板", Modifier.size(16.dp), tint = tokens.danger)
            }
        }
    }
}

@Composable
internal fun SubPanelEntryLinkSection(
    draft: ComponentEditDraft,
    repository: MinusOneRepository,
    palette: PanelPalette,
    modalTrack: Color,
    modalTextPrimary: Color,
    modalTextSecondary: Color,
    syncLive: () -> Unit
) {
    val context = LocalContext.current
    val (subPanels, librarySize) = repository.collectStateSlice { it.subPanels to it.subPanelLibrary.size }.value
    val currentSub = subPanels.firstOrNull { it.id == draft.subPanelId }
    var showLibraryPicker by remember { mutableStateOf(false) }

    Text("关联子面板", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    Text(
        currentSub?.let {
            val geom = if (it.inheritGeometry) "继承主面板尺寸" else "${it.panelWidthPercent}%×${it.panelHeightPercent}%"
            "当前指向：${it.name}（$geom）"
        } ?: "未关联子面板，可连接已有子面板、新建空白或从仓库选用。",
        color = modalTextSecondary,
        fontSize = 11.sp
    )
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        subPanels.forEach { sp ->
            val selected = draft.subPanelId == sp.id
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (selected) palette.accent else modalTrack,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    draft.subPanelId = sp.id
                    if (draft.titleText == "子面板" || draft.titleText.isBlank()) draft.titleText = sp.name
                    syncLive()
                }
            ) {
                Text(
                    sp.name,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) Color.White else modalTextPrimary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.accent.copy(alpha = 0.16f),
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                val created = repository.createSubPanel("子面板")
                if (created != null) {
                    draft.subPanelId = created.id
                    if (draft.titleText == "子面板" || draft.titleText.isBlank()) draft.titleText = created.name
                    syncLive()
                } else {
                    Toast.makeText(context, "编辑未解锁或已达子面板上限", Toast.LENGTH_SHORT).show()
                }
            }
        ) {
            Text(
                "＋新建空白",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.accent,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.accent.copy(alpha = 0.12f),
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { showLibraryPicker = true }
        ) {
            Text(
                "从仓库选择 ($librarySize)",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.accent,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }

    if (showLibraryPicker) {
        SubPanelLibraryModal(
            repository = repository,
            pickerMode = true,
            onSelectTemplate = { tpl ->
                val created = repository.createSubPanelFromLibrary(tpl.id)
                if (created != null) {
                    draft.subPanelId = created.id
                    if (draft.titleText == "子面板" || draft.titleText.isBlank()) draft.titleText = created.name
                    syncLive()
                    Toast.makeText(context, "已从仓库创建并关联「${created.name}」", Toast.LENGTH_SHORT).show()
                    showLibraryPicker = false
                } else {
                    Toast.makeText(context, "创建失败，请检查锁定状态或数量上限", Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showLibraryPicker = false }
        )
    }
}

@Composable
internal fun SubPanelAddEntrySubPage(
    repository: MinusOneRepository,
    palette: PanelPalette,
    primaryText: Color,
    secondaryText: Color,
    itemBg: Color,
    itemBorderColor: Color,
    onAddEntry: (ComponentItem, String) -> Unit
) {
    val context = LocalContext.current
    val (pages, subPanels, subPanelLibrary) = repository.collectStateSlice {
        Triple(it.pages, it.subPanels, it.subPanelLibrary)
    }.value
    var showManageLibrary by remember { mutableStateOf(false) }

    fun createBlank() {
        val created = repository.createSubPanel("子面板")
        if (created != null) {
            onAddEntry(
                ComponentItem(
                    type = ComponentType.SUB_PANEL_ENTRY,
                    title = created.name,
                    subPanelId = created.id,
                    w = ComponentType.SUB_PANEL_ENTRY.defaultW,
                    h = ComponentType.SUB_PANEL_ENTRY.defaultH
                ),
                "已新建并添加子面板「${created.name}」"
            )
        } else {
            Toast.makeText(context, "编辑未解锁或已达子面板上限", Toast.LENGTH_SHORT).show()
        }
    }

    fun linkExisting(sp: SubPanelConfig) {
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

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FilledTonalButton(onClick = ::createBlank, modifier = Modifier.fillMaxWidth()) {
                Text("＋ 新建空白子面板并添加入口")
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("从子面板仓库选用（${subPanelLibrary.size}）", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                if (subPanelLibrary.isNotEmpty()) {
                    Text(
                        "管理仓库",
                        fontSize = 11.sp,
                        color = palette.accent,
                        modifier = Modifier.clickable { showManageLibrary = true }.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }
        }
        if (subPanelLibrary.isEmpty()) {
            item {
                Text("仓库暂无模板，可在子面板配置弹窗点击「存入子面板仓库」。", fontSize = 11.sp, color = secondaryText)
            }
        } else {
            items(subPanelLibrary, key = { "lib_${it.id}" }) { tpl ->
                Surface(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                        val created = repository.createSubPanelFromLibrary(tpl.id)
                        if (created != null) {
                            onAddEntry(
                                ComponentItem(
                                    type = ComponentType.SUB_PANEL_ENTRY,
                                    title = created.name,
                                    subPanelId = created.id,
                                    w = ComponentType.SUB_PANEL_ENTRY.defaultW,
                                    h = ComponentType.SUB_PANEL_ENTRY.defaultH
                                ),
                                "已从仓库添加子面板「${created.name}」"
                            )
                        } else {
                            Toast.makeText(context, "创建失败，请检查锁定状态或数量上限", Toast.LENGTH_SHORT).show()
                        }
                    },
                    color = itemBg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, itemBorderColor)
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tpl.name, color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("${tpl.pages.size} 页 · ${tpl.cardCount()} 个组件", color = secondaryText, fontSize = 11.sp)
                        }
                        Text("选用创建", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        if (subPanels.isNotEmpty()) {
            item {
                Text(
                    "连接到已有子面板（${subPanels.size}）",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.accent,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            items(subPanels, key = { "existing_${it.id}" }) { sp ->
                val pageCount = pages.count { it.subPanelId == sp.id }
                Surface(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { linkExisting(sp) },
                    color = itemBg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, itemBorderColor)
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(sp.name, color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("已有子面板 · $pageCount 页", color = secondaryText, fontSize = 11.sp)
                        }
                        Text("直接连接", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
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
