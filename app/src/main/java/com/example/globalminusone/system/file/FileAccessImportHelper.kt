package com.example.globalminusone.system.file

import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.example.globalminusone.core.ports.ActivityEntryRequests
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner
import com.example.globalminusone.core.ports.FileAccessRequest
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.data.backup.PanelBackupPageImportBridge
import com.example.globalminusone.data.customcard.CustomCardFileOps
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
import com.example.globalminusone.data.customcard.PanelCustomCardImportTarget
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.panels.PanelsBackupImporter
import com.example.globalminusone.data.panels.SafeZipReader
import com.example.globalminusone.system.queryDocumentDisplayName
import com.example.globalminusone.system.readBoundedDocumentBytes
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicLong

internal fun Context.fileActivityEntryRequestsOrNull(): ActivityEntryRequests? =
    (applicationContext as? ActivityEntryRequestsOwner)?.activityEntryRequests
        ?: (this as? ActivityEntryRequestsOwner)?.activityEntryRequests

internal fun inspectCustomCardUriForPanel(
    context: Context,
    uri: Uri,
    target: PanelCustomCardImportTarget
) {
    val fileName = queryDocumentDisplayName(context, uri, "custom_card.gmocard.json")
    val bytes = readBoundedDocumentBytes(
        context = context,
        uri = uri,
        maxBytes = CustomCardPackageStore.MAX_PACKAGE_BYTES,
        limitLabel = "卡片包体积超过 5 MB 上限"
    )
    val store = CustomCardPackageStore.forAppFilesDir(context.filesDir)
    store.inspectPackage(bytes, fileName)
        .onSuccess { staged ->
            CustomCardPanelImportBridge.publish(target = target, staged = staged, fileName = fileName)
        }
        .onFailure { err ->
            val rawText = if (!CustomCardFileOps.hasZipMagic(bytes) && bytes.size <= 512 * 1024) {
                bytes.toString(Charsets.UTF_8)
            } else {
                ""
            }
            CustomCardPanelImportBridge.publish(
                target = target,
                fileName = fileName,
                rawText = rawText,
                errorMessage = err.message ?: "未知格式错误"
            )
        }
}

internal fun inspectBackupPageUriForPanel(
    context: Context,
    repository: MinusOneRepository,
    uri: Uri
) {
    val bytes = readBoundedDocumentBytes(
        context = context,
        uri = uri,
        maxBytes = NativeBackupCodec.MAX_ARCHIVE_BYTES,
        limitLabel = "备份文件超过 48 MB 安全大小限制"
    )
    if (SafeZipReader.looksLikePanelsArchive(bytes)) {
        val archive = PanelsBackupImporter.parseBytes(bytes)
        PanelBackupPageImportBridge.publish(panelsArchive = archive)
    } else {
        val backup = NativeBackupStore(context, repository).preview(ByteArrayInputStream(bytes))
        PanelBackupPageImportBridge.publish(nativeBackup = backup)
    }
}

internal object FileAccessLaunchGuard {
    private const val DEBOUNCE_WINDOW_NS = 600_000_000L
    private val lastLaunchNanos = AtomicLong(0L)

    fun tryAcquire(nowNanos: Long = System.nanoTime()): Boolean {
        while (true) {
            val prev = lastLaunchNanos.get()
            if (prev != 0L && nowNanos - prev in 0 until DEBOUNCE_WINDOW_NS) return false
            if (lastLaunchNanos.compareAndSet(prev, nowNanos)) return true
        }
    }

    internal fun resetForTest() {
        lastLaunchNanos.set(0L)
    }
}

internal fun canLaunchFileAccessPicker(): Boolean = FileAccessLaunchGuard.tryAcquire()

internal fun dispatchFileAccessRequest(
    context: Context,
    request: FileAccessRequest,
    failureCode: String,
    onFailure: () -> Unit
): Boolean {
    if (!canLaunchFileAccessPicker()) return false
    val requests = context.fileActivityEntryRequestsOrNull()
    if (requests == null) {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.FILE,
            failureCode,
            "ActivityEntryRequestsOwner 未绑定，无法处理 ${request.javaClass.simpleName}"
        )
        onFailure()
        return false
    }
    val launched = requests.openFileAccess(request)
    if (!launched) onFailure()
    return launched
}

internal fun launchCustomCardFileImportPicker(
    context: Context,
    pageId: String?,
    targetContainerId: String? = null,
    beforeId: String? = null,
    targetGridCell: Pair<Int, Int>? = null
) {
    dispatchFileAccessRequest(
        context = context,
        request = FileAccessRequest.PickCustomCardFile(
            pageId = pageId,
            containerId = targetContainerId,
            beforeComponentId = beforeId,
            targetGridCol = targetGridCell?.first,
            targetGridRow = targetGridCell?.second
        ),
        failureCode = "CUSTOM_CARD_PICKER_LAUNCH_FAIL"
    ) {
        Toast.makeText(context, "无法打开卡片文件选择器", Toast.LENGTH_SHORT).show()
    }
}

internal fun launchBackupPageFileImportPicker(context: Context) {
    dispatchFileAccessRequest(
        context = context,
        request = FileAccessRequest.PickBackupPageFile,
        failureCode = "BACKUP_PAGE_PICKER_LAUNCH_FAIL"
    ) {
        Toast.makeText(context, "无法打开备份文件选择器", Toast.LENGTH_SHORT).show()
    }
}
