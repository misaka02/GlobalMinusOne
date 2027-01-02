package com.example.globalminusone.browser

import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewParent
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService

/**
 * Strictly-ordered touch queue with latest-`ACTION_MOVE` coalescing:
 * - Consecutive pending `ACTION_MOVE` events for the same `(streamKey)` are coalesced into a
 *   single latest event (evicting and recycling the superseded frame immediately), eliminating
 *   90/120Hz FIFO touch tail-lag.
 * - Discrete transitions (`DOWN`, `POINTER_DOWN`, `POINTER_UP`, `UP`, `CANCEL`) are never dropped
 *   or reordered relative to adjacent moves.
 * - `ACTION_CANCEL` evicts trailing un-dispatched `ACTION_MOVE` events for the same stream so
 *   cancellation executes promptly.
 */
internal class EmbeddedTouchCoalescer<E : Any, K : Any>(
    private val schedule: (Runnable) -> Unit,
    private val dispatch: (E) -> Unit,
    private val recycle: (E) -> Unit
) {
    private class Entry<E : Any, K : Any>(
        val event: E,
        val streamKey: K,
        val isMove: Boolean,
        val isTerminal: Boolean
    )

    private val lock = Any()
    private val queue = ArrayDeque<Entry<E, K>>()
    private var draining = false

    fun enqueue(event: E, streamKey: K, isMove: Boolean, isCancel: Boolean, isTerminal: Boolean = isCancel) {
        val evicted = ArrayList<E>(2)
        val shouldSchedule: Boolean
        synchronized(lock) {
            evictSupersededMovesLocked(streamKey, isMove, isCancel, evicted)
            if (!isMove && !ensureDiscreteCapacityLocked(isTerminal, evicted)) {
                evicted.add(event)
                shouldSchedule = false
            } else {
                queue.addLast(Entry(event, streamKey, isMove, isTerminal))
                shouldSchedule = !draining
                if (shouldSchedule) draining = true
            }
        }
        evicted.forEach(recycle)
        if (shouldSchedule) dispatchScheduledDrain()
    }

    private fun ensureDiscreteCapacityLocked(isTerminal: Boolean, evicted: MutableList<E>): Boolean {
        if (queue.size < MAX_PENDING_DISCRETE) return true
        if (!isTerminal) return false
        val dropIndex = queue.indexOfFirst { !it.isTerminal }
        if (dropIndex >= 0) {
            evicted.add(queue.removeAt(dropIndex).event)
        }
        return true
    }

    private fun evictSupersededMovesLocked(
        streamKey: K,
        isMove: Boolean,
        isCancel: Boolean,
        evicted: MutableList<E>
    ) {
        if (isMove) {
            val tail = queue.lastOrNull()
            if (tail != null && tail.isMove && tail.streamKey == streamKey) {
                evicted.add(queue.removeLast().event)
            }
            return
        }
        if (!isCancel) return
        while (queue.isNotEmpty()) {
            val tail = queue.last()
            if (!tail.isMove || tail.streamKey != streamKey) break
            evicted.add(queue.removeLast().event)
        }
    }

    private fun dispatchScheduledDrain() {
        try {
            schedule { drainLoop() }
        } catch (@Suppress("TooGenericExceptionCaught") err: RuntimeException) {
            drainAllOnReject()
            throw err
        }
    }

    fun clearPending() {
        val dropped: List<E>
        synchronized(lock) {
            dropped = queue.map { it.event }
            queue.clear()
        }
        dropped.forEach(recycle)
    }

    fun pendingCount(): Int = synchronized(lock) { queue.size }

    private fun drainAllOnReject() {
        val dropped: List<E>
        synchronized(lock) {
            draining = false
            dropped = queue.map { it.event }
            queue.clear()
        }
        dropped.forEach(recycle)
    }

    private fun drainLoop() {
        var finishedNormally = false
        try {
            while (true) {
                val next = synchronized(lock) {
                    if (queue.isEmpty()) {
                        draining = false
                        finishedNormally = true
                        return
                    }
                    queue.removeFirst()
                }
                try {
                    dispatch(next.event)
                } finally {
                    recycle(next.event)
                }
            }
        } finally {
            if (!finishedNormally) {
                synchronized(lock) {
                    draining = false
                }
            }
        }
    }

    companion object {
        private const val MAX_PENDING_DISCRETE = 128
    }
}

/**
 * Encapsulates host-to-remote touch projection, multi-touch validation (1..5 pointers),
 * content pan mode, coalesced zero-backlog async touch injection, and synthetic `ACTION_CANCEL`
 * recovery for [ChromeSurfaceView].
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
    private data class QueuedRemoteTouch(
        val remote: ChromeBridge.Client,
        val token: Long,
        val revision: Long,
        val event: MotionEvent
    )

    private data class TouchStreamKey(val token: Long, val revision: Long)

    // Pre-allocated UI-thread scratch buffers avoid per-MOVE heap churn at 90/120Hz.
    private val scratchProperties = Array(MAX_POINTERS) { MotionEvent.PointerProperties() }
    private val scratchCoords = Array(MAX_POINTERS) { MotionEvent.PointerCoords() }

    private val coalescer = EmbeddedTouchCoalescer<QueuedRemoteTouch, TouchStreamKey>(
        schedule = { runnable ->
            val exec: Executor = executor()
            exec.execute(runnable)
        },
        dispatch = ::dispatchQueuedTouch,
        recycle = { it.event.recycle() }
    )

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
        coalescer.clearPending()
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
        if (event.pointerCount !in 1..MAX_POINTERS) {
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
        val count = event.pointerCount
        for (index in 0 until count) {
            event.getPointerProperties(index, scratchProperties[index])
            val coords = scratchCoords[index]
            event.getPointerCoords(index, coords)
            coords.x = fit.mapHostX(coords.x, hostWidth, displayWidth)
            coords.y = fit.mapHostY(coords.y, hostHeight, displayHeight)
        }
        return MotionEvent.obtain(
            gestureDownTime, event.eventTime, event.action, count,
            scratchProperties, scratchCoords, event.metaState, event.buttonState, 1f, 1f, event.deviceId, event.edgeFlags,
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
    private fun dispatchQueuedTouch(queued: QueuedRemoteTouch) {
        try {
            if (!leaseValid(queued.token)) {
                fail(queued.token, SecurityException("授权已失效"))
            } else if (shouldInjectTouch(queued.event.actionMasked, queued.revision)) {
                queued.remote.touch(queued.event)
                updateInjectedGestureFlag(queued.token, queued.event.actionMasked)
            }
        } catch (error: Exception) {
            handleTouchInjectionError(queued.remote, queued.token, queued.event, error)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun enqueueTouch(remote: ChromeBridge.Client, token: Long, copy: MotionEvent) {
        val revision = presentation.revision
        val action = copy.actionMasked
        try {
            coalescer.enqueue(
                event = QueuedRemoteTouch(remote, token, revision, copy),
                streamKey = TouchStreamKey(token, revision),
                isMove = action == MotionEvent.ACTION_MOVE,
                isCancel = action == MotionEvent.ACTION_CANCEL,
                isTerminal = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
            )
        } catch (error: RuntimeException) {
            operationFailed(token, error)
        }
    }

    companion object {
        private const val MAX_POINTERS = 5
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
