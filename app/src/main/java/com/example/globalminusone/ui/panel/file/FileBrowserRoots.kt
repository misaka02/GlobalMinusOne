package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.FileBrowserConfig
import com.example.globalminusone.data.FileBrowserRoot
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileBrowserIo
import com.example.globalminusone.system.file.FileManagerIo
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.system.file.RootFileIo
import com.example.globalminusone.system.file.StorageVolumeInfo
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.UserRootSession
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.shared.GmoButtonTone
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoTonalButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class QuickDirTile(
    val title: String,
    val sub: String,
    val folder: String,
    val icon: ImageVector,
    val tint: Color,
    val wildcard: String = ""
)

private val COMMON_FOLDER_TILES = listOf(
    QuickDirTile("下载目录", "Download", "Download", Icons.Folder, Color(0xFF3B82F6)),
    QuickDirTile("相机相册", "DCIM", "DCIM", Icons.Image, Color(0xFF9B67CA)),
    QuickDirTile("图片截图", "Pictures", "Pictures", Icons.Image, Color(0xFFEC4899)),
    QuickDirTile("文档资料", "Documents", "Documents", Icons.EditNote, Color(0xFF5C7CFA)),
    QuickDirTile("影音媒体", "Movies", "Movies", Icons.PlayArrow, Color(0xFF0EA5E9)),
    QuickDirTile("安装包", "*.apk", "Download", Icons.Apps, Color(0xFF34A853), "*.apk,*.aab")
)

@Composable
internal fun FileBrowserRoots(
    config: FileBrowserConfig,
    io: FileBrowserIo,
    readableRoots: Set<String>,
    checkingRoots: Boolean,
    onOpen: (FileBrowserRoot) -> Unit,
    onOpenShared: () -> Unit,
    onOpenRoot: (BrowserLocation) -> Unit,
    onOpenQuickFolder: (folderName: String, label: String, wildcard: String) -> Unit,
    onOpenStorageAnalyzer: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenRecent: () -> Unit,
    onAuthorizeShared: () -> Unit,
    onAdd: () -> Unit,
    onReauthorize: (FileBrowserRoot) -> Unit,
    onRemove: (FileBrowserRoot) -> Unit
) {
    val context = LocalContext.current
    val gmo = GmoTheme.colors
    val manager = remember(context, io) { FileManagerIo(context, io) }
    var volumes by remember { mutableStateOf<List<StorageVolumeInfo>>(emptyList()) }
    LaunchedEffect(Unit) { volumes = manager.volumes() }
    val primaryVolume = remember(volumes) { volumes.firstOrNull { !it.removable } }
    val removableVolumes = remember(volumes) { volumes.filter { it.removable }.withIndex().toList() }
    val distinctRoots = remember(config.roots) { config.roots.distinctBy { it.uri } }
    val hasSharedAccess = io.hasAllFilesAccess()

    val rootsScroll = rememberLazyListState()
    LazyColumn(
        state = rootsScroll,
        modifier = Modifier
            .fillMaxSize()
            .ownPanelScrollGestures(
                true,
                canScrollVertically = { dy ->
                    fileListCanScroll(dy, rootsScroll.canScrollBackward, rootsScroll.canScrollForward)
                }
            ),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "storage-dashboard-card") {
            StorageDashboardCard(
                primaryVolume = primaryVolume,
                hasSharedAccess = hasSharedAccess,
                onOpenShared = onOpenShared,
                onAuthorizeShared = onAuthorizeShared,
                onOpenStorageAnalyzer = onOpenStorageAnalyzer
            )
        }
        item(key = "quick-nav-strip") {
            QuickNavStrip(
                favoritesCount = config.favorites.size,
                recentCount = config.recent.size,
                onOpenFavorites = onOpenFavorites,
                onOpenRecent = onOpenRecent,
                onAddReadOnly = onAdd,
                onAddWritable = { PanelFileBrowser.requestWritableDirectory(context) }
            )
        }
        item(key = "common-folders-grid") {
            CommonFoldersQuickGrid(onOpenQuickFolder = onOpenQuickFolder)
        }
        items(removableVolumes, key = { "vol-${it.index}-${it.value.title}" }) { (_, volume) ->
            RemovableVolumeCard(volume)
        }
        item(key = "bookmarks-header") {
            Text(
                "已授权目录书签 (${config.roots.size})",
                Modifier.padding(start = 4.dp, top = 2.dp),
                style = GmoTypography.sectionCaption,
                color = gmo.textSecondary
            )
        }
        if (config.roots.isEmpty()) {
            item(key = "bookmarks-empty") {
                Surface(
                    shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                    color = gmo.surfaceCard,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "尚未添加单独的 SAF 书签目录；可点上方「添加目录」固定常用工作文件夹。",
                        Modifier.padding(12.dp),
                        fontSize = 11.5.sp,
                        color = gmo.textSecondary
                    )
                }
            }
        }
        items(distinctRoots, key = { it.uri }) { root ->
            AuthorizedRootBookmarkCard(
                root = root,
                io = io,
                manager = manager,
                isReadable = root.uri in readableRoots,
                checkingRoots = checkingRoots,
                onOpen = { onOpen(root) },
                onUpgradeWritable = { PanelFileBrowser.requestWritableDirectory(context, root.uri) },
                onReauthorize = { onReauthorize(root) },
                onRemove = { onRemove(root) }
            )
        }
        item(key = "root-fs-card") {
            RootFilesystemAccessCard(onOpenRoot = onOpenRoot)
        }
    }
}

@Composable
private fun StorageDashboardCard(
    primaryVolume: StorageVolumeInfo?,
    hasSharedAccess: Boolean,
    onOpenShared: () -> Unit,
    onAuthorizeShared: () -> Unit,
    onOpenStorageAnalyzer: () -> Unit
) {
    val gmo = GmoTheme.colors
    val usedFraction = remember(primaryVolume) {
        val total = primaryVolume?.total ?: 0L
        val avail = primaryVolume?.available ?: 0L
        if (total > 0L) ((total - avail).coerceAtLeast(0L).toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
    }
    val primaryAction = if (hasSharedAccess) onOpenShared else onAuthorizeShared
    Surface(
        onClick = primaryAction,
        shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StorageDashboardHeaderRow(primaryVolume, hasSharedAccess)
            if (usedFraction != null) {
                StorageUsageProgressBar(
                    usedFraction = usedFraction,
                    totalBytes = primaryVolume?.total ?: 0L,
                    availBytes = primaryVolume?.available ?: 0L
                )
            }
            StorageDashboardActionsRow(hasSharedAccess, primaryAction, onOpenStorageAnalyzer)
        }
    }
}

@Composable
private fun StorageDashboardHeaderRow(primaryVolume: StorageVolumeInfo?, hasSharedAccess: Boolean) {
    val gmo = GmoTheme.colors
    val subtitle = primaryVolume?.let { storageCapacityText(it) }
        ?: if (hasSharedAccess) "可读写共享存储文件与目录" else "授权后可一键直达下载、相册与存储清理"
    val badgeBg = if (hasSharedAccess) Color(0xFF34A853).copy(alpha = 0.16f) else gmo.accentSoft
    val badgeFg = if (hasSharedAccess) Color(0xFF2E944B) else gmo.accentText
    val badgeText = if (hasSharedAccess) "已授权" else "待授权"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(38.dp).background(gmo.accentSoft, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Storage, null, Modifier.size(22.dp), tint = gmo.accent)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("手机内部存储", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = gmo.textPrimary)
                Surface(shape = RoundedCornerShape(6.dp), color = badgeBg) {
                    Text(badgeText, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = badgeFg, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
            Text(subtitle, fontSize = 11.sp, color = gmo.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun StorageUsageProgressBar(usedFraction: Float, totalBytes: Long, availBytes: Long) {
    val gmo = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        LinearProgressIndicator(
            progress = { usedFraction },
            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
            color = if (usedFraction > 0.88f) gmo.destructive else gmo.accent,
            trackColor = gmo.surfaceTrack
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "已用 ${(usedFraction * 100).toInt()}% (${formatFileSize((totalBytes - availBytes).coerceAtLeast(0L))})",
                style = GmoTypography.numericValueCompact,
                fontWeight = FontWeight.Normal,
                color = gmo.textSecondary
            )
            Text(
                "可用 ${formatFileSize(availBytes)}",
                style = GmoTypography.numericValueCompact,
                color = gmo.accentText
            )
        }
    }
}

@Composable
private fun StorageDashboardActionsRow(
    hasSharedAccess: Boolean,
    onPrimaryAction: () -> Unit,
    onOpenStorageAnalyzer: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GmoTonalButton(
            onClick = onPrimaryAction,
            tone = GmoButtonTone.PRIMARY,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Icon(Icons.Folder, null, Modifier.size(16.dp))
            Text(if (hasSharedAccess) "浏览全部文件" else "授权手机存储", fontSize = 12.sp, maxLines = 1)
        }
        GmoTonalButton(
            onClick = onOpenStorageAnalyzer,
            tone = GmoButtonTone.NEUTRAL,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Icon(Icons.Search, null, Modifier.size(15.dp))
            Text("存储分析清理", fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
private fun QuickNavStrip(
    favoritesCount: Int,
    recentCount: Int,
    onOpenFavorites: () -> Unit,
    onOpenRecent: () -> Unit,
    onAddReadOnly: () -> Unit,
    onAddWritable: () -> Unit
) {
    val gmo = GmoTheme.colors
    var addLocationMenuExpanded by remember { mutableStateOf(false) }
    var accessInfoExpanded by remember { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            QuickStripChip("收藏 ($favoritesCount)", Icons.Checklist, Modifier.weight(1f), onOpenFavorites)
            QuickStripChip("最近 ($recentCount)", Icons.History, Modifier.weight(1f), onOpenRecent)
            Box(Modifier.weight(1f)) {
                Surface(
                    onClick = { addLocationMenuExpanded = true },
                    shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                    color = gmo.accentSoft,
                    modifier = Modifier.fillMaxWidth().height(38.dp)
                ) {
                    Row(
                        Modifier.fillMaxSize().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Add, null, Modifier.size(16.dp), tint = gmo.accent)
                        Spacer(Modifier.width(3.dp))
                        Text(
                            "添加目录",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = gmo.accentText,
                            maxLines = 1
                        )
                    }
                }
                DropdownMenu(addLocationMenuExpanded, { addLocationMenuExpanded = false }) {
                    com.example.globalminusone.ui.Android12WindowKeyGuard()
                    DropdownMenuItem(
                        text = { Text("添加可读写目录 (推荐)") },
                        onClick = { addLocationMenuExpanded = false; onAddWritable() }
                    )
                    DropdownMenuItem(
                        text = { Text("添加只读目录") },
                        onClick = { addLocationMenuExpanded = false; onAddReadOnly() }
                    )
                    DropdownMenuItem(
                        text = { Text("访问权限说明") },
                        onClick = { addLocationMenuExpanded = false; accessInfoExpanded = !accessInfoExpanded }
                    )
                }
            }
        }
        if (accessInfoExpanded) {
            Text(
                "SAF 目录授权可持续使用；仅访问您指定的目录及子目录，系统受保护的 Android/data 不会越权读取。",
                modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp),
                style = GmoTypography.hint,
                color = gmo.textSecondary
            )
        }
    }
}

@Composable
private fun QuickStripChip(
    label: String,
    icon: ImageVector,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = modifier.height(38.dp)
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, null, Modifier.size(15.dp), tint = gmo.accent)
            Spacer(Modifier.width(4.dp))
            Text(label, fontSize = 11.5.sp, color = gmo.textPrimary, maxLines = 1)
        }
    }
}

@Composable
private fun CommonFoldersQuickGrid(
    onOpenQuickFolder: (folderName: String, label: String, wildcard: String) -> Unit
) {
    val gmo = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "快捷目录直达",
            modifier = Modifier.padding(horizontal = 4.dp),
            style = GmoTypography.sectionCaption,
            color = gmo.textSecondary
        )
        COMMON_FOLDER_TILES.chunked(3).forEach { rowTiles ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowTiles.forEach { tile ->
                    Surface(
                        onClick = { onOpenQuickFolder(tile.folder, tile.title, tile.wildcard) },
                        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                        color = gmo.surfaceCard,
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .background(tile.tint.copy(alpha = 0.15f), RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(tile.icon, null, Modifier.size(16.dp), tint = tile.tint)
                            }
                            Spacer(Modifier.width(6.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    tile.title,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = gmo.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    tile.sub,
                                    fontSize = 9.5.sp,
                                    color = gmo.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemovableVolumeCard(volume: StorageVolumeInfo) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Storage, null, tint = gmo.accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column {
                Text("${volume.title} · 外置存储", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = gmo.textPrimary)
                Text(storageCapacityText(volume), fontSize = 11.sp, color = gmo.textSecondary)
            }
        }
    }
}

@Composable
private fun AuthorizedRootBookmarkCard(
    root: FileBrowserRoot,
    io: FileBrowserIo,
    manager: FileManagerIo,
    isReadable: Boolean,
    checkingRoots: Boolean,
    onOpen: () -> Unit,
    onUpgradeWritable: () -> Unit,
    onReauthorize: () -> Unit,
    onRemove: () -> Unit
) {
    val gmo = GmoTheme.colors
    var rootMenuExpanded by remember(root.uri) { mutableStateOf(false) }
    val isWritable by produceState(false, root.uri, isReadable, checkingRoots) {
        value = isReadable && withContext(Dispatchers.IO) {
            runCatchingCancellable { manager.canWrite(io.rootLocation(root)) }.getOrDefault(false)
        }
    }
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onOpen).padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(32.dp).background(Color(0xFFE0A82E).copy(alpha = 0.16f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Folder, null, tint = Color(0xFFE0A82E), modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(root.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, color = gmo.textPrimary)
                Text(
                    when {
                        checkingRoots -> "正在校验访问权限…"
                        isReadable -> if (isWritable) "可读写 · 已持久化授权" else "只读 · 已持久化授权"
                        else -> "授权已失效，点击菜单重新授权"
                    },
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (checkingRoots || isReadable) gmo.textSecondary else gmo.destructive
                )
            }
            AuthorizedRootBookmarkMenu(
                root = root,
                expanded = rootMenuExpanded,
                onExpandedChange = { rootMenuExpanded = it },
                onUpgradeWritable = onUpgradeWritable,
                onReauthorize = onReauthorize,
                onRemove = onRemove
            )
        }
    }
}

@Composable
private fun AuthorizedRootBookmarkMenu(
    root: FileBrowserRoot,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onUpgradeWritable: () -> Unit,
    onReauthorize: () -> Unit,
    onRemove: () -> Unit
) {
    val gmo = GmoTheme.colors
    var confirmRemoveRoot by remember(root.uri) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { onExpandedChange(true) }, modifier = Modifier.size(38.dp)) {
            Icon(Icons.MoreVert, "${root.title}的位置操作", Modifier.size(18.dp), tint = gmo.textSecondary)
        }
        DropdownMenu(expanded, { onExpandedChange(false) }) {
            com.example.globalminusone.ui.Android12WindowKeyGuard()
            DropdownMenuItem(
                text = { Text("升级为可读写授权") },
                onClick = { onExpandedChange(false); onUpgradeWritable() }
            )
            DropdownMenuItem(
                text = { Text("重新授权只读") },
                onClick = { onExpandedChange(false); onReauthorize() }
            )
            DropdownMenuItem(
                text = { Text("移除目录书签", color = gmo.destructive) },
                onClick = { onExpandedChange(false); confirmRemoveRoot = true }
            )
        }
    }
    if (confirmRemoveRoot) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "移除目录书签？",
                message = "确定要移除已授权目录书签「${root.title}」吗？（不会删除目录内文件）",
                confirmLabel = "确认移除",
                destructive = true,
                onConfirm = onRemove
            ),
            onDismiss = { confirmRemoveRoot = false }
        )
    }
}

@Composable
private fun RootFilesystemAccessCard(onOpenRoot: (BrowserLocation) -> Unit) {
    val gmo = GmoTheme.colors
    val rootState by UserRootSession.status.collectAsState()
    val rootScope = rememberCoroutineScope()
    var requestingRoot by remember { mutableStateOf(false) }
    var rootReason by remember { mutableStateOf<String?>(null) }
    var rootSectionExpanded by remember { mutableStateOf(false) }
    val statusBadge = when {
        rootState == RootStatus.Granted -> "已连接"
        rootSectionExpanded -> "收起"
        else -> "展开"
    }
    val statusColor = if (rootState == RootStatus.Granted) gmo.accentText else gmo.textSecondary
    val triggerRootAuth: () -> Unit = {
        if (rootState == RootStatus.Granted) {
            onOpenRoot(RootFileIo.location("/"))
        } else {
            requestingRoot = true
            rootScope.launch {
                try {
                    val result = UserRootSession.requestAuthorization()
                    rootReason = result.reason
                    if (result.succeeded) onOpenRoot(RootFileIo.location("/"))
                } finally {
                    requestingRoot = false
                }
            }
        }
    }
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 38.dp).clickable { rootSectionExpanded = !rootSectionExpanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Tune, null, Modifier.size(17.dp), tint = gmo.textSecondary)
                Spacer(Modifier.width(8.dp))
                Text("Root 文件系统 (/)", Modifier.weight(1f), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = gmo.textPrimary)
                Text(statusBadge, fontSize = 11.sp, color = statusColor)
            }
            if (rootSectionExpanded) {
                RootFilesystemAccessBody(rootState, requestingRoot, rootReason, triggerRootAuth)
            }
        }
    }
}

@Composable
private fun RootFilesystemAccessBody(
    rootState: RootStatus,
    requestingRoot: Boolean,
    rootReason: String?,
    onAction: () -> Unit
) {
    val gmo = GmoTheme.colors
    val actionLabel = when {
        requestingRoot -> "等待 Root 授权…"
        rootState == RootStatus.Granted -> "进入根目录 /"
        else -> "请求授权并打开 /"
    }
    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(rootStatusDescription(rootState), fontSize = 11.5.sp, color = gmo.textSecondary)
        Text("仅只读浏览系统分区；不会自动挂载只读系统分区为可写。", fontSize = 11.sp, color = gmo.textMuted)
        GmoTonalButton(
            onClick = onAction,
            enabled = !requestingRoot,
            tone = GmoButtonTone.NEUTRAL,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        ) { Text(actionLabel, fontSize = 12.sp) }
        rootReason?.let { Text(it, fontSize = 11.sp, color = gmo.destructive) }
    }
}

private fun rootStatusDescription(status: RootStatus): String = when (status) {
    RootStatus.NotRequested -> "状态：尚未请求授权"
    RootStatus.Granted -> "状态：已获授权 · 本次会话有效"
    RootStatus.Unavailable -> "状态：当前设备未提供 Root 权限"
    RootStatus.Denied -> "状态：未获授权，可手动重试"
    RootStatus.TimedOut -> "状态：授权超时，可手动重试"
    RootStatus.Error -> "状态：连接失败，可手动重试"
}
