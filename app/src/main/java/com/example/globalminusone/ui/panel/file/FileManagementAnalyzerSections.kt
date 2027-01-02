package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
import com.example.globalminusone.system.file.FileManagerIo
import com.example.globalminusone.system.file.FileScanResult
import com.example.globalminusone.system.file.FileSearchResult
import com.example.globalminusone.system.file.knownRatio
import com.example.globalminusone.system.file.relativeAnalyzerParentLabel
import com.example.globalminusone.system.file.selectRedundantDuplicateKeys
import com.example.globalminusone.system.file.withoutDeleted
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoHairlineDivider

private const val MAX_VISIBLE_DUPLICATE_GROUPS = 30
internal const val MAX_INITIAL_DUPLICATE_GROUP_ITEMS = 12
internal const val DUPLICATE_GROUP_EXPAND_STEP = 30

internal data class DuplicateGroupSlice(
    val visibleEntries: List<BrowserEntry>,
    val totalCount: Int,
    val hiddenCount: Int,
    val nextExpandCount: Int
)

internal data class DuplicateSectionEmptyPresentation(
    val showTruncationBanner: Boolean,
    val truncationSummary: String?,
    val emptyCardText: String
)

internal fun formatDuplicateTruncationDetail(reasons: List<String>): String =
    reasons.joinToString("；").ifBlank { "已达单次查重上限，仅展示高优先结果" }

internal fun resolveDuplicateEmptyPresentation(
    truncated: Boolean,
    reasons: List<String>
): DuplicateSectionEmptyPresentation = if (truncated) {
    DuplicateSectionEmptyPresentation(
        showTruncationBanner = true,
        truncationSummary = "结果已截断：${formatDuplicateTruncationDetail(reasons)}",
        emptyCardText = "已扫描样本内暂无待清理重复项；因查重已触达上限，未检查部分仍可能存在重复文件，请缩小目录范围或重新查重。"
    )
} else {
    DuplicateSectionEmptyPresentation(
        showTruncationBanner = false,
        truncationSummary = null,
        emptyCardText = "很干净！未发现内容相同的重复冗余文件。"
    )
}

internal fun deduplicateAnalyzerEntries(entries: List<BrowserEntry>): List<BrowserEntry> {
    if (entries.size <= 1) return entries
    val seen = HashSet<String>(entries.size)
    return entries.filter { seen.add(it.location.key) }
}

internal fun deduplicateAnalyzerLocations(locations: List<BrowserLocation>): List<BrowserLocation> {
    if (locations.size <= 1) return locations
    val seen = HashSet<String>(locations.size)
    return locations.filter { seen.add(it.key) }
}

internal fun deduplicateDuplicateGroups(groups: List<DuplicateFileGroup>): List<DuplicateFileGroup> {
    if (groups.isEmpty()) return emptyList()
    val seen = HashSet<String>(groups.size)
    val result = ArrayList<DuplicateFileGroup>(groups.size)
    for (group in groups) {
        if (seen.add("${group.sha256}:${group.sizeBytes}")) {
            val distinctEntries = deduplicateAnalyzerEntries(group.entries)
            result += if (distinctEntries.size == group.entries.size) group else group.copy(entries = distinctEntries)
        }
    }
    return result
}

internal fun sliceDuplicateGroupEntries(
    entries: List<BrowserEntry>,
    visibleLimit: Int,
    expandStep: Int = DUPLICATE_GROUP_EXPAND_STEP
): DuplicateGroupSlice {
    val distinct = deduplicateAnalyzerEntries(entries)
    val safeLimit = visibleLimit.coerceAtLeast(1)
    val safeStep = expandStep.coerceAtLeast(1)
    val visible = if (distinct.size <= safeLimit) distinct else distinct.take(safeLimit)
    val hidden = (distinct.size - visible.size).coerceAtLeast(0)
    return DuplicateGroupSlice(
        visibleEntries = visible,
        totalCount = distinct.size,
        hiddenCount = hidden,
        nextExpandCount = minOf(hidden, safeStep)
    )
}

internal fun LazyListScope.analyzerOverviewSection(
    state: FileManagementAnalyzerUiState,
    statistics: FileScanResult?,
    rawCategoryList: List<BrowserEntry>,
    filteredCategoryEntries: List<BrowserEntry>,
    current: BrowserLocation,
    busy: Boolean,
    palette: PanelPalette,
    categoryColors: Map<FileCategory, Color>,
    onFinishInput: () -> Unit,
    onChangeSort: (AnalyzerSortOrder) -> Unit,
    onRowClick: (BrowserEntry) -> Unit,
    onRowLongClick: (BrowserEntry) -> Unit,
    onInspect: (BrowserEntry) -> Unit
) {
    val stats = statistics ?: return
    val activeCategory = state.drillCategory
    if (activeCategory == null) {
        analyzerCategoryGridSection(state, stats, busy, palette, categoryColors)
    } else {
        analyzerCategoryDrillSection(
            state, stats, activeCategory, rawCategoryList, filteredCategoryEntries,
            current, busy, palette, categoryColors, onFinishInput, onChangeSort,
            onRowClick, onRowLongClick, onInspect
        )
    }
}

private val ANALYZER_CATEGORY_PAIRS: List<List<FileCategory>> =
    FileCategory.entries
        .filter { it != FileCategory.ALL && it != FileCategory.DIRECTORY }
        .chunked(2)

private fun LazyListScope.analyzerCategoryGridSection(
    state: FileManagementAnalyzerUiState,
    stats: FileScanResult,
    busy: Boolean,
    palette: PanelPalette,
    categoryColors: Map<FileCategory, Color>
) {
    val analyzer = state.analyzer
    items(ANALYZER_CATEGORY_PAIRS, key = { pair -> "cat-pair:${pair.joinToString { it.name }}" }) { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            pair.forEach { type ->
                AnalyzerCategoryTile(
                    type = type,
                    usage = stats.groups[type] ?: FileCategoryUsage(),
                    ratio = stats.knownRatio(type),
                    dotColor = categoryColors[type] ?: palette.accent,
                    palette = palette,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        state.drillCategory = type
                        state.categoryFilterQuery = ""
                        analyzer.selecting.value = false
                        analyzer.selected.value = emptySet()
                    }
                )
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    item(key = if (stats.inaccessibleDirectories > 0) "inaccessible-hint" else "category-click-hint") {
        val hint = if (stats.inaccessibleDirectories > 0) {
            "提示：有 ${stats.inaccessibleDirectories} 个受系统保护的子目录已跳过统计。点击任意分类卡片可查看并管理对应文件。"
        } else {
            "提示：点击上方任意分类卡片或色条，即可查看该分类文件详情、定位目录或批量清理。"
        }
        Text(hint, fontSize = 10.5.sp, color = palette.textSecondary)
    }
}

private fun LazyListScope.analyzerCategoryDrillSection(
    state: FileManagementAnalyzerUiState,
    stats: FileScanResult,
    activeCategory: FileCategory,
    rawCategoryList: List<BrowserEntry>,
    filteredCategoryEntries: List<BrowserEntry>,
    current: BrowserLocation,
    busy: Boolean,
    palette: PanelPalette,
    categoryColors: Map<FileCategory, Color>,
    onFinishInput: () -> Unit,
    onChangeSort: (AnalyzerSortOrder) -> Unit,
    onRowClick: (BrowserEntry) -> Unit,
    onRowLongClick: (BrowserEntry) -> Unit,
    onInspect: (BrowserEntry) -> Unit
) {
    val analyzer = state.analyzer
    val usage = stats.groups[activeCategory] ?: FileCategoryUsage()
    val dotColor = categoryColors[activeCategory] ?: palette.accent
    item(key = "category-drill-header") {
        AnalyzerCategoryDrillHeader(
            activeCategory = activeCategory,
            usage = usage,
            dotColor = dotColor,
            rawCategoryListEmpty = rawCategoryList.isEmpty(),
            hasFilteredEntries = filteredCategoryEntries.isNotEmpty(),
            isPartial = usage.files > rawCategoryList.size,
            rawCategorySize = rawCategoryList.size,
            filterQuery = state.categoryFilterQuery,
            onFilterQueryChange = { state.categoryFilterQuery = it },
            currentSort = state.sort,
            onSortChange = onChangeSort,
            selecting = analyzer.selecting.value,
            onToggleSelect = {
                analyzer.selecting.value = !analyzer.selecting.value
                if (!analyzer.selecting.value) analyzer.selected.value = emptySet()
            },
            onBackToAll = {
                onFinishInput()
                state.drillCategory = null
                state.categoryFilterQuery = ""
                analyzer.selecting.value = false
                analyzer.selected.value = emptySet()
            }
        )
    }
    if (filteredCategoryEntries.isEmpty()) {
        item(key = "category-drill-empty") {
            AnalyzerEmptyCard(
                if (rawCategoryList.isEmpty()) "当前目录下没有「${activeCategory.label}」类文件。" else "没有匹配过滤条件的文件。",
                palette
            )
        }
    } else {
        val distinctCategoryEntries = deduplicateAnalyzerEntries(filteredCategoryEntries)
        items(distinctCategoryEntries, key = { "cat-row:${it.location.key}" }) { entry ->
            AnalyzerEntryRow(
                entry = entry,
                root = current,
                enabled = !busy,
                selectionMode = analyzer.selecting.value,
                selected = entry.location.key in analyzer.selected.value,
                onClick = { onRowClick(entry) },
                onLongClick = { onRowLongClick(entry) },
                onInspect = { onInspect(entry) }
            )
        }
    }
}

internal fun LazyListScope.analyzerSortedFileListSection(
    keyPrefix: String,
    emptyText: String,
    title: String,
    trailingHint: String,
    entries: List<BrowserEntry>,
    state: FileManagementAnalyzerUiState,
    current: BrowserLocation,
    busy: Boolean,
    palette: PanelPalette,
    onChangeSort: (AnalyzerSortOrder) -> Unit,
    onRowClick: (BrowserEntry) -> Unit,
    onRowLongClick: (BrowserEntry) -> Unit,
    onInspect: (BrowserEntry) -> Unit
) {
    val analyzer = state.analyzer
    if (entries.isEmpty()) {
        item(key = "$keyPrefix-empty") { AnalyzerEmptyCard(emptyText, palette) }
        return
    }
    item(key = "$keyPrefix-toolbar") {
        AnalyzerFileListToolbar(
            title = title,
            trailingHint = trailingHint,
            selecting = analyzer.selecting.value,
            currentSort = state.sort,
            onToggleSelect = {
                analyzer.selecting.value = !analyzer.selecting.value
                if (!analyzer.selecting.value) analyzer.selected.value = emptySet()
            },
            onSortChange = onChangeSort
        )
    }
    val distinctEntries = deduplicateAnalyzerEntries(entries)
    items(distinctEntries, key = { "$keyPrefix-row:${it.location.key}" }) { entry ->
        AnalyzerEntryRow(
            entry = entry,
            root = current,
            enabled = !busy,
            selectionMode = analyzer.selecting.value,
            selected = entry.location.key in analyzer.selected.value,
            onClick = { onRowClick(entry) },
            onLongClick = { onRowLongClick(entry) },
            onInspect = { onInspect(entry) }
        )
    }
}

internal fun LazyListScope.analyzerDuplicatesSection(
    groups: List<DuplicateFileGroup>?,
    analyzer: FileManagementAnalyzerState,
    current: BrowserLocation,
    busy: Boolean,
    palette: PanelPalette,
    manager: FileManagerIo,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit,
    onRowClick: (BrowserEntry) -> Unit,
    onRowLongClick: (BrowserEntry) -> Unit,
    onInspect: (BrowserEntry) -> Unit
) {
    item(key = "dup-header") {
        AnalyzerDuplicatesHeaderRow(groups, analyzer, current, busy, manager, onSetNotice, onRunTask)
    }
    when {
        groups == null && !busy -> item(key = "dup-idle") {
            Text("点击「重新查重」开始检测重复文件。", fontSize = 12.sp, color = palette.textSecondary)
        }
        groups != null && groups.isEmpty() -> {
            val emptyPresentation = resolveDuplicateEmptyPresentation(
                truncated = analyzer.duplicateTruncated.value,
                reasons = analyzer.duplicateTruncationReasons.value
            )
            if (emptyPresentation.showTruncationBanner && emptyPresentation.truncationSummary != null) {
                item(key = "dup-truncated-empty-banner") {
                    AnalyzerDuplicatesTruncationBanner(emptyPresentation.truncationSummary)
                }
            }
            item(key = "dup-clean") {
                AnalyzerEmptyCard(emptyPresentation.emptyCardText, palette)
            }
        }
        groups != null -> {
            val distinctGroups = deduplicateDuplicateGroups(groups)
            item(key = "dup-summary") {
                AnalyzerDuplicatesSummaryBanner(distinctGroups, analyzer)
            }
            items(distinctGroups.take(MAX_VISIBLE_DUPLICATE_GROUPS), key = { "dup-group:${it.sha256}:${it.sizeBytes}" }) { group ->
                AnalyzerDuplicateGroupCard(group, analyzer, current, busy, onRowClick, onRowLongClick, onInspect)
            }
            if (distinctGroups.size > MAX_VISIBLE_DUPLICATE_GROUPS) {
                item(key = "dup-truncated-note") {
                    AnalyzerEmptyCard(
                        "仅展示前 $MAX_VISIBLE_DUPLICATE_GROUPS 组重复文件（共 ${distinctGroups.size} 组），清理部分后可继续查看其余分组。",
                        palette
                    )
                }
            }
        }
    }
}

@Composable
private fun AnalyzerDuplicatesHeaderRow(
    groups: List<DuplicateFileGroup>?,
    analyzer: FileManagementAnalyzerState,
    current: BrowserLocation,
    busy: Boolean,
    manager: FileManagerIo,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit
) {
    val gmo = GmoTheme.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("大小 + SHA-256 精确查重", fontSize = 11.5.sp, color = gmo.textSecondary, modifier = Modifier.weight(1f))
        if (!groups.isNullOrEmpty()) {
            FilledTonalButton(
                onClick = {
                    val redundant = selectRedundantDuplicateKeys(groups)
                    analyzer.selecting.value = redundant.isNotEmpty()
                    analyzer.selected.value = redundant
                },
                enabled = !busy,
                modifier = Modifier.height(30.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) { Text("一键选冗余", fontSize = 11.sp) }
        }
        Surface(
            onClick = {
                analyzer.selecting.value = false
                analyzer.selected.value = emptySet()
                analyzer.publishDuplicateScan(null)
                onRunTask(false) {
                    val found = currentTaskIO {
                        manager.findDuplicateFilesDetailed(current, force = true) {
                            currentTaskProgress("查重 ${it.visited} 项：${it.current}")
                        }
                    }
                    analyzer.publishDuplicateScan(found)
                    if (found.groups.isEmpty()) {
                        onSetNotice(
                            if (found.truncated) "在查重上限范围内未发现完全相同的重复文件"
                            else "未发现完全相同的重复文件"
                        )
                    }
                }
            },
            enabled = !busy,
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            color = gmo.surfaceControl,
            modifier = Modifier.height(30.dp)
        ) {
            Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                Text("重新查重", fontSize = 11.sp, color = if (!busy) gmo.textPrimary else gmo.textMuted)
            }
        }
    }
}

@Composable
private fun AnalyzerDuplicatesSummaryBanner(
    groups: List<DuplicateFileGroup>,
    analyzer: FileManagementAnalyzerState
) {
    val gmo = GmoTheme.colors
    val totalWasted = groups.sumOf { it.wastedBytes }
    val truncated = analyzer.duplicateTruncated.value
    val reasons = analyzer.duplicateTruncationReasons.value
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.accentSoft,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "发现 ${groups.size} 组重复 · 可释放 ${fileBytes(totalWasted)}",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = gmo.accentText,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        analyzer.selecting.value = !analyzer.selecting.value
                        if (!analyzer.selecting.value) analyzer.selected.value = emptySet()
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp)
                ) { Text(if (analyzer.selecting.value) "退出多选" else "多选", fontSize = 11.5.sp, color = gmo.accentText) }
            }
            if (truncated) {
                Text(
                    "结果已截断：${formatDuplicateTruncationDetail(reasons)}",
                    fontSize = 11.sp,
                    color = gmo.textSecondary
                )
            }
        }
    }
}

@Composable
private fun AnalyzerDuplicatesTruncationBanner(summary: String) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.accentSoft,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = summary,
            fontSize = 11.sp,
            color = gmo.accentText,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun AnalyzerDuplicateGroupCard(
    group: DuplicateFileGroup,
    analyzer: FileManagementAnalyzerState,
    current: BrowserLocation,
    busy: Boolean,
    onRowClick: (BrowserEntry) -> Unit,
    onRowLongClick: (BrowserEntry) -> Unit,
    onInspect: (BrowserEntry) -> Unit
) {
    val gmo = GmoTheme.colors
    var visibleLimit by remember(group.sha256, group.sizeBytes) {
        mutableIntStateOf(MAX_INITIAL_DUPLICATE_GROUP_ITEMS)
    }
    val slice = remember(group.entries, visibleLimit) {
        sliceDuplicateGroupEntries(group.entries, visibleLimit)
    }
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Text(
                "${slice.totalCount} 份相同 · 单份 ${fileBytes(group.sizeBytes)} · SHA256 ${group.sha256.take(10)}…",
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = gmo.textSecondary
            )
            GmoHairlineDivider(colors = gmo)
            slice.visibleEntries.forEachIndexed { idx, dup ->
                AnalyzerEntryRow(
                    entry = dup,
                    root = current,
                    enabled = !busy,
                    selectionMode = analyzer.selecting.value,
                    selected = dup.location.key in analyzer.selected.value,
                    badge = if (idx == 0) "保留首项" else "冗余副本",
                    embeddedInCard = true,
                    onClick = { onRowClick(dup) },
                    onLongClick = { onRowLongClick(dup) },
                    onInspect = { onInspect(dup) }
                )
            }
            if (slice.hiddenCount > 0 || slice.totalCount > MAX_INITIAL_DUPLICATE_GROUP_ITEMS) {
                AnalyzerDuplicateGroupFooter(
                    slice = slice,
                    expanded = visibleLimit > MAX_INITIAL_DUPLICATE_GROUP_ITEMS,
                    onExpandMore = { visibleLimit += DUPLICATE_GROUP_EXPAND_STEP },
                    onCollapse = { visibleLimit = MAX_INITIAL_DUPLICATE_GROUP_ITEMS }
                )
            }
        }
    }
}

@Composable
private fun AnalyzerDuplicateGroupFooter(
    slice: DuplicateGroupSlice,
    expanded: Boolean,
    onExpandMore: () -> Unit,
    onCollapse: () -> Unit
) {
    val gmo = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val status = if (slice.hiddenCount > 0) {
            "已显示 ${slice.visibleEntries.size}/${slice.totalCount} 项（一键选冗余覆盖全组）"
        } else {
            "已展开全部 ${slice.totalCount} 项"
        }
        Text(status, fontSize = 10.5.sp, color = gmo.textSecondary, modifier = Modifier.weight(1f))
        if (slice.hiddenCount > 0) {
            TextButton(
                onClick = onExpandMore,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.height(26.dp)
            ) {
                Text("展开下 ${slice.nextExpandCount} 项", fontSize = 11.sp, color = gmo.accentText)
            }
        }
        if (expanded) {
            TextButton(
                onClick = onCollapse,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.height(26.dp)
            ) {
                Text("收起", fontSize = 11.sp, color = gmo.textSecondary)
            }
        }
    }
}

internal fun LazyListScope.analyzerEmptyDirsSection(
    state: FileManagementAnalyzerUiState,
    emptyDirs: List<BrowserLocation>,
    current: BrowserLocation,
    stack: List<BrowserLocation>,
    busy: Boolean,
    writable: Boolean,
    palette: PanelPalette,
    manager: FileManagerIo,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit,
    onNavigateToDirectory: (List<BrowserLocation>) -> Unit
) {
    val analyzer = state.analyzer
    if (emptyDirs.isEmpty()) {
        item(key = "empty-none") { AnalyzerEmptyCard("当前目录下没有空文件夹。", palette) }
        return
    }
    item(key = "empty-header") {
        val gmo = GmoTheme.colors
        Surface(
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            color = gmo.surfaceCard,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "空文件夹 (${emptyDirs.size} 个)",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = gmo.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                if (writable) {
                    Surface(
                        onClick = { state.cleanAllEmptyConfirm = true },
                        enabled = !busy,
                        shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp),
                        color = gmo.destructiveSoft,
                        modifier = Modifier.height(28.dp)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Delete, null, Modifier.size(13.dp), tint = gmo.destructive)
                            Spacer(Modifier.width(4.dp))
                            Text("一键清理全部", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = gmo.destructive)
                        }
                    }
                }
            }
        }
    }
    val distinctEmptyDirs = deduplicateAnalyzerLocations(emptyDirs)
    items(distinctEmptyDirs, key = { "empty-dir:${it.key}" }) { dirLoc ->
        val gmo = GmoTheme.colors
        val dirDisplayEntry = remember(dirLoc) {
            BrowserEntry(dirLoc, dirLoc.title, true, "vnd.android.document/directory", null, null)
        }
        val relParent = remember(current.key, dirLoc.key) { relativeAnalyzerParentLabel(current, dirDisplayEntry) }
        Surface(
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            color = gmo.surfaceCard,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !busy) { onNavigateToDirectory(manager.resolveParentStack(stack, dirLoc)) }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Folder, null, Modifier.size(18.dp), tint = Color(0xFFE0A82E))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(dirLoc.title, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = gmo.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("位于：$relParent", fontSize = 10.sp, color = gmo.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(
                    onClick = { onNavigateToDirectory(manager.resolveParentStack(stack, dirLoc)) },
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp)
                ) { Text("进入", fontSize = 11.sp, color = gmo.accentText) }
                if (writable) {
                    EmptyDirectoryDeleteAction(
                        dirLoc = dirLoc,
                        relParent = relParent,
                        busy = busy,
                        analyzer = analyzer,
                        manager = manager,
                        onRunTask = onRunTask,
                        onSetNotice = onSetNotice
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyDirectoryDeleteAction(
    dirLoc: BrowserLocation,
    relParent: String,
    busy: Boolean,
    analyzer: FileManagementAnalyzerState,
    manager: FileManagerIo,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit,
    onSetNotice: (String?) -> Unit
) {
    val gmo = GmoTheme.colors
    var confirmDeleteEmptyDir by remember(dirLoc.key) { mutableStateOf(false) }
    IconButton(
        onClick = { confirmDeleteEmptyDir = true },
        enabled = !busy,
        modifier = Modifier.size(32.dp)
    ) {
        Icon(Icons.Delete, "删除空目录 ${dirLoc.title}", Modifier.size(16.dp), tint = gmo.destructive)
    }
    if (confirmDeleteEmptyDir) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "删除空目录？",
                message = "确定要永久删除空目录「${dirLoc.title}」（位于：$relParent）吗？",
                confirmLabel = "确认删除",
                destructive = true,
                onConfirm = {
                    onRunTask(true) {
                        currentTaskIO { manager.deleteEmptyDirectoryKeepingAnalyzerCache(dirLoc) }
                        val removedKeys = setOf(dirLoc.key)
                        analyzer.statistics.value = analyzer.statistics.value?.withoutDeleted(emptyList(), listOf(dirLoc))
                        analyzer.results.value = analyzer.results.value?.let { res ->
                            res.copy(entries = res.entries.filterNot { it.location.key in removedKeys })
                        }
                        analyzer.selected.value = analyzer.selected.value - removedKeys
                        if (analyzer.selected.value.isEmpty()) analyzer.selecting.value = false
                        onSetNotice("已清理空目录：${dirLoc.title}")
                    }
                }
            ),
            busy = busy,
            onDismiss = { confirmDeleteEmptyDir = false }
        )
    }
}

internal fun LazyListScope.analyzerSearchSection(
    state: FileManagementAnalyzerUiState,
    results: FileSearchResult?,
    current: BrowserLocation,
    stack: List<BrowserLocation>,
    busy: Boolean,
    palette: PanelPalette,
    manager: FileManagerIo,
    onFinishInput: () -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit,
    onToggleSelect: (BrowserEntry) -> Unit,
    onStartSelect: (BrowserEntry) -> Unit,
    onInspect: (BrowserEntry) -> Unit,
    onNavigateToDirectory: (List<BrowserLocation>) -> Unit
) {
    val analyzer = state.analyzer
    val startSearch = {
        if (!busy) {
            onFinishInput()
            analyzer.selecting.value = false
            analyzer.selected.value = emptySet()
            analyzer.results.value = null
            onRunTask(false) {
                val searchOwner = analyzer.searchOwner()
                val found = currentTaskIO {
                    manager.search(current, searchOwner.query, searchOwner.category) {
                        currentTaskProgress("查找 ${it.visited} 项：${it.current}")
                    }
                }
                analyzer.publishSearch(searchOwner, found)
            }
        }
    }
    item(key = "search-controls") {
        AnalyzerSearchControlsCard(state, results, busy, startSearch)
    }
    val found = results ?: return
    item(key = "search-summary") {
        AnalyzerSearchSummaryRow(found, analyzer, current, busy, palette, manager, onRunTask)
    }
    val distinctSearchEntries = deduplicateAnalyzerEntries(found.entries)
    items(distinctSearchEntries, key = { "search-row:${it.location.key}" }) { entry ->
        val openOrInspect = {
            if (entry.isDirectory) onNavigateToDirectory(manager.resolveParentStack(stack, entry.location))
            else onInspect(entry)
        }
        AnalyzerEntryRow(
            entry = entry,
            root = current,
            enabled = !busy,
            selectionMode = analyzer.selecting.value,
            selected = entry.location.key in analyzer.selected.value,
            onClick = { if (analyzer.selecting.value) onToggleSelect(entry) else openOrInspect() },
            onLongClick = { if (!entry.isDirectory) onStartSelect(entry) },
            onInspect = openOrInspect
        )
    }
}

@Composable
private fun AnalyzerSearchControlsCard(
    state: FileManagementAnalyzerUiState,
    results: FileSearchResult?,
    busy: Boolean,
    onStartSearch: () -> Unit
) {
    val gmo = GmoTheme.colors
    val analyzer = state.analyzer
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            com.example.globalminusone.ui.shared.GmoTextField(
                value = analyzer.query.value,
                onValueChange = { analyzer.updateQuery(it) },
                singleLine = true,
                shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                colors = gmo,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("名称关键词（可留空仅按类型查找）", fontSize = 11.5.sp) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onStartSearch() })
            )
            AnalyzerSearchActionRow(
                categoryLabel = analyzer.category.value.label,
                hasResults = !results?.entries.isNullOrEmpty(),
                selecting = analyzer.selecting.value,
                busy = busy,
                onOpenCategoryMenu = { state.categoryMenu = true },
                onStartSearch = onStartSearch,
                onToggleSelect = {
                    analyzer.selecting.value = !analyzer.selecting.value
                    if (!analyzer.selecting.value) analyzer.selected.value = emptySet()
                }
            )
        }
    }
}

@Composable
private fun AnalyzerSearchActionRow(
    categoryLabel: String,
    hasResults: Boolean,
    selecting: Boolean,
    busy: Boolean,
    onOpenCategoryMenu: () -> Unit,
    onStartSearch: () -> Unit,
    onToggleSelect: () -> Unit
) {
    val gmo = GmoTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            onClick = onOpenCategoryMenu,
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            color = gmo.surfaceControl,
            modifier = Modifier.height(34.dp)
        ) {
            Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text("类型：$categoryLabel", fontSize = 11.5.sp, color = gmo.textPrimary)
            }
        }
        Surface(
            onClick = onStartSearch,
            enabled = !busy,
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            color = gmo.accentSoft,
            modifier = Modifier.height(34.dp)
        ) {
            Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(
                    "开始递归搜索",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (!busy) gmo.accentText else gmo.textMuted
                )
            }
        }
        if (hasResults) {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onToggleSelect, modifier = Modifier.height(32.dp)) {
                Text(if (selecting) "退出多选" else "多选", fontSize = 11.5.sp, color = gmo.accentText)
            }
        }
    }
}

@Composable
private fun AnalyzerSearchSummaryRow(
    found: FileSearchResult,
    analyzer: FileManagementAnalyzerState,
    current: BrowserLocation,
    busy: Boolean,
    palette: PanelPalette,
    manager: FileManagerIo,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit
) {
    val statusSuffix = if (found.limited) "（还有更多）" else "（遍历完成）"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${found.entries.size} 项$statusSuffix · 跳过受限目录 ${found.skippedDirectories}",
            fontSize = 11.5.sp,
            color = palette.textSecondary,
            modifier = Modifier.weight(1f)
        )
        found.continuation?.let { cursor ->
            FileToolButton(onClick = {
                onRunTask(false) {
                    val searchOwner = analyzer.searchOwner()
                    val nextFound = currentTaskIO {
                        manager.search(current, searchOwner.query, searchOwner.category, cursor) {
                            currentTaskProgress("继续查找 ${it.visited} 项：${it.current}")
                        }
                    }
                    analyzer.appendSearch(searchOwner, nextFound)
                }
            }, enabled = !busy) { Text("加载下一页") }
        }
    }
}

@Composable
internal fun AnalyzerEmptyCard(message: String, @Suppress("UNUSED_PARAMETER") palette: PanelPalette) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(message, Modifier.padding(14.dp), fontSize = 12.sp, color = gmo.textSecondary)
    }
}

@Composable
internal fun AnalyzerSelectionBottomBar(
    section: String,
    duplicateGroups: List<DuplicateFileGroup>?,
    visibleEntries: List<BrowserEntry>,
    chosenEntries: List<BrowserEntry>,
    selectedKeys: Set<String>,
    busy: Boolean,
    writable: Boolean,
    @Suppress("UNUSED_PARAMETER") palette: PanelPalette,
    onUpdateSelected: (Set<String>) -> Unit,
    onFavorite: (List<BrowserEntry>) -> Unit,
    onRequestBatchDelete: () -> Unit,
    onExitSelection: () -> Unit
) {
    val gmo = GmoTheme.colors
    val visibleFileEntries = visibleEntries.filter { !it.isDirectory }
    val allVisibleSelected = visibleFileEntries.isNotEmpty() && visibleFileEntries.all { it.location.key in selectedKeys }
    val selectedBytes = chosenEntries.sumOf { it.size ?: 0L }
    Surface(color = gmo.surfaceCard) {
        Column {
            GmoHairlineDivider(colors = gmo)
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(gmo.accentSoft)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "已选 ${chosenEntries.size} 项 · 共 ${fileBytes(selectedBytes)}",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = gmo.accentText,
                    modifier = Modifier.weight(1f)
                )
                if (section == "duplicates" && !duplicateGroups.isNullOrEmpty()) {
                    TextButton(
                        onClick = { onUpdateSelected(selectRedundantDuplicateKeys(duplicateGroups)) },
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(26.dp)
                    ) { Text("智能选冗余", fontSize = 11.sp, color = gmo.accentText) }
                }
            }
            FileWorkspaceBottomBar(
                listOf(
                    FileWorkspaceAction(
                        title = if (allVisibleSelected) "取消全选" else "全选本页",
                        icon = Icons.Check,
                        enabled = !busy && visibleFileEntries.isNotEmpty()
                    ) {
                        val pageKeys = visibleFileEntries.map { it.location.key }.toSet()
                        onUpdateSelected(if (allVisibleSelected) selectedKeys - pageKeys else selectedKeys + pageKeys)
                    },
                    FileWorkspaceAction("收藏所选", Icons.Checklist, enabled = !busy && chosenEntries.isNotEmpty()) {
                        onFavorite(chosenEntries)
                    },
                    FileWorkspaceAction("批量删除", Icons.Delete, destructive = true, enabled = !busy && writable && chosenEntries.isNotEmpty()) {
                        onRequestBatchDelete()
                    },
                    FileWorkspaceAction("退出多选", Icons.Close, enabled = !busy, onClick = onExitSelection)
                )
            )
        }
    }
}
