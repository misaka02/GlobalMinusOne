package com.example.globalminusone.browser

import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewParent
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicInteger

/**
 * Encapsulates host-to-remote touch projection, multi-touch validation (1..5 pointers),
 * content pan mode, throttled async touch injection, and synthetic `ACTION_CANCEL` recovery
 * for [ChromeSurfaceView].
 */
internal class EmbeddedSurfaceTouchDispatcher(
    private val ui: (() -> Unit) -> Unit,
    private val executor: () -> ExecutorService,
    private val generationProvider: () -> Long,
    private val presentation: EmbeddedPresentationState,
    private val leaseValid: (Long) -> Boolean,
    private val fail: (Long, Throwable) -> Unit,
    private val operationFailed: (Long, Throwable) -> Unit,
    private val requestHostInput: (Boolean) -> Unit,
    private val onCanvasScaleInvalidated: () -> Unit,
    private val parentProvider: () -> ViewParent?,
    private val onCancelInjectError: (Exception) -> Unit = {}
) {
    private val queuedTouch = AtomicInteger()
    private var contentViewportListener: ((EmbeddedContentViewport) -> Unit)? = null
    private var contentPanModeListener: ((Boolean) -> Unit)? = null
    private var contentPanPointer = -1
    private var contentPanStart = EmbeddedContentViewport()
    private var contentPanX = 0f
    private var contentPanY = 0f
    private var gestureDownTime = 0L
    private var gestureActive = false
    @Volatile private var injectedGesture = false
    private var lastTouch: MotionEvent? = null

    var contentViewport: EmbeddedContentViewport = EmbeddedContentViewport()
        private set
    var contentPanMode: Boolean = false
        private set

    fun setContentViewportListener(listener: ((EmbeddedContentViewport) -> Unit)?) {
        contentViewportListener = listener
    }

    fun setContentViewport(viewport: EmbeddedContentViewport, remote: ChromeBridge.Client?) {
        val next = viewport.sanitized()
        if (next == contentViewport) return
        cancelApplicationGesture(remote)
        finishContentPan(commit = false)
        contentViewport = next
        onCanvasScaleInvalidated()
    }

    fun setContentPanModeListener(listener: ((Boolean) -> Unit)?) {
        contentPanModeListener = listener
        listener?.invoke(contentPanMode)
    }

    fun setContentPanMode(enabled: Boolean, remote: ChromeBridge.Client?) {
        if (contentPanMode == enabled) return
        cancelApplicationGesture(remote)
        finishContentPan(commit = true)
        contentPanMode = enabled
        contentPanModeListener?.invoke(enabled)
    }

    fun cancelApplicationGesture(remote: ChromeBridge.Client?) {
        lastTouch?.let { old ->
            remote?.let { client ->
                MotionEvent.obtain(old).also { cancel ->
                    cancel.action = MotionEvent.ACTION_CANCEL
                    enqueueTouch(client, generationProvider(), cancel)
                }
            }
        }
        clearLocalGestureState()
    }

    fun cancelActiveGestureIfNeeded(remote: ChromeBridge.Client?) {
        if (!gestureActive) return
        lastTouch?.let { old ->
            MotionEvent.obtain(old).also { cancel ->
                cancel.action = MotionEvent.ACTION_CANCEL
                if (remote != null) enqueueTouch(remote, generationProvider(), cancel) else cancel.recycle()
            }
        }
        clearLocalGestureState()
    }

    fun finishContentPan(commit: Boolean) {
        if (contentPanPointer == -1) return
        contentPanPointer = -1
        if (commit) {
            contentViewportListener?.invoke(contentViewport)
        } else {
            contentViewport = contentPanStart
            onCanvasScaleInvalidated()
        }
        parentProvider()?.requestDisallowInterceptTouchEvent(false)
    }

    fun resetOnStop() {
        injectedGesture = false
        clearLocalGestureState()
    }

    private fun clearLocalGestureState() {
        gestureActive = false
        lastTouch?.recycle()
        lastTouch = null
        parentProvider()?.requestDisallowInterceptTouchEvent(false)
    }

    fun dispatchTouch(
        event: MotionEvent,
        remote: ChromeBridge.Client,
        hostWidth: Int,
        hostHeight: Int,
        displayWidth: Int,
        displayHeight: Int
    ): Boolean {
        if (event.pointerCount !in 1..5) {
            cancelApplicationGesture(remote)
            finishContentPan(commit = false)
            return true
        }
        val action = event.actionMasked
        if (action !in SUPPORTED_TOUCH_ACTIONS || minOf(hostWidth, hostHeight, displayWidth, displayHeight) < 1) {
            return false
        }
        val fit = EmbeddedCanvasTransform.fit(hostWidth, hostHeight, displayWidth, displayHeight, contentViewport)
        if (contentPanMode) return handleContentPan(event, remote, hostWidth, hostHeight, displayWidth, displayHeight)
        val started = prepareGestureForAction(action, event, fit, hostWidth, hostHeight, remote)
        if (started != null) return started
        if (!gestureActive) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                parentProvider()?.requestDisallowInterceptTouchEvent(false)
            }
            return true
        }
        val copy = createMappedTouchCopy(event, fit, hostWidth, hostHeight, displayWidth, displayHeight)
        lastTouch?.recycle()
        lastTouch = MotionEvent.obtain(copy)
        enqueueTouch(remote, generationProvider(), copy)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            clearLocalGestureState()
        }
        return true
    }

    private fun prepareGestureForAction(
        action: Int,
        event: MotionEvent,
        fit: EmbeddedCanvasTransform,
        hostWidth: Int,
        hostHeight: Int,
        remote: ChromeBridge.Client
    ): Boolean? = when (action) {
        MotionEvent.ACTION_POINTER_DOWN -> {
            if (!fit.contains(event.getX(event.actionIndex), event.getY(event.actionIndex), hostWidth, hostHeight)) {
                cancelApplicationGesture(remote)
                true
            } else null
        }
        MotionEvent.ACTION_DOWN -> {
            if (!fit.contains(event.x, event.y, hostWidth, hostHeight)) {
                false
            } else {
                requestHostInput(false)
                gestureDownTime = event.downTime
                gestureActive = true
                parentProvider()?.requestDisallowInterceptTouchEvent(true)
                null
            }
        }
        else -> null
    }

    private fun createMappedTouchCopy(
        event: MotionEvent,
        fit: EmbeddedCanvasTransform,
        hostWidth: Int,
        hostHeight: Int,
        displayWidth: Int,
        displayHeight: Int
    ): MotionEvent {
        val properties = Array(event.pointerCount) { MotionEvent.PointerProperties().also { p -> event.getPointerProperties(it, p) } }
        val coords = Array(event.pointerCount) { index ->
            MotionEvent.PointerCoords().also { p ->
                event.getPointerCoords(index, p)
                p.x = fit.mapHostX(p.x, hostWidth, displayWidth)
                p.y = fit.mapHostY(p.y, hostHeight, displayHeight)
            }
        }
        return MotionEvent.obtain(
            gestureDownTime, event.eventTime, event.action, event.pointerCount,
            properties, coords, event.metaState, event.buttonState, 1f, 1f, event.deviceId, event.edgeFlags,
            InputDevice.SOURCE_TOUCHSCREEN, event.flags
        )
    }

    private fun handleContentPan(
        event: MotionEvent,
        remote: ChromeBridge.Client,
        hostWidth: Int,
        hostHeight: Int,
        displayWidth: Int,
        displayHeight: Int
    ): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                contentPanPointer = event.getPointerId(0)
                contentPanX = event.x
                contentPanY = event.y
                contentPanStart = contentViewport
                parentProvider()?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(contentPanPointer)
                if (index >= 0) {
                    contentViewport = contentPanStart.moved(
                        event.getX(index) - contentPanX,
                        event.getY(index) - contentPanY,
                        hostWidth, hostHeight, displayWidth, displayHeight
                    )
                    onCanvasScaleInvalidated()
                }
            }
            MotionEvent.ACTION_POINTER_UP -> if (event.getPointerId(event.actionIndex) == contentPanPointer) {
                finishContentPan(commit = true)
            }
            MotionEvent.ACTION_UP -> finishContentPan(commit = true)
            MotionEvent.ACTION_CANCEL -> {
                finishContentPan(commit = false)
                setContentPanMode(false, remote)
            }
        }
        return true
    }

    private fun shouldInjectTouch(actionMasked: Int, revision: Long): Boolean {
        if (actionMasked == MotionEvent.ACTION_CANCEL) return injectedGesture
        return !presentation.suspended && revision == presentation.revision
    }

    private fun updateInjectedGestureFlag(token: Long, actionMasked: Int) {
        if (token != generationProvider()) return
        when (actionMasked) {
            MotionEvent.ACTION_DOWN -> injectedGesture = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> injectedGesture = false
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun handleTouchInjectionError(
        remote: ChromeBridge.Client,
        token: Long,
        copy: MotionEvent,
        error: Exception
    ) {
        if (injectedGesture && copy.actionMasked != MotionEvent.ACTION_CANCEL) {
            val cancel = MotionEvent.obtain(copy)
            cancel.action = MotionEvent.ACTION_CANCEL
            try {
                remote.touch(cancel)
            } catch (cancelError: Exception) {
                onCancelInjectError(cancelError)
            } finally {
                cancel.recycle()
            }
        }
        injectedGesture = false
        ui {
            if (token == generationProvider()) clearLocalGestureState()
        }
        operationFailed(token, error)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun enqueueTouch(remote: ChromeBridge.Client, token: Long, copy: MotionEvent) {
        val revision = presentation.revision
        if (copy.actionMasked == MotionEvent.ACTION_MOVE && queuedTouch.get() >= MAX_QUEUED_MOVES) {
            copy.recycle()
            return
        }
        queuedTouch.incrementAndGet()
        executor().execute {
            try {
                if (!leaseValid(token)) {
                    fail(token, SecurityException("授权已失效"))
                } else if (shouldInjectTouch(copy.actionMasked, revision)) {
                    remote.touch(copy)
                    updateInjectedGestureFlag(token, copy.actionMasked)
                }
            } catch (error: Exception) {
                handleTouchInjectionError(remote, token, copy, error)
            } finally {
                copy.recycle()
                queuedTouch.decrementAndGet()
            }
        }
    }

    companion object {
        private const val MAX_QUEUED_MOVES = 64
        private val SUPPORTED_TOUCH_ACTIONS = intArrayOf(
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP,
            MotionEvent.ACTION_CANCEL
        )
    }
}
