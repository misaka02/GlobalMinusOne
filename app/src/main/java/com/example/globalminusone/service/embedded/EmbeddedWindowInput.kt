package com.example.globalminusone.service.embedded

import android.view.WindowManager.LayoutParams

/** Remote editors own focus; their normal system IME must appear above the output overlay. */
internal fun embeddedHostFocusFlags(current: Int, remoteInput: Boolean): Int {
    val cleared = current and LayoutParams.FLAG_NOT_FOCUSABLE.inv() and LayoutParams.FLAG_ALT_FOCUSABLE_IM.inv()
    return if (remoteInput) cleared or LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_ALT_FOCUSABLE_IM else cleared
}

internal fun applicationWindowInputFlags(current: Int, hidden: Boolean, remoteInput: Boolean): Int {
    val cleared = current and LayoutParams.FLAG_NOT_TOUCHABLE.inv()
    return if (hidden) (cleared and LayoutParams.FLAG_ALT_FOCUSABLE_IM.inv()) or
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE
    else embeddedHostFocusFlags(cleared, remoteInput)
}

/**
 * WindowManager focus & outside-touch flags for standalone floating application windows (`小窗`):
 * - `hidden == true`: invisible, non-touchable, non-focusable (`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE`).
 * - `hidden == false`: standalone floating windows MUST always retain `FLAG_NOT_FOCUSABLE |
 *   FLAG_NOT_TOUCH_MODAL | FLAG_WATCH_OUTSIDE_TOUCH` regardless of `windowFocused`, so Display-0
 *   taps, scrolling, IME input, and system Back gestures continue operating on the background screen
 *   uninterrupted. In-window back navigation is handled via the window header back action.
 * - When `remoteInput == true`, `FLAG_ALT_FOCUSABLE_IM` is also set alongside `FLAG_NOT_FOCUSABLE`
 *   (AOSP `LayoutParams.mayUseInputMethod == true` -> system IME appears above the overlay
 *   while the host overlay frame still never steals Display-0 focus).
 */
internal fun applicationWindowFocusFlags(
    current: Int,
    hidden: Boolean,
    remoteInput: Boolean,
    windowFocused: Boolean
): Int {
    val cleared = current and
        LayoutParams.FLAG_NOT_TOUCHABLE.inv() and
        LayoutParams.FLAG_NOT_FOCUSABLE.inv() and
        LayoutParams.FLAG_ALT_FOCUSABLE_IM.inv() and
        LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv() and
        LayoutParams.FLAG_NOT_TOUCH_MODAL.inv()
    if (hidden) {
        return cleared or LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE
    }
    @Suppress("UNUSED_VARIABLE")
    val keepUnusedParam = windowFocused
    val floating = cleared or
        LayoutParams.FLAG_NOT_FOCUSABLE or
        LayoutParams.FLAG_NOT_TOUCH_MODAL or
        LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    return if (remoteInput) {
        floating or LayoutParams.FLAG_ALT_FOCUSABLE_IM
    } else {
        floating
    }
}

/**
 * Determines whether an `ACTION_OUTSIDE` touch at `(rawX, rawY)` represents an outside tap
 * that should clear the active window highlight and GlobalMinusOne's custom Back target:
 * 1. Touching another visible floating window returns `false` (that sibling claims active state).
 * 2. Android `InputDispatcher` scrubs `ACTION_OUTSIDE` coordinates to `(0f, 0f)` for privacy,
 *    so `(0f, 0f)` outside another floating window MUST return `true` to release active state.
 * 3. Non-zero coordinates continue respecting edge-gesture zones and visible IME bounds.
 */
internal fun shouldOutsideTouchDefocusWindow(
    rawX: Float,
    rawY: Float,
    fullDisplayWidth: Int,
    fullDisplayHeight: Int,
    leftGestureEdgePx: Int,
    rightGestureEdgePx: Int,
    topSystemEdgePx: Int,
    bottomGestureEdgePx: Int,
    imeBottomPx: Int,
    insideAnotherVisibleWindow: Boolean = false
): Boolean {
    if (insideAnotherVisibleWindow) return false
    if (fullDisplayWidth <= 0 || fullDisplayHeight <= 0) return false
    if (rawX == 0f && rawY == 0f) return true
    if (rawX < leftGestureEdgePx || rawX > fullDisplayWidth - rightGestureEdgePx) return false
    if (rawY < topSystemEdgePx || rawY > fullDisplayHeight - bottomGestureEdgePx) return false
    if (imeBottomPx > 0 && rawY >= fullDisplayHeight - imeBottomPx) return false
    return true
}
