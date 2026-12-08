package com.example.globalminusone

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.example.globalminusone.data.storage.StashSharePolicy
import com.example.globalminusone.data.storage.StashWriteOutcome
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.data.storage.addTextToStashWithResult
import com.example.globalminusone.data.storage.addUriToStashWithResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal const val MAX_STASH_COPY_BYTES = 32L * 1024L * 1024L
internal const val MAX_STASH_SHARED_URIS = 10

internal data class SharedFileMeta(val displayName: String, val sizeBytes: Long?)

internal data class StashIngestOutcome(
    val savedCount: Int,
    val skippedOversizeCount: Int = 0,
    val rejectedFullCount: Int = 0,
    val failedCount: Int = 0,
    val truncatedCount: Int = 0
)

internal fun isWithinStashCopyLimit(
    declaredSizeBytes: Long?,
    maxBytes: Long = MAX_STASH_COPY_BYTES
): Boolean = declaredSizeBytes == null || declaredSizeBytes < 0L || declaredSizeBytes <= maxBytes

internal fun sanitizeStashFileName(displayName: String): String {
    val trimmed = displayName.trim()
    if (trimmed.isEmpty()) return "shared_file"
    return trimmed.replace("..", "_")
        .replace(Regex("[^A-Za-z0-9._\\-\\u4E00-\\u9FFF]"), "_")
        .take(40)
        .ifBlank { "shared_file" }
}

internal fun formatStashIngestToast(outcome: StashIngestOutcome): String {
    val base = when {
        outcome.savedCount > 0 && outcome.rejectedFullCount > 0 ->
            "已暂存 ${outcome.savedCount} 项到负一屏中转站，另有 ${outcome.rejectedFullCount} 项因 30 条均已置顶未写入"
        outcome.savedCount > 0 && outcome.skippedOversizeCount > 0 ->
            "已暂存 ${outcome.savedCount} 项到负一屏中转站，另有 ${outcome.skippedOversizeCount} 个文件超过 32 MB 限制已跳过"
        outcome.savedCount > 0 -> "已暂存 ${outcome.savedCount} 项到负一屏中转站"
        outcome.rejectedFullCount > 0 -> "中转站已满（30 条均已置顶），无法继续暂存"
        outcome.skippedOversizeCount > 0 -> "分享文件超过 32 MB 暂存限制，未能加入中转站"
        outcome.failedCount > 0 -> "共有 ${outcome.failedCount} 项分享内容读取或授权失败，未能加入中转站"
        else -> "未检测到可持久访问的分享内容"
    }
    val extras = buildList {
        if (outcome.savedCount > 0 && outcome.failedCount > 0) add("另有 ${outcome.failedCount} 项读取或授权失败")
        if (outcome.truncatedCount > 0) add("超出单次上限的 ${outcome.truncatedCount} 项已忽略")
    }
    return if (extras.isEmpty()) base else "$base（${extras.joinToString("，")}）"
}

/** Receives system share intents and stashes durable copies/URIs into [TransferStashStore]. */
class ShareToStashActivity : ComponentActivity() {
    private var ingestCompleted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.getBoolean(STATE_INGEST_COMPLETED) == true) {
            ingestCompleted = true
            finishAndRemoveTask()
            return
        }
        val incomingIntent = intent
        lifecycleScope.launch {
            try {
                val outcome = ingestOnIo(incomingIntent)
                ingestCompleted = true
                Toast.makeText(this@ShareToStashActivity, formatStashIngestToast(outcome), Toast.LENGTH_SHORT).show()
            } finally {
                if (!isFinishing) finishAndRemoveTask()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_INGEST_COMPLETED, ingestCompleted)
        super.onSaveInstanceState(outState)
    }

    private companion object {
        const val STATE_INGEST_COMPLETED = "ingest_completed"
    }

    private suspend fun ingestOnIo(
        shareIntent: Intent?,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): StashIngestOutcome = withContext(ioDispatcher) {
        ingestShareIntent(shareIntent)
    }

    private fun ingestShareIntent(shareIntent: Intent?): StashIngestOutcome {
        if (shareIntent == null) return StashIngestOutcome(savedCount = 0)
        if (shareIntent.action != Intent.ACTION_SEND && shareIntent.action != Intent.ACTION_SEND_MULTIPLE) {
            return StashIngestOutcome(savedCount = 0)
        }
        var saved = 0
        var skippedOversize = 0
        var rejectedFull = 0
        var failed = 0
        shareIntent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }?.let { txt ->
            when (addTextToStashWithResult(this, txt)) {
                StashWriteOutcome.SAVED -> saved++
                StashWriteOutcome.REJECTED_FULL -> rejectedFull++
                StashWriteOutcome.PERSIST_FAILED -> failed++
            }
        }
        val mime = shareIntent.type.orEmpty()
        val allUris = extractUris(shareIntent)
        val truncatedCount = (allUris.size - MAX_STASH_SHARED_URIS).coerceAtLeast(0)
        allUris.take(MAX_STASH_SHARED_URIS).forEach { uri ->
            val status = try {
                persistOrCopySharedUri(shareIntent, uri, mime)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                UriIngestStatus.FAILED
            }
            when (status) {
                UriIngestStatus.SAVED -> saved++
                UriIngestStatus.SKIPPED_OVERSIZE -> skippedOversize++
                UriIngestStatus.REJECTED_FULL -> rejectedFull++
                UriIngestStatus.FAILED -> failed++
            }
        }
        return StashIngestOutcome(
            savedCount = saved,
            skippedOversizeCount = skippedOversize,
            rejectedFullCount = rejectedFull,
            failedCount = failed,
            truncatedCount = truncatedCount
        )
    }

    private enum class UriIngestStatus { SAVED, SKIPPED_OVERSIZE, REJECTED_FULL, FAILED }

    private enum class CopyBoundResult { OK, OVERSIZE }

    private sealed interface CacheCopyResult {
        data class Success(val file: File) : CacheCopyResult
        data object Oversize : CacheCopyResult
        data object IoError : CacheCopyResult
    }

    private fun hasReadableShareGrant(shareIntent: Intent, uri: Uri): Boolean {
        val intentGranted = (shareIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0
        val binderGranted = runCatching {
            checkUriPermission(
                uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val persistedGranted = runCatching {
            contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        }.getOrDefault(false)
        return StashSharePolicy.isAcceptableShareUri(
            uri.scheme,
            uri.authority,
            intentGranted || binderGranted || persistedGranted
        )
    }

    private fun persistOrCopySharedUri(shareIntent: Intent, uri: Uri, mime: String): UriIngestStatus {
        if (!hasReadableShareGrant(shareIntent, uri)) return UriIngestStatus.FAILED
        val meta = querySharedFileMeta(uri)
        if (!isWithinStashCopyLimit(meta.sizeBytes)) {
            val status = tryPersistReadableUri(shareIntent, uri, meta.displayName, mime)
            return if (status == UriIngestStatus.FAILED) UriIngestStatus.SKIPPED_OVERSIZE else status
        }
        return when (val copied = copyUriToPrivateCache(uri, meta.displayName)) {
            is CacheCopyResult.Success -> handleCopiedStashCacheFile(copied, meta, mime)
            CacheCopyResult.Oversize -> {
                val status = tryPersistReadableUri(shareIntent, uri, meta.displayName, mime)
                if (status == UriIngestStatus.FAILED) UriIngestStatus.SKIPPED_OVERSIZE else status
            }
            CacheCopyResult.IoError -> tryPersistReadableUri(shareIntent, uri, meta.displayName, mime)
        }
    }

    private fun handleCopiedStashCacheFile(
        copied: CacheCopyResult.Success,
        meta: SharedFileMeta,
        mime: String
    ): UriIngestStatus {
        val ownUri = FileProvider.getUriForFile(this, "${packageName}.files", copied.file)
        return when (
            addUriToStashWithResult(this, ownUri.toString(), meta.displayName, mime, copied.file.absolutePath)
        ) {
            StashWriteOutcome.SAVED -> UriIngestStatus.SAVED
            StashWriteOutcome.REJECTED_FULL -> {
                runCatching { if (copied.file.exists()) copied.file.delete() }
                UriIngestStatus.REJECTED_FULL
            }
            StashWriteOutcome.PERSIST_FAILED -> {
                runCatching { if (copied.file.exists()) copied.file.delete() }
                UriIngestStatus.FAILED
            }
        }
    }

    private fun tryPersistReadableUri(shareIntent: Intent, uri: Uri, displayName: String, mime: String): UriIngestStatus {
        if ((shareIntent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) == 0) return UriIngestStatus.FAILED
        val alreadyPersisted = runCatching {
            contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        }.getOrDefault(false)
        val persisted = try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (_: SecurityException) {
            false
        }
        if (!persisted) return UriIngestStatus.FAILED
        val outcome = addUriToStashWithResult(
            this, uri.toString(), displayName, mime, ownsPersistableUriGrant = !alreadyPersisted
        )
        if (outcome != StashWriteOutcome.SAVED && !alreadyPersisted) {
            runCatching { contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        return when (outcome) {
            StashWriteOutcome.SAVED -> UriIngestStatus.SAVED
            StashWriteOutcome.REJECTED_FULL -> UriIngestStatus.REJECTED_FULL
            StashWriteOutcome.PERSIST_FAILED -> UriIngestStatus.FAILED
        }
    }

    private fun copyUriToPrivateCache(uri: Uri, displayName: String): CacheCopyResult {
        val dir = TransferStashStore.stashCacheDir(this)
        val safeName = sanitizeStashFileName(displayName)
        val outFile = File(dir, "${UUID.randomUUID().toString().take(8)}_$safeName")
        var keepTemp = false
        val boundResult = try {
            contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> copyBounded(input, output) }
            }.also { res -> if (res == CopyBoundResult.OK) keepTemp = true }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            if (!keepTemp) runCatching { if (outFile.exists()) outFile.delete() }
        }
        if (boundResult != CopyBoundResult.OK) {
            return if (boundResult == CopyBoundResult.OVERSIZE) CacheCopyResult.Oversize else CacheCopyResult.IoError
        }
        return CacheCopyResult.Success(outFile)
    }

    private fun copyBounded(input: java.io.InputStream, output: java.io.OutputStream): CopyBoundResult {
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read <= 0) return CopyBoundResult.OK
            total += read
            if (total > MAX_STASH_COPY_BYTES) return CopyBoundResult.OVERSIZE
            output.write(buf, 0, read)
        }
    }

    private fun extractUris(shareIntent: Intent): List<Uri> = when (shareIntent.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                shareIntent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                shareIntent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
        )
        Intent.ACTION_SEND_MULTIPLE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shareIntent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            @Suppress("DEPRECATION")
            shareIntent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }
        else -> emptyList()
    }

    private fun querySharedFileMeta(uri: Uri): SharedFileMeta {
        var name: String? = null
        var size: Long? = null
        try {
            val projection = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            contentResolver.query(uri, projection, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = c.getString(nameIdx)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Fall back to URI segment / bounded stream check below.
        }
        val finalName = name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty().ifBlank { "分享文件" }
        return SharedFileMeta(displayName = finalName, sizeBytes = size)
    }
}
