package com.example.globalminusone.ui.panel.file

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.FileBrowserSortOrder
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.BrowserPreview
import com.example.globalminusone.system.file.DirectoryChangeSignal
import com.example.globalminusone.system.file.FileBrowserIo
import com.example.globalminusone.system.file.FileCategory
import com.example.globalminusone.system.file.FileManagerIo
import com.example.globalminusone.system.file.FileSearchCursor
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.system.file.RootFileIo
import com.example.globalminusone.system.file.activeFileSearchResult
import com.example.globalminusone.system.file.bookmark
import com.example.globalminusone.system.file.browserEntryCountLabel
import com.example.globalminusone.system.file.filterBrowserEntries
import com.example.globalminusone.system.file.location
import com.example.globalminusone.system.file.matchesQuickFilter
import com.example.globalminusone.system.file.observeBrowserDirectory
import com.example.globalminusone.system.file.sortBrowserEntries
import com.example.globalminusone.system.file.supportsTextEditing
import com.example.globalminusone.data.storage.UiAppearanceStore
import com.example.globalminusone.data.style.resolveOverlayChromeTokens
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.RootWritePolicy
import com.example.globalminusone.system.privilege.UserRootSession
import com.example.globalminusone.theme.GlobalMinusOneTheme
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalFolderReturnState
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelBackEffect
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** File tools deliberately use an opaque reading surface independent of panel/card alpha. */
internal fun opaqueFilePalette(base: PanelPalette): PanelPalette {
    val tokens = resolveOverlayChromeTokens(
        isDark = base.isDark,
        accentPreset = UiAppearanceStore.currentAccentPreset()
    )
    return base.copy(
        cardBackground = Color(tokens.sheetBgArgb),
        cardBorder = Color(tokens.hairlineArgb),
        textPrimary = Color(tokens.textPrimaryArgb),
        textSecondary = Color(tokens.textSecondaryArgb),
        accent = Color(tokens.accent.accentArgb)
    )
}

internal fun shouldResetFilePaneForRootLoss(
    rootSessionStatus: RootStatus,
    location: BrowserLocation?,
    selected: BrowserEntry?,
    pendingDeletion: FileDeletionPlan?,
    managerEntry: BrowserEntry?
): Boolean {
    if (rootSessionStatus == RootStatus.Granted) return false
    return location?.rootAccess == true ||
        selected?.location?.rootAccess == true ||
        managerEntry?.location?.rootAccess == true ||
        pendingDeletion?.targets?.any { it.entry.location.rootAccess || it.parent.rootAccess } == true
}

@Stable
internal class FileBrowserRootRevocableState {
    val rootWorkspaceTargetState = mutableStateOf<String?>(null)
    val rootScopeTargetState = mutableStateOf<BrowserLocation?>(null)
    val actionSheetState = mutableStateOf<String?>(null)
    val contextEntryState = mutableStateOf<BrowserEntry?>(null)
    val searchOptionsMenuState = mutableStateOf(false)
    val previewActionsOpenState = mutableStateOf(false)
    val pendingDeletionState = mutableStateOf<FileDeletionPlan?>(null)
    val selectingFilesState = mutableStateOf(false)
    val selectionState = mutableStateOf(FileWorkspaceSelection())
    val selectedState = mutableStateOf<BrowserEntry?>(null)
    val previewState = mutableStateOf<BrowserPreview?>(null)
    val previewErrorState = mutableStateOf<String?>(null)
    val managerPageState = mutableStateOf<String?>(null)
    val managerEntryState = mutableStateOf<BrowserEntry?>(null)
    val managerEntriesState = mutableStateOf<List<BrowserEntry>>(emptyList())
    val managerActionState = mutableStateOf<String?>(null)
    val returnToManagerPageState = mutableStateOf<String?>(null)
    val managerEditingState = mutableStateOf(false)
    val managerBackState = mutableStateOf<(() -> Unit)?>(null)
    val managerWindowCloseState = mutableStateOf<FileWindowCloseRequest?>(null)
    val editingTextState = mutableStateOf(false)
    val editorBackState = mutableStateOf<(() -> Unit)?>(null)
    val editorWindowCloseState = mutableStateOf<FileWindowCloseRequest?>(null)

    fun clearPendingRootGrants() {
        rootWorkspaceTargetState.value = null
        rootScopeTargetState.value = null
    }

    fun clearOnRootSessionLoss() {
        clearPendingRootGrants()
        pendingDeletionState.value = null
        actionSheetState.value = null
        contextEntryState.value = null
        previewActionsOpenState.value = false
        searchOptionsMenuState.value = false
        selectingFilesState.value = false
        selectionState.value = FileWorkspaceSelection()
        selectedState.value = null
        previewState.value = null
        previewErrorState.value = null
        managerPageState.value = null
        managerEntryState.value = null
        managerEntriesState.value = emptyList()
        managerActionState.value = null
        returnToManagerPageState.value = null
        managerEditingState.value = false
        managerBackState.value = null
        managerWindowCloseState.value = null
        editingTextState.value = false
        editorBackState.value = null
        editorWindowCloseState.value = null
    }
}

/** A content page constrained by the existing panel container and its window insets. */
@Suppress("CognitiveComplexMethod", "CyclomaticComplexMethod", "MutableStateParam", "TooGenericExceptionCaught")
@Composable
internal fun FileBrowserPane(
    repository: MinusOneRepository,
    initialFile: ComponentItem? = null,
    compact: Boolean = false,
    showCloseControl: Boolean = true,
    onCloseHandlerChanged: ((() -> Unit)?) -> Unit = {},
    onWindowCloseHandler: (FileWindowCloseRequest?) -> Unit = {},
    paneId: Int,
    paneActive: Boolean,
    paneVisible: Boolean,
    workspaceBusy: Boolean,
    sharedClipboard: MutableState<TransferClipboard?>,
    workspaceRefresh: Int,
    receipt: FileWorkspaceTransferReceipt?,
    requestedStack: List<BrowserLocation>?,
    requestVersion: Int,
    onStackChanged: (List<BrowserLocation>) -> Unit,
    onEditingChanged: (Boolean) -> Unit,
    onPreviewChanged: (Boolean) -> Unit,
    onTransferToOther: (TransferClipboard) -> Unit,
    onChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val fileFolderReturn = LocalFolderReturnState.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val io = remember(context) { FileBrowserIo(context) }
    val fileManager = remember(context, io) { FileManagerIo(context, io) }
    val config = observeFileBrowserConfig(repository)
    val panelExpanded by repository.isPanelExpanded.collectAsState()
    val rootSessionStatus by UserRootSession.status.collectAsState()
    val event by PanelFileBrowser.events.collectAsState()
    val scope = rememberCoroutineScope()
    val navigationState = remember { FileBrowserNavigationState() }
    var stack by navigationState.stack
    val directoryState = remember { FileBrowserDirectoryState(Dispatchers.IO, Dispatchers.Default) }
    var entries by directoryState.entries
    var visibleEntries by directoryState.visibleEntries
    var entriesLocationKey by directoryState.locationKey
    val loading by directoryState.loading
    var error by directoryState.error
    var message by remember { mutableStateOf<String?>(null) }
    var navigation by navigationState.section
    val searchFocusRequester = remember { FocusRequester() }
    val filterFocusRequester = remember { FocusRequester() }
    val revocable = remember { FileBrowserRootRevocableState() }
    var searchOpen by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var searchSubdirectories by remember { mutableStateOf(false) }
    var searchRegex by remember { mutableStateOf(false) }
    var searchOptionsMenu by revocable.searchOptionsMenuState
    val searchController = remember(scope) { FileBrowserSearchController(scope) }
    val advancedResults by searchController.results
    val finding by searchController.finding
    val findError by searchController.error
    val findProgress by searchController.progress
    var rootWorkspaceTarget by revocable.rootWorkspaceTargetState
    var rootScopeTarget by revocable.rootScopeTargetState
    var rootActionBusy by remember { mutableStateOf(false) }
    var actionSheet by revocable.actionSheetState
    var contextEntry by revocable.contextEntryState
    var pathInputOpen by remember { mutableStateOf(false) }
    var pathInput by remember { mutableStateOf("") }
    var pathInputError by remember { mutableStateOf<String?>(null) }
    var pathInputBusy by remember { mutableStateOf(false) }
    var pathInputVersion by remember { mutableIntStateOf(0) }
    var pathInputJob by remember { mutableStateOf<Job?>(null) }
    var searchFocused by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var managerPage by revocable.managerPageState
    var managerEntry by revocable.managerEntryState
    var managerEntries by revocable.managerEntriesState
    var managerAction by revocable.managerActionState
    var analyzerSavedSection by remember { mutableStateOf("overview") }
    var analyzerSavedCategory by remember { mutableStateOf<FileCategory?>(null) }
    var returnToManagerPage by revocable.returnToManagerPageState
    var transferBusy by remember { mutableStateOf(false) }
    var transferJob by remember { mutableStateOf<Job?>(null) }
    var editingText by revocable.editingTextState
    var editorBack by revocable.editorBackState
    var managerBack by revocable.managerBackState
    var managerWindowClose by revocable.managerWindowCloseState
    var managerEditing by revocable.managerEditingState
    var editorWindowClose by revocable.editorWindowCloseState
    val requestWindowClose by rememberUpdatedState<FileWindowCloseRequest> { allowed, cancelled ->
        if (!workspaceBusy && !transferBusy && !rootActionBusy && !pathInputBusy) {
            when {
                managerPage != null -> managerWindowClose?.invoke(allowed, cancelled) ?: cancelled()
                editingText -> editorWindowClose?.invoke(allowed, cancelled) ?: cancelled()
                else -> allowed()
            }
        } else cancelled()
    }
    val closeReadingWindow by rememberUpdatedState<() -> Unit>({
        if (editorBack != null) editorBack?.invoke() else managerBack?.invoke() ?: onDismiss()
    })
    DisposableEffect(Unit) {
        onWindowCloseHandler { allowed, cancelled -> requestWindowClose(allowed, cancelled) }
        onDispose { onWindowCloseHandler(null) }
    }
    DisposableEffect(Unit) {
        onCloseHandlerChanged { closeReadingWindow() }
        onDispose { onCloseHandlerChanged(null) }
    }
    var categoryFilter by remember { mutableStateOf(FileCategory.ALL) }
    var quickFilterOpen by remember { mutableStateOf(false) }
    var quickFilter by remember { mutableStateOf("") }
    var selectingFiles by revocable.selectingFilesState
    var selection by revocable.selectionState
    val selectedFileKeys = selection.keys
    val selectedRecords = selection.records
    var pendingDeletion by revocable.pendingDeletionState
    var selected by revocable.selectedState
    var previewActionsOpen by revocable.previewActionsOpenState
    val previewMode = selected != null && managerPage == null && !editingText
    LaunchedEffect(previewMode) { onPreviewChanged(previewMode) }
    DisposableEffect(paneId) { onDispose { onPreviewChanged(false) } }
    LaunchedEffect(selected?.location?.key, editingText) { previewActionsOpen = false }
    var preview by revocable.previewState
    var previewError by revocable.previewErrorState
    var previewLoading by remember { mutableStateOf(false) }
    var externalBusy by remember { mutableStateOf(false) }
    fun openSelectedExternally(file: BrowserEntry, share: Boolean) {
        if (externalBusy) return
        scope.launch {
            externalBusy = true
            try { io.launchExternal(file, share)?.let { message = it } }
            finally { externalBusy = false }
        }
    }
    var readableRoots by remember { mutableStateOf<Set<String>>(emptySet()) }
    var checkingRoots by remember { mutableStateOf(true) }
    val previewRequests = remember { AtomicLong() }
    val location = stack.lastOrNull()
    val currentWriteAccess by produceState(DirectoryWriteAccess.CHECKING, location?.key, refresh, panelExpanded, rootSessionStatus) {
        if (location == null) {
            value = DirectoryWriteAccess.READ_ONLY
        } else if (!panelExpanded) {
            value = DirectoryWriteAccess.CHECKING
        } else {
            value = DirectoryWriteAccess.CHECKING
            val ok = runCatchingCancellable {
                withContext(Dispatchers.IO) { fileManager.canWrite(location) }
            }.getOrDefault(false)
            value = if (ok) DirectoryWriteAccess.WRITABLE else DirectoryWriteAccess.READ_ONLY
        }
    }
    val currentWritable = currentWriteAccess == DirectoryWriteAccess.WRITABLE
    val listStates = remember { mutableMapOf<String, LazyListState>() }
    val fileListState = remember(location?.key) { listStates.getOrPut(location?.key ?: "roots") { LazyListState() } }

    fun clearFileSearch(closeEditor: Boolean = true) {
        searchController.clear()
        search = ""
        if (closeEditor) {
            searchOpen = false; searchFocused = false
            keyboard?.hide(); focusManager.clearFocus()
        }
    }
    fun updateSearch(value: String) {
        if (value.isBlank()) clearFileSearch(closeEditor = false)
        search = value
    }
    fun navigateTo(value: List<BrowserLocation>) {
        clearFileSearch(); error = null; message = null
        val changed = navigationState.navigate(value)
        if (changed) {
            directoryState.invalidate()
            selection = FileWorkspaceSelection(); selectingFiles = false
            pendingDeletion = null; search = ""; quickFilter = ""; selected = null
        }
    }
    fun openPathInput() {
        pathInput = location?.let(::fileWorkspacePath) ?: fileWorkspacePath(io.sharedLocation())
        pathInputError = null; pathInputOpen = true
    }
    fun closePathInput() {
        pathInputVersion++; pathInputJob?.cancel(); pathInputBusy = false; pathInputOpen = false
    }
    fun submitPathInput() {
        if (pathInputBusy) return
        val availableRoots = listOf(io.sharedLocation()) +
            config.roots.mapNotNull { runCatchingCancellable { io.rootLocation(it) }.getOrNull() } +
            if (rootSessionStatus == RootStatus.Granted) listOf(BrowserLocation("/", path = "/", rootAccess = true)) else emptyList()
        val plan = try {
            FileWorkspacePathPolicy.plan(pathInput, stack, availableRoots)
        } catch (e: IllegalArgumentException) {
            pathInputError = e.message; return
        }
        val request = ++pathInputVersion
        pathInputError = null; pathInputBusy = true
        pathInputJob = scope.launch {
            try {
                val resolved = resolveFileWorkspacePath(plan, io::list)
                if (request == pathInputVersion) {
                    navigateTo(resolved); pathInputOpen = false; keyboard?.hide(); focusManager.clearFocus()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (request == pathInputVersion) pathInputError = e.message ?: "路径不可访问" }
            finally { if (request == pathInputVersion) pathInputBusy = false }
        }
    }
    SideEffect {
        onStackChanged(stack)
        onEditingChanged(editingText || managerEditing || transferBusy || rootActionBusy || pendingDeletion != null)
    }
    LaunchedEffect(paneActive, paneVisible, panelExpanded) {
        if (!paneActive || !paneVisible || !panelExpanded) {
            actionSheet = null; previewActionsOpen = false; searchOptionsMenu = false; pendingDeletion = null
            if (pathInputOpen) closePathInput()
        }
    }
    LaunchedEffect(requestedStack, requestVersion) { requestedStack?.let { navigateTo(it); selected = null } }
    LaunchedEffect(receipt?.id) {
        receipt?.takeIf { it.sourcePane == paneId }?.let {
            selection = selection.without(it.completed)
            if (selection.keys.isEmpty()) selectingFiles = false
        }
    }
    LaunchedEffect(message) {
        val notice = message
        if (notice?.startsWith("已收藏") == true) {
            delay(3500)
            if (message == notice) message = null
        }
    }
    LaunchedEffect(searchOpen, quickFilterOpen, navigation, paneActive, paneVisible, panelExpanded) {
        if (navigation == "目录" && paneActive && paneVisible && panelExpanded && !selectingFiles) {
            androidx.compose.runtime.withFrameNanos { }
            if (quickFilterOpen) filterFocusRequester.requestFocus()
            else if (searchOpen) searchFocusRequester.requestFocus()
            if (quickFilterOpen || searchOpen) keyboard?.show()
        }
    }
    LaunchedEffect(workspaceRefresh) { refresh++ }
    LaunchedEffect(panelExpanded) { if (!panelExpanded) transferJob?.cancel() }
    LaunchedEffect(rootSessionStatus) {
        if (rootSessionStatus != RootStatus.Granted) revocable.clearPendingRootGrants()
        if (shouldResetFilePaneForRootLoss(rootSessionStatus, location, selected, pendingDeletion, managerEntry)) {
            directoryState.invalidate(); previewRequests.incrementAndGet()
            if (pathInputOpen) closePathInput()
            transferJob?.cancel()
            revocable.clearOnRootSessionLoss()
            searchController.invalidate()
            entries = emptyList(); visibleEntries = emptyList(); io.invalidateAllDirectories()
            error = "Root会话已结束，请返回root入口手动授权"
        }
    }

    fun findFiles(cursor: FileSearchCursor? = null, preserveResults: Boolean = false) {
        val directory = location ?: return
        if (!paneVisible || !panelExpanded) return
        if (search.isBlank()) { clearFileSearch(closeEditor = false); return }
        searchController.start(cursor, preserveResults, search = { report ->
            fileManager.search(directory, search.trim(), categoryFilter, cursor, searchSubdirectories, searchRegex) {
                report("${it.visited}项 · ${it.current}")
            }
        }, onFirstPage = { fileListState.scrollToItem(0) })
    }
    LaunchedEffect(search, searchSubdirectories, searchRegex, categoryFilter, location?.key, panelExpanded, paneVisible, searchOpen, rootSessionStatus) {
        val generation = searchController.invalidate()
        if (searchOpen && searchSubdirectories && search.isNotBlank() && location != null && paneVisible && panelExpanded) {
            delay(400)
            if (searchController.isCurrent(generation)) findFiles()
        }
    }
    LaunchedEffect(refresh) {
        searchController.refreshWhenSettled(
            eligible = { searchOpen && search.isNotBlank() && paneVisible && panelExpanded },
            restart = { findFiles(preserveResults = true) }
        )
    }
    fun submitFileSearch() {
        if (finding) return
        keyboard?.hide(); focusManager.clearFocus(); searchFocused = false
        findFiles()
    }

    val goBack: () -> Unit = {
        when {
            workspaceBusy -> { message = "正在传输，可点上方取消" }
            editorBack != null -> editorBack?.invoke()
            managerBack != null -> managerBack?.invoke()
            pathInputOpen -> closePathInput()
            previewActionsOpen -> previewActionsOpen = false
            searchOptionsMenu -> searchOptionsMenu = false
            actionSheet != null -> actionSheet = null
            pendingDeletion != null -> pendingDeletion = null
            selectingFiles -> { selectingFiles = false; selection = FileWorkspaceSelection() }
            managerPage != null -> { managerPage = null; returnToManagerPage = null }
            selected != null -> {
                selected = null
                if (returnToManagerPage != null) {
                    managerPage = returnToManagerPage; returnToManagerPage = null
                }
            }
            quickFilterOpen -> { quickFilterOpen = false; quickFilter = ""; keyboard?.hide(); focusManager.clearFocus() }
            searchOpen -> { searchOpen = false; search = ""; keyboard?.hide(); focusManager.clearFocus() }
            navigation !in setOf("目录", "常用") -> navigation = if (location != null) "目录" else "常用"
            navigation == "常用" && location != null -> navigation = "目录"
            stack.isNotEmpty() -> { navigateTo(navigationState.parentStack()); search = "" }
            else -> onDismiss()
        }
    }
    val latestBack by rememberUpdatedState<() -> Unit> {
        if (actionSheet != null || previewActionsOpen || searchOptionsMenu) goBack()
        else if (searchFocused) { keyboard?.hide(); focusManager.clearFocus() }
        else goBack()
    }
    PanelBackEffect(priority = OverlayBackRegistry.PRIORITY_FILE_BROWSER, ownerKeyPrefix = "panel.file", enabled = paneActive) {
        latestBack(); true
    }
    DisposableEffect(paneActive) { onDispose { if (paneActive) { keyboard?.hide(); focusManager.clearFocus() } } }
    LaunchedEffect(initialFile?.id, initialFile?.intentUri) {
        initialFile?.let { item ->
            selected = runCatchingCancellable {
                withContext(Dispatchers.IO) { io.singleDocumentEntry(item.intentUri, item.title) }
            }.getOrElse {
                BrowserEntry(BrowserLocation(item.title, singleDocumentUri = item.intentUri), item.title, false, "application/octet-stream", null, null)
            }
        }
    }
    LaunchedEffect(location?.key, selected?.location?.key) {
        val entry = selected ?: location?.let { BrowserEntry(it, it.title, true, "vnd.android.document/directory", null, null) }
        entry?.let { opened ->
            val saved = opened.location.bookmark(opened.isDirectory, opened.mimeType)
            repository.updateFileBrowserConfig { it.copy(recent = (listOf(saved) + it.recent.filterNot { b -> b.location().key == opened.location.key }).take(30)) }
        }
    }
    LaunchedEffect(Unit) { PanelFileBrowser.consumeReturnToBrowser() }
    LaunchedEffect(event?.id) { event?.let { message = it.message; refresh++ } }
    LaunchedEffect(config.roots, refresh, panelExpanded) {
        checkingRoots = true
        readableRoots = withContext(Dispatchers.IO) { config.roots.filter { io.hasReadGrant(it.uri) }.map { it.uri }.toSet() }
        checkingRoots = false
    }
    val returnRefresh = remember { FileBrowserReturnRefreshState(panelExpanded && paneVisible && selected == null) }
    LaunchedEffect(panelExpanded, paneVisible, selected != null) {
        if (returnRefresh.update(panelExpanded && paneVisible && selected == null)) {
            location?.let { io.expireDirectory(it) }
            refresh++
        }
    }
    LaunchedEffect(location?.key, refresh, panelExpanded, paneVisible) {
        val loc = location.takeIf { panelExpanded && paneVisible }
        directoryState.load(loc, io::cachedDirectoryAsync, io::isDirectoryCacheFresh, io::list, io::invalidateDirectory) {
            val q = if (searchOpen) search else ""
            val filtered = filterBrowserEntries(it, q, searchRegex, config.showHidden, quickFilter, categoryFilter)
            sortBrowserEntries(filtered, config.sortOrder, config.sortDescending)
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var lifecycleStarted by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var directoryObservation by remember(location?.key) { mutableStateOf(DirectoryChangeSignal.UNAVAILABLE) }
    DisposableEffect(lifecycle, location?.key) {
        val observer = LifecycleEventObserver { _, ev ->
            lifecycleStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (ev == Lifecycle.Event.ON_RESUME) { location?.let { io.expireDirectory(it) }; refresh++ }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(location?.key, panelExpanded, paneVisible, lifecycleStarted, selected != null, managerPage, navigation) {
        val current = location ?: return@LaunchedEffect
        directoryObservation = DirectoryChangeSignal.UNAVAILABLE
        if (!panelExpanded || !paneVisible || !lifecycleStarted || selected != null || managerPage != null || navigation != "目录") return@LaunchedEffect
        observeBrowserDirectory(context, current, io::checkDirectoryAccess).collect { signal ->
            if (signal == DirectoryChangeSignal.CHANGED || signal == DirectoryChangeSignal.INVALIDATED) {
                if (signal == DirectoryChangeSignal.INVALIDATED) directoryObservation = DirectoryChangeSignal.UNAVAILABLE
                delay(350); io.expireDirectory(current); refresh++
            } else directoryObservation = signal
        }
    }
    LaunchedEffect(entries, search, searchRegex, searchSubdirectories, quickFilter, config.sortOrder, config.sortDescending, config.showHidden, categoryFilter, searchOpen) {
        val snapshot = entries
        val query = if (searchOpen) search.trim() else ""
        val instantFilter = quickFilter
        visibleEntries = withContext(Dispatchers.Default) {
            sortBrowserEntries(
                filterBrowserEntries(snapshot, query, searchRegex, config.showHidden, instantFilter, categoryFilter),
                config.sortOrder, config.sortDescending
            )
        }
    }
    LaunchedEffect(selected?.location?.key, panelExpanded, refresh, paneActive, paneVisible) {
        val request = previewRequests.incrementAndGet()
        preview = null; previewError = null
        val entry = selected.takeIf { panelExpanded && paneActive && paneVisible }
        previewLoading = entry != null
        if (entry != null) {
            var pdfCache: java.io.File? = null
            try {
                val loaded = io.preview(entry) { pdfCache = it }
                if (previewRequests.get() == request) {
                    preview = loaded
                } else if (loaded is BrowserPreview.Image && !loaded.bitmap.isRecycled) {
                    loaded.bitmap.recycle()
                }
                if (loaded is BrowserPreview.Pdf) {
                    previewLoading = false
                    kotlinx.coroutines.awaitCancellation()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (previewRequests.get() == request) previewError = e.message ?: "文件预览失败，请使用其他应用打开"
            } finally {
                pdfCache?.delete()
                if (currentCoroutineContext().isActive && previewRequests.get() == request) previewLoading = false
            }
        }
    }

    fun requestDeletion(entriesToDelete: Collection<BrowserEntry>) {
        if (transferBusy || pendingDeletion != null) return
        val parent = location ?: entriesToDelete.firstNotNullOfOrNull { it.parentLocation }
        if (parent == null) { message = "无法确认文件所在目录"; return }
        runCatchingCancellable { FileDeletionPlan.create(entriesToDelete, parent) }
            .onSuccess { pendingDeletion = it }
            .onFailure { message = it.message ?: "无法删除所选项目" }
    }
    var moveCheckBusy by remember { mutableStateOf(false) }
    fun performEntryAction(entry: BrowserEntry, action: String) {
        if (entry.blockedReason != null) { message = entry.blockedReason; return }
        when (action) {
            "menu" -> { contextEntry = entry; actionSheet = "context" }
            "delete" -> requestDeletion(listOf(entry))
            "edit" -> {
                entry.parentLocation?.takeIf { it.key != location?.key }?.let { navigateTo(listOf(it)) }
                selected = entry; editingText = true
            }
            "select" -> { selectingFiles = true; selection = selection.select(entry) }
            "favorite" -> {
                val saved = entry.location.bookmark(entry.isDirectory, entry.mimeType)
                repository.updateFileBrowserConfig { cfg -> cfg.copy(favorites = listOf(saved) + cfg.favorites.filterNot { it.location().key == entry.location.key }) }
                message = "已收藏 ${entry.name}"
            }
            "copy", "move" -> {
                val parent = entry.parentLocation ?: location
                if (parent == null) message = "请先选择源目录"
                else if (action == "copy") onTransferToOther(TransferClipboard(listOf(entry), parent, false))
                else {
                    if (transferBusy || moveCheckBusy) return
                    moveCheckBusy = true
                    scope.launch {
                        try {
                            if (withContext(Dispatchers.IO) { fileManager.canWrite(parent) }) {
                                onTransferToOther(TransferClipboard(listOf(entry), parent, true))
                            } else message = "此位置只读，不能移动；可复制"
                        } finally {
                            moveCheckBusy = false
                        }
                    }
                }
            }
            else -> {
                entry.parentLocation?.takeIf { it.key != location?.key }?.let { navigateTo(listOf(it)) }
                managerEntries = emptyList(); managerEntry = entry; managerAction = action; managerPage = "管理"
            }
        }
    }

    val activeResults = activeFileSearchResult(advancedResults, searchOpen, search)
    val shownEntries = activeResults?.entries?.let { found ->
        sortBrowserEntries(
            found.filter { (config.showHidden || !it.name.startsWith('.')) && matchesQuickFilter(it.name, quickFilter) },
            config.sortOrder, config.sortDescending
        )
    } ?: if (entriesLocationKey == location?.key) visibleEntries else emptyList()

    fun changeNavigation(destination: String) {
        keyboard?.hide(); focusManager.clearFocus(); searchFocused = false
        navigation = if (destination == "目录" && location == null) "常用" else destination
        clearFileSearch(); error = null; message = null
    }
    fun toggleSearch() {
        if (location == null) {
            val target = if (io.hasAllFilesAccess()) io.sharedLocation()
            else config.roots.firstOrNull { io.hasReadGrant(it.uri) }?.let { runCatchingCancellable { io.rootLocation(it) }.getOrNull() }
            if (target == null) { message = "先添加或授权要查找的目录"; navigation = "常用"; return }
            navigateTo(listOf(target))
        }
        navigation = "目录"; quickFilterOpen = false; searchOpen = !searchOpen
        if (!searchOpen) { search = ""; keyboard?.hide(); focusManager.clearFocus() }
    }
    fun openStorageAnalyzer() {
        val targetStack = when {
            stack.isNotEmpty() -> stack
            io.hasAllFilesAccess() -> listOf(io.sharedLocation())
            else -> {
                val firstReadable = config.roots.firstOrNull { it.uri in readableRoots }
                    ?: config.roots.firstOrNull { io.hasReadGrant(it.uri) }
                firstReadable?.let { runCatchingCancellable { listOf(io.rootLocation(it)) }.getOrNull() }
            }
        }
        if (targetStack == null) {
            message = "请先授权「手机存储」或添加一个常用目录后再进行存储分析"; navigation = "常用"; return
        }
        if (stack.isEmpty()) stack = targetStack
        managerEntry = null; managerEntries = emptyList(); managerAction = null
        analyzerSavedSection = "overview"; analyzerSavedCategory = null; returnToManagerPage = null
        managerPage = "分析查找"
    }
    fun openQuickCommonFolder(folderName: String, label: String, initialWildcard: String = "") {
        if (io.hasAllFilesAccess()) {
            val shared = io.sharedLocation()
            val sub = io.sharedSubdirectoryLocation(folderName, "$label ($folderName)")
            navigateTo(if (sub != null) listOf(shared, sub) else listOf(shared))
            if (initialWildcard.isNotBlank()) { quickFilter = initialWildcard; quickFilterOpen = true }
            else if (sub == null) message = "未找到 $folderName 目录，已进入手机共享存储根目录"
            return
        }
        val matchedRoot = config.roots.firstOrNull { root ->
            (root.uri in readableRoots || io.hasReadGrant(root.uri)) &&
                (root.title.equals(folderName, ignoreCase = true) ||
                    root.title.contains(folderName, ignoreCase = true) ||
                    root.uri.contains(folderName, ignoreCase = true))
        }
        val chosenRoot = matchedRoot ?: if (initialWildcard.isNotBlank()) {
            config.roots.firstOrNull { it.uri in readableRoots || io.hasReadGrant(it.uri) }
        } else null
        if (chosenRoot != null) {
            runCatchingCancellable {
                navigateTo(listOf(io.rootLocation(chosenRoot)))
                if (initialWildcard.isNotBlank()) { quickFilter = initialWildcard; quickFilterOpen = true }
            }.onFailure { message = it.message ?: "目录书签已失效，请重新授权" }
        } else {
            message = "请先授权「手机存储」，或点「添加目录」授权 $folderName 文件夹"
        }
    }
    fun openManager(action: String?) { managerEntry = null; managerEntries = emptyList(); managerAction = action; managerPage = "管理" }
    fun bookmarkEntries(work: List<BrowserEntry>) {
        val saved = work.map { it.location.bookmark(it.isDirectory, it.mimeType) }
        val keys = saved.map { it.location().key }.toSet()
        repository.updateFileBrowserConfig { cfg -> cfg.copy(favorites = saved + cfg.favorites.filterNot { it.location().key in keys }) }
        message = "已收藏 ${work.size} 项"
    }
    val selectionOperable = selectedFileKeys.isNotEmpty() && selectedRecords.values.none {
        it.location.rootAccess && !RootWritePolicy.canManage(RootFileIo.path(it.location))
    }
    val otherSide = if (paneId == 0) "B" else "A"
    val sheetTitle = fileBrowserSheetTitle(actionSheet, contextEntry, selectedFileKeys.size)
    val sheetActions = buildFileBrowserSheetActions(
        ctx = FileBrowserSheetContext(
            sheetKind = actionSheet,
            contextEntry = contextEntry,
            location = location,
            currentWritable = currentWritable,
            otherSide = otherSide,
            config = config,
            categoryFilter = categoryFilter,
            selectedFileKeys = selectedFileKeys,
            selectedRecords = selectedRecords,
            shownEntries = shownEntries,
            hasAllFilesAccess = io.hasAllFilesAccess(),
            rootSessionStatus = rootSessionStatus
        ),
        cb = FileBrowserSheetCallbacks(
            onDismissSheet = { actionSheet = null },
            onChangeNavigation = ::changeNavigation,
            onOpenPathInput = ::openPathInput,
            onBookmarkEntries = ::bookmarkEntries,
            onOpenManager = ::openManager,
            onUpdateSortOrder = { order -> repository.updateFileBrowserConfig { it.copy(sortOrder = order) } },
            onSelectCategory = { cat -> categoryFilter = cat; if (location != null) navigation = "目录" },
            onUpdateSelection = { selection = it },
            onExitSelection = { selectingFiles = false; selection = FileWorkspaceSelection() },
            onPerformEntryAction = ::performEntryAction,
            onOpenEntry = { entry ->
                if (entry.isDirectory) navigateTo(stack + entry.location)
                else { selected = entry; keyboard?.hide(); focusManager.clearFocus() }
            },
            onStartQuickFilter = { navigation = "目录"; clearFileSearch(); quickFilterOpen = true },
            onStartSelection = { navigation = "目录"; selectingFiles = true },
            onOpenSubSheet = { actionSheet = it },
            onToggleHidden = { repository.updateFileBrowserConfig { it.copy(showHidden = !it.showHidden) } },
            onRefresh = { location?.let { io.expireDirectory(it) }; refresh++ },
            onOpenStorageAnalyzer = ::openStorageAnalyzer,
            onRequestRootWorkspace = { rootWorkspaceTarget = it },
            onRequestRootScope = { rootScopeTarget = it }
        )
    )

    val palette = opaqueFilePalette(LocalPanelPalette.current)
    val browserNotices: @Composable () -> Unit = {
        FileBrowserNoticeBanner(
            message = message,
            error = error,
            suppressSuccessNotice = managerPage != null || editorBack != null,
            compact = compact,
            location = location,
            onDismissMessage = { message = null },
            onRecoverError = {
                if (location?.rootAccess == true) navigateTo(emptyList())
                else if (location?.rootUri == null) PanelFileBrowser.requestAllFiles(context)
                else location?.rootUri?.let { PanelFileBrowser.requestDirectory(context, it) }
            },
            onDismissError = { error = null }
        )
    }

    GlobalMinusOneTheme(darkTheme = palette.isDark) {
        val gmo = GmoTheme.colors
        Box(Modifier.fillMaxSize()) {
            Surface(
                Modifier.fillMaxSize().clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}
                ),
                color = gmo.sheetBg,
                contentColor = gmo.textPrimary
            ) {
                Column(Modifier.fillMaxSize()) {
                    FileBrowserTopHeader(
                        managerPage = managerPage,
                        selectingFiles = selectingFiles,
                        selected = selected,
                        editingText = editingText,
                        showCloseControl = showCloseControl,
                        searchOpen = searchOpen,
                        navigation = navigation,
                        stack = stack,
                        location = location,
                        shownEntries = shownEntries,
                        search = search,
                        quickFilter = quickFilter,
                        quickFilterOpen = quickFilterOpen,
                        categoryFilter = categoryFilter,
                        hasActiveSearchResults = activeResults != null,
                        currentWriteAccess = currentWriteAccess,
                        selectedFileKeys = selectedFileKeys,
                        selectedRecords = selectedRecords,
                        palette = palette,
                        onExitSelection = { selectingFiles = false; selection = FileWorkspaceSelection() },
                        onUpdateSelection = { selection = it },
                        onGoBack = goBack,
                        onOpenPreviewActions = { previewActionsOpen = true },
                        onRequestClose = { requestWindowClose(onDismiss, {}) },
                        onSegment = { navigateTo(stack.take(it + 1)) },
                        onOpenPathInput = ::openPathInput,
                        onToggleQuickFilter = {
                            quickFilterOpen = !quickFilterOpen
                            if (quickFilterOpen) clearFileSearch() else quickFilter = ""
                        }
                    )
                    val inlineNotices = selected == null && managerPage == null && navigation == "目录" && location != null
                    if (!inlineNotices) browserNotices()
                    GmoHairlineDivider(colors = gmo)
                        if (rootWorkspaceTarget != null || rootScopeTarget != null) {
                            FileBrowserRootScopeBanner(
                                rootWorkspaceTarget = rootWorkspaceTarget,
                                rootScopeTarget = rootScopeTarget,
                                busy = rootActionBusy,
                                onCancel = { rootWorkspaceTarget = null; rootScopeTarget = null },
                                onConfirm = {
                                    val target = rootWorkspaceTarget; val existing = rootScopeTarget; rootActionBusy = true
                                    scope.launch {
                                        try {
                                            if (target != null) navigateTo(listOf(RootFileIo.createWorkspace(target)))
                                            else RootFileIo.allowDirectory(requireNotNull(existing))
                                            refresh++; rootWorkspaceTarget = null; rootScopeTarget = null
                                            message = "Root工作目录已启用；不支持危险递归操作"
                                        } catch (e: CancellationException) { throw e }
                                        catch (e: Exception) { message = e.message ?: "Root目录操作失败" }
                                        finally { rootActionBusy = false }
                                    }
                                }
                            )
                        }
                        val file = selected
                        when {
                            managerPage != null -> Box(Modifier.weight(1f).fillMaxWidth()) {
                                FileManagementPanel(
                                    repository, io, location, initialStack = stack, initialTab = requireNotNull(managerPage),
                                    initialEntry = managerEntry, initialAction = managerAction,
                                    initialAnalyzerSection = analyzerSavedSection,
                                    initialDrillCategory = analyzerSavedCategory,
                                    onAnalyzerStateChanged = { sec, cat -> analyzerSavedSection = sec; analyzerSavedCategory = cat },
                                    onBackHandler = { managerBack = it },
                                    onWindowCloseHandler = { managerWindowClose = it },
                                    onEditingChanged = { managerEditing = it },
                                    initialEntries = managerEntries,
                                    clipboardState = sharedClipboard,
                                    onClose = { updated ->
                                        navigateTo(updated); managerPage = null; returnToManagerPage = null
                                        managerEntry = null; managerEntries = emptyList(); managerAction = null
                                    },
                                    onOpen = { entry, updated ->
                                        val previousManagerPage = managerPage
                                        navigateTo(if (entry.isDirectory) updated + entry.location else updated)
                                        managerPage = null; managerEntry = null; managerAction = null
                                        if (entry.isDirectory) returnToManagerPage = null
                                        else {
                                            returnToManagerPage = previousManagerPage?.takeIf { it == "分析查找" }
                                            selected = entry
                                        }
                                    },
                                    onChanged = { refresh++; onChanged() }
                                )
                            }
                            file != null -> {
                                if (initialFile != null && file.location.singleDocumentUri != null) {
                                    TextButton(modifier = if (compact) Modifier.height(32.dp) else Modifier, onClick = {
                                        val latest = repository.state.value
                                        val page = latest.pages.firstOrNull { page -> page.components.findComponent(initialFile.id) != null }
                                        if (latest.advancedConfig.layoutLocked) message = "布局已锁定，请先解锁后重新选择"
                                        else if (page == null) message = "原文件卡片已删除"
                                        else { fileFolderReturn?.clear(); PanelFileBrowser.requestFile(context, page.id, initialFile.id) }
                                    }) { Text("重选文件/请求读写权限") }
                                }
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    if (editingText) {
                                        FileTextEditor(
                                            fileManager, file, location,
                                            onClose = { editingText = false },
                                            onSaved = { editingText = false; refresh++; message = "已保存 UTF-8 文本" },
                                            installBack = { editorBack = it },
                                            installWindowClose = { editorWindowClose = it }
                                        )
                                    } else {
                                        FilePreviewContent(
                                            file, preview, previewLoading, previewError, io,
                                            panelExpanded && paneActive && paneVisible,
                                            onCancel = {
                                                selected = null
                                                if (returnToManagerPage != null) {
                                                    managerPage = returnToManagerPage; returnToManagerPage = null
                                                }
                                            },
                                            compact = compact
                                        )
                                    }
                                }
                            }
                            navigation == "最近" || navigation == "收藏" -> FileBrowserBookmarksView(
                                bookmarks = if (navigation == "最近") config.recent else config.favorites,
                                isFavorites = navigation == "收藏",
                                palette = palette,
                                modifier = Modifier.weight(1f),
                                onOpenEntry = { entry ->
                                    search = ""
                                    if (entry.isDirectory) { navigateTo(listOf(entry.location)); navigation = "目录" }
                                    else selected = entry
                                },
                                onRemoveFavorite = { saved ->
                                    repository.updateFileBrowserConfig { cfg -> cfg.copy(favorites = cfg.favorites.filterNot { it == saved }) }
                                }
                            )
                            navigation == "常用" || location == null -> Box(Modifier.weight(1f).fillMaxWidth()) {
                                FileBrowserRoots(
                                    config = config, io = io, readableRoots = readableRoots, checkingRoots = checkingRoots,
                                    onOpen = { root ->
                                        runCatchingCancellable { navigateTo(listOf(io.rootLocation(root))); navigation = "目录"; search = "" }
                                            .onFailure { message = it.message ?: "目录书签无效，请重新授权" }
                                    },
                                    onOpenShared = {
                                        if (io.hasAllFilesAccess()) { navigateTo(listOf(io.sharedLocation())); navigation = "目录" }
                                        else message = "点击「去授权」开启共享存储访问，或添加下方常用目录"
                                    },
                                    onOpenRoot = { root -> navigateTo(listOf(root)); navigation = "目录"; search = "" },
                                    onOpenQuickFolder = { folder, label, wildcard -> openQuickCommonFolder(folder, label, wildcard) },
                                    onOpenStorageAnalyzer = ::openStorageAnalyzer,
                                    onOpenFavorites = { changeNavigation("收藏") },
                                    onOpenRecent = { changeNavigation("最近") },
                                    onAuthorizeShared = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) PanelFileBrowser.requestAllFiles(context)
                                        else PanelFileBrowser.requestDirectory(context)
                                    },
                                    onAdd = { PanelFileBrowser.requestDirectory(context) },
                                    onReauthorize = { PanelFileBrowser.requestDirectory(context, it.uri) },
                                    onRemove = { root -> repository.updateFileBrowserConfig { it.copy(roots = it.roots.filterNot { bookmark -> bookmark.uri == root.uri }) } }
                                )
                            }
                            else -> FileBrowserDirectoryContent(
                                state = DirectoryContentState(
                                    location = location, config = config, entries = entries, shownEntries = shownEntries,
                                    activeResults = activeResults, loading = loading, error = error, message = message,
                                    compact = compact, currentWritable = currentWritable, selectingFiles = selectingFiles,
                                    selectedFileKeys = selectedFileKeys, selectionOperable = selectionOperable,
                                    otherSide = otherSide, quickFilterOpen = quickFilterOpen, quickFilter = quickFilter,
                                    searchOpen = searchOpen, search = search, searchSubdirectories = searchSubdirectories,
                                    searchRegex = searchRegex, finding = finding, findProgress = findProgress,
                                    findError = findError, categoryFilter = categoryFilter,
                                    directoryObservation = directoryObservation, transferBusy = transferBusy
                                ),
                                callbacks = DirectoryContentCallbacks(
                                    onQuickFilterChange = { quickFilter = it },
                                    onCloseQuickFilter = { quickFilter = ""; quickFilterOpen = false; keyboard?.hide(); focusManager.clearFocus() },
                                    onToggleQuickFilter = { quickFilterOpen = !quickFilterOpen; if (quickFilterOpen) clearFileSearch() else quickFilter = "" },
                                    onSearchChange = ::updateSearch,
                                    onSearchFocusChange = { searchFocused = it },
                                    onSubmitSearch = ::submitFileSearch,
                                    onOpenSearchOptions = { searchOptionsMenu = true },
                                    onCancelSearch = { searchController.cancelByUser() },
                                    onContinueSearch = { cursor -> findFiles(cursor) },
                                    onClearSearch = { clearFileSearch() },
                                    onCycleSortOrder = {
                                        val orders = FileBrowserSortOrder.entries
                                        val next = orders[(orders.indexOf(config.sortOrder) + 1) % orders.size]
                                        repository.updateFileBrowserConfig { it.copy(sortOrder = next) }
                                        scope.launch { fileListState.scrollToItem(0) }
                                    },
                                    onToggleSortDirection = {
                                        repository.updateFileBrowserConfig { it.copy(sortDescending = !it.sortDescending) }
                                        scope.launch { fileListState.scrollToItem(0) }
                                    },
                                    onSelectCategory = { cat -> categoryFilter = cat; if (cat != FileCategory.ALL) quickFilter = "" },
                                    onToggleApkFilter = {
                                        val apkActive = quickFilter.trim() == "*.apk,*.aab"
                                        categoryFilter = FileCategory.ALL
                                        quickFilter = if (apkActive) "" else "*.apk,*.aab"
                                    },
                                    onOpenStorageAnalyzer = ::openStorageAnalyzer,
                                    onRefresh = { io.expireDirectory(location); refresh++ },
                                    onCancelTransfer = { transferJob?.cancel() },
                                    onGoBack = goBack,
                                    onToggleEntrySelection = { entry ->
                                        if (entry.blockedReason != null) message = entry.blockedReason
                                        else selection = selection.toggle(entry)
                                    },
                                    onEntryAction = ::performEntryAction,
                                    onOpenEntry = { entry ->
                                        if (entry.blockedReason != null) message = entry.blockedReason
                                        else if (entry.isDirectory) { navigateTo(stack + entry.location); search = "" }
                                        else { keyboard?.hide(); focusManager.clearFocus(); searchFocused = false; selected = entry }
                                    },
                                    onCopySelected = { selection.transfer(location, false)?.let(onTransferToOther) },
                                    onMoveSelected = { selection.transfer(location, true)?.let(onTransferToOther) },
                                    onDeleteSelected = { requestDeletion(selectedRecords.values) },
                                    onOpenSelectionMenu = { actionSheet = "selection" }
                                ),
                                palette = palette,
                                fileListState = fileListState,
                                filterFocusRequester = filterFocusRequester,
                                searchFocusRequester = searchFocusRequester,
                                modifier = Modifier.weight(1f),
                                browserNotices = browserNotices
                            )
                        }
                        if (selected == null && managerPage == null && !selectingFiles) {
                            FileWorkspaceBottomBar(
                                listOf(
                                    FileWorkspaceAction("位置", Icons.Folder) { actionSheet = "places" },
                                    FileWorkspaceAction("新建", Icons.Add, currentWritable) { actionSheet = "new" },
                                    FileWorkspaceAction(if (searchOpen) "收起查找" else "查找", Icons.Search) { toggleSearch() },
                                    FileWorkspaceAction("更多", Icons.MoreVert) { actionSheet = "tools" }
                                )
                            )
                        }
                    }
                }
                if (actionSheet != null && paneActive) FileWorkspaceActionSheet(sheetTitle, sheetActions) { actionSheet = null }
                val previewMenuFile = selected?.takeIf { previewActionsOpen && !editingText && managerPage == null }
                if (previewMenuFile != null && paneActive) {
                    FileWorkspaceActionSheet(
                        "文件操作",
                        buildFilePreviewSheetActions(
                            supportsTextEditing(previewMenuFile), !externalBusy,
                            { previewActionsOpen = false; editingText = true },
                            { previewActionsOpen = false; openSelectedExternally(previewMenuFile, false) },
                            { previewActionsOpen = false; openSelectedExternally(previewMenuFile, true) }
                        )
                    ) { previewActionsOpen = false }
                }
                if (searchOptionsMenu && paneActive) {
                    FileWorkspaceActionSheet(
                        "查找选项",
                        buildFileSearchSheetActions(
                            searchSubdirectories, searchRegex,
                            { searchSubdirectories = !searchSubdirectories; searchOptionsMenu = false },
                            { searchRegex = !searchRegex; searchOptionsMenu = false },
                            { updateSearch(""); searchOptionsMenu = false }
                        )
                    ) { searchOptionsMenu = false }
                }
            }
        }
    pendingDeletion?.let { plan ->
        FileBrowserPendingDeleteDialog(
            plan = plan,
            busy = transferBusy,
            onDismiss = { pendingDeletion = null },
            onConfirm = {
                if (transferBusy || pendingDeletion !== plan) return@FileBrowserPendingDeleteDialog
                pendingDeletion = null; transferBusy = true
                transferJob = scope.launch {
                    var completed = 0
                    val completedKeys = HashSet<String>()
                    val errors = mutableListOf<String>()
                    try {
                        plan.targets.forEach { target ->
                            try {
                                fileManager.delete(target.entry, target.parent)
                                completed++
                                completedKeys += target.entry.location.key
                            }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) { errors += "${target.entry.name}：${e.message}" }
                        }
                        message = "已删除$completed/${plan.targets.size}项" +
                            errors.takeIf { it.isNotEmpty() }?.joinToString("\n", prefix = "\n").orEmpty()
                    } catch (e: CancellationException) {
                        message = "已取消；已删除${completed}项不会回滚"
                        throw e
                    } finally {
                        transferBusy = false; refresh++; onChanged()
                        val remaining = selection.without(completedKeys)
                        selection = remaining
                        selectingFiles = remaining.records.isNotEmpty()
                    }
                }
            }
        )
    }
    if (pathInputOpen) {
        FileBrowserPathInputDialog(
            pathInput = pathInput,
            pathInputError = pathInputError,
            pathInputBusy = pathInputBusy,
            onValueChange = { pathInput = it; pathInputError = null },
            onSubmit = ::submitPathInput,
            onDismiss = ::closePathInput
        )
    }
}

@Composable
private fun FileBrowserTopHeader(
    managerPage: String?,
    selectingFiles: Boolean,
    selected: BrowserEntry?,
    editingText: Boolean,
    showCloseControl: Boolean,
    searchOpen: Boolean,
    navigation: String,
    stack: List<BrowserLocation>,
    location: BrowserLocation?,
    shownEntries: List<BrowserEntry>,
    search: String,
    quickFilter: String,
    quickFilterOpen: Boolean,
    categoryFilter: FileCategory,
    hasActiveSearchResults: Boolean,
    currentWriteAccess: DirectoryWriteAccess,
    selectedFileKeys: Set<String>,
    selectedRecords: Map<String, BrowserEntry>,
    palette: PanelPalette,
    onExitSelection: () -> Unit,
    onUpdateSelection: (FileWorkspaceSelection) -> Unit,
    onGoBack: () -> Unit,
    onOpenPreviewActions: () -> Unit,
    onRequestClose: () -> Unit,
    onSegment: (Int) -> Unit,
    onOpenPathInput: () -> Unit,
    onToggleQuickFilter: () -> Unit
) {
    when {
        managerPage != null -> Unit
        selectingFiles && selected == null -> FileBrowserSelectionHeader(
            shownEntries, selectedFileKeys, selectedRecords, palette, onExitSelection, onUpdateSelection
        )
        selected != null -> FileBrowserPreviewHeader(
            selected.name, editingText, showCloseControl, onGoBack, onOpenPreviewActions, onRequestClose
        )
        !searchOpen || navigation != "目录" || location == null -> FileWorkspacePathBar(
            stack = if (navigation == "目录") stack else emptyList(),
            title = navigation,
            status = formatBrowserHeaderStatus(
                navigation, location, shownEntries, search, quickFilter, categoryFilter, hasActiveSearchResults, currentWriteAccess
            ),
            onBack = onGoBack,
            onSegment = onSegment,
            onInput = onOpenPathInput,
            quickFilterActive = quickFilterOpen || quickFilter.isNotBlank(),
            onQuickFilter = onToggleQuickFilter
        )
    }
}

private fun formatBrowserHeaderStatus(
    navigation: String,
    location: BrowserLocation?,
    shownEntries: List<BrowserEntry>,
    search: String,
    quickFilter: String,
    categoryFilter: FileCategory,
    hasActiveSearchResults: Boolean,
    currentWriteAccess: DirectoryWriteAccess
): String {
    if (navigation != "目录" || location == null) return ""
    val count = browserEntryCountLabel(shownEntries, search, quickFilter, categoryFilter, hasActiveSearchResults)
    val rw = when (currentWriteAccess) {
        DirectoryWriteAccess.CHECKING -> "检测权限中"
        DirectoryWriteAccess.WRITABLE -> "可读写"
        DirectoryWriteAccess.READ_ONLY -> "只读"
    }
    val root = if (location.rootAccess) " · Root" else ""
    val filter = if (quickFilter.isNotBlank()) " · 过滤:$quickFilter" else ""
    return "$count · $rw$root$filter"
}

@Composable
private fun FileBrowserSelectionHeader(
    shownEntries: List<BrowserEntry>,
    selectedFileKeys: Set<String>,
    selectedRecords: Map<String, BrowserEntry>,
    palette: PanelPalette,
    onExitSelection: () -> Unit,
    onUpdateSelection: (FileWorkspaceSelection) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).background(palette.accent.copy(alpha = .09f)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onExitSelection) { Icon(Icons.Close, "退出多选", Modifier.size(20.dp)) }
        Text(
            "已选 ${selectedFileKeys.size} 项",
            Modifier.weight(1f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (selectedRecords.values.any { !it.isDirectory && '.' in it.name }) {
            TextButton(
                onClick = { onUpdateSelection(selectMatchingExtensions(shownEntries, selectedRecords)) },
                modifier = Modifier.heightIn(min = 40.dp),
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) { Text("同后缀", fontSize = 11.sp, maxLines = 1, softWrap = false) }
        }
        TextButton(
            onClick = { onUpdateSelection(FileWorkspaceSelection(shownEntries.filter { it.blockedReason == null }.associateBy { it.location.key })) },
            modifier = Modifier.widthIn(min = 44.dp).heightIn(min = 40.dp),
            contentPadding = PaddingValues(horizontal = 8.dp)
        ) { Text("全选", fontSize = 12.sp, maxLines = 1, softWrap = false) }
        TextButton(
            onClick = { onUpdateSelection(FileWorkspaceSelection(shownEntries.filter { it.blockedReason == null && it.location.key !in selectedFileKeys }.associateBy { it.location.key })) },
            modifier = Modifier.widthIn(min = 44.dp).heightIn(min = 40.dp),
            contentPadding = PaddingValues(horizontal = 8.dp)
        ) { Text("反选", fontSize = 12.sp, maxLines = 1, softWrap = false) }
    }
}

private fun selectMatchingExtensions(
    shownEntries: List<BrowserEntry>,
    selectedRecords: Map<String, BrowserEntry>
): FileWorkspaceSelection {
    val exts = selectedRecords.values
        .filter { !it.isDirectory && '.' in it.name }
        .map { it.name.substringAfterLast('.').lowercase(Locale.ROOT) }
        .toSet()
    val matched = shownEntries.filter {
        it.blockedReason == null && !it.isDirectory &&
            it.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in exts
    }
    return FileWorkspaceSelection(selectedRecords + matched.associateBy { it.location.key })
}

@Composable
private fun FileBrowserPreviewHeader(
    title: String,
    editingText: Boolean,
    showCloseControl: Boolean,
    onGoBack: () -> Unit,
    onOpenPreviewActions: () -> Unit,
    onRequestClose: () -> Unit
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onGoBack) { Icon(Icons.ArrowBack, "返回文件列表", Modifier.size(20.dp)) }
        Text(title, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!editingText) {
            IconButton(onClick = onOpenPreviewActions, modifier = Modifier.size(48.dp)) {
                Icon(Icons.MoreVert, "预览更多操作", Modifier.size(20.dp))
            }
        }
        if (showCloseControl) IconButton(onClick = onRequestClose) { Icon(Icons.Close, "关闭文件浏览") }
    }
}
