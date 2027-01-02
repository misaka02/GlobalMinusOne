package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.DEFAULT_BALL_ALPHA
import com.example.globalminusone.data.policy.DEFAULT_BALL_POS_X_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_BALL_POS_Y_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MAX_SIDE_PULL_OFFSET_DP
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MIN_BALL_ALPHA
import com.example.globalminusone.data.policy.MIN_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MIN_SIDE_PULL_OFFSET_DP
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.sanitizeFiniteIn
import com.example.globalminusone.data.policy.spotToSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToTriggerConfig
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import kotlin.math.abs

internal const val DEFAULT_TRIGGER_WIDTH_PERCENT: Int = 3
internal const val DEFAULT_TRIGGER_HEIGHT_PERCENT: Int = 15
internal const val DEFAULT_TRIGGER_OFFSET_PERCENT: Int = 70
internal const val DEFAULT_BALL_RADIUS_DP: Int = 22

private const val FLOAT_DIFF_EPSILON = 0.001f

/** NaN- and Infinity-safe float difference check so repairing corrupt non-finite values is detected as dirty. */
internal fun floatsDiffer(a: Float, b: Float, epsilon: Float = FLOAT_DIFF_EPSILON): Boolean = when {
    a.isNaN() && b.isNaN() -> false
    !a.isFinite() || !b.isFinite() -> a != b
    else -> abs(a - b) > epsilon
}

internal data class MultiSpotDragProjection(
    val effectiveTrigger: TriggerConfig,
    val effectiveBall: SuspensionBallConfig,
    val onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit,
    val onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Unit,
    val enabledSpots: List<TriggerSpotConfig>,
    val selectedSpotId: String,
    val dirtySpotIds: Set<String>,
    val onSelectSpot: (String) -> Unit,
    val hasChangesForSelected: Boolean,
    val hasAnyChanges: Boolean,
    val onResetSelected: () -> Unit,
    val onResetSelectedToDefaults: () -> Unit,
    val onCommit: () -> Boolean
)

/**
 * Local draft session for [TriggerZoneDragOverlay]:
 * - Captures entry baselines per spot and reconciles external baseline updates without clobbering active local edits.
 * - Buffers all drags, edge, size, thickness, radius, and opacity adjustments locally until commit succeeds.
 * - Supports both session revert ([resetSelected]) and factory defaults ([resetSelectedToDefaults]).
 * - Cancelling discards all local drafts without mutating parent state.
 */
@Stable
internal class TriggerZoneOverlayDraftState(
    initialTrigger: TriggerConfig,
    initialBall: SuspensionBallConfig,
    initialTriggerSpots: List<TriggerSpotConfig>,
    private var multiSpotWritable: Boolean,
    initialSelectedSpotId: String? = null,
    initialSelectionRequestToken: Int = 0
) {
    private var lastExternalTrigger: TriggerConfig = initialTrigger
    private var lastExternalBall: SuspensionBallConfig = initialBall
    private var lastExternalSpots: List<TriggerSpotConfig> = initialTriggerSpots
    private var lastMultiSpotWritable: Boolean = multiSpotWritable

    private var baselineTrigger: TriggerConfig = initialTrigger
    private var baselineBall: SuspensionBallConfig = initialBall
    private val initialEnabledSpots: List<TriggerSpotConfig> =
        if (multiSpotWritable) initialTriggerSpots.filter { it.enabled }.distinctBy { it.id } else emptyList()
    private var baselineSpotsById: MutableMap<String, TriggerSpotConfig> =
        initialEnabledSpots.associateByTo(LinkedHashMap()) { it.id }

    private val initialCleanSpotId: String? = initialSelectedSpotId?.takeIf { it.isNotBlank() }
    private var lastSelectionRequestKey: Pair<Int, String?> = initialSelectionRequestToken to initialCleanSpotId
    private var pendingSelectionSpotId: String? =
        initialCleanSpotId?.takeUnless { target -> initialEnabledSpots.any { it.id == target } }

    var draftTrigger by mutableStateOf(initialTrigger)
        private set
    var draftBall by mutableStateOf(initialBall)
        private set
    var draftSpots by mutableStateOf(initialEnabledSpots)
        private set
    var selectedSpotId by mutableStateOf(
        resolveInitialSelectedSpotId(initialEnabledSpots, initialCleanSpotId)
    )
        private set

    val isMultiSpotMode: Boolean get() = multiSpotWritable && draftSpots.isNotEmpty()

    /**
     * Reconciles external repository changes (such as backup restore or spot toggles) while the HUD
     * is open: clean drafts adopt the new baseline immediately, while locally edited drafts preserve
     * the user's in-progress geometry adjustments on top of the updated external baseline.
     */
    fun syncExternalBaseline(
        rawTrigger: TriggerConfig,
        rawBall: SuspensionBallConfig,
        rawTriggerSpots: List<TriggerSpotConfig>,
        multiSpotWritable: Boolean
    ) {
        if (
            rawTrigger == lastExternalTrigger &&
            rawBall == lastExternalBall &&
            rawTriggerSpots == lastExternalSpots &&
            multiSpotWritable == lastMultiSpotWritable
        ) {
            return
        }
        val wasMultiSpot = isMultiSpotMode
        val triggerWasDirty = triggerGeometryDiffers(baselineTrigger, draftTrigger)
        val ballWasDirty = ballGeometryDiffers(baselineBall, draftBall)
        val oldTriggerWay = baselineTrigger.triggerWay

        lastExternalTrigger = rawTrigger
        lastExternalBall = rawBall
        lastExternalSpots = rawTriggerSpots
        lastMultiSpotWritable = multiSpotWritable
        this.multiSpotWritable = multiSpotWritable

        baselineTrigger = rawTrigger
        baselineBall = rawBall
        draftTrigger = if (!triggerWasDirty || oldTriggerWay != rawTrigger.triggerWay) {
            rawTrigger
        } else {
            mergeEditedTriggerOnto(rawTrigger, draftTrigger)
        }
        draftBall = if (!ballWasDirty) {
            rawBall
        } else {
            mergeEditedBallOnto(rawBall, draftBall)
        }

        val nextEnabled = if (multiSpotWritable) rawTriggerSpots.filter { it.enabled }.distinctBy { it.id } else emptyList()
        val nextBaselines = LinkedHashMap<String, TriggerSpotConfig>(nextEnabled.size)
        val nextDrafts = nextEnabled.map { extSpot ->
            nextBaselines[extSpot.id] = extSpot
            val oldBase = baselineSpotsById[extSpot.id]
            val oldDraft = draftSpots.firstOrNull { it.id == extSpot.id }
            if (shouldPreserveSpotDraft(wasMultiSpot, oldBase, oldDraft, extSpot)) {
                mergeEditedSpotOnto(extSpot, oldDraft!!)
            } else {
                extSpot
            }
        }
        baselineSpotsById = nextBaselines
        draftSpots = nextDrafts
        val pendingTarget = pendingSelectionSpotId
        if (pendingTarget != null && pendingTarget in nextBaselines) {
            selectedSpotId = pendingTarget
            pendingSelectionSpotId = null
        } else if (selectedSpotId !in nextBaselines) {
            selectedSpotId = nextDrafts.firstOrNull()?.id.orEmpty()
        }
    }

    private fun shouldPreserveSpotDraft(
        wasMultiSpot: Boolean,
        oldBase: TriggerSpotConfig?,
        oldDraft: TriggerSpotConfig?,
        extSpot: TriggerSpotConfig
    ): Boolean {
        if (!wasMultiSpot || oldBase == null || oldDraft == null) return false
        return oldBase.spotType == extSpot.spotType && spotGeometryDiffers(oldBase, oldDraft)
    }

    val selectedSpot: TriggerSpotConfig?
        get() = if (isMultiSpotMode) {
            draftSpots.firstOrNull { it.id == selectedSpotId } ?: draftSpots.firstOrNull()
        } else {
            null
        }

    val effectiveTrigger: TriggerConfig
        get() {
            val spot = selectedSpot ?: return draftTrigger
            return if (spot.spotType == TriggerSpotType.FLOATING_BALL) {
                baselineTrigger.copy(triggerWay = TriggerWay.SUSPENSION_BALL)
            } else {
                spotToTriggerConfig(spot, baselineTrigger)
            }
        }

    val effectiveBall: SuspensionBallConfig
        get() {
            val spot = selectedSpot ?: return draftBall
            return spotToSuspensionBallConfig(spot, baselineBall)
        }

    fun selectSpot(spotId: String) {
        if (draftSpots.any { it.id == spotId }) {
            selectedSpotId = spotId
            pendingSelectionSpotId = null
        }
    }

    fun selectSpotIfPresent(spotId: String?) {
        val target = spotId?.takeIf { it.isNotBlank() } ?: return
        selectSpot(target)
    }

    /**
     * Applies an external initial-selection request at most once per `(token, spotId)` pair.
     * Never depends on [draftSpots] mutations from local edits, so dragging or tweaking any other
     * spot can never bounce focus back to the initial spot.
     */
    fun applySelectionRequest(selectionRequestToken: Int, spotId: String?) {
        val cleanTarget = spotId?.takeIf { it.isNotBlank() }
        val requestKey = selectionRequestToken to cleanTarget
        if (requestKey == lastSelectionRequestKey) return
        lastSelectionRequestKey = requestKey
        if (cleanTarget == null) {
            pendingSelectionSpotId = null
            return
        }
        if (draftSpots.any { it.id == cleanTarget }) {
            selectedSpotId = cleanTarget
            pendingSelectionSpotId = null
        } else {
            pendingSelectionSpotId = cleanTarget
        }
    }

    fun dirtySpotIds(): Set<String> {
        if (!isMultiSpotMode) return emptySet()
        return draftSpots.mapNotNullTo(LinkedHashSet()) { spot ->
            val base = baselineSpotsById[spot.id]
            if (base != null && spotGeometryDiffers(base, spot)) spot.id else null
        }
    }

    fun updateSelectedTrigger(transform: (TriggerConfig) -> TriggerConfig) {
        val spot = selectedSpot
        if (spot == null) {
            val next = sanitizeTriggerDraft(transform(draftTrigger))
            draftTrigger = next
            return
        }
        val nextCfg = sanitizeTriggerDraft(transform(spotToTriggerConfig(spot, baselineTrigger)))
        draftSpots = draftSpots.map { cur ->
            if (cur.id != spot.id) cur else cur.copy(
                edge = nextCfg.triggerPosition,
                touchOffsetPercent = nextCfg.touchOffsetPercent,
                touchHeightPercent = nextCfg.touchHeightPercent,
                touchWidthPercent = nextCfg.touchWidthPercent,
                touchVisible = nextCfg.touchVisible,
                touchAlpha = nextCfg.touchAlpha,
                touchColorHex = nextCfg.touchColorHex,
                sidePullHorizontalOffsetDp = nextCfg.sidePullHorizontalOffsetDp
            )
        }
    }

    fun updateSelectedBall(transform: (SuspensionBallConfig) -> SuspensionBallConfig) {
        val spot = selectedSpot
        if (spot == null) {
            draftBall = sanitizeBallDraft(transform(draftBall))
            return
        }
        val nextBall = sanitizeBallDraft(transform(spotToSuspensionBallConfig(spot, baselineBall)))
        draftSpots = draftSpots.map { cur ->
            if (cur.id != spot.id) cur else cur.copy(
                ballPosXPercent = nextBall.posXPercent,
                ballPosYPercent = nextBall.posYPercent,
                ballRadiusDp = nextBall.radiusDp,
                ballAlpha = nextBall.alpha
            )
        }
    }

    fun hasChangesForSelected(): Boolean {
        val spot = selectedSpot
        if (spot == null) {
            return if (draftTrigger.triggerWay == TriggerWay.SUSPENSION_BALL) {
                ballGeometryDiffers(baselineBall, draftBall)
            } else {
                triggerGeometryDiffers(baselineTrigger, draftTrigger)
            }
        }
        val base = baselineSpotsById[spot.id] ?: return false
        return spotGeometryDiffers(base, spot)
    }

    fun hasAnyChanges(): Boolean {
        if (!isMultiSpotMode) return hasChangesForSelected()
        return draftSpots.any { spot ->
            val base = baselineSpotsById[spot.id]
            base != null && spotGeometryDiffers(base, spot)
        }
    }

    fun resetSelected() {
        val spot = selectedSpot
        if (spot == null) {
            if (draftTrigger.triggerWay == TriggerWay.SUSPENSION_BALL) {
                draftBall = draftBall.copy(
                    posXPercent = baselineBall.posXPercent,
                    posYPercent = baselineBall.posYPercent,
                    radiusDp = baselineBall.radiusDp,
                    alpha = baselineBall.alpha
                )
            } else {
                draftTrigger = draftTrigger.withPosition(baselineTrigger.triggerPosition).withTouchGeometry(
                    offsetPercent = baselineTrigger.touchOffsetPercent,
                    heightPercent = baselineTrigger.touchHeightPercent,
                    widthPercent = baselineTrigger.touchWidthPercent
                ).copy(
                    touchVisible = baselineTrigger.touchVisible,
                    touchAlpha = baselineTrigger.touchAlpha,
                    touchColorHex = baselineTrigger.touchColorHex,
                    sidePullHorizontalOffsetDp = baselineTrigger.sidePullHorizontalOffsetDp
                ).syncLegacyMirrors()
            }
            return
        }
        val base = baselineSpotsById[spot.id] ?: return
        draftSpots = draftSpots.map { cur -> if (cur.id == spot.id) base else cur }
    }

    /** Resets the currently selected trigger zone or ball to canonical default geometry & opacity. */
    fun resetSelectedToDefaults() {
        val spot = selectedSpot
        if (spot == null) {
            if (draftTrigger.triggerWay == TriggerWay.SUSPENSION_BALL) {
                draftBall = draftBall.copy(
                    posXPercent = DEFAULT_BALL_POS_X_PERCENT,
                    posYPercent = DEFAULT_BALL_POS_Y_PERCENT,
                    radiusDp = DEFAULT_BALL_RADIUS_DP,
                    alpha = DEFAULT_BALL_ALPHA
                )
            } else {
                draftTrigger = draftTrigger.withTouchGeometry(
                    offsetPercent = DEFAULT_TRIGGER_OFFSET_PERCENT,
                    heightPercent = DEFAULT_TRIGGER_HEIGHT_PERCENT,
                    widthPercent = DEFAULT_TRIGGER_WIDTH_PERCENT
                ).copy(
                    touchVisible = true,
                    touchAlpha = DEFAULT_TOUCH_ALPHA,
                    touchColorHex = com.example.globalminusone.service.overlay.DEFAULT_EDGE_TRIGGER_COLOR_HEX,
                    sidePullHorizontalOffsetDp = -1
                ).syncLegacyMirrors()
            }
            return
        }
        draftSpots = draftSpots.map { cur ->
            if (cur.id != spot.id) cur
            else if (cur.spotType == TriggerSpotType.FLOATING_BALL) {
                cur.copy(
                    ballPosXPercent = DEFAULT_BALL_POS_X_PERCENT,
                    ballPosYPercent = DEFAULT_BALL_POS_Y_PERCENT,
                    ballRadiusDp = DEFAULT_BALL_RADIUS_DP,
                    ballAlpha = DEFAULT_BALL_ALPHA
                )
            } else {
                cur.copy(
                    touchOffsetPercent = DEFAULT_TRIGGER_OFFSET_PERCENT,
                    touchHeightPercent = DEFAULT_TRIGGER_HEIGHT_PERCENT,
                    touchWidthPercent = DEFAULT_TRIGGER_WIDTH_PERCENT,
                    touchVisible = true,
                    touchAlpha = DEFAULT_TOUCH_ALPHA,
                    touchColorHex = com.example.globalminusone.service.overlay.DEFAULT_EDGE_TRIGGER_COLOR_HEX,
                    sidePullHorizontalOffsetDp = -1
                )
            }
        }
    }

    fun commit(
        onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Boolean,
        onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Boolean,
        onUpdateTriggerSpot: ((String, (TriggerSpotConfig) -> TriggerSpotConfig) -> Boolean)?,
        onUpdateTriggerSpotsBatch: ((Map<String, (TriggerSpotConfig) -> TriggerSpotConfig>) -> Boolean)? = null
    ): Boolean {
        if (!isMultiSpotMode) {
            return commitSingleSpot(onUpdateTrigger, onUpdateBall)
        }
        return commitMultiSpots(onUpdateTriggerSpot, onUpdateTriggerSpotsBatch)
    }

    private fun commitSingleSpot(
        onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Boolean,
        onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Boolean
    ): Boolean {
        if (draftTrigger.triggerWay == TriggerWay.SUSPENSION_BALL) {
            if (!ballGeometryDiffers(baselineBall, draftBall)) return true
            val target = sanitizeBallDraft(draftBall)
            val saved = onUpdateBall { mergeEditedBallOnto(it, target) }
            if (saved) {
                baselineBall = mergeEditedBallOnto(baselineBall, target)
                draftBall = baselineBall
            }
            return saved
        }
        if (!triggerGeometryDiffers(baselineTrigger, draftTrigger)) return true
        val target = sanitizeTriggerDraft(draftTrigger)
        val saved = onUpdateTrigger { mergeEditedTriggerOnto(it, target) }
        if (saved) {
            baselineTrigger = mergeEditedTriggerOnto(baselineTrigger, target)
            draftTrigger = baselineTrigger
        }
        return saved
    }

    private fun commitMultiSpots(
        onUpdateTriggerSpot: ((String, (TriggerSpotConfig) -> TriggerSpotConfig) -> Boolean)?,
        onUpdateTriggerSpotsBatch: ((Map<String, (TriggerSpotConfig) -> TriggerSpotConfig>) -> Boolean)? = null
    ): Boolean {
        val dirtySpots = draftSpots.filter { spot ->
            val base = baselineSpotsById[spot.id]
            base != null && spotGeometryDiffers(base, spot)
        }
        if (dirtySpots.isEmpty()) return true
        val sanitizedById = dirtySpots.associate { it.id to sanitizeSpotDraft(it) }
        if (onUpdateTriggerSpotsBatch != null) {
            val transforms = sanitizedById.mapValues { (_, sanitized) ->
                { cur: TriggerSpotConfig -> mergeEditedSpotOnto(cur, sanitized) }
            }
            if (!onUpdateTriggerSpotsBatch(transforms)) return false
            sanitizedById.forEach { (id, sanitized) -> baselineSpotsById[id] = sanitized }
            draftSpots = draftSpots.map { cur -> sanitizedById[cur.id] ?: cur }
            return true
        }
        val writer = onUpdateTriggerSpot ?: return false
        val committedRollbacks = ArrayList<Pair<String, TriggerSpotConfig>>(dirtySpots.size)
        for (spot in dirtySpots) {
            val previousBase = baselineSpotsById[spot.id] ?: continue
            val sanitized = sanitizedById.getValue(spot.id)
            val saved = writer(spot.id) { cur -> mergeEditedSpotOnto(cur, sanitized) }
            if (!saved) {
                for (i in committedRollbacks.lastIndex downTo 0) {
                    val (rollbackId, rollbackBase) = committedRollbacks[i]
                    writer(rollbackId) { cur -> mergeEditedSpotOnto(cur, rollbackBase) }
                }
                return false
            }
            committedRollbacks += spot.id to previousBase
        }
        sanitizedById.forEach { (id, sanitized) -> baselineSpotsById[id] = sanitized }
        draftSpots = draftSpots.map { cur -> sanitizedById[cur.id] ?: cur }
        return true
    }

    private fun sanitizeTriggerDraft(cfg: TriggerConfig): TriggerConfig = cfg
        .withTouchGeometry(
            offsetPercent = cfg.touchOffsetPercent.coerceIn(MIN_TOUCH_OFFSET_PERCENT, MAX_TOUCH_OFFSET_PERCENT),
            heightPercent = cfg.touchHeightPercent.coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT),
            widthPercent = cfg.touchWidthPercent.coerceIn(MIN_TOUCH_WIDTH_PERCENT, MAX_TOUCH_WIDTH_PERCENT)
        )
        .copy(
            touchAlpha = cfg.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA),
            sidePullHorizontalOffsetDp = cfg.sidePullHorizontalOffsetDp.coerceIn(MIN_SIDE_PULL_OFFSET_DP, MAX_SIDE_PULL_OFFSET_DP)
        )
        .syncLegacyMirrors()

    private fun sanitizeBallDraft(ball: SuspensionBallConfig): SuspensionBallConfig = ball.copy(
        posXPercent = ball.posXPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_X_PERCENT),
        posYPercent = ball.posYPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_Y_PERCENT),
        radiusDp = ball.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP),
        alpha = ball.alpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA)
    )

    private fun sanitizeSpotDraft(spot: TriggerSpotConfig): TriggerSpotConfig =
        if (spot.spotType == TriggerSpotType.FLOATING_BALL) {
            spot.copy(
                ballPosXPercent = spot.ballPosXPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_X_PERCENT),
                ballPosYPercent = spot.ballPosYPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_Y_PERCENT),
                ballRadiusDp = spot.ballRadiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP),
                ballAlpha = spot.ballAlpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA)
            )
        } else {
            spot.copy(
                touchOffsetPercent = spot.touchOffsetPercent.coerceIn(MIN_TOUCH_OFFSET_PERCENT, MAX_TOUCH_OFFSET_PERCENT),
                touchHeightPercent = spot.touchHeightPercent.coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT),
                touchWidthPercent = spot.touchWidthPercent.coerceIn(MIN_TOUCH_WIDTH_PERCENT, MAX_TOUCH_WIDTH_PERCENT),
                touchAlpha = spot.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA),
                sidePullHorizontalOffsetDp = spot.sidePullHorizontalOffsetDp.coerceIn(MIN_SIDE_PULL_OFFSET_DP, MAX_SIDE_PULL_OFFSET_DP)
            )
        }

    private fun mergeEditedTriggerOnto(base: TriggerConfig, edited: TriggerConfig): TriggerConfig = base
        .withPosition(edited.triggerPosition)
        .withTouchGeometry(
            offsetPercent = edited.touchOffsetPercent,
            heightPercent = edited.touchHeightPercent,
            widthPercent = edited.touchWidthPercent
        )
        .copy(
            touchVisible = edited.touchVisible,
            touchAlpha = edited.touchAlpha,
            touchColorHex = edited.touchColorHex,
            sidePullHorizontalOffsetDp = edited.sidePullHorizontalOffsetDp
        )
        .syncLegacyMirrors()

    private fun mergeEditedBallOnto(base: SuspensionBallConfig, edited: SuspensionBallConfig): SuspensionBallConfig =
        base.copy(
            posXPercent = edited.posXPercent,
            posYPercent = edited.posYPercent,
            radiusDp = edited.radiusDp,
            alpha = edited.alpha
        )

    private fun mergeEditedSpotOnto(base: TriggerSpotConfig, edited: TriggerSpotConfig): TriggerSpotConfig =
        if (base.spotType == TriggerSpotType.FLOATING_BALL) {
            base.copy(
                ballPosXPercent = edited.ballPosXPercent,
                ballPosYPercent = edited.ballPosYPercent,
                ballRadiusDp = edited.ballRadiusDp,
                ballAlpha = edited.ballAlpha
            )
        } else {
            base.copy(
                edge = edited.edge,
                touchOffsetPercent = edited.touchOffsetPercent,
                touchHeightPercent = edited.touchHeightPercent,
                touchWidthPercent = edited.touchWidthPercent,
                touchVisible = edited.touchVisible,
                touchAlpha = edited.touchAlpha,
                touchColorHex = edited.touchColorHex,
                sidePullHorizontalOffsetDp = edited.sidePullHorizontalOffsetDp
            )
        }

    private fun triggerGeometryDiffers(a: TriggerConfig, b: TriggerConfig): Boolean =
        a.triggerPosition != b.triggerPosition ||
            a.touchOffsetPercent != b.touchOffsetPercent ||
            a.touchHeightPercent != b.touchHeightPercent ||
            a.touchWidthPercent != b.touchWidthPercent ||
            a.touchVisible != b.touchVisible ||
            floatsDiffer(a.touchAlpha, b.touchAlpha) ||
            a.touchColorHex != b.touchColorHex ||
            a.sidePullHorizontalOffsetDp != b.sidePullHorizontalOffsetDp

    private fun ballGeometryDiffers(a: SuspensionBallConfig, b: SuspensionBallConfig): Boolean =
        floatsDiffer(a.posXPercent, b.posXPercent) ||
            floatsDiffer(a.posYPercent, b.posYPercent) ||
            a.radiusDp != b.radiusDp ||
            floatsDiffer(a.alpha, b.alpha)

    private fun spotGeometryDiffers(a: TriggerSpotConfig, b: TriggerSpotConfig): Boolean =
        if (a.spotType == TriggerSpotType.FLOATING_BALL) {
            floatsDiffer(a.ballPosXPercent, b.ballPosXPercent) ||
                floatsDiffer(a.ballPosYPercent, b.ballPosYPercent) ||
                a.ballRadiusDp != b.ballRadiusDp ||
                floatsDiffer(a.ballAlpha, b.ballAlpha)
        } else {
            a.edge != b.edge ||
                a.touchOffsetPercent != b.touchOffsetPercent ||
                a.touchHeightPercent != b.touchHeightPercent ||
                a.touchWidthPercent != b.touchWidthPercent ||
                a.touchVisible != b.touchVisible ||
                floatsDiffer(a.touchAlpha, b.touchAlpha) ||
                a.touchColorHex != b.touchColorHex ||
                a.sidePullHorizontalOffsetDp != b.sidePullHorizontalOffsetDp
        }
}

internal fun resolveInitialSelectedSpotId(
    enabledSpots: List<TriggerSpotConfig>,
    requestedSpotId: String?
): String {
    val target = requestedSpotId?.takeIf { it.isNotBlank() }
    if (target != null && enabledSpots.any { it.id == target }) {
        return target
    }
    return enabledSpots.firstOrNull()?.id.orEmpty()
}

@Composable
internal fun rememberMultiSpotDragProjection(
    rawTrigger: TriggerConfig,
    rawBall: SuspensionBallConfig,
    triggerSpots: List<TriggerSpotConfig>,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Boolean,
    onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Boolean,
    onUpdateTriggerSpot: ((String, (TriggerSpotConfig) -> TriggerSpotConfig) -> Boolean)?,
    onUpdateTriggerSpotsBatch: ((Map<String, (TriggerSpotConfig) -> TriggerSpotConfig>) -> Boolean)? = null,
    initialSelectedSpotId: String? = null,
    selectionRequestToken: Int = 0
): MultiSpotDragProjection {
    val multiSpotWritable = onUpdateTriggerSpotsBatch != null || onUpdateTriggerSpot != null
    val draftState = remember {
        TriggerZoneOverlayDraftState(
            initialTrigger = rawTrigger,
            initialBall = rawBall,
            initialTriggerSpots = triggerSpots,
            multiSpotWritable = multiSpotWritable,
            initialSelectedSpotId = initialSelectedSpotId,
            initialSelectionRequestToken = selectionRequestToken
        )
    }
    LaunchedEffect(rawTrigger, rawBall, triggerSpots, multiSpotWritable) {
        draftState.syncExternalBaseline(
            rawTrigger = rawTrigger,
            rawBall = rawBall,
            rawTriggerSpots = triggerSpots,
            multiSpotWritable = multiSpotWritable
        )
    }
    LaunchedEffect(selectionRequestToken, initialSelectedSpotId) {
        draftState.applySelectionRequest(selectionRequestToken, initialSelectedSpotId)
    }
    return MultiSpotDragProjection(
        effectiveTrigger = draftState.effectiveTrigger,
        effectiveBall = draftState.effectiveBall,
        onUpdateTrigger = draftState::updateSelectedTrigger,
        onUpdateBall = draftState::updateSelectedBall,
        enabledSpots = draftState.draftSpots,
        selectedSpotId = draftState.selectedSpot?.id.orEmpty(),
        dirtySpotIds = draftState.dirtySpotIds(),
        onSelectSpot = draftState::selectSpot,
        hasChangesForSelected = draftState.hasChangesForSelected(),
        hasAnyChanges = draftState.hasAnyChanges(),
        onResetSelected = draftState::resetSelected,
        onResetSelectedToDefaults = draftState::resetSelectedToDefaults,
        onCommit = {
            draftState.commit(
                onUpdateTrigger = onUpdateTrigger,
                onUpdateBall = onUpdateBall,
                onUpdateTriggerSpot = onUpdateTriggerSpot,
                onUpdateTriggerSpotsBatch = onUpdateTriggerSpotsBatch
            )
        }
    )
}

@Composable
internal fun TriggerZoneMultiSpotBar(
    enabledSpots: List<TriggerSpotConfig>,
    selectedSpotId: String,
    dirtySpotIds: Set<String> = emptySet(),
    tokens: PanelOverlayTokens,
    onSelectSpot: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (enabledSpots.isEmpty()) return
    val cardBorder = if (tokens.isDark) null else BorderStroke(0.5.dp, tokens.cardBorder)
    Surface(
        modifier = modifier.statusBarsPadding().padding(top = 8.dp, start = 12.dp, end = 12.dp),
        shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
        color = tokens.surfaceCard.copy(alpha = 0.96f),
        border = cardBorder,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            enabledSpots.forEach { spot ->
                TriggerZoneSpotChip(
                    label = spot.name,
                    selected = spot.id == selectedSpotId,
                    dirty = spot.id in dirtySpotIds,
                    tokens = tokens,
                    onClick = { onSelectSpot(spot.id) }
                )
            }
        }
    }
}

@Composable
private fun TriggerZoneSpotChip(
    label: String,
    selected: Boolean,
    dirty: Boolean,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit
) {
    val chipShape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Row(
        modifier = Modifier
            .heightIn(min = 34.dp)
            .clip(chipShape)
            .background(if (selected) tokens.accentSoft else tokens.surfaceWell)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (dirty) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(tokens.accent)
            )
        }
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) tokens.accentText else tokens.textSecondary
        )
    }
}
