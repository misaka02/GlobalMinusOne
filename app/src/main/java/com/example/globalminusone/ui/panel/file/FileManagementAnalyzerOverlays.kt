package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileBrowserIo
import com.example.globalminusone.system.file.FileManagerIo
import com.example.globalminusone.system.file.FileRenameRemapper
import com.example.globalminusone.system.file.location
import com.example.globalminusone.system.file.withRenamed
import com.example.globalminusone.system.file.withoutDeleted
import com.example.globalminusone.system.file.withoutDeletedKeys
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.shared.GmoDestructivePill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun FileManagementAnalyzerInspectorOverlay(
    state: FileManagementAnalyzerUiState,
    current: BrowserLocation,
    stack: List<BrowserLocation>,
    reload: Int,
    expanded: Boolean,
    busy: Boolean,
    scope: CoroutineScope,
    browser: FileBrowserIo,
    manager: FileManagerIo,
    repository: MinusOneRepository,
    onFinishInput: () -> Unit,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit,
    onOpenEntry: (BrowserEntry) -> Unit,
    onNavigateToDirectory: (List<BrowserLocation>) -> Unit,
    onFavorite: (List<BrowserEntry>) -> Unit
) {
    val analyzer = state.analyzer
    val inspector = state.inspector
    val activeInspector = inspector.entry.value ?: return
    val entryWritable by produceState(false, activeInspector.location.key, reload, expanded) {
        value = expanded && activeInspector.blockedReason == null && withContext(Dispatchers.IO) {
            manager.canWrite(activeInspector.location)
        }
    }
    AnalyzerInspectorSheet(
        entry = activeInspector,
        root = current,
        properties = inspector.properties.value,
        checksums = inspector.checksums.value,
        hashCompareInput = inspector.hashCompare.value,
        onHashCompareChange = { inspector.hashCompare.value = it },
        writable = entryWritable,
        busy = busy,
        externalBusy = state.externalLaunching,
        renameMode = inspector.renameMode.value,
        renameInput = inspector.renameInput.value,
        onRenameInputChange = { inspector.renameInput.value = it },
        onToggleRename = { onFinishInput(); inspector.toggleRename(activeInspector.name) },
        onConfirmRename = {
            confirmInspectorRename(
                activeInspector, current, busy, analyzer, inspector, manager, repository,
                onFinishInput, onSetNotice, onRunTask
            )
        },
        deleteConfirmMode = inspector.deleteConfirm.value,
        onToggleDeleteConfirm = { onFinishInput(); inspector.toggleDelete() },
        onConfirmDelete = {
            confirmInspectorDelete(
                activeInspector, busy, analyzer, inspector, manager, repository,
                onFinishInput, onSetNotice, onRunTask
            )
        },
        onPreview = {
            val target = activeInspector
            clearInspectorSelection(inspector)
            onOpenEntry(target)
        },
        onOpenParentDirectory = {
            onFinishInput()
            val parentLoc = manager.resolveEntryParent(activeInspector, current)
            val parentStack = manager.resolveParentStack(stack, parentLoc)
            clearInspectorSelection(inspector)
            onNavigateToDirectory(parentStack)
        },
        onOpenExternal = { share ->
            if (!state.externalLaunching) {
                scope.launch {
                    state.externalLaunching = true
                    try { browser.launchExternal(activeInspector, share)?.let(onSetNotice) }
                    finally { state.externalLaunching = false }
                }
            }
        },
        onFavorite = { onFavorite(listOf(activeInspector)) },
        onSelectForBatch = {
            val target = activeInspector
            clearInspectorSelection(inspector)
            analyzer.selecting.value = true
            analyzer.selected.value = analyzer.selected.value + target.location.key
        },
        onComputeChecksums = {
            if (!busy && !activeInspector.isDirectory) {
                onRunTask(false) {
                    inspector.checksums.value = currentTaskIO {
                        manager.calculateChecksums(activeInspector) { bytes ->
                            currentTaskProgress("计算哈希 ${fileBytes(bytes)}")
                        }
                    }
                }
            }
        },
        onCopyNotice = onSetNotice,
        onDismiss = {
            if (!busy) {
                onFinishInput()
                clearInspectorSelection(inspector)
                inspector.renameMode.value = false
                inspector.deleteConfirm.value = false
            }
        }
    )
}

private fun clearInspectorSelection(inspector: FileInspectorState) {
    inspector.entry.value = null
    inspector.properties.value = null
    inspector.checksums.value = null
}

private fun confirmInspectorRename(
    activeInspector: BrowserEntry,
    current: BrowserLocation,
    busy: Boolean,
    analyzer: FileManagementAnalyzerState,
    inspector: FileInspectorState,
    manager: FileManagerIo,
    repository: MinusOneRepository,
    onFinishInput: () -> Unit,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit
) {
    val targetName = inspector.renameInput.value.trim()
    if (!busy && targetName.isBlank()) {
        onSetNotice("名称不能为空")
        return
    }
    if (busy || targetName.isBlank() || targetName == activeInspector.name) return
    onFinishInput()
    inspector.renameMode.value = false
    onRunTask(true) {
        val updated = currentTaskIO { manager.renameKeepingAnalyzerCache(activeInspector, current, targetName) }
        val loc = updated.location
        val canRemapInPlace = FileRenameRemapper.canRemapDirectoryCacheInPlace(activeInspector, loc)
        if (!canRemapInPlace) {
            // SAF directory rename changes opaque provider documentIds; only drop entries that cannot be remapped
            // and inform the user explicitly so cached results never silently vanish without explanation.
            analyzer.statistics.value = null
            analyzer.duplicateGroups.value = null
            analyzer.results.value = null
            analyzer.selected.value = emptySet()
            analyzer.selecting.value = false
        } else {
            analyzer.statistics.value = analyzer.statistics.value?.withRenamed(activeInspector, updated)
            analyzer.duplicateGroups.value = analyzer.duplicateGroups.value?.withRenamed(activeInspector, updated)
            val remap = FileRenameRemapper::remapEntryAfterRename
            analyzer.results.value = analyzer.results.value?.let { r ->
                r.copy(entries = r.entries.map { remap(it, activeInspector, updated) })
            }
        }
        val remapMarks = FileRenameRemapper::remapBookmarksAfterRename
        repository.updateFileBrowserConfig { prev ->
            prev.copy(
                favorites = remapMarks(prev.favorites, activeInspector, loc),
                recent = remapMarks(prev.recent, activeInspector, loc)
            )
        }
        inspector.entry.value = updated
        inspector.properties.value = currentTaskIO {
            runCatchingCancellable { manager.properties(updated) }.onFailure { err ->
                AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "INSPECTOR_PROPS_REFRESH_FAIL", err.message.orEmpty().take(80))
            }.getOrNull()
        }
        onSetNotice(
            if (canRemapInPlace) "已重命名为 ${updated.name}"
            else "已重命名为 ${updated.name}（SAF 目录路径已变化，请重新扫描以刷新分析结果）"
        )
    }
}

private fun confirmInspectorDelete(
    activeInspector: BrowserEntry,
    busy: Boolean,
    analyzer: FileManagementAnalyzerState,
    inspector: FileInspectorState,
    manager: FileManagerIo,
    repository: MinusOneRepository,
    onFinishInput: () -> Unit,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit
) {
    if (busy) return
    onFinishInput()
    inspector.deleteConfirm.value = false
    onRunTask(true) {
        currentTaskProgress("删除 ${activeInspector.name}")
        try {
            currentTaskIO { manager.deleteKeepingAnalyzerCache(activeInspector) }
        } catch (cancelled: CancellationException) {
            analyzer.invalidate()
            throw cancelled
        }
        val keySet = setOf(activeInspector.location.key)
        repository.updateFileBrowserConfig { saved ->
            saved.copy(
                favorites = saved.favorites.filterNot { it.location().key in keySet },
                recent = saved.recent.filterNot { it.location().key in keySet }
            )
        }
        analyzer.statistics.value = analyzer.statistics.value?.withoutDeleted(listOf(activeInspector))
        analyzer.duplicateGroups.value = analyzer.duplicateGroups.value?.withoutDeletedKeys(keySet)
        analyzer.results.value = analyzer.results.value?.let { r ->
            r.copy(entries = r.entries.filterNot { it.location.key in keySet })
        }
        analyzer.selected.value = analyzer.selected.value - keySet
        if (analyzer.selected.value.isEmpty()) analyzer.selecting.value = false
        clearInspectorSelection(inspector)
        onSetNotice("已删除 ${activeInspector.name}（释放 ${fileBytes(activeInspector.size)}）")
    }
}

@Composable
internal fun FileManagementAnalyzerConfirmDialogs(
    state: FileManagementAnalyzerUiState,
    busy: Boolean,
    manager: FileManagerIo,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit
) {
    val analyzer = state.analyzer
    val statistics by analyzer.statistics
    val duplicateGroups by analyzer.duplicateGroups
    val results by analyzer.results
    val analyzerSelected by analyzer.selected
    var staleDuplicateCandidates by remember {
        mutableStateOf<List<FileManagementBatchDeleteHelper.StaleDuplicateCandidate>>(emptyList())
    }

    FileManagementBatchDeleteHelper.StaleDuplicateConfirmDialog(
        candidates = staleDuplicateCandidates,
        busy = busy,
        onDismiss = { staleDuplicateCandidates = emptyList() },
        onConfirmManualDelete = {
            val targets = staleDuplicateCandidates
            staleDuplicateCandidates = emptyList()
            onRunTask(true) {
                with(FileManagementBatchDeleteHelper) {
                    executeForceDelete(targets, analyzer, manager, onSetNotice)
                }
            }
        }
    )

    if (state.batchDeleteConfirm) {
        BatchDeleteConfirmDialog(
            analyzerSelected = analyzerSelected,
            statistics = statistics,
            duplicateGroups = duplicateGroups,
            results = results,
            busy = busy,
            analyzer = analyzer,
            manager = manager,
            onDismiss = { state.batchDeleteConfirm = false },
            onStaleDuplicates = { staleDuplicateCandidates = it },
            onSetNotice = onSetNotice,
            onRunTask = onRunTask
        )
    }

    if (state.cleanAllEmptyConfirm) {
        val emptyDirs = statistics?.emptyDirectories.orEmpty()
        CleanAllEmptyDirsDialog(
            emptyDirs = emptyDirs,
            busy = busy,
            analyzer = analyzer,
            manager = manager,
            onDismiss = { state.cleanAllEmptyConfirm = false },
            onSetNotice = onSetNotice,
            onRunTask = onRunTask
        )
    }
}

private fun resolveSelectedBatchTargets(
    analyzerSelected: Set<String>,
    statistics: com.example.globalminusone.system.file.FileScanResult?,
    duplicateGroups: List<com.example.globalminusone.system.file.DuplicateFileGroup>?,
    results: com.example.globalminusone.system.file.FileSearchResult?
): List<BrowserEntry> {
    val map = LinkedHashMap<String, BrowserEntry>()
    statistics?.categoryFiles?.values?.forEach { list -> list.forEach { map[it.location.key] = it } }
    statistics?.largeFiles?.forEach { map[it.location.key] = it }
    statistics?.apkFiles?.forEach { map[it.location.key] = it }
    duplicateGroups?.forEach { g -> g.entries.forEach { map[it.location.key] = it } }
    results?.entries?.forEach { map[it.location.key] = it }
    return analyzerSelected.mapNotNull { map[it] }
}

@Composable
private fun BatchDeleteConfirmDialog(
    analyzerSelected: Set<String>,
    statistics: com.example.globalminusone.system.file.FileScanResult?,
    duplicateGroups: List<com.example.globalminusone.system.file.DuplicateFileGroup>?,
    results: com.example.globalminusone.system.file.FileSearchResult?,
    busy: Boolean,
    analyzer: FileManagementAnalyzerState,
    manager: FileManagerIo,
    onDismiss: () -> Unit,
    onStaleDuplicates: (List<FileManagementBatchDeleteHelper.StaleDuplicateCandidate>) -> Unit,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit
) {
    val gmo = GmoTheme.colors
    val batchTargets = remember(analyzerSelected, statistics, duplicateGroups, results) {
        resolveSelectedBatchTargets(analyzerSelected, statistics, duplicateGroups, results)
    }
    val reclaimBytes = batchTargets.sumOf { it.size ?: 0L }
    val wipedDuplicateGroups = remember(analyzerSelected, duplicateGroups) {
        duplicateGroups.orEmpty().count { g -> g.entries.size >= 2 && g.entries.all { it.location.key in analyzerSelected } }
    }
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认删除所选 ${batchTargets.size} 个文件？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val tail = if (batchTargets.size > 5) " 等 ${batchTargets.size} 项" else ""
                Text(
                    "预计释放空间：${fileBytes(reclaimBytes)}\n" +
                        "目标示例：${batchTargets.take(5).joinToString("、") { it.name }}$tail\n" +
                        "删除后不可恢复，统计结果将即时更新无需重新扫描。",
                    fontSize = 12.sp
                )
                if (wipedDuplicateGroups > 0) {
                    Text(
                        "⚠ 注意：其中有 $wipedDuplicateGroups 组重复文件的全部副本均已被勾选，删除后将不再保留原件！",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = gmo.destructive
                    )
                }
            }
        },
        confirmButton = {
            GmoDestructivePill(
                label = "确认删除",
                enabled = !busy && batchTargets.isNotEmpty(),
                colors = gmo,
                onClick = {
                    onDismiss()
                    val work = batchTargets.toList()
                    val selectedSnapshot = analyzerSelected.toSet()
                    onRunTask(true) {
                        with(FileManagementBatchDeleteHelper) {
                            executeBatchDelete(work, selectedSnapshot, analyzer, manager, onStaleDuplicates, onSetNotice)
                        }
                    }
                }
            )
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun CleanAllEmptyDirsDialog(
    emptyDirs: List<BrowserLocation>,
    busy: Boolean,
    analyzer: FileManagementAnalyzerState,
    manager: FileManagerIo,
    onDismiss: () -> Unit,
    onSetNotice: (String?) -> Unit,
    onRunTask: (mutates: Boolean, block: suspend FileManagementTaskSession.Task.() -> Unit) -> Unit
) {
    val gmo = GmoTheme.colors
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("一键清理 ${emptyDirs.size} 个空文件夹？") },
        text = { Text("删除前将逐个复核目录确实为空；本地/Root 仅执行非递归空目录删除，SAF 目录因提供方限制将自动跳过保护。", fontSize = 12.sp) },
        confirmButton = {
            GmoDestructivePill(
                label = "确认清理",
                enabled = !busy && emptyDirs.isNotEmpty(),
                colors = gmo,
                onClick = {
                    onDismiss()
                    val targets = emptyDirs.toList()
                    onRunTask(true) { executeCleanAllEmptyDirs(targets, analyzer, manager, onSetNotice) }
                }
            )
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

internal fun pruneEmptyDirsFromAnalyzerState(
    analyzer: FileManagementAnalyzerState,
    dirs: List<BrowserLocation>
) {
    if (dirs.isEmpty()) return
    val removedKeys = dirs.mapTo(HashSet(dirs.size * 2)) { it.key }
    analyzer.statistics.value = analyzer.statistics.value?.withoutDeleted(emptyList(), dirs)
    analyzer.results.value = analyzer.results.value?.let { res ->
        res.copy(entries = res.entries.filterNot { it.location.key in removedKeys })
    }
    analyzer.selected.value = analyzer.selected.value - removedKeys
    if (analyzer.selected.value.isEmpty()) analyzer.selecting.value = false
}

@Suppress("TooGenericExceptionCaught")
private suspend fun FileManagementTaskSession.Task.executeCleanAllEmptyDirs(
    targets: List<BrowserLocation>,
    analyzer: FileManagementAnalyzerState,
    manager: FileManagerIo,
    onSetNotice: (String?) -> Unit
) {
    val removed = ArrayList<BrowserLocation>()
    val failures = ArrayList<String>()
    try {
        for (dirLoc in targets) {
            try {
                currentTaskProgress("清理空目录 ${dirLoc.title}")
                currentTaskIO { manager.deleteEmptyDirectoryKeepingAnalyzerCache(dirLoc) }
                removed.add(dirLoc)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += "${dirLoc.title}：${e.message}"
            }
        }
    } finally {
        pruneEmptyDirsFromAnalyzerState(analyzer, removed)
    }
    val failTail = if (failures.isEmpty()) "" else "\n" + failures.take(3).joinToString("\n")
    onSetNotice("已清理 ${removed.size}/${targets.size} 个空文件夹$failTail")
}
