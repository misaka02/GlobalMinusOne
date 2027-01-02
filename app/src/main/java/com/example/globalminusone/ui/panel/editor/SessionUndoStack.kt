package com.example.globalminusone.ui.panel.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

internal const val DEFAULT_SESSION_UNDO_LIMIT: Int = 20

/**
 * Pure bounded snapshot undo/redo stack for live inspector sessions (default capacity: 20 steps).
 * Supports gesture coalescing so a continuous slider drag consumes at most one undo step,
 * drops no-op gestures that return to their starting value, and auto-recovers if an interrupted
 * gesture leaves `inGesture` unpaired before a subsequent discrete mutation.
 */
@Stable
internal class SessionUndoStack<T>(
    val maxSteps: Int = DEFAULT_SESSION_UNDO_LIMIT
) {
    private val history = ArrayDeque<T>()
    private val redoHistory = ArrayDeque<T>()
    private var revision by mutableIntStateOf(0)
    private var inGesture: Boolean = false
    private var gestureBaseline: T? = null
    private var gestureMoved: Boolean = false
    private var gesturePushedEntry: Boolean = false
    private var lastGestureAfter: T? = null

    init {
        require(maxSteps > 0) { "maxSteps must be positive" }
    }

    val size: Int
        get() {
            revision
            return history.size
        }

    val redoSize: Int
        get() {
            revision
            return redoHistory.size
        }

    val canUndo: Boolean
        get() {
            revision
            return history.isNotEmpty()
        }

    val canRedo: Boolean
        get() {
            revision
            return redoHistory.isNotEmpty()
        }

    /** Records [snapshot] onto the undo stack if it differs from the current top entry. */
    fun push(snapshot: T): Boolean {
        if (history.lastOrNull() == snapshot) return false
        if (history.size >= maxSteps) {
            history.removeFirst()
        }
        history.addLast(snapshot)
        redoHistory.clear()
        revision++
        return true
    }

    /** Starts a continuous gesture (such as dragging a slider) anchored at [baseline]. */
    fun beginGesture(baseline: T) {
        if (inGesture) {
            // Auto-finalize any orphaned previous gesture before starting a new one.
            endGesture(lastGestureAfter)
        }
        inGesture = true
        gestureBaseline = baseline
        gestureMoved = false
        gesturePushedEntry = false
        lastGestureAfter = baseline
    }

    /**
     * Records a mutation from [before] to [after].
     * While a continuous gesture is active, consecutive chained mutations (`before == lastGestureAfter`)
     * coalesce into one undo step; if an unpaired gesture was interrupted (with or without movement)
     * and a disjoint mutation arrives (`before != lastGestureAfter`), the stale gesture is closed
     * automatically so discrete edits are never silently swallowed or paired with stale baselines.
     */
    fun recordMutation(before: T, after: T): Boolean {
        if (before == after) return false
        if (inGesture) {
            if (lastGestureAfter != before) {
                endGesture(lastGestureAfter)
            } else if (gestureMoved) {
                lastGestureAfter = after
                return false
            } else {
                val baseline = gestureBaseline ?: before
                val pushed = push(baseline)
                gestureMoved = true
                gesturePushedEntry = pushed
                lastGestureAfter = after
                return pushed
            }
        }
        return push(before)
    }

    /**
     * Explicitly records a discrete (non-slider) mutation, closing any stale unpaired gesture first.
     */
    fun recordDiscreteMutation(before: T, after: T): Boolean {
        if (before == after) return false
        if (inGesture) endGesture(lastGestureAfter)
        return push(before)
    }

    /**
     * Ends an active gesture. If this gesture pushed an entry and the final [current] value matches
     * that pushed baseline, the redundant no-op entry is removed from the top of the stack.
     */
    fun endGesture(current: T? = null) {
        val settled = current ?: lastGestureAfter
        if (inGesture && gesturePushedEntry && settled != null && history.lastOrNull() == settled) {
            history.removeLastOrNull()
            revision++
        }
        resetGestureState()
    }

    /** Pops the most recent snapshot without recording a redo target (legacy compatibility). */
    fun undo(): T? {
        resetGestureState()
        val popped = history.removeLastOrNull() ?: return null
        revision++
        return popped
    }

    /** Pops the most recent snapshot and pushes [current] onto the redo stack. */
    fun undo(current: T): T? {
        resetGestureState()
        val popped = history.removeLastOrNull() ?: return null
        if (redoHistory.lastOrNull() != current) {
            if (redoHistory.size >= maxSteps) redoHistory.removeFirst()
            redoHistory.addLast(current)
        }
        revision++
        return popped
    }

    /** Restores the most recently undone snapshot and pushes [current] back onto the undo stack. */
    fun redo(current: T): T? {
        resetGestureState()
        val restored = redoHistory.removeLastOrNull() ?: return null
        if (history.lastOrNull() != current) {
            if (history.size >= maxSteps) history.removeFirst()
            history.addLast(current)
        }
        revision++
        return restored
    }

    /** Pops the most recent snapshot only when [apply] succeeds; preserves stack intact on write failure. */
    fun undoIfApplied(apply: (T) -> Boolean): Boolean {
        val target = history.lastOrNull() ?: return false
        if (!apply(target)) return false
        resetGestureState()
        history.removeLastOrNull()
        revision++
        return true
    }

    /** Pops undo and records [current] for redo only when [apply] succeeds; preserves both stacks on failure. */
    fun undoIfApplied(current: T, apply: (T) -> Boolean): Boolean {
        val target = history.lastOrNull() ?: return false
        if (!apply(target)) return false
        resetGestureState()
        history.removeLastOrNull()
        if (redoHistory.lastOrNull() != current) {
            if (redoHistory.size >= maxSteps) redoHistory.removeFirst()
            redoHistory.addLast(current)
        }
        revision++
        return true
    }

    /** Pops redo and records [current] for undo only when [apply] succeeds; preserves both stacks on failure. */
    fun redoIfApplied(current: T, apply: (T) -> Boolean): Boolean {
        val target = redoHistory.lastOrNull() ?: return false
        if (!apply(target)) return false
        resetGestureState()
        redoHistory.removeLastOrNull()
        if (history.lastOrNull() != current) {
            if (history.size >= maxSteps) history.removeFirst()
            history.addLast(current)
        }
        revision++
        return true
    }

    fun peekOrNull(): T? {
        revision
        return history.lastOrNull()
    }

    fun clear() {
        resetGestureState()
        if (history.isNotEmpty() || redoHistory.isNotEmpty()) {
            history.clear()
            redoHistory.clear()
            revision++
        }
    }

    private fun resetGestureState() {
        inGesture = false
        gestureBaseline = null
        gestureMoved = false
        gesturePushedEntry = false
        lastGestureAfter = null
    }
}

@Composable
internal fun <T> rememberSessionUndoStack(
    key: Any? = Unit,
    maxSteps: Int = DEFAULT_SESSION_UNDO_LIMIT
): SessionUndoStack<T> = remember(key, maxSteps) { SessionUndoStack(maxSteps = maxSteps) }
