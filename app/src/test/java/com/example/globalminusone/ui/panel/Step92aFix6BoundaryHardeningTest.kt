package com.example.globalminusone.ui.panel

import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.policy.KeyboardCandidateOrderMode
import com.example.globalminusone.data.policy.KeyboardCardLayout
import com.example.globalminusone.data.policy.buildCandidateItemKey
import com.example.globalminusone.data.policy.resolveCandidateGridDirection
import com.example.globalminusone.ui.panel.cards.SliderCommitGate
import com.example.globalminusone.ui.panel.cards.SliderScrubPhase
import com.example.globalminusone.ui.panel.cards.SliderScrubTracker
import com.example.globalminusone.ui.panel.cards.appIndexRailTicks
import com.example.globalminusone.ui.panel.cards.resolveAppIndexRailCapacity
import com.example.globalminusone.ui.panel.gesture.ListScrollResetTracker
import com.example.globalminusone.ui.panel.gesture.buildUniqueGroupedLazyKeys
import com.example.globalminusone.ui.panel.gesture.buildUniqueLazyKeys
import com.example.globalminusone.ui.panel.keyboard.candidateGridResetKey
import com.example.globalminusone.ui.panel.keyboard.candidateStripResetKey
import com.example.globalminusone.ui.panel.keyboard.sanitizeCandidatePanelDimensionDp
import com.example.globalminusone.ui.panel.layout.InteractionScrollFloorLatch
import com.example.globalminusone.ui.panel.layout.LinearViewportAnchor
import com.example.globalminusone.ui.panel.layout.PageCardInteractionState
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Step 9.2a-fix6 behavioral regression suite:
 * - Dirty/duplicate upstream list keys (including adversarial `#2` and cross-group collisions)
 *   always resolve to strictly distinct, prefix-isolated Lazy keys.
 * - Search query trimming prevents whitespace-only or trailing-space edits from jumping scroll
 *   to item 0, while THUMB_FIRST side flips cleanly reset strip/grid anchor direction.
 * - Mid-scrub consumed MOVE events immediately yield SliderScrubTracker without tap-jumping.
 * - SliderCommitGate rejects stale async commit callbacks after new drags, cancels, or lifecycle resets.
 * - Linear viewport anchor writes during editing honor restoreRevision guards.
 */
class Step92aFix6BoundaryHardeningTest {

    @Test
    fun `buildUniqueLazyKeys disambiguates duplicate and adversarial colliding keys without touching unique items`() {
        assertEquals(emptyList<String>(), buildUniqueLazyKeys(emptyList<String>()) { it })

        val unique = buildUniqueLazyKeys(listOf("com.a", "com.b", "com.c"), prefix = "THUMB_FIRST|") { it }
        assertEquals(listOf("THUMB_FIRST|com.a", "THUMB_FIRST|com.b", "THUMB_FIRST|com.c"), unique)

        val dirtyCandidates = listOf("com.dup", "com.dup", "com.dup#2", "com.dup#2", "com.dup")
        val keys = buildUniqueLazyKeys(dirtyCandidates) { pkg ->
            buildCandidateItemKey("wx", KeyboardCardLayout.QWERTY, false, pkg, KeyboardCandidateOrderMode.THUMB_FIRST)
        }
        assertEquals(dirtyCandidates.size, keys.size)
        assertEquals("Every generated key must be strictly distinct", dirtyCandidates.size, keys.toSet().size)
        assertTrue(keys[0].endsWith("|com.dup"))
        assertTrue(keys[1].endsWith("|com.dup#2"))
    }

    @Test
    fun `buildUniqueGroupedLazyKeys isolates item keys from section headers and deduplicates across groups`() {
        assertEquals(emptyList<List<String>>(), buildUniqueGroupedLazyKeys(emptyList<List<String>>()) { it })

        val groups = listOf(
            listOf("com.dup", "heading:A", "section-A"),
            listOf("com.dup", "com.ok", "com.dup")
        )
        val keys = buildUniqueGroupedLazyKeys(groups, prefix = "app:") { it }
        val flattened = keys.flatten()
        assertEquals(6, flattened.size)
        assertEquals("Cross-group duplicate keys must never collide", 6, flattened.toSet().size)
        assertTrue("Item keys must stay prefix-isolated from heading:A", "heading:A" !in flattened)
        assertTrue("Item keys must stay prefix-isolated from section-A", "section-A" !in flattened)
        assertEquals("app:com.dup", keys[0][0])
        assertEquals("app:com.dup#2", keys[1][0])
        assertEquals("app:com.dup#3", keys[1][2])
    }

    @Test
    fun `candidate strip and grid reset keys ignore whitespace jitter and handle activeSide direction flips`() {
        // Strip: whitespace-only or trailing-space query edits never trigger scroll reset.
        val stripKey0 = candidateStripResetKey("", KeyboardCandidateOrderMode.THUMB_FIRST, TriggerSide.RIGHT)
        assertTrue(stripKey0.reverseLayout)
        val stripTracker = ListScrollResetTracker(stripKey0)
        assertFalse(stripTracker.shouldReset(candidateStripResetKey("   ", KeyboardCandidateOrderMode.THUMB_FIRST, TriggerSide.RIGHT)))
        assertTrue(stripTracker.shouldReset(candidateStripResetKey(" wx ", KeyboardCandidateOrderMode.THUMB_FIRST, TriggerSide.RIGHT)))
        assertFalse(stripTracker.shouldReset(candidateStripResetKey("wx  ", KeyboardCandidateOrderMode.THUMB_FIRST, TriggerSide.RIGHT)))

        // Strip: THUMB_FIRST side flip reverses layout direction and resets anchor to item 0.
        val leftThumbKey = candidateStripResetKey("wx", KeyboardCandidateOrderMode.THUMB_FIRST, TriggerSide.LEFT)
        assertFalse(leftThumbKey.reverseLayout)
        assertTrue(stripTracker.shouldReset(leftThumbKey))

        // Strip: READING_ORDER keeps reverseLayout=false across side flips, so no unnecessary reset.
        val readingRight = candidateStripResetKey("wx", KeyboardCandidateOrderMode.READING_ORDER, TriggerSide.RIGHT)
        val readingLeft = candidateStripResetKey("wx", KeyboardCandidateOrderMode.READING_ORDER, TriggerSide.LEFT)
        assertEquals(readingRight, readingLeft)
        assertFalse(readingRight.reverseLayout)

        // Grid: whitespace normalization + direction flip + non-finite/negative dimension sanitization.
        val dirAboveRight = resolveCandidateGridDirection(KeyboardCandidateOrderMode.THUMB_FIRST, placedAbove = true, activeSide = TriggerSide.RIGHT)
        val dirAboveLeft = resolveCandidateGridDirection(KeyboardCandidateOrderMode.THUMB_FIRST, placedAbove = true, activeSide = TriggerSide.LEFT)
        val gridKey0 = candidateGridResetKey("ab", KeyboardCardLayout.T9, false, KeyboardCandidateOrderMode.THUMB_FIRST, dirAboveRight)
        val gridTracker = ListScrollResetTracker(gridKey0)
        assertFalse(
            gridTracker.shouldReset(
                candidateGridResetKey("  ab  ", KeyboardCardLayout.T9, false, KeyboardCandidateOrderMode.THUMB_FIRST, dirAboveRight)
            )
        )
        assertTrue(
            gridTracker.shouldReset(
                candidateGridResetKey("ab", KeyboardCardLayout.T9, false, KeyboardCandidateOrderMode.THUMB_FIRST, dirAboveLeft)
            )
        )

        assertEquals(0f, sanitizeCandidatePanelDimensionDp(-24f), 0f)
        assertEquals(0f, sanitizeCandidatePanelDimensionDp(Float.NaN), 0f)
        assertEquals(0f, sanitizeCandidatePanelDimensionDp(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, sanitizeCandidatePanelDimensionDp(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(320f, sanitizeCandidatePanelDimensionDp(320f), 0f)
    }

    @Test
    fun `sliderScrubTracker yields immediately if mid-scrub move is consumed or non-finite`() {
        val horizontal = SliderScrubTracker(isVertical = false, touchSlopPx = 16f, scrubSlopPx = 12f)
        assertEquals(SliderScrubPhase.SCRUBBING, horizontal.observeMove(dx = 20f, dy = 2f, isConsumed = false))
        assertEquals(
            "Higher-priority consumer taking MOVE mid-scrub must yield immediately",
            SliderScrubPhase.YIELDED,
            horizontal.observeMove(dx = 32f, dy = 2f, isConsumed = true)
        )
        assertEquals(SliderScrubPhase.YIELDED, horizontal.observeMove(dx = 44f, dy = 2f, isConsumed = false))
        assertFalse(horizontal.shouldTapJumpOnRelease(dx = 2f, dy = 1f, cancelled = false))

        val vertical = SliderScrubTracker(isVertical = true, touchSlopPx = 16f, scrubSlopPx = 16f)
        assertEquals(SliderScrubPhase.SCRUBBING, vertical.observeMove(dx = 1f, dy = -20f, isConsumed = false))
        assertEquals(SliderScrubPhase.YIELDED, vertical.observeMove(dx = 1f, dy = -30f, isConsumed = true))
        assertFalse(vertical.shouldTapJumpOnRelease(dx = 0f, dy = -1f, cancelled = false))

        val nanDuringScrub = SliderScrubTracker(isVertical = false, touchSlopPx = 16f, scrubSlopPx = 12f)
        assertEquals(SliderScrubPhase.SCRUBBING, nanDuringScrub.observeMove(dx = 18f, dy = 0f, isConsumed = false))
        assertEquals(SliderScrubPhase.YIELDED, nanDuringScrub.observeMove(dx = Float.NaN, dy = 0f, isConsumed = false))
    }

    @Test
    fun `sliderCommitGate rejects stale commit callbacks across new drags cancels and panel collapses`() {
        val gate = SliderCommitGate()
        val firstCommit = gate.beginCommit()
        assertTrue(gate.isCurrent(firstCommit))

        // New drag or cancel invalidates the earlier commit before its async result arrives.
        gate.invalidate()
        assertFalse(gate.isCurrent(firstCommit))

        val secondCommit = gate.beginCommit()
        assertTrue(gate.isCurrent(secondCommit))
        assertFalse(gate.isCurrent(firstCommit))

        // A third commit supersedes the second.
        val thirdCommit = gate.beginCommit()
        assertFalse(gate.isCurrent(secondCommit))
        assertTrue(gate.isCurrent(thirdCommit))
    }

    @Test
    fun `linear viewport anchor write rejects stale editingRevision after discard or config restore`() {
        val store = PageViewportStore()
        val page = store.page("linear-1")
        val initialRevision = page.restoreRevision
        val savedAnchor = LinearViewportAnchor("card-2", 24, 1)
        assertTrue(page.recordEditingViewport(320, savedAnchor, initialRevision))
        assertEquals(320, page.editScrollPx)
        assertEquals(savedAnchor, page.linearAnchor)

        // Null anchor updates editScrollPx (clamping negatives) while preserving existing linearAnchor.
        assertTrue(page.recordEditingViewport(-40, null, initialRevision))
        assertEquals(0, page.editScrollPx)
        assertEquals(savedAnchor, page.linearAnchor)
        assertTrue(page.recordEditingViewport(320, savedAnchor, initialRevision))

        // Begin editing and capture editingRevision, then discard edits (which bumps restoreRevision).
        store.beginEditing()
        val editingRevision = page.restoreRevision
        val draftAnchor = LinearViewportAnchor("card-9", 64, 8)
        assertTrue(page.recordEditingViewport(960, draftAnchor, editingRevision))
        assertEquals(960, page.editScrollPx)
        assertEquals(draftAnchor, page.linearAnchor)
        store.finishEditing(save = false)

        // Pre-edit checkpoint is restored immediately.
        assertEquals(320, page.editScrollPx)
        assertEquals(savedAnchor, page.linearAnchor)

        // Stale EditableLinearPage writes carrying old editingRevision must not clobber editScrollPx or linearAnchor.
        val staleAnchor = LinearViewportAnchor("card-stale", 10, 5)
        assertFalse(page.recordEditingViewport(1280, staleAnchor, editingRevision))
        assertFalse(page.recordLinearAnchor(staleAnchor, editingRevision))
        assertEquals(320, page.editScrollPx)
        assertEquals(savedAnchor, page.linearAnchor)

        // Config restore generation bump clears viewport and blocks stale writes on both old and fresh page handles.
        val preRestoreRevision = page.restoreRevision
        assertTrue(store.syncRestoreGeneration(1L))
        assertFalse(page.recordEditingViewport(480, savedAnchor, preRestoreRevision))
        assertEquals(0, page.editScrollPx)
        assertNull(page.linearAnchor)

        val clearedPage = store.page("linear-1")
        assertEquals(0, clearedPage.editScrollPx)
        assertNull(clearedPage.linearAnchor)
        assertFalse(clearedPage.recordEditingViewport(480, savedAnchor, preRestoreRevision))
        assertFalse(clearedPage.recordLinearAnchor(savedAnchor, preRestoreRevision))
        assertEquals(0, clearedPage.editScrollPx)
        assertNull(clearedPage.linearAnchor)

        // Writes carrying the new post-restore revision succeed cleanly.
        val postRestoreRevision = clearedPage.restoreRevision
        assertTrue(clearedPage.recordEditingViewport(144, draftAnchor, postRestoreRevision))
        assertEquals(144, clearedPage.editScrollPx)
        assertEquals(draftAnchor, clearedPage.linearAnchor)
    }

    @Test
    fun `interactionScrollFloorLatch clears synchronously on same-frame cancel and preserves concurrent drag plus resize`() {
        val latch = InteractionScrollFloorLatch()
        var interaction = PageCardInteractionState()

        // 1. Same-frame start -> cancel must never leak a non-zero floor without an async LaunchedEffect.
        interaction = interaction.startDrag("card-1")
        latch.onInteractionChanged(interaction.isInteracting) { 1420f }
        assertEquals(1420f, latch.floor, 0f)
        assertEquals(1420f, latch.effectiveFloor(interaction.isInteracting), 0f)

        interaction = interaction.endDrag("card-1")
        latch.onInteractionChanged(interaction.isInteracting) { 1420f }
        assertFalse(interaction.isInteracting)
        assertEquals(0f, latch.floor, 0f)
        assertEquals(0f, latch.dragEnd, 0f)
        assertEquals(0f, latch.effectiveFloor(false), 0f)

        // 2. Concurrent drag + resize (same frame or across frames): first capture wins, growDragEnd accumulates,
        // ending only drag keeps floor/dragEnd alive, ending resize clears both synchronously.
        var captureCalls = 0
        interaction = interaction.startDrag("card-1")
        latch.onInteractionChanged(interaction.isInteracting) {
            captureCalls++
            980f
        }
        latch.growDragEnd(1360f)
        interaction = interaction.startResize("card-1")
        latch.onInteractionChanged(interaction.isInteracting) {
            captureCalls++
            2200f
        }
        assertEquals("Re-entrant interaction start must not re-capture floor or wipe dragEnd", 1, captureCalls)
        assertEquals(980f, latch.floor, 0f)
        assertEquals(1360f, latch.dragEnd, 0f)

        interaction = interaction.endDrag("card-1")
        latch.onInteractionChanged(interaction.isInteracting)
        assertTrue(interaction.isInteracting)
        assertEquals(980f, latch.effectiveFloor(interaction.isInteracting), 0f)
        assertEquals(1360f, latch.effectiveDragEnd(interaction.isInteracting), 0f)

        interaction = interaction.endResize("card-1")
        latch.onInteractionChanged(interaction.isInteracting)
        assertFalse(interaction.isInteracting)
        assertEquals(0f, latch.floor, 0f)
        assertEquals(0f, latch.dragEnd, 0f)

        // 3. Stale/removed card cleanup via retainValid resets the latch cleanly.
        interaction = interaction.startResize("card-vanished")
        latch.onInteractionChanged(interaction.isInteracting) { 750f }
        assertEquals(750f, latch.floor, 0f)
        interaction = interaction.retainValid(validIds = setOf("card-other"), allowResize = true)
        if (!interaction.isInteracting) latch.reset()
        assertEquals(0f, latch.floor, 0f)
        assertEquals(0f, latch.dragEnd, 0f)

        // 4. Non-finite/negative values are sanitized, and growDragEnd while idle is ignored.
        latch.growDragEnd(999f)
        assertEquals(0f, latch.dragEnd, 0f)
        latch.onInteractionChanged(true) { Float.NaN }
        assertEquals(0f, latch.floor, 0f)
        latch.growDragEnd(Float.POSITIVE_INFINITY)
        latch.growDragEnd(-20f)
        assertEquals(0f, latch.dragEnd, 0f)
        latch.onInteractionChanged(false)
    }

    @Test
    fun `resolveAppIndexRailCapacity enforces lower bound of 1 for drag and rendering alignment`() {
        assertEquals(1, resolveAppIndexRailCapacity(heightPx = 12f, tickHeightPx = 40f))
        assertEquals(1, resolveAppIndexRailCapacity(heightPx = 0f, tickHeightPx = 40f))
        assertEquals(1, resolveAppIndexRailCapacity(heightPx = -10f, tickHeightPx = 40f))
        assertEquals(1, resolveAppIndexRailCapacity(heightPx = Float.NaN, tickHeightPx = 40f))
        assertEquals(1, resolveAppIndexRailCapacity(heightPx = 200f, tickHeightPx = 0f))
        assertEquals(5, resolveAppIndexRailCapacity(heightPx = 210f, tickHeightPx = 40f))
        assertEquals(listOf(0), appIndexRailTicks(groupCount = 1, capacity = resolveAppIndexRailCapacity(12f, 40f)))
    }
}
