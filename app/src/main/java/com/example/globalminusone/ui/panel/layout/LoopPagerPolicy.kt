package com.example.globalminusone.ui.panel.layout

import androidx.compose.animation.core.AnimationSpec
import com.example.globalminusone.ui.motion.MotionTokens
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class LoopPagerNavigation(val sequence: Long, val realIndex: Int, val direction: Int)

internal data class ResidentPagerReconcileInput(
    val repositoryIndex: Int,
    val currentRealPage: Int,
    val position: Float,
    val settledRealPage: Int,
    val scrolling: Boolean,
    val navigation: LoopPagerNavigation?
)

internal sealed interface ResidentPagerDecision {
    data class Navigate(val targetReal: Int, val direction: Int) : ResidentPagerDecision
    data class Persist(val realIndex: Int) : ResidentPagerDecision
    data object CancelPendingPersist : ResidentPagerDecision
}

/**
 * Single deterministic state machine reconciling repository page requests and settled user swipes
 * for [ResidentLoopPager], ensuring stale settles cannot undo newer navigation requests,
 * debounced persists never trigger false rebound navigations during rapid consecutive swipes,
 * and reconciler restarts never replay already-consumed navigation sequences.
 */
internal class ResidentLoopPagerReconciler(
    pageCount: Int,
    initialRealPage: Int,
    initialConsumedNavigationSequence: Long = 0L
) {
    private val normalizedPageCount = pageCount.coerceAtLeast(1)
    private var observedRepositoryIndex = initialRealPage.coerceIn(0, normalizedPageCount - 1)
    private val pendingPersistIndices = ArrayDeque<Int>()
    private var consumedNavigationSequence = initialConsumedNavigationSequence

    fun reconcile(input: ResidentPagerReconcileInput): ResidentPagerDecision? {
        if (normalizedPageCount <= 1) return null
        val repoIdx = input.repositoryIndex.coerceIn(0, normalizedPageCount - 1)
        val nav = input.navigation
        if (nav != null && nav.sequence != consumedNavigationSequence) {
            consumedNavigationSequence = nav.sequence
            val hadPending = clearPendingPersists()
            val navTarget = nav.realIndex.coerceIn(0, normalizedPageCount - 1)
            val targetIdx: Int
            val direction: Int
            if (navTarget == repoIdx) {
                targetIdx = repoIdx
                direction = nav.direction
            } else if (repoIdx == observedRepositoryIndex) {
                targetIdx = navTarget
                direction = nav.direction
            } else {
                targetIdx = repoIdx
                direction = 0
            }
            observedRepositoryIndex = targetIdx
            return resolveNavigationDecision(input, targetIdx, direction, hadPending)
        }
        if (repoIdx != observedRepositoryIndex) {
            observedRepositoryIndex = repoIdx
            if (!absorbMatchingPersistEcho(repoIdx)) {
                val hadPending = clearPendingPersists()
                return resolveNavigationDecision(input, repoIdx, direction = 0, hadPending = hadPending)
            }
        }
        if (input.scrolling) return null
        val settled = input.settledRealPage.coerceIn(0, normalizedPageCount - 1)
        if (settled != repoIdx) {
            if (pendingPersistIndices.lastOrNull() != settled) {
                enqueuePendingPersist(settled)
                return ResidentPagerDecision.Persist(settled)
            }
            return null
        }
        return if (clearPendingPersists()) ResidentPagerDecision.CancelPendingPersist else null
    }

    private fun clearPendingPersists(): Boolean {
        val hadPending = pendingPersistIndices.isNotEmpty()
        pendingPersistIndices.clear()
        return hadPending
    }

    private fun enqueuePendingPersist(realIndex: Int) {
        if (pendingPersistIndices.size >= MAX_PENDING_PERSISTS) pendingPersistIndices.removeFirst()
        pendingPersistIndices.addLast(realIndex)
    }

    private fun absorbMatchingPersistEcho(repoIdx: Int): Boolean {
        val matchPos = pendingPersistIndices.indexOf(repoIdx)
        if (matchPos < 0) return false
        repeat(matchPos + 1) { pendingPersistIndices.removeFirst() }
        return true
    }

    private companion object {
        const val MAX_PENDING_PERSISTS = 16
    }

    private fun resolveNavigationDecision(
        input: ResidentPagerReconcileInput,
        repoIdx: Int,
        direction: Int,
        hadPending: Boolean
    ): ResidentPagerDecision? {
        val fractional = !input.position.isFinite() ||
            abs(input.position - input.position.roundToInt()) > 0.001f
        val needsMove = input.currentRealPage != repoIdx || fractional || input.scrolling
        return when {
            needsMove -> ResidentPagerDecision.Navigate(repoIdx, direction)
            hadPending -> ResidentPagerDecision.CancelPendingPersist
            else -> null
        }
    }
}

/** Velocity-responsive critically-damped pager snap spec scaled to user animationDurationMs. */
internal fun resolvePagerSnapAnimationSpec(animMs: Int): AnimationSpec<Float> =
    MotionTokens.pagerSnapSpring(animMs)
