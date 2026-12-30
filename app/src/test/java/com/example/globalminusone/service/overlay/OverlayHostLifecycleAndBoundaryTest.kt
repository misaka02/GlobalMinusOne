package com.example.globalminusone.service.overlay

import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.view.WindowManager
import androidx.lifecycle.Lifecycle
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.data.AppAppearanceOverride
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.operations.collectPanelIconAssetTargets
import com.example.globalminusone.data.operations.resolveEffectivePackageName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayHostLifecycleAndBoundaryTest {

    @Test
    fun lifecycleState_handlesColdInitPartialFailureRetryAndIdempotentDestroy() {
        val state = OverlayServiceLifecycleState()
        assertEquals(OverlayServicePhase.NEW, state.phase)
        assertFalse(state.isInitialized)
        assertTrue(state.canAcceptStartCommand())

        state.markCreated()
        assertEquals(OverlayServicePhase.CREATED, state.phase)

        // Simulate partial initialization failure -> rollback allows clean retry.
        assertTrue(state.beginInitialization())
        assertEquals(OverlayServicePhase.INITIALIZING, state.phase)
        assertFalse(state.beginInitialization())
        state.rollbackFailedInitialization()
        assertEquals(OverlayServicePhase.CREATED, state.phase)
        assertFalse(state.isInitialized)

        // Retry succeeds -> transitions to READY.
        assertTrue(state.beginInitialization())
        state.foregroundReady = true
        state.markInitialized()
        assertEquals(OverlayServicePhase.READY, state.phase)
        assertTrue(state.isInitialized)
        assertTrue(state.isActive)
        assertFalse(state.beginInitialization())

        // Idempotent destroy clears foregroundReady and blocks further starts/inits.
        assertTrue(state.beginDestroy())
        assertFalse(state.beginDestroy())
        assertEquals(OverlayServicePhase.DESTROYING, state.phase)
        assertFalse(state.foregroundReady)
        assertFalse(state.isActive)
        assertFalse(state.canAcceptStartCommand())
        assertFalse(state.beginInitialization())

        state.markDestroyed()
        assertEquals(OverlayServicePhase.DESTROYED, state.phase)
        assertFalse(state.canAcceptStartCommand())
    }

    @Test
    fun lifecycleState_preventsDuplicateCollectorsAndPostDestroyClaim() {
        val state = OverlayServiceLifecycleState()
        state.markCreated()
        assertTrue(state.claimCollectorsStart())
        assertFalse(state.claimCollectorsStart())

        val tearingDown = OverlayServiceLifecycleState()
        tearingDown.markCreated()
        assertTrue(tearingDown.beginDestroy())
        assertFalse(tearingDown.claimCollectorsStart())
    }

    @Test
    fun panelWindowHostDestroy_resetsRegistrationAccessibilityErrorAndInvokesBackendDestroy() {
        var destroyCalls = 0
        var failAccAdd = true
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
                if (failAccAdd && type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) {
                    throw IllegalStateException("acc bad token")
                }
            }
            override fun destroy() {
                destroyCalls += 1
            }
        }
        val host = PanelWindowHost(backend) { _, _ -> }

        host.recover(highestOverlay = true, accessibilityAvailable = true) { "acc" }
        assertTrue(host.registered)
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, host.activeType)
        assertTrue(host.lastAccessibilityError?.contains("IllegalStateException") == true)

        host.destroy()
        assertEquals(1, destroyCalls)
        assertFalse(host.registered)
        assertNull(host.activeType)
        assertNull(host.lastAccessibilityError)

        // Fresh recovery after destroy can retry accessibility layer cleanly.
        failAccAdd = false
        host.recover(highestOverlay = true, accessibilityAvailable = true) { "acc" }
        assertTrue(host.registered)
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, host.activeType)
    }

    @Test
    fun eyeProtectionWindowHost_syncsAuthorizationCaptureHideRemovalAndIdempotentDestroy() {
        data class FakeEyeView(var color: Int, var visible: Boolean)

        val added = mutableListOf<FakeEyeView>()
        val removed = mutableListOf<FakeEyeView>()
        val failures = mutableListOf<String>()
        var destroying = false

        val backend = object : EyeProtectionWindowBackend<FakeEyeView> {
            override fun createView(colorArgb: Int, visible: Boolean) = FakeEyeView(colorArgb, visible)
            override fun updateVisual(view: FakeEyeView, colorArgb: Int, visible: Boolean) {
                view.color = colorArgb
                view.visible = visible
            }
            override fun isVisible(view: FakeEyeView) = view.visible
            override fun setVisible(view: FakeEyeView, visible: Boolean) { view.visible = visible }
            override fun updateLayout(view: FakeEyeView) = Unit
            override fun removeImmediate(view: FakeEyeView) { removed += view }
            override fun remove(view: FakeEyeView) { removed += view }
            override fun add(view: FakeEyeView) { added += view }
        }

        val host = OverlayEyeProtectionWindowHost(
            backend = backend,
            isDestroying = { destroying },
            onFailure = { code, _ -> failures += code }
        )

        host.sync(enabled = true, colorArgb = 0x33FFAA00, authorizationPending = false)
        assertTrue(host.isAttached)
        assertEquals(1, added.size)
        assertTrue(added.single().visible)
        assertEquals(0x33FFAA00, added.single().color)

        // Capture hide hides visible tint and returns true; second hide returns false.
        assertTrue(host.hideForCapture())
        assertFalse(added.single().visible)
        assertFalse(host.hideForCapture())

        // Restore respects authorizationPending.
        host.restoreAfterCapture(enabled = true, authorizationPending = true)
        assertFalse(added.single().visible)
        host.restoreAfterCapture(enabled = true, authorizationPending = false)
        assertTrue(added.single().visible)

        // Disable removes the view cleanly.
        host.sync(enabled = false, colorArgb = 0x33FFAA00, authorizationPending = false)
        assertFalse(host.isAttached)
        assertEquals(1, removed.size)

        // Re-enable then destroy -> idempotent and post-destroy sync never re-adds.
        host.sync(enabled = true, colorArgb = 0x2200FF00, authorizationPending = false)
        assertTrue(host.isAttached)
        destroying = true
        host.destroy()
        host.destroy()
        assertFalse(host.isAttached)
        assertEquals(2, removed.size)

        host.sync(enabled = true, colorArgb = 0x2200FF00, authorizationPending = false)
        assertFalse(host.isAttached)
        assertEquals(2, added.size)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun eyeProtectionWindowHost_toleratesIllegalArgumentOnRemoveAndLogsUnexpectedFailure() {
        var removeThrows: Exception? = null
        val failures = mutableListOf<String>()
        val backend = object : EyeProtectionWindowBackend<Any> {
            override fun createView(colorArgb: Int, visible: Boolean) = Any()
            override fun updateVisual(view: Any, colorArgb: Int, visible: Boolean) = Unit
            override fun isVisible(view: Any) = true
            override fun setVisible(view: Any, visible: Boolean) = Unit
            override fun updateLayout(view: Any) = Unit
            override fun removeImmediate(view: Any) = Unit
            override fun remove(view: Any) { removeThrows?.let { throw it } }
            override fun add(view: Any) = Unit
        }
        val host = OverlayEyeProtectionWindowHost(backend, isDestroying = { false }) { code, _ ->
            failures += code
        }

        host.sync(enabled = true, colorArgb = 0x11000000, authorizationPending = false)
        removeThrows = IllegalArgumentException("not attached")
        host.sync(enabled = false, colorArgb = 0x11000000, authorizationPending = false)
        assertTrue(failures.isEmpty())
        assertFalse(host.isAttached)

        host.sync(enabled = true, colorArgb = 0x11000000, authorizationPending = false)
        removeThrows = IllegalStateException("wm binder dead")
        host.destroy()
        assertEquals(listOf("EYE_PROTECTION_REMOVE_FAIL"), failures)
        assertFalse(host.isAttached)
    }

    @Test
    fun systemReceiverRegistry_registersIdempotentlyRetriesFailedReceiverAndUnregistersCleanly() {
        val registered = mutableListOf<BroadcastReceiver>()
        val unregistered = mutableListOf<BroadcastReceiver>()
        val failures = mutableListOf<String>()
        var failSecondRegister = true

        val registry = OverlaySystemReceiverRegistry(
            registerReceiver = { receiver, _ ->
                if (failSecondRegister && registered.size == 1) {
                    throw SecurityException("receiver limit")
                }
                registered += receiver
            },
            unregisterReceiver = { receiver -> unregistered += receiver },
            onPackageChanged = {},
            onTimeChanged = {},
            onFailure = { code, _ -> failures += code },
            createPackageFilter = { IntentFilter() },
            createTimeFilter = { IntentFilter() }
        )

        registry.registerAll()
        assertTrue(registry.isPackageReceiverRegistered)
        assertFalse(registry.isTimeReceiverRegistered)
        assertEquals(listOf("TIME_RECEIVER_REGISTER_FAIL"), failures)

        // Retry only registers the missing receiver (package receiver is not duplicated).
        failSecondRegister = false
        registry.registerAll()
        assertTrue(registry.isPackageReceiverRegistered)
        assertTrue(registry.isTimeReceiverRegistered)
        assertEquals(2, registered.size)

        // Idempotent second call does nothing.
        registry.registerAll()
        assertEquals(2, registered.size)

        // Unregister removes both cleanly and is idempotent.
        registry.unregisterAll()
        registry.unregisterAll()
        assertFalse(registry.isPackageReceiverRegistered)
        assertFalse(registry.isTimeReceiverRegistered)
        assertEquals(2, unregistered.size)
    }

    @Test
    fun composeLifecycleOwner_enforcesMonotonicTransitionsAndIdempotentDestroy() {
        val owner = OverlayComposeLifecycleOwner(unsafeMainThreadCheck = true)
        assertEquals(Lifecycle.State.INITIALIZED, owner.lifecycle.currentState)
        assertFalse(owner.isDestroyed)

        // Out-of-order start/resume before create are ignored safely.
        owner.onStart()
        owner.onResume()
        assertEquals(Lifecycle.State.INITIALIZED, owner.lifecycle.currentState)

        owner.onCreate()
        owner.onCreate() // idempotent
        assertEquals(Lifecycle.State.CREATED, owner.lifecycle.currentState)

        owner.onStart()
        owner.onStart()
        assertEquals(Lifecycle.State.STARTED, owner.lifecycle.currentState)

        owner.onResume()
        owner.onResume()
        assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)

        owner.onPause()
        owner.onPause()
        assertEquals(Lifecycle.State.STARTED, owner.lifecycle.currentState)

        owner.onStop()
        owner.onStop()
        assertEquals(Lifecycle.State.CREATED, owner.lifecycle.currentState)

        owner.onDestroy()
        owner.onDestroy() // idempotent
        assertTrue(owner.isDestroyed)
        assertEquals(Lifecycle.State.DESTROYED, owner.lifecycle.currentState)

        // Post-destroy lifecycle calls never throw or regress state.
        owner.onCreate()
        owner.onStart()
        owner.onResume()
        assertEquals(Lifecycle.State.DESTROYED, owner.lifecycle.currentState)
    }

    @Test
    fun overlayBackRegistry_dispatchesPanelHierarchyInDeterministicPriorityOrder() {
        val registry = OverlayBackRegistry()
        val visited = mutableListOf<String>()
        var modalHandled = false
        var browserHandled = false
        var fileHandled = false
        var editorHandled = true

        val unregisterModal = registry.register("panel.modal_host", OverlayBackRegistry.PRIORITY_DIALOG) {
            visited += "modal"; modalHandled
        }
        val unregisterBrowser = registry.register("panel.browser", OverlayBackRegistry.PRIORITY_BROWSER) {
            visited += "browser"; browserHandled
        }
        val unregisterFile = registry.register("panel.file", OverlayBackRegistry.PRIORITY_FILE_BROWSER) {
            visited += "file"; fileHandled
        }
        val unregisterEditor = registry.register("panel.editor", OverlayBackRegistry.PRIORITY_EDITOR) {
            visited += "editor"; editorHandled
        }

        assertTrue(registry.dispatchBack())
        assertEquals(listOf("modal", "browser", "file", "editor"), visited)

        visited.clear()
        fileHandled = true
        assertTrue(registry.dispatchBack())
        assertEquals(listOf("modal", "browser", "file"), visited)

        visited.clear()
        browserHandled = true
        assertTrue(registry.dispatchBack())
        assertEquals(listOf("modal", "browser"), visited)

        visited.clear()
        modalHandled = true
        assertTrue(registry.dispatchBack())
        assertEquals(listOf("modal"), visited)

        unregisterModal(); unregisterModal()
        unregisterBrowser(); unregisterFile(); unregisterEditor()
        assertFalse(registry.hasActiveHandlers())
        assertFalse(registry.dispatchBack())
    }

    @Test
    fun collectPanelIconAssetTargets_traversesNestedContainersLegacyActionsIntentUrisAndOverrides() {
        assertEquals(
            "com.example.direct",
            resolveEffectivePackageName(" com.example.direct ", "intent:#Intent;package=com.ignored;end")
        )
        assertEquals(
            "com.example.comp",
            resolveEffectivePackageName("", "intent:#Intent;component=com.example.comp/.MainActivity;end")
        )
        assertEquals(
            "com.example.pkg",
            resolveEffectivePackageName("", "intent:#Intent;action=android.intent.action.VIEW;package=com.example.pkg;end")
        )

        val nestedChild = ComponentItem(
            id = "child",
            type = ComponentType.APP_ICON,
            intentUri = "intent:#Intent;component=com.example.nested/.Entry;end",
            iconUri = " content://icons/nested "
        )
        val container = ComponentItem(
            id = "folder",
            type = ComponentType.FOLDER,
            iconUri = "content://icons/folder",
            containerActions = listOf(
                QuickActionItem(
                    id = "legacy",
                    title = "Legacy",
                    intentUri = "intent:#Intent;package=com.example.legacy;end"
                )
            ),
            containerComponents = listOf(nestedChild)
        )
        val page = PageConfig(id = "p1", name = "Main", components = listOf(container))
        val overrides = mapOf(
            "com.example.override" to AppAppearanceOverride(iconUri = " content://icons/override ")
        )

        val targets = collectPanelIconAssetTargets(listOf(page), overrides)
        assertEquals(setOf("com.example.legacy", "com.example.nested"), targets.packages)
        assertEquals(
            setOf("content://icons/folder", "content://icons/nested", "content://icons/override"),
            targets.iconUris
        )
    }
}
