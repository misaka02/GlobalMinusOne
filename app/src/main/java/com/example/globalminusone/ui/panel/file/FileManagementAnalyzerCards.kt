package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.file.AnalyzerSortOrder
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.DuplicateFileGroup
import com.example.globalminusone.system.file.FileCategory
import com.example.globalminusone.system.file.FileCategoryUsage
import com.example.globalminusone.system.file.FileScanResult
import com.example.globalminusone.system.file.relativeAnalyzerParentLabel
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun AnalyzerHeaderSummaryCard(
    current: BrowserLocation,
    statistics: FileScanResult?,
    busy: Boolean,
    palette: PanelPalette,
    categoryColors: Map<FileCategory, Color>,
    onRescan: () -> Unit,
    onDrillCategory: (FileCategory) -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("分析范围：${current.title}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    val summaryText = statistics?.let { stats ->
                        val scanTime = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(stats.completedAt))
                        "共 ${stats.files} 文件 · ${stats.directories} 目录 · ${fileBytes(stats.knownBytes)}（缓存 $scanTime）"
                    } ?: if (busy) "正在深度统计目录占用…" else "按需统计当前目录与子目录"
                    Text(summaryText, fontSize = 11.sp, color = palette.textSecondary)
                }
                FilledTonalButton(
                    onClick = onRescan,
                    enabled = !busy,
                    modifier = Modifier.height(32.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Icon(Icons.Refresh, null, Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("重新扫描", fontSize = 11.5.sp)
                }
            }

            statistics?.let { stats ->
                val orderedTypes = listOf(
                    FileCategory.VIDEO, FileCategory.IMAGE, FileCategory.ARCHIVE,
                    FileCategory.AUDIO, FileCategory.DOCUMENT, FileCategory.OTHER
                )
                if (stats.knownBytes > 0L) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(12.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(gmo.surfaceTrack)
                    ) {
                        orderedTypes.forEach { cat ->
                            val bytes = stats.groups[cat]?.knownBytes ?: 0L
                            val weight = (bytes.toFloat() / stats.knownBytes.toFloat()).coerceAtLeast(0f)
                            if (weight > 0.005f) {
                                Box(
                                    Modifier
                                        .weight(weight)
                                        .fillMaxHeight()
                                        .background(categoryColors[cat] ?: gmo.textMuted)
                                        .clickable(enabled = !busy) { onDrillCategory(cat) }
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
internal fun AnalyzerSubTabsRow(
    state: FileManagementAnalyzerUiState,
    statistics: FileScanResult?,
    duplicateGroups: List<DuplicateFileGroup>?,
    palette: PanelPalette,
    onSelectTab: (String) -> Unit
) {
    val subTabs = buildAnalyzerSubTabs(statistics, duplicateGroups)
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .ownPanelScrollGestures(enabled = true, axis = PanelGestureAxis.Horizontal),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(subTabs, key = { it.first }) { (id, title) ->
            AnalyzerSubTabChip(title, state.section == id, palette) { onSelectTab(id) }
        }
    }
}

private fun buildAnalyzerSubTabs(
    statistics: FileScanResult?,
    duplicateGroups: List<DuplicateFileGroup>?
): List<Pair<String, String>> {
    val largeCount = statistics?.largeFiles?.size ?: 0
    val apkCount = statistics?.apkFiles?.size ?: 0
    val emptyDirCount = statistics?.emptyDirectories?.size ?: 0
    val dupTitle = duplicateGroups?.let { "重复(${it.size})" } ?: "重复查重"
    return listOf(
        "overview" to "分类占比",
        "large" to "大文件($largeCount)",
        "duplicates" to dupTitle,
        "apk" to "安装包($apkCount)",
        "empty" to "空目录($emptyDirCount)",
        "search" to "递归搜索"
    )
}

@Composable
private fun AnalyzerSubTabChip(
    title: String,
    active: Boolean,
    palette: PanelPalette,
    onClick: () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (active) gmo.accentSoft else gmo.surfaceWell
    ) {
        Text(
            text = title,
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) gmo.accentText else palette.textSecondary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
internal fun AnalyzerCategoryTile(
    type: FileCategory,
    usage: FileCategoryUsage,
    ratio: Double?,
    dotColor: Color,
    palette: PanelPalette,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = modifier
    ) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).background(dotColor, CircleShape))
                Spacer(Modifier.width(6.dp))
                Text(type.label, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(
                    ratio?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) } ?: "0%",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = dotColor
                )
                Icon(Icons.KeyboardArrowRight, contentDescription = "查看${type.label}文件", modifier = Modifier.size(15.dp), tint = palette.textSecondary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${fileBytes(usage.knownBytes)} · ${usage.files} 项",
                    fontSize = 10.5.sp,
                    color = palette.textSecondary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (usage.files > 0) {
                    Text("查看", fontSize = 10.sp, color = palette.accent, fontWeight = FontWeight.Medium)
                }
            }
            LinearProgressIndicator(
                progress = { ratio?.toFloat() ?: 0f },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = dotColor,
                trackColor = gmo.surfaceTrack
            )
        }
    }
}

@Composable
internal fun AnalyzerCategoryDrillHeader(
    activeCategory: FileCategory,
    usage: FileCategoryUsage,
    dotColor: Color,
    rawCategoryListEmpty: Boolean,
    hasFilteredEntries: Boolean,
    isPartial: Boolean,
    rawCategorySize: Int,
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    currentSort: AnalyzerSortOrder,
    onSortChange: (AnalyzerSortOrder) -> Unit,
    selecting: Boolean,
    onToggleSelect: () -> Unit,
    onBackToAll: () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AnalyzerDrillTopBar(
                activeCategory, usage, dotColor, hasFilteredEntries, selecting, onToggleSelect, onBackToAll
            )
            if (!rawCategoryListEmpty) {
                AnalyzerDrillFilterField(activeCategory.label, filterQuery, onFilterQueryChange)
                AnalyzerSortAndHintBar(
                    currentSort = currentSort,
                    onSortChange = onSortChange,
                    trailingHint = if (isPartial) "按体积展示前 $rawCategorySize 项" else "点击查看详情与操作 · 长按多选"
                )
            }
        }
    }
}

@Composable
private fun AnalyzerDrillTopBar(
    activeCategory: FileCategory,
    usage: FileCategoryUsage,
    dotColor: Color,
    hasFilteredEntries: Boolean,
    selecting: Boolean,
    onToggleSelect: () -> Unit,
    onBackToAll: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBackToAll, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp), modifier = Modifier.height(30.dp)) {
            Icon(Icons.ArrowBack, null, Modifier.size(15.dp))
            Spacer(Modifier.width(3.dp))
            Text("全部分类", fontSize = 11.5.sp)
        }
        Spacer(Modifier.width(6.dp))
        Box(Modifier.size(8.dp).background(dotColor, CircleShape))
        Spacer(Modifier.width(5.dp))
        Text(
            "${activeCategory.label} · ${usage.files} 项 (${fileBytes(usage.knownBytes)})",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (hasFilteredEntries) {
            TextButton(onClick = onToggleSelect, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp), modifier = Modifier.height(30.dp)) {
                Text(if (selecting) "退出多选" else "多选", fontSize = 11.5.sp)
            }
        }
    }
}

@Composable
private fun AnalyzerDrillFilterField(
    categoryLabel: String,
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit
) {
    val gmo = GmoTheme.colors
    com.example.globalminusone.ui.shared.GmoTextField(
        value = filterQuery,
        onValueChange = onFilterQueryChange,
        singleLine = true,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        colors = gmo,
        modifier = Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
        placeholder = { Text("过滤${categoryLabel}文件名、子目录或 *.后缀", fontSize = 11.sp, color = gmo.textMuted) },
        leadingIcon = { Icon(Icons.FilterList, null, Modifier.size(16.dp), tint = gmo.textSecondary) },
        trailingIcon = {
            if (filterQuery.isNotEmpty()) {
                IconButton(onClick = { onFilterQueryChange("") }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Close, "清空过滤", Modifier.size(15.dp), tint = gmo.textSecondary)
                }
            }
        }
    )
}

@Composable
internal fun AnalyzerFileListToolbar(
    title: String,
    trailingHint: String,
    selecting: Boolean,
    currentSort: AnalyzerSortOrder,
    onToggleSelect: () -> Unit,
    onSortChange: (AnalyzerSortOrder) -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = gmo.textPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                TextButton(
                    onClick = onToggleSelect,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp)
                ) { Text(if (selecting) "退出多选" else "多选", fontSize = 11.5.sp, color = gmo.accentText) }
            }
            AnalyzerSortAndHintBar(currentSort = currentSort, onSortChange = onSortChange, trailingHint = trailingHint)
        }
    }
}

@Composable
internal fun AnalyzerSortAndHintBar(
    currentSort: AnalyzerSortOrder,
    onSortChange: (AnalyzerSortOrder) -> Unit,
    trailingHint: String
) {
    val gmo = GmoTheme.colors
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        AnalyzerSortOrder.entries.forEach { mode ->
            val selected = currentSort == mode
            Surface(
                onClick = { onSortChange(mode) },
                shape = CircleShape,
                color = if (selected) gmo.accentSoft else gmo.surfaceWell
            ) {
                Text(
                    text = mode.label,
                    fontSize = 10.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) gmo.accentText else gmo.textSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            trailingHint,
            fontSize = 9.5.sp,
            color = gmo.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun AnalyzerEntryRow(
    entry: BrowserEntry,
    root: BrowserLocation,
    enabled: Boolean = true,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    badge: String? = null,
    embeddedInCard: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onInspect: () -> Unit
) {
    val palette = opaqueFilePalette(LocalPanelPalette.current)
    val relParent = remember(root.key, entry.location.key, entry.parentLocation?.key) {
        relativeAnalyzerParentLabel(root, entry)
    }
    val subtitle = remember(entry.isDirectory, entry.size, entry.modified, entry.blockedReason, relParent) {
        entry.blockedReason ?: listOfNotNull(
            if (entry.isDirectory) "文件夹" else fileBytes(entry.size),
            relParent,
            entry.modified?.let { DateFormat.getDateInstance(DateFormat.SHORT).format(Date(it)) }
        ).joinToString(" · ")
    }
    val rowContent: @Composable () -> Unit = {
        AnalyzerEntryRowInner(
            entry = entry,
            subtitle = subtitle,
            palette = palette,
            enabled = enabled,
            selectionMode = selectionMode,
            selected = selected,
            badge = badge,
            onClick = onClick,
            onLongClick = onLongClick,
            onInspect = onInspect
        )
    }
    val gmo = GmoTheme.colors
    if (embeddedInCard) {
        Column {
            rowContent()
            GmoHairlineDivider(Modifier.padding(start = 50.dp), colors = gmo)
        }
    } else {
        Surface(
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            color = if (selectionMode && selected) gmo.accentSoft else gmo.surfaceCard,
            modifier = Modifier.fillMaxWidth()
        ) { rowContent() }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun AnalyzerEntryRowInner(
    entry: BrowserEntry,
    subtitle: String,
    palette: PanelPalette,
    enabled: Boolean,
    selectionMode: Boolean,
    selected: Boolean,
    badge: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onInspect: () -> Unit
) {
    val bg = if (selectionMode && selected) palette.accent.copy(alpha = 0.11f) else Color.Transparent
    val showCheckbox = selectionMode && !entry.isDirectory
    val inspectIcon = if (entry.isDirectory) Icons.KeyboardArrowRight else Icons.MoreVert
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(bg)
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
            .padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            if (showCheckbox) com.example.globalminusone.ui.shared.GmoCheckbox(checked = selected, onCheckedChange = { onClick() }, enabled = enabled)
            else FileWorkspaceEntryGlyph(entry, compact = true)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = entry.name,
                    fontSize = 12.8.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (badge != null) AnalyzerEntryBadge(badge)
            }
            Text(subtitle, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = palette.textSecondary)
        }
        if (!selectionMode) {
            IconButton(onClick = onInspect, enabled = enabled, modifier = Modifier.size(36.dp)) {
                Icon(inspectIcon, contentDescription = "${entry.name} 详情与操作", modifier = Modifier.size(18.dp), tint = palette.textSecondary)
            }
        }
    }
}

@Composable
private fun AnalyzerEntryBadge(badge: String) {
    val gmo = GmoTheme.colors
    val keepBadge = badge.startsWith("保留")
    val fg = if (keepBadge) gmo.accentText else gmo.destructive
    val bg = if (keepBadge) gmo.accentSoft else gmo.destructiveSoft
    Row {
        Spacer(Modifier.width(5.dp))
        Surface(shape = RoundedCornerShape(4.dp), color = bg) {
            Text(text = badge, fontSize = 9.sp, color = fg, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
        }
    }
}
