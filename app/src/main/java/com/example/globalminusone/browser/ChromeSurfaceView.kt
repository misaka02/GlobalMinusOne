package com.example.globalminusone.browser

import android.content.ComponentName
import android.content.Context
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Dual-engine embedded application output host:
 * - [EmbeddedRenderSurfaceMode.SURFACE_VIEW]: Zero-copy hardware [SurfaceView] fed directly into
 *   the remote `VirtualDisplay` (lower GPU overhead & frame latency on high-refresh displays).
 * - [EmbeddedRenderSurfaceMode.TEXTURE_VIEW]: In-hierarchy [TextureView] compatibility path
 *   supporting arbitrary matrix transforms; automatically engaged whenever content zoom > 100%.
 */
class ChromeSurfaceView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    FrameLayout(context, attrs) {
    enum class Backend { PUBLIC, SHIZUKU, ROOT }
    fun interface StatusListener { fun onStatus(status: String) }
    fun interface ConnectionListener { fun onConnectionChanged(connected: Boolean) }
    fun interface RootAuthorizer { fun requestAuthorization(done: Consumer<Boolean>) }

    private data class AcquiredOutputSurface(
        val surface: Surface,
        val previousOwned: Surface?
    )

    private val main = Handler(Looper.getMainLooper())
    private var statusListener: StatusListener? = null
    private var connectionListener: ConnectionListener? = null
    private var rootAuthorizer: RootAuthorizer? = null
    private var hostInputListener: Consumer<Boolean>? = null
    private var hostInputAllowed = true
    private var modeActive = true
    private val presentation = EmbeddedPresentationState()
    private var attachingRevision = -1L
    private var released = false
    private var authorizationListener: Consumer<Boolean>? = null
    private var awaitingAuthorization = false
    @Volatile private var generation = 0L
    private var requestedUrl = "about:blank"
    private var requestedPackage = "com.android.chrome"
    private var requestedComponent: ComponentName? = null
    private var binderDeath: IBinder.DeathRecipient? = null
    private var client: ChromeBridge.Client? = null
    private var opened = false
    private var opening = false
    private var io: ExecutorService? = null
    private var displayWidth = 0
    private var displayHeight = 0
    private var displayDensityDpi = 0
    private var appViewport: EmbeddedAppViewportPolicy.Viewport? = null
    private var contentReflowEnabled = false
    private val resizeQueue = EmbeddedViewportResizeQueue()
    private var canvasSizeListener: (() -> Unit)? = null
    private val resizeDrain = Runnable { drainViewportResize() }
    private var projectionHostWidth = 0
    private var projectionHostHeight = 0
    private var status = "未启动Chrome容器"
    private var externalOverlayNotice: String? = null
    private var resizeFailureNotice: String? = null
    private val statusInFlight = AtomicBoolean(false)

    private var renderConfig = EmbeddedWindowRenderConfig()
    private var activeSurfaceMode = EmbeddedWindowRenderConfig.DEFAULT_SURFACE_MODE
    private var textureChild: TextureView? = null
    private var surfaceChild: SurfaceView? = null
    private var lastFixedSurfaceWidth = 0
    private var lastFixedSurfaceHeight = 0
    private val textureTracker = EmbeddedSurfaceTextureTracker<SurfaceTexture>()
    private val surfaceTracker = EmbeddedSurfaceTextureTracker<Surface>()
    private var currentOwnedOutputSurface: Surface? = null

    private val textureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
            if (activeSurfaceMode != EmbeddedRenderSurfaceMode.TEXTURE_VIEW) return
            if (!textureTracker.onAvailable(surface)) return
            onOutputTargetReady()
        }

        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
            if (activeSurfaceMode != EmbeddedRenderSurfaceMode.TEXTURE_VIEW) return
            if (!textureTracker.onSizeChanged(surface)) return
            onOutputTargetReady()
        }

        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
            textureTracker.onDestroyed(surface)
            if (activeSurfaceMode == EmbeddedRenderSurfaceMode.TEXTURE_VIEW) {
                loseOutput()
                releaseOwnedOutputSurface()
            }
            EmbeddedSerialCleanup.releaseBounded(io, { runCatchingCancellable { surface.release() } }, 1_500L)
            return false
        }

        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    }

    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            if (activeSurfaceMode != EmbeddedRenderSurfaceMode.SURFACE_VIEW) return
            val s = holder.surface ?: return
            if (!surfaceTracker.onAvailable(s)) return
            onOutputTargetReady()
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            if (activeSurfaceMode != EmbeddedRenderSurfaceMode.SURFACE_VIEW) return
            val s = holder.surface ?: return
            if (!surfaceTracker.onSizeChanged(s)) return
            onOutputTargetReady()
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            holder.surface?.let(surfaceTracker::onDestroyed)
            if (activeSurfaceMode == EmbeddedRenderSurfaceMode.SURFACE_VIEW) {
                loseOutput()
            }
        }
    }

    private val connector = EmbeddedBackendConnector(
        context = context,
        main = main,
        ui = ::ui,
        executor = ::executor,
        generationProvider = { generation },
        rootAuthorizerProvider = { rootAuthorizer },
        onStatus = ::updateStatus,
        onExternalAuthorization = ::externalAuthorization,
        onFail = ::fail,
        onSessionConnected = ::connected
    )

    private val touchDispatcher = EmbeddedSurfaceTouchDispatcher(
        ui = ::ui,
        executor = ::executor,
        generationProvider = { generation },
        presentation = presentation,
        leaseValid = connector::leaseValid,
        fail = ::fail,
        operationFailed = ::operationFailed,
        requestHostInput = ::hostInput,
        onCanvasScaleInvalidated = ::updateCanvasScale,
        parentProvider = { parent },
        onCancelInjectError = { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.EMBEDDED,
                "EMBEDDED_TOUCH_CANCEL_FAIL",
                "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
        }
    )

    private val heartbeat = object : Runnable {
        override fun run() {
            if (connector.selected == null || !presentation.shouldHeartbeat(opened, isShown && modeActive)) return
            refreshStatus()
            if (!presentation.suspended && !presentation.attached) attachOutputIfReady()
            main.postDelayed(this, heartbeatDelay())
        }
    }

    private fun onOutputTargetReady() {
        runCatchingCancellable { restoreRemoteBufferSize() }
        connectIfReady()
        openIfReady()
        attachOutputIfReady()
        fitCanvasToHost()
    }

    private fun resumeHeartbeat() {
        main.removeCallbacks(heartbeat)
        if (!released && presentation.shouldHeartbeat(opened, isShown && modeActive)) {
            refreshStatus()
            main.postDelayed(heartbeat, heartbeatDelay())
        }
    }

    private fun heartbeatDelay() = if (modeActive && !presentation.suspended && isShown) 5_000L else 30_000L

    private fun desiredSurfaceMode(): EmbeddedRenderSurfaceMode =
        renderConfig.effectiveSurfaceMode(touchDispatcher.contentViewport.zoom)

    internal fun effectiveRenderSurfaceMode(): EmbeddedRenderSurfaceMode = activeSurfaceMode

    internal fun setRenderConfig(config: EmbeddedWindowRenderConfig) = ui {
        if (released) return@ui
        val next = config.sanitized()
        val scaleChanged = abs(renderConfig.renderScale - next.renderScale) > 0.001f
        renderConfig = next
        syncRenderSurfaceHost()
        if (scaleChanged && requestedComponent != null) {
            appViewport = null
            if (opened) {
                resizeQueue.retry()
                requestViewportResize()
            }
        }
    }

    private fun syncRenderSurfaceHost() {
        if (released) return
        val desired = desiredSurfaceMode()
        val hadChild = textureChild != null || surfaceChild != null
        val hasChild = when (desired) {
            EmbeddedRenderSurfaceMode.SURFACE_VIEW -> surfaceChild != null
            EmbeddedRenderSurfaceMode.TEXTURE_VIEW -> textureChild != null
        }
        if (desired == activeSurfaceMode && hasChild) return
        if (opened) {
            loseOutput()
        } else if (hadChild) {
            // Invalidate any in-flight openIfReady() outputRevision so switching engines while
            // opening == true cannot falsely confirm the destroyed pre-switch surface on callback.
            presentation.outputLost()
            attachingRevision = -1
        }
        teardownRenderChildren()
        activeSurfaceMode = desired
        mountActiveRenderChild(desired)
        updatePresentationPlacement()
        updateCanvasScale()
    }

    private fun teardownRenderChildren() {
        textureChild?.let { child ->
            child.surfaceTextureListener = null
            child.surfaceTexture?.let(textureTracker::onDestroyed)
            removeView(child)
        }
        textureChild = null
        surfaceChild?.let { child ->
            child.holder.removeCallback(surfaceCallback)
            child.holder.surface?.let(surfaceTracker::onDestroyed)
            removeView(child)
        }
        surfaceChild = null
        lastFixedSurfaceWidth = 0
        lastFixedSurfaceHeight = 0
        releaseOwnedOutputSurface()
    }

    private fun applySurfaceHolderFixedSize(child: SurfaceView, w: Int, h: Int) {
        if (w < 1 || h < 1) return
        if (lastFixedSurfaceWidth == w && lastFixedSurfaceHeight == h) return
        lastFixedSurfaceWidth = w
        lastFixedSurfaceHeight = h
        runCatchingCancellable { child.holder.setFixedSize(w, h) }
    }

    private fun mountActiveRenderChild(mode: EmbeddedRenderSurfaceMode) {
        when (mode) {
            EmbeddedRenderSurfaceMode.SURFACE_VIEW -> {
                val child = SurfaceView(context).apply {
                    isClickable = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                    holder.addCallback(surfaceCallback)
                }
                surfaceChild = child
                addView(child, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
            }
            EmbeddedRenderSurfaceMode.TEXTURE_VIEW -> {
                val child = TextureView(context).apply {
                    isOpaque = false
                    isClickable = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                    surfaceTextureListener = textureListener
                }
                textureChild = child
                addView(child, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
        }
    }

    private fun isOutputSurfaceReady(): Boolean {
        if (released) return false
        return when (activeSurfaceMode) {
            EmbeddedRenderSurfaceMode.TEXTURE_VIEW -> textureTracker.current(textureChild?.surfaceTexture) != null
            EmbeddedRenderSurfaceMode.SURFACE_VIEW -> {
                val holderSurface = surfaceChild?.holder?.surface
                surfaceTracker.current(holderSurface)?.isValid == true
            }
        }
    }

    private fun acquireTransferSurface(w: Int, h: Int): AcquiredOutputSurface? {
        if (released || w < 1 || h < 1) return null
        return when (activeSurfaceMode) {
            EmbeddedRenderSurfaceMode.TEXTURE_VIEW -> {
                val st = textureTracker.acquire(textureChild?.surfaceTexture) ?: return null
                runCatchingCancellable { st.setDefaultBufferSize(w, h) }
                val fresh = runCatchingCancellable { Surface(st) }.getOrNull()?.takeIf { it.isValid } ?: return null
                val previous = currentOwnedOutputSurface
                currentOwnedOutputSurface = fresh
                AcquiredOutputSurface(surface = fresh, previousOwned = previous)
            }
            EmbeddedRenderSurfaceMode.SURFACE_VIEW -> {
                val child = surfaceChild ?: return null
                applySurfaceHolderFixedSize(child, w, h)
                // SurfaceView owns its holder.surface; never put it in currentOwnedOutputSurface or release it.
                val live = surfaceTracker.acquire(child.holder.surface)?.takeIf { it.isValid } ?: return null
                val previousOwned = currentOwnedOutputSurface
                currentOwnedOutputSurface = null
                AcquiredOutputSurface(surface = live, previousOwned = previousOwned)
            }
        }
    }

    private fun releaseOwnedOutputSurface() {
        val previous = currentOwnedOutputSurface
        currentOwnedOutputSurface = null
        if (previous != null) EmbeddedSerialCleanup.release(io) { runCatchingCancellable { previous.release() } }
    }

    fun hasOutput(): Boolean = opened && presentation.attached && !presentation.suspended && isOutputSurfaceReady()
    internal fun fullPhoneCanvasSize(): Pair<Int, Int>? = appViewport?.let { it.width to it.height }
    fun canvasSize(): Pair<Int, Int>? = if (displayWidth > 0 && displayHeight > 0) displayWidth to displayHeight else null
    internal fun hasExternalOverlayNotice(): Boolean = externalOverlayNotice != null
    private fun notifyOutputChanged() { statusListener?.onStatus(status) }

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        clipChildren = true
        clipToPadding = true
        syncRenderSurfaceHost()
    }

    fun setStatusListener(listener: StatusListener?) = ui { statusListener = listener; listener?.onStatus(status) }
    fun setConnectionListener(listener: ConnectionListener?) = ui {
        connectionListener = listener
        listener?.onConnectionChanged(opened)
    }

    private fun updateConnectionState(value: Boolean) {
        if (opened == value) return
        opened = value
        connectionListener?.onConnectionChanged(value)
    }

    fun setRootAuthorizer(authorizer: RootAuthorizer?) = ui { rootAuthorizer = authorizer }
    fun setHostInputListener(listener: Consumer<Boolean>?) = ui {
        hostInputListener = listener
        listener?.accept(effectiveHostInput())
    }

    private fun effectiveHostInput() = if (modeActive && !presentation.suspended && presentation.attached) hostInputAllowed else true

    /** A host visibility gate cannot be undone by a delayed Compose update. */
    fun setHostPresentationVisible(visible: Boolean) = ui {
        presentation.hostVisible = visible
        syncPresentationSuspension()
    }

    /** Panel-local suspension; never changes app/task identity or grant. */
    fun setPresentationSuspended(suspended: Boolean) = ui {
        presentation.panelSuspended = suspended
        syncPresentationSuspension()
    }

    private fun syncPresentationSuspension() {
        val suspended = presentation.requestedSuspension
        if (presentation.suspended == suspended) {
            if (!suspended) attachOutputIfReady()
            return
        }
        presentation.change(suspended)
        attachingRevision = -1
        notifyOutputChanged()
        updatePresentationPlacement()
        if (suspended) {
            resizeQueue.hostGestureActive = false
            touchDispatcher.setContentPanMode(false, client)
            touchDispatcher.cancelActiveGestureIfNeeded(client)
            clearFocus()
            windowToken?.let { token ->
                (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                    ?.hideSoftInputFromWindow(token, 0)
            }
            detachOutput()
        } else {
            refreshStatus()
            connectIfReady()
            openIfReady()
            attachOutputIfReady()
            fitCanvasToHost()
        }
        hostInputListener?.accept(effectiveHostInput())
        main.removeCallbacks(heartbeat)
        if (presentation.shouldHeartbeat(opened, isShown && modeActive)) main.postDelayed(heartbeat, heartbeatDelay())
    }

    private fun detachOutput() {
        val remote = client ?: return
        if (!opened) return
        val token = generation
        val revision = presentation.revision
        val oldLocalSurface = currentOwnedOutputSurface
        currentOwnedOutputSurface = null
        executor().execute {
            try {
                if (token != generation || revision != presentation.revision) return@execute
                if (!connector.leaseValid(token)) { fail(token, SecurityException("授权已失效")); return@execute }
                runCatchingCancellable { remote.outputSurface(null, 0, 0, 0) }
                    .onSuccess { result -> ui { if (token == generation) consumeClosed(token, result) } }
                    .onFailure { if (revision == presentation.revision) operationFailed(token, it) }
            } finally {
                if (oldLocalSurface != null) runCatchingCancellable { oldLocalSurface.release() }
            }
        }
    }

    private fun canAttachOutput(): Boolean {
        if (released || !opened || resizeQueue.inFlight != null || presentation.suspended) return false
        return !presentation.attached && isOutputSurfaceReady() && isShown && attachingRevision != presentation.revision
    }

    private fun attachOutputIfReady() {
        val remote = client ?: return
        if (!canAttachOutput()) return
        val token = generation
        val revision = presentation.revision
        val w = displayWidth
        val h = displayHeight
        val dpi = displayDensityDpi
        if (w < 1 || h < 1) { attachingRevision = -1; return }
        val acquired = acquireTransferSurface(w, h) ?: return
        attachingRevision = revision
        updateCanvasScale()
        executor().execute {
            try {
                if (token != generation || revision != presentation.revision) return@execute
                if (!connector.leaseValid(token)) { fail(token, SecurityException("授权已失效")); return@execute }
                runCatchingCancellable { remote.outputSurface(acquired.surface, w, h, dpi) }.onSuccess { result ->
                    ui {
                        if (token == generation && !consumeClosed(token, result)) {
                            attachingRevision = -1
                            if (result.startsWith("output_unavailable:")) {
                                loseOutput()
                                updateStatus(result)
                            } else if (presentation.confirmAttached(revision)) {
                                updateCanvasScale()
                                updateStatus(result)
                                hostInputListener?.accept(effectiveHostInput())
                                requestViewportResize()
                            }
                        }
                    }
                }.onFailure { error ->
                    ui {
                        if (revision == presentation.revision) {
                            attachingRevision = -1
                            operationFailed(token, error)
                        }
                    }
                }
            } finally {
                val previousLocal = acquired.previousOwned
                if (previousLocal != null && previousLocal !== acquired.surface) {
                    runCatchingCancellable { previousLocal.release() }
                }
            }
        }
    }

    /** Mode switching suspends host input, not the underlying task or native navigation stack. */
    fun setModeActive(active: Boolean) = ui {
        if (modeActive == active) return@ui
        modeActive = active
        if (!active) touchDispatcher.setContentPanMode(false, client)
        main.removeCallbacks(heartbeat)
        if (presentation.shouldHeartbeat(opened, isShown && modeActive)) main.postDelayed(heartbeat, heartbeatDelay())
        updatePresentationPlacement()
        if (active) resumeHeartbeat()
        if (!active) touchDispatcher.cancelActiveGestureIfNeeded(client)
        hostInputListener?.accept(effectiveHostInput())
    }

    private fun updatePresentationPlacement() {
        if (released) return
        val shown = modeActive && !presentation.suspended
        alpha = if (shown) 1f else 0f
        translationX = 0f
        textureChild?.alpha = if (shown) 1f else 0f
        surfaceChild?.let { child ->
            val targetVisibility = if (shown) VISIBLE else GONE
            if (child.visibility != targetVisibility) child.visibility = targetVisibility
        }
        importantForAccessibility = if (shown) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun requestHostInput() = ui { hostInput(true) }
    internal fun setCanvasSizeListener(listener: (() -> Unit)?) = ui { canvasSizeListener = listener }

    /** Moving/resizing the outer window only projects its existing canvas.
     * Commit real app reflow after the host gesture's final layout. */
    internal fun setHostGeometryChanging(changing: Boolean) = ui {
        if (resizeQueue.hostGestureActive == changing) return@ui
        resizeQueue.hostGestureActive = changing
        main.removeCallbacks(resizeDrain)
        if (!changing) post {
            requestViewportResize()
            main.removeCallbacks(resizeDrain)
            main.post(resizeDrain)
        }
    }

    internal fun setContentReflowEnabled(enabled: Boolean) = ui {
        if (contentReflowEnabled == enabled) return@ui
        contentReflowEnabled = enabled
        resizeQueue.retry()
        requestViewportResize()
    }

    private fun computeAppViewport(): EmbeddedAppViewportPolicy.Viewport {
        val metrics = resources.displayMetrics
        val fullBounds = if (Build.VERSION.SDK_INT >= 30) runCatchingCancellable {
            (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                .maximumWindowMetrics.bounds
        }.getOrNull() else null
        return EmbeddedAppViewportPolicy.create(
            fullBounds?.width() ?: metrics.widthPixels,
            fullBounds?.height() ?: metrics.heightPixels,
            metrics.densityDpi,
            renderConfig.renderScale
        )
    }

    private fun requestViewportResize() {
        if (requestedComponent == null || !opened || width < 120 || height < 120) return
        val target = if (contentReflowEnabled) {
            EmbeddedAppViewportPolicy.reflow(
                width,
                height,
                resources.displayMetrics.densityDpi,
                renderConfig.renderScale
            )
        } else {
            appViewport ?: computeAppViewport().also { appViewport = it }
        }
        val changed = resizeQueue.offer(target)
        val cur = EmbeddedAppViewportPolicy.Viewport(displayWidth, displayHeight, displayDensityDpi)
        if (!changed && target == cur) {
            resizeFailureNotice = null
            return
        }
        main.removeCallbacks(resizeDrain)
        if (!resizeQueue.hostGestureActive) main.postDelayed(resizeDrain, 100)
    }

    private fun drainViewportResize() {
        val remote = client ?: return
        if (!canDrainViewportResize()) return
        val committed = EmbeddedAppViewportPolicy.Viewport(displayWidth, displayHeight, displayDensityDpi)
        val next = resizeQueue.take(committed)
        if (next == null) {
            if (!resizeQueue.hasFailed) resizeFailureNotice = null
            return
        }
        val token = generation
        touchDispatcher.setContentPanMode(false, remote)
        touchDispatcher.cancelApplicationGesture(remote)
        notifyOutputChanged()
        if (!prepareBufferForResize(next)) return
        executor().execute {
            val result = runCatchingCancellable {
                if (!connector.leaseValid(token)) throw SecurityException("授权已失效")
                remote.resize(next.width, next.height, next.densityDpi)
            }
            ui { handleViewportResizeResult(token, committed, next, result) }
        }
    }

    private fun canDrainViewportResize(): Boolean =
        opened && !presentation.suspended && isShown && isOutputSurfaceReady() &&
            presentation.attached && attachingRevision == -1L

    private fun prepareBufferForResize(next: EmbeddedAppViewportPolicy.Viewport): Boolean =
        runCatchingCancellable { restoreRemoteBufferSize() }.fold(
            onSuccess = { true },
            onFailure = { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.EMBEDDED,
                    "EMBEDDED_BUFFER_RESTORE_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
                resizeQueue.complete(next, false)
                loseOutput()
                updateStatus("画布缓冲暂不可用，保留原尺寸和会话")
                attachOutputIfReady()
                false
            }
        )

    private fun handleViewportResizeResult(
        token: Long,
        committed: EmbeddedAppViewportPolicy.Viewport,
        next: EmbeddedAppViewportPolicy.Viewport,
        result: Result<String>
    ) {
        if (token != generation) return
        val outcome = resizeQueue.handleCompletion(
            target = next,
            result = result,
            onCommitted = { remoteStatus -> commitResizedViewport(next, remoteStatus) },
            onClosed = { remoteStatus -> consumeClosed(token, remoteStatus) },
            onOutputUnavailable = { remoteStatus ->
                restoreOutputBufferSize(committed)
                loseOutput()
                updateStatus(remoteStatus)
            },
            onFailure = { failure ->
                restoreOutputBufferSize(committed)
                loseOutput()
                operationFailed(token, failure)
                resizeFailureNotice = status.takeIf { it.startsWith("操作未完成") }
            }
        )
        if (token != generation || outcome == EmbeddedResizeReplyKind.CLOSED) return
        if (outcome != EmbeddedResizeReplyKind.OUTPUT_UNAVAILABLE) attachOutputIfReady()
        notifyOutputChanged()
        main.removeCallbacks(resizeDrain)
        main.post(resizeDrain)
    }

    private fun commitResizedViewport(next: EmbeddedAppViewportPolicy.Viewport, remoteStatus: String) {
        resizeFailureNotice = null
        displayWidth = next.width
        displayHeight = next.height
        displayDensityDpi = next.densityDpi
        runCatchingCancellable { restoreRemoteBufferSize() }
        updateCanvasScale()
        updateStatus(remoteStatus)
        canvasSizeListener?.invoke()
    }

    private fun restoreOutputBufferSize(viewport: EmbeddedAppViewportPolicy.Viewport) {
        when (activeSurfaceMode) {
            EmbeddedRenderSurfaceMode.TEXTURE_VIEW -> {
                textureTracker.activeOnly()?.let {
                    runCatchingCancellable { it.setDefaultBufferSize(viewport.width, viewport.height) }
                }
            }
            EmbeddedRenderSurfaceMode.SURFACE_VIEW -> {
                surfaceChild?.let { child ->
                    applySurfaceHolderFixedSize(child, viewport.width, viewport.height)
                }
            }
        }
    }

    internal fun setContentViewportListener(listener: ((EmbeddedContentViewport) -> Unit)?) = ui {
        touchDispatcher.setContentViewportListener(listener)
    }

    internal fun setContentViewport(viewport: EmbeddedContentViewport) = ui {
        touchDispatcher.setContentViewport(viewport, client)
        syncRenderSurfaceHost()
    }

    internal fun setContentPanModeListener(listener: ((Boolean) -> Unit)?) = ui {
        touchDispatcher.setContentPanModeListener(listener)
    }

    internal fun setContentPanMode(enabled: Boolean) = ui {
        touchDispatcher.setContentPanMode(enabled, client)
    }

    fun activeBackend(): Backend? = connector.selected

    fun setExternalAuthorizationListener(listener: Consumer<Boolean>?) = ui {
        authorizationListener = listener
        listener?.accept(awaitingAuthorization)
    }

    private fun externalAuthorization(waiting: Boolean) {
        if (awaitingAuthorization == waiting) return
        awaitingAuthorization = waiting
        authorizationListener?.accept(waiting)
    }

    private fun hostInput(allowed: Boolean) {
        if (hostInputAllowed == allowed) return
        hostInputAllowed = allowed
        if (modeActive && !presentation.suspended) hostInputListener?.accept(allowed)
    }

    @JvmOverloads
    fun startBackend(mode: Backend, url: String, chromePackage: String = "com.android.chrome") = ui {
        startBrowser(mode, url, chromePackage, true)
    }

    private fun isSameBrowserSessionActive(mode: Backend, chromePackage: String): Boolean {
        val active = opened || opening || connector.connecting
        return active && connector.selected == mode && requestedComponent == null && requestedPackage == chromePackage
    }

    private fun startBrowser(mode: Backend, url: String, chromePackage: String, requestAuthorization: Boolean) {
        if (released) return
        if (!validUrl(url)) {
            updateStatus("网址仅支持完整http/https或about:blank；未请求授权")
            return
        }
        if (isSameBrowserSessionActive(mode, chromePackage)) {
            if (opened && url != requestedUrl && url != "about:blank") navigate(url)
            else { attachOutputIfReady(); refreshStatus() }
            return
        }
        stopInternal()
        if (requestAuthorization) EmbeddedBackendPool.rememberSelection(context, mode)
        connector.select(mode, requestAuthorization)
        requestedUrl = url
        requestedPackage = chromePackage
        requestedComponent = null
        updateStatus("等待可用显示区域…")
        connectIfReady()
    }

    fun resumeAuthorized(url: String, chromePackage: String = "com.android.chrome", preferred: Backend? = null) = ui {
        val mode = if (preferred == null) EmbeddedBackendPool.authorizedSelection(context)
        else preferred.takeIf(EmbeddedBackendPool::isAuthorized)
        if (mode != null) startBrowser(mode, url, chromePackage, false)
        else if (preferred != null) updateStatus("上次 ${preferred.name} 授权已失效，请明确选择连接方式；没有重新请求权限")
    }

    /** Explicit component only. Unsupported launch modes fail before any app activity starts. */
    fun connectApp(component: ComponentName, backend: Backend) = ui { startApp(component, backend, true) }

    fun resumeAuthorizedApp(component: ComponentName) = ui {
        EmbeddedBackendPool.authorizedSelection(context)?.let { startApp(component, it, false) }
    }

    private fun isSameAppSessionActive(backend: Backend, target: ComponentName): Boolean {
        val active = opened || opening || connector.connecting
        return active && connector.selected == backend && requestedComponent == target
    }

    private fun startApp(component: ComponentName, backend: Backend, requestAuthorization: Boolean) {
        if (released) return
        val target = EmbeddedAppTargets.canonical(component)
        if (isSameAppSessionActive(backend, target)) {
            attachOutputIfReady()
            refreshStatus()
            return
        }
        stopInternal()
        if (requestAuthorization) EmbeddedBackendPool.rememberSelection(context, backend)
        connector.select(backend, requestAuthorization)
        requestedComponent = target
        requestedPackage = target.packageName
        requestedUrl = "about:blank"
        updateStatus("等待应用小窗显示区域…")
        connectIfReady()
    }

    fun endBackendSession(backend: Backend) = ui {
        stopInternal()
        EmbeddedBackendPool.end(backend)
        updateStatus("已结束小窗后端连接")
    }

    fun navigate(url: String) = ui {
        if (!validUrl(url)) { updateStatus("网址无效，尚未导航"); return@ui }
        val current = client
        if (current == null || !opened) updateStatus("请先明确选择并启动一个后端")
        else { requestedUrl = url; hostInput(false); call(current, generation) { it.navigate(url) } }
    }

    fun back() = ui {
        client?.takeIf { opened && !presentation.suspended }?.let {
            hostInput(false)
            call(it, generation) { remote -> remote.back() }
        }
    }

    fun command(command: ChromeCommand) = ui {
        client?.takeIf { opened && !presentation.suspended }?.let {
            hostInput(false)
            call(it, generation) { remote -> remote.command(command) }
        }
    }

    fun refreshStatus() = ui {
        val remote = client?.takeIf { opened } ?: return@ui
        if (!statusInFlight.compareAndSet(false, true)) return@ui
        call(remote, generation, onComplete = { statusInFlight.set(false) }) { it.status() }
    }

    fun stop() = ui { stopInternal(); updateStatus("Chrome容器已停止") }

    /** Final owner disposal, unlike a transient native View detach. */
    fun release() = ui {
        if (released) return@ui
        stopInternal()
        teardownRenderChildren()
        textureTracker.clearOnRelease()
        surfaceTracker.clearOnRelease()
        released = true
        presentation.disposed()
        io?.let { EmbeddedSerialCleanup.finish(it); io = null }
    }

    fun retryPresentation() = ui {
        resizeFailureNotice = null
        resizeQueue.retry()
        if (opened && resizeQueue.inFlight == null) {
            loseOutput()
            attachOutputIfReady()
            requestViewportResize()
        }
    }

    fun onHostStopped() = ui { loseOutput() }

    private fun ui(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post { action() }
    }

    private fun updateStatus(value: String) {
        if (value.startsWith("external_overlay:")) externalOverlayNotice = value.substringAfter(':').trim()
        else if (value.startsWith("display=") || value.startsWith("closed") || value.startsWith("不可用：")) externalOverlayNotice = null
        val stickyNotice = if (value.startsWith("display=") || value == "accepted") (externalOverlayNotice ?: resizeFailureNotice) else null
        status = (stickyNotice ?: value).take(1000)
        statusListener?.onStatus(status)
    }

    private fun validUrl(url: String): Boolean = url.length <= 8192 && url.none { it.code < 32 || it.code == 127 } &&
        (url == "about:blank" || runCatchingCancellable {
            val uri = android.net.Uri.parse(url)
            uri.scheme?.lowercase(Locale.ROOT) in setOf("https", "http") && !uri.host.isNullOrBlank()
        }.getOrDefault(false))

    private fun executor(): ExecutorService = io?.takeUnless { it.isShutdown } ?: Executors.newSingleThreadExecutor { action ->
        Thread(action, "GmoChromeSurface").apply { isDaemon = true }
    }.also { io = it }

    private fun fail(token: Long, error: Throwable) = ui {
        if (token != generation) return@ui
        stopInternal()
        updateStatus("不可用：${error.message ?: error.javaClass.simpleName}")
    }

    private fun consumeClosed(token: Long, result: String): Boolean {
        if (!result.startsWith("closed")) return false
        fail(token, IllegalStateException(result))
        return true
    }

    /** Presentation/input rejection is not revocation. Only real grant/binder loss
     * or a status/open failure can end the owned task. */
    private fun operationFailed(token: Long, error: Throwable) = ui {
        if (token != generation) return@ui
        if (EmbeddedConnectionPolicy.mustClose(
                connector.leaseValid(token),
                client?.binder()?.isBinderAlive == true && error !is DeadObjectException
            )
        ) {
            fail(token, error)
        } else {
            updateStatus("操作未完成，连接仍保留：${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun call(remote: ChromeBridge.Client, token: Long, onComplete: (() -> Unit)? = null, work: (ChromeBridge.Client) -> String) {
        executor().execute {
            try {
                if (!connector.leaseValid(token)) {
                    fail(token, IllegalStateException("授权已结束或会话已关闭"))
                    return@execute
                }
                runCatchingCancellable { work(remote) }.onSuccess { result ->
                    ui {
                        if (token == generation) {
                            if (result.startsWith("closed")) {
                                fail(token, IllegalStateException(result))
                            } else {
                                if (result.startsWith("output_unavailable:")) loseOutput()
                                updateStatus(result)
                            }
                        }
                    }
                }.onFailure { operationFailed(token, it) }
            } finally {
                onComplete?.invoke()
            }
        }
    }

    private fun canAttemptConnect(): Boolean {
        if (released || connector.selected == null) return false
        if (presentation.suspended || !isOutputSurfaceReady() || !isShown) return false
        return width >= 1 && height >= 1 && !connector.connecting && client == null
    }

    private fun connectIfReady() {
        if (!canAttemptConnect()) return
        connector.connect(generation)
    }

    private fun connected(
        token: Long,
        binder: IBinder,
        owner: EmbeddedBackendPool.Entry?,
        sessionClient: ChromeBridge.Client?
    ) {
        if (!connector.leaseValid(token)) {
            if (owner != null && sessionClient != null) EmbeddedBackendPool.closeSession(owner, sessionClient)
            fail(token, SecurityException("授权已失效，未打开窗口"))
            return
        }
        connector.markConnected()
        val remote = sessionClient ?: ChromeBridge.Client(binder)
        client = remote
        val death = IBinder.DeathRecipient { fail(token, IllegalStateException("Chrome显示进程已结束")) }
        binderDeath = death
        runCatchingCancellable { binder.linkToDeath(death, 0) }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.EMBEDDED,
                "EMBEDDED_LINK_DEATH_FAIL",
                "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
            fail(token, err)
            return
        }
        openIfReady()
    }

    private fun dimensions(): Pair<Int, Int> {
        if (requestedComponent == null) return width.coerceIn(64, 2048) to height.coerceIn(64, 2048)
        val viewport = appViewport ?: computeAppViewport().also { appViewport = it }
        return viewport.width to viewport.height
    }

    private fun densityDpi(widthPx: Int, heightPx: Int): Int =
        appViewport?.densityDpi ?: ChromeViewportPolicy.densityDpi(
            widthPx, heightPx, resources.displayMetrics.densityDpi
        )

    private fun openIfReady() {
        val remote = client ?: return
        if (presentation.suspended || opened || opening) return
        if (!isOutputSurfaceReady() || !isShown) return
        if (width < 120 || height < 120 || isLayoutRequested) {
            post { if (!released && !opened && !opening) openIfReady() }
            return
        }
        val token = generation
        val outputRevision = presentation.revision
        val (w, h) = dimensions()
        val dpi = densityDpi(w, h)
        val acquired = acquireTransferSurface(w, h) ?: return
        displayWidth = w
        displayHeight = h
        displayDensityDpi = dpi
        opening = true
        val url = requestedUrl
        val pkg = requestedPackage
        val component = requestedComponent
        executor().execute {
            try {
                if (!connector.leaseValid(token)) { fail(token, SecurityException("授权已失效")); return@execute }
                runCatchingCancellable {
                    if (component == null) remote.open(acquired.surface, w, h, dpi, pkg, url)
                    else remote.openApp(acquired.surface, w, h, dpi, component)
                }.onSuccess { result ->
                    ui {
                        if (token != generation || consumeClosed(token, result)) return@ui
                        updateConnectionState(true)
                        opening = false
                        val unavailable = result.startsWith("output_unavailable:")
                        if (unavailable) loseOutput() else if (isOutputSurfaceReady()) presentation.confirmAttached(outputRevision)
                        updateStatus(result)
                        if (!presentation.attached && !unavailable) { detachOutput(); attachOutputIfReady() }
                        hostInput(false)
                        fitCanvasToHost()
                        requestViewportResize()
                        main.removeCallbacks(heartbeat)
                        if (presentation.shouldHeartbeat(opened, isShown && modeActive)) {
                            main.postDelayed(heartbeat, heartbeatDelay())
                        }
                    }
                }.onFailure { fail(token, it) }
            } finally {
                val previousLocal = acquired.previousOwned
                if (previousLocal != null && previousLocal !== acquired.surface) {
                    runCatchingCancellable { previousLocal.release() }
                }
            }
        }
    }

    private fun restoreRemoteBufferSize() {
        if (displayWidth < 1 || displayHeight < 1) return
        val viewport = resizeQueue.bufferViewport(
            EmbeddedAppViewportPolicy.Viewport(displayWidth, displayHeight, displayDensityDpi)
        )
        when (activeSurfaceMode) {
            EmbeddedRenderSurfaceMode.TEXTURE_VIEW -> {
                textureTracker.current(textureChild?.surfaceTexture)
                    ?.setDefaultBufferSize(viewport.width, viewport.height)
            }
            EmbeddedRenderSurfaceMode.SURFACE_VIEW -> {
                surfaceChild?.let { child ->
                    applySurfaceHolderFixedSize(child, viewport.width, viewport.height)
                }
            }
        }
    }

    private fun loseOutput() {
        touchDispatcher.setContentPanMode(false, client)
        presentation.outputLost()
        attachingRevision = -1
        notifyOutputChanged()
        touchDispatcher.cancelApplicationGesture(client)
        hostInputListener?.accept(effectiveHostInput())
        detachOutput()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (right > left && bottom > top) fitCanvasToHost()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) main.removeCallbacks(heartbeat)
        if (isVisible && !released && !presentation.suspended) {
            post {
                if (!released && !presentation.suspended) {
                    connectIfReady()
                    openIfReady()
                    attachOutputIfReady()
                    fitCanvasToHost()
                    resumeHeartbeat()
                }
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w < 1 || h < 1) return
        clipBounds = Rect(0, 0, w, h)
        connectIfReady()
        fitCanvasToHost()
    }

    private fun fitCanvasToHost() {
        if (opened && width > 0 && height > 0) {
            if (projectionHostWidth == width && projectionHostHeight == height) return
            projectionHostWidth = width
            projectionHostHeight = height
            requestViewportResize()
            touchDispatcher.finishContentPan(commit = true)
            touchDispatcher.cancelActiveGestureIfNeeded(client)
            updateCanvasScale()
        }
    }

    private fun updateCanvasScale() {
        if (minOf(width, height, displayWidth, displayHeight) < 1) return
        when (activeSurfaceMode) {
            EmbeddedRenderSurfaceMode.TEXTURE_VIEW -> {
                val child = textureChild ?: return
                val fit = EmbeddedCanvasTransform.fit(width, height, displayWidth, displayHeight, touchDispatcher.contentViewport)
                child.scaleX = 1f
                child.scaleY = 1f
                child.setTransform(Matrix().apply {
                    setScale(fit.scaleX, fit.scaleY, width / 2f, height / 2f)
                    postTranslate(fit.translationX, fit.translationY)
                })
            }
            EmbeddedRenderSurfaceMode.SURFACE_VIEW -> {
                val child = surfaceChild ?: return
                val fit = EmbeddedCanvasTransform.fit(width, height, displayWidth, displayHeight, EmbeddedContentViewport())
                val targetW = (width * fit.scaleX).roundToInt().coerceIn(1, width)
                val targetH = (height * fit.scaleY).roundToInt().coerceIn(1, height)
                if (needsSurfaceChildLayoutUpdate(child.layoutParams as? LayoutParams, targetW, targetH)) {
                    child.layoutParams = LayoutParams(targetW, targetH, Gravity.CENTER)
                }
                applySurfaceHolderFixedSize(child, displayWidth, displayHeight)
            }
        }
    }

    private fun needsSurfaceChildLayoutUpdate(lp: LayoutParams?, targetW: Int, targetH: Int): Boolean =
        lp == null || lp.width != targetW || lp.height != targetH || lp.gravity != Gravity.CENTER

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!modeActive || presentation.suspended || !presentation.attached) return false
        if (resizeQueue.inFlight != null) return true
        val remote = client ?: return false
        if (!opened || width < 1 || height < 1) return false
        return touchDispatcher.dispatchTouch(event, remote, width, height, displayWidth, displayHeight)
    }

    private fun stopInternal() {
        touchDispatcher.setContentPanMode(false, client)
        generation++
        main.removeCallbacks(resizeDrain)
        resizeQueue.reset()
        appViewport = null
        projectionHostWidth = 0
        projectionHostHeight = 0
        displayWidth = 0
        displayHeight = 0
        displayDensityDpi = 0
        presentation.closed()
        attachingRevision = -1
        main.removeCallbacks(heartbeat)
        val remote = client
        client = null
        val detachedBackend = connector.clearAndDetach()
        val oldLocalSurface = currentOwnedOutputSurface
        currentOwnedOutputSurface = null
        binderDeath?.let { death -> remote?.let { runCatchingCancellable { it.binder().unlinkToDeath(death, 0) } } }
        binderDeath = null
        updateConnectionState(false)
        opening = false
        statusInFlight.set(false)
        resizeFailureNotice = null
        externalAuthorization(false)
        hostInput(true)
        touchDispatcher.resetOnStop()
        val cleanupGeneration = generation
        val oldIo = io
        io = null
        val closeWork = remote?.let {
            Runnable {
                runCatchingCancellable { it.close() }
                    .onSuccess { res ->
                        if (res.startsWith("closed:")) ui {
                            if (generation == cleanupGeneration && connector.selected == null) {
                                updateStatus(res.removePrefix("closed:").trim())
                            }
                        }
                    }
                    .onFailure { err ->
                        AppRuntimeLogStore.warn(
                            RuntimeLogCategory.EMBEDDED,
                            "EMBEDDED_CLOSE_FAIL",
                            "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                        )
                        ui {
                            if (generation == cleanupGeneration && connector.selected == null) {
                                updateStatus("Chrome 回收未确认：${err.message.orEmpty()}")
                            }
                        }
                    }
            }
        }
        EmbeddedSerialCleanup.closeAndFinish(oldIo, closeWork, {
            if (oldLocalSurface != null) runCatchingCancellable { oldLocalSurface.release() }
            main.post {
                if (detachedBackend.retainedLease != null) {
                    EmbeddedBackendPool.release(detachedBackend.retainedLease)
                } else {
                    EmbeddedBackendPool.unbind(detachedBackend.mode, detachedBackend.connection, detachedBackend.shizukuArgs)
                }
            }
        }, 1_500L)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        main.removeCallbacks(heartbeat)
        if (visibility != VISIBLE) loseOutput()
        else { connectIfReady(); openIfReady(); attachOutputIfReady(); fitCanvasToHost(); resumeHeartbeat() }
    }

    override fun onDetachedFromWindow() {
        main.removeCallbacks(heartbeat)
        if (!released) loseOutput()
        super.onDetachedFromWindow()
    }
}
