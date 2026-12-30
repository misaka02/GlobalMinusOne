package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.FileBrowserConfig
import com.example.globalminusone.data.FileBrowserSortOrder
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.DirectoryChangeSignal
import com.example.globalminusone.system.file.FileCategory
import com.example.globalminusone.system.file.FileSearchCursor
import com.example.globalminusone.system.file.FileSearchResult
import com.example.globalminusone.system.file.browserEntryCountLabel
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.shared.GmoTextButton
import com.example.globalminusone.ui.shared.GmoTextField

private val QUICK_FILTER_PRESETS = listOf(
    "全部" to "",
    "安装包" to "*.apk,*.aab",
    "压缩包" to "*.zip,*.7z,*.rar,*.tar,*.gz",
    "图片" to "*.jpg,*.jpeg,*.png,*.webp,*.gif",
    "音视频" to "*.mp4,*.mkv,*.mp3,*.flac,*.wav",
    "文本/代码" to "*.txt,*.md,*.json,*.xml,*.log"
)

private val QUICK_CATEGORIES = listOf(
    "全部" to FileCategory.ALL,
    "图片" to FileCategory.IMAGE,
    "视频" to FileCategory.VIDEO,
    "音频" to FileCategory.AUDIO,
    "文档" to FileCategory.DOCUMENT,
    "压缩包" to FileCategory.ARCHIVE
)

internal data class DirectoryContentState(
    val location: BrowserLocation,
    val config: FileBrowserConfig,
    val entries: List<BrowserEntry>,
    val shownEntries: List<BrowserEntry>,
    val activeResults: FileSearchResult?,
    val loading: Boolean,
    val error: String?,
    val message: String?,
    val compact: Boolean,
    val currentWritable: Boolean,
    val selectingFiles: Boolean,
    val selectedFileKeys: Set<String>,
    val selectionOperable: Boolean,
    val otherSide: String,
    val quickFilterOpen: Boolean,
    val quickFilter: String,
    val searchOpen: Boolean,
    val search: String,
    val searchSubdirectories: Boolean,
    val searchRegex: Boolean,
    val finding: Boolean,
    val findProgress: String,
    val findError: String?,
    val categoryFilter: FileCategory,
    val directoryObservation: DirectoryChangeSignal,
    val transferBusy: Boolean
)

internal data class DirectoryContentCallbacks(
    val onQuickFilterChange: (String) -> Unit,
    val onCloseQuickFilter: () -> Unit,
    val onToggleQuickFilter: () -> Unit,
    val onSearchChange: (String) -> Unit,
    val onSearchFocusChange: (Boolean) -> Unit,
    val onSubmitSearch: () -> Unit,
    val onOpenSearchOptions: () -> Unit,
    val onCancelSearch: () -> Unit,
    val onContinueSearch: (FileSearchCursor) -> Unit,
    val onClearSearch: () -> Unit,
    val onCycleSortOrder: () -> Unit,
    val onToggleSortDirection: () -> Unit,
    val onSelectCategory: (FileCategory) -> Unit,
    val onToggleApkFilter: () -> Unit,
    val onOpenStorageAnalyzer: () -> Unit,
    val onRefresh: () -> Unit,
    val onCancelTransfer: () -> Unit,
    val onGoBack: () -> Unit,
    val onToggleEntrySelection: (BrowserEntry) -> Unit,
    val onEntryAction: (BrowserEntry, String) -> Unit,
    val onOpenEntry: (BrowserEntry) -> Unit,
    val onCopySelected: () -> Unit,
    val onMoveSelected: () -> Unit,
    val onDeleteSelected: () -> Unit,
    val onOpenSelectionMenu: () -> Unit
)

@Composable
internal fun FileBrowserDirectoryContent(
    state: DirectoryContentState,
    callbacks: DirectoryContentCallbacks,
    palette: PanelPalette,
    fileListState: LazyListState,
    filterFocusRequester: FocusRequester,
    searchFocusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    browserNotices: @Composable () -> Unit
) {
    val rowDensity = LocalDensity.current
    var measuredRowHeight by remember(state.compact, rowDensity.fontScale, state.selectingFiles) {
        mutableFloatStateOf(if (state.compact) 44f else 48f)
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        var editorHeightDp by remember { mutableFloatStateOf(0f) }
        val selectionColumns = fileBrowserToolbarColumns(maxWidth.value, rowDensity.fontScale, 4)
        var selectionToolbarHeightDp by remember(selectionColumns, rowDensity.fontScale) {
            mutableFloatStateOf(((4 + selectionColumns - 1) / selectionColumns) * 56f * rowDensity.fontScale.coerceAtLeast(1f))
        }
        val controlsHeight = fileBrowserControlsHeightDp(
            maxHeight.value, state.selectingFiles, measuredRowHeight, editorHeightDp, selectionToolbarHeightDp
        ).dp
        Column(Modifier.fillMaxSize()) {
            DirectoryEditorsHeader(
                state = state,
                callbacks = callbacks,
                filterFocusRequester = filterFocusRequester,
                searchFocusRequester = searchFocusRequester,
                onMeasuredHeight = { editorHeightDp = with(rowDensity) { it.toDp().value } }
            )
            DirectoryControlsStrip(
                state = state,
                callbacks = callbacks,
                palette = palette,
                maxHeight = controlsHeight
            )
            DirectoryEntryLazyList(
                state = state,
                callbacks = callbacks,
                fileListState = fileListState,
                onMeasuredRowHeight = { px ->
                    measuredRowHeight = maxOf(measuredRowHeight, with(rowDensity) { px.toDp().value })
                },
                modifier = Modifier.weight(1f),
                browserNotices = browserNotices
            )
            if (state.selectingFiles) {
                DirectorySelectionFooter(
                    state = state,
                    callbacks = callbacks,
                    onMeasuredHeight = { selectionToolbarHeightDp = with(rowDensity) { it.toDp().value } }
                )
            }
        }
    }
}

@Composable
private fun DirectoryEditorsHeader(
    state: DirectoryContentState,
    callbacks: DirectoryContentCallbacks,
    filterFocusRequester: FocusRequester,
    searchFocusRequester: FocusRequester,
    onMeasuredHeight: (Int) -> Unit
) {
    Column(Modifier.fillMaxWidth().onSizeChanged { onMeasuredHeight(it.height) }) {
        if ((state.quickFilterOpen || state.quickFilter.isNotBlank()) && !state.selectingFiles) {
            QuickFilterEditorBar(
                quickFilter = state.quickFilter,
                focusRequester = filterFocusRequester,
                onValueChange = callbacks.onQuickFilterChange,
                onClose = callbacks.onCloseQuickFilter
            )
        }
        if (state.searchOpen && !state.selectingFiles) {
            DirectorySearchField(
                state = state,
                focusRequester = searchFocusRequester,
                onValueChange = callbacks.onSearchChange,
                onFocusChange = callbacks.onSearchFocusChange,
                onSubmit = callbacks.onSubmitSearch,
                onOpenOptions = callbacks.onOpenSearchOptions
            )
        }
    }
}

@Composable
private fun DirectorySelectionFooter(
    state: DirectoryContentState,
    callbacks: DirectoryContentCallbacks,
    onMeasuredHeight: (Int) -> Unit
) {
    Box(Modifier.fillMaxWidth().onSizeChanged { onMeasuredHeight(it.height) }) {
        FileWorkspaceBottomBar(
            listOf(
                FileWorkspaceAction("复制到${state.otherSide}", Icons.ContentCopy, state.selectionOperable, onClick = callbacks.onCopySelected),
                FileWorkspaceAction("移动到${state.otherSide}", Icons.SwapHoriz, state.selectionOperable && state.currentWritable, onClick = callbacks.onMoveSelected),
                FileWorkspaceAction("删除", Icons.Delete, state.selectedFileKeys.isNotEmpty() && state.currentWritable, destructive = true, onClick = callbacks.onDeleteSelected),
                FileWorkspaceAction("更多", Icons.MoreVert, onClick = callbacks.onOpenSelectionMenu)
            )
        )
    }
}

@Composable
private fun QuickFilterEditorBar(
    quickFilter: String,
    focusRequester: FocusRequester,
    onValueChange: (String) -> Unit,
    onClose: () -> Unit
) {
    val gmo = GmoTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GmoTextField(
                value = quickFilter,
                onValueChange = onValueChange,
                singleLine = true,
                modifier = Modifier.weight(1f).focusRequester(focusRequester),
                textStyle = GmoTypography.hint.copy(fontSize = 12.sp),
                placeholder = { Text("当前目录过滤：名称或 *.apk", fontSize = 11.sp, maxLines = 1) },
                leadingIcon = { Icon(Icons.FilterList, null, Modifier.size(16.dp)) },
                trailingIcon = {
                    IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Close, "取消即时过滤", Modifier.size(18.dp))
                    }
                }
            )
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(QUICK_FILTER_PRESETS, key = { it.first }) { (label, expr) ->
                val activeChip = quickFilter.trim() == expr
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (activeChip) gmo.accentSoft else gmo.surfaceWell,
                    modifier = Modifier.clickable { onValueChange(expr) }
                ) {
                    Text(
                        text = label,
                        fontSize = 10.sp,
                        color = if (activeChip) gmo.accentText else gmo.textSecondary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DirectorySearchField(
    state: DirectoryContentState,
    focusRequester: FocusRequester,
    onValueChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onOpenOptions: () -> Unit
) {
    GmoTextField(
        value = state.search,
        onValueChange = onValueChange,
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .padding(horizontal = 8.dp)
            .onFocusChanged { onFocusChange(it.isFocused) },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
        label = {
            Text(
                "${if (state.searchSubdirectories) "含子目录·输入后自动查找" else "当前目录"} · ${if (state.searchRegex) "正则RE2" else "普通"} · ${state.location.title}",
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        textStyle = GmoTypography.hint.copy(fontSize = if (state.compact) 12.sp else 16.sp),
        placeholder = { Text("搜索名称", maxLines = 1, fontSize = if (state.compact) 12.sp else 16.sp) },
        leadingIcon = {
            IconButton(onClick = onSubmit, enabled = !state.finding) {
                Icon(Icons.Search, "开始文件查找")
            }
        },
        trailingIcon = {
            GmoTextButton(onClick = onOpenOptions) {
                Text("选项", fontSize = if (state.compact) 12.sp else 14.sp)
            }
        }
    )
}

@Composable
private fun DirectoryControlsStrip(
    state: DirectoryContentState,
    callbacks: DirectoryContentCallbacks,
    palette: PanelPalette,
    maxHeight: androidx.compose.ui.unit.Dp
) {
    val controlsScroll = rememberScrollState()
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .ownPanelScrollGestures(
                true,
                canScrollVertically = { dy ->
                    fileListCanScroll(dy, controlsScroll.canScrollBackward, controlsScroll.canScrollForward)
                }
            )
            .verticalScroll(controlsScroll)
    ) {
        if (!state.selectingFiles) {
            DirectoryObservationRow(state.directoryObservation, palette, callbacks.onRefresh)
            DirectoryFilterChipsRow(state, callbacks, palette)
        }
        DirectorySearchStatusStrip(state, callbacks)
    }
}

@Composable
private fun DirectoryObservationRow(
    observation: DirectoryChangeSignal,
    palette: PanelPalette,
    onRefresh: () -> Unit
) {
    val label = when (observation) {
        DirectoryChangeSignal.LOCAL_READY -> "正在监听当前目录变更"
        DirectoryChangeSignal.PROVIDER_READY -> "已监听目录通知；未同步时请刷新"
        else -> "此位置无法自动同步，请手动刷新"
    }
    Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            Modifier.weight(1f),
            fontSize = 10.sp,
            color = palette.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        GmoTextButton(onClick = onRefresh) { Text("刷新", fontSize = 11.sp) }
    }
}

@Composable
private fun DirectoryFilterChip(
    label: String,
    active: Boolean,
    accentColor: Color,
    inactiveColor: Color,
    containerColor: Color = GmoTheme.colors.surfaceWell,
    activeContainerColor: Color = accentColor.copy(alpha = 0.16f),
    boldWhenActive: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (active) activeContainerColor else containerColor
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = if (active && boldWhenActive) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) accentColor else inactiveColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun DirectoryFilterChipsRow(
    state: DirectoryContentState,
    callbacks: DirectoryContentCallbacks,
    palette: PanelPalette
) {
    val gmo = GmoTheme.colors
    val apkColor = Color(0xFF34A853)
    val apkActive = state.quickFilter.trim() == "*.apk,*.aab"
    val wildcardActive = state.quickFilterOpen || (state.quickFilter.isNotBlank() && !apkActive)
    LazyRow(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item(key = "sort-chip") {
            DirectoryFilterChip(
                label = "⇅ ${state.config.sortOrder.label}",
                active = false,
                accentColor = gmo.accentText,
                inactiveColor = gmo.accentText,
                containerColor = gmo.accentSoft,
                onClick = callbacks.onCycleSortOrder
            )
        }
        item(key = "sort-dir-chip") {
            DirectoryFilterChip(
                label = sortDirectionLabel(state.config.sortOrder, state.config.sortDescending),
                active = state.config.sortDescending,
                accentColor = gmo.accentText,
                inactiveColor = gmo.textSecondary,
                containerColor = gmo.surfaceControl,
                activeContainerColor = gmo.accentSoft,
                onClick = callbacks.onToggleSortDirection
            )
        }
        items(QUICK_CATEGORIES, key = { "cat-${it.second.name}" }) { (label, cat) ->
            val selectedCat = state.categoryFilter == cat && state.quickFilter.isBlank()
            DirectoryFilterChip(
                label = label,
                active = selectedCat,
                accentColor = gmo.accentText,
                inactiveColor = palette.textSecondary,
                activeContainerColor = gmo.accentSoft,
                onClick = { callbacks.onSelectCategory(cat) }
            )
        }
        item(key = "apk-filter-chip") {
            DirectoryFilterChip(
                label = "安装包",
                active = apkActive,
                accentColor = apkColor,
                inactiveColor = palette.textSecondary,
                onClick = callbacks.onToggleApkFilter
            )
        }
        item(key = "wildcard-toggle-chip") {
            DirectoryFilterChip(
                label = "*.ext过滤",
                active = wildcardActive,
                accentColor = gmo.accentText,
                inactiveColor = palette.textSecondary,
                activeContainerColor = gmo.accentSoft,
                boldWhenActive = false,
                onClick = callbacks.onToggleQuickFilter
            )
        }
        item(key = "analyze-dir-chip") {
            DirectoryFilterChip(
                label = "存储分析",
                active = false,
                accentColor = gmo.accentText,
                inactiveColor = gmo.accentText,
                containerColor = gmo.surfaceControl,
                onClick = callbacks.onOpenStorageAnalyzer
            )
        }
    }
}

private fun sortDirectionLabel(order: FileBrowserSortOrder, descending: Boolean): String = when (order) {
    FileBrowserSortOrder.NAME -> if (descending) "↓ Z→A" else "↑ A→Z"
    FileBrowserSortOrder.MODIFIED -> if (descending) "↑ 旧→新" else "↓ 新→旧"
    FileBrowserSortOrder.SIZE -> if (descending) "↑ 小→大" else "↓ 大→小"
}

@Composable
private fun DirectorySearchStatusStrip(
    state: DirectoryContentState,
    callbacks: DirectoryContentCallbacks
) {
    val gmo = GmoTheme.colors
    Column(Modifier.fillMaxWidth()) {
        if (state.finding) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(state.findProgress.ifBlank { "查找中…" }, Modifier.weight(1f).padding(horizontal = 8.dp), fontSize = 10.sp, maxLines = 1)
                GmoTextButton(onClick = callbacks.onCancelSearch) { Text("取消查找") }
            }
        }
        state.findError?.let {
            Text(it, Modifier.padding(horizontal = 8.dp), color = gmo.destructive, fontSize = 11.sp, maxLines = 3)
        }
        val shownResults = state.activeResults?.takeUnless { state.compact && state.selectingFiles }
        if (shownResults != null) {
            ActiveSearchResultsBar(shownResults, state.compact, state.finding, callbacks.onContinueSearch, callbacks.onClearSearch)
        }
        state.activeResults?.limitReason?.let {
            Text("$it；扫描未完成，请继续查找", Modifier.padding(horizontal = 8.dp), fontSize = 10.sp)
        }
        if (state.transferBusy) {
            GmoTextButton(onClick = callbacks.onCancelTransfer) { Text("取消文件操作") }
        }
    }
}

@Composable
private fun ActiveSearchResultsBar(
    result: FileSearchResult,
    compact: Boolean,
    finding: Boolean,
    onContinueSearch: (FileSearchCursor) -> Unit,
    onClearSearch: () -> Unit
) {
    val tail = if (result.limited) "还有更多" else "遍历结束"
    val summary = if (compact) {
        "${result.entries.size}项 · $tail · 不可读${result.skippedDirectories}"
    } else {
        "本页${result.entries.size}项 · $tail · 不可访问目录${result.skippedDirectories}"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(summary, Modifier.weight(1f).padding(start = 8.dp), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        result.continuation?.let { cursor ->
            GmoTextButton(onClick = { onContinueSearch(cursor) }, enabled = !finding) { Text("继续查找", fontSize = 11.sp) }
        }
        if (compact) {
            IconButton(onClick = onClearSearch) { Icon(Icons.Close, "返回目录", Modifier.size(18.dp)) }
        } else {
            GmoTextButton(onClick = onClearSearch) { Text("返回目录") }
        }
    }
}

private fun resolveDirectoryEmptyText(state: DirectoryContentState): String = when {
    state.activeResults?.limited == true -> "扫描尚未完成，请点「继续查找」；当前批次没有匹配结果"
    state.error != null -> "无法读取此目录，可返回上级或刷新重试"
    else -> fileBrowserEmptyMessage(
        state.entries, state.config.showHidden, state.search, state.quickFilter,
        state.categoryFilter, state.activeResults != null
    )
}

@Composable
private fun DirectoryEntryLazyList(
    state: DirectoryContentState,
    callbacks: DirectoryContentCallbacks,
    fileListState: LazyListState,
    onMeasuredRowHeight: (Int) -> Unit,
    modifier: Modifier = Modifier,
    browserNotices: @Composable () -> Unit
) {
    val waitingRecursiveSearch = state.searchOpen && state.searchSubdirectories &&
        state.search.isNotBlank() && state.activeResults == null
    LazyColumn(
        modifier = modifier
            .fillMaxWidth()
            .ownPanelScrollGestures(
                true,
                canScrollVertically = { dy ->
                    fileListCanScroll(dy, fileListState.canScrollBackward, fileListState.canScrollForward)
                }
            ),
        state = fileListState,
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        if (state.message != null || state.error != null) {
            item(key = "directory-notices") { browserNotices() }
        }
        when {
            state.loading -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().heightIn(min = 140.dp)) {
                    BrowserMessage("正在读取目录…", true, "取消加载", callbacks.onGoBack)
                }
            }
            waitingRecursiveSearch -> item(key = "search-status") {
                Box(Modifier.fillMaxWidth().heightIn(min = 140.dp)) {
                    BrowserMessage(if (state.finding) "正在查找子目录…" else "子目录查找尚未完成，请提交或重试", state.finding)
                }
            }
            state.shownEntries.isEmpty() -> item(key = "empty") {
                Text(resolveDirectoryEmptyText(state), Modifier.fillMaxWidth().padding(24.dp), color = GmoTheme.colors.textSecondary)
            }
            else -> directoryEntriesItems(state, callbacks, onMeasuredRowHeight)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.directoryEntriesItems(
    state: DirectoryContentState,
    callbacks: DirectoryContentCallbacks,
    onMeasuredRowHeight: (Int) -> Unit
) {
    if (!state.compact) {
        item(key = "entry-count") {
            Text(
                browserEntryCountLabel(
                    state.shownEntries, state.search, state.quickFilter,
                    state.categoryFilter, state.activeResults != null
                ),
                Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                style = GmoTypography.hint,
                color = GmoTheme.colors.textSecondary
            )
        }
    }
    items(
        state.shownEntries,
        key = { it.location.key },
        contentType = { if (it.isDirectory) "dir" else "file" }
    ) { entry ->
        FileEntryRow(
            entry = entry,
            compact = state.compact,
            onMeasuredHeight = onMeasuredRowHeight,
            canModify = state.currentWritable && entry.blockedReason == null,
            selectionMode = state.selectingFiles,
            isSelected = entry.location.key in state.selectedFileKeys,
            onToggle = { callbacks.onToggleEntrySelection(entry) },
            onAction = { action -> callbacks.onEntryAction(entry, action) },
            onClick = { callbacks.onOpenEntry(entry) }
        )
    }
}
