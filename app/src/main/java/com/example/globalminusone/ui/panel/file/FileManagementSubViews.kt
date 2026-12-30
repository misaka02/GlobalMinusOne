package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.FileBrowserBookmark
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.data.FileBrowserConfig
import com.example.globalminusone.data.FileBrowserRoot
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.copyTextSafely
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileChecksums
import com.example.globalminusone.system.file.FileManagerIo
import com.example.globalminusone.system.file.FileProperties
import com.example.globalminusone.system.file.FileRenameRemapper
import com.example.globalminusone.system.file.StorageVolumeInfo
import com.example.globalminusone.system.file.entry
import com.example.globalminusone.system.file.location
import com.example.globalminusone.system.readPrimaryClipTextSafely
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.shared.GmoDestructivePill
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import kotlinx.coroutines.CancellationException
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ColumnScope.FileManagementFormAndPropertiesPane(
    properties: FileProperties?,
    checksums: FileChecksums?,
    hashCompareInput: String,
    onHashCompareChange: (String) -> Unit,
    chosen: List<BrowserEntry>,
    initialEntry: BrowserEntry?,
    form: String?,
    input: String,
    onInputChange: (String) -> Unit,
    current: BrowserLocation?,
    busy: Boolean,
    palette: PanelPalette,
    manager: FileManagerIo,
    repository: MinusOneRepository,
    onFinishInput: () -> Unit,
    onClearForm: () -> Unit,
    onClearProperties: () -> Unit,
    onSetChecksums: (FileChecksums?) -> Unit,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit
) {
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        properties?.let { p ->
            FilePropertiesDetailsSection(
                properties = p,
                checksums = checksums,
                hashCompareInput = hashCompareInput,
                onHashCompareChange = onHashCompareChange,
                targetEntry = chosen.singleOrNull() ?: initialEntry,
                busy = busy,
                palette = palette,
                manager = manager,
                onClearProperties = onClearProperties,
                onSetChecksums = onSetChecksums,
                onSetNotice = onSetNotice,
                onRunTask = onRunTask
            )
        }
        form?.let { mode ->
            FileOperationFormSection(
                mode = mode,
                chosen = chosen,
                input = input,
                onInputChange = onInputChange,
                current = current,
                busy = busy,
                manager = manager,
                repository = repository,
                onFinishInput = onFinishInput,
                onClearForm = onClearForm,
                onSetNotice = onSetNotice,
                onRunTask = onRunTask
            )
        }
    }
}

@Composable
private fun FilePropertiesDetailsSection(
    properties: FileProperties,
    checksums: FileChecksums?,
    hashCompareInput: String,
    onHashCompareChange: (String) -> Unit,
    targetEntry: BrowserEntry?,
    busy: Boolean,
    palette: PanelPalette,
    manager: FileManagerIo,
    onClearProperties: () -> Unit,
    onSetChecksums: (FileChecksums?) -> Unit,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(properties.title, fontWeight = FontWeight.Bold)
        Text(formatFilePropertiesSummary(properties), fontSize = 12.sp)
        if (targetEntry != null && !targetEntry.isDirectory && checksums == null) {
            FileToolButton(onClick = {
                onRunTask(false) {
                    onSetChecksums(currentTaskIO {
                        manager.calculateChecksums(targetEntry) { bytes ->
                            currentTaskProgress("计算哈希 ${fileBytes(bytes)}")
                        }
                    })
                }
            }, enabled = !busy) { Text("计算校验和 (MD5 / SHA-1 / SHA-256 / CRC32)") }
        }
        checksums?.let { c ->
            FileChecksumsDetailsBlock(c, hashCompareInput, onHashCompareChange, palette, onSetNotice)
        }
        FileToolButton(onClick = onClearProperties) { Text("关闭属性") }
    }
}

private fun formatFilePropertiesSummary(properties: FileProperties): String {
    val dirHint = if (properties.type == "vnd.android.document/directory" || properties.type == "目录") {
        "（目录大小请使用分析）"
    } else ""
    val modified = properties.modified?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "未知"
    val permText = if (properties.writable) "已授写入（具体操作由提供方决定）" else "只读"
    return "类型：${properties.type}\n大小：${fileBytes(properties.size)}$dirHint\n修改时间：$modified\n权限：$permText\n位置：${properties.location}"
}

@Composable
private fun FileChecksumsDetailsBlock(
    checksums: FileChecksums,
    hashCompareInput: String,
    onHashCompareChange: (String) -> Unit,
    palette: PanelPalette,
    onSetNotice: (String?) -> Unit
) {
    val context = LocalContext.current
    val gmo = GmoTheme.colors
    val rows = listOf("MD5" to checksums.md5, "SHA-1" to checksums.sha1, "SHA-256" to checksums.sha256, "CRC32" to checksums.crc32)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GmoHairlineDivider(colors = gmo)
        Text("文件校验和（已扫描 ${fileBytes(checksums.byteCount)}）", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        rows.forEach { (algo, hex) ->
            ChecksumValueRow(algo, hex, palette) {
                onSetNotice(if (copyTextSafely(context, algo, hex)) "已复制 $algo" else "复制失败")
            }
        }
        ChecksumCompareField(checksums, hashCompareInput, onHashCompareChange, palette)
    }
}

@Composable
private fun ChecksumValueRow(algo: String, hex: String, palette: PanelPalette, onCopy: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(algo, fontSize = 10.sp, color = palette.textSecondary, fontWeight = FontWeight.Medium)
            Text(hex, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        FileToolButton(onClick = onCopy, height = 28.dp) { Text("复制", fontSize = 11.sp) }
    }
}

@Composable
private fun ChecksumCompareField(
    checksums: FileChecksums,
    hashCompareInput: String,
    onHashCompareChange: (String) -> Unit,
    palette: PanelPalette
) {
    val context = LocalContext.current
    val gmo = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.example.globalminusone.ui.shared.GmoTextField(
            value = hashCompareInput,
            onValueChange = onHashCompareChange,
            singleLine = true,
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            colors = gmo,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("粘贴哈希值进行比对", fontSize = 11.sp) },
            trailingIcon = {
                com.example.globalminusone.ui.shared.GmoTextButton(
                    contentColor = gmo.accentText,
                    onClick = {
                        val clipText = readPrimaryClipTextSafely(context).trim()
                        if (clipText.isNotEmpty()) onHashCompareChange(clipText)
                    }
                ) { Text("粘贴", fontSize = 11.sp) }
            }
        )
        if (hashCompareInput.isNotBlank()) {
            val matched = checksums.matchedAlgorithm(hashCompareInput)
            val label = if (matched != null) "✓ 校验一致（匹配 $matched）" else "✗ 与当前文件哈希不匹配"
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (matched != null) palette.accent else gmo.destructive
            )
        }
    }
}

@Composable
private fun FileOperationFormSection(
    mode: String,
    chosen: List<BrowserEntry>,
    input: String,
    onInputChange: (String) -> Unit,
    current: BrowserLocation?,
    busy: Boolean,
    manager: FileManagerIo,
    repository: MinusOneRepository,
    onFinishInput: () -> Unit,
    onClearForm: () -> Unit,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit
) {
    val gmo = GmoTheme.colors
    val submitForm: () -> Unit = {
        submitFileOperationForm(
            mode, chosen, input, current, busy, manager, repository,
            onFinishInput, onClearForm, onSetNotice, onRunTask
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(formatFormHeader(mode, chosen), fontWeight = FontWeight.Bold, color = gmo.textPrimary)
        if (mode == "delete") {
            Text("位置：${current?.title}\n目标（${chosen.size}项）：${chosen.joinToString("、") { it.name }}", fontSize = 12.sp, color = gmo.textPrimary)
            Text("包含目录内的所有内容，删除不可撤销。只处理以上已选项目。", fontSize = 12.sp, color = gmo.textSecondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FileToolButton(onClick = { onFinishInput(); onClearForm() }, enabled = !busy) { Text("取消") }
            if (mode == "delete") {
                GmoDestructivePill(label = "确认删除", enabled = !busy, onClick = submitForm, colors = gmo)
            } else {
                FileToolButton(onClick = submitForm, enabled = !busy && input.isNotBlank()) {
                    Text("确认")
                }
            }
        }
        if (mode != "delete") {
            com.example.globalminusone.ui.shared.GmoTextField(
                value = input,
                onValueChange = onInputChange,
                singleLine = true,
                label = { Text("名称") },
                shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                colors = gmo,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitForm() })
            )
        }
    }
}

private fun formatFormHeader(mode: String, chosen: List<BrowserEntry>): String = when (mode) {
    "new" -> "新建文件夹"
    "rename" -> "重命名 ${chosen.firstOrNull()?.name.orEmpty()}"
    else -> "删除 ${chosen.size} 项？"
}

private fun submitFileOperationForm(
    mode: String,
    chosen: List<BrowserEntry>,
    input: String,
    current: BrowserLocation?,
    busy: Boolean,
    manager: FileManagerIo,
    repository: MinusOneRepository,
    onFinishInput: () -> Unit,
    onClearForm: () -> Unit,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit
) {
    if (busy || (mode != "delete" && input.isBlank())) return
    val directory = current ?: return
    val work = chosen.toList()
    onFinishInput()
    onClearForm()
    onRunTask(true) {
        when (mode) {
            "new" -> {
                currentTaskIO { manager.createDirectory(directory, input) }
                onSetNotice("已创建文件夹")
            }
            "rename" -> {
                val old = work.singleOrNull()
                if (old == null) {
                    onSetNotice("请仅选择 1 个文件或目录后再重命名")
                    return@onRunTask
                }
                val renamed = currentTaskIO { manager.rename(old, directory, input) }
                repository.updateFileBrowserConfig { p ->
                    p.copy(
                        favorites = FileRenameRemapper.remapBookmarksAfterRename(p.favorites, old, renamed),
                        recent = FileRenameRemapper.remapBookmarksAfterRename(p.recent, old, renamed)
                    )
                }
                onSetNotice("已重命名")
            }
            else -> executeBatchFormDelete(work, directory, manager, onSetNotice)
        }
    }
}

@Suppress("TooGenericExceptionCaught")
private suspend fun FileManagementTaskSession.Task.executeBatchFormDelete(
    work: List<BrowserEntry>,
    directory: BrowserLocation,
    manager: FileManagerIo,
    onSetNotice: (String?) -> Unit
) {
    var complete = 0
    val failures = mutableListOf<String>()
    for (entry in work) {
        try {
            currentTaskProgress("删除 ${entry.name}")
            currentTaskIO { manager.delete(entry, directory) }
            complete++
        } catch (e: CancellationException) {
            checkCurrent()
            onSetNotice("已取消；已删除 $complete 项")
            throw e
        } catch (e: Exception) {
            failures += "${entry.name}：${e.message}"
        }
    }
    onSetNotice("已删除 $complete/${work.size} 项" + if (failures.isEmpty()) "" else "\n" + failures.joinToString("\n"))
}

@Composable
internal fun ColumnScope.FileManagementRecentAndFavoritesPane(
    config: FileBrowserConfig,
    busy: Boolean,
    onOpenEntry: (BrowserEntry) -> Unit,
    onRemoveFavorite: (FileBrowserBookmark) -> Unit,
    onRequestClearRecent: () -> Unit
) {
    val favoriteEntries = remember(config.favorites) {
        config.favorites.distinctBy { it.location().key }.map { it to it.entry() }
    }
    val recentEntries = remember(config.recent) {
        config.recent.distinctBy { it.location().key }.map { it to it.entry() }
    }
    var pendingRemoveFav by remember { mutableStateOf<FileBrowserBookmark?>(null) }
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) {
        item(key = "fav-header") { Text("收藏", fontWeight = FontWeight.Bold) }
        if (favoriteEntries.isEmpty()) item(key = "fav-empty") { Text("在管理中选择文件或目录后可收藏", fontSize = 12.sp) }
        items(favoriteEntries, key = { (_, entry) -> "fav:${entry.location.key}" }) { (b, entry) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    ManagementEntryRow(entry, enabled = !busy, onClick = { onOpenEntry(entry) })
                }
                IconButton(onClick = { pendingRemoveFav = b }, enabled = !busy) {
                    Icon(Icons.Close, "移除收藏 ${b.title}", Modifier.size(18.dp))
                }
            }
        }
        item(key = "recent-header") { Text("最近访问（最多30项）", fontWeight = FontWeight.Bold) }
        items(recentEntries, key = { (_, entry) -> "recent:${entry.location.key}" }) { (_, entry) ->
            ManagementEntryRow(entry, enabled = !busy, onClick = { onOpenEntry(entry) })
        }
        item(key = "clear-recent") {
            FileToolButton(onClick = onRequestClearRecent, enabled = !busy && recentEntries.isNotEmpty()) {
                Text("清空最近访问")
            }
        }
    }
    pendingRemoveFav?.let { target ->
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "移除收藏？",
                message = "确定要将「${target.title}」从收藏列表中移除吗？",
                confirmLabel = "确认移除",
                destructive = true,
                onConfirm = { onRemoveFavorite(target) }
            ),
            busy = busy,
            onDismiss = { pendingRemoveFav = null }
        )
    }
}

@Composable
internal fun ColumnScope.FileManagementVolumesAndRootsPane(
    volumes: List<StorageVolumeInfo>,
    roots: List<FileBrowserRoot>,
    busy: Boolean,
    onOpenShared: () -> Unit,
    onOpenRoot: (FileBrowserRoot) -> Unit
) {
    val distinctRoots = remember(roots) { roots.distinctBy { it.uri } }
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) {
        itemsIndexed(volumes, key = { idx, v -> "$idx:${v.title}:${v.removable}" }) { _, v ->
            val suffix = if (v.removable) "（SD/USB可移除存储）" else ""
            Text("${v.title}$suffix\n${storageCapacityText(v)}", Modifier.padding(6.dp), fontSize = 12.sp)
        }
        item(key = "shared-storage") { FileToolButton(onClick = onOpenShared) { Text("手机共享存储") } }
        items(distinctRoots, key = { it.uri }) { root ->
            Text(
                root.title,
                Modifier.fillMaxWidth().clickable { if (!busy) onOpenRoot(root) }.padding(12.dp)
            )
        }
        item(key = "sd-hint") {
            Text("SD卡/USB请通过系统目录选择器添加根或所需子目录。系统禁止选择的根无法越权访问。", fontSize = 12.sp)
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun ManagementEntryRow(
    entry: BrowserEntry,
    enabled: Boolean = true,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onMenu: (() -> Unit)? = null
) {
    val palette = opaqueFilePalette(LocalPanelPalette.current)
    val rowBg = if (selectionMode && selected) palette.accent.copy(alpha = .1f) else Color.Transparent
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .background(rowBg)
                .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                if (selectionMode) com.example.globalminusone.ui.shared.GmoCheckbox(selected, { onClick() }, enabled = enabled)
                else FileWorkspaceEntryGlyph(entry)
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    entry.name,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = palette.textPrimary,
                    fontWeight = if (entry.isDirectory) FontWeight.Medium else FontWeight.Normal
                )
                Text(
                    formatManagementEntrySubtitle(entry),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = palette.textSecondary
                )
            }
            if (!selectionMode && onMenu != null) {
                IconButton(onClick = onMenu, enabled = enabled, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.MoreVert, "${entry.name} 的操作", Modifier.size(18.dp), tint = palette.textSecondary)
                }
            }
        }
        GmoHairlineDivider(Modifier.padding(start = 48.dp))
    }
}

private fun formatManagementEntrySubtitle(entry: BrowserEntry): String {
    if (entry.blockedReason != null) return entry.blockedReason
    val sizeOrDir = if (entry.isDirectory) "文件夹" else fileBytes(entry.size)
    val modified = entry.modified?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) }
    return listOfNotNull(sizeOrDir, modified).joinToString(" · ")
}
