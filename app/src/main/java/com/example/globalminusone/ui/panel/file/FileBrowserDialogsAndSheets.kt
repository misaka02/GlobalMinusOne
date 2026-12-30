package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.FileBrowserConfig
import com.example.globalminusone.data.FileBrowserSortOrder
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileCategory
import com.example.globalminusone.system.file.RootFileIo
import com.example.globalminusone.system.file.supportsTextEditing
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.RootWritePolicy
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.shared.GmoDestructivePill
import java.util.Locale

internal data class FileBrowserSheetContext(
    val sheetKind: String?,
    val contextEntry: BrowserEntry?,
    val location: BrowserLocation?,
    val currentWritable: Boolean,
    val otherSide: String,
    val config: FileBrowserConfig,
    val categoryFilter: FileCategory,
    val selectedFileKeys: Set<String>,
    val selectedRecords: Map<String, BrowserEntry>,
    val shownEntries: List<BrowserEntry>,
    val hasAllFilesAccess: Boolean,
    val rootSessionStatus: RootStatus
)

internal data class FileBrowserSheetCallbacks(
    val onDismissSheet: () -> Unit,
    val onChangeNavigation: (String) -> Unit,
    val onOpenPathInput: () -> Unit,
    val onBookmarkEntries: (List<BrowserEntry>) -> Unit,
    val onOpenManager: (String?) -> Unit,
    val onUpdateSortOrder: (FileBrowserSortOrder) -> Unit,
    val onSelectCategory: (FileCategory) -> Unit,
    val onUpdateSelection: (FileWorkspaceSelection) -> Unit,
    val onExitSelection: () -> Unit,
    val onPerformEntryAction: (BrowserEntry, String) -> Unit,
    val onOpenEntry: (BrowserEntry) -> Unit,
    val onStartQuickFilter: () -> Unit,
    val onStartSelection: () -> Unit,
    val onOpenSubSheet: (String) -> Unit,
    val onToggleHidden: () -> Unit,
    val onRefresh: () -> Unit,
    val onOpenStorageAnalyzer: () -> Unit,
    val onRequestRootWorkspace: (String) -> Unit,
    val onRequestRootScope: (BrowserLocation) -> Unit
)

internal fun fileBrowserSheetTitle(sheetKind: String?, contextEntry: BrowserEntry?, selectedCount: Int): String =
    when (sheetKind) {
        "places" -> "位置与书签"
        "new" -> "新建"
        "sort" -> "排序"
        "type" -> "文件类型"
        "selection" -> "所选 $selectedCount 项"
        "context" -> contextEntry?.name ?: "文件操作"
        else -> "文件工具"
    }

internal fun buildFileBrowserSheetActions(
    ctx: FileBrowserSheetContext,
    cb: FileBrowserSheetCallbacks
): List<FileWorkspaceAction> {
    fun action(
        title: String,
        icon: ImageVector,
        enabled: Boolean = true,
        destructive: Boolean = false,
        run: () -> Unit
    ) = FileWorkspaceAction(title, icon, enabled, destructive) {
        cb.onDismissSheet()
        run()
    }
    return when (ctx.sheetKind) {
        "places" -> buildPlacesSheetActions(ctx, cb, ::action)
        "new" -> listOf(
            action("新建文件夹", Icons.Folder, ctx.currentWritable) { cb.onOpenManager("new") },
            action("新建文本", Icons.EditNote, ctx.currentWritable) { cb.onOpenManager("newtext") }
        )
        "sort" -> FileBrowserSortOrder.entries.map { order ->
            action((if (ctx.config.sortOrder == order) "✓ " else "") + order.label, Icons.Checklist) {
                cb.onUpdateSortOrder(order)
            }
        }
        "type" -> FileCategory.entries.map { category ->
            action((if (ctx.categoryFilter == category) "✓ " else "") + category.label, Icons.GridView) {
                cb.onSelectCategory(category)
            }
        }
        "selection" -> buildSelectionSheetActions(ctx, cb, ::action)
        "context" -> buildContextSheetActions(ctx, cb, ::action)
        else -> buildToolsSheetActions(ctx, cb, ::action)
    }
}

private typealias SheetActionBuilder = (
    title: String,
    icon: ImageVector,
    enabled: Boolean,
    destructive: Boolean,
    run: () -> Unit
) -> FileWorkspaceAction

private fun buildPlacesSheetActions(
    ctx: FileBrowserSheetContext,
    cb: FileBrowserSheetCallbacks,
    action: SheetActionBuilder
): List<FileWorkspaceAction> = listOf(
    action("当前目录", Icons.Folder, ctx.location != null, false) { cb.onChangeNavigation("目录") },
    action("常用位置", Icons.Storage, true, false) { cb.onChangeNavigation("常用") },
    action("最近访问", Icons.History, true, false) { cb.onChangeNavigation("最近") },
    action("收藏", Icons.Checklist, true, false) { cb.onChangeNavigation("收藏") },
    action("输入路径", Icons.Edit, true, false) { cb.onOpenPathInput() },
    action("收藏当前目录", Icons.Add, ctx.location != null, false) {
        ctx.location?.let {
            cb.onBookmarkEntries(listOf(BrowserEntry(it, it.title, true, "vnd.android.document/directory", null, null)))
        }
    }
)

private fun buildSelectionSheetActions(
    ctx: FileBrowserSheetContext,
    cb: FileBrowserSheetCallbacks,
    action: SheetActionBuilder
): List<FileWorkspaceAction> {
    val hasExt = ctx.selectedRecords.values.any { !it.isDirectory && '.' in it.name }
    return listOf(
        action("按同后缀全选", Icons.FilterList, hasExt, false) {
            val exts = ctx.selectedRecords.values
                .filter { !it.isDirectory && '.' in it.name }
                .map { it.name.substringAfterLast('.').lowercase(Locale.ROOT) }
                .toSet()
            if (exts.isNotEmpty()) {
                val matched = ctx.shownEntries.filter {
                    it.blockedReason == null && !it.isDirectory &&
                        it.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in exts
                }
                cb.onUpdateSelection(FileWorkspaceSelection(ctx.selectedRecords + matched.associateBy { it.location.key }))
            }
        },
        action("收藏所选", Icons.Checklist, ctx.selectedFileKeys.isNotEmpty(), false) {
            cb.onBookmarkEntries(ctx.selectedRecords.values.toList())
        },
        action("属性", Icons.Settings, ctx.selectedFileKeys.size == 1, false) {
            ctx.selectedRecords.values.singleOrNull()?.let { cb.onPerformEntryAction(it, "properties") }
        },
        action("退出多选", Icons.Close, true, false) { cb.onExitSelection() }
    )
}

private fun buildContextSheetActions(
    ctx: FileBrowserSheetContext,
    cb: FileBrowserSheetCallbacks,
    action: SheetActionBuilder
): List<FileWorkspaceAction> {
    val entry = ctx.contextEntry ?: return emptyList()
    val writable = ctx.currentWritable && entry.blockedReason == null
    val copyable = entry.blockedReason == null &&
        (!entry.location.rootAccess || (!entry.isDirectory && RootWritePolicy.canManage(RootFileIo.path(entry.location))))
    return buildList {
        add(action(if (entry.isDirectory) "打开文件夹" else "预览", Icons.Folder, true, false) { cb.onOpenEntry(entry) })
        if (supportsTextEditing(entry)) {
            add(action("编辑文本", Icons.EditNote, true, false) { cb.onPerformEntryAction(entry, "edit") })
        }
        add(action("选择", Icons.Checklist, true, false) { cb.onPerformEntryAction(entry, "select") })
        add(action("复制到${ctx.otherSide}", Icons.ContentCopy, copyable, false) { cb.onPerformEntryAction(entry, "copy") })
        add(action("移动到${ctx.otherSide}", Icons.SwapHoriz, writable, false) { cb.onPerformEntryAction(entry, "move") })
        add(action("重命名", Icons.Edit, writable, false) { cb.onPerformEntryAction(entry, "rename") })
        add(action("删除", Icons.Delete, writable, true) { cb.onPerformEntryAction(entry, "delete") })
        add(action("收藏", Icons.Checklist, true, false) { cb.onPerformEntryAction(entry, "favorite") })
        if (!entry.isDirectory) {
            add(action("校验和 (MD5/SHA256)", Icons.Fingerprint, true, false) { cb.onPerformEntryAction(entry, "checksum") })
        }
        add(action("属性", Icons.Settings, true, false) { cb.onPerformEntryAction(entry, "properties") })
    }
}

private fun buildToolsSheetActions(
    ctx: FileBrowserSheetContext,
    cb: FileBrowserSheetCallbacks,
    action: SheetActionBuilder
): List<FileWorkspaceAction> = buildList {
    add(action("即时过滤 (*.ext)", Icons.FilterList, ctx.location != null, false) { cb.onStartQuickFilter() })
    add(action("多选", Icons.Checklist, ctx.location != null, false) { cb.onStartSelection() })
    add(action("排序", Icons.Checklist, true, false) { cb.onOpenSubSheet("sort") })
    add(action("类型筛选", Icons.GridView, ctx.location != null, false) { cb.onOpenSubSheet("type") })
    add(action(if (ctx.config.showHidden) "隐藏文件：开" else "隐藏文件：关", Icons.Tune, true, false) { cb.onToggleHidden() })
    add(action("刷新", Icons.Refresh, ctx.location != null, false) { cb.onRefresh() })
    val canAnalyze = ctx.location != null || ctx.hasAllFilesAccess || ctx.config.roots.isNotEmpty()
    add(action("存储分析与清理", Icons.Storage, canAnalyze, false) { cb.onOpenStorageAnalyzer() })
    if (ctx.rootSessionStatus == RootStatus.Granted) {
        add(action("Root工作目录", Icons.Folder, true, false) {
            cb.onRequestRootWorkspace("/data/local/GMO-Root-" + java.util.UUID.randomUUID().toString().replace("-", ""))
        })
    }
    val loc = ctx.location
    if (ctx.sheetKind == "tools" && loc?.rootAccess == true && !ctx.currentWritable &&
        runCatchingCancellable { RootWritePolicy.requireSafeDirectory(RootFileIo.path(loc)) }.isSuccess
    ) {
        add(action("管理当前目录", Icons.Settings, true, false) { cb.onRequestRootScope(loc) })
    }
}

@Composable
internal fun FileBrowserNoticeBanner(
    message: String?,
    error: String?,
    suppressSuccessNotice: Boolean,
    compact: Boolean,
    location: BrowserLocation?,
    onDismissMessage: () -> Unit,
    onRecoverError: () -> Unit,
    onDismissError: () -> Unit
) {
    val shownMessage = message?.takeUnless { notice ->
        suppressSuccessNotice &&
            (notice.startsWith("已添加") || notice.startsWith("已保存") || notice == "已授权手机共享存储")
    }
    Column(Modifier.fillMaxWidth()) {
        if (shownMessage != null) {
            FileBrowserInfoNoticeRow(shownMessage, compact, onDismissMessage)
        }
        if (error != null) {
            FileBrowserErrorNoticeRow(error, location?.rootAccess == true, onRecoverError, onDismissError)
        }
    }
}

@Composable
private fun FileBrowserInfoNoticeRow(notice: String, compact: Boolean, onDismiss: () -> Unit) {
    val gmo = GmoTheme.colors
    Row(
        Modifier.fillMaxWidth().background(gmo.surfaceCard).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            notice,
            Modifier.weight(1f),
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            color = gmo.textPrimary
        )
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Close, "关闭提示", Modifier.size(18.dp), tint = gmo.textSecondary)
        }
    }
}

@Composable
private fun FileBrowserErrorNoticeRow(
    notice: String,
    isRootAccess: Boolean,
    onRecover: () -> Unit,
    onDismiss: () -> Unit
) {
    val gmo = GmoTheme.colors
    Row(
        Modifier.fillMaxWidth().background(gmo.destructiveSoft).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            notice,
            Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            color = gmo.destructive
        )
        IconButton(onClick = onRecover, modifier = Modifier.size(40.dp)) {
            Icon(
                if (isRootAccess) Icons.ArrowBack else Icons.Storage,
                if (isRootAccess) "返回Root入口" else "重新授权目录",
                Modifier.size(18.dp),
                tint = gmo.destructive
            )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Close, "关闭目录错误", Modifier.size(18.dp), tint = gmo.destructive)
        }
    }
}

@Composable
internal fun FileBrowserRootScopeBanner(
    rootWorkspaceTarget: String?,
    rootScopeTarget: BrowserLocation?,
    busy: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    val gmo = GmoTheme.colors
    Column(Modifier.heightIn(max = 160.dp).background(gmo.surfaceCard).verticalScroll(rememberScrollState()).padding(8.dp)) {
        Text(
            if (rootWorkspaceTarget != null) "创建并启用 Root 工作目录：$rootWorkspaceTarget。授权仅在本次会话有效。"
            else "允许本次 Root 会话管理 ${rootScopeTarget?.path} 及其子目录？",
            fontSize = 11.sp,
            color = gmo.textPrimary
        )
        Row {
            TextButton(onClick = onCancel, enabled = !busy) { Text("取消", color = gmo.textSecondary) }
            TextButton(onClick = onConfirm, enabled = !busy) { Text("确认此范围", color = gmo.accentText) }
        }
    }
}

@Composable
internal fun FileBrowserPendingDeleteDialog(
    plan: FileDeletionPlan,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val gmo = GmoTheme.colors
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除 ${plan.targets.size} 项？") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("此操作不可撤销。确认期间已锁定以下项目：", color = gmo.textSecondary)
                plan.targets.forEach { Text("${fileWorkspacePath(it.parent).trimEnd('/')}/${it.entry.name}", color = gmo.textPrimary) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = gmo.textSecondary) } },
        confirmButton = {
            GmoDestructivePill(label = "确认删除", enabled = !busy, onClick = onConfirm, colors = gmo)
        }
    )
}

@Composable
internal fun FileBrowserPathInputDialog(
    pathInput: String,
    pathInputError: String?,
    pathInputBusy: Boolean,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit
) {
    val gmo = GmoTheme.colors
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("输入路径") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                com.example.globalminusone.ui.shared.GmoTextField(
                    value = pathInput,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !pathInputBusy,
                    shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                    colors = gmo,
                    label = { Text("目录路径") },
                    isError = pathInputError != null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onSubmit() })
                )
                pathInputError?.let { Text(it, color = gmo.destructive, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = onSubmit, enabled = !pathInputBusy) {
                Text(if (pathInputBusy) "读取中…" else "前往", color = gmo.accentText)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = gmo.textSecondary) } }
    )
}
