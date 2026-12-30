package com.example.globalminusone.system.file

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale

internal object FileManagerTransferHelper {
    data class CopiedFileRecord(
        val source: BrowserLocation,
        val target: BrowserLocation,
        val expectedBytes: Long,
        val expectedSha256: String
    )

    data class DirChildSignature(
        val name: String,
        val isDirectory: Boolean
    )

    data class CopiedDirRecord(
        val source: BrowserLocation,
        val target: BrowserLocation,
        val expectedChildren: Set<DirChildSignature>
    )

    class VerifiedCopyManifest(
        val files: MutableList<CopiedFileRecord> = ArrayList(),
        val dirs: MutableList<CopiedDirRecord> = ArrayList()
    )

    data class StreamDigest(val bytes: Long, val sha256: String)

    interface TreeCopyAdapter {
        suspend fun createNode(parent: BrowserLocation, name: String, isDir: Boolean, mime: String): BrowserLocation
        suspend fun listChildren(location: BrowserLocation): List<BrowserEntry>
        fun openInput(location: BrowserLocation): InputStream
        fun openOutput(location: BrowserLocation): OutputStream
        suspend fun deletePartial(entry: BrowserEntry)
        suspend fun onProgress(name: String)
    }

    suspend fun computeStreamDigest(stream: InputStream): StreamDigest {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        stream.use { src ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = src.read(buffer)
                if (read < 0) break
                if (read > 0) {
                    total += read
                    digest.update(buffer, 0, read)
                }
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        return StreamDigest(total, hex)
    }

    private suspend fun copyFileAndRecordDigest(
        openSource: () -> InputStream,
        openTarget: () -> OutputStream
    ): StreamDigest {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        openSource().use { src ->
            openTarget().use { dst ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = src.read(buffer)
                    if (read < 0) break
                    total += read
                    dst.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                }
                dst.flush()
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        return StreamDigest(total, hex)
    }

    suspend fun copyTreeComputingManifest(
        entry: BrowserEntry,
        destination: BrowserLocation,
        depth: Int,
        adapter: TreeCopyAdapter,
        manifest: VerifiedCopyManifest
    ): BrowserLocation {
        currentCoroutineContext().ensureActive()
        check(depth < 64) { "目录嵌套过深" }
        val mime = if (entry.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else entry.mimeType
        val created = adapter.createNode(destination, entry.name, entry.isDirectory, mime)
        var completed = false
        try {
            adapter.onProgress(entry.name)
            if (entry.isDirectory) {
                val expectedChildren = LinkedHashSet<DirChildSignature>()
                adapter.listChildren(entry.location).forEach { child ->
                    check(child.blockedReason == null) { "无法复制受保护目录" }
                    expectedChildren += DirChildSignature(child.name, child.isDirectory)
                    copyTreeComputingManifest(child, created, depth + 1, adapter, manifest)
                }
                manifest.dirs += CopiedDirRecord(entry.location, created, expectedChildren)
            } else {
                val streamDigest = copyFileAndRecordDigest(
                    { adapter.openInput(entry.location) },
                    { adapter.openOutput(created) }
                )
                manifest.files += CopiedFileRecord(
                    entry.location,
                    created,
                    streamDigest.bytes,
                    streamDigest.sha256
                )
            }
            completed = true
            return created
        } finally {
            if (!completed) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatchingCancellable {
                        adapter.deletePartial(
                            BrowserEntry(created, entry.name, entry.isDirectory, entry.mimeType, null, null)
                        )
                    }.onFailure { err ->
                        AppRuntimeLogStore.warn(
                            RuntimeLogCategory.FILE,
                            "TRANSFER_PARTIAL_CLEANUP_FAIL",
                            "${entry.name}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
                        )
                    }
                }
            }
        }
    }

    private suspend fun verifyFileRecord(
        fileRec: CopiedFileRecord,
        openInput: (BrowserLocation) -> InputStream
    ) {
        val targetDigest = computeStreamDigest(openInput(fileRec.target))
        val targetOk = targetDigest.bytes == fileRec.expectedBytes && targetDigest.sha256 == fileRec.expectedSha256
        if (!targetOk) throw IOException("目标回读校验失败（${fileRec.target.title}）")
        val sourceDigest = computeStreamDigest(openInput(fileRec.source))
        val sourceOk = sourceDigest.bytes == fileRec.expectedBytes && sourceDigest.sha256 == fileRec.expectedSha256
        if (!sourceOk) throw IOException("源文件在复制期间发生变化（${fileRec.source.title}）")
    }

    suspend fun verifyCopiedTreeBeforeDelete(
        manifest: VerifiedCopyManifest,
        openInput: (BrowserLocation) -> InputStream,
        listChildren: suspend (BrowserLocation) -> List<BrowserEntry>
    ) {
        for (fileRec in manifest.files) {
            currentCoroutineContext().ensureActive()
            verifyFileRecord(fileRec, openInput)
        }
        for (dirRec in manifest.dirs) {
            currentCoroutineContext().ensureActive()
            val liveSource = listChildren(dirRec.source).mapTo(HashSet()) {
                DirChildSignature(it.name, it.isDirectory)
            }
            if (liveSource != dirRec.expectedChildren) {
                throw IOException("源目录在复制期间发生变化（${dirRec.source.title}）")
            }
            val liveTarget = listChildren(dirRec.target).mapTo(HashSet()) {
                DirChildSignature(it.name, it.isDirectory)
            }
            if (!dirRec.expectedChildren.all { it in liveTarget }) {
                throw IOException("目标目录清单不完整（${dirRec.target.title}）")
            }
        }
    }

    private suspend fun verifyTreeStrict(
        entryName: String,
        manifest: VerifiedCopyManifest,
        openInput: (BrowserLocation) -> InputStream,
        listChildren: suspend (BrowserLocation) -> List<BrowserEntry>,
        onInvalidateDest: () -> Unit
    ) {
        runCatchingCancellable {
            verifyCopiedTreeBeforeDelete(manifest, openInput, listChildren)
        }.onFailure { err ->
            onInvalidateDest()
            val msg = "已复制到目标，但校验未通过，已保留源文件未删除：$entryName（${err.message}）"
            throw IOException(msg, err)
        }
    }

    suspend fun verifyAndDeleteMovedSource(
        entry: BrowserEntry,
        manifest: VerifiedCopyManifest,
        openInput: (BrowserLocation) -> InputStream,
        listChildren: suspend (BrowserLocation) -> List<BrowserEntry>,
        deleteSource: suspend () -> Unit,
        onInvalidateDest: () -> Unit
    ) {
        verifyTreeStrict(entry.name, manifest, openInput, listChildren, onInvalidateDest)
        runCatchingCancellable {
            currentCoroutineContext().ensureActive()
            deleteSource()
        }.onFailure { err ->
            onInvalidateDest()
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.FILE,
                "TRANSFER_MOVE_DELETE_SRC_FAIL",
                "${entry.name}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
            )
            throw IOException("已复制到目标，但源项目未完全删除：${entry.name}；请检查两端，不要重复移动", err)
        }
    }

    fun tryAtomicLocalMove(source: File, destDir: File, targetName: String): BrowserLocation? {
        check(destDir.isDirectory && destDir.canWrite()) { "目标目录不可写" }
        val destFile = File(destDir, targetName)
        return if (FileManagerConditionalOps.trySameVolumeMoveWithoutOverwrite(source, destFile)) {
            BrowserLocation(targetName, path = destFile.absolutePath)
        } else {
            null
        }
    }

    fun tryAtomicSafMove(
        resolver: ContentResolver,
        sourceUri: Uri,
        sourceParentUri: Uri,
        destDirUri: Uri,
        entryName: String,
        destChildNames: Set<String>,
        rootUri: String
    ): BrowserLocation? {
        check(entryName !in destChildNames) { "目标已有同名项目，未覆盖" }
        return try {
            val moved = DocumentsContract.moveDocument(resolver, sourceUri, sourceParentUri, destDirUri)
                ?: return null
            BrowserLocation(entryName, rootUri, DocumentsContract.getDocumentId(moved))
        } catch (_: UnsupportedOperationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IllegalStateException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
