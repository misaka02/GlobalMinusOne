package com.example.globalminusone.ui.panel.editor

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.backup.PanelBackupPageImportBridge
import com.example.globalminusone.data.backup.PanelBackupPageImportResult
import com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
import com.example.globalminusone.data.customcard.PanelCustomCardImportTarget
import com.example.globalminusone.system.file.launchBackupPageFileImportPicker
import com.example.globalminusone.ui.motion.AnimatedOverlayTarget

@Composable
internal fun PanelImportBridgeEffects(
    isPanelOpen: Boolean,
    layoutLocked: Boolean,
    onCustomCardImportReady: (PanelCustomCardImportTarget) -> Unit,
    onBackupPageImportReady: (PanelBackupPageImportResult) -> Unit
) {
    val context = LocalContext.current
    val latestCustomCardReady by rememberUpdatedState(onCustomCardImportReady)
    val latestBackupPageReady by rememberUpdatedState(onBackupPageImportReady)
    val incomingCustomCardImport by CustomCardPanelImportBridge.pending.collectAsState()
    LaunchedEffect(isPanelOpen, layoutLocked, incomingCustomCardImport) {
        val incoming = incomingCustomCardImport ?: return@LaunchedEffect
        if (CustomCardPanelImportBridge.pruneIfExpired()) return@LaunchedEffect
        if (!isPanelOpen || layoutLocked) return@LaunchedEffect
        latestCustomCardReady(incoming.target)
    }
    val incomingBackupPageImport by PanelBackupPageImportBridge.pending.collectAsState()
    LaunchedEffect(isPanelOpen, layoutLocked, incomingBackupPageImport) {
        val incoming = incomingBackupPageImport ?: return@LaunchedEffect
        if (PanelBackupPageImportBridge.pruneIfExpired()) return@LaunchedEffect
        if (!isPanelOpen || layoutLocked || !PanelBackupPageImportBridge.consume(incoming.sequence)) {
            return@LaunchedEffect
        }
        when {
            incoming.cancelled -> Toast.makeText(context, "已取消导入备份页面", Toast.LENGTH_SHORT).show()
            incoming.errorMessage != null ->
                Toast.makeText(context, "备份读取失败：${incoming.errorMessage}", Toast.LENGTH_LONG).show()
            else -> latestBackupPageReady(incoming)
        }
    }
}

@Composable
internal fun PanelPageAndImportModals(
    layoutLocked: Boolean,
    showDeletePageConfirm: Boolean,
    showNewPageTypeDialog: Boolean,
    pendingBackupPageImport: PanelBackupPageImportResult?,
    deleteTargetPageId: String?,
    modalRealPage: Int,
    activeScopeId: String,
    overlayAnimMs: Int,
    repository: MinusOneRepository,
    allowLayoutEdit: () -> Boolean,
    onDismissDeletePage: () -> Unit,
    onDismissNewPage: (reopenCommandSheet: Boolean) -> Unit,
    onScheduleAfterEditExit: (() -> Unit) -> Unit,
    onRequestFinishEditing: () -> Unit,
    onDismissBackupImport: () -> Unit
) {
    val context = LocalContext.current
    if (showDeletePageConfirm && !layoutLocked) {
        DeletePageConfirmModal(
            onConfirm = {
                onDismissDeletePage()
                if (allowLayoutEdit()) {
                    deleteLockedPanelPage(context, repository, deleteTargetPageId, modalRealPage)
                }
            },
            onDismiss = onDismissDeletePage
        )
    }

    if (showNewPageTypeDialog && !layoutLocked) {
        NewPageTypeModal(
            onSelectType = { layoutType: PageLayoutType, customName: String ->
                val created = tryCommitNewPanelPage(
                    allowLayoutEdit = allowLayoutEdit,
                    createPage = { repository.addPage(layoutType, name = customName, subPanelId = activeScopeId) },
                    onDismissSuccess = { onDismissNewPage(true) }
                )
                if (created == NewPageCommitOutcome.WRITE_FAILED) {
                    reportNewPageResult(context, -1)
                }
            },
            onSelectPreset = { preset, customName ->
                val created = tryCommitNewPanelPage(
                    allowLayoutEdit = allowLayoutEdit,
                    createPage = { repository.addPagePreset(preset, customName, subPanelId = activeScopeId) },
                    onDismissSuccess = { onDismissNewPage(true) }
                )
                if (created == NewPageCommitOutcome.WRITE_FAILED) {
                    reportNewPageResult(context, -1)
                }
            },
            onImportFromBackup = {
                if (allowLayoutEdit()) {
                    onDismissNewPage(false)
                    launchBackupPageImportWithPrecheck(
                        context = context,
                        repository = repository,
                        onScheduleAfterEditExit = onScheduleAfterEditExit,
                        onRequestFinishEditing = onRequestFinishEditing
                    )
                }
            },
            onDismiss = { onDismissNewPage(true) }
        )
    }

    AnimatedOverlayTarget(
        targetState = pendingBackupPageImport?.takeUnless { layoutLocked },
        animMs = overlayAnimMs,
        keyOf = { it.sequence }
    ) { backupResult ->
        PanelBackupPageImportModal(
            importResult = backupResult,
            repository = repository,
            onDismiss = onDismissBackupImport
        )
    }
}

private fun deleteLockedPanelPage(
    context: Context,
    repository: MinusOneRepository,
    deleteTargetPageId: String?,
    fallbackPageIndex: Int
) {
    val livePages = repository.state.value.pages
    val resolvedIdx = if (!deleteTargetPageId.isNullOrBlank()) {
        livePages.indexOfFirst { it.id == deleteTargetPageId }
    } else {
        fallbackPageIndex
    }
    if (resolvedIdx < 0 || !repository.deletePage(resolvedIdx)) {
        Toast.makeText(context, "删除页面失败，目标页已变化或仅剩最后一页", Toast.LENGTH_SHORT).show()
    }
}

internal enum class NewPageCommitOutcome {
    LOCKED,
    WRITE_FAILED,
    CREATED
}

internal fun tryCommitNewPanelPage(
    allowLayoutEdit: () -> Boolean,
    createPage: () -> Int,
    onDismissSuccess: () -> Unit
): NewPageCommitOutcome {
    if (!allowLayoutEdit()) return NewPageCommitOutcome.LOCKED
    val addedIndex = createPage()
    if (addedIndex < 0) return NewPageCommitOutcome.WRITE_FAILED
    onDismissSuccess()
    return NewPageCommitOutcome.CREATED
}

private fun reportNewPageResult(context: Context, addedIndex: Int) {
    if (addedIndex < 0) {
        Toast.makeText(context, "新建页面失败，请检查布局锁定或页面上限", Toast.LENGTH_SHORT).show()
    }
}

private fun launchBackupPageImportWithPrecheck(
    context: Context,
    repository: MinusOneRepository,
    onScheduleAfterEditExit: (() -> Unit) -> Unit,
    onRequestFinishEditing: () -> Unit
) {
    if (repository.state.value.advancedConfig.layoutLocked) {
        Toast.makeText(context, "布局已锁定，请先解锁后再导入页面", Toast.LENGTH_SHORT).show()
        return
    }
    val launchImport: () -> Unit = {
        val latest = repository.state.value
        if (latest.editMode || latest.advancedConfig.layoutLocked) {
            Toast.makeText(context, "请先退出编辑并解锁布局后再导入页面", Toast.LENGTH_SHORT).show()
        } else {
            launchBackupPageFileImportPicker(context)
        }
    }
    if (repository.state.value.editMode) {
        onScheduleAfterEditExit(launchImport)
        onRequestFinishEditing()
    } else {
        launchImport()
    }
}
