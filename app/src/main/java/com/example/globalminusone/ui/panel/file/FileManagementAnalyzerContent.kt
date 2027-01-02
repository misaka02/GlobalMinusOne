package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.file.AnalyzerSortOrder
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileCategory
import com.example.globalminusone.system.file.FileManagerIo
import com.example.globalminusone.system.file.matchesQuickFilter
import com.example.globalminusone.system.file.relativeAnalyzerParentLabel
import com.example.globalminusone.system.file.sortAnalyzerEntries
import com.example.globalminusone.ui.panel.PanelPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class FileManagementAnalyzerUiState(
    val tasks: FileManagementTaskSession,
    initialSection: String,
    initialDrillCategory: FileCategory?,
    initialRootKey: String?
) {
    val analyzer: FileManagementAnalyzerState = tasks.analyzer
    val inspector = FileInspectorState()
    var section by mutableStateOf(initialSection)
    var drillCategory by mutableStateOf(initialDrillCategory)
    var sort by mutableStateOf(AnalyzerSortOrder.SIZE_DESC)
    var categoryFilterQuery by mutableStateOf("")
    var categoryMenu by mutableStateOf(false)
    var batchDeleteConfirm by mutableStateOf(false)
    var cleanAllEmptyConfirm by mutableStateOf(false)
    var externalLaunching by mutableStateOf(false)
    var trackedRootKey by mutableStateOf(initialRootKey)
}

internal fun resetAnalyzerStateForRescan(
    analyzer: FileManagementAnalyzerState,
    inspector: FileInspectorState
) {
    analyzer.selecting.value = false
    analyzer.selected.value = emptySet()
    inspector.entry.value = null
    analyzer.publishDuplicateScan(null)
    analyzer.results.value = null
}

private val ANALYZER_CATEGORY_COLORS = mapOf(
    FileCategory.IMAGE to Color(0xFF9B67CA),
    FileCategory.VIDEO to Color(0xFF4C8BF5),
    FileCategory.AUDIO to Color(0xFF38A88D),
    FileCategory.ARCHIVE to Color(0xFFD28445),
    FileCategory.DOCUMENT to Color(0xFF5C7CFA),
    FileCategory.OTHER to Color(0xFF7E8A9C)
)

@Composable
internal fun ColumnScope.FileManagementAnalyzerPane(
    state: FileManagementAnalyzerUiState,
    current: BrowserLocation,
    stack: List<BrowserLocation>,
    expanded: Boolean,
    reload: Int,
    busy: Boolean,
    writable: Boolean,
    palette: PanelPalette,
    manager: FileManagerIo,
    onFinishInput: () -> Unit,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit,
    onFavorite: (List<BrowserEntry>) -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenEntry: (BrowserEntry) -> Unit,
    onNavigateToDirectory: (List<BrowserLocation>) -> Unit
) {
    val analyzer = state.analyzer
    var statistics by analyzer.statistics
    var duplicateGroups by analyzer.duplicateGroups
    var results by analyzer.results
    var analyzerSelecting by analyzer.selecting
    var analyzerSelected by analyzer.selected
    val inspector = state.inspector

    LaunchedEffect(current.key, expanded, reload) {
        if (!expanded) return@LaunchedEffect
        val cached = withContext(Dispatchers.IO) {
            runCatchingCancellable { manager.cachedScan(current) }.getOrNull()
        }
        if (cached != null) {
            statistics = cached
        } else if (statistics == null && !busy) {
            onRunTask(false) {
                statistics = currentTaskIO {
                    manager.scan(current, force = false) {
                        currentTaskProgress("正在扫描 ${it.visited} 项 / ${it.directories} 目录：${it.current}")
                    }
                }
            }
        }
        if (duplicateGroups == null) {
            val cachedScan = withContext(Dispatchers.IO) {
                runCatchingCancellable { manager.cachedDuplicateScan(current) }.getOrNull()
            }
            if (cachedScan != null) analyzer.publishDuplicateScan(cachedScan)
        }
    }

    LaunchedEffect(inspector.entry.value?.location?.key) {
        val target = inspector.entry.value ?: return@LaunchedEffect
        val loaded = runCatchingCancellable { manager.properties(target) }.onFailure { err ->
            AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "INSPECTOR_PROPS_FAIL", err.message.orEmpty().take(80))
        }.getOrNull()
        currentCoroutineContext().ensureActive()
        if (inspector.entry.value?.location?.key == target.location.key) {
            inspector.properties.value = loaded
        }
    }

    fun openInspector(entry: BrowserEntry) {
        if (busy) return
        onFinishInput()
        inspector.open(entry)
    }

    fun toggleAnalyzerSelect(entry: BrowserEntry) {
        if (busy) return
        val k = entry.location.key
        analyzerSelected = if (k in analyzerSelected) analyzerSelected - k else analyzerSelected + k
    }

    fun startAnalyzerSelect(entry: BrowserEntry) {
        if (busy) return
        analyzerSelecting = true
        analyzerSelected = analyzerSelected + entry.location.key
    }

    val rawCategoryList = remember(statistics, state.drillCategory) {
        state.drillCategory?.let { statistics?.categoryFiles?.get(it) }.orEmpty()
    }
    val filteredCategoryEntries = remember(rawCategoryList, state.categoryFilterQuery, state.sort, current.key) {
        val q = state.categoryFilterQuery.trim()
        val filtered = if (q.isEmpty()) rawCategoryList else rawCategoryList.filter { entry ->
            matchesQuickFilter(entry.name, q) ||
                relativeAnalyzerParentLabel(current, entry).contains(q, ignoreCase = true)
        }
        sortAnalyzerEntries(filtered, state.sort)
    }
    val sortedLargeEntries = remember(statistics?.largeFiles, state.sort) {
        sortAnalyzerEntries(statistics?.largeFiles.orEmpty(), state.sort)
    }
    val sortedApkEntries = remember(statistics?.apkFiles, state.sort) {
        sortAnalyzerEntries(statistics?.apkFiles.orEmpty(), state.sort)
    }
    val analyzerVisibleEntries = remember(
        state.section, state.drillCategory, filteredCategoryEntries,
        sortedLargeEntries, duplicateGroups, sortedApkEntries, results
    ) {
        when {
            state.section == "overview" && state.drillCategory != null -> filteredCategoryEntries
            state.section == "large" -> sortedLargeEntries
            state.section == "duplicates" -> duplicateGroups.orEmpty().flatMap { it.entries }
            state.section == "apk" -> sortedApkEntries
            state.section == "search" -> results?.entries.orEmpty()
            else -> emptyList()
        }
    }
    val analyzerEntryLookup = remember(statistics, duplicateGroups, results, analyzerVisibleEntries) {
        val map = LinkedHashMap<String, BrowserEntry>()
        statistics?.categoryFiles?.values?.forEach { list -> list.forEach { map[it.location.key] = it } }
        statistics?.largeFiles?.forEach { map[it.location.key] = it }
        statistics?.apkFiles?.forEach { map[it.location.key] = it }
        duplicateGroups?.forEach { g -> g.entries.forEach { map[it.location.key] = it } }
        results?.entries?.forEach { map[it.location.key] = it }
        analyzerVisibleEntries.forEach { map[it.location.key] = it }
        map
    }
    val chosenAnalyzerEntries = remember(analyzerSelected, analyzerEntryLookup) {
        analyzerSelected.mapNotNull { analyzerEntryLookup[it] }
    }

    fun handleAnalyzerRowClick(entry: BrowserEntry) {
        if (analyzerSelecting) toggleAnalyzerSelect(entry) else openInspector(entry)
    }

    val listState = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()
    val changeSort: (AnalyzerSortOrder) -> Unit = { order ->
        state.sort = order
        scrollScope.launch { listState.scrollToItem(0) }
    }

    Column(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "analyzer-header") {
                AnalyzerHeaderSummaryCard(
                    current = current,
                    statistics = statistics,
                    busy = busy,
                    palette = palette,
                    categoryColors = ANALYZER_CATEGORY_COLORS,
                    onRescan = {
                        onFinishInput()
                        resetAnalyzerStateForRescan(analyzer, inspector)
                        onRunTask(false) {
                            statistics = currentTaskIO {
                                manager.scan(current, force = true) {
                                    currentTaskProgress("扫描 ${it.visited} 项 / ${it.directories} 目录：${it.current}")
                                }
                            }
                        }
                    },
                    onDrillCategory = { cat ->
                        state.section = "overview"
                        state.drillCategory = cat
                        state.categoryFilterQuery = ""
                        analyzerSelecting = false
                        analyzerSelected = emptySet()
                    }
                )
            }
            item(key = "analyzer-subtabs") {
                AnalyzerSubTabsRow(
                    state = state,
                    statistics = statistics,
                    duplicateGroups = duplicateGroups,
                    palette = palette,
                    onSelectTab = { id ->
                        onFinishInput()
                        if (state.section != id) {
                            state.section = id
                            analyzerSelecting = false
                            analyzerSelected = emptySet()
                        } else if (id == "overview") {
                            state.drillCategory = null
                        }
                        if (id == "duplicates" && duplicateGroups == null && !busy) {
                            onRunTask(false) {
                                val cachedDups = currentTaskIO {
                                    runCatchingCancellable { manager.cachedDuplicateScan(current) }.getOrNull()
                                }
                                val resolved = cachedDups ?: currentTaskIO {
                                    manager.findDuplicateFilesDetailed(current, force = false) {
                                        currentTaskProgress("SHA-256 查重 ${it.visited} 项：${it.current}")
                                    }
                                }
                                analyzer.publishDuplicateScan(resolved)
                                if (resolved.groups.isEmpty()) {
                                    onSetNotice(
                                        if (resolved.truncated) "在查重上限范围内未发现完全相同的重复文件"
                                        else "未发现内容完全相同的重复文件"
                                    )
                                }
                            }
                        }
                    }
                )
            }
            when (state.section) {
                "overview" -> analyzerOverviewSection(
                    state = state, statistics = statistics, rawCategoryList = rawCategoryList,
                    filteredCategoryEntries = filteredCategoryEntries, current = current, busy = busy,
                    palette = palette, categoryColors = ANALYZER_CATEGORY_COLORS,
                    onFinishInput = onFinishInput, onChangeSort = changeSort,
                    onRowClick = ::handleAnalyzerRowClick, onRowLongClick = ::startAnalyzerSelect,
                    onInspect = ::openInspector
                )
                "large" -> analyzerSortedFileListSection(
                    keyPrefix = "large",
                    emptyText = "当前目录下没有大于 10 MB 的大文件。",
                    title = "大文件 (>10 MB · ${sortedLargeEntries.size} 项 · ${fileBytes(sortedLargeEntries.sumOf { it.size ?: 0L })})",
                    trailingHint = "点击查看路径/属性/操作 · 长按多选",
                    entries = sortedLargeEntries, state = state, current = current, busy = busy,
                    palette = palette, onChangeSort = changeSort,
                    onRowClick = ::handleAnalyzerRowClick, onRowLongClick = ::startAnalyzerSelect,
                    onInspect = ::openInspector
                )
                "duplicates" -> analyzerDuplicatesSection(
                    groups = duplicateGroups, analyzer = analyzer, current = current, busy = busy,
                    palette = palette, manager = manager, onSetNotice = onSetNotice, onRunTask = onRunTask,
                    onRowClick = ::handleAnalyzerRowClick, onRowLongClick = ::startAnalyzerSelect,
                    onInspect = ::openInspector
                )
                "apk" -> analyzerSortedFileListSection(
                    keyPrefix = "apk",
                    emptyText = "当前目录下未发现 .apk 安装包文件。",
                    title = "安装包 (${sortedApkEntries.size} 项 · 占用 ${fileBytes(sortedApkEntries.sumOf { it.size ?: 0L })})",
                    trailingHint = "点击可外部安装、查看哈希或删除",
                    entries = sortedApkEntries, state = state, current = current, busy = busy,
                    palette = palette, onChangeSort = changeSort,
                    onRowClick = ::handleAnalyzerRowClick, onRowLongClick = ::startAnalyzerSelect,
                    onInspect = ::openInspector
                )
                "empty" -> analyzerEmptyDirsSection(
                    state = state, emptyDirs = statistics?.emptyDirectories.orEmpty(), current = current,
                    stack = stack, busy = busy, writable = writable, palette = palette, manager = manager,
                    onSetNotice = onSetNotice, onRunTask = onRunTask, onNavigateToDirectory = onNavigateToDirectory
                )
                "search" -> analyzerSearchSection(
                    state = state, results = results, current = current, stack = stack, busy = busy,
                    palette = palette, manager = manager, onFinishInput = onFinishInput, onRunTask = onRunTask,
                    onToggleSelect = ::toggleAnalyzerSelect, onStartSelect = ::startAnalyzerSelect,
                    onInspect = ::openInspector, onNavigateToDirectory = onNavigateToDirectory
                )
            }
        }
        if (analyzerSelecting) {
            AnalyzerSelectionBottomBar(
                section = state.section, duplicateGroups = duplicateGroups,
                visibleEntries = analyzerVisibleEntries, chosenEntries = chosenAnalyzerEntries,
                selectedKeys = analyzerSelected, busy = busy, writable = writable, palette = palette,
                onUpdateSelected = { analyzerSelected = it }, onFavorite = onFavorite,
                onRequestBatchDelete = { state.batchDeleteConfirm = true },
                onExitSelection = { analyzerSelecting = false; analyzerSelected = emptySet() }
            )
        }
    }
}
