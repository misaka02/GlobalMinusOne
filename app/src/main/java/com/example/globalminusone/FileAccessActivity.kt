package com.example.globalminusone

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.example.globalminusone.browser.BrowserFileChooserBridge
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.FileBrowserRoot
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PendingDocumentAccess
import com.example.globalminusone.data.awaitFilePickerPanelRelease
import com.example.globalminusone.data.backup.PanelBackupPageImportBridge
import com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.ai.importAiAttachmentFromUri
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.system.file.inspectBackupPageUriForPanel
import com.example.globalminusone.system.file.inspectCustomCardUriForPanel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun releasePersistedQuietly(resolver: android.content.ContentResolver, uri: Uri, flags: Int) {
    if (flags != 0) runCatching { resolver.releasePersistableUriPermission(uri, flags) }
}

private fun publishPanelImportCancelled(intent: Intent) {
    when (intent.action) {
        FileAccessActivity.ACTION_PICK_CUSTOM_CARD_FILE ->
            CustomCardPanelImportBridge.publish(target = readCustomCardImportTarget(intent), cancelled = true)
        FileAccessActivity.ACTION_PICK_BACKUP_PAGE_FILE ->
            PanelBackupPageImportBridge.publish(cancelled = true)
    }
}

/** Only hosts system permission UI. Directory browsing always stays in the overlay. */
class FileAccessActivity : ComponentActivity() {
    private lateinit var repository: MinusOneRepository
    private var launched = false
    private var completed = false
    private var browserUploadClosedPanel = false
    private var browserUploadFinished = false
    private var pendingDocument: PendingDocumentAccess? = null
    private var documentProcessing = false

    private val treePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val uri = data?.data
        if (result.resultCode != RESULT_OK || uri == null) {
            finishAccess("已取消添加目录")
        } else if (!completed) {
            handleTreeSelection(uri, data?.flags ?: 0)
        }
    }

    private fun handleTreeSelection(uri: Uri, flags: Int) {
        if (completed || documentProcessing) return
        documentProcessing = true
        lifecycleScope.launch {
            var alreadyPersisted = false
            var persistedNow = false
            var grantedFlags = 0
            val rollbackGrant = {
                if (persistedNow && !alreadyPersisted) releasePersistedQuietly(contentResolver, uri, grantedFlags)
            }
            try {
                val (root, writable) = withContext(Dispatchers.IO) {
                    alreadyPersisted = contentResolver.persistedUriPermissions.any { it.uri == uri }
                    val validated = validateAndPersistTreeUri(uri, flags) { granted ->
                        grantedFlags = granted
                        persistedNow = true
                    }
                    validated to hasPersistedWriteGrant(validated.uri)
                }
                if (completed) {
                    rollbackGrant()
                    return@launch
                }
                commitTreeSelection(root, writable, rollbackGrant)
            } catch (e: CancellationException) {
                rollbackGrant()
                throw e
            } catch (e: Exception) {
                rollbackGrant()
                finishAccess("目录授权失败：${e.message ?: "请重新选择目录"}")
            } finally {
                documentProcessing = false
            }
        }
    }

    private fun validateAndPersistTreeUri(
        uri: Uri,
        flags: Int,
        onPersisted: (Int) -> Unit
    ): FileBrowserRoot {
        check(uri.scheme == "content" && DocumentsContract.isTreeUri(uri)) { "系统返回的目录无效" }
        check(flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) { "未获得目录读取权限" }
        check(flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) { "系统未提供持续授权，请重新选择目录" }
        val document = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        val title = contentResolver.query(document, columns, null, null, null)?.use { cursor ->
            check(cursor.moveToFirst() && cursor.getString(1) == DocumentsContract.Document.MIME_TYPE_DIR) { "无法读取选择的目录" }
            cursor.getString(0)?.takeIf { it.isNotBlank() } ?: "已授权目录"
        } ?: error("无法读取选择的目录")
        val requestedWrite = intent.action == ACTION_ADD_WRITABLE_DIRECTORY ||
            intent.action == ACTION_PICK_NOTE_MARKDOWN_TREE
        val returned = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val granted = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            (if (requestedWrite) returned and Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        contentResolver.takePersistableUriPermission(uri, granted)
        onPersisted(granted)
        return FileBrowserRoot(uri.toString(), title)
    }

    private fun hasPersistedWriteGrant(uriString: String): Boolean =
        contentResolver.persistedUriPermissions.any { it.uri.toString() == uriString && it.isWritePermission }

    private suspend fun commitTreeSelection(root: FileBrowserRoot, writable: Boolean, rollbackGrant: () -> Unit) {
        if (intent.action == ACTION_PICK_NOTE_MARKDOWN_TREE) {
            commitNoteMarkdownTree(root, writable, rollbackGrant)
            return
        }
        val replace = intent.getStringExtra(EXTRA_REPLACE_URI)
        val accepted = repository.updateFileBrowserConfig { config ->
            config.copy(roots = com.example.globalminusone.data.mergeGrantedFileRoot(config.roots, root, replace))
        }
        if (!accepted) {
            rollbackGrant()
            finishAccess("目录配置未保存，请重试；原有目录配置已保留")
            return
        }
        withContext(Dispatchers.IO) { releaseReplacedRootGrantIfUnused(replace, root.uri) }
        finishAccess("已添加${if (writable) "可管理" else "只读"}目录：${root.title}")
    }

    private fun commitNoteMarkdownTree(root: FileBrowserRoot, writable: Boolean, rollbackGrant: () -> Unit) {
        val targetPage = intent.getStringExtra(EXTRA_PAGE_ID) ?: error("目标页面已失效")
        val targetCard = intent.getStringExtra(EXTRA_COMPONENT_ID) ?: error("目标卡片已失效")
        val saved = repository.bindNoteCardMarkdownFile(targetPage, targetCard, "目录 · ${root.title}", root.uri)
        if (!saved) rollbackGrant()
        val suffix = if (writable) "" else "（仅只读；未授写入）"
        finishAccess(if (saved) "已绑定日记目录：${root.title}$suffix" else "布局已锁定或目标卡片已删除，未保存")
    }

    private fun releaseReplacedRootGrantIfUnused(replace: String?, addedUri: String) {
        if (replace.isNullOrBlank() || replace == addedUri) return
        if (repository.state.value.fileBrowserConfig.roots.any { it.uri == replace }) return
        val perm = contentResolver.persistedUriPermissions.firstOrNull { it.uri.toString() == replace }
        val heldFlags = if (perm != null) {
            (if (perm.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                (if (perm.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        } else {
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        }
        releasePersistedQuietly(contentResolver, Uri.parse(replace), heldFlags)
    }

    private val documentPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val uri = data?.data
        if (intent.action == ACTION_PICK_BROWSER_UPLOAD) {
            finishBrowserUpload(result.resultCode, data); return@registerForActivityResult
        }
        val isPanelImport = isOneShotPanelImportAction(intent.action)
        val isAiAttach = isAiAttachmentPickAction(intent.action)
        if (result.resultCode != RESULT_OK || uri == null) {
            when {
                isAiAttach -> { ScreenCaptureAiBridge.consumePendingRequest(clearPreserveContext = true); finishAiAttachmentPick("") }
                isPanelImport -> { publishPanelImportCancelled(intent); finishAccess("", silent = true) }
                else -> finishAccess("已取消选择文件")
            }
        } else if (isAiAttach) {
            processAiAttachmentSelection(uri)
        } else if (isPanelImport) {
            processOneShotPanelImport(uri)
        } else if (!completed) {
            pendingDocument = PendingDocumentAccess(uri.toString(), data?.flags ?: 0)
            processPendingDocument()
        }
    }

    private fun finishAiAttachmentPick(toast: String) {
        if (completed) return
        completed = true
        pendingDocument = null
        finishAndRemoveTask()
        dispatchAiAttachmentPickCompletion(this, readAiCaptureReturnTarget(intent), toast)
    }

    private fun processAiAttachmentSelection(uri: Uri) {
        if (completed || documentProcessing) return
        documentProcessing = true
        val preferImage = intent.action == ACTION_PICK_AI_IMAGE
        lifecycleScope.launch {
            try {
                val res = runCatchingCancellable {
                    val pending = ScreenCaptureAiBridge.consumePendingRequest()
                    withContext(Dispatchers.IO) {
                        importAiAttachmentFromUri(
                            this@FileAccessActivity, uri, preferImage,
                            pending?.targetSessionId.orEmpty(), pending?.requestId ?: 0L
                        )
                    }.getOrThrow()
                }
                if (completed) return@launch
                val msg = res.fold(
                    onSuccess = { "已附加：${it.sourceLabel}" },
                    onFailure = { it.message ?: "读取文件失败" }
                )
                finishAiAttachmentPick(msg)
            } finally {
                documentProcessing = false
            }
        }
    }

    private fun processOneShotPanelImport(uri: Uri) {
        if (completed || documentProcessing) return
        documentProcessing = true
        val action = intent.action
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (action == ACTION_PICK_CUSTOM_CARD_FILE) {
                        inspectCustomCardUriForPanel(this@FileAccessActivity, uri, readCustomCardImportTarget(intent))
                    } else {
                        inspectBackupPageUriForPanel(this@FileAccessActivity, repository, uri)
                    }
                }
                finishAccess("", silent = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "读取文件失败"
                if (action == ACTION_PICK_CUSTOM_CARD_FILE) {
                    CustomCardPanelImportBridge.publish(target = readCustomCardImportTarget(intent), errorMessage = msg)
                } else {
                    PanelBackupPageImportBridge.publish(errorMessage = msg)
                }
                finishAccess("", silent = true)
            } finally {
                documentProcessing = false
            }
        }
    }

    private fun processPendingDocument() {
        val selection = pendingDocument ?: return
        if (completed || documentProcessing) return
        documentProcessing = true
        lifecycleScope.launch {
            val uri = Uri.parse(selection.uri)
            var alreadyPersisted = false
            var persistedNow = false
            var grantFlags = 0
            try {
                val imageRequest = intent.action in setOf(ACTION_PICK_IMAGE, ACTION_PICK_COMPONENT_ICON, ACTION_PICK_APP_ICON)
                val (title, writable) = withContext(Dispatchers.IO) {
                    alreadyPersisted = contentResolver.persistedUriPermissions.any { it.uri == uri }
                    check(uri.scheme == "content") { "系统返回的文件无效" }
                    check((selection.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) { "未获得文件读取权限" }
                    val returned = selection.flags
                    check(returned and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) { "提供方未提供可持续授权，请换一个文件提供方" }
                    val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        check(it.moveToFirst()) { "无法读取所选文件" }
                        it.getString(0)
                    }?.takeIf { it.isNotBlank() } ?: "未命名文件"
                    contentResolver.openFileDescriptor(uri, "r")?.use { } ?: error("无法读取所选文件")
                    if (imageRequest) check(contentResolver.getType(uri)?.startsWith("image/") == true) { "请选择图片文件" }
                    val wantsWrite = intent.action == ACTION_PICK_FILE || intent.action == ACTION_PICK_NOTE_MARKDOWN
                    grantFlags = returned and (Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        if (wantsWrite) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                    contentResolver.takePersistableUriPermission(uri, grantFlags)
                    persistedNow = true
                    val hasWrite = contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
                    name to hasWrite
                }
                if (completed) {
                    if (persistedNow && !alreadyPersisted) releasePersistedQuietly(contentResolver, uri, grantFlags)
                    return@launch
                }
                val saved = saveValidatedDocument(uri, title)
                if (!saved && persistedNow && !alreadyPersisted) releasePersistedQuietly(contentResolver, uri, grantFlags)
                val isFileTarget = intent.action == ACTION_PICK_FILE || intent.action == ACTION_PICK_NOTE_MARKDOWN
                finishAccess(if (saved) if (intent.action in setOf(ACTION_PICK_COMPONENT_ICON, ACTION_PICK_APP_ICON)) "已更新图标" else "已保存文件：$title${if (isFileTarget) if (writable) "（已授读写，实际写入由提供方决定）" else "（仅只读；提供方未授写入）" else ""}"
                    else "布局已锁定或目标页面/卡片已删除，未保存")
            } catch (e: CancellationException) {
                if (persistedNow && !alreadyPersisted) releasePersistedQuietly(contentResolver, uri, grantFlags)
                throw e
            } catch (e: Exception) {
                if (persistedNow && !alreadyPersisted) releasePersistedQuietly(contentResolver, uri, grantFlags)
                finishAccess("文件选择失败：${e.message ?: "请重新选择"}")
            } finally { documentProcessing = false }
        }
    }

    private fun saveValidatedDocument(uri: Uri, title: String): Boolean = when (intent.action) {
        ACTION_PICK_COMPONENT_ICON -> repository.saveComponentIcon(
            intent.getStringExtra(EXTRA_PAGE_ID) ?: error("目标页面已失效"),
            intent.getStringExtra(EXTRA_COMPONENT_ID) ?: error("目标卡片已失效"), uri.toString()
        )
        ACTION_PICK_APP_ICON -> {
            val targetPackage = intent.getStringExtra(EXTRA_ICON_PACKAGE) ?: error("目标应用已失效")
            try { packageManager.getApplicationInfo(targetPackage, 0) }
            catch (_: android.content.pm.PackageManager.NameNotFoundException) { error("目标应用已卸载，未保存图标") }
            repository.saveAppIcon(targetPackage, uri.toString())
        }
        else -> {
            val gridCol = intent.getIntExtra("target_grid_col", -1)
            val gridRow = intent.getIntExtra("target_grid_row", -1)
            val gridCell = if (gridCol >= 0 && gridRow >= 0) gridCol to gridRow else null
            val targetPage = intent.getStringExtra(EXTRA_PAGE_ID) ?: error("目标页面已失效")
            when (intent.action) {
                ACTION_PICK_IMAGE -> repository.saveImageCard(
                    targetPage, intent.getStringExtra(EXTRA_COMPONENT_ID), title, uri.toString(),
                    intent.getStringExtra("container_id"), intent.getStringExtra("before_component_id"), gridCell
                )
                ACTION_PICK_NOTE_MARKDOWN -> repository.bindNoteCardMarkdownFile(
                    targetPage, intent.getStringExtra(EXTRA_COMPONENT_ID) ?: error("目标卡片已失效"), title, uri.toString()
                )
                else -> repository.saveFileShortcut(
                    targetPage, intent.getStringExtra(EXTRA_COMPONENT_ID), title, uri.toString(),
                    intent.getStringExtra("container_id"), intent.getStringExtra("before_component_id"), gridCell
                )
            }
        }
    }

    private val allFilesSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        finishAccess(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()) {
            "已授权手机共享存储"
        } else "未授予所有文件访问权限，可使用「添加目录」选择需要的目录")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = MinusOneRepository.getInstance(this)
        launched = savedInstanceState?.getBoolean("launched") ?: false
        browserUploadClosedPanel = savedInstanceState?.getBoolean("browser_upload_closed_panel") ?: false
        pendingDocument = savedInstanceState?.let { saved ->
            saved.getString("pending_document_uri")?.let { uri ->
                PendingDocumentAccess(uri, saved.getInt("pending_document_flags"))
            }
        }
        onBackPressedDispatcher.addCallback(this) {
            when {
                intent.action == ACTION_PICK_BROWSER_UPLOAD -> finishBrowserUpload()
                isAiAttachmentPickAction(intent.action) -> {
                    ScreenCaptureAiBridge.consumePendingRequest(clearPreserveContext = true); finishAiAttachmentPick("")
                }
                isOneShotPanelImportAction(intent.action) -> {
                    publishPanelImportCancelled(intent); finishAccess("", silent = true)
                }
                else -> finishAccess("已取消文件访问授权")
            }
        }
        if (pendingDocument != null) {
            launched = true
            processPendingDocument()
        } else if (!launched) {
            launchAfterPanelClose()
        }
    }

    private fun launchAfterPanelClose() {
        val isBrowserUpload = intent.action == ACTION_PICK_BROWSER_UPLOAD
        lifecycleScope.launch {
            val skipPanelClose = intent.getBooleanExtra(EXTRA_RETURN_TO_SETTINGS, false) ||
                (isAiAttachmentPickAction(intent.action) && !readAiCaptureReturnTarget(intent).isPanelOverlayTarget)
            if (!skipPanelClose && repository.isOverlayServiceRunning.value) {
                val previousClose = repository.panelCloseGeneration.value
                browserUploadClosedPanel = isBrowserUpload
                OverlayService.start(this@FileAccessActivity, OverlayService.ACTION_CLOSE_PANEL)
                if (!awaitFilePickerPanelRelease(repository.isPanelExpanded, repository.panelCloseGeneration, previousClose)) {
                    when {
                        isBrowserUpload -> finishBrowserUpload()
                        isAiAttachmentPickAction(intent.action) -> {
                            ScreenCaptureAiBridge.consumePendingRequest(clearPreserveContext = true); finishAiAttachmentPick("面板尚未收起，请重试")
                        }
                        isOneShotPanelImportAction(intent.action) -> {
                            publishPanelImportCancelled(intent)
                            finishAccess("面板尚未收起，已取消打开选择器，请重试")
                        }
                        else -> finishAccess("面板尚未收起，已取消打开选择器，请重试")
                    }
                    return@launch
                }
            }
            if (completed) return@launch
            launched = true
            dispatchInitialAction()
        }
    }

    private fun dispatchInitialAction() {
        when (intent.action) {
            ACTION_PICK_FILE, ACTION_PICK_IMAGE, ACTION_PICK_COMPONENT_ICON, ACTION_PICK_APP_ICON,
            ACTION_PICK_NOTE_MARKDOWN, ACTION_PICK_CUSTOM_CARD_FILE, ACTION_PICK_BACKUP_PAGE_FILE,
            ACTION_PICK_AI_IMAGE, ACTION_PICK_AI_FILE, ACTION_PICK_BROWSER_UPLOAD -> launchDocumentPicker()
            ACTION_ALL_FILES -> launchAllFilesSettings()
            ACTION_ADD_DIRECTORY, ACTION_ADD_WRITABLE_DIRECTORY, ACTION_PICK_NOTE_MARKDOWN_TREE -> runCatching {
                val wantsWrite = intent.action == ACTION_ADD_WRITABLE_DIRECTORY ||
                    intent.action == ACTION_PICK_NOTE_MARKDOWN_TREE
                treePicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    val wp = if (wantsWrite) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0
                    addFlags(rw or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or wp)
                    intent.getStringExtra(EXTRA_REPLACE_URI)?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(it)) }
                })
            }.onFailure { finishAccess("此设备无法打开目录选择器") }
            else -> finishAccess("文件访问请求无效")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("launched", launched)
        outState.putBoolean("browser_upload_closed_panel", browserUploadClosedPanel)
        pendingDocument?.let {
            outState.putString("pending_document_uri", it.uri)
            outState.putInt("pending_document_flags", it.flags)
        }
        super.onSaveInstanceState(outState)
    }

    private fun launchDocumentPicker() {
        try {
            documentPicker.launch(buildDocumentPickerIntent())
        } catch (_: Exception) {
            when {
                intent.action == ACTION_PICK_BROWSER_UPLOAD -> finishBrowserUpload()
                isAiAttachmentPickAction(intent.action) -> {
                    ScreenCaptureAiBridge.consumePendingRequest(clearPreserveContext = true); finishAiAttachmentPick("此设备无法打开文件选择器")
                }
                isOneShotPanelImportAction(intent.action) -> {
                    val msg = "此设备无法打开文件选择器"
                    if (intent.action == ACTION_PICK_CUSTOM_CARD_FILE) {
                        CustomCardPanelImportBridge.publish(target = readCustomCardImportTarget(intent), errorMessage = msg)
                    } else PanelBackupPageImportBridge.publish(errorMessage = msg)
                    finishAccess("", silent = true)
                }
                else -> finishAccess("此设备无法打开文件选择器")
            }
        }
    }

    private fun buildDocumentPickerIntent(): Intent {
        val actionName = intent.action
        if (actionName == ACTION_PICK_BROWSER_UPLOAD) return BrowserFileChooserBridge.buildChooserIntent(intent)
        val isImage = actionName in setOf(ACTION_PICK_IMAGE, ACTION_PICK_COMPONENT_ICON, ACTION_PICK_APP_ICON, ACTION_PICK_AI_IMAGE)
        val wantsWrite = actionName == ACTION_PICK_FILE || actionName == ACTION_PICK_NOTE_MARKDOWN
        val persistFlag = if (isOneShotPanelImportAction(actionName) || isAiAttachmentPickAction(actionName)) 0
        else Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = if (isImage) "image/*" else "*/*"
            if (actionName == ACTION_PICK_NOTE_MARKDOWN) {
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/markdown", "text/x-markdown", "text/plain"))
            }
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or persistFlag or
                    (if (wantsWrite) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            )
        }
    }

    private fun launchAllFilesSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            finishAccess("此系统请使用「添加目录」授予所需目录的读取权限")
            return
        }
        if (Environment.isExternalStorageManager()) { finishAccess("已授权手机共享存储"); return }
        try {
            allFilesSettings.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            try {
                allFilesSettings.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (_: Exception) {
                finishAccess("此设备无法打开所有文件访问设置，请使用「添加目录」")
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing && !completed) {
            when {
                intent.action == ACTION_PICK_BROWSER_UPLOAD -> finishBrowserUpload(finishActivity = false)
                isAiAttachmentPickAction(intent.action) ->
                    ScreenCaptureAiBridge.consumePendingRequest(clearPreserveContext = true)
                isOneShotPanelImportAction(intent.action) -> publishPanelImportCancelled(intent)
            }
        }
        super.onDestroy()
    }

    private fun finishBrowserUpload(resultCode: Int? = null, data: Intent? = null, finishActivity: Boolean = true) {
        if (browserUploadFinished) return
        browserUploadFinished = true
        val reopen = browserUploadClosedPanel; browserUploadClosedPanel = false
        if (finishActivity) { completed = true; finishAndRemoveTask() }
        BrowserFileChooserBridge.finishUploadStep(intent, resultCode, data, reopenPanel = reopen) {
            OverlayService.start(this, OverlayService.ACTION_OPEN_PANEL)
        }
    }

    private fun finishAccess(message: String, silent: Boolean = false) {
        if (completed) return
        completed = true; pendingDocument = null; finishAndRemoveTask()
        val pickedFile = intent.action in setOf(
            ACTION_PICK_FILE, ACTION_PICK_IMAGE, ACTION_PICK_COMPONENT_ICON, ACTION_PICK_APP_ICON,
            ACTION_PICK_NOTE_MARKDOWN, ACTION_PICK_NOTE_MARKDOWN_TREE, ACTION_PICK_CUSTOM_CARD_FILE, ACTION_PICK_BACKUP_PAGE_FILE
        )
        val returnToSettings = intent.getBooleanExtra(EXTRA_RETURN_TO_SETTINGS, false)
        if (!silent && (pickedFile || returnToSettings) && message.isNotBlank()) {
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
        }
        if (!returnToSettings) PanelFileBrowser.completeAccess(this, message, returnToBrowser = !pickedFile)
    }

    companion object {
        const val ACTION_PICK_COMPONENT_ICON = "com.example.globalminusone.action.PICK_COMPONENT_ICON"
        const val ACTION_PICK_APP_ICON = "com.example.globalminusone.action.PICK_APP_ICON"
        const val EXTRA_ICON_PACKAGE = "icon_package"
        const val ACTION_PICK_IMAGE = "com.example.globalminusone.action.PICK_IMAGE_CARD"
        const val ACTION_PICK_FILE = "com.example.globalminusone.action.PICK_FILE_SHORTCUT"
        const val ACTION_PICK_NOTE_MARKDOWN = "com.example.globalminusone.action.PICK_NOTE_MARKDOWN"
        const val ACTION_PICK_NOTE_MARKDOWN_TREE = "com.example.globalminusone.action.PICK_NOTE_MARKDOWN_TREE"
        const val ACTION_PICK_CUSTOM_CARD_FILE = "com.example.globalminusone.action.PICK_CUSTOM_CARD_FILE"
        const val ACTION_PICK_BACKUP_PAGE_FILE = "com.example.globalminusone.action.PICK_BACKUP_PAGE_FILE"
        const val ACTION_PICK_AI_IMAGE = "com.example.globalminusone.action.PICK_AI_IMAGE"
        const val ACTION_PICK_AI_FILE = "com.example.globalminusone.action.PICK_AI_FILE"
        const val ACTION_PICK_BROWSER_UPLOAD = "com.example.globalminusone.action.PICK_BROWSER_UPLOAD"
        const val EXTRA_AI_RETURN_TARGET = "ai_return_target"
        const val EXTRA_PAGE_ID = "file_shortcut_page_id"
        const val EXTRA_COMPONENT_ID = "file_shortcut_component_id"
        const val ACTION_ADD_WRITABLE_DIRECTORY = "com.example.globalminusone.action.ADD_WRITABLE_FILE_DIRECTORY"
        const val ACTION_ADD_DIRECTORY = "com.example.globalminusone.action.ADD_FILE_DIRECTORY"
        const val ACTION_ALL_FILES = "com.example.globalminusone.action.AUTHORIZE_SHARED_FILES"
        const val EXTRA_REPLACE_URI = "replace_directory_uri"
        const val EXTRA_RETURN_TO_SETTINGS = "return_to_settings"
    }
}
