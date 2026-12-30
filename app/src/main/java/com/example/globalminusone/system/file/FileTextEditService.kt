package com.example.globalminusone.system.file

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.startActivitySafely
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal class FileTextEditService(
    private val appContext: Context,
    private val resolver: ContentResolver,
    private val canWrite: (BrowserLocation) -> Boolean,
    private val checkedLocalFile: (BrowserLocation) -> File,
    private val resolveUri: (BrowserLocation, Boolean) -> Uri,
    private val openInput: (BrowserLocation) -> InputStream,
    private val openOutput: (BrowserLocation) -> OutputStream,
    private val createNode: suspend (BrowserLocation, String, String) -> BrowserLocation,
    private val deleteCreated: suspend (BrowserEntry) -> Unit,
    private val onMutated: (BrowserLocation, BrowserLocation) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main
) {
    private val textRecovery = SafTextRecoveryStore(File(appContext.filesDir, "text-save-recovery"))

    private suspend fun readEditableBytes(location: BrowserLocation): ByteArray = readBoundedEditable(
        if (location.rootAccess) RootFileIo.read(location, MAX_EDIT_TEXT_BYTES + 1).inputStream()
        else openInput(location)
    )

    private fun readBoundedEditable(stream: InputStream): ByteArray = stream.use { source ->
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (result.size() <= MAX_EDIT_TEXT_BYTES) {
            val count = source.read(buffer, 0, minOf(buffer.size, MAX_EDIT_TEXT_BYTES + 1 - result.size()))
            if (count < 0) break
            result.write(buffer, 0, count)
        }
        result.toByteArray()
    }

    suspend fun readText(entry: BrowserEntry): EditableFileText = withContext(ioDispatcher) {
        check(supportsTextEditing(entry)) { "此类型不支持纯文本编辑" }
        decodeEditableText(readEditableBytes(entry.location))
    }

    suspend fun createText(parent: BrowserLocation, name: String, text: String): BrowserLocation =
        withContext(ioDispatcher) {
            val bytes = editableTextBytes(text)
            if (parent.rootAccess) {
                val created = RootFileIo.createText(parent, name, bytes)
                onMutated(parent, created)
                return@withContext created
            }
            val created = createNode(parent, name, "text/plain")
            var written = false
            try {
                currentCoroutineContext().ensureActive()
                openOutput(created).use { it.write(bytes) }
                written = true
                onMutated(parent, created)
                created
            } finally {
                if (!written) {
                    cleanupOrphanCreatedText(parent, created)
                }
            }
        }

    private suspend fun cleanupOrphanCreatedText(parent: BrowserLocation, created: BrowserLocation) {
        withContext(NonCancellable) {
            try {
                runCatchingCancellable {
                    deleteCreated(BrowserEntry(created, created.title, false, "text/plain", null, null))
                }.onFailure { cleanupErr ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.FILE,
                        "CREATE_TEXT_CLEANUP_FAIL",
                        "${created.title}: ${cleanupErr.javaClass.simpleName}: ${cleanupErr.message.orEmpty().take(80)}"
                    )
                }
            } finally {
                onMutated(parent, created)
            }
        }
    }

    suspend fun saveText(
        entry: BrowserEntry,
        expectedFingerprint: String,
        text: String,
        parent: BrowserLocation? = null
    ) = withContext(ioDispatcher) {
        check(supportsTextEditing(entry)) { "此类型不支持纯文本编辑" }
        check(canWrite(entry.location)) { "此文件没有写入授权；请重新选择文件并请求可用写权限，或添加可管理目录" }
        val original = readEditableBytes(entry.location)
        requireUnchangedText(original, expectedFingerprint)
        val bytes = editableTextBytes(text)
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            try {
                when {
                    entry.location.rootAccess -> RootFileIo.write(entry.location, bytes)
                    entry.location.path != null -> FileManagerConditionalOps.writeLocalTextConditionally(
                        checkedLocalFile(entry.location),
                        expectedFingerprint,
                        bytes
                    )
                    else -> {
                        val target = resolveUri(entry.location, true)
                        textRecovery.save(
                            target = target.toString(),
                            name = entry.name,
                            original = original,
                            replacement = bytes,
                            read = { readBoundedEditable(openInput(entry.location)) },
                            replace = { value -> writeSafTruncated(target, value) }
                        )
                    }
                }
            } finally {
                onMutated(parent ?: entry.location, entry.location)
            }
        }
    }

    private fun writeSafTruncated(target: Uri, value: ByteArray) {
        resolver.openOutputStream(target, "wt")?.use {
            it.write(value)
            it.flush()
        } ?: error("提供方未提供可写流")
    }

    suspend fun pendingTextRecovery(entry: BrowserEntry): SafTextRecovery? = withContext(ioDispatcher) {
        if (entry.location.path != null || entry.location.rootAccess) null
        else textRecovery.pending(recoveryKey(entry.location))
    }

    // Identifying/exporting an already-private backup must still work after a provider grant is lost.
    private fun recoveryKey(location: BrowserLocation): String {
        val root = Uri.parse(location.rootUri ?: location.singleDocumentUri ?: error("文件位置无效"))
        check(root.scheme == "content")
        return (if (location.singleDocumentUri != null) {
            root
        } else {
            DocumentsContract.buildDocumentUriUsingTree(root, requireNotNull(location.documentId))
        }).toString()
    }

    private fun checkedRecovery(entry: BrowserEntry, record: SafTextRecovery) {
        check(
            !entry.location.rootAccess &&
                entry.location.path == null &&
                recoveryKey(entry.location) == record.targetKey
        ) { "备份不属于当前文件" }
        textRecovery.original(record)
    }

    suspend fun reviewTextRecovery(entry: BrowserEntry, record: SafTextRecovery): SafTextRestoreReview =
        withContext(ioDispatcher) {
            checkedRecovery(entry, record)
            val current = readEditableBytes(entry.location)
            check(current.size <= MAX_EDIT_TEXT_BYTES) { "当前文件已超过编辑上限；未覆盖，可分享原文备份" }
            SafTextRestoreReview(record, textFingerprint(current), current.toString(Charsets.UTF_8).take(400))
        }

    suspend fun restoreTextRecovery(
        entry: BrowserEntry,
        review: SafTextRestoreReview,
        parent: BrowserLocation?
    ) = withContext(ioDispatcher) {
        checkedRecovery(entry, review.recovery)
        val target = resolveUri(entry.location, true)
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            try {
                textRecovery.restore(
                    record = review.recovery,
                    expectedCurrentHash = review.currentHash,
                    read = { readBoundedEditable(openInput(entry.location)) }
                ) { value -> writeSafTruncated(target, value) }
            } finally {
                onMutated(parent ?: entry.location, entry.location)
            }
        }
    }

    suspend fun listOrphanTextRecoveries(): List<OrphanSafRecovery> =
        withContext(ioDispatcher) { textRecovery.listOrphans() }

    suspend fun dismissOrphanTextRecovery(orphan: OrphanSafRecovery): Boolean =
        withContext(ioDispatcher) { textRecovery.dismissOrphan(orphan) }

    suspend fun shareOrphanTextRecovery(orphan: OrphanSafRecovery) =
        withContext(ioDispatcher) { shareRecoveryFile(textRecovery.orphanFile(orphan)) }

    suspend fun shareTextRecovery(entry: BrowserEntry, record: SafTextRecovery) =
        withContext(ioDispatcher) {
            checkedRecovery(entry, record)
            shareRecoveryFile(textRecovery.original(record))
        }

    private suspend fun shareRecoveryFile(file: File) {
        val uri = FileProvider.getUriForFile(appContext, appContext.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("原文备份", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "分享原文备份")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        withContext(mainDispatcher) {
            check(startActivitySafely(appContext, chooser, failureMessage = null)) { "无法打开系统分享界面" }
        }
    }
}
