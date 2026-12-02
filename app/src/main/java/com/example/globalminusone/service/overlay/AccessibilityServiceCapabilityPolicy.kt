package com.example.globalminusone.service.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.screenassistant.AccessibilityScreenSnapshot
import com.example.globalminusone.screenassistant.ExtractedSubImageCandidate
import com.example.globalminusone.screenassistant.ScreenCaptureHub
import kotlinx.coroutines.delay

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
        val heavyInspectionFlags =
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        // Keep FLAG_REPORT_VIEW_IDS in the baseline so Breeno quick-settings lookup keeps working while idle.
        val baselineFlags = AccessibilityServiceInfo.DEFAULT or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        val clearedFlags = baseFlags and heavyInspectionFlags.inv()
        val flags = if (req.inspectScreenTree) {
            clearedFlags or baselineFlags or heavyInspectionFlags
        } else {
            clearedFlags or baselineFlags
        }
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
        }.onFailure { Log.w(tag, "Could not update accessibility capabilities", it) }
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
        Log.w(tag, "Screen nodes inaccessible during capture", failure)
        SnapshotReadPass(AccessibilityScreenSnapshot(emptyList(), emptyList()), windowCount = 0)
    } catch (failure: IllegalStateException) {
        Log.w(tag, "Screen nodes changed during capture", failure)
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
