package com.example.globalminusone.service.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.screenassistant.AccessibilityScreenSnapshot
import com.example.globalminusone.screenassistant.ExtractedSubImageCandidate
import com.example.globalminusone.screenassistant.ScreenCaptureHub
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal data class AccessibilityCapabilityRequirements(
    val listenNotifications: Boolean,
    val inspectScreenTree: Boolean
)

internal data class AccessibilityCapabilitySpec(
    val eventTypes: Int,
    val flags: Int
)

/**
 * Dynamically narrows AccessibilityService events and flags to the features the user
 * actually enabled, avoiding continuous window-tree overhead and idle notification listening.
 */
internal object AccessibilityServiceCapabilityPolicy {

    fun requirements(
        config: AdvancedConfig,
        inspectingScreenNow: Boolean
    ): AccessibilityCapabilityRequirements {
        val prefs = config.notificationPreferences
        val listenNotifications = config.autoCopyVerificationCode ||
            prefs.reminderEnabled ||
            prefs.autoJumpEnabled ||
            prefs.allowedPackages.isNotEmpty()
        return AccessibilityCapabilityRequirements(
            listenNotifications = listenNotifications,
            inspectScreenTree = inspectingScreenNow
        )
    }

    fun resolve(
        config: AdvancedConfig,
        inspectingScreenNow: Boolean,
        baseFlags: Int = AccessibilityServiceInfo.DEFAULT
    ): AccessibilityCapabilitySpec {
        val req = requirements(config, inspectingScreenNow)
        var eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (req.listenNotifications) {
            eventTypes = eventTypes or AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
        }
        val staticInspectionFlags =
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        // Keep static window-tree & view-ID flags constant so ColorOS never sees dynamic serviceInfo rewrites.
        val baselineFlags = AccessibilityServiceInfo.DEFAULT or
            AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
            staticInspectionFlags
        val flags = baseFlags or baselineFlags
        return AccessibilityCapabilitySpec(eventTypes = eventTypes, flags = flags)
    }

    fun applyTo(
        service: AccessibilityService,
        config: AdvancedConfig,
        inspectingScreenNow: Boolean,
        tag: String = "GlobalAccessibility"
    ) {
        val info = service.serviceInfo ?: return
        val desired = resolve(config, inspectingScreenNow, info.flags)
        if (info.eventTypes == desired.eventTypes && info.flags == desired.flags) return
        runCatching {
            info.eventTypes = desired.eventTypes
            info.flags = desired.flags
            service.serviceInfo = info
        }.onFailure { err ->
            if (err is Error) throw err
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "A11Y_CAPABILITY_UPDATE_FAIL",
                "$tag: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
        }
    }
}

internal data class SnapshotReadPass(
    val snapshot: AccessibilityScreenSnapshot,
    val windowCount: Int
)

internal suspend fun <T> captureWithInspectionRetry(
    justEnabledInspection: Boolean,
    waitMs: Long = 40L,
    hasWindows: (T) -> Boolean,
    delayFn: suspend (Long) -> Unit = ::delay,
    readPass: suspend () -> T?
): T? {
    if (justEnabledInspection) delayFn(waitMs)
    val first = readPass() ?: return null
    if (!justEnabledInspection || hasWindows(first)) return first
    delayFn(waitMs)
    return readPass() ?: first
}

internal suspend fun captureAccessibilityScreenSnapshot(
    service: AccessibilityService,
    screenSize: Pair<Int, Int>,
    tag: String = "GlobalAccessibility",
    justEnabledInspection: Boolean = false,
    runBlockingPass: suspend (() -> SnapshotReadPass) -> SnapshotReadPass?
): AccessibilityScreenSnapshot = captureWithInspectionRetry(
    justEnabledInspection = justEnabledInspection,
    hasWindows = { it.windowCount > 0 },
    readPass = { runBlockingPass { readAccessibilitySnapshotPass(service, screenSize, tag) } }
)?.snapshot ?: AccessibilityScreenSnapshot(emptyList(), emptyList())

private fun readAccessibilitySnapshotPass(
    service: AccessibilityService,
    screenSize: Pair<Int, Int>,
    tag: String
): SnapshotReadPass {
    val activeRoot = runCatching { service.rootInActiveWindow }.getOrNull()
    val extraRoots = ArrayList<AccessibilityNodeInfo>()
    val (screenW, screenH) = screenSize
    return try {
        val (obstructions, windowCount) = collectOverlayObstructions(service, activeRoot, extraRoots, screenW, screenH)
        val allRoots = buildList {
            if (activeRoot != null) add(activeRoot)
            addAll(extraRoots)
        }
        val base = ScreenCaptureHub.captureMultiWindowAccessibilitySnapshot(
            rootNodes = allRoots,
            selfPackage = service.packageName,
            displayWidth = screenW,
            displayHeight = screenH
        )
        SnapshotReadPass(snapshot = base.copy(overlayObstructions = obstructions), windowCount = windowCount)
    } catch (failure: SecurityException) {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.OCR,
            "A11Y_NODES_DENIED",
            "$tag: ${failure.message.orEmpty().take(120)}"
        )
        SnapshotReadPass(AccessibilityScreenSnapshot(emptyList(), emptyList()), windowCount = 0)
    } catch (failure: IllegalStateException) {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.OCR,
            "A11Y_NODES_CHANGED",
            "$tag: ${failure.message.orEmpty().take(120)}"
        )
        SnapshotReadPass(AccessibilityScreenSnapshot(emptyList(), emptyList()), windowCount = 0)
    } finally {
        recycleNodesQuietly(activeRoot, extraRoots)
    }
}

private data class OverlayScreenBounds(
    val widthPx: Int,
    val heightPx: Int,
    val areaPx: Long
)

private fun collectOverlayObstructions(
    service: AccessibilityService,
    activeRoot: AccessibilityNodeInfo?,
    extraRoots: MutableList<AccessibilityNodeInfo>,
    screenW: Int,
    screenH: Int
): Pair<List<ExtractedSubImageCandidate>, Int> {
    val bounds = OverlayScreenBounds(screenW, screenH, screenW.toLong() * screenH.toLong())
    val obstructions = ArrayList<ExtractedSubImageCandidate>()
    val allWindows = runCatching { service.windows }.getOrNull().orEmpty()
    val activeLayer = allWindows
        .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .maxOfOrNull { it.layer } ?: 0
    for (win in allWindows) {
        if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
            collectExtraAppRoot(service.packageName, win, activeRoot, extraRoots)
        }
        extractOverlayCandidate(service.packageName, win, activeLayer, bounds, "ov_${obstructions.size}")
            ?.let { obstructions.add(it) }
    }
    return obstructions to allWindows.size
}

private fun extractOverlayCandidate(
    selfPackage: String,
    win: AccessibilityWindowInfo,
    activeLayer: Int,
    bounds: OverlayScreenBounds,
    id: String
): ExtractedSubImageCandidate? {
    if (!isOverlayWindowCandidate(win.type, win.layer, activeLayer)) return null
    val wRoot = runCatching { win.root }.getOrNull()
    val wPkg = wRoot?.packageName?.toString().orEmpty()
    recycleNode(wRoot)
    if (wPkg == selfPackage) return null
    val rect = Rect()
    win.getBoundsInScreen(rect)
    val wPx = rect.width().coerceAtLeast(0)
    val hPx = rect.height().coerceAtLeast(0)
    val area = wPx.toLong() * hPx.toLong()
    val maxWidth = (bounds.widthPx * 75) / 100
    val maxArea = (bounds.areaPx * 25L) / 100L
    if (wPx !in 24..maxWidth || hPx < 24 || area > maxArea) return null
    return ExtractedSubImageCandidate(
        id = id,
        leftPx = rect.left.coerceAtLeast(0),
        topPx = rect.top.coerceAtLeast(0),
        rightPx = rect.right.coerceAtMost(bounds.widthPx),
        bottomPx = rect.bottom.coerceAtMost(bounds.heightPx),
        sourceTag = "悬浮遮挡",
        confidence = 1f
    )
}

private fun collectExtraAppRoot(
    selfPackage: String,
    win: AccessibilityWindowInfo,
    activeRoot: AccessibilityNodeInfo?,
    extraRoots: MutableList<AccessibilityNodeInfo>
) {
    val wRoot = runCatching { win.root }.getOrNull() ?: return
    val wPkg = wRoot.packageName?.toString().orEmpty()
    if (wPkg == selfPackage || wRoot == activeRoot) recycleNode(wRoot)
    else extraRoots += wRoot
}

private fun isOverlayWindowCandidate(windowType: Int, layer: Int, activeLayer: Int): Boolean =
    windowType == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY ||
        windowType == AccessibilityWindowInfo.TYPE_SYSTEM ||
        (windowType == AccessibilityWindowInfo.TYPE_APPLICATION && layer > activeLayer)

private fun recycleNodesQuietly(activeRoot: AccessibilityNodeInfo?, extraRoots: List<AccessibilityNodeInfo>) {
    recycleNode(activeRoot)
    extraRoots.forEach { recycleNode(it) }
}

private fun recycleNode(node: AccessibilityNodeInfo?) {
    @Suppress("DEPRECATION")
    runCatching { node?.recycle() }
}

/** Tracks generation and pending delayed retry handles for rate-limited silent screenshots. */
internal class SilentScreenshotRetryCoordinator(
    private val postDelayed: (Runnable, Long) -> Unit,
    private val removeCallbacks: (Runnable) -> Unit
) {
    private val generation = AtomicLong(0L)
    private val lock = Any()
    private var pendingRetry: Pair<Long, Runnable>? = null

    inner class RequestToken(val id: Long) {
        private val cancelled = AtomicBoolean(false)
        fun isActive(): Boolean = !cancelled.get() && generation.get() == id
        fun cancel() {
            cancelled.set(true)
            synchronized(lock) {
                val cur = pendingRetry
                if (cur != null && cur.first == id) {
                    removeCallbacks(cur.second)
                    pendingRetry = null
                }
            }
        }
    }

    fun beginRequest(): RequestToken {
        val nextId = generation.incrementAndGet()
        synchronized(lock) {
            pendingRetry?.second?.let(removeCallbacks)
            pendingRetry = null
        }
        return RequestToken(nextId)
    }

    fun scheduleRetry(token: RequestToken, delayMs: Long, action: () -> Unit): Boolean {
        val runnable = synchronized(lock) {
            if (!token.isActive()) return false
            pendingRetry?.second?.let(removeCallbacks)
            lateinit var r: Runnable
            r = Runnable {
                synchronized(lock) {
                    if (pendingRetry?.second === r) pendingRetry = null
                }
                if (token.isActive()) action()
            }
            pendingRetry = token.id to r
            r
        }
        postDelayed(runnable, delayMs)
        return true
    }

    fun cancelAll() {
        generation.incrementAndGet()
        synchronized(lock) {
            pendingRetry?.second?.let(removeCallbacks)
            pendingRetry = null
        }
    }
}

internal fun executeSilentScreenshotPass(
    service: AccessibilityService,
    executor: java.util.concurrent.Executor,
    mainHandler: android.os.Handler,
    coordinator: SilentScreenshotRetryCoordinator,
    token: SilentScreenshotRetryCoordinator.RequestToken,
    retryOnRateLimit: Boolean,
    tag: String,
    isServiceConnected: () -> Boolean,
    onResult: (android.graphics.Bitmap?, Int) -> Unit
) {
    if (!token.isActive() || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return
    try {
        service.takeScreenshot(
            android.view.Display.DEFAULT_DISPLAY,
            executor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    var hwBitmap: android.graphics.Bitmap? = null
                    val hwBuffer = screenshot.hardwareBuffer
                    try {
                        if (!token.isActive()) return
                        hwBitmap = android.graphics.Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                        val swBitmap = hwBitmap?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                        val code = if (swBitmap != null) 0 else AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR
                        mainHandler.post {
                            if (token.isActive()) onResult(swBitmap, code) else runCatching { swBitmap?.recycle() }
                        }
                    } catch (e: IllegalArgumentException) {
                        AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "A11Y_SHOT_INVALID_BUF", "$tag: ${e.message.orEmpty().take(120)}")
                        mainHandler.post { if (token.isActive()) onResult(null, AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR) }
                    } catch (e: IllegalStateException) {
                        AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "A11Y_SHOT_BUF_UNAVAIL", "$tag: ${e.message.orEmpty().take(120)}")
                        mainHandler.post { if (token.isActive()) onResult(null, AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR) }
                    } catch (e: OutOfMemoryError) {
                        AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "A11Y_SHOT_OOM", "$tag: ${e.message.orEmpty().take(120)}")
                        mainHandler.post { if (token.isActive()) onResult(null, AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR) }
                    } finally {
                        runCatching { hwBuffer.close() }
                        runCatching { hwBitmap?.recycle() }
                    }
                }
                override fun onFailure(errorCode: Int) {
                    if (!token.isActive()) return
                    if (retryOnRateLimit && errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                        coordinator.scheduleRetry(token, 1050L) {
                            if (isServiceConnected() && token.isActive()) {
                                executeSilentScreenshotPass(
                                    service, executor, mainHandler, coordinator, token,
                                    false, tag, isServiceConnected, onResult
                                )
                            }
                        }
                        return
                    }
                    AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "A11Y_SHOT_FAIL", "$tag: errorCode=$errorCode")
                    mainHandler.post { if (token.isActive()) onResult(null, errorCode) }
                }
            }
        )
    } catch (e: SecurityException) {
        AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "A11Y_SHOT_DENIED", "$tag: ${e.message.orEmpty().take(120)}")
        if (token.isActive()) onResult(null, -2)
    } catch (e: IllegalStateException) {
        AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "A11Y_SHOT_STATE", "$tag: ${e.message.orEmpty().take(120)}")
        if (token.isActive()) onResult(null, -2)
    } catch (e: IllegalArgumentException) {
        AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "A11Y_SHOT_DISPLAY", "$tag: ${e.message.orEmpty().take(120)}")
        if (token.isActive()) onResult(null, -2)
    }
}
