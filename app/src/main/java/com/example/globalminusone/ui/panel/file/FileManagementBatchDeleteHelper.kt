package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.DuplicateFileGroup
import com.example.globalminusone.system.file.DuplicateStaleException
import com.example.globalminusone.system.file.FileManagerIo
import com.example.globalminusone.system.file.withoutDeleted
import com.example.globalminusone.system.file.withoutDeletedKeys
import com.example.globalminusone.ui.panel.PanelAlertDialog
import kotlinx.coroutines.CancellationException

internal object FileManagementBatchDeleteHelper {
    data class StaleDuplicateCandidate(
        val entry: BrowserEntry,
        val reason: String
    )

    private data class DuplicateConstraint(
        val group: DuplicateFileGroup,
        val survivingPeers: List<BrowserEntry>
    )

    private fun duplicateConstraintFor(
        item: BrowserEntry,
        groups: List<DuplicateFileGroup>?,
        selectedKeys: Set<String>
    ): DuplicateConstraint? {
        if (groups.isNullOrEmpty() || item.isDirectory) return null
        val group = groups.firstOrNull { g ->
            g.entries.any { it.location.key == item.location.key }
        } ?: return null
        val survivors = group.entries.filter { it.location.key != item.location.key && it.location.key !in selectedKeys }
        if (survivors.isEmpty()) return null
        return DuplicateConstraint(group, survivors)
    }

    private fun applyDeletedToAnalyzer(
        analyzer: FileManagementAnalyzerState,
        deleted: List<BrowserEntry>
    ) {
        if (deleted.isEmpty()) return
        val delKeys = deleted.map { it.location.key }.toSet()
        analyzer.statistics.value = analyzer.statistics.value?.withoutDeleted(deleted)
        analyzer.duplicateGroups.value = analyzer.duplicateGroups.value?.withoutDeletedKeys(delKeys)
        analyzer.results.value = analyzer.results.value?.let { r ->
            r.copy(entries = r.entries.filterNot { it.location.key in delKeys })
        }
        analyzer.selected.value = analyzer.selected.value - delKeys
    }

    private enum class DeleteOutcome { DELETED, STALE, FAILED }

    private suspend fun FileManagementTaskSession.Task.deleteSingleWorkItem(
        item: BrowserEntry,
        groups: List<DuplicateFileGroup>?,
        selectedSnapshot: Set<String>,
        manager: FileManagerIo
    ): Pair<DeleteOutcome, String?> = try {
        currentTaskProgress("删除 ${item.name}")
        val dup = duplicateConstraintFor(item, groups, selectedSnapshot)
        currentTaskIO {
            if (dup != null) {
                manager.deleteVerifiedDuplicateKeepingAnalyzerCache(
                    item, dup.survivingPeers, dup.group.sha256, dup.group.sizeBytes
                )
            } else {
                manager.deleteKeepingAnalyzerCache(item)
            }
        }
        DeleteOutcome.DELETED to null
    } catch (dupErr: DuplicateStaleException) {
        DeleteOutcome.STALE to (dupErr.message ?: "副本状态变化")
    } catch (e: java.io.IOException) {
        DeleteOutcome.FAILED to "${item.name}：${e.message}"
    } catch (e: IllegalStateException) {
        DeleteOutcome.FAILED to "${item.name}：${e.message}"
    } catch (e: SecurityException) {
        DeleteOutcome.FAILED to "${item.name}：${e.message}"
    }

    suspend fun FileManagementTaskSession.Task.executeBatchDelete(
        work: List<BrowserEntry>,
        selectedSnapshot: Set<String>,
        analyzer: FileManagementAnalyzerState,
        manager: FileManagerIo,
        onStaleDuplicates: (List<StaleDuplicateCandidate>) -> Unit,
        onSetNotice: (String?) -> Unit
    ) {
        val groups = analyzer.duplicateGroups.value
        val deleted = ArrayList<BrowserEntry>()
        val stale = ArrayList<StaleDuplicateCandidate>()
        val failures = ArrayList<String>()
        for (item in work) {
            try {
                val (outcome, msg) = deleteSingleWorkItem(item, groups, selectedSnapshot, manager)
                when (outcome) {
                    DeleteOutcome.DELETED -> deleted.add(item)
                    DeleteOutcome.STALE -> stale += StaleDuplicateCandidate(item, msg.orEmpty())
                    DeleteOutcome.FAILED -> failures += msg.orEmpty()
                }
            } catch (e: CancellationException) {
                checkCurrent()
                applyDeletedToAnalyzer(analyzer, deleted)
                throw e
            }
        }
        applyDeletedToAnalyzer(analyzer, deleted)
        if (analyzer.selected.value.isEmpty()) analyzer.selecting.value = false
        if (stale.isNotEmpty()) onStaleDuplicates(stale)
        val freed = deleted.sumOf { it.size ?: 0L }
        val staleSuffix = if (stale.isEmpty()) "" else "\n已跳过 ${stale.size} 项内容变化文件，请手动复核"
        val failSuffix = if (failures.isEmpty()) "" else "\n" + failures.take(3).joinToString("\n")
        onSetNotice("已删除 ${deleted.size}/${work.size} 项（释放 ${fileBytes(freed)}）$staleSuffix$failSuffix")
    }

    suspend fun FileManagementTaskSession.Task.executeForceDelete(
        candidates: List<StaleDuplicateCandidate>,
        analyzer: FileManagementAnalyzerState,
        manager: FileManagerIo,
        onSetNotice: (String?) -> Unit
    ) {
        val deleted = ArrayList<BrowserEntry>()
        val failures = ArrayList<String>()
        for (cand in candidates) {
            try {
                currentTaskProgress("普通删除 ${cand.entry.name}")
                currentTaskIO { manager.deleteKeepingAnalyzerCache(cand.entry) }
                deleted.add(cand.entry)
            } catch (e: CancellationException) {
                checkCurrent()
                applyDeletedToAnalyzer(analyzer, deleted)
                throw e
            } catch (e: java.io.IOException) {
                failures += "${cand.entry.name}：${e.message}"
            } catch (e: IllegalStateException) {
                failures += "${cand.entry.name}：${e.message}"
            } catch (e: SecurityException) {
                failures += "${cand.entry.name}：${e.message}"
            }
        }
        applyDeletedToAnalyzer(analyzer, deleted)
        val freed = deleted.sumOf { it.size ?: 0L }
        val failSuffix = if (failures.isEmpty()) "" else "\n" + failures.take(3).joinToString("\n")
        onSetNotice("已按普通删除移除 ${deleted.size}/${candidates.size} 项（释放 ${fileBytes(freed)}）$failSuffix")
    }

    @Composable
    fun StaleDuplicateConfirmDialog(
        candidates: List<StaleDuplicateCandidate>,
        busy: Boolean,
        onDismiss: () -> Unit,
        onConfirmManualDelete: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        if (candidates.isEmpty()) return
        PanelAlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("以下 ${candidates.size} 个重复文件状态已变化") },
            text = {
                Column(
                    modifier = modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "删除前复核发现这些文件或其保留副本与扫描时不一致，为防误删唯一原件已自动跳过：",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    candidates.take(8).forEach { cand ->
                        Text("• ${cand.entry.name}：${cand.reason}", fontSize = 11.5.sp)
                    }
                    if (candidates.size > 8) {
                        Text("…等共 ${candidates.size} 项", fontSize = 11.5.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onConfirmManualDelete, enabled = !busy) {
                    Text("按普通删除确认移除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("跳过保留") }
            }
        )
    }
}
