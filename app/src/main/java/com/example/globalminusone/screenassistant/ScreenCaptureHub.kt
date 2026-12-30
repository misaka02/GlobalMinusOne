package com.example.globalminusone.screenassistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.UserRootSession
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

internal suspend fun <T> awaitScreenCaptureResult(
    discard: (T) -> Unit,
    start: ((T) -> Unit) -> Unit
): T {
    val lock = Any()
    var cancelled = false
    var delivered = false
    var pending: T? = null
    var hasPending = false
    fun discardPending() {
        val (found, value) = synchronized(lock) {
            if (!hasPending) false to null
            else {
                val v = pending
                pending = null
                hasPending = false
                true to v
            }
        }
        @Suppress("UNCHECKED_CAST")
        if (found) discard(value as T)
    }
    return try {
        suspendCancellableCoroutine<T> { continuation ->
            continuation.invokeOnCancellation {
                synchronized(lock) { cancelled = true }
                discardPending()
            }
            start { result ->
                val resumeNow = synchronized(lock) {
                    if (cancelled || delivered || !continuation.isActive) false
                    else {
                        delivered = true
                        pending = result
                        hasPending = true
                        true
                    }
                }
                if (resumeNow) continuation.resume(result) else discard(result)
            }
        }.also {
            synchronized(lock) {
                pending = null
                hasPending = false
            }
        }
    } finally {
        discardPending()
    }
}

/**
 * Unified Shizuku + Root capture and true-bounds view-hierarchy snapshot hub:
 * - Concurrent lossless screencap + in-process UiAutomation true-bounds tree;
 * - Cross-window Accessibility snapshot fallback via [ScreenHierarchySnapshotParser];
 * - Direct Shizuku UserService bridge via [ShizukuPrivilegedClient].
 */
internal object ScreenCaptureHub {
    const val USER_SERVICE_VERSION = ShizukuPrivilegedClient.USER_SERVICE_VERSION

    internal typealias RawUiNode = com.example.globalminusone.screenassistant.RawUiNode

    fun isSafeInspectablePackage(pkg: String): Boolean =
        ScreenHierarchySnapshotParser.isSafeInspectablePackage(pkg)

    fun shizukuAvailable(): Boolean = ShizukuPrivilegedClient.shizukuAvailable()

    fun shizukuAuthorized(): Boolean = ShizukuPrivilegedClient.shizukuAuthorized()

    fun clearShizukuCooldown() = ShizukuPrivilegedClient.clearShizukuCooldown()

    suspend fun requestShizukuAuthorization(): Boolean = ShizukuPrivilegedClient.requestShizukuAuthorization()

    suspend fun ensureRootAutoConnectedIfEnabled(allowRootAutoConnect: Boolean): Boolean {
        if (UserRootSession.authorizedEpoch() != null) return true
        if (!allowRootAutoConnect) return false
        val status = UserRootSession.status.value
        if (status == RootStatus.Denied || status == RootStatus.Unavailable) return false
        return UserRootSession.connectForScreenRead(allowConfiguredConnect = true)
    }

    suspend fun captureDisplay(
        context: Context,
        baseSnapshot: AccessibilityScreenSnapshot,
        extraObstructions: List<ExtractedSubImageCandidate>,
        allowRootPrompt: Boolean
    ): PrivilegedDisplayCapture? = coroutineScope {
        val (winW, winH) = displayDimensions(context)
        val useRoot = ensureRootAutoConnectedIfEnabled(allowRootPrompt)
        if (useRoot && UserRootSession.authorizedEpoch() != null) {
            val pngDef = async(Dispatchers.IO) { UserRootSession.captureScreenPng() }
            val uiDef = async(Dispatchers.IO) { captureUiTreeSnapshot(context, winW, winH) }
            val png = pngDef.await()
            if (png != null) decodeAndMergeCapture(png, uiDef, baseSnapshot, extraObstructions)?.let {
                return@coroutineScope it
            }
        }
        if (shizukuAuthorized()) {
            val pngDef = async(Dispatchers.IO) {
                ShizukuPrivilegedClient.transactPipe(
                    context,
                    ShizukuPrivilegedService.OP_CAPTURE_SCREEN,
                    ShizukuPrivilegedService.MAX_CAPTURE_BYTES
                )
            }
            val uiDef = async(Dispatchers.IO) { captureUiTreeSnapshot(context, winW, winH) }
            val png = pngDef.await()
            if (png != null && png.size >= 8) {
                decodeAndMergeCapture(png, uiDef, baseSnapshot, extraObstructions)?.let {
                    return@coroutineScope it
                }
            }
        }
        null
    }

    private suspend fun decodeAndMergeCapture(
        png: ByteArray,
        uiDef: Deferred<AccessibilityScreenSnapshot?>,
        baseSnapshot: AccessibilityScreenSnapshot,
        extraObstructions: List<ExtractedSubImageCandidate>
    ): PrivilegedDisplayCapture? {
        val bmp = withContext(Dispatchers.Default) {
            BitmapFactory.decodeByteArray(
                png, 0, png.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            )
        } ?: run {
            uiDef.cancel()
            return null
        }
        var transferred = false
        return try {
            val uiSnap = withTimeoutOrNull(1_600L) { uiDef.await() } ?: run {
                uiDef.cancel()
                null
            }
            val merged = mergeSnapshots(
                primary = uiSnap ?: AccessibilityScreenSnapshot(emptyList(), emptyList()),
                uiDump = baseSnapshot,
                extraObstructions = extraObstructions
            )
            PrivilegedDisplayCapture(bmp, merged).also { transferred = true }
        } finally {
            if (!transferred && !bmp.isRecycled) bmp.recycle()
        }
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun captureUiTreeSnapshot(
        context: Context,
        screenW: Int,
        screenH: Int,
        allowRootAutoConnect: Boolean = false
    ): AccessibilityScreenSnapshot? {
        if (shizukuAuthorized()) {
            val bytes = ShizukuPrivilegedClient.transactPipe(
                context,
                ShizukuPrivilegedService.OP_DUMP_UI_TREE,
                4 * 1024 * 1024
            )
            val raw = bytes?.toString(Charsets.UTF_8)
            if (!raw.isNullOrBlank()) {
                val snap = parseUiTree(raw, screenW, screenH)
                if (snap.textNodes.isNotEmpty() || snap.mediaNodes.isNotEmpty() || isSafeInspectablePackage(snap.foregroundPackage)) {
                    return snap
                }
            }
        }
        // Never fall back to `/system/bin/uiautomator dump`, which suppresses active AccessibilityServices.
        return null
    }

    suspend fun shizukuOcrHasFile(context: Context, subDir: String, name: String, sha256: String): Boolean =
        ShizukuPrivilegedClient.shizukuOcrHasFile(context, subDir, name, sha256)

    suspend fun shizukuOcrSyncFile(
        context: Context,
        subDir: String,
        name: String,
        sha256: String,
        executable: Boolean,
        localFile: File
    ): Boolean = ShizukuPrivilegedClient.shizukuOcrSyncFile(context, subDir, name, sha256, executable, localFile)

    suspend fun shizukuOcrRpc(context: Context, reqFile: File?, jsonLine: String): Pair<String?, String> =
        ShizukuPrivilegedClient.shizukuOcrRpc(context, reqFile, jsonLine)

    fun shizukuWorkModelsDir(): String = ShizukuPrivilegedClient.shizukuWorkModelsDir()

    fun shizukuWorkReqPath(): String = ShizukuPrivilegedClient.shizukuWorkReqPath()

    internal fun isShizukuSharedBusy(): Boolean = ShizukuPrivilegedClient.isShizukuSharedBusy()

    fun shutdownShizuku(unbindSharedService: Boolean = false) =
        ShizukuPrivilegedClient.shutdownShizuku(unbindSharedService)

    internal fun buildSnapshotFromNodes(
        nodes: List<RawUiNode>,
        obstructions: List<ExtractedSubImageCandidate>,
        screenW: Int,
        screenH: Int
    ): AccessibilityScreenSnapshot =
        ScreenHierarchySnapshotParser.buildSnapshotFromNodes(nodes, obstructions, screenW, screenH)

    fun parseUiTree(raw: String, screenW: Int, screenH: Int): AccessibilityScreenSnapshot =
        ScreenHierarchySnapshotParser.parseUiTree(raw, screenW, screenH)

    fun parseXml(xml: String, screenW: Int, screenH: Int): AccessibilityScreenSnapshot =
        ScreenHierarchySnapshotParser.parseXml(xml, screenW, screenH)

    fun captureMultiWindowAccessibilitySnapshot(
        rootNodes: List<AccessibilityNodeInfo>,
        selfPackage: String,
        displayWidth: Int = 0,
        displayHeight: Int = 0
    ): AccessibilityScreenSnapshot =
        ScreenHierarchySnapshotParser.captureMultiWindowAccessibilitySnapshot(rootNodes, selfPackage, displayWidth, displayHeight)

    fun mergeSnapshots(
        primary: AccessibilityScreenSnapshot,
        uiDump: AccessibilityScreenSnapshot,
        extraObstructions: List<ExtractedSubImageCandidate> = emptyList(),
        expectedForegroundPackage: String = "",
        strictExpectedPackage: Boolean = false
    ): AccessibilityScreenSnapshot = ScreenHierarchySnapshotParser.mergeSnapshots(
        primary, uiDump, extraObstructions, expectedForegroundPackage, strictExpectedPackage
    )

    fun projectSnapshotToCrop(snapshot: AccessibilityScreenSnapshot, crop: Rect?): AccessibilityScreenSnapshot =
        ScreenHierarchySnapshotParser.projectSnapshotToCrop(snapshot, crop)

    private fun displayDimensions(context: Context): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val b = (context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager)
                ?.currentWindowMetrics?.bounds
            if (b != null && b.width() > 0 && b.height() > 0) return b.width() to b.height()
        }
        return dm.widthPixels to dm.heightPixels
    }
}
