package com.example.globalminusone.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import com.example.globalminusone.FileAccessActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/** Relays WebChromeClient file upload callbacks safely with request-token & owner isolation. */
internal object BrowserFileChooserBridge {
    const val EXTRA_REQUEST_ID = "browser_upload_request_id"
    private const val EXTRA_ACCEPT_TYPES = "browser_upload_accept_types"
    private const val EXTRA_ALLOW_MULTIPLE = "browser_upload_allow_multiple"

    private data class PendingUpload(
        val requestId: Long,
        val ownerId: String,
        val preservePrivate: Boolean,
        val callback: ValueCallback<Array<Uri>>
    )

    private val lock = Any()
    private val nextRequestId = AtomicLong(1L)
    private var pending: PendingUpload? = null
    private val _privateUploadOwner = MutableStateFlow<String?>(null)
    val privateUploadOwner: StateFlow<String?> = _privateUploadOwner.asStateFlow()

    fun launch(
        context: Context,
        params: WebChromeClient.FileChooserParams?,
        callback: ValueCallback<Array<Uri>>,
        ownerId: String = "",
        isPrivate: Boolean = false,
        activityLauncher: ((Intent) -> Unit)? = null
    ): Boolean = beginLaunch(callback, ownerId, isPrivate) { reqId ->
        val allowMultiple = params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val acceptTypes = params?.acceptTypes.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray()
        val intent = Intent(context, FileAccessActivity::class.java).apply {
            action = FileAccessActivity.ACTION_PICK_BROWSER_UPLOAD
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(EXTRA_REQUEST_ID, reqId)
            putExtra(EXTRA_ALLOW_MULTIPLE, allowMultiple)
            putExtra(EXTRA_ACCEPT_TYPES, acceptTypes)
        }
        activityLauncher?.invoke(intent) ?: context.startActivity(intent)
    }

    internal fun beginLaunch(
        callback: ValueCallback<Array<Uri>>,
        ownerId: String = "",
        isPrivate: Boolean = false,
        starter: (Long) -> Unit
    ): Boolean {
        val reqId = nextRequestId.getAndIncrement()
        val previous = synchronized(lock) {
            val prev = pending
            pending = PendingUpload(reqId, ownerId, isPrivate, callback)
            _privateUploadOwner.value = if (isPrivate) ownerId else null
            prev
        }
        previous?.let { runCatching { it.callback.onReceiveValue(null) } }
        return runCatching {
            starter(reqId)
            true
        }.getOrElse {
            synchronized(lock) {
                if (pending?.requestId == reqId) {
                    pending = null
                    _privateUploadOwner.value = null
                }
            }
            false
        }
    }

    fun readRequestId(intent: Intent?): Long = intent?.getLongExtra(EXTRA_REQUEST_ID, -1L) ?: -1L

    fun isPreservingPrivate(ownerId: String): Boolean = _privateUploadOwner.value == ownerId

    fun buildChooserIntent(source: Intent): Intent {
        val allowMultiple = source.getBooleanExtra(EXTRA_ALLOW_MULTIPLE, false)
        val rawAccepts = source.getStringArrayExtra(EXTRA_ACCEPT_TYPES).orEmpty()
            .filter { it.contains('/') }
            .distinct()
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = rawAccepts.singleOrNull() ?: "*/*"
            if (rawAccepts.size > 1) {
                putExtra(Intent.EXTRA_MIME_TYPES, rawAccepts.toTypedArray())
            }
            if (allowMultiple) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun completeFromActivityResult(resultCode: Int, data: Intent?, requestId: Long? = null): Boolean {
        val entry = takePending(requestId = requestId) ?: return false
        val uris = if (resultCode != Activity.RESULT_OK || data == null) {
            null
        } else {
            val collected = ArrayList<Uri>()
            data.data?.let(collected::add)
            data.clipData?.let { clip ->
                for (idx in 0 until clip.itemCount) {
                    clip.getItemAt(idx)?.uri?.let(collected::add)
                }
            }
            collected.distinct().takeIf { it.isNotEmpty() }?.toTypedArray()
        }
        runCatching { entry.callback.onReceiveValue(uris) }
        return true
    }

    fun cancelPending(requestId: Long? = null): Boolean {
        val entry = takePending(requestId = requestId) ?: return false
        runCatching { entry.callback.onReceiveValue(null) }
        return true
    }

    fun cancelForOwner(ownerId: String): Boolean {
        val entry = takePending(ownerId = ownerId) ?: return false
        runCatching { entry.callback.onReceiveValue(null) }
        return true
    }

    fun finishUploadStep(
        sourceIntent: Intent,
        resultCode: Int? = null,
        data: Intent? = null,
        reopenPanel: Boolean = false,
        onReopenPanel: () -> Unit = {}
    ): Boolean {
        val reqId = readRequestId(sourceIntent)
        val matched = resultCode?.let { completeFromActivityResult(it, data, reqId) } ?: cancelPending(reqId)
        if (matched && reopenPanel) onReopenPanel()
        return matched
    }

    private fun takePending(requestId: Long? = null, ownerId: String? = null): PendingUpload? = synchronized(lock) {
        val cur = pending ?: return@synchronized null
        if (requestId != null && requestId > 0L && cur.requestId != requestId) return@synchronized null
        if (ownerId != null && cur.ownerId != ownerId) return@synchronized null
        pending = null
        _privateUploadOwner.value = pendingPreserveOwner(null)
        cur
    }

    private fun pendingPreserveOwner(entry: PendingUpload?): String? =
        if (entry?.preservePrivate == true) entry.ownerId else null

    internal fun currentPendingRequestIdForTest(): Long? = synchronized(lock) { pending?.requestId }

    internal fun resetForTest() {
        synchronized(lock) {
            pending = null
            _privateUploadOwner.value = null
        }
    }
}
