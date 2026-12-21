package com.example.globalminusone

import android.view.WindowManager
import com.example.globalminusone.browser.EmbeddedSerialCleanup
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.EdgeTriggerModeProfile
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.service.overlay.PanelWindowBackend
import com.example.globalminusone.service.overlay.PanelWindowHost
import com.example.globalminusone.service.overlay.WidgetAuthorizationGuard
import com.example.globalminusone.service.overlay.WidgetLifecycleReconciler
import com.example.globalminusone.service.overlay.isOverlayCoreWindowsReady
import com.example.globalminusone.ui.panel.keyboard.isFloatingPodHexInputInvalid
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class V2350Wave9PanelEditOverlayTest {

    private fun readSource(relativeFromAppRoot: String): String {
        val candidates = listOf(File(relativeFromAppRoot), File("app", relativeFromAppRoot))
        val target = candidates.firstOrNull { it.isFile }
            ?: error("Source file not found from ${File(".").absolutePath}: $relativeFromAppRoot")
        return target.readText()
    }

    @Test
    fun `r23_02 side pulldown normalizes invalid top or bottom position across decode and updates`() {
        val rawState = GlobalMinusOneState(
            triggerConfig = TriggerConfig(
                triggerWay = TriggerWay.SIDE_PULLDOWN,
                triggerPosition = TriggerPosition.TOP,
                sidePullHorizontalOffsetDp = 999,
                modeProfiles = mapOf(
                    TriggerWay.SIDE_PULLDOWN.name to EdgeTriggerModeProfile(triggerPosition = TriggerPosition.BOTTOM)
                )
            )
        )
        val decoded = ConfigurationCodec.decodeValidatedState(ConfigurationCodec.encode(rawState))
        assertEquals(TriggerPosition.LEFT, decoded.triggerConfig.triggerPosition)
        assertEquals(
            TriggerPosition.LEFT,
            decoded.triggerConfig.modeProfiles[TriggerWay.SIDE_PULLDOWN.name]?.triggerPosition
        )
        assertEquals(160, decoded.triggerConfig.sidePullHorizontalOffsetDp)

        assertEquals(
            TriggerPosition.LEFT,
            TriggerModeProfilePolicy.effectiveTriggerPosition(
                TriggerConfig(triggerWay = TriggerWay.SIDE_PULLDOWN, triggerPosition = TriggerPosition.BOTTOM)
            )
        )
        assertEquals(
            TriggerPosition.BOTTOM,
            TriggerModeProfilePolicy.effectiveTriggerPosition(
                TriggerConfig(triggerWay = TriggerWay.SLIDE, triggerPosition = TriggerPosition.BOTTOM)
            )
        )

        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(
            repo.updateTriggerConfig {
                it.copy(triggerWay = TriggerWay.SIDE_PULLDOWN, triggerPosition = TriggerPosition.BOTTOM)
            }
        )
        assertEquals(TriggerPosition.LEFT, repo.state.value.triggerConfig.triggerPosition)
    }

    @Test
    fun `r12_03 widget reconciler defers pending deletion during authorization instead of dropping it`() {
        WidgetAuthorizationGuard.configureStore(MemoryPreferences()) { 1_000L }
        try {
            val deleted = mutableListOf<Int>()
            val reconciler = WidgetLifecycleReconciler { id -> deleted += id; true }
            WidgetAuthorizationGuard.markAuthorizing(42)

            reconciler.onMemoryRetainedChanged(setOf(42), emptySet(), requiredDiskRevision = 2L)
            reconciler.onDiskRevisionCommitted(2L, emptySet(), emptySet())
            assertTrue(deleted.isEmpty())

            WidgetAuthorizationGuard.unmarkAuthorizing(42)
            val released = reconciler.drainPendingRemovals()
            assertEquals(listOf(42), released)
            assertEquals(listOf(42), deleted)

            reconciler.onMemoryRetainedChanged(setOf(7), emptySet(), requiredDiskRevision = 3L)
            reconciler.onDiskRevisionCommitted(3L, setOf(7), emptySet())
            reconciler.onDiskRevisionCommitted(4L, emptySet(), emptySet())
            assertEquals(listOf(42), deleted)
        } finally {
            WidgetAuthorizationGuard.configureStore(null)
        }
    }

    @Test
    fun `r12_06 edit baseline keeps concurrent advancedConfig edits across ordinary writes and discard`() {
        val initial = GlobalMinusOneState(
            pages = listOf(PageConfig(id = "p1", name = "One")),
            advancedConfig = AdvancedConfig(eyeProtectionEnabled = false, gridColumns = 32),
            triggerConfig = TriggerConfig().withTouchGeometry(offsetPercent = 70, heightPercent = 20)
        )
        val prefs = MemoryPreferences(mapOf("state_json_v5" to ConfigurationCodec.encode(initial)))
        val repo = MinusOneRepository(prefs)

        assertTrue(repo.setEditMode(true))
        assertTrue(
            repo.updateAdvancedConfig {
                it.copy(eyeProtectionEnabled = true, blacklistPackages = setOf("com.example.game"))
            }
        )
        assertFalse(repo.hasPanelEditChanges())

        repo.addComponentToPage(0, ComponentItem(id = "note-1", type = ComponentType.NOTE_CARD))
        assertTrue(repo.updateTriggerConfig { it.withTouchGeometry(offsetPercent = 25, heightPercent = 25) })
        assertTrue(repo.updateAdvancedConfig { it.copy(gridColumns = 20) })
        assertTrue(repo.hasPanelEditChanges())

        val persistedMidEdit = MinusOneRepository(prefs).state.value
        assertTrue(persistedMidEdit.advancedConfig.eyeProtectionEnabled)
        assertEquals(setOf("com.example.game"), persistedMidEdit.advancedConfig.blacklistPackages)
        assertEquals(32, persistedMidEdit.advancedConfig.gridColumns)
        assertTrue(persistedMidEdit.pages.single().components.isEmpty())

        assertTrue(repo.finishPanelEdit(save = false))
        assertTrue(repo.state.value.advancedConfig.eyeProtectionEnabled)
        assertEquals(setOf("com.example.game"), repo.state.value.advancedConfig.blacklistPackages)
        assertEquals(32, repo.state.value.advancedConfig.gridColumns)
        assertTrue(repo.state.value.pages.single().components.isEmpty())
        assertEquals(70, repo.state.value.triggerConfig.touchOffsetPercent)
    }

    @Test
    fun `a112 pod hex validator flags invalid non blank colors while allowing empty and valid rrggbb`() {
        assertFalse(isFloatingPodHexInputInvalid(""))
        assertFalse(isFloatingPodHexInputInvalid("   "))
        assertFalse(isFloatingPodHexInputInvalid("#1E222B"))
        assertFalse(isFloatingPodHexInputInvalid("FFFFFF"))

        assertTrue(isFloatingPodHexInputInvalid("#123"))
        assertTrue(isFloatingPodHexInputInvalid("#12345G"))
        assertTrue(isFloatingPodHexInputInvalid("bad"))
    }

    @Test
    fun `r16_06 overlay core readiness does not depend on optional eye protection window`() {
        assertTrue(isOverlayCoreWindowsReady(true, true, true, true, true))
        assertFalse(isOverlayCoreWindowsReady(false, true, true, true, true))
        assertFalse(isOverlayCoreWindowsReady(true, false, true, true, true))
        assertFalse(isOverlayCoreWindowsReady(true, true, false, true, true))
        assertFalse(isOverlayCoreWindowsReady(true, true, true, false, true))
        assertFalse(isOverlayCoreWindowsReady(true, true, true, true, false))

        val serviceSrc = readSource("src/main/java/com/example/globalminusone/service/OverlayService.kt")
        assertTrue(serviceSrc.contains("isOverlayCoreWindowsReady("))
        assertFalse(serviceSrc.contains("eyeProtectionView != null"))
    }

    @Test
    fun `r12_02 panel window host rolls back failed attach attempts cleanly`() {
        var failAdd = true
        var rollbackCount = 0
        val backend = object : PanelWindowBackend<Any, String> {
            override val defaultManager = "ordinary"
            override var manager = defaultManager
            override var type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            override var view = Any()
            override fun prepareForAttach(targetType: Int, targetManager: String) {
                type = targetType
                manager = targetManager
                view = Any()
            }
            override fun update(view: Any) = Unit
            override fun removeImmediate(view: Any) = Unit
            override fun add(view: Any) {
                if (failAdd) throw IllegalStateException("add failed")
            }
            override fun rollbackFailedAttach() {
                rollbackCount += 1
            }
        }
        val host = PanelWindowHost(backend) { _, _ -> }

        host.recover(highestOverlay = false, accessibilityAvailable = false) { null }
        assertFalse(host.registered)
        assertEquals(1, rollbackCount)

        host.recover(highestOverlay = true, accessibilityAvailable = true) { "acc" }
        assertFalse(host.registered)
        assertEquals(3, rollbackCount)

        failAdd = false
        host.recover(highestOverlay = false, accessibilityAvailable = false) { null }
        assertTrue(host.registered)
        assertEquals(3, rollbackCount)

        val serviceSrc = readSource("src/main/java/com/example/globalminusone/service/OverlayService.kt")
        assertTrue(serviceSrc.contains("private fun preparePanelForDragging(forEdgeDrag: Boolean = false): Boolean"))
        assertTrue(serviceSrc.contains("if (!preparePanelForDragging())"))
    }

    @Test
    fun `widget save coordinator supports retry after flush failure and deduplicates tracked id`() {
        @Suppress("DEPRECATION")
        WidgetSaveCoordinator.resetForTest(Dispatchers.Unconfined)
        try {
            val unmarked = AtomicInteger(0)
            WidgetSaveCoordinator.startOrRetryFlush(
                appWidgetId = 88,
                flush = { false },
                onSucceeded = { unmarked.incrementAndGet() }
            )
            assertEquals(WidgetSaveStatus(88, WidgetSavePhase.FAILED), WidgetSaveCoordinator.status.value)
            assertEquals(0, unmarked.get())
            assertTrue(WidgetSaveCoordinator.isTracked(88))

            WidgetSaveCoordinator.startOrRetryFlush(
                appWidgetId = 88,
                flush = { true },
                onSucceeded = { unmarked.incrementAndGet() }
            )
            assertEquals(WidgetSaveStatus(88, WidgetSavePhase.SUCCEEDED), WidgetSaveCoordinator.status.value)
            assertEquals(1, unmarked.get())

            WidgetSaveCoordinator.startOrRetryFlush(
                appWidgetId = 88,
                flush = { true },
                onSucceeded = { unmarked.incrementAndGet() }
            )
            assertEquals(1, unmarked.get())

            WidgetSaveCoordinator.consume(88)
            assertEquals(WidgetSavePhase.IDLE, WidgetSaveCoordinator.status.value.phase)
            assertFalse(WidgetSaveCoordinator.isTracked(88))
        } finally {
            WidgetSaveCoordinator.resetForTest()
        }
    }

    @Test
    fun `a032 and sonar followups reset panel close UI states and restore interrupt flag`() {
        val cleanupSrc = readSource("src/main/java/com/example/globalminusone/browser/EmbeddedSerialCleanup.java")
        assertTrue(cleanupSrc.contains("catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }"))

        val panelSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/MinusOnePanel.kt")
        val drawerSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/cards/IndexedAppDrawer.kt")
        assertTrue(panelSrc.contains("LocalPanelOpen provides isPanelOpen"))
        assertTrue(panelSrc.contains("showNineKeyMenu = false"))
        assertTrue(panelSrc.contains("showAddComponent = false"))
        assertTrue(panelSrc.contains("editingComponent = null"))
        assertTrue(drawerSrc.contains("LocalPanelOpen"))
        assertTrue(drawerSrc.contains("filter = \"\""))

        val latch = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        try {
            EmbeddedSerialCleanup.releaseBounded(worker, { latch.countDown() }, 200L)
            assertTrue(latch.await(2, TimeUnit.SECONDS))
        } finally {
            worker.shutdownNow()
        }
    }
}
