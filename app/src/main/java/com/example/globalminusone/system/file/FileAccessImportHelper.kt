package com.example.globalminusone.system.file

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.example.globalminusone.FileAccessActivity
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.data.backup.PanelBackupPageImportBridge
import com.example.globalminusone.data.customcard.CustomCardFileOps
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
import com.example.globalminusone.data.customcard.PanelCustomCardImportTarget
import com.example.globalminusone.data.panels.PanelsBackupImporter
import com.example.globalminusone.data.panels.SafeZipReader
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

internal fun queryDocumentDisplayName(context: Context, uri: Uri, fallback: String): String {
    val queried = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
    return queried?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: fallback
}

internal fun readBoundedDocumentBytes(context: Context, uri: Uri, maxBytes: Int, limitLabel: String): ByteArray {
    val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取所选文件")
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    input.use { stream ->
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            require(total <= maxBytes) { limitLabel }
            out.write(buf, 0, read)
        }
    }
    return out.toByteArray()
}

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

internal fun fileAccessPickerFlags(): Int =
    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_ANIMATION

internal fun isOneShotPanelImportAction(action: String?): Boolean =
    action == FileAccessActivity.ACTION_PICK_CUSTOM_CARD_FILE ||
        action == FileAccessActivity.ACTION_PICK_BACKUP_PAGE_FILE

internal fun isAiAttachmentPickAction(action: String?): Boolean =
    action == FileAccessActivity.ACTION_PICK_AI_IMAGE ||
        action == FileAccessActivity.ACTION_PICK_AI_FILE

internal fun readAiCaptureReturnTarget(intent: Intent): AiCaptureReturnTarget =
    AiCaptureReturnTarget.entries.firstOrNull {
        it.name == intent.getStringExtra(FileAccessActivity.EXTRA_AI_RETURN_TARGET)
    } ?: AiCaptureReturnTarget.SETTINGS_AI

internal fun dispatchAiAttachmentPickCompletion(
    context: Context,
    target: AiCaptureReturnTarget,
    toast: String
) {
    if (toast.isNotBlank()) {
        android.widget.Toast.makeText(context.applicationContext, toast, android.widget.Toast.LENGTH_SHORT).show()
    }
    when (target) {
        AiCaptureReturnTarget.PANEL_AI_POD -> {
            ScreenCaptureAiBridge.requestReopenPanelPod()
            PanelFileBrowser.completeAccess(context, "", returnToBrowser = false)
        }
        AiCaptureReturnTarget.PANEL_SUB_AI -> {
            PanelFileBrowser.completeAccess(context, "", returnToBrowser = false)
        }
        AiCaptureReturnTarget.SETTINGS_AI,
        AiCaptureReturnTarget.NONE -> Unit
    }
}

internal fun readCustomCardImportTarget(intent: Intent): PanelCustomCardImportTarget {
    val gc = intent.getIntExtra("target_grid_col", -1)
    val gr = intent.getIntExtra("target_grid_row", -1)
    return PanelCustomCardImportTarget(
        pageId = intent.getStringExtra(FileAccessActivity.EXTRA_PAGE_ID),
        containerId = intent.getStringExtra("container_id"),
        beforeComponentId = intent.getStringExtra("before_component_id"),
        targetGridCell = if (gc >= 0 && gr >= 0) gc to gr else null
    )
}

internal object FileAccessLaunchGuard {
    private const val DEBOUNCE_WINDOW_NS = 600_000_000L
    private val lastLaunchNanos = java.util.concurrent.atomic.AtomicLong(0L)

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

internal fun launchCustomCardFileImportPicker(
    context: Context,
    pageId: String?,
    targetContainerId: String? = null,
    beforeId: String? = null,
    targetGridCell: Pair<Int, Int>? = null
) {
    if (!canLaunchFileAccessPicker()) return
    try {
        context.startActivity(Intent(context, FileAccessActivity::class.java).apply {
            action = FileAccessActivity.ACTION_PICK_CUSTOM_CARD_FILE
            addFlags(fileAccessPickerFlags())
            putExtra(FileAccessActivity.EXTRA_PAGE_ID, pageId)
            putExtra("container_id", targetContainerId)
            putExtra("before_component_id", beforeId)
            targetGridCell?.let { putExtra("target_grid_col", it.first); putExtra("target_grid_row", it.second) }
        })
    } catch (_: Exception) {
        android.widget.Toast.makeText(context, "无法打开卡片文件选择器", android.widget.Toast.LENGTH_SHORT).show()
    }
}

internal fun launchBackupPageFileImportPicker(context: Context) {
    if (!canLaunchFileAccessPicker()) return
    try {
        context.startActivity(Intent(context, FileAccessActivity::class.java).apply {
            action = FileAccessActivity.ACTION_PICK_BACKUP_PAGE_FILE
            addFlags(fileAccessPickerFlags())
        })
    } catch (_: Exception) {
        android.widget.Toast.makeText(context, "无法打开备份文件选择器", android.widget.Toast.LENGTH_SHORT).show()
    }
}
