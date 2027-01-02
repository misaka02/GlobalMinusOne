package com.example.globalminusone.system.file

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.FileBrowserPolicy
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.privilege.RootWritePolicy
import com.example.globalminusone.system.privilege.UserRootSession
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.ArrayDeque
import java.util.Locale

/** All mutations resolve and verify the real grant at operation time, never from a saved UI label. */
class FileManagerIo(
    context: Context,
    private val browser: FileBrowserIo,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main
) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver

    private val analyzer = FileStorageAnalyzerEngine(
        permissionKey = ::permissionKey,
        checkRead = ::checkRead,
        listDirectory = browser::list,
        openStream = ::openReadableStream,
        ioDispatcher = ioDispatcher
    )

    private val textService = FileTextEditService(
        appContext = app,
        resolver = resolver,
        canWrite = ::canWrite,
        checkedLocalFile = ::checkedFile,
        resolveUri = ::uri,
        openInput = ::input,
        openOutput = ::output,
        createNode = ::create,
        deleteCreated = { deleteOne(it) },
        onMutated = { parent, item ->
            changed(parent)
            browser.invalidateDirectory(item)
            clearScanCache()
        },
        ioDispatcher = ioDispatcher,
        mainDispatcher = mainDispatcher
    )

    fun permissionKey(): String = "${browser.hasAllFilesAccess()}|${UserRootSession.status.value}|" +
        resolver.persistedUriPermissions
            .map { "${it.uri}:${it.isReadPermission}:${it.isWritePermission}" }
            .sorted()
            .joinToString("|")

    private fun checkedFile(location: BrowserLocation): File {
        check(browser.hasAllFilesAccess()) { "未获共享存储管理权限；请使用目录授权或明确授权共享存储" }
        @Suppress("DEPRECATION")
        val root = Environment.getExternalStorageDirectory()
        return File(requireNotNull(location.path)).canonicalFile.also {
            check(FileBrowserPolicy.allowsSharedPath(root, it)) {
                "无法管理共享存储范围以外或Android/data、Android/obb中的文件"
            }
        }
    }

    private fun uri(location: BrowserLocation, write: Boolean = false): Uri {
        val root = Uri.parse(location.rootUri ?: location.singleDocumentUri ?: error("文件位置无效"))
        check(root.scheme == "content") { "文件位置无效" }
        val grant = resolver.persistedUriPermissions.firstOrNull { it.uri == root && it.isReadPermission }
        check(grant != null) { "读取权限已失效，请重新授权" }
        check(!write || grant.isWritePermission) { "此位置为只读授权，请先选择「添加可管理目录」授予写入权限" }
        return if (location.singleDocumentUri != null) {
            root
        } else {
            DocumentsContract.buildDocumentUriUsingTree(root, requireNotNull(location.documentId))
        }
    }

    fun canWrite(location: BrowserLocation): Boolean = runCatchingCancellable {
        when {
            location.rootAccess -> RootWritePolicy.canWrite(RootFileIo.path(location))
            location.path != null -> checkedFile(location).canWrite()
            else -> {
                uri(location, true)
                true
            }
        }
    }.getOrDefault(false)

    fun checkRead(location: BrowserLocation) {
        when {
            location.rootAccess -> RootFileIo.checkSession()
            location.path != null -> checkedFile(location)
            else -> uri(location)
        }
    }

    fun clearScanCache() = analyzer.clearCache()

    fun cachedScan(location: BrowserLocation): FileScanResult? = analyzer.cachedScan(location)

    fun cachedDuplicates(location: BrowserLocation): List<DuplicateFileGroup>? = analyzer.cachedDuplicates(location)

    fun cachedDuplicateScan(location: BrowserLocation): DuplicateScanResult? = analyzer.cachedDuplicateScan(location)

    suspend fun volumes(): List<StorageVolumeInfo> = withContext(ioDispatcher) {
        val manager = app.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        manager.storageVolumes.map { volume ->
            val directory = if (Build.VERSION.SDK_INT >= 30) {
                volume.directory
            } else if (volume.isPrimary) {
                @Suppress("DEPRECATION")
                Environment.getExternalStorageDirectory()
            } else {
                null
            }
            val stat = directory?.let { runCatchingCancellable { StatFs(it.absolutePath) }.getOrNull() }
            StorageVolumeInfo(volume.getDescription(app), volume.isRemovable, stat?.totalBytes, stat?.availableBytes)
        }
    }

    suspend fun properties(entry: BrowserEntry): FileProperties = withContext(ioDispatcher) {
        when {
            entry.location.rootAccess -> {
                RootFileIo.checkSession()
                FileProperties(
                    entry.name,
                    entry.mimeType,
                    entry.size,
                    entry.modified,
                    canWrite(entry.location),
                    "root:${entry.location.path}（逐文件解锁/显式目录范围；不改挂载或SELinux）"
                )
            }
            entry.location.path != null -> {
                val file = checkedFile(entry.location)
                check(file.exists()) { "文件不存在" }
                FileProperties(
                    file.name,
                    if (file.isDirectory) "目录" else entry.mimeType,
                    if (file.isDirectory) null else file.length(),
                    file.lastModified().takeIf { it > 0 },
                    file.canWrite(),
                    file.path
                )
            }
            else -> querySafProperties(entry)
        }
    }

    private fun querySafProperties(entry: BrowserEntry): FileProperties {
        val document = uri(entry.location)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS
        )
        return resolver.query(document, cols, null, null, null)?.use { cursor ->
            check(cursor.moveToFirst()) { "文件不存在或无法读取" }
            val mime = cursor.getString(1) ?: entry.mimeType
            val flags = cursor.getInt(4)
            val writableFlags = DocumentsContract.Document.FLAG_SUPPORTS_WRITE or
                DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE or
                DocumentsContract.Document.FLAG_SUPPORTS_DELETE or
                DocumentsContract.Document.FLAG_SUPPORTS_RENAME
            FileProperties(
                cursor.getString(0) ?: entry.name,
                mime,
                if (cursor.isNull(2) || mime == DocumentsContract.Document.MIME_TYPE_DIR) null
                else cursor.getLong(2).takeIf { size -> size >= 0 },
                if (cursor.isNull(3)) null else cursor.getLong(3).takeIf { time -> time > 0 },
                canWrite(entry.location) && (flags and writableFlags) != 0,
                document.toString()
            )
        } ?: error("无法读取文件属性")
    }

    suspend fun scan(
        location: BrowserLocation,
        force: Boolean = false,
        onProgress: suspend (FileScanProgress) -> Unit
    ): FileScanResult = analyzer.scan(location, force, onProgress)

    suspend fun calculateChecksums(
        entry: BrowserEntry,
        onProgress: suspend (Long) -> Unit = {}
    ): FileChecksums = analyzer.calculateChecksums(entry, onProgress)

    suspend fun findDuplicateFiles(
        location: BrowserLocation,
        force: Boolean = false,
        maxFileBytes: Long = 128L * 1024 * 1024,
        onProgress: suspend (FileScanProgress) -> Unit = {}
    ): List<DuplicateFileGroup> = analyzer.findDuplicateFiles(location, force, maxFileBytes, onProgress)

    suspend fun findDuplicateFilesDetailed(
        location: BrowserLocation,
        force: Boolean = false,
        maxFileBytes: Long = 128L * 1024 * 1024,
        onProgress: suspend (FileScanProgress) -> Unit = {}
    ): DuplicateScanResult = analyzer.findDuplicateFilesDetailed(location, force, maxFileBytes, onProgress)

    /** A page is a display bound only; continuation resumes without re-walking earlier files. */
    suspend fun search(
        location: BrowserLocation,
        name: String,
        category: FileCategory,
        previous: FileSearchCursor? = null,
        includeSubdirectories: Boolean = true,
        regex: Boolean = false,
        onProgress: suspend (FileScanProgress) -> Unit
    ): FileSearchResult = withContext(ioDispatcher) {
        searchFileTree(
            location, name, category, previous,
            ::permissionKey, ::checkRead, { browser.list(it) }, onProgress,
            includeSubdirectories, regex
        )
    }

    private suspend fun create(parent: BrowserLocation, name: String, mime: String): BrowserLocation {
        val checked = validatedFileName(name)
        if (parent.rootAccess) {
            check(mime == DocumentsContract.Document.MIME_TYPE_DIR) { "Root创建文本请用新建文本" }
            return RootFileIo.createDirectory(parent, checked)
        }
        check(browser.list(parent).none { it.name == checked }) { "目标已有同名项目，未覆盖" }
        return if (parent.path != null) {
            val directory = checkedFile(parent)
            check(directory.canWrite()) { "目标目录不可写" }
            val child = File(directory, checked)
            val ok = if (mime == DocumentsContract.Document.MIME_TYPE_DIR) child.mkdir() else child.createNewFile()
            check(ok) { "创建失败" }
            BrowserLocation(checked, path = child.absolutePath)
        } else {
            val created = DocumentsContract.createDocument(resolver, uri(parent, true), mime, checked)
                ?: error("提供方不支持创建此项目")
            BrowserLocation(checked, parent.rootUri, DocumentsContract.getDocumentId(created))
        }
    }

    suspend fun createDirectory(parent: BrowserLocation, name: String) = withContext(ioDispatcher) {
        val created = create(parent, name, DocumentsContract.Document.MIME_TYPE_DIR)
        changed(parent)
        created
    }

    fun resolveEntryParent(entry: BrowserEntry, fallback: BrowserLocation): BrowserLocation {
        entry.parentLocation?.let { return it }
        val path = entry.location.path
        if (path != null && !entry.location.rootAccess) {
            val parentFile = runCatchingCancellable { File(path).canonicalFile.parentFile }.getOrNull()
            if (parentFile != null) {
                @Suppress("DEPRECATION")
                val sharedRoot = Environment.getExternalStorageDirectory()
                if (FileBrowserPolicy.allowsSharedPath(sharedRoot, parentFile)) {
                    return BrowserLocation(parentFile.name.ifBlank { fallback.title }, path = parentFile.absolutePath)
                }
            }
        }
        return fallback
    }

    /** Builds a navigable breadcrumb stack from baseStack down to targetParent for 'Open Parent Directory'. */
    fun resolveParentStack(baseStack: List<BrowserLocation>, targetParent: BrowserLocation): List<BrowserLocation> {
        if (baseStack.isEmpty()) return listOf(targetParent)
        val existingIdx = baseStack.indexOfFirst { it.key == targetParent.key }
        if (existingIdx >= 0) return baseStack.take(existingIdx + 1)
        val anchor = baseStack.last()
        if (anchor.path != null && targetParent.path != null && !anchor.rootAccess && !targetParent.rootAccess) {
            resolveLocalParentStack(baseStack, anchor, targetParent)?.let { return it }
        }
        if (anchor.rootUri != null && anchor.rootUri == targetParent.rootUri &&
            anchor.documentId != null && targetParent.documentId != null
        ) {
            return resolveSafParentStack(baseStack, anchor, targetParent)
        }
        return listOf(targetParent)
    }

    private fun resolveLocalParentStack(
        baseStack: List<BrowserLocation>,
        anchor: BrowserLocation,
        targetParent: BrowserLocation
    ): List<BrowserLocation>? {
        val anchorFile = runCatchingCancellable { File(requireNotNull(anchor.path)).canonicalFile }.getOrNull()
            ?: return null
        val targetFile = runCatchingCancellable { File(requireNotNull(targetParent.path)).canonicalFile }.getOrNull()
            ?: return null
        buildLocalSubChain(anchorFile, targetFile)?.let { return baseStack + it }
        val rootAnchor = baseStack.first()
        val rootFile = rootAnchor.path?.let { runCatchingCancellable { File(it).canonicalFile }.getOrNull() }
            ?: return null
        if (targetFile.path == rootFile.path) return listOf(rootAnchor)
        return buildLocalSubChain(rootFile, targetFile)?.let { listOf(rootAnchor) + it }
    }

    private fun buildLocalSubChain(baseFile: File, targetFile: File): List<BrowserLocation>? {
        val prefix = baseFile.path.trimEnd(File.separatorChar) + File.separator
        if (!targetFile.path.startsWith(prefix)) return null
        val chain = ArrayList<BrowserLocation>()
        var cur: File? = targetFile
        while (cur != null && cur.path != baseFile.path && cur.path.startsWith(prefix)) {
            chain.add(BrowserLocation(cur.name.ifBlank { cur.path }, path = cur.absolutePath))
            cur = cur.parentFile
        }
        chain.reverse()
        return chain
    }

    private fun resolveSafParentStack(
        baseStack: List<BrowserLocation>,
        anchor: BrowserLocation,
        targetParent: BrowserLocation
    ): List<BrowserLocation> {
        val anchorDoc = requireNotNull(anchor.documentId)
        val targetDoc = requireNotNull(targetParent.documentId)
        if (!targetDoc.startsWith("$anchorDoc/")) return baseStack + targetParent
        val segments = targetDoc.removePrefix("$anchorDoc/").split('/').filter { it.isNotEmpty() }
        var acc = anchorDoc
        val chain = segments.map { seg ->
            acc = "$acc/$seg"
            BrowserLocation(seg, anchor.rootUri, acc)
        }
        return baseStack + chain
    }

    private suspend fun performValidatedRename(
        entry: BrowserEntry,
        parent: BrowserLocation,
        name: String
    ): BrowserLocation {
        val checked = validatedFileName(name)
        val actualParent = resolveEntryParent(entry, parent)
        if (entry.location.rootAccess || actualParent.rootAccess) {
            check(entry.location.rootAccess && actualParent.rootAccess) { "不允许跨Root后端重命名" }
            return RootFileIo.rename(entry, actualParent, checked)
        }
        check(browser.list(actualParent).none { it.name == checked && it.location.key != entry.location.key }) {
            "目标已有同名项目，未覆盖"
        }
        return if (entry.location.path != null) {
            val file = checkedFile(entry.location)
            val dest = File(checkedFile(actualParent), checked)
            FileManagerConditionalOps.renameLocalWithoutOverwrite(file, dest)
            BrowserLocation(checked, path = dest.absolutePath)
        } else {
            val renamed = DocumentsContract.renameDocument(resolver, uri(entry.location, true), checked)
                ?: error("提供方不支持重命名")
            BrowserLocation(
                checked,
                entry.location.rootUri,
                DocumentsContract.getDocumentId(renamed),
                singleDocumentUri = if (entry.location.singleDocumentUri != null) renamed.toString() else null
            )
        }
    }

    suspend fun rename(entry: BrowserEntry, parent: BrowserLocation, name: String): BrowserLocation =
        withContext(ioDispatcher) {
            val result = performValidatedRename(entry, parent, name)
            changed(parent)
            result
        }

    /** Renames an entry from Storage Analyzer and updates cached scan/duplicate results in-place without re-scanning. */
    suspend fun renameKeepingAnalyzerCache(
        entry: BrowserEntry,
        fallbackParent: BrowserLocation,
        name: String
    ): BrowserEntry = withContext(ioDispatcher) {
        val actualParent = resolveEntryParent(entry, fallbackParent)
        val renamedLoc = performValidatedRename(entry, actualParent, name)
        browser.invalidateAllDirectories()
        val ext = renamedLoc.title.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val inferredMime = if (entry.isDirectory) {
            entry.mimeType
        } else {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
        val updated = entry.copy(
            location = renamedLoc,
            name = renamedLoc.title,
            mimeType = inferredMime,
            parentLocation = actualParent
        )
        analyzer.applyRenamed(entry, updated)
        updated
    }

    private suspend fun deleteOne(entry: BrowserEntry, depth: Int = 0) {
        currentCoroutineContext().ensureActive()
        if (entry.location.rootAccess) {
            RootFileIo.delete(entry)
            return
        }
        check(depth < 64) { "目录嵌套过深，删除已停止" }
        val localPath = entry.location.path
        if (localPath != null) {
            val target = FileSymlinkDeleteHelper.resolveCheckedSharedDeleteTarget(localPath, browser.hasAllFilesAccess())
            if (!target.isSymlink && target.file.isDirectory) {
                browser.list(entry.location).forEach { child ->
                    check(child.blockedReason == null) { "受保护的子目录不可删除" }
                    deleteOne(child, depth + 1)
                }
            }
            check(target.file.delete()) { "删除失败：${entry.name}" }
        } else {
            check(DocumentsContract.deleteDocument(resolver, uri(entry.location, true))) {
                "提供方拒绝删除：${entry.name}"
            }
        }
    }

    suspend fun delete(entry: BrowserEntry, parent: BrowserLocation) = withContext(ioDispatcher) {
        try {
            deleteOne(entry)
        } finally {
            changed(parent)
        }
    }

    /** Deletes an entry from Storage Analyzer and updates cached scan/duplicate results in-place without re-scanning. */
    suspend fun deleteKeepingAnalyzerCache(entry: BrowserEntry) = withContext(ioDispatcher) {
        executeDeleteKeepingAnalyzerCache(
            entry = entry,
            deleteAction = ::deleteOne,
            invalidateDirectories = browser::invalidateAllDirectories,
            applyDeleted = analyzer::applyDeleted,
            clearAnalyzerCache = ::clearScanCache
        )
    }

    suspend fun deleteVerifiedDuplicateKeepingAnalyzerCache(
        entry: BrowserEntry,
        survivingPeers: List<BrowserEntry>,
        expectedSha256: String,
        expectedSize: Long
    ) = withContext(ioDispatcher) {
        val res = DuplicateDeleteGuard.verifyDuplicateHasIdenticalSurvivor(
            entry,
            survivingPeers,
            expectedSha256,
            expectedSize,
            openStream = ::openReadableStream
        )
        if (res is DuplicateDeleteCheckResult.ChangedNeedsManualConfirm) throw DuplicateStaleException(res.reason)
        deleteKeepingAnalyzerCache(entry)
    }

    /** Deletes a verified empty directory from Storage Analyzer and updates cached scan stats in-place. */
    suspend fun deleteEmptyDirectoryKeepingAnalyzerCache(dirLocation: BrowserLocation) = withContext(ioDispatcher) {
        val children = browser.list(dirLocation)
        check(children.isEmpty()) { "目录「${dirLocation.title}」已不再为空，已跳过删除" }
        FileManagerConditionalOps.deleteVerifiedEmptyDirectory(dirLocation, browser.hasAllFilesAccess())
        browser.invalidateAllDirectories()
        analyzer.applyEmptyDirectoryDeleted(dirLocation)
    }

    private fun input(location: BrowserLocation): InputStream =
        if (location.path != null) checkedFile(location).inputStream()
        else resolver.openInputStream(uri(location)) ?: error("无法读取源文件")

    private fun output(location: BrowserLocation): OutputStream =
        if (location.path != null) checkedFile(location).outputStream()
        else resolver.openOutputStream(uri(location, true), "w") ?: error("无法写入目标文件")

    private suspend fun openReadableStream(location: BrowserLocation): InputStream =
        if (location.rootAccess) RootFileIo.openStream(location, 32L * 1024 * 1024)
        else input(location)

    suspend fun readText(entry: BrowserEntry): EditableFileText = textService.readText(entry)

    suspend fun createText(parent: BrowserLocation, name: String, text: String): BrowserLocation =
        textService.createText(parent, name, text)

    suspend fun saveText(
        entry: BrowserEntry,
        expectedFingerprint: String,
        text: String,
        parent: BrowserLocation? = null
    ) = textService.saveText(entry, expectedFingerprint, text, parent)

    suspend fun pendingTextRecovery(entry: BrowserEntry): SafTextRecovery? = textService.pendingTextRecovery(entry)

    suspend fun reviewTextRecovery(entry: BrowserEntry, record: SafTextRecovery): SafTextRestoreReview =
        textService.reviewTextRecovery(entry, record)

    suspend fun restoreTextRecovery(
        entry: BrowserEntry,
        review: SafTextRestoreReview,
        parent: BrowserLocation?
    ) = textService.restoreTextRecovery(entry, review, parent)

    suspend fun listOrphanTextRecoveries(): List<OrphanSafRecovery> = textService.listOrphanTextRecoveries()

    suspend fun dismissOrphanTextRecovery(orphan: OrphanSafRecovery): Boolean =
        textService.dismissOrphanTextRecovery(orphan)

    suspend fun shareOrphanTextRecovery(orphan: OrphanSafRecovery) =
        textService.shareOrphanTextRecovery(orphan)

    suspend fun shareTextRecovery(entry: BrowserEntry, record: SafTextRecovery) =
        textService.shareTextRecovery(entry, record)

    /** ExternalStorageProvider document IDs let mixed SAF/shared paths share the same safety check. */
    private fun physicalPath(location: BrowserLocation): File? = runCatchingCancellable {
        if (location.path != null) {
            File(location.path).canonicalFile
        } else {
            val document = uri(location)
            if (document.authority != "com.android.externalstorage.documents") {
                null
            } else {
                val id = DocumentsContract.getDocumentId(document)
                if (!id.startsWith("primary:")) null
                else {
                    @Suppress("DEPRECATION")
                    val root = Environment.getExternalStorageDirectory()
                    File(root, id.removePrefix("primary:")).canonicalFile
                }
            }
        }
    }.getOrNull()

    /** API 26–28 has no isChildDocument. Fully walk a small tree; fail closed if it cannot be proved safe. */
    private suspend fun isSafDescendantOnLegacy(source: BrowserLocation, target: BrowserLocation): Boolean {
        val sourceId = requireNotNull(source.documentId)
        val targetId = requireNotNull(target.documentId)
        if (sourceId == targetId) return true
        if (Uri.parse(requireNotNull(source.rootUri)).authority == "com.android.externalstorage.documents") {
            checkExternalStorageDocIdDescendant(sourceId, targetId)?.let { return it }
        }
        return walkSafDescendants(source, targetId)
    }

    private fun checkExternalStorageDocIdDescendant(sourceId: String, targetId: String): Boolean? {
        if (':' !in sourceId || ':' !in targetId) return null
        val sourceVolume = sourceId.substringBefore(':')
        val targetVolume = targetId.substringBefore(':')
        if (sourceVolume.isEmpty() || targetVolume.isEmpty()) return null
        val validSegments = listOf(sourceId, targetId).all { id ->
            val rel = id.substringAfter(':')
            rel.isEmpty() || rel.split('/').none { it.isEmpty() || it == "." || it == ".." }
        }
        if (!validSegments) return null
        val sourceRel = sourceId.substringAfter(':')
        val targetRel = targetId.substringAfter(':')
        return sourceVolume == targetVolume && (sourceRel.isEmpty() || targetRel.startsWith("$sourceRel/"))
    }

    private suspend fun walkSafDescendants(source: BrowserLocation, targetId: String): Boolean {
        val pending = ArrayDeque<BrowserLocation>().apply { add(source) }
        val seenIds = HashSet<String>()
        while (pending.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            check(seenIds.size < 2048) { "无法在安全范围内确认目标目录，请选择另一个位置" }
            val current = pending.removeFirst()
            val id = requireNotNull(current.documentId)
            if (!seenIds.add(id)) continue
            val children = runCatchingCancellable { browser.list(current) }.getOrElse { err ->
                throw IOException("无法确认目标是否位于源目录内，请选择另一个位置", err)
            }
            for (child in children) {
                if (child.blockedReason != null) error("无法完整检查源目录，请选择另一个位置")
                if (!child.isDirectory) continue
                val childId = child.location.documentId ?: error("目录标识缺失，无法确认目标位置")
                if (childId == targetId) return true
                if (childId !in seenIds) {
                    check(pending.size < 2048) { "目录规模超过安全检查上限，请选择另一个位置" }
                    pending.add(child.location)
                }
            }
        }
        return false
    }

    private suspend fun tryAtomicMove(entry: BrowserEntry, srcParent: BrowserLocation, dest: BrowserLocation): Boolean {
        val clean = validatedFileName(entry.name)
        if (entry.location.path != null && dest.path != null) {
            return FileManagerTransferHelper.tryAtomicLocalMove(checkedFile(entry.location), checkedFile(dest), clean) != null
        }
        val safSameRoot = entry.location.path == null && dest.path == null &&
            srcParent.rootUri == dest.rootUri && entry.location.rootUri == dest.rootUri &&
            srcParent.documentId != null && dest.documentId != null
        if (!safSameRoot) return false
        val names = browser.list(dest).mapTo(HashSet()) { it.name }
        return FileManagerTransferHelper.tryAtomicSafMove(
            resolver, uri(entry.location, true), uri(srcParent, true), uri(dest, true),
            clean, names, requireNotNull(dest.rootUri)
        ) != null
    }

    private suspend fun ensureNotTransferringIntoSelf(entry: BrowserEntry, destination: BrowserLocation) {
        if (!entry.isDirectory) return
        val sourcePath = physicalPath(entry.location)
        val targetPath = physicalPath(destination)
        if (sourcePath != null && targetPath != null) {
            val source = sourcePath.path
            val dest = targetPath.path
            check(dest != source && !dest.startsWith(source + File.separator)) { "不能复制目录到自身的子目录" }
            return
        }
        if (entry.location.path == null && destination.path == null &&
            uri(entry.location).authority == uri(destination).authority
        ) {
            val inside = if (Build.VERSION.SDK_INT >= 29) {
                runCatchingCancellable {
                    DocumentsContract.isChildDocument(resolver, uri(entry.location), uri(destination))
                }.getOrElse { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.FILE,
                        "SAF_CHILD_CHECK_FAIL",
                        "${entry.name}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
                    )
                    error("无法确认目标是否位于源目录内，请选择另一个授权根")
                }
            } else {
                isSafDescendantOnLegacy(entry.location, destination)
            }
            check(!inside) { "不能复制目录到自身的子目录" }
        }
    }

    suspend fun transfer(
        entry: BrowserEntry,
        sourceParent: BrowserLocation,
        destination: BrowserLocation,
        move: Boolean,
        onProgress: suspend (String) -> Unit
    ) = withContext(ioDispatcher) {
        check(entry.blockedReason == null) { entry.blockedReason ?: "无法操作此项目" }
        if (entry.location.rootAccess || destination.rootAccess) {
            check(entry.location.rootAccess && destination.rootAccess) {
                "禁止私有Root文件跨模式复制/导出；请在Root工作目录内操作"
            }
            try {
                RootFileIo.copy(entry, destination, move)
            } finally {
                changed(sourceParent)
                changed(destination)
            }
            return@withContext
        }
        check(canWrite(destination)) { "目标位置只读，请先授权写入" }
        if (move) check(canWrite(entry.location)) { "源位置只读，不能移动；可选择复制" }
        check(entry.location.key != destination.key) { "不能复制到自身" }
        ensureNotTransferringIntoSelf(entry, destination)
        if (move && tryAtomicMove(entry, sourceParent, destination)) {
            changed(sourceParent)
            changed(destination)
            return@withContext
        }
        val manifest = FileManagerTransferHelper.VerifiedCopyManifest()
        val adapter = object : FileManagerTransferHelper.TreeCopyAdapter {
            override suspend fun createNode(parent: BrowserLocation, name: String, isDir: Boolean, mime: String) =
                create(parent, name, mime)
            override suspend fun listChildren(location: BrowserLocation) = browser.list(location)
            override fun openInput(location: BrowserLocation) = input(location)
            override fun openOutput(location: BrowserLocation) = output(location)
            override suspend fun deletePartial(entry: BrowserEntry) = deleteOne(entry)
            override suspend fun onProgress(name: String) = onProgress(name)
        }
        try {
            FileManagerTransferHelper.copyTreeComputingManifest(entry, destination, 0, adapter, manifest)
            if (move) {
                FileManagerTransferHelper.verifyAndDeleteMovedSource(
                    entry, manifest, ::input, browser::list, { deleteOne(entry) }, { changed(destination) }
                )
            }
        } finally {
            changed(sourceParent)
            changed(destination)
        }
    }

    fun changed(@Suppress("UNUSED_PARAMETER") location: BrowserLocation) {
        browser.invalidateAllDirectories()
        clearScanCache()
    }
}

internal suspend fun executeDeleteKeepingAnalyzerCache(
    entry: BrowserEntry,
    deleteAction: suspend (BrowserEntry) -> Unit,
    invalidateDirectories: () -> Unit,
    applyDeleted: (BrowserEntry) -> Unit,
    clearAnalyzerCache: () -> Unit
) {
    var deleted = false
    try {
        deleteAction(entry)
        deleted = true
    } finally {
        invalidateDirectories()
        if (deleted) {
            applyDeleted(entry)
        } else {
            clearAnalyzerCache()
        }
    }
}
