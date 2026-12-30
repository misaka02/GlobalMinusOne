package com.example.globalminusone.service.capture

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ScreenOcrEngine
import com.example.globalminusone.data.ScreenTranslateEngine
import com.example.globalminusone.screenassistant.AccessibilityScreenSnapshot
import com.example.globalminusone.screenassistant.OcrRecognitionResult
import com.example.globalminusone.screenassistant.ScreenAssistantAttachmentManager
import com.example.globalminusone.screenassistant.ScreenAssistantPolicy
import com.example.globalminusone.screenassistant.ScreenAssistantWorkSession
import com.example.globalminusone.screenassistant.ScreenCaptureHub
import com.example.globalminusone.screenassistant.ScreenImageExtractionResult
import com.example.globalminusone.screenassistant.ScreenImageExtractor
import com.example.globalminusone.screenassistant.ScreenImageScope
import com.example.globalminusone.screenassistant.ScreenOcrCoordinator
import com.example.globalminusone.screenassistant.ScreenTextInpainter
import com.example.globalminusone.screenassistant.ScreenTextSelectionPolicy
import com.example.globalminusone.screenassistant.ScreenTranslateEngineImpl
import com.example.globalminusone.screenassistant.ScreenTranslateNetworkDisclosure
import com.example.globalminusone.screenassistant.SubImageResult
import com.example.globalminusone.service.screenassistant.LeaseAwareImageExportPort
import com.example.globalminusone.service.screenassistant.ScreenAssistantBitmapTracker
import com.example.globalminusone.service.screenassistant.ScreenAssistantBlur
import com.example.globalminusone.service.screenassistant.ScreenAssistantCanvasView
import com.example.globalminusone.service.screenassistant.ScreenAssistantHudController
import com.example.globalminusone.service.screenassistant.ScreenAssistantImageActions
import com.example.globalminusone.service.screenassistant.ScreenAssistantImageExport
import com.example.globalminusone.service.screenassistant.ScreenAssistantOperationWork
import com.example.globalminusone.service.screenassistant.ScreenAssistantPresentation
import com.example.globalminusone.service.screenassistant.ScreenAssistantPresentation.FocusState
import com.example.globalminusone.service.screenassistant.ScreenAssistantPresentation.Work
import com.example.globalminusone.service.screenassistant.ScreenAssistantViewportGeometry
import com.example.globalminusone.system.AppAndIntentLauncher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.example.globalminusone.service.ScreenAssistantMode
import com.example.globalminusone.service.overlay.dispatchWithCallFallbackGuard

/**
 * Full-screen unified Screen Assistant overlay:
 * - Parallel one-step blur + OCR + original-first sub-image extraction upon opening.
 * - Fixed one-handed bottom dock morphing across IDLE / TEXT_SELECTED / IMAGE_SELECTED / TRANSLATE.
 */
internal class ScreenAssistantOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val repository: MinusOneRepository,
    private val scope: CoroutineScope,
    private val onSwitchToRegionCrop: ((Bitmap, ScreenAssistantFrameSnapshot) -> Unit)? = null,
    private val onScrollUnderlying: ((ScreenAssistantMode, Float, Float, Float, Float) -> Unit)? = null,
    private val onPauseToBrowseUnderlying: ((ScreenAssistantMode) -> Unit)? = null
) {
    private var rootContainer: FrameLayout? = null
    private var backCallback: OnBackInvokedCallback? = null
    private var sourceBitmap: Bitmap? = null
    private var blurredBackdropBitmap: Bitmap? = null
    private var inpaintedBitmap: Bitmap? = null
    private var extractedSubImages: List<SubImageResult> = emptyList()
    private var bitmapTracker: ScreenAssistantBitmapTracker? = null
    private var activeSession: ScreenAssistantWorkSession? = null
    private var activeSnapshotDeferred: Deferred<AccessibilityScreenSnapshot>? = null
    private var latestScreenSnapshot = AccessibilityScreenSnapshot(emptyList(), emptyList())

    val isShowing: Boolean get() = rootContainer != null

    fun show(
        bitmap: Bitmap,
        snapshot: AccessibilityScreenSnapshot = AccessibilityScreenSnapshot(emptyList(), emptyList()),
        initialMode: ScreenAssistantMode = ScreenAssistantMode.TEXT_SELECT,
        isCroppedRegion: Boolean = false,
        snapshotDeferred: Deferred<AccessibilityScreenSnapshot>? = null,
        snapshotCrop: Rect? = null
    ): Boolean {
        dismiss()
        if (bitmap.isRecycled) return false
        return try {
            attachCapture(bitmap, snapshot, initialMode, isCroppedRegion, snapshotDeferred, snapshotCrop)
            isShowing
        } catch (failure: Exception) {
            com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.error(
                com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OCR,
                "SA_OVERLAY_OPEN_FAIL",
                "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
            )
            dismiss()
            false
        }
    }

    private fun attachCapture(
        bitmap: Bitmap,
        initialSnapshot: AccessibilityScreenSnapshot,
        initialMode: ScreenAssistantMode,
        isCroppedRegion: Boolean,
        snapshotDeferred: Deferred<AccessibilityScreenSnapshot>?,
        snapshotCrop: Rect?
    ) {
        val snapshot = ScreenCaptureHub.projectSnapshotToCrop(initialSnapshot, snapshotCrop)
        latestScreenSnapshot = snapshot
        sourceBitmap = bitmap
        val tracker = ScreenAssistantBitmapTracker(bitmap).also { bitmapTracker = it }
        activeSnapshotDeferred = snapshotDeferred
        inpaintedBitmap = null
        val density = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * density).roundToInt()

        val presentation = ScreenAssistantPresentation(initialMode)
        var reportFailure: (String, Throwable) -> Unit = { _, _ -> }
        val session = ScreenAssistantWorkSession(scope) { label, failure ->
            reportFailure(label, failure)
        }
        activeSession = session
        fun isCurrent() = activeSession === session && session.isActive
        if (!isCurrent()) {
            dismiss()
            return
        }

        val opWork = ScreenAssistantOperationWork(session, presentation) { l, f ->
            reportFailure(l, f)
        }
        val geometry = ScreenAssistantViewportGeometry(bitmap.width, bitmap.height)
        val safeInsets = Rect(0, dp(28f), 0, dp(24f))
        var configOverride: ScreenAssistantConfig? = null
        var translationJob: Job? = null
        var inpaintJob: Job? = null
        var recognitionJob: Job? = null
        var extractionJob: Job? = null
        var cachedSnapMidPx: IntArray? = null
        var cachedSnapMidW = 0
        var cachedSnapMidH = 0
        var uiReady = false
        var blurStarted = false
        var consentOverlayView: View? = null
        fun cfg() = configOverride ?: repository.state.value.advancedConfig.screenAssistantConfig

        fun dismissConsentOverlay(): Boolean {
            val view = consentOverlayView ?: return false
            consentOverlayView = null
            rootContainer?.removeView(view)
            return true
        }

        lateinit var hud: ScreenAssistantHudController
        lateinit var canvasView: ScreenAssistantCanvasView
        var triggerOcr: (() -> Unit)? = null
        var triggerSubImages: ((Boolean) -> Unit)? = null

        val imageActions = ScreenAssistantImageActions(
            session,
            LeaseAwareImageExportPort(
                ScreenAssistantImageExport(context, { msg -> if (uiReady) hud.showBanner(msg) }, ::dismiss),
                tracker
            )
        )

        fun computeFocusAnchorRect(): RectF? = when (presentation.focusState) {
            FocusState.TEXT_SELECTED -> {
                var union: RectF? = null
                for ((blockId, span) in presentation.selectionSpans) {
                    val b = presentation.blocks.firstOrNull { it.id == blockId } ?: continue
                    val r = geometry.spanViewRectF(b, span)
                    if (union == null) union = RectF(r) else union.union(r)
                }
                union
            }
            FocusState.IMAGE_SELECTED -> {
                val c = extractedSubImages.getOrNull(presentation.activeSubImageIndex)?.candidate
                if (c != null && c.leftPx >= 0 && c.rightPx > c.leftPx && c.bottomPx > c.topPx) {
                    geometry.bitmapRectToViewRectF(c.leftPx, c.topPx, c.rightPx, c.bottomPx)
                } else null
            }
            else -> null
        }

        fun refreshAll() {
            if (!isCurrent() || !uiReady) return
            hud.refresh(computeFocusAnchorRect())
            canvasView.invalidate()
        }

        fun applySafeWindowInsets(insets: WindowInsets?) {
            val resolved = resolveOverlaySafeInsetsRect(insets) ?: return
            safeInsets.set(
                resolved.left,
                max(dp(24f), resolved.top),
                resolved.right,
                max(dp(24f), resolved.bottom)
            )
        }

        fun ensureBlur() {
            if (blurStarted || !isCurrent() || bitmap.isRecycled) return
            blurStarted = true
            session.launch("景深虚化") {
                val blurred = tracker.sourceLease.useIfAlive { bmp ->
                    withContext(Dispatchers.Default) { ScreenAssistantBlur.createSpotlightBackdrop(bmp) }
                } ?: return@launch
                if (isCurrent()) {
                    blurredBackdropBitmap = blurred
                    if (uiReady && presentation.focusState != FocusState.IDLE) canvasView.invalidate()
                } else {
                    tracker.recycleDetachedBitmap(blurred)
                }
            }
        }

        fun ensureInpaint() {
            if (!isCurrent()) return
            val active = presentation.translateModeBlocks()
            if (active.none { ScreenTextSelectionPolicy.shouldRenderTranslatedOverlay(it.text, it.translatedText) }) return
            inpaintJob?.cancel()
            inpaintJob = opWork.launch(
                "背景修复", presentation.begin(Work.INPAINT),
                produce = {
                    tracker.sourceLease.useIfAlive { bmp ->
                        withContext(Dispatchers.Default) { ScreenTextInpainter.createInpaintedScreenBitmap(bmp, active) }
                    }
                }
            ) { next ->
                val prev = inpaintedBitmap; inpaintedBitmap = next; canvasView.invalidate()
                tracker.swapInpaintedBitmap(canvasView, prev)
            }
        }

        fun runTranslation(force: Boolean = false) {
            if (!isCurrent() || (presentation.translating && !force)) return
            presentation.switchMode(ScreenAssistantMode.TRANSLATE_INPLACE)
            if (!presentation.ocrDone) {
                presentation.translateStatusText = "正在等待文字识别完成…"
                refreshAll()
                return
            }
            if (presentation.blocks.isEmpty()) {
                presentation.translateStatusText = presentation.missingTranslationInputStatus()
                refreshAll()
                return
            }
            if (!force &&
                presentation.translatedBlocks.isNotEmpty() &&
                presentation.translatedBlocks.all { !it.translatedText.isNullOrBlank() }
            ) {
                presentation.translateStatusText = "原位翻译完成 · 点文字块对照原文"
                if (inpaintedBitmap == null) ensureInpaint()
                refreshAll()
                return
            }
            val curCfg = cfg()
            val acked = ScreenTranslateNetworkDisclosure.hasAcknowledgedOnlineNotice(context)
            if (ScreenTranslateNetworkDisclosure.requiresFirstTimeConsent(curCfg, acked)) {
                if (force) {
                    presentation.begin(Work.TRANSLATION)
                    inpaintJob?.cancel()
                    translationJob?.cancel()
                    translationJob = null
                    presentation.translating = false
                }
                val notice = ScreenTranslateNetworkDisclosure.buildFirstTimeOnlineNotice(curCfg).orEmpty()
                presentation.translateStatusText = "请先确认首次在线翻译隐私提示"
                refreshAll()
                val host = rootContainer ?: return
                dismissConsentOverlay()
                val dialogView = buildOnlineTranslateConsentView(
                    context = context,
                    dp = ::dp,
                    noticeText = notice,
                    initialInsets = Rect(safeInsets),
                    onConfirm = {
                        if (!isCurrent()) return@buildOnlineTranslateConsentView
                        ScreenTranslateNetworkDisclosure.markOnlineNoticeAcknowledged(context)
                        dismissConsentOverlay()
                        runTranslation(force)
                    },
                    onCancel = {
                        if (!isCurrent()) return@buildOnlineTranslateConsentView
                        dismissConsentOverlay()
                        presentation.translateStatusText = "已取消联网翻译（可在设置切换离线词库）"
                        refreshAll()
                    }
                )
                consentOverlayView = dialogView
                host.addView(
                    dialogView,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                dialogView.requestApplyInsets()
                return
            }
            val op = presentation.begin(Work.TRANSLATION)
            inpaintJob?.cancel()
            val prevInpainted = inpaintedBitmap; inpaintedBitmap = null
            tracker.swapInpaintedBitmap(if (uiReady) canvasView else null, prevInpainted)
            presentation.translating = true
            presentation.translateStatusText = "正在使用 ${curCfg.translateEngine.label} 翻译…"
            refreshAll()
            translationJob?.cancel()
            val clustered = ScreenTextSelectionPolicy.clusterParagraphBlocks(presentation.blocks)
            translationJob = opWork.launch(
                "翻译",
                op,
                produce = { ScreenTranslateEngineImpl.translateBlocks(context, clustered, curCfg) }
            ) { res ->
                presentation.translating = false
                res.onSuccess { output ->
                    presentation.translatedBlocks = output.blocks
                    presentation.translateStatusText = output.partialWarning
                        ?: "${curCfg.translateEngine.label} 完成 · 按住看原文"
                    ensureInpaint()
                }.onFailure { err ->
                    val m = err.localizedMessage?.trim()?.take(38).orEmpty()
                    presentation.translateStatusText = if (m.isNotBlank()) "翻译未完成（$m）" else "翻译暂不可用，可切换引擎"
                }
                refreshAll()
            }
        }

        fun handleBack(): Boolean {
            if (!isCurrent()) return false
            when {
                dismissConsentOverlay() -> {
                    presentation.translateStatusText = "已取消联网翻译（可在设置切换离线词库）"
                    refreshAll()
                    return true
                }
                hud.dismissMoreMenu() -> {
                    refreshAll()
                    return true
                }
                presentation.showPlainTextLayer -> presentation.showPlainTextLayer = false
                presentation.showTokenTuner -> presentation.showTokenTuner = false
                presentation.previewingActiveSubImage -> presentation.previewingActiveSubImage = false
                presentation.adjustingSubImageCrop -> presentation.adjustingSubImageCrop = false
                presentation.focusState == FocusState.TEXT_SELECTED ||
                    presentation.focusState == FocusState.IMAGE_SELECTED -> presentation.clearFocus()
                presentation.showSubImageGallery -> presentation.showSubImageGallery = false
                presentation.focusState == FocusState.TRANSLATE && !isCroppedRegion ->
                    presentation.switchMode(ScreenAssistantMode.TEXT_SELECT)
                else -> {
                    dismiss()
                    return true
                }
            }
            refreshAll()
            return true
        }

        hud = ScreenAssistantHudController(
            context = context,
            bitmap = bitmap,
            isCroppedRegion = isCroppedRegion,
            canCropRegion = onSwitchToRegionCrop != null,
            presentation = presentation,
            imageActions = imageActions,
            isCurrent = ::isCurrent,
            effectiveConfig = ::cfg,
            extractedSubImagesProvider = { extractedSubImages },
            onSwitchMode = {
                presentation.switchMode(it)
                refreshAll()
            },
            onRunTranslate = { runTranslation(false) },
            onRetranslate = { runTranslation(true) },
            onCycleTranslateEngine = {
                val all = ScreenTranslateEngine.values()
                all[(all.indexOf(cfg().translateEngine) + 1) % all.size].also {
                    configOverride = cfg().copy(translateEngine = it)
                }
            },
            onSaveOfflineLexicon = {
                val pairs = presentation.translateModeBlocks().mapNotNull { b ->
                    b.translatedText?.takeIf { it.isNotBlank() && it != b.text }?.let { b.text to it }
                }
                session.launch("保存词库") {
                    val saved = ScreenAssistantAttachmentManager.cacheTranslationPairsOffline(context, pairs)
                    if (!isCurrent()) return@launch
                    if (saved != null) {
                        repository.updateAdvancedConfig {
                            it.copy(
                                screenAssistantConfig = it.screenAssistantConfig.copy(
                                    activeLexiconId = saved.id,
                                    activeLexiconName = saved.name
                                )
                            )
                        }
                        hud.showBanner("✓ 已缓存 ${pairs.size} 条到离线词库")
                    } else {
                        hud.showBanner("暂无新译文可缓存")
                    }
                }
            },
            onRequestCrop = {
                val copy = copyForTransfer(bitmap) ?: return@ScreenAssistantHudController
                val opener = onSwitchToRegionCrop ?: run {
                    copy.recycle()
                    return@ScreenAssistantHudController
                }
                val frameSnap = ScreenAssistantFrameSnapshot(initialSnapshot, snapshotDeferred, snapshotCrop)
                activeSnapshotDeferred = null
                dismiss()
                try {
                    opener(copy, frameSnap)
                } catch (f: Throwable) {
                    frameSnap.enriched?.cancel()
                    copy.recycle()
                    if (f is Error && f !is OutOfMemoryError) throw f
                    com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.warn(
                        com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OCR,
                        "SA_CROP_OPEN_FAIL",
                        "${f.javaClass.simpleName}: ${f.message.orEmpty().take(120)}"
                    )
                    Toast.makeText(context, "无法打开框选，请重试", Toast.LENGTH_SHORT).show()
                }
            },
            onRerunOcr = { triggerOcr?.invoke() },
            onRerunSubImages = {
                triggerSubImages?.invoke(true)
            },
            onOpenOcrSettings = {
                val view = rootContainer
                if (AppAndIntentLauncher.launchMainSettings(context, "SCREEN_ASSISTANT")) {
                    if (view != null) {
                        view.post { if (isCurrent()) dismiss() }
                    } else if (isCurrent()) {
                        dismiss()
                    }
                }
            },
            onCopyText = { text -> toastClipboardResult(context, text, hud::showBanner) },
            onShareText = { text -> shareTextOut(context, text, hud::showBanner, ::dismiss) },
            onSearchQuery = { q ->
                val url = repository.state.value.appearanceConfig.searchEngineUrl
                dismiss()
                AppAndIntentLauncher.launchSearch(context, url, q)
            },
            onRecognizeSubImage = { subBmp ->
                val copy = copyForTransfer(subBmp)
                if (copy != null && !show(copy, AccessibilityScreenSnapshot(emptyList(), emptyList()), ScreenAssistantMode.TEXT_SELECT, true)) {
                    if (!copy.isRecycled) copy.recycle()
                    Toast.makeText(context, "未能打开识屏窗口，请重试", Toast.LENGTH_SHORT).show()
                }
            },
            onPauseToBrowse = if (!isCroppedRegion && onPauseToBrowseUnderlying != null) {
                { onPauseToBrowseUnderlying.invoke(presentation.mode) }
            } else null,
            onBackAction = { handleBack() },
            onRefreshAll = ::refreshAll,
            onInvalidateCanvas = { canvasView.invalidate() },
            onFabPositionSaved = { fx, fy ->
                configOverride = cfg().copy(fabXFraction = fx, fabYFraction = fy)
                session.launch("保存悬浮球位置") {
                    repository.updateAdvancedConfig {
                        it.copy(
                            screenAssistantConfig = it.screenAssistantConfig.copy(
                                fabXFraction = fx,
                                fabYFraction = fy
                            )
                        )
                    }
                }
            },
            onDismiss = ::dismiss
        )

        canvasView = ScreenAssistantCanvasView(
            context = context,
            bitmap = bitmap,
            isCroppedRegion = isCroppedRegion,
            presentation = presentation,
            geometry = geometry,
            isCurrent = ::isCurrent,
            inpaintedBitmapProvider = { inpaintedBitmap },
            blurredBitmapProvider = { blurredBackdropBitmap },
            extractedSubImagesProvider = { extractedSubImages },
            safeInsetsProvider = { Rect(safeInsets) },
            topBarBottomProvider = { safeInsets.top + dp(52f) },
            onHideFloatingBar = {},
            onStateUpdated = {
                hud.rebuildTokenChips()
                refreshAll()
            },
            onSubImageAdjusted = { candId, nl, nt, nr, nb ->
                if (isCurrent() && !bitmap.isRecycled) {
                    val target = com.example.globalminusone.service.screenassistant.ScreenAssistantSubImageCropPolicy.resolve(
                        extractedSubImages.map { it.candidate }, candId, nl, nt, nr, nb, bitmap.width, bitmap.height
                    ) ?: return@ScreenAssistantCanvasView
                    val cl = target.left; val ct = target.top; val cr = target.right; val cb = target.bottom
                    runCatching { Bitmap.createBitmap(bitmap, cl, ct, cr - cl, cb - ct) }.getOrNull()?.let { crop ->
                        val prev = extractedSubImages[target.index]
                        val updated = prev.copy(
                            candidate = prev.candidate.copy(
                                leftPx = cl, topPx = ct, rightPx = cr, bottomPx = cb,
                                sourceTag = "画面提图 · 已按框裁切"
                            ),
                            bitmap = crop, rawEncodedBytes = null, rawExtension = "png",
                            rawMimeType = "image/png", isUnderlyingOriginal = false
                        )
                        val nextSubs = extractedSubImages.toMutableList().apply { set(target.index, updated) }
                        extractedSubImages = nextSubs
                        tracker.replaceSubImages(nextSubs)
                        presentation.selectSubImage(target.index)
                        presentation.adjustingSubImageCrop = true
                        refreshAll()
                        hud.showBanner("✓ 已按选框重新裁切 (${cr - cl}×${cb - ct})")
                    }
                }
            },
            onScrollUnderlying = if (!isCroppedRegion && onScrollUnderlying != null) {
                { sx, sy, ex, ey -> onScrollUnderlying.invoke(presentation.mode, sx, sy, ex, ey) }
            } else null,
            onCanvasTouchActiveChanged = { active -> hud.setCanvasDragging(active) },
            onSnapSubImageAtRegion = { points ->
                if (isCurrent() && !bitmap.isRecycled && points.isNotEmpty() && bitmap.width >= 16 && bitmap.height >= 16) {
                    session.launch("圈选吸附") {
                        val bw = bitmap.width
                        val bh = bitmap.height
                        if (cachedSnapMidPx == null) {
                            val sample = withContext(Dispatchers.Default) { tracker.sampleSourceMidPixels() }
                            if (sample != null) {
                                cachedSnapMidPx = sample.pixels
                                cachedSnapMidW = sample.width
                                cachedSnapMidH = sample.height
                            }
                        }
                        if (!isCurrent() || bitmap.isRecycled) return@launch
                        val snapped = withContext(Dispatchers.Default) {
                            ScreenImageExtractor.snapObject(
                                w = bw,
                                h = bh,
                                points = points,
                                mediaNodes = latestScreenSnapshot.mediaNodes,
                                textNodes = presentation.blocks.ifEmpty { latestScreenSnapshot.textNodes },
                                screenMid = cachedSnapMidPx,
                                midW = cachedSnapMidW,
                                midH = cachedSnapMidH
                            )
                        }
                        if (!isCurrent() || bitmap.isRecycled) return@launch
                        if (snapped == null) {
                            if (points.size >= 3) hud.showBanner("未检测到可吸附目标")
                            refreshAll()
                        } else {
                            val hitIdx = extractedSubImages.indexOfFirst {
                                it.candidate.leftPx >= 0 && ScreenAssistantPolicy.computeIoU(it.candidate, snapped) >= 0.72f
                            }
                            if (hitIdx >= 0) {
                                presentation.selectSubImage(hitIdx)
                                refreshAll()
                            } else {
                                val cl = snapped.leftPx.coerceIn(0, bw - 2)
                                val ct = snapped.topPx.coerceIn(0, bh - 2)
                                val cr = snapped.rightPx.coerceIn(cl + 2, bw)
                                val cb = snapped.bottomPx.coerceIn(ct + 2, bh)
                                val cbmp = runCatching { Bitmap.createBitmap(bitmap, cl, ct, cr - cl, cb - ct) }.getOrNull()
                                if (cbmp != null) {
                                    val updated = extractedSubImages + SubImageResult(
                                        snapped.copy(leftPx = cl, topPx = ct, rightPx = cr, bottomPx = cb),
                                        cbmp
                                    )
                                    extractedSubImages = updated
                                    tracker.replaceSubImages(updated)
                                    presentation.selectSubImage(updated.lastIndex)
                                    refreshAll()
                                    hud.showBanner("✓ 已识别图片 (${cr - cl}×${cb - ct})")
                                }
                            }
                        }
                    }
                }
            }
        )

        if (Build.VERSION.SDK_INT >= 30) {
            runCatching { applySafeWindowInsets(windowManager.currentWindowMetrics.windowInsets) }
        }

        val container = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (!isCurrent()) return false
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handleBack()
                    return true
                }
                return dispatchWithCallFallbackGuard(Build.VERSION.SDK_INT, event.keyCode, event.action) {
                    super.dispatchKeyEvent(event)
                }
            }
        }.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            val match = FrameLayout.LayoutParams.MATCH_PARENT
            val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
            addView(canvasView, FrameLayout.LayoutParams(match, match))
            addView(hud.plainTextCard, FrameLayout.LayoutParams(match, match))
            addView(hud.statusPill, FrameLayout.LayoutParams(wrap, wrap))
            addView(hud.feedbackBanner, FrameLayout.LayoutParams(wrap, wrap))
            addView(hud.contextualCapsuleHost, FrameLayout.LayoutParams(wrap, wrap))
            addView(hud.bottomDockHost, FrameLayout.LayoutParams(match, wrap))
            addView(hud.fabMenuCard, FrameLayout.LayoutParams(wrap, wrap))
            addView(hud.fabButton, FrameLayout.LayoutParams(dp(48f), dp(48f)))
            setOnApplyWindowInsetsListener { _, insets ->
                if (!isCurrent()) return@setOnApplyWindowInsetsListener insets
                applySafeWindowInsets(insets)
                hud.applySafeInsets(safeInsets)
                refreshAll()
                insets
            }
        }
        hud.applySafeInsets(safeInsets)
        uiReady = true

        val dm = context.resources.displayMetrics
        val winW = if (Build.VERSION.SDK_INT >= 30) windowManager.currentWindowMetrics.bounds.width() else dm.widthPixels
        val winH = if (Build.VERSION.SDK_INT >= 30) windowManager.currentWindowMetrics.bounds.height() else dm.heightPixels
        val params = WindowManager.LayoutParams(
            winW,
            winH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        reportFailure = { label, failure ->
            if (isCurrent()) {
                com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.warn(
                    com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OCR,
                    "SA_TASK_FAIL",
                    "$label: ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
                )
                val detail = failure.message?.trim()?.take(48)?.ifBlank { null }
                when (label) {
                    "识别" -> {
                        presentation.ocrDone = true
                        presentation.ocrStatusText = detail?.let { "识别未完成：$it" } ?: "识别未完成，可点设置检查引擎"
                        if (!presentation.subImagesDone && extractionJob == null) {
                            triggerSubImages?.invoke(false)
                        }
                    }
                    "翻译" -> {
                        presentation.translating = false
                        presentation.translateStatusText = detail?.let { "翻译未完成：$it" } ?: "翻译暂不可用，可切换引擎"
                    }
                    "提图" -> {
                        presentation.subImagesDone = true
                        presentation.subImageFailure = "提图未完成"
                        if (!presentation.ocrDone && recognitionJob == null) {
                            triggerOcr?.invoke()
                        }
                    }
                    else -> hud.showBanner(detail?.let { "${label}失败：$it" } ?: "${label}失败，请重试")
                }
                refreshAll()
            }
        }
        if (!isCurrent()) { dismiss(); return }
        val addErr = runCatching { windowManager.addView(container, params) }.exceptionOrNull()
        if (addErr != null) {
            AppRuntimeLogStore.error(RuntimeLogCategory.OVERLAY, "SA_ADD_VIEW", addErr.message ?: addErr.javaClass.simpleName)
            dismiss(); return
        }
        rootContainer = container
        container.requestApplyInsets(); container.requestFocus()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val cb = OnBackInvokedCallback { handleBack() }
                container.findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
                backCallback = cb
            }
        }
        refreshAll()

        var latestSnapshot = snapshot
        suspend fun awaitEnrichedSnapshot(maxWaitMs: Long): AccessibilityScreenSnapshot {
            val d = snapshotDeferred ?: return latestSnapshot
            val awaited = try {
                withTimeoutOrNull(maxWaitMs) { d.await() }
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
                null
            }
            if (awaited != null) {
                latestSnapshot = ScreenCaptureHub.projectSnapshotToCrop(awaited, snapshotCrop)
                latestScreenSnapshot = latestSnapshot
            }
            return latestSnapshot
        }

        var pendingRerunBanner = false
        triggerSubImages = extract@{ retry ->
            if (!isCurrent()) return@extract
            if (!cfg().extractSubImagesEnabled) {
                presentation.subImagesDone = true
                refreshAll()
                return@extract
            }
            if (!retry && (extractionJob?.isActive == true || presentation.subImagesDone)) return@extract
            if (retry) {
                extractionJob?.cancel()
                extractionJob = null
                pendingRerunBanner = true
                hud.showBanner("正在重新识别与提图…", 1800L)
            }
            val op = presentation.begin(Work.EXTRACTION)
            val allowLsposed = cfg().lsposedViewCaptureEnabled
            refreshAll()
            extractionJob = opWork.launch(
                "提图",
                op,
                produce = {
                    tracker.sourceLease.useIfAlive { bmp ->
                        ScreenImageExtractor.extractSubImages(
                            bitmap = bmp, snapshot = snapshot, context = context,
                            allowLsposedViewCapture = allowLsposed,
                            scope = if (isCroppedRegion) ScreenImageScope.SELECTED_REGION else ScreenImageScope.FULL_SCREEN,
                            snapshotDeferred = snapshotDeferred, snapshotCrop = snapshotCrop
                        ) { prelim ->
                            withContext(Dispatchers.Main) {
                                if (isCurrent() && presentation.accepts(op) && !presentation.subImagesDone &&
                                    extractedSubImages.isEmpty() && prelim.isNotEmpty()
                                ) {
                                    extractedSubImages = prelim; tracker.replaceSubImages(prelim); refreshAll()
                                }
                            }
                        }
                    } ?: ScreenImageExtractionResult(emptyList(), "")
                }
            ) { result ->
                val selId = extractedSubImages.getOrNull(presentation.activeSubImageIndex)?.candidate?.id
                val subs = result.images
                val origCount = subs.count { it.isUnderlyingOriginal }
                extractedSubImages = subs; tracker.replaceSubImages(subs)
                presentation.originalSourceNote = result.originalSourceNote
                presentation.subImagesDone = true
                val hitIdx = subs.indexOfFirst { it.candidate.id == selId }
                val nextIdx = when {
                    hitIdx >= 0 -> hitIdx
                    isCroppedRegion && initialMode == ScreenAssistantMode.SUB_IMAGES && subs.size == 1 -> 0
                    else -> presentation.activeSubImageIndex
                }
                if (nextIdx >= 0 && presentation.selectionSpans.isEmpty()) presentation.selectSubImage(nextIdx)
                refreshAll()
                if (pendingRerunBanner) {
                    pendingRerunBanner = false
                    hud.showBanner("提图完成：${subs.size}张（${result.originalSourceNote}）", 3200L)
                } else if (subs.isNotEmpty() || initialMode == ScreenAssistantMode.SUB_IMAGES) {
                    val summary = if (origCount > 0) {
                        "提图完成：单层无角标 ${origCount} 张 / 共 ${subs.size} 张"
                    } else {
                        "已提图 ${subs.size} 张（${result.originalSourceNote}）"
                    }
                    hud.showBanner(summary, 2600L)
                }
                if (!presentation.ocrDone && recognitionJob == null) {
                    triggerOcr?.invoke()
                }
            }
        }

        val startOcr: () -> Unit = ocr@{
            if (!isCurrent()) return@ocr
            val op = presentation.begin(Work.RECOGNITION)
            recognitionJob?.cancel(); translationJob?.cancel(); inpaintJob?.cancel()
            val prevInpaint = inpaintedBitmap; inpaintedBitmap = null
            tracker.swapInpaintedBitmap(if (uiReady) canvasView else null, prevInpaint)
            if (latestSnapshot.textNodes.isNotEmpty() && presentation.blocks.isEmpty()) {
                presentation.acceptBlocks(ScreenTextSelectionPolicy.inReadingOrder(latestSnapshot.textNodes))
                presentation.ocrStatusText = "正在补全画面文字与图片…"
                hud.rebuildTokenChips()
                canvasView.invalidate()
            }
            refreshAll()
            val curCfg = cfg()
            val allowRoot = repository.state.value.advancedConfig.rootModeEnabled || curCfg.usePrivilegedCapture
            recognitionJob = opWork.launch(
                "识别",
                op,
                produce = {
                    val snap = awaitEnrichedSnapshot(if (curCfg.ocrEngine == ScreenOcrEngine.ACCESSIBILITY_TREE) 1200L else 320L)
                    if (snap.textNodes.isNotEmpty() && curCfg.ocrEngine != ScreenOcrEngine.ACCESSIBILITY_TREE) {
                        val quick = ScreenTextSelectionPolicy.inReadingOrder(snap.textNodes)
                        withContext(Dispatchers.Main) {
                            if (isCurrent() && presentation.accepts(op) && !presentation.ocrDone) {
                                presentation.acceptBlocks(quick)
                                hud.rebuildTokenChips()
                                canvasView.invalidate()
                                refreshAll()
                            }
                        }
                    }
                    tracker.sourceLease.useIfAlive { bmp ->
                        ScreenOcrCoordinator.recognizeTextBlocks(context, bmp, snap, curCfg, allowRoot) {
                            if (snapshotDeferred?.isCompleted == true) awaitEnrichedSnapshot(150L) else latestSnapshot
                        }
                    } ?: OcrRecognitionResult(emptyList(), "已释放", "")
                }
            ) { res ->
                if (res.blocks.isNotEmpty() || res.note.isBlank() || presentation.blocks.isEmpty()) {
                    presentation.acceptBlocks(res.blocks)
                }
                presentation.lastOcrNote = res.note
                presentation.lastOcrEngineUsed = res.engineUsed
                presentation.ocrDone = true
                presentation.ocrStatusText = res.note
                hud.rebuildTokenChips()
                refreshAll()
                if (presentation.mode == ScreenAssistantMode.TRANSLATE_INPLACE) runTranslation(false)
                if (!presentation.subImagesDone && extractionJob == null) {
                    triggerSubImages?.invoke(false)
                }
            }
        }
        triggerOcr = startOcr

        ensureBlur()
        if (initialMode == ScreenAssistantMode.SUB_IMAGES) {
            triggerSubImages(false)
        } else {
            startOcr()
            triggerSubImages(false)
        }
    }

    private fun copyForTransfer(bitmap: Bitmap): Bitmap? = try {
        bitmap.copy(Bitmap.Config.ARGB_8888, false).also {
            if (it == null) Toast.makeText(context, "内存不足，无法处理图片", Toast.LENGTH_SHORT).show()
        }
    } catch (f: Throwable) {
        if (f is Error && f !is OutOfMemoryError) throw f
        com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.warn(
            com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OCR,
            "SA_BMP_COPY_FAIL",
            "${f.javaClass.simpleName}: ${f.message.orEmpty().take(120)}"
        )
        Toast.makeText(context, "无法处理图片，请重新截取", Toast.LENGTH_SHORT).show()
        null
    }

    fun dismiss() {
        activeSnapshotDeferred?.cancel()
        activeSnapshotDeferred = null
        activeSession?.close()
        activeSession = null
        val view = rootContainer
        rootContainer = null
        if (view != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                backCallback?.let { runCatching { view.findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(it) } }
            }
            backCallback = null
            runCatching { windowManager.removeView(view) }
        }
        val blurred = blurredBackdropBitmap; val inpainted = inpaintedBitmap; val tracker = bitmapTracker
        bitmapTracker = null; extractedSubImages = emptyList(); blurredBackdropBitmap = null
        inpaintedBitmap = null; sourceBitmap = null
        tracker?.retireAllAfterViewRemoved(blurred, inpainted)
        latestScreenSnapshot = AccessibilityScreenSnapshot(emptyList(), emptyList())
    }

    companion object {
        private const val TAG = "ScreenAssistantOverlay"

        internal fun resolveOverlaySafeInsetsRect(insets: WindowInsets?): Rect? {
            if (insets == null) return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val ins = insets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or
                        WindowInsets.Type.displayCutout() or
                        WindowInsets.Type.mandatorySystemGestures()
                )
                return Rect(ins.left, ins.top, ins.right, ins.bottom)
            }
            @Suppress("DEPRECATION")
            var left = insets.systemWindowInsetLeft
            @Suppress("DEPRECATION")
            var top = insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            var right = insets.systemWindowInsetRight
            @Suppress("DEPRECATION")
            var bottom = insets.systemWindowInsetBottom
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                insets.displayCutout?.let { cutout ->
                    left = max(left, cutout.safeInsetLeft)
                    top = max(top, cutout.safeInsetTop)
                    right = max(right, cutout.safeInsetRight)
                    bottom = max(bottom, cutout.safeInsetBottom)
                }
            }
            return Rect(left, top, right, bottom)
        }

        internal fun shouldStackConsentButtonsVertically(fontScale: Float, screenWidthDp: Float): Boolean {
            val safeScale = if (fontScale.isFinite()) fontScale else 1f
            val safeWidth = if (screenWidthDp.isFinite() && screenWidthDp > 0f) screenWidthDp else 411f
            return safeScale >= 1.35f || safeWidth < 360f
        }

        internal fun buildOnlineTranslateConsentView(
            context: Context,
            dp: (Float) -> Int,
            noticeText: String,
            initialInsets: Rect = Rect(),
            onConfirm: () -> Unit,
            onCancel: () -> Unit
        ): View {
            val scrim = FrameLayout(context).apply {
                setBackgroundColor(Color.argb(176, 8, 12, 20))
                isClickable = true
                isFocusable = true
                setPadding(initialInsets.left, initialInsets.top, initialInsets.right, initialInsets.bottom)
                setOnApplyWindowInsetsListener { view, insets ->
                    resolveOverlaySafeInsetsRect(insets)?.let { bars ->
                        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    }
                    insets
                }
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20f), dp(18f), dp(20f), dp(16f))
                background = GradientDrawable().apply {
                    setColor(Color.rgb(28, 32, 40))
                    cornerRadius = dp(18f).toFloat()
                    setStroke(dp(1f), Color.argb(46, 255, 255, 255))
                }
            }
            val title = TextView(context).apply {
                text = "在线屏幕翻译隐私提示"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                paint.isFakeBoldText = true
            }
            val body = TextView(context).apply {
                text = noticeText
                setTextColor(Color.argb(230, 232, 238, 246))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setLineSpacing(dp(3f).toFloat(), 1.0f)
                setPadding(0, dp(10f), 0, dp(16f))
            }
            val buttonRow = buildConsentActionRow(context, dp, onConfirm, onCancel)
            card.addView(title)
            card.addView(body)
            card.addView(buttonRow)
            val scrollContainer = ScrollView(context).apply {
                isFillViewport = false
                isVerticalScrollBarEnabled = true
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            }
            scrollContainer.addView(
                card,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
            scrim.addView(
                scrollContainer,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                ).apply {
                    val horizontal = dp(24f)
                    setMargins(horizontal, dp(20f), horizontal, dp(20f))
                }
            )
            return scrim
        }

        private fun buildConsentActionRow(
            context: Context,
            dp: (Float) -> Int,
            onConfirm: () -> Unit,
            onCancel: () -> Unit
        ): LinearLayout {
            val dm = context.resources.displayMetrics
            val screenWidthDp = if (dm.density > 0f) dm.widthPixels / dm.density else 411f
            val stackButtons = shouldStackConsentButtonsVertically(
                fontScale = context.resources.configuration.fontScale,
                screenWidthDp = screenWidthDp
            )
            val buttonRow = LinearLayout(context).apply {
                orientation = if (stackButtons) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                gravity = if (stackButtons) Gravity.FILL_HORIZONTAL else (Gravity.END or Gravity.CENTER_VERTICAL)
            }
            val cancelBtn = TextView(context).apply {
                text = "暂不联网"
                setTextColor(Color.argb(220, 200, 210, 224))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(dp(14f), dp(9f), dp(14f), dp(9f))
                setOnClickListener { onCancel() }
            }
            val confirmBtn = TextView(context).apply {
                text = "同意并继续翻译"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                paint.isFakeBoldText = true
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(dp(16f), dp(9f), dp(16f), dp(9f))
                background = GradientDrawable().apply {
                    setColor(Color.rgb(42, 122, 255))
                    cornerRadius = dp(12f).toFloat()
                }
                setOnClickListener { onConfirm() }
            }
            if (stackButtons) {
                buttonRow.addView(
                    confirmBtn,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
                buttonRow.addView(
                    cancelBtn,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8f) }
                )
            } else {
                buttonRow.addView(
                    cancelBtn,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
                buttonRow.addView(
                    confirmBtn,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(10f) }
                )
            }
            return buttonRow
        }

        private fun toastClipboardResult(context: Context, text: String, onFeedback: (String) -> Unit) {
            runCatching {
                val cm = checkNotNull(context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager) {
                    "剪贴板服务不可用"
                }
                cm.setPrimaryClip(ClipData.newPlainText("ScreenAssistantText", text))
                "✓ 已复制 ${text.length} 字".also {
                    onFeedback(it)
                    Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                }
            }.onFailure { err ->
                "复制失败：${err.localizedMessage ?: "无权限"}".also {
                    onFeedback(it)
                    Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                }
            }
        }

        private fun shareTextOut(context: Context, text: String, onFeedback: (String) -> Unit, onDone: () -> Unit) {
            if (text.isBlank()) { onFeedback("暂无可分享文字"); return }
            runCatching {
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                context.startActivity(
                    Intent.createChooser(sendIntent, "分享识别文字").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onSuccess {
                onDone()
            }.onFailure { err ->
                "无法打开系统分享：${err.localizedMessage ?: "未知错误"}".also {
                    onFeedback(it)
                    Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
