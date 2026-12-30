package com.example.globalminusone.service.overlay

internal enum class BallGesturePhase {
    IDLE,
    PRESSED,
    AWAITING_SINGLE_TAP_CONFIRM,
    DRAGGING,
    LONG_PRESS_CONSUMED,
    DOUBLE_TAP_CONSUMED,
    IMMEDIATE_TAP_CONSUMED,
    SUPPRESSED_UNTIL_UP
}

internal enum class BallLongPressTransition {
    IGNORED,
    EXECUTE_LOCKED_ACTION,
    START_DRAGGING
}

/**
 * Explicit touch-lifecycle state machine for [SuspensionBallView], replacing scattered boolean flags
 * so mouse-mode handoff, unlocked drag-to-move, locked long-press actions, swipes, and delayed
 * `onSingleTapConfirmed` / `onDoubleTap` callbacks never race, deadlock, or leak across gestures.
 */
internal class SuspensionBallGestureState {
    var phase: BallGesturePhase = BallGesturePhase.IDLE
        private set
    var isTouched: Boolean = false
        private set
    var hasMoved: Boolean = false
        private set
    var mouseEntryAttempted: Boolean = false
        private set

    val isDragging: Boolean get() = phase == BallGesturePhase.DRAGGING
    val isSuppressedUntilUp: Boolean get() = phase == BallGesturePhase.SUPPRESSED_UNTIL_UP
    val longPressConsumed: Boolean get() = phase == BallGesturePhase.LONG_PRESS_CONSUMED

    /**
     * Handles residual events while [BallGesturePhase.SUPPRESSED_UNTIL_UP] is active.
     * A fresh `ACTION_DOWN` clears suppression and starts a new gesture (`return false`).
     * Residual `MOVE` is consumed (`return true`); residual `UP`/`CANCEL` clears suppression and is consumed (`return true`).
     */
    fun handleSuppressedEvent(isDown: Boolean, isUpOrCancel: Boolean): Boolean {
        if (phase != BallGesturePhase.SUPPRESSED_UNTIL_UP) return false
        if (isDown) {
            phase = BallGesturePhase.IDLE
            isTouched = false
            return false
        }
        if (isUpOrCancel) {
            phase = BallGesturePhase.IDLE
            isTouched = false
        }
        return true
    }

    fun onDown() {
        phase = BallGesturePhase.PRESSED
        isTouched = true
        hasMoved = false
        mouseEntryAttempted = false
    }

    fun onMouseTouchEvent(isUpOrCancel: Boolean) {
        isTouched = !isUpOrCancel
    }

    fun onMove(exceededTouchSlop: Boolean) {
        if (exceededTouchSlop) hasMoved = true
    }

    fun markMouseEntryAttempted() {
        mouseEntryAttempted = true
    }

    fun onLongPress(mouseActive: Boolean, positionLocked: Boolean): BallLongPressTransition {
        if (mouseActive || phase != BallGesturePhase.PRESSED || hasMoved) {
            return BallLongPressTransition.IGNORED
        }
        return if (positionLocked) {
            phase = BallGesturePhase.LONG_PRESS_CONSUMED
            BallLongPressTransition.EXECUTE_LOCKED_ACTION
        } else {
            phase = BallGesturePhase.DRAGGING
            BallLongPressTransition.START_DRAGGING
        }
    }

    fun canFireDetectorSingleTap(mouseActive: Boolean, immediateSingleTapMode: Boolean): Boolean =
        !mouseActive &&
            !immediateSingleTapMode &&
            (phase == BallGesturePhase.PRESSED || phase == BallGesturePhase.AWAITING_SINGLE_TAP_CONFIRM) &&
            !hasMoved

    fun markSingleTapConfirmed() {
        if (phase == BallGesturePhase.AWAITING_SINGLE_TAP_CONFIRM) {
            phase = BallGesturePhase.IDLE
        }
    }

    fun canFireDetectorDoubleTap(mouseActive: Boolean): Boolean =
        !mouseActive &&
            (phase == BallGesturePhase.PRESSED || phase == BallGesturePhase.AWAITING_SINGLE_TAP_CONFIRM) &&
            !hasMoved

    fun markDoubleTapConsumed() {
        phase = BallGesturePhase.DOUBLE_TAP_CONSUMED
    }

    fun canFireSwipeOrImmediateTap(): Boolean =
        phase == BallGesturePhase.PRESSED

    fun markImmediateSingleTapConsumed() {
        phase = BallGesturePhase.IMMEDIATE_TAP_CONSUMED
    }

    /** Preserves eligibility for the ~300ms delayed `GestureDetector.onSingleTapConfirmed` callback after ACTION_UP. */
    fun onUpAwaitingSingleTapConfirm() {
        phase = BallGesturePhase.AWAITING_SINGLE_TAP_CONFIRM
        isTouched = false
        mouseEntryAttempted = false
    }

    fun onMouseModeChanged(active: Boolean) {
        val suppressResidual = !active && isTouched
        phase = if (suppressResidual) BallGesturePhase.SUPPRESSED_UNTIL_UP else BallGesturePhase.IDLE
        if (!active) isTouched = false
        hasMoved = true
        mouseEntryAttempted = false
    }

    fun finishGesture() {
        phase = BallGesturePhase.IDLE
        isTouched = false
        mouseEntryAttempted = false
    }

    fun resetForCleanup() {
        phase = BallGesturePhase.IDLE
        isTouched = false
        hasMoved = false
        mouseEntryAttempted = false
    }
}
