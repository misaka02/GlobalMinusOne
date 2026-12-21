package com.example.globalminusone.service

import android.view.WindowManager
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.service.overlay.ManagedOverlaySlot
import com.example.globalminusone.service.overlay.isOverlayWindowAttachedState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayWindowLayerSlotTest {

    private class FakeWindowView(
        val owner: String,
        var isAttachedToWindow: Boolean = false,
        var hasParent: Boolean = false
    )

    @Test
    fun syncRecreatesViewWithMatchingOwnerAcrossOverlayLevels() {
        val defaultMgr = "default-wm"
        val accMgr = "accessibility-wm"
        val slot = ManagedOverlaySlot<FakeWindowView, String>(defaultMgr)
        val calls = mutableListOf<String>()

        fun runSync(highest: Boolean, accessible: Boolean): FakeWindowView? =
            slot.sync(
                highestOverlay = highest,
                accessibilityAvailable = accessible,
                resolveAccessibilityManager = { accMgr },
                createView = { mgr -> FakeWindowView(mgr) },
                add = { m, v, type ->
                    assertEquals(m, v.owner)
                    calls += "add:$m:$type"
                },
                update = { m, v, type ->
                    assertEquals(m, v.owner)
                    calls += "update:$m:$type"
                },
                removeImmediate = { m, _ -> calls += "remove:$m" },
                onBeforeRemove = { calls += "before-remove" }
            )

        val ordinaryView = runSync(highest = false, accessible = true)!!
        assertEquals(defaultMgr, ordinaryView.owner)
        assertSame(ordinaryView, slot.view)
        assertEquals(defaultMgr, slot.registeredManager)
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, slot.registeredType)

        // Repeated sync in same mode updates the exact same View in place.
        val updatedView = runSync(highest = false, accessible = true)
        assertSame(ordinaryView, updatedView)
        assertEquals(listOf("add:default-wm:2038", "update:default-wm:2038"), calls)

        // Turning on highestOverlayLevel removes old View and builds a new View owned by accessibility-wm.
        calls.clear()
        val accView = runSync(highest = true, accessible = true)!!
        assertNotSame(ordinaryView, accView)
        assertEquals(accMgr, accView.owner)
        assertEquals(listOf("before-remove", "remove:default-wm", "add:accessibility-wm:2032"), calls)
        assertEquals(accMgr, slot.registeredManager)
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, slot.registeredType)

        // Turning off highestOverlayLevel recreates a clean View owned by default-wm.
        calls.clear()
        val restoredView = runSync(highest = false, accessible = true)!!
        assertNotSame(accView, restoredView)
        assertEquals(defaultMgr, restoredView.owner)
        assertEquals(listOf("before-remove", "remove:accessibility-wm", "add:default-wm:2038"), calls)
        assertEquals(defaultMgr, slot.registeredManager)
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, slot.registeredType)
    }

    @Test
    fun accessibilityAddFailureRecreatesFallbackViewAndRecordsError() {
        val defaultMgr = "default-wm"
        val accMgr = "accessibility-wm"
        val slot = ManagedOverlaySlot<FakeWindowView, String>(defaultMgr)
        var failAccAdd = true
        val errors = mutableListOf<Throwable>()
        val updatedWith = mutableListOf<String>()

        val result = slot.sync(
            highestOverlay = true,
            accessibilityAvailable = true,
            resolveAccessibilityManager = { accMgr },
            createView = { mgr -> FakeWindowView(mgr) },
            add = { m, _, _ ->
                if (m == accMgr && failAccAdd) throw IllegalStateException("acc add denied")
            },
            update = { _, _, _ -> },
            removeImmediate = { _, _ -> },
            onFailure = { errors += it }
        )!!

        assertEquals(1, errors.size)
        assertEquals(defaultMgr, result.owner)
        assertEquals(defaultMgr, slot.registeredManager)
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, slot.registeredType)
        assertNotNull(slot.lastAccessibilityError)
        assertTrue(slot.lastAccessibilityError!!.contains("IllegalStateException"))

        // Reset clears error and allows retrying with a fresh accessibility-owned View.
        failAccAdd = false
        slot.resetAccessibilityFailure()
        assertNull(slot.lastAccessibilityError)
        val retried = slot.sync(
            highestOverlay = true,
            accessibilityAvailable = true,
            resolveAccessibilityManager = { accMgr },
            createView = { mgr -> FakeWindowView(mgr) },
            add = { _, _, _ -> },
            update = { _, _, _ -> },
            removeImmediate = { _, _ -> }
        )!!
        assertNotSame(result, retried)
        assertEquals(accMgr, retried.owner)
        assertEquals(accMgr, slot.registeredManager)
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, slot.registeredType)
        assertNull(slot.lastAccessibilityError)

        slot.updateLayout(retried) { mgr, _, registeredType ->
            updatedWith += "$mgr:$registeredType"
        }
        assertEquals(listOf("accessibility-wm:2032"), updatedWith)

        slot.remove(removeImmediate = { mgr, _ -> assertEquals(accMgr, mgr) })
        assertNull(slot.view)
        assertNull(slot.registeredManager)
    }

    @Test
    fun updateFailureOrDetachedViewLogsSlotReattachAndMarksBeforeRemove() {
        AppRuntimeLogStore.clearLogs()
        val defaultMgr = "default-wm"
        val slot = ManagedOverlaySlot<FakeWindowView, String>(defaultMgr)
        var attached = true
        var failUpdate = false
        val beforeRemoveViews = mutableListOf<FakeWindowView>()

        val first = slot.sync(
            highestOverlay = false,
            accessibilityAvailable = false,
            resolveAccessibilityManager = { null },
            createView = { mgr -> FakeWindowView(mgr) },
            add = { _, _, _ -> },
            update = { _, _, _ -> if (failUpdate) throw IllegalArgumentException("not attached") },
            removeImmediate = { _, _ -> },
            isAttached = { attached },
            onBeforeRemove = { beforeRemoveViews += it }
        )!!

        // Detach detected via isAttached -> logs SLOT_REATTACH and marks old view before removal.
        attached = false
        val second = slot.sync(
            highestOverlay = false,
            accessibilityAvailable = false,
            resolveAccessibilityManager = { null },
            createView = { mgr -> FakeWindowView(mgr) },
            add = { _, _, _ -> attached = true },
            update = { _, _, _ -> },
            removeImmediate = { _, _ -> },
            isAttached = { attached },
            onBeforeRemove = { beforeRemoveViews += it }
        )!!
        assertNotSame(first, second)
        assertEquals(listOf(first), beforeRemoveViews)
        val firstReattachLog = AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 10)
            .firstOrNull { it.code == "SLOT_REATTACH" }
        assertNotNull(firstReattachLog)
        assertTrue(firstReattachLog!!.message.contains("detached", ignoreCase = true))

        // Update exception fallback also logs SLOT_REATTACH with failure reason.
        AppRuntimeLogStore.clearLogs()
        failUpdate = true
        val third = slot.sync(
            highestOverlay = false,
            accessibilityAvailable = false,
            resolveAccessibilityManager = { null },
            createView = { mgr -> FakeWindowView(mgr) },
            add = { _, _, _ -> },
            update = { _, _, _ -> if (failUpdate) throw IllegalArgumentException("not attached") },
            removeImmediate = { _, _ -> },
            isAttached = { true },
            onBeforeRemove = { beforeRemoveViews += it }
        )!!
        assertNotSame(second, third)
        assertEquals(listOf(first, second), beforeRemoveViews)
        val secondReattachLog = AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 10)
            .firstOrNull { it.code == "SLOT_REATTACH" }
        assertNotNull(secondReattachLog)
        assertTrue(secondReattachLog!!.message.contains("IllegalArgumentException"))
        AppRuntimeLogStore.clearLogs()
    }

    @Test
    fun preFirstFrameAddViewUpdatesInPlaceWithoutTriggeringSlotReattach() {
        AppRuntimeLogStore.clearLogs()
        val defaultMgr = "default-wm"
        val slot = ManagedOverlaySlot<FakeWindowView, String>(defaultMgr)
        val beforeRemoveViews = mutableListOf<FakeWindowView>()
        var updateCount = 0

        fun syncOnce(): FakeWindowView = slot.sync(
            highestOverlay = false,
            accessibilityAvailable = false,
            resolveAccessibilityManager = { null },
            createView = { mgr -> FakeWindowView(mgr) },
            add = { _, v, _ ->
                // Simulate WindowManager.addView(): parent is assigned synchronously,
                // while isAttachedToWindow remains false until the next frame.
                v.hasParent = true
                v.isAttachedToWindow = false
            },
            update = { _, _, _ -> updateCount += 1 },
            removeImmediate = { _, v ->
                v.hasParent = false
                v.isAttachedToWindow = false
            },
            isAttached = { v -> isOverlayWindowAttachedState(v.isAttachedToWindow, v.hasParent) },
            onBeforeRemove = { beforeRemoveViews += it }
        )!!

        val first = syncOnce()
        assertTrue(first.hasParent)
        assertTrue(!first.isAttachedToWindow)

        // Immediate follow-up sync before first frame must update in place without SLOT_REATTACH.
        val second = syncOnce()
        assertSame(first, second)
        assertEquals(1, updateCount)
        assertTrue(beforeRemoveViews.isEmpty())
        assertNull(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 10)
                .firstOrNull { it.code == "SLOT_REATTACH" }
        )

        // Genuine detach (both isAttachedToWindow=false and parent=null) must still trigger reattach.
        first.hasParent = false
        first.isAttachedToWindow = false
        val third = syncOnce()
        assertNotSame(first, third)
        assertEquals(listOf(first), beforeRemoveViews)
        assertNotNull(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 10)
                .firstOrNull { it.code == "SLOT_REATTACH" }
        )
        AppRuntimeLogStore.clearLogs()
    }
}
