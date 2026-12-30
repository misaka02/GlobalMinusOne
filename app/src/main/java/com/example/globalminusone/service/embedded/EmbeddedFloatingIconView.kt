package com.example.globalminusone.service.embedded

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.example.globalminusone.data.style.ResolvedPanelStyle
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Floating bubble / edge-docked tab view representing a minimized embedded application window.
 * Supports tap-to-restore, long-press action menu, and drag-to-edge docking.
 */
internal class EmbeddedFloatingIconView(
    themed: Context,
    private val density: Float,
    private val label: String,
    private val modeProvider: () -> ApplicationWindowMode,
    private val panelStyleProvider: () -> ResolvedPanelStyle?,
    private val boundsProvider: () -> ApplicationWindowRect,
    private val onRestore: () -> Unit,
    private val onShowMenu: (View) -> Unit,
    private val onMoveIcon: (x: Int, y: Int) -> Unit,
    private val onFinishIconMove: () -> Unit
) : View(themed) {
    var drawable: Drawable? = null
    private val iconDrawer = FloatingAppIconDrawer()
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var dragged = false
    private var longPressed = false
    private var touchPressed = false
    private val slop = ViewConfiguration.get(themed).scaledTouchSlop
    private val longPress = Runnable {
        if (!dragged) {
            longPressed = true
            performLongClick()
        }
    }

    init {
        isClickable = true
        isFocusable = false
        setOnClickListener { onRestore() }
        setOnLongClickListener {
            onShowMenu(this)
            true
        }
        elevation = (6 * density).roundToInt().toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        iconDrawer.draw(
            canvas = canvas,
            width = width,
            height = height,
            density = density,
            mode = modeProvider(),
            panelStyle = panelStyleProvider(),
            appIcon = drawable,
            label = label,
            pressed = touchPressed
        )
    }

    private fun setTouchPressed(pressed: Boolean) {
        if (touchPressed != pressed) {
            touchPressed = pressed
            invalidate()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                setTouchPressed(true)
                downX = event.rawX
                downY = event.rawY
                val bounds = boundsProvider()
                startX = bounds.x
                startY = bounds.y
                dragged = false
                longPressed = false
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!longPressed && (dragged || hypot(dx, dy) > slop)) {
                    dragged = true
                    setTouchPressed(false)
                    removeCallbacks(longPress)
                    onMoveIcon(startX + dx.roundToInt(), startY + dy.roundToInt())
                }
            }
            MotionEvent.ACTION_UP -> {
                setTouchPressed(false)
                removeCallbacks(longPress)
                if (dragged) onFinishIconMove() else if (!longPressed) performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                setTouchPressed(false)
                removeCallbacks(longPress)
                if (dragged) onFinishIconMove()
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPress)
        super.onDetachedFromWindow()
    }
}
