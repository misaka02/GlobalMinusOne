package com.example.globalminusone.core

import com.example.globalminusone.core.back.OverlayBackRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayBackRegistryTest {

    @Test
    fun emptyRegistry_returnsFalseAndReportsInactive() {
        val registry = OverlayBackRegistry()
        assertFalse(registry.hasActiveHandlers())
        assertFalse(registry.dispatchBack())
    }

    @Test
    fun multiPriorityDispatch_ordersHighestToLowestAndStopsOnConsumption() {
        val registry = OverlayBackRegistry()
        val visited = mutableListOf<String>()

        registry.register("editor", OverlayBackRegistry.PRIORITY_EDITOR) {
            visited += "editor"
            true
        }
        registry.register("browser", OverlayBackRegistry.PRIORITY_BROWSER_OR_FILE) {
            visited += "browser"
            false
        }
        registry.register("folder", OverlayBackRegistry.PRIORITY_FOLDER_BASE) {
            visited += "folder"
            false
        }
        registry.register("dialog", OverlayBackRegistry.PRIORITY_DIALOG) {
            visited += "dialog"
            true
        }
        registry.register("capture", OverlayBackRegistry.PRIORITY_CAPTURE_OVERLAY) {
            visited += "capture"
            false
        }

        assertTrue(registry.hasActiveHandlers())
        assertTrue(registry.dispatchBack())
        assertEquals(listOf("capture", "dialog"), visited)
    }

    @Test
    fun samePriorityHandlers_dispatchInLifoOrder() {
        val registry = OverlayBackRegistry()
        val visited = mutableListOf<String>()

        registry.register("modal_a", OverlayBackRegistry.PRIORITY_PROPERTY_MODAL) {
            visited += "modal_a"
            true
        }
        registry.register("modal_b", OverlayBackRegistry.PRIORITY_PROPERTY_MODAL) {
            visited += "modal_b"
            false
        }

        assertTrue(registry.dispatchBack())
        assertEquals(listOf("modal_b", "modal_a"), visited)
    }

    @Test
    fun unregister_isIdempotentAndDoesNotRemoveNewerRegistrationOfSameOwner() {
        val registry = OverlayBackRegistry()
        var firstCalls = 0
        var secondCalls = 0

        val unregisterFirst = registry.register("folder", OverlayBackRegistry.PRIORITY_FOLDER_INNER) {
            firstCalls++
            true
        }
        val unregisterSecond = registry.register("folder", OverlayBackRegistry.PRIORITY_FOLDER_INNER) {
            secondCalls++
            true
        }

        // Calling old unregister twice must NOT drop the newer registration for "folder"
        unregisterFirst()
        unregisterFirst()

        assertTrue(registry.dispatchBack())
        assertEquals(0, firstCalls)
        assertEquals(1, secondCalls)

        // Calling current unregister twice is idempotent and empties stack
        unregisterSecond()
        unregisterSecond()
        assertFalse(registry.hasActiveHandlers())
        assertFalse(registry.dispatchBack())
    }

    @Test
    fun selfUnregisterDuringDispatch_isSafeWithoutConcurrentModification() {
        val registry = OverlayBackRegistry()
        lateinit var unregisterSelf: () -> Unit
        val calls = mutableListOf<String>()

        unregisterSelf = registry.register("transient", OverlayBackRegistry.PRIORITY_FLOATING_POD) {
            calls += "transient"
            unregisterSelf()
            false
        }
        registry.register("fallback", OverlayBackRegistry.PRIORITY_EDITOR) {
            calls += "fallback"
            true
        }

        assertTrue(registry.dispatchBack())
        assertEquals(listOf("transient", "fallback"), calls)

        calls.clear()
        assertTrue(registry.dispatchBack())
        assertEquals(listOf("fallback"), calls)
    }

    @Test
    fun higherPriorityUnregisteringLowerPriority_skipsRemovedHandlerInSameDispatch() {
        val registry = OverlayBackRegistry()
        val calls = mutableListOf<String>()
        var unregisterLower: (() -> Unit)? = null

        unregisterLower = registry.register("lower_editor", OverlayBackRegistry.PRIORITY_EDITOR) {
            calls += "lower_editor"
            true
        }
        registry.register("higher_modal", OverlayBackRegistry.PRIORITY_DIALOG) {
            calls += "higher_modal"
            unregisterLower?.invoke()
            false
        }

        assertFalse(registry.dispatchBack())
        assertEquals(listOf("higher_modal"), calls)
        assertTrue(registry.hasActiveHandlers())
    }

    @Test
    fun throwingHandler_reportsErrorAndAllowsLowerPriorityHandlersToRun() {
        val errors = mutableListOf<Pair<String, String>>()
        val registry = OverlayBackRegistry { owner, failure ->
            errors += owner to (failure.message ?: failure.javaClass.simpleName)
        }
        val calls = mutableListOf<String>()

        registry.register("broken_modal", OverlayBackRegistry.PRIORITY_DIALOG) {
            calls += "broken_modal"
            throw IllegalStateException("modal boom")
        }
        registry.register("editor", OverlayBackRegistry.PRIORITY_EDITOR) {
            calls += "editor"
            true
        }

        assertTrue(registry.dispatchBack())
        assertEquals(listOf("broken_modal", "editor"), calls)
        assertEquals(listOf("broken_modal" to "modal boom"), errors)
    }

    @Test
    fun fatalErrorInHandler_propagatesInsteadOfBeingSwallowed() {
        val registry = OverlayBackRegistry()
        registry.register("fatal_owner", OverlayBackRegistry.PRIORITY_DIALOG) {
            throw AssertionError("fatal test error")
        }

        val thrown = runCatching { registry.dispatchBack() }.exceptionOrNull()
        assertTrue(thrown is AssertionError)
        assertEquals("fatal test error", thrown?.message)
    }

    @Test
    fun minPriorityScoping_unwindsModalAndFolderLayersWithoutTriggeringBrowserFileOrEditor() {
        val registry = OverlayBackRegistry()
        val dismissed = mutableListOf<String>()

        lateinit var unregPod: () -> Unit
        lateinit var unregDialog: () -> Unit
        lateinit var unregAgentOverlay: () -> Unit
        lateinit var unregAgentWindow: () -> Unit
        lateinit var unregProperty: () -> Unit
        lateinit var unregFolderInner: () -> Unit
        lateinit var unregFolderBase: () -> Unit
        lateinit var unregBrowser: () -> Unit
        lateinit var unregFile: () -> Unit
        lateinit var unregEditor: () -> Unit

        unregEditor = registry.register("editor", OverlayBackRegistry.PRIORITY_EDITOR) {
            dismissed += "editor"; unregEditor(); true
        }
        unregFile = registry.register("file", OverlayBackRegistry.PRIORITY_FILE_BROWSER) {
            dismissed += "file"; unregFile(); true
        }
        unregBrowser = registry.register("browser", OverlayBackRegistry.PRIORITY_BROWSER) {
            dismissed += "browser"; unregBrowser(); true
        }
        unregFolderBase = registry.register("folder_base", OverlayBackRegistry.PRIORITY_FOLDER_BASE) {
            dismissed += "folder_base"; unregFolderBase(); true
        }
        unregFolderInner = registry.register("folder_inner", OverlayBackRegistry.PRIORITY_FOLDER_INNER) {
            dismissed += "folder_inner"; unregFolderInner(); true
        }
        unregProperty = registry.register("property", OverlayBackRegistry.PRIORITY_PROPERTY_MODAL) {
            dismissed += "property"; unregProperty(); true
        }
        unregAgentWindow = registry.register("agent_window", OverlayBackRegistry.PRIORITY_AGENT_WINDOW) {
            dismissed += "agent_window"; unregAgentWindow(); true
        }
        unregAgentOverlay = registry.register("agent_overlay", OverlayBackRegistry.PRIORITY_AGENT_OVERLAY) {
            dismissed += "agent_overlay"; unregAgentOverlay(); true
        }
        unregDialog = registry.register("dialog", OverlayBackRegistry.PRIORITY_DIALOG) {
            dismissed += "dialog"; unregDialog(); true
        }
        unregPod = registry.register("pod", OverlayBackRegistry.PRIORITY_FLOATING_POD) {
            dismissed += "pod"; unregPod(); true
        }

        // Folder popup scoped back dispatch unwinds only layers >= PRIORITY_FOLDER_BASE.
        repeat(7) {
            assertTrue(registry.dispatchBack(minPriority = OverlayBackRegistry.PRIORITY_FOLDER_BASE))
        }
        assertFalse(registry.dispatchBack(minPriority = OverlayBackRegistry.PRIORITY_FOLDER_BASE))
        assertEquals(
            listOf("pod", "dialog", "agent_overlay", "agent_window", "property", "folder_inner", "folder_base"),
            dismissed
        )

        // Full panel back dispatch then unwinds Browser -> File -> Editor -> false (close panel).
        repeat(3) {
            assertTrue(registry.dispatchBack())
        }
        assertFalse(registry.dispatchBack())
        assertEquals(
            listOf(
                "pod", "dialog", "agent_overlay", "agent_window",
                "property", "folder_inner", "folder_base",
                "browser", "file", "editor"
            ),
            dismissed
        )
    }
}
