package com.example.globalminusone.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.customcard.CustomCardInstallRecord
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.panel.customcard.BuiltInTemplatesInstallResult
import com.example.globalminusone.ui.panel.customcard.CustomCardSettingsGuideDialog
import com.example.globalminusone.ui.panel.customcard.formatBuiltInTemplatesInstallToast
import com.example.globalminusone.ui.panel.customcard.formatCustomCardImportCommitError
import com.example.globalminusone.ui.panel.customcard.installBuiltInTemplatesDetailed
import com.example.globalminusone.ui.panel.customcard.stageLoadedCardForPreview
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
internal data class CustomCardManagerStatus(
    val message: String,
    val isError: Boolean
)

internal fun buildBuiltInTemplatesInstallStatus(result: BuiltInTemplatesInstallResult): CustomCardManagerStatus =
    CustomCardManagerStatus(
        message = formatBuiltInTemplatesInstallToast(result),
        isError = result.failedCount > 0 || result.installedCount <= 0
    )

@Stable
internal class CustomCardManagerUiState {
    var busy by mutableStateOf(false)
    var status by mutableStateOf<CustomCardManagerStatus?>(null)
        private set
    var pendingStage by mutableStateOf<StagedCustomCardPackage?>(null)
    var pendingOverwriteStage by mutableStateOf<StagedCustomCardPackage?>(null)
    var previewInstalled by mutableStateOf<StagedCustomCardPackage?>(null)
    var showManagerDialog by mutableStateOf(false)
    var showPasteDialog by mutableStateOf(false)
    var showGuideDialog by mutableStateOf(false)
    var permissionCardId by mutableStateOf<String?>(null)
    var permissionErrorMessage by mutableStateOf<String?>(null)
    var pendingDeleteId by mutableStateOf<String?>(null)
    var deleteErrorMessage by mutableStateOf<String?>(null)
    var importErrorMessage by mutableStateOf<String?>(null)

    fun dismissOverwriteConfirmIfAllowed(): Boolean {
        if (!canDismissBusyDialog(busy)) return false
        pendingOverwriteStage = null
        return true
    }

    fun consumeOverwriteStageForCommit(): StagedCustomCardPackage? {
        if (busy) return null
        val staged = pendingOverwriteStage ?: return null
        pendingOverwriteStage = null
        return staged
    }

    fun reconcileMissingCardDialogs(installedIds: Set<String>) {
        if (permissionCardId != null && permissionCardId !in installedIds) {
            permissionCardId = null
            permissionErrorMessage = null
        }
        if (!busy && pendingDeleteId != null && pendingDeleteId !in installedIds) {
            pendingDeleteId = null
            deleteErrorMessage = null
        }
    }

    fun reportSuccess(message: String) {
        status = CustomCardManagerStatus(message = message, isError = false)
    }

    fun reportError(message: String) {
        status = CustomCardManagerStatus(message = message, isError = true)
    }

    fun reportStatus(next: CustomCardManagerStatus) {
        status = next
    }

    fun clearStatus() {
        status = null
    }
}

internal fun canDismissBusyDialog(busy: Boolean): Boolean = !busy

internal fun formatCustomCardPermissionError(cardId: String, failureMessage: String? = null): String =
    if (failureMessage.isNullOrBlank()) "更新卡片权限失败：$cardId，请稍后重试"
    else "更新卡片权限失败：$failureMessage"

@Composable
internal fun CustomCardSettingsEntry(
    modifier: Modifier = Modifier,
    autoLaunchImportToken: Long = 0L,
    onConsumeAutoLaunchImport: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val revision by CustomCardStoreRegistry.revision.collectAsState()
    val errorRevision by CustomCardStoreRegistry.errorRevision.collectAsState()
    val cards by produceState<List<CustomCardInstallRecord>>(emptyList(), revision, errorRevision) {
        value = withContext(Dispatchers.IO) {
            runCatchingCancellable { store.listInstalled() }
                .onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.CUSTOM_CARD,
                        "CARD_LIST_UI_FAIL",
                        "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                    )
                }
                .getOrDefault(emptyList())
        }
    }
    val uiState = remember { CustomCardManagerUiState() }
    var lastConsumedImportToken by rememberSaveable { mutableLongStateOf(0L) }

    val openPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || uiState.busy) return@rememberLauncherForActivityResult
        uiState.busy = true
        scope.launch {
            try {
                inspectSelectedCardUri(context, uri, store)
                    .onSuccess {
                        uiState.importErrorMessage = null
                        uiState.pendingStage = it
                        uiState.clearStatus()
                    }
                    .onFailure {
                        uiState.reportError("导入检查失败：${it.message ?: "未知格式错误"}")
                    }
            } finally {
                uiState.busy = false
            }
        }
    }

    val latestConsumeImport by rememberUpdatedState(onConsumeAutoLaunchImport)
    LaunchedEffect(autoLaunchImportToken) {
        if (autoLaunchImportToken == 0L) {
            lastConsumedImportToken = 0L
            return@LaunchedEffect
        }
        if (autoLaunchImportToken > lastConsumedImportToken) {
            lastConsumedImportToken = autoLaunchImportToken
            latestConsumeImport()
            openPicker.launch(arrayOf("*/*"))
        }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        val gmo = GmoTheme.colors
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
        ) {
            Text(
                "已安装 ${cards.size} 张（启用 ${cards.count { it.meta.enabled }} 张），导入或粘贴代码时可直接实时预览与排错。",
                style = com.example.globalminusone.theme.GmoTypography.hint,
                color = gmo.textSecondary
            )
            CustomCardEntryButtons(
                busy = uiState.busy,
                cardCount = cards.size,
                onImportFileClick = { openPicker.launch(arrayOf("*/*")) },
                onPasteCodeClick = {
                    uiState.importErrorMessage = null
                    uiState.showPasteDialog = true
                },
                onManageClick = { uiState.showManagerDialog = true },
                onGuideClick = { uiState.showGuideDialog = true }
            )
            uiState.status?.let { st ->
                Text(
                    text = st.message,
                    style = com.example.globalminusone.theme.GmoTypography.hint,
                    color = if (st.isError) gmo.destructive else gmo.accentText
                )
            }
        }
        CustomCardEntryDialogs(store = store, cards = cards, uiState = uiState)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun CustomCardEntryButtons(
    busy: Boolean,
    cardCount: Int,
    onImportFileClick: () -> Unit,
    onPasteCodeClick: () -> Unit,
    onManageClick: () -> Unit,
    onGuideClick: () -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        com.example.globalminusone.ui.shared.GmoTonalButton(
            enabled = !busy,
            tone = com.example.globalminusone.ui.shared.GmoButtonTone.PRIMARY,
            onClick = onImportFileClick
        ) { Text("导入文件") }
        com.example.globalminusone.ui.shared.GmoTonalButton(enabled = !busy, onClick = onPasteCodeClick) { Text("粘贴并预览") }
        com.example.globalminusone.ui.shared.GmoTonalButton(enabled = !busy, onClick = onManageClick) { Text("管理 ($cardCount)") }
        com.example.globalminusone.ui.shared.GmoTonalButton(enabled = !busy, onClick = onGuideClick) { Text("指南/提示词") }
    }
}

@Composable
private fun CustomCardEntryDialogs(
    store: CustomCardPackageStore,
    cards: List<CustomCardInstallRecord>,
    uiState: CustomCardManagerUiState
) {
    val scope = rememberCoroutineScope()
    fun executeCommit(staged: StagedCustomCardPackage) {
        if (uiState.busy) return
        uiState.pendingOverwriteStage = null
        uiState.busy = true
        uiState.importErrorMessage = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.commitImport(staged) }
                    .onSuccess { rec ->
                        uiState.pendingOverwriteStage = null
                        uiState.importErrorMessage = null
                        uiState.pendingStage = null
                        uiState.showPasteDialog = false
                        uiState.reportSuccess("已安装「${rec.manifest.name}」(${rec.manifest.id})")
                    }
                    .onFailure { err ->
                        uiState.pendingOverwriteStage = null
                        val msg = formatCustomCardImportCommitError(err)
                        AppRuntimeLogStore.warn(
                            RuntimeLogCategory.CUSTOM_CARD,
                            "CARD_IMPORT_COMMIT_FAIL",
                            "${staged.manifest.id}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                        )
                        uiState.importErrorMessage = msg
                        uiState.reportError(msg)
                    }
            } finally {
                uiState.busy = false
            }
        }
    }
    fun commitStaged(staged: StagedCustomCardPackage) {
        if (uiState.busy) return
        uiState.importErrorMessage = null
        if (cards.any { it.manifest.id == staged.manifest.id }) {
            uiState.pendingOverwriteStage = staged
        } else {
            executeCommit(staged)
        }
    }
    uiState.pendingOverwriteStage?.let { staged ->
        val existingName = cards.firstOrNull { it.manifest.id == staged.manifest.id }?.manifest?.name.orEmpty()
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "覆盖已有自定义卡片？",
                message = "已安装同 ID（${staged.manifest.id}）卡片「${existingName.ifBlank { staged.manifest.name }}」，继续导入将覆盖旧版本代码与清单。",
                confirmLabel = "确认覆盖",
                destructive = true,
                instanceKey = staged.manifest.id to staged.manifest.version,
                onConfirm = {
                    val toCommit = uiState.consumeOverwriteStageForCommit() ?: staged
                    executeCommit(toCommit)
                }
            ),
            busy = uiState.busy,
            onDismiss = { uiState.dismissOverwriteConfirmIfAllowed() }
        )
    }
    uiState.pendingStage?.let { staged ->
        CustomCardImportStudioDialog(
            store = store,
            confirmLabel = "确认导入",
            busy = uiState.busy,
            submitError = uiState.importErrorMessage,
            onClearSubmitError = { uiState.importErrorMessage = null },
            initialStaged = staged,
            onConfirm = ::commitStaged,
            onDismiss = {
                if (canDismissBusyDialog(uiState.busy)) {
                    uiState.pendingOverwriteStage = null
                    uiState.importErrorMessage = null
                    uiState.pendingStage = null
                }
            }
        )
    }
    if (uiState.showPasteDialog) {
        CustomCardImportStudioDialog(
            store = store,
            confirmLabel = "确认导入",
            busy = uiState.busy,
            submitError = uiState.importErrorMessage,
            onClearSubmitError = { uiState.importErrorMessage = null },
            onConfirm = ::commitStaged,
            onDismiss = {
                if (canDismissBusyDialog(uiState.busy)) {
                    uiState.pendingOverwriteStage = null
                    uiState.importErrorMessage = null
                    uiState.showPasteDialog = false
                }
            }
        )
    }
    CustomCardSecondaryDialogs(store = store, cards = cards, uiState = uiState)
}

@Composable
private fun CustomCardSecondaryDialogs(
    store: CustomCardPackageStore,
    cards: List<CustomCardInstallRecord>,
    uiState: CustomCardManagerUiState
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runGuarded: (String, suspend () -> Unit) -> Unit = { actionLabel, block ->
        launchGuardedCustomCardOp(scope, uiState, actionLabel, block)
    }
    fun installSamples() = runGuarded("安装官方示例") {
        val result = withContext(Dispatchers.IO) { installBuiltInTemplatesDetailed(store) }
        uiState.reportStatus(buildBuiltInTemplatesInstallStatus(result))
    }
    if (uiState.showGuideDialog) {
        CustomCardSettingsGuideDialog(
            onInstallSamples = ::installSamples,
            onDismiss = { if (canDismissBusyDialog(uiState.busy)) uiState.showGuideDialog = false },
            busy = uiState.busy
        )
    }
    if (uiState.showManagerDialog) {
        CustomCardManagerDialog(
            cards = cards,
            busy = uiState.busy,
            status = uiState.status,
            onToggle = { id, en ->
                runGuarded("更新卡片状态") { toggleCustomCardEnabled(store, uiState, id, en) }
            },
            onOpenPermissions = {
                uiState.permissionErrorMessage = null
                uiState.permissionCardId = it
            },
            onPreview = { id ->
                runGuarded("加载卡片预览") { loadCustomCardForPreview(store, uiState, id) }
            },
            onShare = { rec ->
                runGuarded("分享卡片") { shareCustomCardPackage(context, store, uiState, rec) }
            },
            onRequestDelete = {
                uiState.deleteErrorMessage = null
                uiState.pendingDeleteId = it
            },
            onInstallSamples = ::installSamples,
            onDismiss = { if (canDismissBusyDialog(uiState.busy)) uiState.showManagerDialog = false }
        )
    }
    CustomCardCardItemSubDialogs(store = store, cards = cards, uiState = uiState, runGuarded = runGuarded)
}

private fun launchGuardedCustomCardOp(
    scope: kotlinx.coroutines.CoroutineScope,
    uiState: CustomCardManagerUiState,
    actionLabel: String,
    block: suspend () -> Unit
) {
    if (uiState.busy) return
    uiState.busy = true
    scope.launch {
        try {
            runCatchingCancellable { block() }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.CUSTOM_CARD,
                    "CARD_MANAGER_UI_IO_FAIL",
                    "$actionLabel: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
                uiState.reportError("${actionLabel}失败：${err.message ?: err.javaClass.simpleName}")
            }
        } finally {
            uiState.busy = false
        }
    }
}

private suspend fun toggleCustomCardEnabled(
    store: CustomCardPackageStore,
    uiState: CustomCardManagerUiState,
    id: String,
    enabled: Boolean
) {
    val ok = withContext(Dispatchers.IO) { store.setEnabled(id, enabled) }
    if (ok) uiState.clearStatus() else uiState.reportError("更新卡片状态失败：$id")
}

private suspend fun loadCustomCardForPreview(
    store: CustomCardPackageStore,
    uiState: CustomCardManagerUiState,
    id: String
) {
    val loaded = withContext(Dispatchers.IO) { store.loadCard(id) }
    if (loaded == null) {
        uiState.reportError("无法加载卡片预览：$id")
    } else {
        uiState.clearStatus()
        uiState.previewInstalled = stageLoadedCardForPreview(loaded)
    }
}

private suspend fun shareCustomCardPackage(
    context: Context,
    store: CustomCardPackageStore,
    uiState: CustomCardManagerUiState,
    rec: CustomCardInstallRecord
) {
    exportAndShareCustomCardZip(context, store, rec)
        .onSuccess { uiState.reportSuccess("已导出干净卡片包「${rec.manifest.name}」（不含私有存储数据）") }
        .onFailure { uiState.reportError("分享失败：${it.message ?: "导出异常"}") }
}

@Composable
private fun CustomCardCardItemSubDialogs(
    store: CustomCardPackageStore,
    cards: List<CustomCardInstallRecord>,
    uiState: CustomCardManagerUiState,
    runGuarded: (String, suspend () -> Unit) -> Unit
) {
    LaunchedEffect(cards, uiState.permissionCardId, uiState.pendingDeleteId, uiState.busy) {
        uiState.reconcileMissingCardDialogs(cards.mapTo(HashSet(cards.size * 2)) { it.manifest.id })
    }
    uiState.permissionCardId?.let { cardId ->
        val record = cards.firstOrNull { it.manifest.id == cardId }
        if (record != null) {
            CustomCardPermissionsDialog(
                record = record,
                busy = uiState.busy,
                errorMessage = uiState.permissionErrorMessage,
                onTogglePermission = { key, rev ->
                    runGuarded("更新卡片权限") { updateCardPermissionWithFeedback(store, uiState, cardId, key, rev) }
                },
                onDismiss = {
                    if (canDismissBusyDialog(uiState.busy)) {
                        uiState.permissionCardId = null
                        uiState.permissionErrorMessage = null
                    }
                }
            )
        }
    }
    uiState.previewInstalled?.let { staged ->
        CustomCardInstalledPreviewDialog(staged = staged, onDismiss = { uiState.previewInstalled = null })
    }
    uiState.pendingDeleteId?.let { cardId ->
        CustomCardDeleteConfirmDialog(
            cardId = cardId,
            busy = uiState.busy,
            errorMessage = uiState.deleteErrorMessage,
            onConfirm = {
                runGuarded("删除卡片") { deleteCardWithFeedback(store, uiState, cardId) }
            },
            onDismiss = {
                if (canDismissBusyDialog(uiState.busy)) {
                    uiState.pendingDeleteId = null
                    uiState.deleteErrorMessage = null
                }
            }
        )
    }
}

private suspend fun updateCardPermissionWithFeedback(
    store: CustomCardPackageStore,
    uiState: CustomCardManagerUiState,
    cardId: String,
    key: String,
    revoked: Boolean
) {
    uiState.permissionErrorMessage = null
    val outcome = withContext(Dispatchers.IO) {
        runCatchingCancellable { store.setPermissionRevoked(cardId, key, revoked) }
    }
    outcome.fold(
        onSuccess = { ok ->
            if (!ok) {
                val msg = formatCustomCardPermissionError(cardId)
                uiState.permissionErrorMessage = msg
                uiState.reportError(msg)
            } else {
                uiState.clearStatus()
            }
        },
        onFailure = { err ->
            val msg = formatCustomCardPermissionError(cardId, err.message ?: err.javaClass.simpleName)
            uiState.permissionErrorMessage = msg
            uiState.reportError(msg)
        }
    )
}

private suspend fun deleteCardWithFeedback(
    store: CustomCardPackageStore,
    uiState: CustomCardManagerUiState,
    cardId: String
) {
    val outcome = withContext(Dispatchers.IO) {
        runCatchingCancellable { store.deleteCard(cardId) }
    }
    outcome.fold(
        onSuccess = { deleted ->
            if (deleted) {
                uiState.pendingDeleteId = null
                uiState.deleteErrorMessage = null
                uiState.reportSuccess("已删除卡片 $cardId")
            } else {
                val msg = "删除卡片 $cardId 失败，请稍后重试"
                uiState.deleteErrorMessage = msg
                uiState.reportError(msg)
            }
        },
        onFailure = { err ->
            val msg = "删除卡片 $cardId 失败：${err.message ?: err.javaClass.simpleName}"
            uiState.deleteErrorMessage = msg
            uiState.reportError(msg)
        }
    )
}

@NonRestartableComposable
@Composable
private fun CustomCardDeleteConfirmDialog(
    cardId: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    errorMessage: String? = null
) {
    val gmo = GmoTheme.colors
    com.example.globalminusone.ui.shared.WorkspaceDialogFrame(
        title = "删除自定义卡片",
        onDismiss = { if (canDismissBusyDialog(busy)) onDismiss() },
        dismissOnClickOutside = canDismissBusyDialog(busy),
        scrollableContent = true,
        confirmButton = {
            com.example.globalminusone.ui.shared.GmoTonalButton(
                enabled = !busy,
                tone = com.example.globalminusone.ui.shared.GmoButtonTone.DESTRUCTIVE,
                onClick = onConfirm
            ) { Text(if (busy) "删除中…" else "删除") }
        },
        dismissButton = {
            com.example.globalminusone.ui.shared.GmoTextButton(
                enabled = !busy,
                contentColor = gmo.textSecondary,
                onClick = onDismiss
            ) { Text("取消") }
        }
    ) {
        Text(
            "确认卸载卡片 `$cardId` 及其私有存储数据？面板中引用它的组件将显示占位提示。",
            color = gmo.textSecondary,
            style = com.example.globalminusone.theme.GmoTypography.rowLabel
        )
        if (!errorMessage.isNullOrBlank()) {
            Text(
                text = errorMessage,
                style = com.example.globalminusone.theme.GmoTypography.hint,
                color = gmo.destructive
            )
        }
    }
}

@Composable
private fun CustomCardManagerDialog(
    cards: List<CustomCardInstallRecord>,
    onToggle: (String, Boolean) -> Unit,
    onOpenPermissions: (String) -> Unit,
    onPreview: (String) -> Unit,
    onShare: (CustomCardInstallRecord) -> Unit,
    onRequestDelete: (String) -> Unit,
    onInstallSamples: () -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    status: CustomCardManagerStatus? = null
) {
    val gmo = GmoTheme.colors
    com.example.globalminusone.ui.shared.WorkspaceDialogFrame(
        title = "已安装自定义卡片",
        onDismiss = { if (canDismissBusyDialog(busy)) onDismiss() },
        dismissOnClickOutside = canDismissBusyDialog(busy),
        dismissButton = {
            com.example.globalminusone.ui.shared.GmoTextButton(
                enabled = !busy,
                contentColor = gmo.accentText,
                onClick = onInstallSamples
            ) { Text("安装官方示例") }
        },
        confirmButton = {
            com.example.globalminusone.ui.shared.GmoTonalButton(
                enabled = !busy,
                tone = com.example.globalminusone.ui.shared.GmoButtonTone.PRIMARY,
                onClick = onDismiss
            ) { Text("完成") }
        }
    ) {
        status?.takeIf { it.message.isNotBlank() }?.let { st ->
            Text(
                text = st.message,
                style = com.example.globalminusone.theme.GmoTypography.hint,
                color = if (st.isError) gmo.destructive else gmo.accentText
            )
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())
        ) {
            if (cards.isEmpty()) {
                Text("暂无已安装的自定义卡片。", style = com.example.globalminusone.theme.GmoTypography.hint, color = gmo.textSecondary)
            } else {
                cards.forEach { rec ->
                    InstalledCardManageRow(rec, onToggle, onOpenPermissions, onPreview, onShare, onRequestDelete, busy)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun InstalledCardManageRow(
    rec: CustomCardInstallRecord,
    onToggle: (String, Boolean) -> Unit,
    onOpenPermissions: (String) -> Unit,
    onPreview: (String) -> Unit,
    onShare: (CustomCardInstallRecord) -> Unit,
    onRequestDelete: (String) -> Unit,
    busy: Boolean = false
) {
    val tag = if (rec.manifest.runtime == CustomCardRuntime.WEBVIEW) "HTML/JS" else "JSON"
    val totalPerms = rec.manifest.parsedPermissions().size
    val activePerms = rec.effectivePermissions().size
    val permLabel = if (totalPerms == 0) "权限(无)" else "权限($activePerms/$totalPerms)"
    val colors = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.surfaceWell,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${rec.manifest.name} [$tag]",
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${rec.manifest.id} · v${rec.manifest.version}",
                        style = com.example.globalminusone.theme.GmoTypography.hint,
                        color = colors.textSecondary
                    )
                }
                GmoCompactSwitch(
                    checked = rec.meta.enabled,
                    enabled = !busy,
                    onCheckedChange = { checked -> onToggle(rec.manifest.id, checked) },
                    colors = colors
                )
            }
            val displayError = com.example.globalminusone.data.diagnostics.AgentLogRedactor.redact(rec.meta.lastError, maxChars = 240)
            if (displayError.isNotBlank()) {
                Text(
                    text = "最近异常：$displayError",
                    style = com.example.globalminusone.theme.GmoTypography.hint,
                    color = colors.destructive,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                com.example.globalminusone.ui.shared.GmoTextButton(enabled = !busy, onClick = { onOpenPermissions(rec.manifest.id) }) { Text(permLabel) }
                com.example.globalminusone.ui.shared.GmoTextButton(enabled = !busy, onClick = { onPreview(rec.manifest.id) }) { Text("预览") }
                com.example.globalminusone.ui.shared.GmoTextButton(enabled = !busy, onClick = { onShare(rec) }) { Text("分享") }
                com.example.globalminusone.ui.shared.GmoTextButton(
                    enabled = !busy,
                    contentColor = colors.destructive,
                    onClick = { onRequestDelete(rec.manifest.id) }
                ) { Text("删除") }
            }
        }
    }
}

private suspend fun inspectSelectedCardUri(
    context: Context,
    uri: Uri,
    store: CustomCardPackageStore
): Result<StagedCustomCardPackage> = withContext(Dispatchers.IO) {
    val fileName = queryDisplayName(context, uri)
    val bytesResult = readBoundedPackageBytes(context, uri)
    val bytes = bytesResult.getOrElse { return@withContext Result.failure(it) }
    store.inspectPackage(bytes, fileName)
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    val queried = runCatchingCancellable {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
    return queried?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment ?: "custom_card.gmocard.json"
}

private fun readBoundedPackageBytes(context: Context, uri: Uri): Result<ByteArray> = runCatchingCancellable {
    val input = context.contentResolver.openInputStream(uri)
        ?: throw IOException("无法读取所选卡片文件")
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    input.use { stream ->
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            total += read
            require(total <= CustomCardPackageStore.MAX_PACKAGE_BYTES) { "卡片包体积超过 5 MB 上限" }
            out.write(buffer, 0, read)
        }
    }
    out.toByteArray()
}
