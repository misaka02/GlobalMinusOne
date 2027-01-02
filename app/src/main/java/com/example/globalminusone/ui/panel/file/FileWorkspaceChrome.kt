package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileCategory
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens

internal data class FileWorkspaceAction(val title: String, val icon: ImageVector,
    val enabled: Boolean = true, val destructive: Boolean = false, val onClick: () -> Unit)

internal fun buildFilePreviewSheetActions(
    canEdit: Boolean,
    externalEnabled: Boolean,
    onEdit: () -> Unit,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit
): List<FileWorkspaceAction> = buildList {
    if (canEdit) add(FileWorkspaceAction("编辑文本", Icons.Edit, onClick = onEdit))
    add(FileWorkspaceAction("其他应用", Icons.OpenInNew, enabled = externalEnabled, onClick = onOpenExternal))
    add(FileWorkspaceAction("分享", Icons.Share, enabled = externalEnabled, onClick = onShare))
}

internal fun buildFileSearchSheetActions(
    includeSubdirs: Boolean,
    regexMode: Boolean,
    onToggleSubdirs: () -> Unit,
    onToggleRegex: () -> Unit,
    onClearQuery: () -> Unit
): List<FileWorkspaceAction> = listOf(
    FileWorkspaceAction(if (includeSubdirs) "✓ 包含子目录" else "包含子目录", Icons.Folder, onClick = onToggleSubdirs),
    FileWorkspaceAction(if (regexMode) "✓ 正则模式 RE2" else "正则模式 RE2", Icons.Code, onClick = onToggleRegex),
    FileWorkspaceAction("清空关键词", Icons.Close, onClick = onClearQuery)
)

@Composable
internal fun FileWorkspaceActionSheet(title: String, actions: List<FileWorkspaceAction>, onDismiss: () -> Unit) {
    val palette = opaqueFilePalette(LocalPanelPalette.current)
    val tokens = currentPanelOverlayTokens(isDark = palette.isDark)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.36f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss))
        val columns = if (maxWidth >= 260.dp) 2 else 1
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight * .72f)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(topStart = GmoMetricsDp.SHEET_RADIUS.dp, topEnd = GmoMetricsDp.SHEET_RADIUS.dp),
            color = tokens.sheetBg,
            contentColor = tokens.textPrimary,
            shadowElevation = 8.dp
        ) {
            Column {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 2.dp)
                    .width(36.dp).height(4.dp).clip(CircleShape).background(tokens.surfaceTrack))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Close, "关闭菜单", Modifier.size(18.dp), tint = tokens.textSecondary)
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = tokens.hairline)
                val sheetScrollState = rememberScrollState()
                Column(
                    Modifier.weight(1f, fill = false).ownPanelScrollGestures(true).verticalScroll(sheetScrollState)
                        .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 20.dp)
                ) {
                    actions.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { action -> FileActionSheetTile(action, tokens, Modifier.weight(1f)) }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                if (sheetScrollState.canScrollForward) {
                    HorizontalDivider(thickness = 1.dp, color = tokens.hairline)
                    Text("↑ 上滑查看更多操作", Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        fontSize = 10.sp, color = tokens.textMuted, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun FileActionSheetTile(
    action: FileWorkspaceAction,
    tokens: PanelOverlayTokens,
    modifier: Modifier = Modifier
) {
    val tint = when {
        !action.enabled -> tokens.textMuted.copy(alpha = 0.55f)
        action.destructive -> tokens.destructive
        else -> tokens.textPrimary
    }
    val tileBg = if (action.destructive && action.enabled) {
        tokens.destructiveSoft
    } else tokens.surfaceCard
    Surface(
        onClick = action.onClick,
        enabled = action.enabled,
        modifier = modifier.padding(3.dp).heightIn(min = 42.dp),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = tileBg
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(action.icon, null, Modifier.size(18.dp), tint = tint)
            Spacer(Modifier.width(8.dp))
            Text(action.title, Modifier.weight(1f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = tint)
        }
    }
}

@Composable
internal fun FileWorkspacePathBar(stack: List<BrowserLocation>, title: String, status: String,
    onBack: () -> Unit, onSegment: (Int) -> Unit, onInput: () -> Unit,
    quickFilterActive: Boolean = false, onQuickFilter: (() -> Unit)? = null, enabled: Boolean = true) {
    val palette = opaqueFilePalette(LocalPanelPalette.current)
    val pathListState = rememberLazyListState()
    LaunchedEffect(stack.map { it.key }) { if (stack.isNotEmpty()) pathListState.scrollToItem(stack.lastIndex) }
    val pathSegments: @Composable () -> Unit = {
        if (stack.isEmpty()) Text(title, Modifier.fillMaxWidth().padding(horizontal = 8.dp), fontSize = 13.sp,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = palette.textPrimary)
        else LazyRow(Modifier.fillMaxWidth().heightIn(min = 32.dp).ownPanelScrollGestures(true), state = pathListState,
            verticalAlignment = Alignment.CenterVertically) {
            itemsIndexed(stack, key = { index, location -> "$index:${location.key}" }) { index, segment ->
                if (index > 0) Text("/", fontSize = 11.sp, color = palette.textSecondary)
                TextButton(onClick = { onSegment(index) }, enabled = enabled, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    modifier = Modifier.heightIn(min = 32.dp).widthIn(max = 200.dp)) {
                    Text(segment.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                        color = if (index == stack.lastIndex) palette.accent else palette.textSecondary)
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = fileBrowserNarrowChrome(maxWidth.value, LocalDensity.current.fontScale)
        Column {
            if (narrow) pathSegments()
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, enabled = enabled, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.ArrowBack, "返回上一级", tint = palette.textPrimary, modifier = Modifier.size(19.dp))
                }
                Column(Modifier.weight(1f)) {
                    if (!narrow) pathSegments()
                    if (status.isNotEmpty()) Text(status, Modifier.padding(start = 4.dp), fontSize = 10.sp,
                        color = palette.textSecondary, maxLines = if (narrow) 3 else 2, overflow = TextOverflow.Ellipsis)
                }
                if (onQuickFilter != null && stack.isNotEmpty()) {
                    IconButton(onClick = onQuickFilter, enabled = enabled, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.FilterList, "即时过滤", Modifier.size(18.dp), tint = if (quickFilterActive) palette.accent else palette.textSecondary)
                    }
                }
                IconButton(onClick = onInput, enabled = enabled, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Edit, "输入路径", Modifier.size(18.dp), tint = palette.textSecondary)
                }
            }
        }
    }
}

@Composable
internal fun FileWorkspaceEntryGlyph(entry: BrowserEntry, compact: Boolean = false) {
    val ext = if (!entry.isDirectory && '.' in entry.name) {
        entry.name.substringAfterLast('.').lowercase(java.util.Locale.ROOT)
    } else ""
    val isApk = ext == "apk" || ext == "aab" || ext == "apks"
    val category = FileCategory.of(entry)
    val color = when {
        isApk -> Color(0xFF34A853)
        category == FileCategory.DIRECTORY -> Color(0xFFE0A82E)
        category == FileCategory.IMAGE -> Color(0xFF9B67CA)
        category == FileCategory.AUDIO -> Color(0xFF38A88D)
        category == FileCategory.VIDEO -> Color(0xFF4C8BF5)
        category == FileCategory.ARCHIVE -> Color(0xFFD28445)
        category == FileCategory.DOCUMENT -> Color(0xFF5C7CFA)
        else -> Color(0xFF7E8A9C)
    }
    val icon = when {
        isApk -> Icons.Apps
        category == FileCategory.DIRECTORY -> Icons.Folder
        category == FileCategory.IMAGE -> Icons.Image
        category == FileCategory.AUDIO -> Icons.VolumeUp
        category == FileCategory.VIDEO -> Icons.PlayArrow
        category == FileCategory.ARCHIVE -> Icons.Apps
        category == FileCategory.DOCUMENT -> Icons.EditNote
        else -> Icons.Storage
    }
    val boxSize = if (compact) 30.dp else 34.dp
    val iconSize = if (compact) 18.dp else 20.dp
    Box(
        Modifier
            .size(boxSize)
            .background(color.copy(alpha = 0.15f), RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, if (entry.isDirectory) "文件夹" else null, Modifier.size(iconSize), tint = color)
    }
}

@Composable
internal fun FileWorkspaceBottomBar(actions: List<FileWorkspaceAction>) {
    val palette = opaqueFilePalette(LocalPanelPalette.current)
    val tokens = currentPanelOverlayTokens(isDark = palette.isDark)
    Surface(color = tokens.surfaceCard, contentColor = tokens.textPrimary) {
        Column {
            HorizontalDivider(thickness = 1.dp, color = tokens.hairline)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = fileBrowserToolbarColumns(maxWidth.value, LocalDensity.current.fontScale, actions.size)
                Column {
                    actions.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { action ->
                                val disabledTint = tokens.textMuted.copy(alpha = 0.5f)
                                val iconTint = when {
                                    !action.enabled -> disabledTint
                                    action.destructive -> tokens.destructive
                                    else -> tokens.accent
                                }
                                val labelTint = when {
                                    !action.enabled -> disabledTint
                                    action.destructive -> tokens.destructive
                                    else -> tokens.textPrimary
                                }
                                val pillBg = if (action.destructive && action.enabled) tokens.destructiveSoft else Color.Transparent
                                Surface(
                                    onClick = action.onClick,
                                    enabled = action.enabled,
                                    shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                                    color = pillBg,
                                    modifier = Modifier.weight(1f).padding(horizontal = 3.dp, vertical = 3.dp)
                                        .heightIn(min = 44.dp).semantics { contentDescription = action.title }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Icon(action.icon, null, Modifier.size(19.dp), tint = iconTint)
                                        Spacer(Modifier.height(2.dp))
                                        Text(action.title, fontSize = 10.sp, textAlign = TextAlign.Center, color = labelTint)
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FileManagementExtraSheets(
    navigationMenu: Boolean,
    categoryMenu: Boolean,
    selectedCategory: FileCategory,
    onDismissNavigation: () -> Unit,
    onSelectDestination: (String) -> Unit,
    onDismissCategory: () -> Unit,
    onSelectCategory: (FileCategory) -> Unit
) {
    if (navigationMenu) {
        FileWorkspaceActionSheet(
            title = "切换工作区",
            actions = listOf(
                FileWorkspaceAction("存储分析与清理", Icons.Storage) { onSelectDestination("分析查找") },
                FileWorkspaceAction("最近与收藏", Icons.History) { onSelectDestination("最近收藏") }
            ),
            onDismiss = onDismissNavigation
        )
    }
    if (categoryMenu) {
        FileWorkspaceActionSheet(
            title = "筛选文件类型",
            actions = FileCategory.entries.map { type ->
                FileWorkspaceAction(
                    title = if (selectedCategory == type) "✓ ${type.label}" else type.label,
                    icon = Icons.Folder
                ) { onSelectCategory(type) }
            },
            onDismiss = onDismissCategory
        )
    }
}
