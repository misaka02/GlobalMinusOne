package com.example.globalminusone.ui.panel

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import com.example.globalminusone.ui.panel.layout.LoopPagerNavigation
import com.example.globalminusone.ui.panel.layout.ResidentLoopPagerReconciler
import com.example.globalminusone.ui.panel.layout.ResidentPagerDecision
import com.example.globalminusone.ui.panel.layout.ResidentPagerReconcileInput
import com.example.globalminusone.ui.panel.layout.resolveCircularStep
import com.example.globalminusone.ui.panel.layout.resolvePagerSnapAnimationSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopPagerPolicyTest {

    @Test fun singleAndZeroPageCountsNeverNavigateOrPersist() {
        for (count in listOf(0, 1)) {
            val reconciler = ResidentLoopPagerReconciler(pageCount = count, initialRealPage = 0)
            assertNull(
                reconciler.reconcile(
                    ResidentPagerReconcileInput(
                        repositoryIndex = 2,
                        currentRealPage = 0,
                        position = 0f,
                        settledRealPage = 0,
                        scrolling = false,
                        navigation = LoopPagerNavigation(1, 0, 1)
                    )
                )
            )
        }
    }

    @Test fun repositoryRequestWinsOverOldSettledPageAndDoesNotEcho() {
        val reconciler = ResidentLoopPagerReconciler(pageCount = 3, initialRealPage = 0)
        assertEquals(
            ResidentPagerDecision.Navigate(targetReal = 1, direction = 0),
            reconciler.reconcile(ResidentPagerReconcileInput(1, 0, 0f, 0, scrolling = false, navigation = null))
        )
        assertNull(
            reconciler.reconcile(ResidentPagerReconcileInput(1, 1, 1f, 1, scrolling = false, navigation = null))
        )
        // A second external request arriving during animation must survive the old settled index.
        assertEquals(
            ResidentPagerDecision.Navigate(targetReal = 2, direction = 0),
            reconciler.reconcile(ResidentPagerReconcileInput(2, 1, 1f, 1, scrolling = false, navigation = null))
        )
    }

    @Test fun swipePersistsOnlyAfterSettleAndPersistsClampedRealIndex() {
        val reconciler = ResidentLoopPagerReconciler(pageCount = 3, initialRealPage = 0)
        assertNull(
            reconciler.reconcile(ResidentPagerReconcileInput(0, 2, -0.6f, 0, scrolling = true, navigation = null))
        )
        assertEquals(
            ResidentPagerDecision.Persist(realIndex = 2),
            reconciler.reconcile(ResidentPagerReconcileInput(0, 2, 2f, 2, scrolling = false, navigation = null))
        )
        assertNull(
            reconciler.reconcile(ResidentPagerReconcileInput(2, 2, 2f, 2, scrolling = false, navigation = null))
        )
    }

    @Test fun interruptedProgramAnimationYieldsToUserAndNewRequestsAreNotLost() {
        val reconciler = ResidentLoopPagerReconciler(pageCount = 3, initialRealPage = 0)
        val previous = LoopPagerNavigation(sequence = 1L, realIndex = 2, direction = -1)
        assertEquals(
            ResidentPagerDecision.Navigate(targetReal = 2, direction = -1),
            reconciler.reconcile(ResidentPagerReconcileInput(2, 0, 0f, 0, scrolling = false, navigation = previous))
        )
        assertNull(
            reconciler.reconcile(ResidentPagerReconcileInput(2, 1, 1.2f, 0, scrolling = true, navigation = previous))
        )
        assertEquals(
            ResidentPagerDecision.Persist(realIndex = 1),
            reconciler.reconcile(ResidentPagerReconcileInput(2, 1, 1f, 1, scrolling = false, navigation = previous))
        )
        val next = LoopPagerNavigation(sequence = 2L, realIndex = 2, direction = 1)
        assertEquals(
            ResidentPagerDecision.Navigate(targetReal = 2, direction = 1),
            reconciler.reconcile(ResidentPagerReconcileInput(2, 1, 1f, 1, scrolling = false, navigation = next))
        )
    }

    @Test fun obsoleteButtonDirectionCannotOverrideNewExternalRequest() {
        val reconciler = ResidentLoopPagerReconciler(pageCount = 3, initialRealPage = 0)
        assertEquals(
            ResidentPagerDecision.Navigate(targetReal = 1, direction = 0),
            reconciler.reconcile(
                ResidentPagerReconcileInput(1, 0, 0f, 0, scrolling = false, navigation = LoopPagerNavigation(1L, 2, -1))
            )
        )
    }

    @Test fun nonFiniteOrFractionalPositionTriggersResnapOnNavigation() {
        val reconciler = ResidentLoopPagerReconciler(pageCount = 3, initialRealPage = 0)
        assertEquals(
            ResidentPagerDecision.Navigate(targetReal = 0, direction = 1),
            reconciler.reconcile(
                ResidentPagerReconcileInput(0, 0, Float.NaN, 0, scrolling = false, navigation = LoopPagerNavigation(1L, 0, 1))
            )
        )
        assertEquals(
            ResidentPagerDecision.Navigate(targetReal = 1, direction = 0),
            reconciler.reconcile(
                ResidentPagerReconcileInput(1, 1, 1.3f, 1, scrolling = false, navigation = null)
            )
        )
    }

    @Test fun rapidConsecutiveSwipesWithinDebounceWindowNeverReboundToStaleRepositoryPage() {
        val reconciler = ResidentLoopPagerReconciler(pageCount = 4, initialRealPage = 0)
        // Swipe 1: 0 -> 1 settles while repository still holds 0 (280ms debounce pending).
        assertEquals(
            ResidentPagerDecision.Persist(realIndex = 1),
            reconciler.reconcile(ResidentPagerReconcileInput(0, 1, 1f, 1, scrolling = false, navigation = null))
        )
        // Before 280ms fires, user starts swipe 2 from 1 -> 2 while repository STILL holds 0.
        assertNull(
            reconciler.reconcile(ResidentPagerReconcileInput(0, 1, 1.35f, 1, scrolling = true, navigation = null))
        )
        // Swipe 2 settles on 2 while repository still holds 0 -> persists final page 2.
        assertEquals(
            ResidentPagerDecision.Persist(realIndex = 2),
            reconciler.reconcile(ResidentPagerReconcileInput(0, 2, 2f, 2, scrolling = false, navigation = null))
        )
        // Repository catches up to 2 -> absorbed cleanly with no rebound.
        assertNull(
            reconciler.reconcile(ResidentPagerReconcileInput(2, 2, 2f, 2, scrolling = false, navigation = null))
        )
    }

    @Test fun swipingBackOrReceivingDelayedPersistEchoAndExternalNavigationWithinDebounceBehaveCorrectly() {
        // Case A: Swipe 0 -> 1 then swipe back 1 -> 0 before debounce fires -> cancels pending persist.
        val backReconciler = ResidentLoopPagerReconciler(pageCount = 3, initialRealPage = 0)
        assertEquals(
            ResidentPagerDecision.Persist(realIndex = 1),
            backReconciler.reconcile(ResidentPagerReconcileInput(0, 1, 1f, 1, scrolling = false, navigation = null))
        )
        assertNull(
            backReconciler.reconcile(ResidentPagerReconcileInput(0, 1, 0.6f, 1, scrolling = true, navigation = null))
        )
        assertEquals(
            ResidentPagerDecision.CancelPendingPersist,
            backReconciler.reconcile(ResidentPagerReconcileInput(0, 0, 0f, 0, scrolling = false, navigation = null))
        )

        // Case B: Delayed persist echo for page 1 arrives mid-drag toward page 2 -> absorbed without interrupting drag.
        val echoReconciler = ResidentLoopPagerReconciler(pageCount = 3, initialRealPage = 0)
        assertEquals(
            ResidentPagerDecision.Persist(realIndex = 1),
            echoReconciler.reconcile(ResidentPagerReconcileInput(0, 1, 1f, 1, scrolling = false, navigation = null))
        )
        assertNull(
            echoReconciler.reconcile(ResidentPagerReconcileInput(1, 2, 1.6f, 1, scrolling = true, navigation = null))
        )
        assertEquals(
            ResidentPagerDecision.Persist(realIndex = 2),
            echoReconciler.reconcile(ResidentPagerReconcileInput(1, 2, 2f, 2, scrolling = false, navigation = null))
        )

        // Case C: Genuine external repository jump (0 -> 2) during pending persist for 1 still navigates.
        val externalReconciler = ResidentLoopPagerReconciler(pageCount = 3, initialRealPage = 0)
        assertEquals(
            ResidentPagerDecision.Persist(realIndex = 1),
            externalReconciler.reconcile(ResidentPagerReconcileInput(0, 1, 1f, 1, scrolling = false, navigation = null))
        )
        assertEquals(
            ResidentPagerDecision.Navigate(targetReal = 2, direction = 0),
            externalReconciler.reconcile(ResidentPagerReconcileInput(2, 1, 1f, 1, scrolling = false, navigation = null))
        )

        // Case D: Explicit button navigation back to 0 during pending persist for 1 still navigates.
        val navBackReconciler = ResidentLoopPagerReconciler(pageCount = 3, initialRealPage = 0)
        assertEquals(
            ResidentPagerDecision.Persist(realIndex = 1),
            navBackReconciler.reconcile(ResidentPagerReconcileInput(0, 1, 1f, 1, scrolling = false, navigation = null))
        )
        assertEquals(
            ResidentPagerDecision.Navigate(targetReal = 0, direction = -1),
            navBackReconciler.reconcile(
                ResidentPagerReconcileInput(0, 1, 1f, 1, scrolling = false, navigation = LoopPagerNavigation(1L, 0, -1))
            )
        )
    }

    @Test fun circularStepAndPagerSnapSpecCoverTwoPageAndVelocitySprings() {
        assertEquals(1, resolveCircularStep(currentReal = 0, targetReal = 1, pageCount = 2, direction = 1))
        assertEquals(-1, resolveCircularStep(currentReal = 0, targetReal = 1, pageCount = 2, direction = -1))
        assertTrue(resolvePagerSnapAnimationSpec(0) is SnapSpec<*>)
        val fast = resolvePagerSnapAnimationSpec(120) as SpringSpec<*>
        val normal = resolvePagerSnapAnimationSpec(240) as SpringSpec<*>
        val slow = resolvePagerSnapAnimationSpec(600) as SpringSpec<*>
        for (spec in listOf(fast, normal, slow)) {
            assertEquals(Spring.DampingRatioNoBouncy, spec.dampingRatio, 0.0001f)
            assertTrue(spec.stiffness in 140f..3200f)
        }
        assertTrue(fast.stiffness > normal.stiffness)
        assertTrue(normal.stiffness > slow.stiffness)
    }
}
