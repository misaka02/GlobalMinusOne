package com.example.globalminusone.service.overlay

import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.view.WindowInsetsCompat
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.policy.MAX_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.MIN_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.buildActivePanelSession
import com.example.globalminusone.data.policy.edgeSpotSlotKey
import com.example.globalminusone.data.policy.expandEdgeSpotPositions
import com.example.globalminusone.data.policy.parseSpotIdFromEdgeSlotKey
import com.example.globalminusone.data.policy.resolveEffectiveGeometryTheme
import com.example.globalminusone.data.policy.resolveEffectiveTriggerSpots
import com.example.globalminusone.data.policy.resolveScenarioTriggerProtection
import com.example.globalminusone.data.policy.resolveSpotOpenAnchor
import com.example.globalminusone.data.policy.spotToSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToTriggerConfig
import com.example.globalminusone.data.updateTriggerSpot
import com.example.globalminusone.screenassistant.ExtractedSubImageCandidate
import com.example.globalminusone.service.accessibility.AccessibilityMouseController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job

/** Minimal host contract needed by [TriggerOverlayCoordinator] from [OverlayService]. */
internal interface TriggerOverlayCoordinatorHost {
    val serviceContext: Context
    val windowManager: WindowManager
    val repository: MinusOneRepository
    val panelHost: PanelWindowHost<*, *>
    val panelAttached: Boolean
    val panelViewForInsets: View?
    val panelVisibleNow: Boolean
    val openProgress: Float
    val destroying: Boolean
    val authorizationPending: Boolean
    val panelClosing: Boolean
    var activeSide: TriggerSide
    var activeAnchor: PanelAnchor
    val accessibilityMouse: AccessibilityMouseController?
    fun getScreenSize(): Pair<Int, Int>
    fun setOpenProgress(progress: Float)
    fun setActiveSession(session: ActivePanelSession)
    fun preparePanelForDragging(): Boolean
    fun onEdgeDragFinished() {}
    fun animateOpenPanelSession(session: ActivePanelSession, initialVelocity: Float = 0f)
    fun animateClosePanel(initialVelocity: Float = 0f)
    fun performTickHaptic(useSystemVibrate: Boolean = false)
    fun executeGestureAction(
        action: GestureAction,
        defaultPanelSide: TriggerSide,
        onOpenPanelAnchor: ((PanelAnchor) -> Unit)? = null,
        onOpenPanelSide: (TriggerSide) -> Unit
    ): Boolean
    fun launchIdleFade(block: suspend CoroutineScope.() -> Unit): Job
    fun resolveAccessibilityTarget(): AccessibilityWindowTarget?
    fun isPausedNow(): Boolean
    fun logFailure(message: String, failure: Throwable)
}

/**
 * Owns multi-spot edge-trigger and floating-ball overlay window slots, visibility reconciliation,
 * and per-spot gesture adapters so multiple triggers and independent panel sessions coexist cleanly.
 */
internal class TriggerOverlayCoordinator(private val host: TriggerOverlayCoordinatorHost) {
    private val context: Context get() = host.serviceContext
    private val repository: MinusOneRepository get() = host.repository

    private val edgeSpotSlots = LinkedHashMap<String, AndroidManagedOverlaySlot<EdgeTriggerView>>()
    private val ballSpotSlots = LinkedHashMap<String, AndroidManagedOverlaySlot<SuspensionBallView>>()

    val ballView: SuspensionBallView?
        get() = ballSpotSlots.values.firstNotNullOfOrNull { it.view }

    fun hasActiveEdgeDrag(): Boolean = edgeSpotSlots.values.any { it.view?.isDraggingPanel == true }

    fun lastAccessibilityLayerError(): String? =
        edgeSpotSlots.values.firstNotNullOfOrNull { it.lastAccessibilityError }
            ?: ballSpotSlots.values.firstNotNullOfOrNull { it.lastAccessibilityError }

    fun areTriggersReady(config: TriggerConfig): Boolean {
        val state = repository.state.value
        if (!config.serviceEnabled) return true
        val enabledSpots = resolveEffectiveTriggerSpots(state).filter { it.enabled }
        return areTriggerSpotsAttached(
            spots = enabledSpots,
            isEdgeAttached = { id -> edgeSpotSlots[id]?.view?.isOverlayWindowAttached() == true },
            isBallAttached = { id -> ballSpotSlots[id]?.view?.isOverlayWindowAttached() == true }
        )
    }

    fun resetAccessibilityLayerFailures() {
        edgeSpotSlots.values.forEach { it.resetAccessibilityFailure() }
        ballSpotSlots.values.forEach { it.resetAccessibilityFailure() }
    }

    fun publishOverlayLayerStatus() {
        repository.updateOverlayLayerStatus(
            collectMultiSpotOverlayLayerStatus(
                repository.state.value, host.panelHost, edgeSpotSlots,
                ballSpotSlots, isSystemAdvancedProtectionEnabled(context)
            )
        )
    }

    fun updateTriggerViews(configOverride: Configuration? = null) {
        if (host.destroying) return
        val state = repository.state.value
        val config = state.triggerConfig
        if (!config.serviceEnabled) { removeAll(); updateTriggerViewsVisibility(configOverride); publishOverlayLayerStatus(); return }
        val (screenWidth, screenHeight) = host.getScreenSize()
        val accTarget = host.resolveAccessibilityTarget()
        val edgeSpots = resolveEffectiveTriggerSpots(state).filter { it.enabled && it.spotType == TriggerSpotType.EDGE_BAR }
        val activeSlotKeys = HashSet<String>()
        val expandedEntries = ArrayList<Pair<TriggerSpotConfig, TriggerPosition>>(edgeSpots.size)
        edgeSpots.forEach { spot ->
            expandEdgeSpotPositions(spot).forEach { edge ->
                activeSlotKeys.add(edgeSpotSlotKey(spot.id, edge))
                expandedEntries.add(spot to edge)
            }
        }
        evictOverlaySlots(edgeSpotSlots, shouldRemove = { it !in activeSlotKeys }) { it.remove() }
        expandedEntries.forEach { (spot, edge) ->
            ensureOrUpdateEdgeTrigger(spot, edge, screenWidth, screenHeight, config, accTarget)
        }
        updateTriggerViewsVisibility(configOverride)
        publishOverlayLayerStatus()
    }

    fun recreateSuspensionBallAfterMouseFailure() {
        if (host.destroying || ballSpotSlots.values.none { it.view != null }) return
        evictOverlaySlots(ballSpotSlots) { it.remove() }
        updateSuspensionBallView()
        repository.setOverlayServiceRunning(host.panelAttached && areTriggersReady(repository.state.value.triggerConfig))
    }

    fun updateSuspensionBallView(configOverride: Configuration? = null) {
        if (host.destroying) return
        val state = repository.state.value
        val config = state.triggerConfig
        val ballSpots = if (config.serviceEnabled) {
            resolveEffectiveTriggerSpots(state).filter { it.enabled && it.spotType == TriggerSpotType.FLOATING_BALL }
        } else emptyList()
        val activeIds = ballSpots.mapTo(HashSet()) { it.id }
        evictOverlaySlots(ballSpotSlots, shouldRemove = { it !in activeIds }) { it.remove() }
        if (ballSpots.isEmpty()) {
            host.accessibilityMouse?.exit(); updateTriggerViewsVisibility(configOverride); publishOverlayLayerStatus(); return
        }
        if (ballSpots.none { spotToSuspensionBallConfig(it, state.suspensionBallConfig).mouseMode }) {
            host.accessibilityMouse?.exit()
        }
        val accTarget = host.resolveAccessibilityTarget()
        val (screenWidth, screenHeight) = host.getScreenSize()
        ballSpots.forEach { ensureOrUpdateBallSpot(it, state.suspensionBallConfig, screenWidth, screenHeight, accTarget) }
        updateTriggerViewsVisibility(configOverride); publishOverlayLayerStatus()
    }

    fun updateTriggerViewsVisibility(configOverride: Configuration? = null) {
        if (host.destroying) return
        val state = repository.state.value
        val currentPkg = repository.currentForegroundPackage.value
        val cfg = configOverride ?: context.resources.configuration
        val isLandscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
        val isLargeScreen = isLargeScreenConfiguration(cfg)
        val isExpanded = host.openProgress > 0f
        val panelVisibleNow = host.panelVisibleNow
        val autoClose = OverlayVisibilityPolicy.shouldAutoClosePanelInLandscape(
            state, isLandscape, isExpanded || panelVisibleNow, isLargeScreen
        )
        if (shouldAutoClosePanelDuringVisibilitySync(
                blacklistedOrAutoClose = OverlayVisibilityPolicy.isBlacklisted(state, currentPkg) || autoClose,
                panelVisibleNow = panelVisibleNow,
                panelClosing = host.panelClosing,
                hasActiveEdgeDrag = hasActiveEdgeDrag()
            )
        ) {
            host.animateClosePanel()
        }
        val signals = ScenarioConditionMonitor.readSignalsIfNeeded(context, state, currentPkg, isLandscape)
        val paused = host.isPausedNow()
        val spotsById = resolveEffectiveTriggerSpots(state).associateBy { it.id }
        val shouldShowSpot: (TriggerSpotConfig?) -> Boolean = { spot ->
            !host.authorizationPending && spot != null && spot.enabled &&
                OverlayVisibilityPolicy.shouldShowTrigger(
                    state, currentPkg, isLandscape, isExpanded, signals = signals,
                    isTempPaused = paused, isLargeScreen = isLargeScreen, spotLandscapeBehavior = spot.landscapeBehavior
                )
        }
        syncSlotVisibilityMap(edgeSpotSlots, spotsById, shouldShowSpot, host)
        syncSlotVisibilityMap(ballSpotSlots, spotsById, shouldShowSpot, host)
    }

    fun collectFloatingOrbObstructions(): List<ExtractedSubImageCandidate> =
        ballSpotSlots.values.mapIndexedNotNull { idx, slot ->
            val ball = slot.view ?: return@mapIndexedNotNull null
            if (!ball.isAttachedToWindow || ball.visibility != View.VISIBLE || ball.width <= 0 || ball.height <= 0) {
                return@mapIndexedNotNull null
            }
            val loc = IntArray(2)
            ball.getLocationOnScreen(loc)
            ExtractedSubImageCandidate(
                id = "self_orb_$idx",
                leftPx = loc[0].coerceAtLeast(0),
                topPx = loc[1].coerceAtLeast(0),
                rightPx = (loc[0] + ball.width).coerceAtLeast(loc[0] + 1),
                bottomPx = (loc[1] + ball.height).coerceAtLeast(loc[1] + 1),
                sourceTag = "本机悬浮球",
                confidence = 1f
            )
        }

    fun updateBallLayout(view: View, params: WindowManager.LayoutParams) {
        val slot = ballSpotSlots.values.firstOrNull { it.view === view } ?: return
        slot.updateLayout(view, params)
    }

    fun removeAll() {
        evictOverlaySlots(edgeSpotSlots) { it.remove() }
        evictOverlaySlots(ballSpotSlots) { it.remove() }
    }

    private fun ensureOrUpdateEdgeTrigger(
        spot: TriggerSpotConfig,
        safeEdge: TriggerPosition,
        screenWidth: Int,
        screenHeight: Int,
        baseConfig: TriggerConfig,
        accessibilityTarget: AccessibilityWindowTarget?
    ) {
        val slotKey = edgeSpotSlotKey(spot.id, safeEdge)
        val slot = edgeSpotSlots.getOrPut(slotKey) {
            AndroidManagedOverlaySlot(context, host.windowManager) { v -> v.updateGestureExclusion(false) }
        }
        if (slot.view != null && slot.view?.position != safeEdge && !slot.remove()) return
        val projected = spotToTriggerConfig(spot, baseConfig, edgeOverride = safeEdge)
        val params = getTriggerLayoutParams(safeEdge, screenWidth, screenHeight, projected)
        val edgeHost = createEdgeSpotHost(spot.id, safeEdge)
        slot.sync(
            highestOverlay = repository.state.value.advancedConfig.highestOverlayLevel,
            accessibilityTarget = accessibilityTarget,
            params = params,
            createView = { ctx ->
                EdgeTriggerView(ctx, safeEdge, edgeHost).apply {
                    if (host.authorizationPending) visibility = View.GONE
                }
            },
            onAfterUpdate = {
                it.invalidate()
                it.updateGestureExclusion(it.visibility == View.VISIBLE)
            },
            onFailure = { host.logFailure("Cannot register EdgeTriggerView for ${spot.id}/$safeEdge", it) }
        )
    }

    private fun ensureOrUpdateBallSpot(
        spot: TriggerSpotConfig,
        baseBall: SuspensionBallConfig,
        screenWidth: Int,
        screenHeight: Int,
        accessibilityTarget: AccessibilityWindowTarget?
    ) {
        val sbConfig = spotToSuspensionBallConfig(spot, baseBall)
        val geom = computeBallWindowGeometry(
            screenWidth, screenHeight, sbConfig.radiusDp,
            context.resources.displayMetrics.density, sbConfig.posXPercent, sbConfig.posYPercent
        )
        val params = WindowManager.LayoutParams(
            geom.windowSizePx, geom.windowSizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.START or Gravity.TOP
            x = geom.windowX
            y = geom.windowY
        }
        host.accessibilityMouse?.preserveClickFlags(params)
        val slot = ballSpotSlots.getOrPut(spot.id) {
            AndroidManagedOverlaySlot(context, host.windowManager) { it.cleanup() }
        }
        val ballHost = createBallSpotHost(spot.id)
        val previous = slot.view
        if (previous != null && shouldPreserveBallWindowPosition(previous.isSnapAnimating, previous.isManuallyDragging)) {
            (previous.layoutParams as? WindowManager.LayoutParams)?.let { currentLp ->
                params.x = currentLp.x
                params.y = currentLp.y
            }
        }
        val active = slot.sync(
            highestOverlay = repository.state.value.advancedConfig.highestOverlayLevel,
            accessibilityTarget = accessibilityTarget,
            params = params,
            createView = { ctx -> SuspensionBallView(ctx, ballHost).apply { visibility = View.GONE } },
            onFailure = { host.logFailure("Cannot register suspension ball window ${spot.id}", it) }
        )
        active?.let {
            it.updateBreatheMode(sbConfig.breatheMode)
            it.invalidate()
            if (it !== previous) it.scheduleIdleFade()
        }
    }

    private fun getTriggerLayoutParams(
        position: TriggerPosition,
        screenWidth: Int,
        screenHeight: Int,
        config: TriggerConfig,
        callbackInsets: WindowInsetsCompat? = null
    ): WindowManager.LayoutParams {
        val pkg = repository.currentForegroundPackage.value
        val st = repository.state.value
        val narrow = resolveScenarioTriggerProtection(
            st, pkg, ScenarioConditionMonitor.readSignalsIfNeeded(context, st, pkg)
        ).narrowEdgeWidth
        return buildEdgeTriggerWindowLayoutParams(
            position, screenWidth, screenHeight, context.resources.displayMetrics.density,
            config, host.windowManager, host.panelViewForInsets, callbackInsets, narrow
        )
    }

    private fun createEdgeSpotHost(spotId: String, physicalEdge: TriggerPosition): EdgeTriggerHost =
        SpotEdgeTriggerHost(spotId, physicalEdge, context, repository, host, edgeSpotSlots) { pos, sw, sh, cfg, ins ->
            getTriggerLayoutParams(pos, sw, sh, cfg, ins)
        }

    private fun createBallSpotHost(spotId: String): SuspensionBallHost = object : SuspensionBallHost {
        override val suspensionBallConfig: SuspensionBallConfig
            get() = repository.state.value.let { st ->
                resolveSpotOrFallback(st, spotId)?.let { spotToSuspensionBallConfig(it, st.suspensionBallConfig) }
                    ?: st.suspensionBallConfig
            }
        override val triggerConfig: TriggerConfig
            get() = repository.state.value.let { st ->
                val spotMinSwipe = resolveSpotOrFallback(st, spotId)?.minimumSwipeDistanceDp
                if (spotMinSwipe != null) {
                    st.triggerConfig.copy(
                        minimumSwipeDistanceDp = spotMinSwipe.coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP)
                    )
                } else {
                    st.triggerConfig
                }
            }
        override val destroying: Boolean get() = host.destroying
        override val mouseActive: Boolean? get() = host.accessibilityMouse?.active
        override fun enterMouse(view: View): Boolean? = host.accessibilityMouse?.enter(view)
        override fun exitMouse() { host.accessibilityMouse?.exit() }
        override fun onMouseTouch(event: MotionEvent): Boolean? = host.accessibilityMouse?.onTouch(event)
        override fun launchIdleFade(block: suspend CoroutineScope.() -> Unit): Job = host.launchIdleFade(block)
        override fun savePosition(xPercent: Float, yPercent: Float) {
            if (repository.state.value.triggerSpots.isNotEmpty()) {
                repository.updateTriggerSpot(spotId, ignoreLock = true) {
                    it.copy(ballPosXPercent = xPercent, ballPosYPercent = yPercent)
                }
            } else {
                repository.updateSuspensionBallConfig { it.copy(posXPercent = xPercent, posYPercent = yPercent) }
            }
        }
        override fun getScreenSize(): Pair<Int, Int> = host.getScreenSize()
        override fun performTickHaptic(useSystemVibrate: Boolean) = host.performTickHaptic(useSystemVibrate)
        override fun executeGestureAction(
            action: GestureAction, defaultPanelSide: TriggerSide,
            onOpenPanelAnchor: ((PanelAnchor) -> Unit)?, onOpenPanelSide: (TriggerSide) -> Unit
        ): Boolean = host.executeGestureAction(action, defaultPanelSide, onOpenPanelAnchor, onOpenPanelSide)
        override fun animateOpenPanel(side: TriggerSide) = animateOpenPanelAnchor(PanelAnchor.fromTriggerSide(side))
        override fun animateOpenPanelAnchor(anchor: PanelAnchor) {
            val st = repository.state.value
            host.animateOpenPanelSession(buildActivePanelSession(st, resolveSpotOrFallback(st, spotId), anchor), 0f)
        }
        override fun updateBallLayout(view: View, params: WindowManager.LayoutParams) {
            ballSpotSlots[spotId]?.updateLayout(view, params)
        }
    }
}

internal class SpotEdgeTriggerHost(
    private val spotId: String,
    private val physicalEdge: TriggerPosition,
    private val context: Context,
    private val repository: MinusOneRepository,
    private val host: TriggerOverlayCoordinatorHost,
    private val edgeSpotSlots: Map<String, AndroidManagedOverlaySlot<EdgeTriggerView>>,
    private val layoutParamsBuilder: (TriggerPosition, Int, Int, TriggerConfig, WindowInsetsCompat?) -> WindowManager.LayoutParams
) : EdgeTriggerHost {
    private var selectedFollowAnchor: PanelAnchor? = null

    private fun syncSpotSession(anchor: PanelAnchor) {
        selectedFollowAnchor = anchor
        host.activeAnchor = anchor
        host.activeSide = anchor.toLegacyTriggerSide(host.activeSide)
        val st = repository.state.value
        host.setActiveSession(buildActivePanelSession(st, resolveSpotOrFallback(st, spotId), anchor))
    }

    private fun effectiveAnchor(): PanelAnchor = selectedFollowAnchor ?: host.activeAnchor

    override val triggerConfig: TriggerConfig
        get() = repository.state.value.let { st ->
            resolveSpotOrFallback(st, spotId)?.let { spotToTriggerConfig(it, st.triggerConfig, edgeOverride = physicalEdge) }
                ?: st.triggerConfig
        }
    override val panelWidthPercent: Int get() = repository.state.value.themeConfig.panelWidthPercent
    override val forceSecondSlide: Boolean get() = evaluateSpotForceSecondSlide(context, repository, spotId)
    override val foregroundPackage: String get() = repository.currentForegroundPackage.value
    override val isDestroying: Boolean get() = host.destroying
    override var activeSide: TriggerSide
        get() = host.activeSide
        set(value) { syncSpotSession(PanelAnchor.fromTriggerSide(value)) }
    override var activeAnchor: PanelAnchor
        get() = effectiveAnchor()
        set(value) { syncSpotSession(value) }
    override fun setOpenProgress(progress: Float) = host.setOpenProgress(progress)
    override fun getScreenSize(): Pair<Int, Int> = host.getScreenSize()
    override fun resolveTriggerOpenSide(position: TriggerPosition, action: GestureAction?): TriggerSide =
        resolveTriggerOpenAnchor(position, action).toLegacyTriggerSide(host.activeSide)
    override fun resolveTriggerOpenAnchor(position: TriggerPosition, action: GestureAction?): PanelAnchor =
        repository.state.value.let { st ->
            resolveSpotOrFallback(st, spotId)?.let { resolveSpotOpenAnchor(it, action, effectiveAnchor(), triggeredEdge = position) }
                ?: OverlayVisibilityPolicy.resolveTriggerOpenAnchor(st.triggerConfig.defaultShowSide, position, action, effectiveAnchor())
        }
    override fun resolveFollowPanelDimensions(): Pair<Float, Float> =
        computeSpotFollowDimensions(context, repository, host, spotId, effectiveAnchor())
    override fun preparePanelForDragging(): Boolean {
        val anchor = effectiveAnchor()
        syncSpotSession(anchor)
        return host.preparePanelForDragging()
    }
    override fun onEdgeDragFinished() {
        selectedFollowAnchor = null
        host.onEdgeDragFinished()
    }
    override fun animateOpenPanel(side: TriggerSide, initialVelocity: Float) = animateOpenPanelAnchor(
        resolveSpotOrFallback(repository.state.value, spotId)?.let {
            resolveSpotOpenAnchor(it, null, PanelAnchor.fromTriggerSide(side), triggeredEdge = physicalEdge)
        } ?: PanelAnchor.fromTriggerSide(side), initialVelocity
    )
    override fun animateOpenPanelAnchor(anchor: PanelAnchor, initialVelocity: Float) {
        selectedFollowAnchor = null
        val st = repository.state.value
        host.animateOpenPanelSession(buildActivePanelSession(st, resolveSpotOrFallback(st, spotId), anchor), initialVelocity)
    }
    override fun animateClosePanel(initialVelocity: Float) {
        selectedFollowAnchor = null
        host.animateClosePanel(initialVelocity)
    }
    override fun performTickHaptic(useSystemVibrate: Boolean) = host.performTickHaptic(useSystemVibrate)
    override fun executeGestureAction(
        action: GestureAction, defaultPanelSide: TriggerSide,
        onOpenPanelAnchor: ((PanelAnchor) -> Unit)?, onOpenPanelSide: (TriggerSide) -> Unit
    ): Boolean = host.executeGestureAction(action, defaultPanelSide, onOpenPanelAnchor, onOpenPanelSide)
    override fun getTriggerLayoutParams(
        position: TriggerPosition, screenWidth: Int, screenHeight: Int, config: TriggerConfig, callbackInsets: WindowInsetsCompat?
    ): WindowManager.LayoutParams = layoutParamsBuilder(position, screenWidth, screenHeight, config, callbackInsets)
    override fun updateTriggerLayout(view: View, params: WindowManager.LayoutParams) {
        if (host.destroying) return
        val slot = (view as? EdgeTriggerView)?.let { ev -> edgeSpotSlots.values.firstOrNull { it.view === ev } }
        slot?.updateLayout(view, params)
    }
}

private fun syncSlotVisibilityMap(
    slots: Map<String, AndroidManagedOverlaySlot<out View>>,
    spotsById: Map<String, TriggerSpotConfig>,
    shouldShowSpot: (TriggerSpotConfig?) -> Boolean,
    host: TriggerOverlayCoordinatorHost
) {
    var anyBallVisible = false
    var hidMouseOwnerBall = false
    slots.forEach { (slotKey, slot) ->
        val view = slot.view ?: return@forEach
        val spotId = parseSpotIdFromEdgeSlotKey(slotKey)
        val activeEdgeDrag = (view as? EdgeTriggerView)?.isDraggingPanel == true
        val activeBallMotion = (view as? SuspensionBallView)?.let {
            shouldPreserveBallWindowPosition(it.isSnapAnimating, it.isManuallyDragging)
        } == true
        val show = shouldShowSpot(spotsById[spotId]) || activeEdgeDrag || activeBallMotion
        val mouseHide = host.accessibilityMouse?.keepBallHiddenForClick(view) == true
        if (view is SuspensionBallView) {
            if (show) anyBallVisible = true else if (mouseHide) hidMouseOwnerBall = true
        }
        applyEdgeOrBallVisibility(view, show, mouseHide) {}
    }
    if (slots.values.any { it.view is SuspensionBallView } && (hidMouseOwnerBall || !anyBallVisible)) {
        host.accessibilityMouse?.exit()
    }
}

private fun evaluateSpotForceSecondSlide(context: Context, repository: MinusOneRepository, spotId: String): Boolean {
    val st = repository.state.value
    val pkg = repository.currentForegroundPackage.value
    val cfg = context.resources.configuration
    val isLandscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
    val signals = ScenarioConditionMonitor.readSignalsIfNeeded(context, st, pkg, isLandscape)
    return resolveScenarioTriggerProtection(st, pkg, signals).forceSecondSlide ||
        OverlayVisibilityPolicy.shouldForceSecondSlideInLandscape(
            st, isLandscape, isLargeScreenConfiguration(cfg), resolveSpotOrFallback(st, spotId)?.landscapeBehavior
        )
}

private fun computeSpotFollowDimensions(
    context: Context,
    repository: MinusOneRepository,
    host: TriggerOverlayCoordinatorHost,
    spotId: String,
    anchor: PanelAnchor = host.activeAnchor
): Pair<Float, Float> {
    val (screenW, screenH) = host.getScreenSize()
    val cfg = context.resources.configuration
    val st = repository.state.value
    val session = buildActivePanelSession(st, resolveSpotOrFallback(st, spotId), anchor)
    val isLarge = isLargeScreenConfiguration(cfg)
    val theme = resolveSpotDisplayThemeForDrag(st, session, screenW > screenH && screenW > 0, isLarge)
    return resolveAnchorDimensionsPx(
        screenW, screenH, theme, anchor,
        context.resources.displayMetrics.density, cfg.smallestScreenWidthDp.toFloat(), isLarge
    )
}

private fun applyEdgeOrBallVisibility(
    view: View?,
    shouldShow: Boolean,
    keepBallHiddenForMouse: Boolean,
    onHideBall: () -> Unit
) {
    if (view == null) return
    if (shouldShow) {
        view.visibility = if (keepBallHiddenForMouse) View.INVISIBLE else View.VISIBLE
        (view as? EdgeTriggerView)?.updateGestureExclusion(true)
    } else {
        if (view is SuspensionBallView) onHideBall()
        view.visibility = View.GONE
        (view as? EdgeTriggerView)?.updateGestureExclusion(false)
    }
}

internal fun <K, S> evictOverlaySlots(
    slots: MutableMap<K, S>,
    shouldRemove: (K) -> Boolean = { true },
    removeSlot: (S) -> Boolean
): Int {
    var retainedCount = 0
    val iterator = slots.entries.iterator()
    while (iterator.hasNext()) {
        val (key, slot) = iterator.next()
        if (!shouldRemove(key)) continue
        if (removeSlot(slot)) {
            iterator.remove()
        } else {
            retainedCount += 1
        }
    }
    return retainedCount
}

internal fun shouldAutoClosePanelDuringVisibilitySync(
    blacklistedOrAutoClose: Boolean,
    panelVisibleNow: Boolean,
    panelClosing: Boolean,
    hasActiveEdgeDrag: Boolean
): Boolean = blacklistedOrAutoClose && panelVisibleNow && !panelClosing && !hasActiveEdgeDrag

internal fun shouldPreserveBallWindowPosition(
    isSnapAnimating: Boolean,
    isManuallyDragging: Boolean
): Boolean = isSnapAnimating || isManuallyDragging

private fun resolveSpotOrFallback(state: GlobalMinusOneState, spotId: String): TriggerSpotConfig? =
    resolveEffectiveTriggerSpots(state).firstOrNull { it.id == spotId }

private fun resolveSpotDisplayThemeForDrag(
    state: GlobalMinusOneState,
    session: ActivePanelSession,
    isLandscape: Boolean,
    isLargeScreen: Boolean
): ThemeConfig {
    val sub = session.boundSubPanelId?.let { id -> state.subPanels.firstOrNull { it.id == id } }
    if (sub != null) return resolveSubPanelTheme(state.themeConfig, sub, isLandscape, isLargeScreen)
    val base = when {
        isLandscape && session.landscapeGeometryOverride != null ->
            session.landscapeGeometryOverride.applyTo(state.themeConfig)
        session.geometryOverride != null -> session.geometryOverride.applyTo(state.themeConfig)
        else -> state.themeConfig
    }
    return resolveEffectiveGeometryTheme(base, isLandscape, isLargeScreen)
}
