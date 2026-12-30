package com.example.globalminusone.service.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScreenOcrEngine
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.screenassistant.ExtractedSubImageCandidate
import com.example.globalminusone.screenassistant.NativeOcrRunner
import com.example.globalminusone.screenassistant.ShizukuBreenoSession
import com.example.globalminusone.service.GlobalAccessibilityService
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.service.ScreenAssistantMode
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.UserRootSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

internal interface OverlayCaptureHostCallbacks {
    fun isServiceReadyForCapture(): Boolean
    fun isServiceActive(): Boolean
    fun isDestroying(): Boolean
    fun isPanelVisible(): Boolean
    fun getScreenSize(): Pair<Int, Int>
    fun closePanelImmediatelyForCapture(): Boolean
    fun collectFloatingOrbObstructions(): List<ExtractedSubImageCandidate>
    fun hideEyeProtectionForCapture(): Boolean
    fun restoreEyeProtectionAfterCapture()
    fun updateTriggerViewsVisibility()
    fun promptAccessibilityPermission()
    fun animateClosePanel()
}

/**
 * Owns region screenshot, global screen assistant, manual browse resume pill, Breeno launch,
 * and underlying-scroll orchestration inside `OverlayService`'s lifecycle.
 */
internal class OverlayCaptureHostController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val repository: MinusOneRepository,
    private val scope: CoroutineScope,
    private val callbacks: OverlayCaptureHostCallbacks
) {
    private val captureSession = OverlayCaptureSession()
    private var regionScreenshotOverlay: RegionScreenshotOverlay? = null
    private var screenAssistantOverlay: ScreenAssistantOverlay? = null
    private var browseResumePill: ScreenAssistantBrowseResumePill? = null
    private var underlyingScrollJob: Job? = null

    private val capturePipeline = OverlayScreenCapturePipeline(
        scope = scope,
        captureSession = captureSession,
        backend = AndroidOverlayCaptureBackend(context),
        settings = object : OverlayCaptureSettings {
            override fun readCaptureConfig(): OverlayCaptureConfig {
                val advConfig = repository.state.value.advancedConfig
                val saConfig = advConfig.screenAssistantConfig
                return OverlayCaptureConfig(saConfig.usePrivilegedCapture, advConfig.rootModeEnabled)
            }

            override fun trackedForegroundPackage(): String =
                repository.currentForegroundPackage.value.takeIf { it.isNotBlank() && it != context.packageName }.orEmpty()

            override fun allowBreenoPrivilegedShell(): Boolean {
                val state = repository.state.value.advancedConfig
                return state.rootModeEnabled || state.screenAssistantConfig.breenoUsePrivilegedShell
            }
        },
        ui = object : OverlayCaptureUi {
            override val destroying: Boolean get() = callbacks.isDestroying()
            override val panelVisible: Boolean get() = callbacks.isPanelVisible()

            override fun dismissCaptureTools() {
                regionScreenshotOverlay?.dismiss()
                screenAssistantOverlay?.dismiss()
            }

            override fun prepareCaptureSurface(): CaptureSurfaceState {
                // Close ONLY the expanded panel immediately (no blur-fade race), keeping floating ball, triggers, and mouse intact.
                val closedPanelNow = callbacks.closePanelImmediatelyForCapture()
                val orbObstructions = callbacks.collectFloatingOrbObstructions()
                val eyeProtectionWasVisible = callbacks.hideEyeProtectionForCapture()
                return CaptureSurfaceState(closedPanelNow, eyeProtectionWasVisible, orbObstructions)
            }

            override fun restoreCaptureSurface() {
                callbacks.restoreEyeProtectionAfterCapture()
                callbacks.updateTriggerViewsVisibility()
            }

            override fun requestAccessibilityPermission(closePanel: Boolean) {
                if (closePanel) callbacks.closePanelImmediatelyForCapture()
                callbacks.promptAccessibilityPermission()
            }

            override fun animateClosePanel() = callbacks.animateClosePanel()

            override fun showMessage(message: String, long: Boolean) {
                Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            }

            override fun reportCaptureFailure(failure: Throwable) {
                AppRuntimeLogStore.error(
                    RuntimeLogCategory.OVERLAY,
                    "CAPTURE_TOOL_FAIL",
                    failure.message ?: failure.javaClass.simpleName
                )
            }
        }
    )

    fun initialize() {
        if (screenAssistantOverlay == null) {
            screenAssistantOverlay = ScreenAssistantOverlay(
                context = context,
                windowManager = windowManager,
                repository = repository,
                scope = scope,
                onSwitchToRegionCrop = { capturedBmp, snapshot ->
                    regionScreenshotOverlay?.show(capturedBmp, snapshot) ?: run {
                        snapshot.enriched?.cancel()
                        capturedBmp.recycle()
                    }
                },
                onScrollUnderlying = ::scrollUnderlyingAndReopenScreenAssistant,
                onPauseToBrowseUnderlying = ::pauseScreenAssistantForManualBrowse
            )
        }
        if (regionScreenshotOverlay == null) {
            regionScreenshotOverlay = RegionScreenshotOverlay(
                context = context,
                windowManager = windowManager,
                scope = scope,
                onAnalyzeRegion = ::openCroppedScreenAssistant
            )
        }
    }

    fun requestCapture(action: String): Boolean {
        if (!callbacks.isServiceReadyForCapture()) {
            Toast.makeText(context, "悬浮服务尚未就绪，请重新打开面板后重试", Toast.LENGTH_SHORT).show()
            return false
        }
        return when (action) {
            OverlayService.ACTION_REGION_SCREENSHOT -> startRegionScreenshot()
            OverlayService.ACTION_SCREEN_ASSISTANT -> startScreenAssistant()
            else -> false
        }
    }

    fun startBreenoTouch() {
        cancelUnderlyingScroll()
        hideBrowseResumePill()
        capturePipeline.launchBreeno()
    }

    fun onConfigurationChanged() {
        captureSession.cancelRegionCapture()
        captureSession.cancelBreenoLaunch()
        cancelUnderlyingScroll()
        hideBrowseResumePill()
        regionScreenshotOverlay?.dismiss()
        screenAssistantOverlay?.dismiss()
        captureSession.clearSnapshot()
    }

    fun destroy() {
        captureSession.cancelRegionCapture()
        captureSession.cancelBreenoLaunch()
        cancelUnderlyingScroll()
        hideBrowseResumePill()
        browseResumePill = null
        ShizukuBreenoSession.close()
        regionScreenshotOverlay?.dismiss()
        screenAssistantOverlay?.dismiss()
        captureSession.clearSnapshot()
        regionScreenshotOverlay = null
        screenAssistantOverlay = null
    }

    private fun startRegionScreenshot(): Boolean {
        cancelUnderlyingScroll()
        hideBrowseResumePill()
        return capturePipeline.captureWithEnrichment(
            featureLabel = "区域截屏",
            onEnrichedSnapshot = null
        ) { bitmap, snapshot, enriched ->
            checkNotNull(regionScreenshotOverlay).show(bitmap, ScreenAssistantFrameSnapshot(snapshot, enriched))
        } != null
    }

    private fun openCroppedScreenAssistant(
        bitmap: Bitmap,
        cropRect: Rect,
        mode: ScreenAssistantMode,
        source: ScreenAssistantFrameSnapshot
    ) {
        captureSession.clearSnapshot()
        val shown = screenAssistantOverlay?.show(
            bitmap = bitmap,
            snapshot = source.initial,
            initialMode = mode,
            isCroppedRegion = true,
            snapshotDeferred = source.enriched,
            snapshotCrop = Rect(cropRect).apply {
                source.displayCrop?.let { offset(it.left, it.top) }
            }
        ) == true
        if (!shown) {
            source.enriched?.cancel()
            if (!bitmap.isRecycled) bitmap.recycle()
            Toast.makeText(context, "未能打开全局识屏窗口，请重试", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startScreenAssistant(
        initialMode: ScreenAssistantMode = ScreenAssistantMode.TEXT_SELECT,
        cancelPendingScroll: Boolean = true
    ): Boolean {
        if (cancelPendingScroll) cancelUnderlyingScroll()
        hideBrowseResumePill()
        val advConfig = repository.state.value.advancedConfig
        val ocrCfg = advConfig.screenAssistantConfig
        if (initialMode != ScreenAssistantMode.SUB_IMAGES &&
            (ocrCfg.ocrEngine == ScreenOcrEngine.AUTO || ocrCfg.ocrEngine.isInstallFreeEngine())
        ) {
            NativeOcrRunner.prewarmAsync(
                context = context,
                config = ocrCfg,
                allowRootAutoConnect = advConfig.rootModeEnabled || ocrCfg.usePrivilegedCapture
            )
        }
        val captureStarted = SystemClock.elapsedRealtime()
        return capturePipeline.captureWithEnrichment(
            featureLabel = "全局识屏",
            onEnrichedSnapshot = { enriched ->
                captureSession.retainSnapshot(enriched)
            }
        ) { bitmap, snapshot, deferred ->
            val frameDelivered = SystemClock.elapsedRealtime()
            captureSession.retainSnapshot(snapshot)
            check(
                screenAssistantOverlay?.show(
                    bitmap = bitmap,
                    snapshot = snapshot,
                    initialMode = initialMode,
                    isCroppedRegion = false,
                    snapshotDeferred = deferred
                ) == true
            ) { "全局识屏窗口未挂载" }
            Log.d(
                TAG,
                "Screen assistant capture=${frameDelivered - captureStarted}ms " +
                    "window=${SystemClock.elapsedRealtime() - frameDelivered}ms"
            )
        } != null
    }

    private fun canAttemptRootSwipe(): Boolean {
        if (UserRootSession.authorizedEpoch() != null) return true
        val adv = repository.state.value.advancedConfig
        val preferPrivileged = adv.screenAssistantConfig.usePrivilegedCapture || adv.rootModeEnabled
        return preferPrivileged && UserRootSession.status.value == RootStatus.NotRequested
    }

    private suspend fun performUnderlyingSwipe(
        accService: GlobalAccessibilityService?,
        canTryRoot: Boolean,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float
    ): Boolean {
        if (accService != null) {
            val gate = CompletableDeferred<Boolean>()
            accService.dispatchSwipeGesture(startX, startY, endX, endY, durationMs = 280L) { ok ->
                gate.complete(ok)
            }
            if (withTimeoutOrNull(950L) { gate.await() } == true) return true
        }
        if (!canTryRoot) return false
        val rootReady = UserRootSession.authorizedEpoch() != null ||
            runCatchingCancellable { UserRootSession.requestAuthorization().succeeded }.getOrDefault(false)
        if (!rootReady) return false
        return UserRootSession.injectTouchSwipe(
            x0 = startX.roundToInt(),
            y0 = startY.roundToInt(),
            x1 = endX.roundToInt(),
            y1 = endY.roundToInt(),
            durationMs = 280
        )
    }

    private fun scrollUnderlyingAndReopenScreenAssistant(
        mode: ScreenAssistantMode,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float
    ) {
        if (!callbacks.isServiceActive()) return
        cancelUnderlyingScroll()

        val accService = GlobalAccessibilityService.instance
        val canTryRoot = canAttemptRootSwipe()
        if (accService == null && !canTryRoot) {
            pauseScreenAssistantForManualBrowse(
                savedMode = mode,
                toastMessage = "未开启无障碍手势，已暂隐识屏；滑动原页面后点右上「继续」重新识别"
            )
            return
        }

        captureSession.cancelRegionCapture()
        screenAssistantOverlay?.dismiss()
        hideBrowseResumePill()
        captureSession.clearSnapshot()

        underlyingScrollJob = scope.launch {
            delay(55L)
            val scrolled = performUnderlyingSwipe(accService, canTryRoot, startX, startY, endX, endY)
            if (!scrolled) {
                if (callbacks.isServiceActive()) {
                    showBrowseResumePill(mode)
                    Toast.makeText(
                        context,
                        "底层滑动受限，已暂隐识屏；手动滑动后点右上继续",
                        Toast.LENGTH_LONG
                    ).show()
                }
                return@launch
            }
            delay(340L)
            if (callbacks.isServiceActive()) {
                underlyingScrollJob = null
                startScreenAssistant(
                    initialMode = mode,
                    cancelPendingScroll = false
                )
            }
        }
    }

    private fun pauseScreenAssistantForManualBrowse(
        savedMode: ScreenAssistantMode,
        toastMessage: String = "已暂隐识屏，可自由滑动/点击原页面；点右上「继续」重新识屏"
    ) {
        if (!callbacks.isServiceActive()) return
        cancelUnderlyingScroll()
        captureSession.cancelRegionCapture()
        screenAssistantOverlay?.dismiss()
        captureSession.clearSnapshot()
        showBrowseResumePill(savedMode)
        Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
    }

    private fun showBrowseResumePill(savedMode: ScreenAssistantMode) {
        val pill = browseResumePill ?: ScreenAssistantBrowseResumePill(
            context = context,
            windowManager = windowManager,
            screenSize = callbacks::getScreenSize,
            canAttach = callbacks::isServiceActive,
            onResume = { mode -> startScreenAssistant(initialMode = mode) }
        ).also { browseResumePill = it }
        pill.show(savedMode)
    }

    private fun hideBrowseResumePill() {
        browseResumePill?.hide()
    }

    private fun cancelUnderlyingScroll() {
        underlyingScrollJob?.cancel()
        underlyingScrollJob = null
    }

    private companion object {
        const val TAG = "OverlayService"
    }
}
