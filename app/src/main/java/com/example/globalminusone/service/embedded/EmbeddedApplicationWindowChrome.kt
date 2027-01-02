package com.example.globalminusone.service.embedded

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import com.example.globalminusone.browser.EmbeddedRenderSurfaceMode
import com.example.globalminusone.browser.EmbeddedWindowRenderConfig
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.style.LightOverlayChromeTokens
import com.example.globalminusone.data.style.OverlayChromeTokens
import com.example.globalminusone.data.style.ResolvedPanelStyle
import kotlin.math.roundToInt

internal enum class FloatingChromeIcon {
    BACK, MINIMIZE, MORE, CLOSE, RESIZE_GRIP, RESIZE_GRIP_LEFT, FULLSCREEN, DOCK_LEFT, DOCK_RIGHT, FLOAT_BUBBLE, LOCK_RATIO, PAN
}

internal class FloatingChromeViewRefs(
    val root: View,
    val frameDrawable: GradientDrawable,
    val borderDrawable: GradientDrawable,
    val columnLayout: LinearLayout,
    val headerLayout: LinearLayout,
    val headerHandleView: View,
    val titleLabel: TextView,
    val headerButtons: List<ImageView>,
    val headerDivider: View,
    val footerBar: View,
    val footerDivider: View,
    val contentHintLabel: TextView,
    val resizeLeftHandleView: ImageView,
    val resizeHandleView: ImageView
)

internal const val MENU_ACTION_TOGGLE_MINIMIZE = 1
internal const val MENU_ACTION_OPEN_FULLSCREEN = 2
internal const val MENU_ACTION_SELECT_ZOOM = 3
internal const val MENU_ACTION_TOGGLE_PAN = 4
internal const val MENU_ACTION_TOGGLE_RATIO = 5
internal const val MENU_ACTION_FLOAT_ICON = 6
internal const val MENU_ACTION_DOCK_LEFT = 7
internal const val MENU_ACTION_DOCK_RIGHT = 8
internal const val MENU_ACTION_CLOSE_WINDOW = 9
internal const val MENU_ACTION_SELECT_RENDER_MODE = 10
internal const val MENU_ACTION_SELECT_RENDER_SCALE = 11
internal const val MENU_ACTION_SELECT_WINDOW_ALPHA = 12

internal fun interface FloatingMenuHandler {
    fun onAction(action: Int, value: Float)
}

internal class FloatingMenuState(
    val appLabel: String,
    val minimized: Boolean,
    val mode: ApplicationWindowMode,
    val currentZoom: Float,
    val movingContent: Boolean,
    val showAspectRatioToggle: Boolean,
    val aspectRatioLocked: Boolean,
    val renderConfig: EmbeddedWindowRenderConfig = EmbeddedWindowRenderConfig()
)

private const val DEFAULT_EMBEDDED_ACCENT_ARGB: Int = 0xFF3B82F6.toInt()

internal fun resolveEmbeddedOverlayTokens(panelStyle: ResolvedPanelStyle?): Pair<OverlayChromeTokens, Int> =
    if (panelStyle != null) {
        panelStyle.overlayTokens to panelStyle.accentArgb.toInt()
    } else {
        LightOverlayChromeTokens to DEFAULT_EMBEDDED_ACCENT_ARGB
    }

internal fun createFloatingChromeButton(
    themed: Context,
    density: Float,
    icon: FloatingChromeIcon,
    widthDp: Int,
    heightDp: Int,
    description: String,
    onClick: (View) -> Unit
): ImageView {
    val pxW = (widthDp * density).roundToInt()
    val pxH = (heightDp * density).roundToInt()
    val padH = (9 * density).roundToInt()
    val padV = ((heightDp - 18).coerceAtLeast(8) * density / 2f).roundToInt()
    val mask = GradientDrawable().apply { cornerRadius = 10f * density; setColor(Color.WHITE) }
    val ripple = RippleDrawable(ColorStateList.valueOf(Color.argb(46, 128, 138, 152)), null, mask)
    return ImageView(themed).apply {
        setImageDrawable(FloatingChromeIconDrawable(icon, density))
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(padH, padV, padH, padV)
        contentDescription = description
        isFocusable = false
        background = ripple
        layoutParams = LinearLayout.LayoutParams(pxW, pxH)
        setOnClickListener(onClick)
    }
}

internal fun createFloatingHeaderHandle(themed: Context, density: Float): View {
    val bg = GradientDrawable().apply { cornerRadius = 99f * density; setColor(Color.GRAY) }
    return View(themed).apply {
        background = bg
        val w = (4 * density).roundToInt().coerceAtLeast(3)
        val h = (14 * density).roundToInt()
        layoutParams = LinearLayout.LayoutParams(w, h).apply {
            marginStart = (10 * density).roundToInt()
            marginEnd = (6 * density).roundToInt()
        }
    }
}

internal fun applyFloatingWindowChromeStyle(
    refs: FloatingChromeViewRefs,
    panelStyle: ResolvedPanelStyle?,
    focused: Boolean,
    hidden: Boolean,
    appLabel: String,
    density: Float
) {
    val (tokens, accentArgb) = resolveEmbeddedOverlayTokens(panelStyle)
    val chromeBg = tokens.elevatedSurfaceArgb.toInt()
    val dividerColor = tokens.dividerArgb.toInt()
    val fgColor = if (focused) tokens.textPrimaryArgb.toInt() else tokens.textSecondaryArgb.toInt()
    val strokePx = ((if (focused) 1.8f else 1f) * density).roundToInt().coerceAtLeast(1)

    refs.frameDrawable.setColor(tokens.sheetBgArgb.toInt())
    refs.borderDrawable.setStroke(strokePx, if (focused) accentArgb else tokens.borderArgb.toInt())
    refs.columnLayout.setBackgroundColor(tokens.sheetBgArgb.toInt())
    refs.headerLayout.setBackgroundColor(chromeBg)
    refs.footerBar.setBackgroundColor(chromeBg)
    refs.headerDivider.setBackgroundColor(dividerColor)
    refs.footerDivider.setBackgroundColor(dividerColor)
    (refs.headerHandleView.background as? GradientDrawable)?.setColor(if (focused) accentArgb else tokens.handleArgb.toInt())
    refs.titleLabel.text = appLabel
    refs.titleLabel.setTextColor(fgColor)
    refs.contentHintLabel.setTextColor(tokens.textSecondaryArgb.toInt())
    styleChromeActionButtons(refs, tokens, focused, fgColor, accentArgb)
    refs.root.elevation = if (hidden) 0f else ((if (focused) 12 else 4) * density)
}

private fun styleChromeActionButtons(
    refs: FloatingChromeViewRefs,
    tokens: OverlayChromeTokens,
    focused: Boolean,
    fgColor: Int,
    accentArgb: Int
) {
    val dangerArgb = tokens.dangerArgb.toInt()
    val rippleList = ColorStateList.valueOf(tokens.chipBgArgb.toInt())
    refs.headerButtons.forEach { btn ->
        val isClose = btn.contentDescription?.toString()?.startsWith("关闭") == true
        (btn.drawable as? FloatingChromeIconDrawable)?.setTintColor(if (isClose && focused) dangerArgb else fgColor)
        (btn.background as? RippleDrawable)?.setColor(rippleList)
    }
    val gripColor = if (focused) accentArgb else tokens.textSecondaryArgb.toInt()
    (refs.resizeLeftHandleView.drawable as? FloatingChromeIconDrawable)?.setTintColor(gripColor)
    (refs.resizeHandleView.drawable as? FloatingChromeIconDrawable)?.setTintColor(gripColor)
}

internal class FloatingAppIconDrawer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outerRect = RectF()
    private val innerRect = RectF()
    private val outerPath = Path()
    private val edgeRadii = FloatArray(8)

    fun draw(
        canvas: Canvas,
        width: Int,
        height: Int,
        density: Float,
        mode: ApplicationWindowMode,
        panelStyle: ResolvedPanelStyle?,
        appIcon: Drawable?,
        label: String,
        pressed: Boolean
    ) {
        val tokens = panelStyle?.overlayTokens ?: LightOverlayChromeTokens
        val accentArgb = panelStyle?.accentArgb?.toInt() ?: DEFAULT_EMBEDDED_ACCENT_ARGB
        val bg = tokens.elevatedSurfaceArgb.toInt()
        val border = tokens.borderArgb.toInt()
        val fg = tokens.textPrimaryArgb.toInt()
        val scale = if (pressed) 0.93f else 1f
        val saveCount = canvas.save()
        canvas.scale(scale, scale, width / 2f, height / 2f)

        val inset = 1.2f * density
        outerRect.set(inset, inset, width - inset, height - inset)
        val edge = mode == ApplicationWindowMode.LEFT_EDGE || mode == ApplicationWindowMode.RIGHT_EDGE
        populateBubblePath(outerRect, edge, mode == ApplicationWindowMode.LEFT_EDGE, density)

        paint.style = Paint.Style.FILL
        paint.color = bg
        canvas.drawPath(outerPath, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (1.2f * density).coerceAtLeast(1.5f)
        paint.color = border
        canvas.drawPath(outerPath, paint)

        if (!edge) {
            paint.color = accentArgb
            paint.alpha = 180
            paint.strokeWidth = (1.5f * density).coerceAtLeast(1.5f)
            val innerInset = inset + 2.2f * density
            innerRect.set(innerInset, innerInset, width - innerInset, height - innerInset)
            canvas.drawOval(innerRect, paint)
            paint.alpha = 255
        } else {
            paint.style = Paint.Style.FILL
            paint.color = accentArgb
            val barW = 3f * density
            val barH = (height * 0.34f).coerceAtLeast(12f * density)
            val barTop = (height - barH) / 2f
            val barLeft = if (mode == ApplicationWindowMode.LEFT_EDGE) width - barW - 3.5f * density else 3.5f * density
            innerRect.set(barLeft, barTop, barLeft + barW, barTop + barH)
            canvas.drawRoundRect(innerRect, barW, barW, paint)
        }

        drawAppIconInside(canvas, width, height, density, edge, mode, appIcon, label, fg, paint)
        canvas.restoreToCount(saveCount)
    }

    private fun populateBubblePath(rect: RectF, edge: Boolean, isLeftEdge: Boolean, density: Float) {
        outerPath.reset()
        if (!edge) {
            val r = minOf(rect.width(), rect.height()) / 2f
            outerPath.addRoundRect(rect, r, r, Path.Direction.CW)
            return
        }
        val r = 16f * density
        if (isLeftEdge) {
            edgeRadii[0] = 0f; edgeRadii[1] = 0f; edgeRadii[2] = r; edgeRadii[3] = r
            edgeRadii[4] = r; edgeRadii[5] = r; edgeRadii[6] = 0f; edgeRadii[7] = 0f
        } else {
            edgeRadii[0] = r; edgeRadii[1] = r; edgeRadii[2] = 0f; edgeRadii[3] = 0f
            edgeRadii[4] = 0f; edgeRadii[5] = 0f; edgeRadii[6] = r; edgeRadii[7] = r
        }
        outerPath.addRoundRect(rect, edgeRadii, Path.Direction.CW)
    }
}

internal fun drawThemedFloatingAppIcon(
    canvas: Canvas,
    width: Int,
    height: Int,
    density: Float,
    mode: ApplicationWindowMode,
    panelStyle: ResolvedPanelStyle?,
    appIcon: Drawable?,
    label: String,
    pressed: Boolean
) {
    FloatingAppIconDrawer().draw(canvas, width, height, density, mode, panelStyle, appIcon, label, pressed)
}

private fun drawAppIconInside(
    canvas: Canvas, width: Int, height: Int, density: Float, edge: Boolean,
    mode: ApplicationWindowMode, appIcon: Drawable?, label: String, fgColor: Int, paint: Paint
) {
    val targetPx = ((if (edge) 20 else 34) * density).roundToInt()
    val pad = (6 * density).roundToInt()
    val size = minOf(targetPx, width - pad, height - pad).coerceAtLeast(1)
    val shiftX = when (mode) {
        ApplicationWindowMode.LEFT_EDGE -> -(2 * density).roundToInt()
        ApplicationWindowMode.RIGHT_EDGE -> (2 * density).roundToInt()
        else -> 0
    }
    val left = ((width - size) / 2 + shiftX).coerceIn(2, (width - size - 2).coerceAtLeast(2))
    val top = (height - size) / 2
    if (appIcon != null) {
        appIcon.setBounds(left, top, left + size, top + size)
        appIcon.draw(canvas)
    } else {
        paint.style = Paint.Style.FILL; paint.color = fgColor
        paint.textSize = 15f * density; paint.textAlign = Paint.Align.CENTER
        val cy = height / 2f - (paint.ascent() + paint.descent()) / 2f
        canvas.drawText(label.take(1), left + size / 2f, cy, paint)
    }
}

internal fun resolveFloatingMenuMaxHeightPx(
    displayHeightPx: Int,
    maxAvailableHeightPx: Int,
    density: Float
): Int {
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val marginPx = (16 * safeDensity).roundToInt()
    val safeDisplay = displayHeightPx.coerceAtLeast(1)
    val displayCap = (safeDisplay * 0.78f).roundToInt().coerceAtLeast(1)
    val availableCap = if (maxAvailableHeightPx > 0) {
        (maxAvailableHeightPx - marginPx).coerceAtLeast(1)
    } else {
        displayCap
    }
    return minOf(displayCap, availableCap).coerceAtLeast(1)
}

internal fun showFloatingWindowActionMenu(
    themed: Context, anchor: View, density: Float, panelStyle: ResolvedPanelStyle?,
    state: FloatingMenuState, handler: FloatingMenuHandler
): PopupWindow? {
    if (!anchor.isAttachedToWindow || anchor.windowToken == null) return null
    val (tokens, accentArgb) = resolveEmbeddedOverlayTokens(panelStyle)
    val card = buildMenuCardContainer(themed, density, tokens)
    val holder = arrayOfNulls<PopupWindow>(1)
    val dispatch: (Int, Float) -> Unit = { action, zoom -> holder[0]?.dismiss(); handler.onAction(action, zoom) }
    val fg = tokens.textPrimaryArgb.toInt()

    card.addView(buildMenuHeaderLabel(themed, density, state.appLabel, tokens))
    if (!state.minimized) {
        val zoomVals = floatArrayOf(1f, 1.25f, 1.5f, 2f)
        card.addView(buildChipRow(
            themed, density, 0, 6, arrayOf("适配", "125%", "150%", "200%"),
            BooleanArray(4) { i -> kotlin.math.abs(state.currentZoom - zoomVals[i]) < 0.05f },
            IntArray(4) { MENU_ACTION_SELECT_ZOOM }, zoomVals, tokens, accentArgb, dispatch
        ))
        if (state.currentZoom > 1f) {
            card.addView(buildMenuActionRow(
                themed, density, tokens, FloatingChromeIcon.PAN,
                if (state.movingContent) "退出移动画面" else "移动画面", fg, MENU_ACTION_TOGGLE_PAN, dispatch
            ))
        }
        if (state.showAspectRatioToggle) {
            card.addView(buildMenuActionRow(
                themed, density, tokens, FloatingChromeIcon.LOCK_RATIO,
                if (state.aspectRatioLocked) "自由比例（应用重排）" else "锁定比例（完整画布）",
                fg, MENU_ACTION_TOGGLE_RATIO, dispatch
            ))
        }
        card.addView(buildMenuDivider(themed, density, tokens))
        appendRenderControlSections(card, themed, density, tokens, accentArgb, state, dispatch)
        card.addView(buildMenuDivider(themed, density, tokens))
    }
    card.addView(buildMenuActionRow(
        themed, density, tokens, FloatingChromeIcon.MINIMIZE,
        if (state.minimized) "还原小窗" else "缩成悬浮图标", fg, MENU_ACTION_TOGGLE_MINIMIZE, dispatch
    ))
    card.addView(buildMenuActionRow(
        themed, density, tokens, FloatingChromeIcon.FULLSCREEN, "切回全屏打开", accentArgb, MENU_ACTION_OPEN_FULLSCREEN, dispatch
    ))
    card.addView(buildChipRow(
        themed, density, 4, 4, arrayOf("贴左侧", "悬浮图标", "贴右侧"),
        booleanArrayOf(
            state.mode == ApplicationWindowMode.LEFT_EDGE,
            state.mode == ApplicationWindowMode.ICON,
            state.mode == ApplicationWindowMode.RIGHT_EDGE
        ),
        intArrayOf(MENU_ACTION_DOCK_LEFT, MENU_ACTION_FLOAT_ICON, MENU_ACTION_DOCK_RIGHT),
        floatArrayOf(0f, 0f, 0f), tokens, accentArgb, dispatch
    ))
    card.addView(buildMenuDivider(themed, density, tokens))
    card.addView(buildMenuActionRow(
        themed, density, tokens, FloatingChromeIcon.CLOSE, "关闭小窗", tokens.dangerArgb.toInt(), MENU_ACTION_CLOSE_WINDOW, dispatch
    ))

    val popupWidth = (240 * density).roundToInt()
    val xOff = -(popupWidth - anchor.width).coerceAtLeast(0)
    val yOff = (4 * density).roundToInt()
    card.measure(
        View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    )
    val measuredHeight = card.measuredHeight
    val scrollHost = ScrollView(themed).apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }
    val popup = PopupWindow(scrollHost, popupWidth, LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
        holder[0] = this
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        isOutsideTouchable = true
        elevation = 12f * density
    }
    val maxAvail = runCatchingCancellable { popup.getMaxAvailableHeight(anchor, yOff) }.getOrDefault(0)
    val maxHeightPx = resolveFloatingMenuMaxHeightPx(
        displayHeightPx = themed.resources.displayMetrics.heightPixels,
        maxAvailableHeightPx = maxAvail,
        density = density
    )
    val overflows = measuredHeight > maxHeightPx
    scrollHost.isVerticalScrollBarEnabled = overflows
    scrollHost.isScrollbarFadingEnabled = !overflows
    if (overflows) {
        popup.height = maxHeightPx
    }
    return runCatchingCancellable {
        popup.showAsDropDown(anchor, xOff, yOff)
        popup
    }.onFailure { err ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.EMBEDDED,
            "EMBEDDED_MENU_SHOW_FAIL",
            "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
        )
    }.getOrNull()
}

private fun appendRenderControlSections(
    card: LinearLayout,
    themed: Context,
    density: Float,
    tokens: OverlayChromeTokens,
    accentArgb: Int,
    state: FloatingMenuState,
    dispatch: (Int, Float) -> Unit
) {
    val cfg = state.renderConfig.sanitized()
    val autoCompatActive = cfg.surfaceMode == EmbeddedRenderSurfaceMode.SURFACE_VIEW &&
        cfg.effectiveSurfaceMode(state.currentZoom) == EmbeddedRenderSurfaceMode.TEXTURE_VIEW
    card.addView(buildMenuSectionCaption(
        themed, density,
        if (autoCompatActive) "渲染引擎（缩放/半透明时自动兼容）" else "渲染引擎",
        tokens
    ))
    card.addView(buildChipRow(
        themed, density, 0, 4, arrayOf("兼容（推荐）", "零拷贝（试验）"),
        booleanArrayOf(
            cfg.surfaceMode == EmbeddedRenderSurfaceMode.TEXTURE_VIEW,
            cfg.surfaceMode == EmbeddedRenderSurfaceMode.SURFACE_VIEW
        ),
        intArrayOf(MENU_ACTION_SELECT_RENDER_MODE, MENU_ACTION_SELECT_RENDER_MODE),
        floatArrayOf(1f, 0f), tokens, accentArgb, dispatch
    ))
    card.addView(buildMenuSectionCaption(themed, density, "虚拟屏分辨率", tokens))
    val scalePresets = EmbeddedWindowRenderConfig.RENDER_SCALE_PRESETS
    card.addView(buildChipRow(
        themed, density, 0, 4, arrayOf("60% 流畅", "75% 均衡", "100% 原生"),
        BooleanArray(scalePresets.size) { i -> kotlin.math.abs(cfg.renderScale - scalePresets[i]) < 0.04f },
        IntArray(scalePresets.size) { MENU_ACTION_SELECT_RENDER_SCALE },
        scalePresets, tokens, accentArgb, dispatch
    ))
    card.addView(buildMenuSectionCaption(themed, density, "窗口透明度", tokens))
    val alphaPresets = EmbeddedWindowRenderConfig.WINDOW_ALPHA_PRESETS
    card.addView(buildChipRow(
        themed, density, 0, 6, arrayOf("55%", "70%", "85%", "100%"),
        BooleanArray(alphaPresets.size) { i -> kotlin.math.abs(cfg.windowAlpha - alphaPresets[i]) < 0.04f },
        IntArray(alphaPresets.size) { MENU_ACTION_SELECT_WINDOW_ALPHA },
        alphaPresets, tokens, accentArgb, dispatch
    ))
}

private fun buildMenuSectionCaption(themed: Context, density: Float, textValue: String, tokens: OverlayChromeTokens) =
    TextView(themed).apply {
        text = textValue
        textSize = 10.5f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setTextColor(tokens.textSecondaryArgb.toInt())
        val ph = (6 * density).roundToInt()
        setPadding(ph, (3 * density).roundToInt(), ph, (2 * density).roundToInt())
    }

private fun buildMenuCardContainer(themed: Context, density: Float, tokens: OverlayChromeTokens) =
    LinearLayout(themed).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = 16f * density; setColor(tokens.sheetBgArgb.toInt())
            setStroke((1f * density).roundToInt().coerceAtLeast(1), tokens.borderArgb.toInt())
        }
        outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true
        val p = (8 * density).roundToInt(); setPadding(p, p, p, p)
    }

private fun buildMenuHeaderLabel(themed: Context, density: Float, label: String, tokens: OverlayChromeTokens) =
    TextView(themed).apply {
        text = label; textSize = 11.5f; maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setTextColor(tokens.textSecondaryArgb.toInt())
        val ph = (8 * density).roundToInt()
        setPadding(ph, (4 * density).roundToInt(), ph, (6 * density).roundToInt())
    }

private fun buildChipRow(
    themed: Context, density: Float, topDp: Int, bottomDp: Int,
    labels: Array<String>, active: BooleanArray, actions: IntArray, zooms: FloatArray,
    tokens: OverlayChromeTokens, accentArgb: Int, dispatch: (Int, Float) -> Unit
): LinearLayout = LinearLayout(themed).apply {
    orientation = LinearLayout.HORIZONTAL
    val pH = (2 * density).roundToInt()
    setPadding(pH, (topDp * density).roundToInt(), pH, (bottomDp * density).roundToInt())
    for (idx in labels.indices) {
        val isActive = active[idx]
        val act = actions[idx]
        val zm = zooms[idx]
        addView(TextView(themed).apply {
            text = labels[idx]; textSize = 11f; gravity = Gravity.CENTER
            setTextColor(if (isActive) Color.WHITE else tokens.textPrimaryArgb.toInt())
            background = GradientDrawable().apply {
                cornerRadius = 10f * density
                setColor(if (isActive) accentArgb else tokens.chipBgArgb.toInt())
            }
            setPadding(0, (6 * density).roundToInt(), 0, (6 * density).roundToInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = (4 * density).roundToInt()
            }
            setOnClickListener { dispatch(act, zm) }
        })
    }
}

private fun buildMenuActionRow(
    themed: Context, density: Float, tokens: OverlayChromeTokens,
    icon: FloatingChromeIcon, label: String, tintColor: Int,
    actionId: Int, dispatch: (Int, Float) -> Unit
): LinearLayout = LinearLayout(themed).apply {
    val mask = GradientDrawable().apply { cornerRadius = 10f * density; setColor(Color.WHITE) }
    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
    background = RippleDrawable(ColorStateList.valueOf(tokens.chipBgArgb.toInt()), null, mask)
    val ph = (8 * density).roundToInt(); val pv = (9 * density).roundToInt(); setPadding(ph, pv, ph, pv)
    setOnClickListener { dispatch(actionId, 0f) }
    addView(ImageView(themed).apply {
        setImageDrawable(FloatingChromeIconDrawable(icon, density, tintColor))
        val s = (16 * density).roundToInt()
        layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = (8 * density).roundToInt() }
    })
    addView(TextView(themed).apply { text = label; textSize = 13f; setTextColor(tintColor) })
}

private fun buildMenuDivider(themed: Context, density: Float, tokens: OverlayChromeTokens) = View(themed).apply {
    setBackgroundColor(tokens.dividerArgb.toInt())
    layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, (1f * density).roundToInt().coerceAtLeast(1)
    ).apply { topMargin = (3 * density).roundToInt(); bottomMargin = (3 * density).roundToInt() }
}

internal class FloatingChromeIconDrawable(
    private val icon: FloatingChromeIcon,
    private val density: Float,
    initialTint: Int = Color.BLACK
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = initialTint
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.9f * density
    }

    fun setTintColor(color: Int) {
        if (paint.color == color) return
        paint.color = color
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = minOf(b.width(), b.height()).coerceAtLeast(1).toFloat()
        val s = size / 24f
        val save = canvas.save()
        canvas.translate(b.left + (b.width() - size) / 2f, b.top + (b.height() - size) / 2f)
        paint.strokeWidth = (1.9f * density).coerceAtLeast(2.2f)
        when (icon) {
            FloatingChromeIcon.BACK -> drawLines(canvas, s, 15f, 6f, 9f, 12f, 9f, 12f, 15f, 18f)
            FloatingChromeIcon.MINIMIZE -> drawLines(canvas, s, 6f, 12f, 18f, 12f)
            FloatingChromeIcon.MORE -> {
                paint.style = Paint.Style.FILL
                listOf(6f, 12f, 18f).forEach { cy -> canvas.drawCircle(12f * s, cy * s, 1.65f * s, paint) }
                paint.style = Paint.Style.STROKE
            }
            FloatingChromeIcon.CLOSE -> drawLines(canvas, s, 6.5f, 6.5f, 17.5f, 17.5f, 17.5f, 6.5f, 6.5f, 17.5f)
            FloatingChromeIcon.RESIZE_GRIP -> drawLines(canvas, s, 19f, 11f, 11f, 19f, 19f, 15.5f, 15.5f, 19f)
            FloatingChromeIcon.RESIZE_GRIP_LEFT -> drawLines(canvas, s, 5f, 11f, 13f, 19f, 5f, 15.5f, 8.5f, 19f)
            FloatingChromeIcon.FULLSCREEN -> drawLines(
                canvas, s,
                5f, 9f, 5f, 5f, 5f, 5f, 9f, 5f,
                15f, 5f, 19f, 5f, 19f, 5f, 19f, 9f,
                5f, 15f, 5f, 19f, 5f, 19f, 9f, 19f,
                15f, 19f, 19f, 19f, 19f, 19f, 19f, 15f
            )
            FloatingChromeIcon.DOCK_LEFT -> {
                drawLines(canvas, s, 4f, 5f, 4f, 19f); drawLines(canvas, s, 18f, 12f, 9f, 12f, 13f, 8f, 9f, 12f, 13f, 16f)
            }
            FloatingChromeIcon.DOCK_RIGHT -> {
                drawLines(canvas, s, 20f, 5f, 20f, 19f); drawLines(canvas, s, 6f, 12f, 15f, 12f, 11f, 8f, 15f, 12f, 11f, 16f)
            }
            FloatingChromeIcon.FLOAT_BUBBLE -> canvas.drawCircle(12f * s, 12f * s, 7f * s, paint)
            FloatingChromeIcon.LOCK_RATIO -> canvas.drawRoundRect(
                RectF(4.5f * s, 6.5f * s, 19.5f * s, 17.5f * s), 2.5f * s, 2.5f * s, paint
            )
            FloatingChromeIcon.PAN -> drawLines(
                canvas, s, 12f, 4f, 12f, 20f, 4f, 12f, 20f, 12f,
                9f, 7f, 12f, 4f, 15f, 7f, 12f, 4f,
                9f, 17f, 12f, 20f, 15f, 17f, 12f, 20f
            )
        }
        canvas.restoreToCount(save)
    }

    private fun drawLines(canvas: Canvas, s: Float, vararg pts: Float) {
        var i = 0
        while (i + 3 < pts.size) {
            canvas.drawLine(pts[i] * s, pts[i + 1] * s, pts[i + 2] * s, pts[i + 3] * s, paint)
            i += 4
        }
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Android API")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
