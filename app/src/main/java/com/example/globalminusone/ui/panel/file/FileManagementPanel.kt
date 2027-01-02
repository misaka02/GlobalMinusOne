package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileBrowserIo
import com.example.globalminusone.system.file.FileCategory
import com.example.globalminusone.system.file.FileChecksums
import com.example.globalminusone.system.file.FileManagerIo
import com.example.globalminusone.system.file.FileProperties
import com.example.globalminusone.system.file.StorageVolumeInfo
import com.example.globalminusone.system.file.bookmark
import com.example.globalminusone.system.file.location
import com.example.globalminusone.system.file.supportsTextEditing
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelAlertDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal enum class DirectoryWriteAccess {
    CHECKING,
    WRITABLE,
    READ_ONLY
}

internal fun canCloseFileManagementToBrowser(busy: Boolean): Boolean = !busy

internal fun resolveFileDirectoryStatusLabel(rowsCount: Int, access: DirectoryWriteAccess): String {
    val perm = when (access) {
        DirectoryWriteAccess.CHECKING -> "检测权限中"
        DirectoryWriteAccess.WRITABLE -> "可管理"
        DirectoryWriteAccess.READ_ONLY -> "只读"
    }
    return "$rowsCount 项 · $perm"
}

/**
 * Resolves definitive write access for an initial action so a fast directory cache hit
 * never misclassifies a still-checking writable directory as read-only.
 */
internal suspend fun resolveDirectoryWriteAccessForInitialAction(
    currentAccess: DirectoryWriteAccess,
    checkWritable: suspend () -> Boolean
): DirectoryWriteAccess = when (currentAccess) {
    DirectoryWriteAccess.WRITABLE -> DirectoryWriteAccess.WRITABLE
    DirectoryWriteAccess.READ_ONLY -> DirectoryWriteAccess.READ_ONLY
    DirectoryWriteAccess.CHECKING -> if (checkWritable()) DirectoryWriteAccess.WRITABLE else DirectoryWriteAccess.READ_ONLY
}

internal suspend fun verifyAndOpenFileManagementEntry(
    entry: BrowserEntry,
    checkRead: suspend (BrowserLocation) -> Unit
): Result<BrowserEntry> = runCatchingCancellable {
    checkRead(entry.location)
    entry
}

internal fun fileBytes(bytes: Long?): String {
    if (bytes == null) return "未知"
    var value = bytes.toDouble()
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    return String.format(Locale.ROOT, "%.1f %s", value, units[index])
}

internal fun storageCapacityText(volume: StorageVolumeInfo): String {
    val total = volume.total
    val free = volume.available
    val used = if (total != null && free != null && free in 0..total) total - free else null
    val ratio = if (total != null && total > 0 && used != null) {
        String.format(Locale.ROOT, "%.1f%%", used.toDouble() * 100 / total)
    } else "未知"
    return "总容量 ${fileBytes(total)} · 可用 ${fileBytes(free)}\n已用/预留 ${fileBytes(used)}（$ratio，含系统及不可访问空间）"
}

internal data class TransferClipboard(val entries: List<BrowserEntry>, val parent: BrowserLocation, val move: Boolean)

/** All tools stay in the existing opaque file window, including confirmations and destination picking. */
@Suppress("CognitiveComplexMethod", "CyclomaticComplexMethod", "MutableStateParam", "TooGenericExceptionCaught")
@Composable
internal fun FileManagementPanel(
    repository: MinusOneRepository,
    browser: FileBrowserIo,
    initialLocation: BrowserLocation?,
    initialStack: List<BrowserLocation>? = null,
    initialTab: String = "管理",
    initialEntry: BrowserEntry? = null,
    initialEntries: List<BrowserEntry> = emptyList(),
    initialAction: String? = null,
    initialAnalyzerSection: String = "overview",
    initialDrillCategory: FileCategory? = null,
    onAnalyzerStateChanged: (String, FileCategory?) -> Unit = { _, _ -> },
    clipboardState: MutableState<TransferClipboard?>,
    onBackHandler: ((() -> Unit)?) -> Unit = {},
    onWindowCloseHandler: (FileWindowCloseRequest?) -> Unit = {},
    onEditingChanged: (Boolean) -> Unit = {},
    onClose: (List<BrowserLocation>) -> Unit,
    onOpen: (BrowserEntry, List<BrowserLocation>) -> Unit,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    fun finishInput() {
        focusManager.clearFocus(force = true)
        keyboard?.hide()
    }
    val manager = remember(context, browser) { FileManagerIo(context, browser) }
    val expanded by repository.isPanelExpanded.collectAsState()
    val config = observeFileBrowserConfig(repository)
    val scope = rememberCoroutineScope()
    val latestChanged by rememberUpdatedState(onChanged)
    val tasks = remember(scope, manager) { FileManagementTaskSession(scope) { latestChanged() } }
    val analyzer = tasks.analyzer
    var tab by remember { mutableStateOf(initialTab) }
    var stack by remember { mutableStateOf(initialStack ?: initialLocation?.let { listOf(it) } ?: emptyList()) }
    val current = stack.lastOrNull()
    val directory = remember(browser) { FileBrowserDirectoryState(Dispatchers.IO, Dispatchers.Default) }
    var rows by directory.entries
    var rowsLoading by directory.loading
    var rowsLocationKey by directory.locationKey
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selecting by remember { mutableStateOf(false) }
    var reload by tasks.reload
    val busy by tasks.busy
    var openingEntry by remember { mutableStateOf(false) }
    val effectiveBusy = busy || openingEntry
    var notice by tasks.notice
    var noticeExpanded by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var actionsMenuOpen by remember { mutableStateOf(false) }
    val progress by tasks.progress
    var form by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }
    var properties by remember { mutableStateOf<FileProperties?>(null) }
    var checksums by remember { mutableStateOf<FileChecksums?>(null) }
    var hashCompareInput by remember { mutableStateOf("") }
    var clipboard by clipboardState
    val analyzerUi = remember(tasks, initialAnalyzerSection, initialDrillCategory) {
        FileManagementAnalyzerUiState(tasks, initialAnalyzerSection, initialDrillCategory, current?.key)
    }
    var volumes by remember { mutableStateOf<List<StorageVolumeInfo>>(emptyList()) }
    var pendingInitial by remember { mutableStateOf(initialAction != null) }
    var textEntry by remember { mutableStateOf<BrowserEntry?>(null) }
    var newText by remember { mutableStateOf(false) }
    var pathInputOpen by remember { mutableStateOf(false) }
    var pathInput by remember { mutableStateOf("") }
    var pathInputError by remember { mutableStateOf<String?>(null) }
    var navigationMenu by remember { mutableStateOf(false) }
    var clearRecentRequested by remember { mutableStateOf(false) }
    var editorBack by remember { mutableStateOf<(() -> Unit)?>(null) }
    var editorWindowClose by remember { mutableStateOf<FileWindowCloseRequest?>(null) }

    SideEffect {
        onEditingChanged(newText || textEntry != null || effectiveBusy)
        onAnalyzerStateChanged(analyzerUi.section, analyzerUi.drillCategory)
    }
    val requestWindowClose by rememberUpdatedState<FileWindowCloseRequest> { allowed, cancelled ->
        if (!effectiveBusy) {
            val editor = editorWindowClose
            if (newText || textEntry != null) editor?.invoke(allowed, cancelled) ?: cancelled()
            else { finishInput(); allowed() }
        } else cancelled()
    }
    DisposableEffect(Unit) {
        onWindowCloseHandler { allowed, cancelled -> requestWindowClose(allowed, cancelled) }
        onDispose { onWindowCloseHandler(null); onEditingChanged(false) }
    }
    val requestBack by rememberUpdatedState<() -> Unit> {
        val inspector = analyzerUi.inspector
        when {
            effectiveBusy -> Unit
            editorBack != null -> editorBack?.invoke()
            clearRecentRequested -> clearRecentRequested = false
            pathInputOpen -> { finishInput(); pathInputOpen = false }
            actionsMenuOpen -> actionsMenuOpen = false
            navigationMenu -> navigationMenu = false
            analyzerUi.categoryMenu -> analyzerUi.categoryMenu = false
            analyzerUi.batchDeleteConfirm -> analyzerUi.batchDeleteConfirm = false
            analyzerUi.cleanAllEmptyConfirm -> analyzerUi.cleanAllEmptyConfirm = false
            inspector.renameMode.value || inspector.deleteConfirm.value -> {
                finishInput(); inspector.renameMode.value = false; inspector.deleteConfirm.value = false
            }
            inspector.entry.value != null -> {
                finishInput(); inspector.entry.value = null; inspector.properties.value = null; inspector.checksums.value = null
            }
            form != null || properties != null || checksums != null -> { finishInput(); form = null; properties = null; checksums = null }
            tab == "分析查找" && analyzer.selecting.value -> { analyzer.selecting.value = false; analyzer.selected.value = emptySet() }
            tab == "分析查找" && analyzerUi.section == "overview" && analyzerUi.drillCategory != null -> {
                finishInput(); analyzerUi.drillCategory = null; analyzerUi.categoryFilterQuery = ""
            }
            selecting -> { selecting = false; selected = emptySet() }
            tab != "管理" -> {
                finishInput(); tasks.cancel()
                if (initialTab == "分析查找" && tab == "分析查找") onClose(stack) else tab = "管理"
            }
            else -> { finishInput(); tasks.cancel(); onClose(stack) }
        }
    }
    DisposableEffect(Unit) {
        onBackHandler { requestBack() }
        onDispose { onBackHandler(null) }
    }

    val chosen = rows.filter { it.location.key in selected }
    val writeAccess by produceState(DirectoryWriteAccess.CHECKING, current?.key, reload, expanded) {
        if (current == null) {
            value = DirectoryWriteAccess.READ_ONLY
        } else if (!expanded) {
            value = DirectoryWriteAccess.CHECKING
        } else {
            value = DirectoryWriteAccess.CHECKING
            val canWrite = runCatchingCancellable {
                withContext(Dispatchers.IO) { manager.canWrite(current) }
            }.getOrDefault(false)
            value = if (canWrite) DirectoryWriteAccess.WRITABLE else DirectoryWriteAccess.READ_ONLY
        }
    }
    val writable = writeAccess == DirectoryWriteAccess.WRITABLE

    fun runTask(mutates: Boolean = false, block: suspend FileManagementTaskSession.Task.() -> Unit) {
        if (effectiveBusy) return
        tasks.run(mutates, expectedRootKey = current?.key, block = block)
    }
    fun closeToBrowser() {
        if (canCloseFileManagementToBrowser(effectiveBusy)) {
            finishInput()
            tasks.cancel()
            onClose(stack)
        }
    }
    fun rememberVisit(entry: BrowserEntry) {
        val saved = entry.location.bookmark(entry.isDirectory, entry.mimeType)
        repository.updateFileBrowserConfig { it.copy(recent = (listOf(saved) + it.recent.filterNot { b -> b.location().key == entry.location.key }).take(30)) }
    }
    fun openEntry(entry: BrowserEntry, switchToManageOnDirectorySuccess: Boolean = false) {
        if (effectiveBusy) return
        openingEntry = true
        scope.launch {
            try {
                val res = verifyAndOpenFileManagementEntry(entry) { loc ->
                    withContext(Dispatchers.IO) { manager.checkRead(loc) }
                }
                res.onSuccess { verified ->
                    rememberVisit(verified)
                    if (verified.isDirectory) {
                        stack = if (tab == "管理") stack + verified.location else listOf(verified.location)
                        selected = emptySet()
                        if (switchToManageOnDirectorySuccess) tab = "管理"
                    } else {
                        onOpen(verified, stack)
                    }
                }.onFailure { e ->
                    notice = e.message ?: "访问失败，请重新授权"
                }
            } finally {
                openingEntry = false
            }
        }
    }
    fun favorite(entries: List<BrowserEntry>) {
        repository.updateFileBrowserConfig { previous ->
            val existing = previous.favorites.associateBy { it.location().key }.toMutableMap()
            entries.forEach { entry -> existing[entry.location.key] = entry.location.bookmark(entry.isDirectory, entry.mimeType) }
            previous.copy(favorites = existing.values.toList())
        }
        notice = "已收藏 ${entries.size} 项"
    }
    fun changeTab(value: String) {
        if (effectiveBusy) return
        finishInput()
        tab = value; form = null; properties = null; selected = emptySet(); selecting = false
    }
    fun toggleEntry(entry: BrowserEntry) {
        if (effectiveBusy) return
        selected = if (entry.location.key in selected) selected - entry.location.key else selected + entry.location.key
    }
    fun selectEntry(entry: BrowserEntry) {
        if (effectiveBusy) return
        selecting = true; selected = selected + entry.location.key
    }
    fun submitPath() {
        if (effectiveBusy) return
        val plan = runCatchingCancellable { FileWorkspacePathPolicy.plan(pathInput, stack) }
            .getOrElse { e -> pathInputError = e.message ?: "路径无效"; return }
        finishInput(); pathInputOpen = false
        runTask {
            stack = currentTaskIO { resolveFileWorkspacePath(plan) { browser.list(it) } }
            selected = emptySet(); selecting = false; tab = "管理"
        }
    }
    fun navigateFromAnalyzer(targetStack: List<BrowserLocation>) {
        if (effectiveBusy) return
        if (initialTab == "分析查找") onClose(targetStack)
        else { stack = targetStack; tab = "管理" }
    }
    fun sheetAction(title: String, icon: ImageVector, enabled: Boolean = true, destructive: Boolean = false, action: () -> Unit) =
        FileWorkspaceAction(title, icon, enabled && !effectiveBusy, destructive) { actionsMenuOpen = false; action() }
    val toolActions = listOf(
        sheetAction("新建文件夹", Icons.Folder, writable) { input = ""; form = "new" },
        sheetAction("新建文本", Icons.EditNote, writable) { newText = true },
        sheetAction(if (selecting) "退出多选" else "多选", Icons.Checklist, current != null) { selecting = !selecting; selected = emptySet() },
        sheetAction(if (rows.isNotEmpty() && selected.size == rows.size) "取消全选" else "全选", Icons.Check, rows.isNotEmpty()) {
            selecting = true; selected = if (selected.size == rows.size) emptySet() else rows.map { it.location.key }.toSet()
        },
        sheetAction("重命名", Icons.Edit, chosen.size == 1 && writable) { input = chosen.single().name; form = "rename" },
        sheetAction("编辑文本", Icons.EditNote, chosen.size == 1 && supportsTextEditing(chosen.single())) { textEntry = chosen.single() },
        sheetAction("删除所选", Icons.Delete, chosen.isNotEmpty() && writable, destructive = true) { form = "delete" },
        sheetAction("校验和 (MD5/SHA256)", Icons.Fingerprint, chosen.size == 1 && !chosen.single().isDirectory) {
            val target = chosen.single()
            runTask {
                properties = currentTaskIO { manager.properties(target) }
                checksums = currentTaskIO { manager.calculateChecksums(target) { bytes -> currentTaskProgress("计算哈希 ${fileBytes(bytes)}") } }
            }
        },
        sheetAction("属性", Icons.Settings, chosen.size == 1) { runTask { checksums = null; properties = currentTaskIO { manager.properties(chosen.single()) } } },
        sheetAction("收藏所选", Icons.Checklist, chosen.isNotEmpty()) { favorite(chosen) },
        sheetAction("收藏当前目录", Icons.Add, current != null) {
            current?.let { favorite(listOf(BrowserEntry(it, it.title, true, "vnd.android.document/directory", null, null))) }
        },
        sheetAction("分析与查找", Icons.Search, current != null) { changeTab("分析查找") },
        sheetAction("最近与收藏", Icons.History) { changeTab("最近收藏") },
        sheetAction("刷新", Icons.Refresh, current != null) { reload++ },
        sheetAction("存储位置", Icons.Storage) { stack = emptyList(); selected = emptySet(); selecting = false; tab = "管理" },
        sheetAction("操作说明", Icons.Settings) { showHelp = !showHelp }
    )
    DisposableEffect(tasks, current?.key, expanded) {
        tasks.bindRoot(current?.key, expanded)
        onDispose { directory.invalidate(); tasks.bindRoot(null, false) }
    }
    LaunchedEffect(current?.key) {
        if (analyzerUi.trackedRootKey != current?.key) {
            analyzerUi.trackedRootKey = current?.key
            analyzer.statistics.value = current?.let { withContext(Dispatchers.IO) { runCatchingCancellable { manager.cachedScan(it) }.getOrNull() } }
            analyzer.publishDuplicateScan(current?.let { withContext(Dispatchers.IO) { runCatchingCancellable { manager.cachedDuplicateScan(it) }.getOrNull() } })
            analyzer.results.value = null
            analyzerUi.drillCategory = null
            analyzerUi.categoryFilterQuery = ""
            analyzer.selecting.value = false
            analyzer.selected.value = emptySet()
            analyzerUi.inspector.entry.value = null
            analyzerUi.inspector.properties.value = null
            analyzerUi.inspector.checksums.value = null
        }
    }
    LaunchedEffect(current?.key, reload, expanded) {
        suspend fun <T> readDirectory(block: suspend () -> T): T {
            val result = block()
            currentCoroutineContext().ensureActive()
            return result
        }
        if (rowsLocationKey != current?.key) {
            properties = null; checksums = null; form = null
            rows = emptyList(); selected = emptySet(); selecting = false
            rowsLocationKey = current?.key
        }
        rowsLoading = expanded && current != null
        if (expanded && current != null) {
            try {
                directory.load(
                    current, cached = browser::cachedDirectory, fresh = browser::isDirectoryCacheFresh,
                    list = browser::list, invalidateCache = browser::invalidateDirectory, filterCached = { it }
                )
                directory.error.value?.let { notice = it; return@LaunchedEffect }
                if (pendingInitial) {
                    val resolvedAccess = resolveDirectoryWriteAccessForInitialAction(writeAccess) {
                        readDirectory { withContext(Dispatchers.IO) { manager.canWrite(current) } }
                    }
                    val effectiveWritable = resolvedAccess == DirectoryWriteAccess.WRITABLE
                    pendingInitial = false
                    val targetKeys = (initialEntries + listOfNotNull(initialEntry)).map { it.location.key }.toSet()
                    val targets = rows.filter { it.location.key in targetKeys }
                    val target = targets.singleOrNull()
                    selected = targets.map { it.location.key }.toSet()
                    selecting = selected.isNotEmpty()
                    when (initialAction) {
                        "new" -> if (effectiveWritable) { input = ""; form = "new" }
                        "newtext" -> if (effectiveWritable) { newText = true }
                        "rename" -> if (target != null && effectiveWritable) { input = target.name; form = "rename" }
                        "delete" -> if (targets.isNotEmpty() && effectiveWritable) form = "delete"
                        "properties" -> if (target != null) properties = readDirectory { manager.properties(target) }
                        "checksum" -> if (target != null && !target.isDirectory) {
                            properties = readDirectory { manager.properties(target) }
                            checksums = readDirectory { manager.calculateChecksums(target) }
                        }
                        "edit" -> if (target != null) textEntry = target
                        "copy", "move" -> if (target != null && (initialAction == "copy" || effectiveWritable)) {
                            clipboard = TransferClipboard(listOf(target), current, initialAction == "move")
                            selected = emptySet(); selecting = false
                        }
                    }
                    if (!effectiveWritable && initialAction in setOf("new", "newtext", "rename", "delete", "move")) {
                        notice = "此位置仅有只读权限；请返回存储入口添加可管理目录，原文件未修改"
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { rows = emptyList(); notice = e.message ?: "无法读取目录" }
        }
    }
    LaunchedEffect(manager) {
        volumes = withContext(Dispatchers.IO) {
            runCatchingCancellable { manager.volumes() }
                .onFailure { err ->
                    AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "FILE_VOLUMES_LOAD_FAIL", err.message.orEmpty().take(120))
                }
                .getOrDefault(emptyList())
        }
    }
    DisposableEffect(Unit) { onDispose { tasks.cancel(); finishInput() } }

    val palette = opaqueFilePalette(LocalPanelPalette.current)
    Box(Modifier.fillMaxSize().background(palette.cardBackground)) {
        Column(Modifier.fillMaxSize()) {
            if (!newText && textEntry == null) {
                FileManagementTopHeader(
                    form = form, properties = properties, tab = tab, selecting = selecting,
                    selectedCount = selected.size, rowsCount = rows.size, stack = stack, current = current,
                    writeAccess = writeAccess, busy = effectiveBusy, analyzerUi = analyzerUi, palette = palette,
                    onRequestBack = { requestBack() },
                    onExitSelection = { selecting = false; selected = emptySet() },
                    onToggleSelectAll = { selected = if (selected.size == rows.size) emptySet() else rows.map { it.location.key }.toSet() },
                    onPathBack = { if (!effectiveBusy) { if (stack.isEmpty()) closeToBrowser() else stack = stack.dropLast(1) } },
                    onPathSegment = { if (!effectiveBusy) stack = stack.take(it + 1) },
                    onPathInput = { if (!effectiveBusy && current != null) { pathInput = fileWorkspacePath(current); pathInputError = null; pathInputOpen = true } },
                    onOpenNavigationMenu = { if (!effectiveBusy) navigationMenu = true },
                    onCloseToBrowser = ::closeToBrowser
                )
                HorizontalDivider(color = palette.cardBorder.copy(alpha = .35f))
            }
            FileManagementTaskStatus(
                busy, progress, notice,
                showNotice = tab != "管理" || current == null || form != null || properties != null,
                noticeExpanded = noticeExpanded, onCancel = { tasks.cancel() },
                onToggleNotice = { noticeExpanded = !noticeExpanded }
            )
            when {
                newText || textEntry != null -> Box(Modifier.weight(1f)) {
                    FileTextEditor(
                        manager, textEntry, current,
                        onClose = { newText = false; textEntry = null },
                        onSaved = { newText = false; textEntry = null; notice = "已保存 UTF-8 文本"; reload++; onChanged() },
                        installBack = { editorBack = it }, installWindowClose = { editorWindowClose = it }
                    )
                }
                form != null || properties != null -> FileManagementFormAndPropertiesPane(
                    properties = properties, checksums = checksums, hashCompareInput = hashCompareInput,
                    onHashCompareChange = { hashCompareInput = it }, chosen = chosen, initialEntry = initialEntry,
                    form = form, input = input, onInputChange = { input = it }, current = current,
                    busy = effectiveBusy, palette = palette, manager = manager, repository = repository,
                    onFinishInput = ::finishInput, onClearForm = { form = null },
                    onClearProperties = { properties = null; checksums = null },
                    onSetChecksums = { checksums = it }, onSetNotice = { notice = it }, onRunTask = ::runTask
                )
                tab == "最近收藏" -> FileManagementRecentAndFavoritesPane(
                    config = config, busy = effectiveBusy,
                    onOpenEntry = { entry -> openEntry(entry, switchToManageOnDirectorySuccess = true) },
                    onRemoveFavorite = { b -> repository.updateFileBrowserConfig { it.copy(favorites = it.favorites.filterNot { saved -> saved == b }) } },
                    onRequestClearRecent = { clearRecentRequested = true }
                )
                current == null -> FileManagementVolumesAndRootsPane(
                    volumes = volumes, roots = config.roots, busy = effectiveBusy,
                    onOpenShared = {
                        if (browser.hasAllFilesAccess()) stack = listOf(browser.sharedLocation())
                        else notice = "共享存储未授权。返回浏览页点明确授权入口；也可只授权下方目录"
                    },
                    onOpenRoot = { root -> stack = listOf(browser.rootLocation(root)) }
                )
                tab == "分析查找" -> FileManagementAnalyzerPane(
                    state = analyzerUi, current = current, stack = stack, expanded = expanded, reload = reload,
                    busy = effectiveBusy, writable = writable, palette = palette, manager = manager,
                    onFinishInput = ::finishInput, onSetNotice = { notice = it }, onRunTask = ::runTask,
                    onFavorite = ::favorite, onOpenEntry = ::openEntry, onNavigateToDirectory = ::navigateFromAnalyzer
                )
                else -> {
                    clipboard?.let { clip ->
                        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${if (clip.move) "移动" else "复制"} ${clip.entries.size} 项 → ${current.title}",
                                Modifier.weight(1f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            TextButton(onClick = {
                                runTask(mutates = true) {
                                    executePanelClipboardPaste(clip, current, manager) { nextClip, msg -> clipboard = nextClip; notice = msg }
                                }
                            }, enabled = !effectiveBusy && writable) { Text("粘贴") }
                            IconButton(onClick = { clipboard = null }, enabled = !effectiveBusy) { Icon(Icons.Close, "取消待粘贴") }
                        }
                        HorizontalDivider(color = palette.cardBorder.copy(alpha = .35f))
                    }
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 2.dp)) {
                        notice?.let { message ->
                            item {
                                Text(
                                    message, Modifier.fillMaxWidth().clickable { noticeExpanded = !noticeExpanded }.padding(8.dp),
                                    maxLines = if (noticeExpanded) 6 else 2, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, color = palette.accent
                                )
                            }
                        }
                        if (showHelp) item {
                            Text("点击打开，长按多选。复制或移动后进入目标目录粘贴；同名不覆盖。只读目录不可修改。", Modifier.padding(12.dp), fontSize = 12.sp)
                        }
                        if (rows.isEmpty()) item {
                            Text(if (rowsLoading) "正在读取目录…" else "目录为空", Modifier.padding(16.dp), fontSize = 12.sp, color = palette.textSecondary)
                        }
                        items(rows, key = { it.location.key }) { entry ->
                            ManagementEntryRow(
                                entry, enabled = !effectiveBusy, selectionMode = selecting, selected = entry.location.key in selected,
                                onClick = { if (selecting) toggleEntry(entry) else openEntry(entry) },
                                onLongClick = { selectEntry(entry) },
                                onMenu = { if (!effectiveBusy) { selected = setOf(entry.location.key); selecting = true; actionsMenuOpen = true } }
                            )
                        }
                    }
                    if (selecting) {
                        FileWorkspaceBottomBar(
                            listOf(
                                FileWorkspaceAction("复制", Icons.ContentCopy, !effectiveBusy && chosen.isNotEmpty()) {
                                    clipboard = TransferClipboard(chosen.toList(), current, false); selected = emptySet(); selecting = false
                                },
                                FileWorkspaceAction("移动", Icons.SwapHoriz, !effectiveBusy && chosen.isNotEmpty() && writable) {
                                    clipboard = TransferClipboard(chosen.toList(), current, true); selected = emptySet(); selecting = false
                                },
                                FileWorkspaceAction("删除", Icons.Delete, !effectiveBusy && chosen.isNotEmpty() && writable, destructive = true) { form = "delete" },
                                FileWorkspaceAction("更多", Icons.MoreVert, !effectiveBusy) { actionsMenuOpen = true }
                            )
                        )
                    } else {
                        FileWorkspaceBottomBar(
                            listOf(
                                FileWorkspaceAction("新建目录", Icons.Add, !effectiveBusy && writable) { input = ""; form = "new" },
                                FileWorkspaceAction("多选", Icons.Checklist, !effectiveBusy && rows.isNotEmpty()) { selecting = true },
                                FileWorkspaceAction("工具", Icons.MoreVert, !effectiveBusy) { actionsMenuOpen = true },
                                FileWorkspaceAction("返回浏览", Icons.ArrowBack, canCloseFileManagementToBrowser(effectiveBusy)) { closeToBrowser() }
                            )
                        )
                    }
                }
            }
        }
        if (actionsMenuOpen) {
            FileWorkspaceActionSheet(
                if (selecting) "所选 ${chosen.size} 项" else "目录工具",
                toolActions.filter { it.enabled },
                onDismiss = { actionsMenuOpen = false }
            )
        }
        FileManagementExtraSheets(
            navigationMenu = navigationMenu, categoryMenu = analyzerUi.categoryMenu,
            selectedCategory = analyzerUi.analyzer.category.value,
            onDismissNavigation = { navigationMenu = false },
            onSelectDestination = { navigationMenu = false; changeTab(it) },
            onDismissCategory = { analyzerUi.categoryMenu = false },
            onSelectCategory = { analyzerUi.analyzer.updateCategory(it); analyzerUi.categoryMenu = false }
        )
        if (current != null) {
            FileManagementAnalyzerInspectorOverlay(
                state = analyzerUi, current = current, stack = stack, reload = reload, expanded = expanded,
                busy = effectiveBusy, scope = scope, browser = browser, manager = manager, repository = repository,
                onFinishInput = ::finishInput, onSetNotice = { notice = it }, onRunTask = ::runTask,
                onOpenEntry = ::openEntry, onNavigateToDirectory = ::navigateFromAnalyzer, onFavorite = ::favorite
            )
        }
    }
    if (current != null) {
        FileManagementAnalyzerConfirmDialogs(
            state = analyzerUi, busy = effectiveBusy, manager = manager, onSetNotice = { notice = it }, onRunTask = ::runTask
        )
    }
    if (clearRecentRequested) {
        PanelAlertDialog(
            onDismissRequest = { if (!effectiveBusy) clearRecentRequested = false },
            title = { Text("清空最近访问记录？") },
            text = { Text("将删除文件浏览器的 ${config.recent.size} 条最近访问记录，无法撤销。") },
            confirmButton = {
                TextButton(
                    onClick = { repository.updateFileBrowserConfig { it.copy(recent = emptyList()) }; clearRecentRequested = false },
                    enabled = !effectiveBusy && config.recent.isNotEmpty()
                ) { Text("确认清空", color = GmoTheme.colors.destructive) }
            },
            dismissButton = { TextButton(onClick = { clearRecentRequested = false }, enabled = !effectiveBusy) { Text("取消") } }
        )
    }
    if (pathInputOpen) {
        PanelAlertDialog(
            onDismissRequest = { if (!effectiveBusy) { finishInput(); pathInputOpen = false } },
            title = { Text("输入路径") },
            text = {
                com.example.globalminusone.ui.shared.GmoTextField(
                    value = pathInput,
                    onValueChange = { pathInput = it; pathInputError = null },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("目录路径") },
                    isError = pathInputError != null,
                    supportingText = pathInputError?.let { err -> { Text(err) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submitPath() })
                )
            },
            confirmButton = { TextButton(onClick = { submitPath() }, enabled = !effectiveBusy) { Text("前往") } },
            dismissButton = { TextButton(onClick = { finishInput(); pathInputOpen = false }, enabled = !effectiveBusy) { Text("取消") } }
        )
    }
}

@Composable
private fun FileManagementTopHeader(
    form: String?,
    properties: FileProperties?,
    tab: String,
    selecting: Boolean,
    selectedCount: Int,
    rowsCount: Int,
    stack: List<BrowserLocation>,
    current: BrowserLocation?,
    writeAccess: DirectoryWriteAccess,
    busy: Boolean,
    analyzerUi: FileManagementAnalyzerUiState,
    palette: com.example.globalminusone.ui.panel.PanelPalette,
    onRequestBack: () -> Unit,
    onExitSelection: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onPathBack: () -> Unit,
    onPathSegment: (Int) -> Unit,
    onPathInput: () -> Unit,
    onOpenNavigationMenu: () -> Unit,
    onCloseToBrowser: () -> Unit
) {
    when {
        form != null || properties != null -> FileManagementSimpleHeader(
            title = if (properties != null) "文件属性" else "文件操作",
            busy = busy,
            onBack = onRequestBack
        )
        tab == "管理" && selecting -> FileManagementSelectionHeader(
            selectedCount, rowsCount, busy, palette, onExitSelection, onToggleSelectAll
        )
        tab == "管理" -> FileWorkspacePathBar(
            stack, "存储位置",
            if (current == null) "选择目录" else resolveFileDirectoryStatusLabel(rowsCount, writeAccess),
            onBack = onPathBack, onSegment = onPathSegment, onInput = onPathInput, enabled = !busy
        )
        else -> FileManagementTabHeader(
            tab = tab,
            analyzerUi = analyzerUi,
            busy = busy,
            onRequestBack = onRequestBack,
            onOpenNavigationMenu = onOpenNavigationMenu,
            onCloseToBrowser = onCloseToBrowser
        )
    }
}

@Composable
private fun FileManagementSimpleHeader(title: String, busy: Boolean, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, enabled = !busy) { Icon(Icons.ArrowBack, "返回文件列表") }
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun FileManagementSelectionHeader(
    selectedCount: Int,
    rowsCount: Int,
    busy: Boolean,
    palette: com.example.globalminusone.ui.panel.PanelPalette,
    onExitSelection: () -> Unit,
    onToggleSelectAll: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).background(palette.accent.copy(alpha = .09f)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onExitSelection, enabled = !busy) { Icon(Icons.Close, "退出多选") }
        Text("已选 $selectedCount 项", Modifier.weight(1f), fontWeight = FontWeight.Medium, fontSize = 14.sp)
        TextButton(onClick = onToggleSelectAll, enabled = !busy) {
            Text(if (rowsCount > 0 && selectedCount == rowsCount) "取消全选" else "全选")
        }
    }
}

@Composable
private fun FileManagementTabHeader(
    tab: String,
    analyzerUi: FileManagementAnalyzerUiState,
    busy: Boolean,
    onRequestBack: () -> Unit,
    onOpenNavigationMenu: () -> Unit,
    onCloseToBrowser: () -> Unit
) {
    val headerLabel = if (tab == "分析查找") {
        analyzerUi.drillCategory?.takeIf { analyzerUi.section == "overview" }?.let { "存储分析 · ${it.label} ▾" }
            ?: "存储分析与清理 ▾"
    } else "最近与收藏 ▾"
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onRequestBack, enabled = !busy) { Icon(Icons.ArrowBack, "返回") }
        Box(Modifier.weight(1f)) {
            TextButton(onClick = onOpenNavigationMenu, enabled = !busy) { Text(headerLabel, fontWeight = FontWeight.SemiBold) }
        }
        TextButton(onClick = onCloseToBrowser, enabled = !busy) { Text("返回目录") }
    }
}
