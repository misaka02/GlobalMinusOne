package com.example.globalminusone.system.file

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.example.globalminusone.core.ports.FileAccessRequest
import com.example.globalminusone.data.FileBrowserPolicy
import com.example.globalminusone.data.FileBrowserRoot
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.panelVisibilityRequests
import com.example.globalminusone.system.privilege.UserRootSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** Small process-local bridge between the overlay, permission activity and physical back key. */
object PanelFileBrowser {
    data class Event(val id: Long, val message: String)

    private val sequence = AtomicLong()
    private val _events = MutableStateFlow<Event?>(null)
    val events = _events.asStateFlow()
    private val _returnToBrowser = MutableStateFlow(false)
    val returnToBrowser = _returnToBrowser.asStateFlow()

    fun consumeReturnToBrowser() {
        _returnToBrowser.value = false
    }

    fun completeAccess(context: Context, message: String, returnToBrowser: Boolean = true) {
        _events.value = Event(sequence.incrementAndGet(), message)
        _returnToBrowser.value = returnToBrowser
        context.panelVisibilityRequests().open(context)
    }

    fun requestDirectory(context: Context, replaceUri: String? = null) =
        launchAccess(context, FileAccessRequest.AddDirectory(returnToSettings = false, writable = false, replaceUri = replaceUri))

    fun requestComponentIcon(context: Context, pageId: String, componentId: String) {
        dispatchFileAccessRequest(
            context = context,
            request = FileAccessRequest.PickComponentIcon(pageId, componentId),
            failureCode = "COMPONENT_ICON_PICKER_LAUNCH_FAIL"
        ) {
            android.widget.Toast.makeText(context, "无法打开图标图片选择器", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun requestAppIcon(context: Context, packageName: String) {
        dispatchFileAccessRequest(
            context = context,
            request = FileAccessRequest.PickAppIcon(packageName),
            failureCode = "APP_ICON_PICKER_LAUNCH_FAIL"
        ) {
            android.widget.Toast.makeText(context, "无法打开图标图片选择器", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun requestFile(
        context: Context,
        pageId: String,
        componentId: String? = null,
        targetContainerId: String? = null,
        beforeId: String? = null,
        targetGridCell: Pair<Int, Int>? = null
    ) {
        dispatchFileAccessRequest(
            context = context,
            request = FileAccessRequest.PickFileShortcut(
                pageId = pageId,
                componentId = componentId,
                containerId = targetContainerId,
                beforeComponentId = beforeId,
                targetGridCol = targetGridCell?.first,
                targetGridRow = targetGridCell?.second
            ),
            failureCode = "FILE_SHORTCUT_PICKER_LAUNCH_FAIL"
        ) {
            android.widget.Toast.makeText(context, "无法打开系统文件选择器", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun requestImage(
        context: Context,
        pageId: String,
        componentId: String? = null,
        targetContainerId: String? = null,
        beforeId: String? = null,
        targetGridCell: Pair<Int, Int>? = null
    ) {
        dispatchFileAccessRequest(
            context = context,
            request = FileAccessRequest.PickImageCard(
                pageId = pageId,
                componentId = componentId,
                containerId = targetContainerId,
                beforeComponentId = beforeId,
                targetGridCol = targetGridCell?.first,
                targetGridRow = targetGridCell?.second
            ),
            failureCode = "IMAGE_CARD_PICKER_LAUNCH_FAIL"
        ) {
            android.widget.Toast.makeText(context, "无法打开系统文件选择器", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun requestWritableDirectory(context: Context, replaceUri: String? = null) =
        launchAccess(context, FileAccessRequest.AddDirectory(returnToSettings = false, writable = true, replaceUri = replaceUri))

    fun requestAllFiles(context: Context) =
        launchAccess(context, FileAccessRequest.AuthorizeSharedFiles)

    private fun launchAccess(context: Context, request: FileAccessRequest) {
        dispatchFileAccessRequest(
            context = context,
            request = request,
            failureCode = "DIRECTORY_ACCESS_LAUNCH_FAIL"
        ) {
            _events.value = Event(sequence.incrementAndGet(), "无法打开目录授权页面")
        }
    }
}

/** Process-only metadata cache: no file contents or grants are persisted here. */
private object DirectoryMemoryCache {
    private const val MAX_DIRECTORIES = 24
    private const val MAX_ENTRIES = 6000

    private data class Snapshot(val rows: List<BrowserEntry>, val loadedAt: Long)

    private val entries = LinkedHashMap<String, Snapshot>(16, 0.75f, true)
    private val cacheHits = AtomicLong()
    private val directoryScans = AtomicLong()
    private val providerQueries = AtomicLong()
    private var permissions: String? = null

    @Synchronized
    fun validate(fingerprint: String) {
        if (permissions != fingerprint) {
            entries.clear()
            permissions = fingerprint
        }
    }

    @Synchronized
    fun get(key: String): List<BrowserEntry>? {
        val cached = entries[key] ?: return null
        cacheHits.incrementAndGet()
        return cached.rows
    }

    @Synchronized
    fun isFresh(key: String): Boolean = entries[key]?.let {
        SystemClock.elapsedRealtime() - it.loadedAt < 10_000L
    } ?: false

    fun scanStarted() {
        directoryScans.incrementAndGet()
    }

    fun queryStarted() {
        providerQueries.incrementAndGet()
    }

    fun stats(): String =
        "cacheHits=${cacheHits.get()}, directoryScans=${directoryScans.get()}, providerQueries=${providerQueries.get()}"

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun remove(key: String) {
        entries.remove(key)
    }

    @Synchronized
    fun expire(key: String) {
        entries[key]?.let { entries[key] = it.copy(loadedAt = -10_000L) }
    }

    @Synchronized
    fun put(key: String, value: List<BrowserEntry>) {
        entries.remove(key)
        if (value.size > MAX_ENTRIES) return
        entries[key] = Snapshot(value.toList(), SystemClock.elapsedRealtime())
        while (entries.size > MAX_DIRECTORIES || entries.values.sumOf { it.rows.size } > MAX_ENTRIES) {
            entries.remove(entries.keys.first())
        }
    }
}

class FileBrowserIo(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main
) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    @Suppress("DEPRECATION")
    private val sharedRoot: File get() = Environment.getExternalStorageDirectory()

    private val previewLoader = FilePreviewLoader(
        context = appContext,
        openStream = ::openStream,
        resolveMediaUri = ::resolveExportableUri,
        ioDispatcher = ioDispatcher
    )

    fun hasAllFilesAccess(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        Environment.isExternalStorageManager()

    private fun validateDirectoryAccess(location: BrowserLocation) {
        val grants = resolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri.toString() }
            .sorted()
        DirectoryMemoryCache.validate("${hasAllFilesAccess()}|${grants.joinToString("|")}|${UserRootSession.status.value}")
        when {
            location.rootAccess -> RootFileIo.checkSession()
            location.path != null -> checkedFile(location)
            else -> {
                val root = checkedTree(requireNotNull(location.rootUri))
                check(root.toString() in grants) { "目录读取权限已失效，请返回入口重新授权" }
                requireNotNull(location.documentId)
            }
        }
    }

    /** Access is checked even for a cache hit, so revoked grants never expose old rows. */
    fun checkDirectoryAccess(location: BrowserLocation) = validateDirectoryAccess(location)

    suspend fun checkDirectoryAccessAsync(location: BrowserLocation) = withContext(ioDispatcher) {
        validateDirectoryAccess(location)
    }

    fun cachedDirectory(location: BrowserLocation): List<BrowserEntry>? {
        validateDirectoryAccess(location)
        return DirectoryMemoryCache.get(location.key)
    }

    suspend fun cachedDirectoryAsync(location: BrowserLocation): List<BrowserEntry>? = withContext(ioDispatcher) {
        cachedDirectory(location)
    }

    fun isDirectoryCacheFresh(location: BrowserLocation): Boolean = DirectoryMemoryCache.isFresh(location.key)

    fun directoryCacheStats(): String = DirectoryMemoryCache.stats()

    fun invalidateDirectory(location: BrowserLocation) = DirectoryMemoryCache.remove(location.key)

    fun expireDirectory(location: BrowserLocation) = DirectoryMemoryCache.expire(location.key)

    fun invalidateAllDirectories() = DirectoryMemoryCache.clear()

    fun sharedLocation() = BrowserLocation("手机共享存储", path = sharedRoot.absolutePath)

    fun sharedSubdirectoryLocation(folderName: String, displayTitle: String = folderName): BrowserLocation? {
        if (!hasAllFilesAccess()) return null
        val target = File(sharedRoot, folderName)
        if (!FileBrowserPolicy.allowsSharedPath(sharedRoot, target)) return null
        if (!target.exists() || !target.isDirectory) return null
        return BrowserLocation(displayTitle, path = target.absolutePath)
    }

    fun rootLocation(root: FileBrowserRoot): BrowserLocation {
        val uri = checkedTree(root.uri)
        return BrowserLocation(root.title, root.uri, DocumentsContract.getTreeDocumentId(uri))
    }

    fun hasReadGrant(uri: String): Boolean = try {
        val parsed = checkedTree(uri)
        resolver.persistedUriPermissions.any { it.uri == parsed && it.isReadPermission }
    } catch (_: Exception) {
        false
    }

    private fun checkedTree(value: String): Uri {
        val uri = Uri.parse(value)
        require(uri.scheme == "content" && DocumentsContract.isTreeUri(uri)) { "目录书签无效，请重新授权" }
        return uri
    }

    private fun checkedFile(location: BrowserLocation): File {
        check(hasAllFilesAccess()) { "尚未授权手机共享存储，请返回入口授权，或添加单独目录" }
        val file = File(requireNotNull(location.path)).canonicalFile
        check(FileBrowserPolicy.allowsSharedPath(sharedRoot, file)) {
            "无法访问共享存储范围以外或 Android/data、Android/obb 中的文件"
        }
        return file
    }

    /** A persisted document grant is distinct from a tree grant. */
    fun singleDocumentEntry(uri: String, title: String): BrowserEntry = BrowserEntry(
        BrowserLocation(title, singleDocumentUri = uri),
        title,
        false,
        resolver.getType(Uri.parse(uri))?.takeUnless { it == "application/octet-stream" } ?: mimeFor(title),
        null,
        null
    )

    private fun documentUri(location: BrowserLocation): Uri {
        location.singleDocumentUri?.let { value ->
            val uri = Uri.parse(value)
            check(uri.scheme == "content" && resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }) {
                "文件读取权限已失效，请重新选择文件"
            }
            return uri
        }
        val root = requireNotNull(location.rootUri)
        check(hasReadGrant(root)) { "目录读取权限已失效，请返回入口重新授权" }
        return DocumentsContract.buildDocumentUriUsingTree(checkedTree(root), requireNotNull(location.documentId))
    }

    private fun resolveExportableUri(entry: BrowserEntry): Uri =
        if (entry.location.path != null) {
            FileProvider.getUriForFile(appContext, appContext.packageName + ".files", checkedFile(entry.location))
        } else {
            documentUri(entry.location)
        }

    suspend fun list(location: BrowserLocation): List<BrowserEntry> = withContext(ioDispatcher) {
        currentCoroutineContext().ensureActive()
        validateDirectoryAccess(location)
        DirectoryMemoryCache.scanStarted()
        val loaded = when {
            location.rootAccess -> RootFileIo.list(location)
            location.path != null -> listSharedDirectory(location)
            else -> listSafDirectory(location)
        }
        currentCoroutineContext().ensureActive()
        validateDirectoryAccess(location)
        DirectoryMemoryCache.put(location.key, loaded)
        loaded
    }

    private suspend fun listSharedDirectory(location: BrowserLocation): List<BrowserEntry> {
        val directory = checkedFile(location)
        check(directory.isDirectory) { "目录不存在或已被移走" }
        val children = directory.listFiles() ?: throw IOException("无法读取目录，请检查权限或刷新后重试")
        return children.map { file ->
            currentCoroutineContext().ensureActive()
            val allowed = FileBrowserPolicy.allowsSharedPath(sharedRoot, file)
            val directoryEntry = !allowed || file.isDirectory
            BrowserEntry(
                BrowserLocation(file.name, path = file.absolutePath),
                file.name,
                directoryEntry,
                if (directoryEntry) DocumentsContract.Document.MIME_TYPE_DIR else mimeFor(file.name),
                if (directoryEntry) null else file.length(),
                if (allowed) file.lastModified().takeIf { it > 0 } else null,
                if (allowed) null else "受保护目录或超出共享存储范围，无法访问"
            )
        }
    }

    private suspend fun listSafDirectory(location: BrowserLocation): List<BrowserEntry> {
        val directoryUri = documentUri(location)
        DirectoryMemoryCache.queryStarted()
        resolver.query(directoryUri, arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use {
            check(it.moveToFirst() && it.getString(0) == DocumentsContract.Document.MIME_TYPE_DIR) { "目录不存在或已被移走" }
        } ?: throw IOException("无法读取目录信息")
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            checkedTree(requireNotNull(location.rootUri)),
            requireNotNull(location.documentId)
        )
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val entries = mutableListOf<BrowserEntry>()
        DirectoryMemoryCache.queryStarted()
        resolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
            FileManagerConditionalOps.validateSafCursorExtras(cursor.extras)
            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: "未命名"
                val reportedMime = cursor.getString(2)
                val mime = if (reportedMime.isNullOrBlank() || reportedMime == "application/octet-stream") {
                    mimeFor(name)
                } else {
                    reportedMime
                }
                entries += BrowserEntry(
                    BrowserLocation(name, location.rootUri, id),
                    name,
                    mime == DocumentsContract.Document.MIME_TYPE_DIR,
                    mime,
                    if (cursor.isNull(3)) null else cursor.getLong(3).takeIf { it >= 0 },
                    if (cursor.isNull(4)) null else cursor.getLong(4).takeIf { it > 0 }
                )
            }
        } ?: throw IOException("无法读取目录，请检查权限或刷新后重试")
        return entries
    }

    private suspend fun openStream(entry: BrowserEntry): InputStream = when {
        entry.location.rootAccess -> RootFileIo.openStream(entry.location, 32L * 1024 * 1024)
        entry.location.path != null -> checkedFile(entry.location).inputStream()
        else -> resolver.openInputStream(documentUri(entry.location)) ?: throw IOException("无法打开文件")
    }

    suspend fun preview(entry: BrowserEntry, onPdfCacheCreated: (File) -> Unit): BrowserPreview =
        previewLoader.preview(entry, onPdfCacheCreated)

    suspend fun renderPdfPage(preview: BrowserPreview.Pdf, index: Int): Bitmap =
        previewLoader.renderPdfPage(preview, index)

    @Suppress("TooGenericExceptionCaught")
    suspend fun launchExternal(entry: BrowserEntry, share: Boolean): String? = withContext(ioDispatcher) {
        if (entry.location.rootAccess) return@withContext "root受保护文件不直接导出到其它应用；当前仅支持本窗有界预览"
        try {
            check(entry.blockedReason == null) { entry.blockedReason ?: "无法访问文件" }
            val uri = resolveExportableUri(entry)
            val mime = entry.mimeType.ifBlank { "application/octet-stream" }
            val intent = if (share) {
                Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(entry.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }.let { Intent.createChooser(it, "分享文件") }
            } else {
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    clipData = ClipData.newRawUri(entry.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            withContext(mainDispatcher) {
                appContext.panelVisibilityRequests().close(appContext)
                appContext.startActivity(intent)
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            withContext(mainDispatcher) { appContext.panelVisibilityRequests().open(appContext) }
            if (e is android.content.ActivityNotFoundException) {
                "没有可打开此文件的应用"
            } else {
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.FILE,
                    "EXTERNAL_LAUNCH_FAIL",
                    "${entry.name}: ${e.javaClass.simpleName}: ${e.message.orEmpty().take(80)}"
                )
                e.message ?: "无法打开文件"
            }
        }
    }

    private fun mimeFor(name: String): String = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase(Locale.ROOT))
        ?: "application/octet-stream"
}
