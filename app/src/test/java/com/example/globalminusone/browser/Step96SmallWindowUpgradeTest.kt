package com.example.globalminusone.browser

import android.content.SharedPreferences
import android.view.MotionEvent
import com.example.globalminusone.service.embedded.ApplicationWindowGeometryStore
import com.example.globalminusone.service.embedded.ApplicationWindowPlacement
import com.example.globalminusone.service.embedded.ApplicationWindowRect
import com.example.globalminusone.service.embedded.EmbeddedWindowDragSession
import com.example.globalminusone.service.embedded.WindowLayoutSnapshot
import com.example.globalminusone.service.embedded.resolveFloatingMenuMaxHeightPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Comprehensive JVM behavioral regression suite for `Step 9.6` small-window upgrades:
 * - Proportional VirtualDisplay resolution scaling (60% / 75% / 100%) + extreme/dirty bounds
 * - Render config persistence/sanitization & automatic SurfaceView -> TextureView zoom fallback
 * - High-refresh-rate `ACTION_MOVE` coalescing, multi-touch ordering, cancel eviction & reject cleanup
 * - Input injection mode selection (`WAIT_FOR_RESULT` for MOVE vs `WAIT_FOR_FINISH` for discrete/key)
 * - Dual-corner bottom-left resize (`resizeWindowFromLeft`) + rapid surface recreate & 6-window cap
 */
class Step96SmallWindowUpgradeTest {

    @Test
    fun viewportScaling_preservesLogicalDpWhileCuttingPixelBudgetAndClampsDirtyInputs() {
        // Standard 1080x2400 @ 480dpi (360dp x 800dp)
        val native = EmbeddedAppViewportPolicy.create(1080, 2400, 480, renderScale = 1.0f)
        val balanced = EmbeddedAppViewportPolicy.create(1080, 2400, 480, renderScale = 0.75f)
        val perf = EmbeddedAppViewportPolicy.create(1080, 2400, 480, renderScale = 0.60f)

        assertEquals(EmbeddedAppViewportPolicy.Viewport(1080, 2400, 480), native)
        assertEquals(EmbeddedAppViewportPolicy.Viewport(810, 1800, 360), balanced)
        assertEquals(EmbeddedAppViewportPolicy.Viewport(648, 1440, 288), perf)

        // Exact logical DP preserved across all 3 presets (zero layout crowding/distortion).
        listOf(native, balanced, perf).forEach { vp ->
            assertEquals(360f, vp.width * 160f / vp.densityDpi, 1.0f)
            assertEquals(800f, vp.height * 160f / vp.densityDpi, 1.0f)
        }
        assertTrue(balanced.width.toLong() * balanced.height < native.width.toLong() * native.height * 60 / 100)
        assertTrue(perf.width.toLong() * perf.height < native.width.toLong() * native.height * 40 / 100)

        // 2K / odd-aspect phone (1440x3200 @ 640dpi, 1264x2780 @ 560dpi) & reflow mode
        val twoK = EmbeddedAppViewportPolicy.create(1440, 3200, 640, renderScale = 0.75f)
        assertEquals(1080, twoK.width)
        assertEquals(2400, twoK.height)
        assertEquals(480, twoK.densityDpi)

        val reflowBalanced = EmbeddedAppViewportPolicy.reflow(520, 960, 480, renderScale = 0.75f)
        val reflowNative = EmbeddedAppViewportPolicy.reflow(520, 960, 480, renderScale = 1.0f)
        assertTrue(reflowBalanced.width * 160f / reflowBalanced.densityDpi >= 359f)
        assertTrue(reflowBalanced.height * 160f / reflowBalanced.densityDpi >= 639f)
        assertTrue(reflowBalanced.width < reflowNative.width)

        // Dirty / extreme / zero / NaN inputs stay strictly within backend limits
        listOf(
            EmbeddedAppViewportPolicy.create(0, 0, 0, Float.NaN),
            EmbeddedAppViewportPolicy.create(-100, 50000, 9999, Float.POSITIVE_INFINITY),
            EmbeddedAppViewportPolicy.create(1080, 2400, 480, -3f),
            EmbeddedAppViewportPolicy.reflow(0, -1, 10, Float.NEGATIVE_INFINITY),
            EmbeddedAppViewportPolicy.reflow(9000, 9000, 900, 0.1f)
        ).forEach { vp ->
            assertTrue("width=${vp.width} out of range", vp.width in 64..4096)
            assertTrue("height=${vp.height} out of range", vp.height in 64..4096)
            assertTrue("dpi=${vp.densityDpi} out of range", vp.densityDpi in 72..640)
            assertTrue("pixels out of budget", vp.width.toLong() * vp.height <= 8_388_608L)
        }
    }

    @Test
    fun renderConfig_defaultsToFlickerFreeTextureViewSanitizesCorruptValuesAndFallsBackOnZoomOrAlpha() {
        val defaultCfg = EmbeddedWindowRenderConfig.decode(null)
        assertEquals(EmbeddedRenderSurfaceMode.TEXTURE_VIEW, defaultCfg.surfaceMode)
        assertEquals(EmbeddedWindowRenderConfig.DEFAULT_RENDER_SCALE, defaultCfg.renderScale, 0.001f)
        assertEquals(1.0f, defaultCfg.windowAlpha, 0.001f)

        // Opt-in SurfaceView uses SurfaceView ONLY when opaque (alpha == 1f) and unzoomed (<= 1.001f);
        // transparently falls back to TextureView whenever zoomed > 100% or translucent (alpha < 100%).
        val surfaceOptIn = EmbeddedWindowRenderConfig(EmbeddedRenderSurfaceMode.SURFACE_VIEW, 0.75f, 1.0f)
        assertEquals(EmbeddedRenderSurfaceMode.SURFACE_VIEW, surfaceOptIn.effectiveSurfaceMode(1.0f))
        assertEquals(EmbeddedRenderSurfaceMode.TEXTURE_VIEW, surfaceOptIn.effectiveSurfaceMode(1.25f))
        assertEquals(EmbeddedRenderSurfaceMode.TEXTURE_VIEW, surfaceOptIn.effectiveSurfaceMode(2.0f))
        assertEquals(EmbeddedRenderSurfaceMode.SURFACE_VIEW, surfaceOptIn.effectiveSurfaceMode(Float.NaN))
        assertEquals(
            EmbeddedRenderSurfaceMode.TEXTURE_VIEW,
            surfaceOptIn.copy(windowAlpha = 0.85f).effectiveSurfaceMode(1.0f)
        )
        assertEquals(
            EmbeddedRenderSurfaceMode.TEXTURE_VIEW,
            surfaceOptIn.copy(windowAlpha = 0.55f).effectiveSurfaceMode(1.0f)
        )

        // Round-trip encode/decode (including case-insensitive engine decode)
        val custom = EmbeddedWindowRenderConfig(EmbeddedRenderSurfaceMode.SURFACE_VIEW, 0.60f, 0.70f)
        val decoded = EmbeddedWindowRenderConfig.decode(EmbeddedWindowRenderConfig.encode(custom))
        assertEquals(custom, decoded)
        assertEquals(
            EmbeddedRenderSurfaceMode.SURFACE_VIEW,
            EmbeddedWindowRenderConfig.decode("surface_view,0.75,1.0").surfaceMode
        )

        // Corrupt / out-of-range persisted payload falls back safely to TEXTURE_VIEW default
        val dirty = EmbeddedWindowRenderConfig.decode("UNKNOWN_ENGINE,NaN,99.5")
        assertEquals(EmbeddedRenderSurfaceMode.TEXTURE_VIEW, dirty.surfaceMode)
        assertEquals(EmbeddedWindowRenderConfig.DEFAULT_RENDER_SCALE, dirty.renderScale, 0.001f)
        assertEquals(1.0f, dirty.windowAlpha, 0.001f)

        val clamped = EmbeddedWindowRenderConfig(EmbeddedRenderSurfaceMode.SURFACE_VIEW, 0.10f, 0.05f).sanitized()
        assertEquals(EmbeddedWindowRenderConfig.MIN_RENDER_SCALE, clamped.renderScale, 0.001f)
        assertEquals(EmbeddedWindowRenderConfig.MIN_WINDOW_ALPHA, clamped.windowAlpha, 0.001f)

        // Store migration: v3.0.3 v1 payload with implicit SURFACE_VIEW preserves scale/alpha while
        // resetting surfaceMode to flicker-free TEXTURE_VIEW; explicit v2 opt-in persists afterwards.
        val prefs = InMemorySharedPrefs(mutableMapOf("embedded_render_config_v1" to "SURFACE_VIEW,0.6,0.85"))
        val store1 = EmbeddedWindowRenderConfigStore(prefs)
        val migrated = store1.load()
        assertEquals(EmbeddedRenderSurfaceMode.TEXTURE_VIEW, migrated.surfaceMode)
        assertEquals(0.60f, migrated.renderScale, 0.001f)
        assertEquals(0.85f, migrated.windowAlpha, 0.001f)
        store1.save(migrated.copy(surfaceMode = EmbeddedRenderSurfaceMode.SURFACE_VIEW, windowAlpha = 1.0f))
        val reloaded = EmbeddedWindowRenderConfigStore(prefs).load()
        assertEquals(EmbeddedRenderSurfaceMode.SURFACE_VIEW, reloaded.surfaceMode)
    }

    @Test
    fun touchCoalescer_coalescesHighRefreshMoveBurstsWhilePreservingMultiTouchAndCancelOrder() {
        val scheduled = ArrayDeque<Runnable>()
        val dispatched = mutableListOf<String>()
        val recycled = mutableListOf<String>()
        val coalescer = EmbeddedTouchCoalescer<String, Long>(
            schedule = { scheduled.addLast(it) },
            dispatch = { dispatched.add(it) },
            recycle = { recycled.add(it) }
        )

        // Burst while worker thread hasn't drained yet:
        // DOWN -> MOVE_1..MOVE_20 -> POINTER_DOWN -> MOVE_21..MOVE_30 -> POINTER_UP -> MOVE_31..MOVE_35 -> UP
        coalescer.enqueue("DOWN", 1L, isMove = false, isCancel = false)
        for (i in 1..20) coalescer.enqueue("MOVE_$i", 1L, isMove = true, isCancel = false)
        coalescer.enqueue("POINTER_DOWN", 1L, isMove = false, isCancel = false)
        for (i in 21..30) coalescer.enqueue("MOVE_$i", 1L, isMove = true, isCancel = false)
        coalescer.enqueue("POINTER_UP", 1L, isMove = false, isCancel = false)
        for (i in 31..35) coalescer.enqueue("MOVE_$i", 1L, isMove = true, isCancel = false)
        coalescer.enqueue("UP", 1L, isMove = false, isCancel = false)

        // Only 1 drain runnable should be scheduled; stale moves were already evicted & recycled.
        assertEquals(1, scheduled.size)
        assertEquals(7, coalescer.pendingCount())
        while (scheduled.isNotEmpty()) scheduled.removeFirst().run()

        assertEquals(
            listOf("DOWN", "MOVE_20", "POINTER_DOWN", "MOVE_30", "POINTER_UP", "MOVE_35", "UP"),
            dispatched
        )
        // Every single event (both evicted and dispatched) must be recycled exactly once.
        assertEquals(39, recycled.size)
        assertEquals(0, coalescer.pendingCount())

        // Cancel must evict trailing pending MOVE for the same stream immediately.
        dispatched.clear()
        recycled.clear()
        coalescer.enqueue("DOWN_2", 2L, isMove = false, isCancel = false)
        coalescer.enqueue("MOVE_A", 2L, isMove = true, isCancel = false)
        coalescer.enqueue("MOVE_B", 2L, isMove = true, isCancel = false)
        coalescer.enqueue("CANCEL_2", 2L, isMove = false, isCancel = true)
        while (scheduled.isNotEmpty()) scheduled.removeFirst().run()

        assertEquals(listOf("DOWN_2", "CANCEL_2"), dispatched)
        assertEquals(4, recycled.size)
    }

    @Test
    fun touchCoalescer_handlesExecutorRejectionAndStreamIsolationWithoutLeakingEvents() {
        val recycled = AtomicInteger(0)
        var rejectNext = true
        val dispatched = mutableListOf<String>()
        val coalescer = EmbeddedTouchCoalescer<String, Pair<Long, Long>>(
            schedule = { r ->
                if (rejectNext) throw RejectedExecutionException("executor shut down")
                r.run()
            },
            dispatch = { dispatched.add(it) },
            recycle = { recycled.incrementAndGet() }
        )

        var threw = false
        try {
            coalescer.enqueue("DOWN", 1L to 1L, isMove = false, isCancel = false)
        } catch (_: RejectedExecutionException) {
            threw = true
        }
        assertTrue(threw)
        assertEquals(1, recycled.get())
        assertEquals(0, coalescer.pendingCount())

        // After recovery, coalescer is not stuck in draining=true and dispatches across separate revisions.
        rejectNext = false
        coalescer.enqueue("MOVE_R1", 1L to 1L, isMove = true, isCancel = false)
        coalescer.enqueue("MOVE_R2", 1L to 2L, isMove = true, isCancel = false)
        assertEquals(listOf("MOVE_R1", "MOVE_R2"), dispatched)
        assertEquals(3, recycled.get())
    }

    @Test
    fun privilegedEngine_usesWaitForResultForMoveAndWaitForFinishForDiscreteAndKeyEvents() {
        assertEquals(1, PrivilegedChromeEngine.resolveInjectMode(MotionEvent.ACTION_MOVE, true))
        assertEquals(2, PrivilegedChromeEngine.resolveInjectMode(MotionEvent.ACTION_DOWN, true))
        assertEquals(2, PrivilegedChromeEngine.resolveInjectMode(MotionEvent.ACTION_UP, true))
        assertEquals(2, PrivilegedChromeEngine.resolveInjectMode(MotionEvent.ACTION_POINTER_DOWN, true))
        assertEquals(2, PrivilegedChromeEngine.resolveInjectMode(MotionEvent.ACTION_CANCEL, true))
        assertEquals(2, PrivilegedChromeEngine.resolveInjectMode(MotionEvent.ACTION_MOVE, false))
    }

    @Test
    fun dualCornerBottomLeftResize_anchorsTopRightAndRespectsAspectRatioAndScreenBounds() {
        val placement = ApplicationWindowPlacement(1080, 2200, 3f)
        placement.restoreSavedWindow(ApplicationWindowRect(300, 260, 600, 1000))
        val start = placement.window
        val rightEdge = start.x + start.width

        // Free-aspect drag bottom-left handle outward left (-120) and down (+150): top-right stays pinned.
        placement.resizeWindowFromLeft(start, dx = -120, dy = 150)
        assertEquals(rightEdge, placement.window.x + placement.window.width)
        assertEquals(start.y, placement.window.y)
        assertEquals(720, placement.window.width)
        assertEquals(1150, placement.window.height)

        // Dragging past left screen edge clamps x >= 0 cleanly without exceeding rightEdge.
        placement.resizeWindowFromLeft(start, dx = -2000, dy = 0)
        assertEquals(0, placement.window.x)
        assertEquals(rightEdge, placement.window.width)

        // Locked-aspect bottom-left resize maintains content ratio and right edge smoothly.
        placement.lockContentAspectRatio(1080, 2400, chromeW = 12, chromeH = 216, snapWindow = true)
        val lockedStart = placement.window
        val lockedRight = lockedStart.x + lockedStart.width
        placement.resizeWindowFromLeft(lockedStart, dx = -90, dy = 180)
        val resized = placement.window
        assertTrue("top-right anchor drift: ${abs((resized.x + resized.width) - lockedRight)}", abs((resized.x + resized.width) - lockedRight) <= 2)
        val contentRatio = (resized.width - 12).toFloat() / (resized.height - 216).toFloat()
        assertEquals(1080f / 2400f, contentRatio, 0.03f)
    }

    @Test
    fun surfaceLifecycleTrackerAndSixWindowRegistry_handleRapidRecreateAndWindowLimit() {
        val tracker = EmbeddedSurfaceTextureTracker<Any>()
        val s1 = Any()
        val s2 = Any()
        assertTrue(tracker.onAvailable(s1))
        assertNotNull(tracker.acquire(s1))
        tracker.onDestroyed(s1)
        // Destroyed surface must never be revived via fallback or stale sizeChanged.
        assertNull(tracker.current(s1))
        assertFalse(tracker.onSizeChanged(s1))
        assertFalse(tracker.onAvailable(s1))
        // Fresh recreated surface immediately resumes.
        assertTrue(tracker.onAvailable(s2))
        assertEquals(s2, tracker.acquire(null))

        val registry = EmbeddedWindowRegistry<String, Any>(limit = 6)
        val created = (1..6).map { i ->
            val token = Any()
            assertEquals(token, registry.add("pkg.$i") { token })
            token
        }
        assertNull(registry.add("pkg.7") { Any() })
        assertFalse("Wrong instance must not remove live slot", registry.remove("pkg.3", Any()))
        assertTrue(registry.remove("pkg.3", created[2]))
        assertNotNull(registry.add("pkg.7") { Any() })
    }

    @Test
    fun openingEngineHotSwitch_invalidatesInFlightOpenRevisionSoOutputRebindsInsteadOfBlackScreen() {
        val presentation = EmbeddedPresentationState()
        // openIfReady() captures outputRevision before async remote.open() completes.
        val openOutputRevision = presentation.revision
        assertFalse(presentation.attached)

        // User switches render engine (or opacity triggers compat fallback) while opening == true:
        // syncRenderSurfaceHost() calls presentation.outputLost() before tearing down old surface.
        presentation.outputLost()

        // Async remote.open() now returns on UI thread with new surface already ready:
        // confirmAttached(openOutputRevision) MUST return false so openIfReady() calls detach+rebind!
        assertFalse(presentation.confirmAttached(openOutputRevision))
        assertFalse(presentation.attached)

        // Subsequent attachOutputIfReady() uses the fresh revision and succeeds.
        val rebindRevision = presentation.revision
        assertTrue(presentation.confirmAttached(rebindRevision))
        assertTrue(presentation.attached)
    }

    @Test
    fun dragSessionAbortOnReconfigure_windowLayoutDeduplication_menuHeightCap_andTouchQueueHardening() {
        // 1. P1-5: Rotating screen during drag/resize aborts active drag session so stale pre-rotation
        //    ACTION_MOVE / ACTION_UP events cannot jump back or overwrite geometry.
        val drag = EmbeddedWindowDragSession()
        val preRotationRect = ApplicationWindowRect(120, 200, 600, 1000)
        val token = drag.begin(originX = 100f, originY = 200f, startRect = preRotationRect, resizeMode = 2)
        assertTrue(drag.isActive)
        val moveBeforeRotate = drag.deltaFor(token, 140f, 260f)
        assertNotNull(moveBeforeRotate)
        assertEquals(40, moveBeforeRotate!!.second)
        assertEquals(60, moveBeforeRotate.third)

        // reconfigure() aborts in-flight drag.
        assertTrue(drag.abort())
        assertFalse(drag.isActive)
        assertNull("Stale MOVE after rotation must be ignored", drag.deltaFor(token, 300f, 400f))
        assertNull("Stale UP after rotation must not commit", drag.finish(token))

        // 2. Open/focus layout snapshot deduplication avoids redundant WM updateViewLayout IPCs.
        val initial = WindowLayoutSnapshot(100, 200, 600, 1000, flags = 0x28, alpha = 0.85f)
        assertTrue(initial.matches(WindowLayoutSnapshot(100, 200, 600, 1000, flags = 0x28, alpha = 0.8502f)))
        assertFalse(initial.matches(initial.copy(alpha = 0.70f)))
        assertFalse(initial.matches(initial.copy(flags = 0x20028)))
        assertFalse(initial.matches(initial.copy(x = 120)))
        assertFalse(initial.matches(null))

        // 3. P1-6: PopupWindow max height stays strictly within short landscape available space.
        val landscapeCap = resolveFloatingMenuMaxHeightPx(displayHeightPx = 900, maxAvailableHeightPx = 460, density = 3f)
        assertTrue("Short landscape cap=$landscapeCap must leave room below anchor", landscapeCap in 360..420)
        val portraitCap = resolveFloatingMenuMaxHeightPx(displayHeightPx = 2400, maxAvailableHeightPx = 2000, density = 3f)
        assertTrue("Portrait cap=$portraitCap should fit comfortably", portraitCap in 1500..1900)

        // 4. Touch coalescer never drops terminal UP/CANCEL when queue is full, and resets draining on Error.
        val scheduled = ArrayDeque<Runnable>()
        val dispatched = mutableListOf<String>()
        val recycled = mutableListOf<String>()
        var failWithError = false
        val coalescer = EmbeddedTouchCoalescer<String, Long>(
            schedule = { scheduled.addLast(it) },
            dispatch = { ev ->
                if (failWithError) {
                    failWithError = false
                    throw AssertionError("simulated fatal dispatch error")
                }
                dispatched.add(ev)
            },
            recycle = { recycled.add(it) }
        )
        for (i in 1..128) coalescer.enqueue("DISCRETE_$i", 1L, isMove = false, isCancel = false, isTerminal = false)
        coalescer.enqueue("TERMINAL_UP", 1L, isMove = false, isCancel = false, isTerminal = true)
        while (scheduled.isNotEmpty()) scheduled.removeFirst().run()
        assertEquals("Terminal UP must always be delivered at queue cap", "TERMINAL_UP", dispatched.last())
        assertEquals(129, recycled.size)

        dispatched.clear()
        failWithError = true
        coalescer.enqueue("BOOM", 2L, isMove = false, isCancel = false)
        var caughtError = false
        try {
            while (scheduled.isNotEmpty()) scheduled.removeFirst().run()
        } catch (_: AssertionError) {
            caughtError = true
        }
        assertTrue(caughtError)
        // After Error in drainLoop, coalescer must NOT remain wedged in draining=true.
        coalescer.enqueue("AFTER_ERROR", 2L, isMove = false, isCancel = false)
        while (scheduled.isNotEmpty()) scheduled.removeFirst().run()
        assertEquals(listOf("AFTER_ERROR"), dispatched)

        // 5. GeometryStore safely survives corrupt non-String preference types without ClassCastException.
        val corruptPrefs = InMemorySharedPrefs(mutableMapOf("pkg_com.demo.app" to 12345))
        assertNull(ApplicationWindowGeometryStore(corruptPrefs).load("com.demo.app"))
    }

    private class InMemorySharedPrefs(private val map: MutableMap<String, Any?>) : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = map
        override fun getString(key: String?, defValue: String?): String? = map[key] as String? ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = defValue
        override fun getLong(key: String?, defValue: Long): Long = defValue
        override fun getFloat(key: String?, defValue: Float): Float = defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val staged = LinkedHashMap<String, Any?>()
            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { if (key != null) staged[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = this
            override fun remove(key: String?): SharedPreferences.Editor = apply { if (key != null) staged[key] = null }
            override fun clear(): SharedPreferences.Editor = apply { map.clear() }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                staged.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
        }
    }
}
