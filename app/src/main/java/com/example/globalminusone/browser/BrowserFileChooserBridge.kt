package com.example.globalminusone.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner
import com.example.globalminusone.core.ports.FileAccessRequest
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/** Relays WebChromeClient file upload callbacks safely with request-token & owner isolation. */
internal object BrowserFileChooserBridge {
    const val EXTRA_REQUEST_ID = "browser_upload_request_id"
    const val EXTRA_ACCEPT_TYPES = "browser_upload_accept_types"
    const val EXTRA_ALLOW_MULTIPLE = "browser_upload_allow_multiple"

    private class PendingUpload(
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
        requestLauncher: ((FileAccessRequest.PickBrowserUpload) -> Boolean)? = null
    ): Boolean = beginLaunch(callback, ownerId, isPrivate) { reqId ->
        val allowMultiple = params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val acceptTypes = sanitizeAcceptTypes(params?.acceptTypes.orEmpty().toList())
        val request = FileAccessRequest.PickBrowserUpload(
            requestId = reqId,
            allowMultiple = allowMultiple,
            acceptTypes = acceptTypes
        )
        val launched = requestLauncher?.invoke(request)
            ?: ((context.applicationContext as? ActivityEntryRequestsOwner)?.activityEntryRequests
                ?: (context as? ActivityEntryRequestsOwner)?.activityEntryRequests)
                ?.openFileAccess(request)
            ?: false
        check(launched) { "Browser file chooser request failed to launch" }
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
        previous?.let { deliverCallbackSafely(it.callback, null, "BROWSER_UPLOAD_SUPERSEDE_FAIL") }
        return runCatchingCancellable {
            starter(reqId)
            true
        }.getOrElse { failure ->
            synchronized(lock) {
                if (pending?.requestId == reqId) {
                    pending = null
                    _privateUploadOwner.value = null
                }
            }
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.BROWSER,
                "BROWSER_UPLOAD_LAUNCH_FAIL",
                "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
            )
            false
        }
    }

    fun readRequestId(intent: Intent?): Long = intent?.getLongExtra(EXTRA_REQUEST_ID, -1L) ?: -1L

    fun isPreservingPrivate(ownerId: String): Boolean = _privateUploadOwner.value == ownerId

    internal fun sanitizeAcceptTypes(rawAccepts: Iterable<String>): List<String> =
        rawAccepts
            .flatMap { it.split(',') }
            .map { it.trim() }
            .filter { token ->
                val slash = token.indexOf('/')
                slash > 0 && slash < token.lastIndex &&
                    token.indexOf('/', slash + 1) < 0 &&
                    token.none { ch -> ch.isWhitespace() || ch.code < 32 || ch.code == 127 }
            }
            .distinct()

    fun buildChooserIntent(source: Intent): Intent {
        val allowMultiple = source.getBooleanExtra(EXTRA_ALLOW_MULTIPLE, false)
        val rawAccepts = sanitizeAcceptTypes(source.getStringArrayExtra(EXTRA_ACCEPT_TYPES).orEmpty().toList())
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
        deliverCallbackSafely(entry.callback, uris, "BROWSER_UPLOAD_DELIVER_FAIL")
        return true
    }

    fun cancelPending(requestId: Long? = null): Boolean {
        val entry = takePending(requestId = requestId) ?: return false
        deliverCallbackSafely(entry.callback, null, "BROWSER_UPLOAD_CANCEL_FAIL")
        return true
    }

    fun cancelForOwner(ownerId: String): Boolean {
        val entry = takePending(ownerId = ownerId) ?: return false
        deliverCallbackSafely(entry.callback, null, "BROWSER_UPLOAD_OWNER_CANCEL_FAIL")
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

    private fun deliverCallbackSafely(
        callback: ValueCallback<Array<Uri>>,
        value: Array<Uri>?,
        code: String
    ) {
        runCatchingCancellable { callback.onReceiveValue(value) }.onFailure { failure ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.BROWSER,
                code,
                "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
            )
        }
    }

    private fun takePending(requestId: Long? = null, ownerId: String? = null): PendingUpload? = synchronized(lock) {
        val cur = pending ?: return@synchronized null
        if (requestId != null && (requestId <= 0L || cur.requestId != requestId)) return@synchronized null
        if (ownerId != null && cur.ownerId != ownerId) return@synchronized null
        pending = null
        _privateUploadOwner.value = null
        cur
    }

    internal fun currentPendingRequestIdForTest(): Long? = synchronized(lock) { pending?.requestId }

    internal fun resetForTest() {
        synchronized(lock) {
            pending = null
            _privateUploadOwner.value = null
        }
    }
}

