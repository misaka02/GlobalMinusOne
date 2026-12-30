package com.example.globalminusone.service.overlay

import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.IBinder
import android.view.KeyEvent
import android.view.WindowManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayTriggerFocusImeAndBackTest {

    private class FakePanelInputHost(
        override var remoteOwnsInput: Boolean = false,
        override var authorizationPending: Boolean = false,
        var contentBackResult: Boolean = false
    ) : PanelInputHost {
        var hideImeCalls = 0
        var clearFocusCalls = 0
        var contentBackCalls = 0
        var closePanelCalls = 0

        override fun hideHostIme(windowToken: IBinder?) {
            hideImeCalls += 1
        }

        override fun clearComposeInputFocus() {
            clearFocusCalls += 1
        }

        override fun handleContentBack(): Boolean {
            contentBackCalls += 1
            return contentBackResult
        }

        override fun animateClosePanel() {
            closePanelCalls += 1
        }
    }

    @Test
    fun keyInputController_blockedRemoteOrAuthIgnoresDismissKeyUpAndDoesNotClosePanel() {
        for ((remote, auth) in listOf(true to false, false to true, true to true)) {
            val host = FakePanelInputHost(remoteOwnsInput = remote, authorizationPending = auth)
            val controller = PanelKeyInputController(host)
            var superCalls = 0

            for (keyCode in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE)) {
                val handledDown = controller.dispatchKeyEvent(
                    keyCode = keyCode,
                    action = KeyEvent.ACTION_DOWN,
                    repeatCount = 0,
                    downTime = 100L,
                    isCanceled = false,
                    sdkInt = 35,
                    isImeVisible = { false },
                    windowToken = { null },
                    dispatchSuper = { superCalls++; false }
                )
                assertFalse("Blocked DOWN must not be consumed", handledDown)

                val handledUp = controller.dispatchKeyEvent(
                    keyCode = keyCode,
                    action = KeyEvent.ACTION_UP,
                    repeatCount = 0,
                    downTime = 100L,
                    isCanceled = false,
                    sdkInt = 35,
                    isImeVisible = { false },
                    windowToken = { null },
                    dispatchSuper = { superCalls++; false }
                )
                assertFalse("Blocked UP must not be consumed", handledUp)
            }

            assertEquals(0, host.hideImeCalls)
            assertEquals(0, host.clearFocusCalls)
            assertEquals(0, host.contentBackCalls)
            assertEquals(0, host.closePanelCalls)
            assertEquals(4, superCalls)
        }
    }

    @Test
    fun keyInputController_visibleImeConsumesPreImeDownAndHidesImeOnUpWithoutClosingPanel() {
        val host = FakePanelInputHost()
        val controller = PanelKeyInputController(host)

        assertTrue(
            controller.dispatchKeyEventPreIme(
                keyCode = KeyEvent.KEYCODE_BACK,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                downTime = 200L,
                isCanceled = false,
                isImeVisible = { true },
                windowToken = { null },
                dispatchSuper = { false }
            )
        )
        assertTrue(
            controller.dispatchKeyEventPreIme(
                keyCode = KeyEvent.KEYCODE_BACK,
                action = KeyEvent.ACTION_UP,
                repeatCount = 0,
                downTime = 200L,
                isCanceled = false,
                isImeVisible = { false }, // IME may already be hiding during UP
                windowToken = { null },
                dispatchSuper = { false }
            )
        )

        assertEquals(1, host.hideImeCalls)
        assertEquals(1, host.clearFocusCalls)
        assertEquals(0, host.contentBackCalls)
        assertEquals(0, host.closePanelCalls)

        // Canceled IME UP consumes key without hiding IME or closing panel.
        assertTrue(
            controller.dispatchKeyEventPreIme(
                keyCode = KeyEvent.KEYCODE_BACK,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                downTime = 250L,
                isCanceled = false,
                isImeVisible = { true },
                windowToken = { null },
                dispatchSuper = { false }
            )
        )
        assertTrue(
            controller.dispatchKeyEventPreIme(
                keyCode = KeyEvent.KEYCODE_BACK,
                action = KeyEvent.ACTION_UP,
                repeatCount = 0,
                downTime = 250L,
                isCanceled = true,
                isImeVisible = { true },
                windowToken = { null },
                dispatchSuper = { false }
            )
        )
        assertEquals(1, host.hideImeCalls)
        assertEquals(1, host.clearFocusCalls)
        assertEquals(0, host.closePanelCalls)
    }

    @Test
    fun keyInputController_authorizationInterruptMidImeSequenceResetsStateAndBlocksClose() {
        val host = FakePanelInputHost()
        val controller = PanelKeyInputController(host)

        // DOWN while IME visible records sequence.
        assertTrue(
            controller.dispatchKeyEventPreIme(
                keyCode = KeyEvent.KEYCODE_BACK,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                downTime = 300L,
                isCanceled = false,
                isImeVisible = { true },
                windowToken = { null },
                dispatchSuper = { false }
            )
        )

        // Authorization dialog appears before UP.
        host.authorizationPending = true
        assertFalse(
            controller.dispatchKeyEvent(
                keyCode = KeyEvent.KEYCODE_BACK,
                action = KeyEvent.ACTION_UP,
                repeatCount = 0,
                downTime = 300L,
                isCanceled = false,
                sdkInt = 35,
                isImeVisible = { true },
                windowToken = { null },
                dispatchSuper = { false }
            )
        )
        assertEquals(0, host.hideImeCalls)
        assertEquals(0, host.contentBackCalls)
        assertEquals(0, host.closePanelCalls)

        // After authorization clears, stale downTime no longer matches IME state.
        host.authorizationPending = false
        assertFalse(
            controller.dispatchKeyEventPreIme(
                keyCode = KeyEvent.KEYCODE_BACK,
                action = KeyEvent.ACTION_UP,
                repeatCount = 0,
                downTime = 300L,
                isCanceled = false,
                isImeVisible = { false },
                windowToken = { null },
                dispatchSuper = { false }
            )
        )
    }

    @Test
    fun keyInputController_escapeClearsComposeFocusBeforeContentBackAndFallsBackToClosePanel() {
        val host = FakePanelInputHost(contentBackResult = true)
        val controller = PanelKeyInputController(host)

        assertTrue(
            controller.dispatchKeyEvent(
                keyCode = KeyEvent.KEYCODE_ESCAPE,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                downTime = 400L,
                isCanceled = false,
                sdkInt = 35,
                isImeVisible = { false },
                windowToken = { null },
                dispatchSuper = { false }
            )
        )
        assertTrue(
            controller.dispatchKeyEvent(
                keyCode = KeyEvent.KEYCODE_ESCAPE,
                action = KeyEvent.ACTION_UP,
                repeatCount = 0,
                downTime = 400L,
                isCanceled = false,
                sdkInt = 35,
                isImeVisible = { false },
                windowToken = { null },
                dispatchSuper = { false }
            )
        )
        assertEquals(1, host.clearFocusCalls)
        assertEquals(1, host.contentBackCalls)
        assertEquals(0, host.closePanelCalls)

        // When content back returns false, panel closes.
        host.contentBackResult = false
        assertTrue(
            controller.dispatchKeyEvent(
                keyCode = KeyEvent.KEYCODE_BACK,
                action = KeyEvent.ACTION_UP,
                repeatCount = 0,
                downTime = 410L,
                isCanceled = false,
                sdkInt = 35,
                isImeVisible = { false },
                windowToken = { null },
                dispatchSuper = { false }
            )
        )
        assertEquals(2, host.contentBackCalls)
        assertEquals(1, host.closePanelCalls)
    }

    @Test
    fun windowCoordination_edgeDragAndAuthFinishNeverStealsTouchOrFocus() {
        val coord = OverlayWindowCoordination()
        val baseFlags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        coord.beginEdgeDrag()
        assertEquals(PanelWindowPhase.EDGE_DRAGGING, coord.phase)
        assertTrue(coord.edgeDragging)

        val dragFlags = coord.resolvePanelWindowFlags(baseFlags)
        assertNotEquals(0, dragFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertNotEquals(0, dragFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertEquals(0, dragFlags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)

        // Authorization starts and finishes mid-edge-drag: panel must stay untouchable & unfocused!
        assertTrue(
            coord.transitionAuthorization(
                coord.requestAuthorization(OverlayWindowCoordination.AuthorizationSource.SYSTEM_CONTROLS, true),
                1f
            )
        )
        assertFalse(coord.canRestoreHostFocus(visible = true, progress = 0.5f))
        assertTrue(
            coord.transitionAuthorization(
                coord.requestAuthorization(OverlayWindowCoordination.AuthorizationSource.SYSTEM_CONTROLS, false),
                0f
            )
        )
        assertFalse(coord.canRestoreHostFocus(visible = true, progress = 0.5f))
        val postAuthDragFlags = coord.resolvePanelWindowFlags(baseFlags)
        assertNotEquals(0, postAuthDragFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertNotEquals(0, postAuthDragFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)

        // Settling into OPEN unlocks touch & focus while preserving base flags.
        coord.beginOpening()
        val openingFlags = coord.resolvePanelWindowFlags(baseFlags)
        assertEquals(0, openingFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertNotEquals(0, openingFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)

        coord.markOpen()
        assertTrue(coord.canRestoreHostFocus(visible = true, progress = 1f))
        val openFlags = coord.resolvePanelWindowFlags(baseFlags)
        assertEquals(baseFlags, openFlags)
    }

    @Test
    fun windowCoordination_remoteInputAndAuthorizationOverrideComposeCleanly() {
        val coord = OverlayWindowCoordination()
        val baseFlags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_BLUR_BEHIND

        coord.beginOpening()
        coord.markOpen()
        coord.setRemoteInputOwner(true)

        val remoteFlags = coord.resolvePanelWindowFlags(baseFlags)
        assertEquals(0, remoteFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertNotEquals(0, remoteFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertNotEquals(0, remoteFlags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        assertNotEquals(0, remoteFlags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND)

        // Authorization pending overrides remote input (clears ALT_FOCUSABLE_IM, sets NOT_TOUCHABLE).
        coord.transitionAuthorization(
            coord.requestAuthorization(OverlayWindowCoordination.AuthorizationSource.APPLICATION_WINDOWS, true),
            1f
        )
        val authFlags = coord.resolvePanelWindowFlags(remoteFlags)
        assertNotEquals(0, authFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertNotEquals(0, authFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertEquals(0, authFlags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)

        // Releasing authorization restores remote input ownership cleanly.
        coord.transitionAuthorization(
            coord.requestAuthorization(OverlayWindowCoordination.AuthorizationSource.APPLICATION_WINDOWS, false),
            0f
        )
        val restoredRemote = coord.resolvePanelWindowFlags(authFlags)
        assertEquals(0, restoredRemote and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertNotEquals(0, restoredRemote and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertNotEquals(0, restoredRemote and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)

        // Closing then hiding guarantees unfocused + untouchable.
        coord.beginClosing()
        assertFalse(coord.canRestoreHostFocus(visible = true, progress = 0.4f))
        coord.markHidden()
        val hiddenFlags = coord.resolvePanelWindowFlags(restoredRemote)
        assertNotEquals(0, hiddenFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertNotEquals(0, hiddenFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertEquals(0, hiddenFlags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
    }

    @Test
    fun brightnessWindowHost_guardsDestroyedNormalizesNonFiniteAndRoutesFailures() {
        data class FakeBrightnessView(var brightness: Float = -1f, var hidden: Boolean = false)

        val added = mutableListOf<FakeBrightnessView>()
        val removed = mutableListOf<FakeBrightnessView>()
        val syncedValues = mutableListOf<Float>()
        val failures = mutableListOf<String>()
        var screenOffCalls = 0
        var authPending = false
        var failAdd = false
        var registeredCount = 0
        var unregisteredCount = 0

        val backend = object : BrightnessWindowBackend<FakeBrightnessView> {
            override fun canDrawOverlays() = true
            override fun createView(hidden: Boolean) = FakeBrightnessView(hidden = hidden)
            override fun setHidden(view: FakeBrightnessView, hidden: Boolean) { view.hidden = hidden }
            override fun update(view: FakeBrightnessView, brightness: Float, hidden: Boolean) {
                view.brightness = brightness; view.hidden = hidden
            }
            override fun add(view: FakeBrightnessView, brightness: Float, hidden: Boolean) {
                if (failAdd) throw IllegalStateException("wm add denied")
                view.brightness = brightness; view.hidden = hidden
                added += view
            }
            override fun removeImmediate(view: FakeBrightnessView) { removed += view }
            override fun remove(view: FakeBrightnessView) { removed += view }
            override fun registerScreenOffReceiver(receiver: BroadcastReceiver) { registeredCount += 1 }
            override fun unregisterScreenOffReceiver(receiver: BroadcastReceiver) { unregisteredCount += 1 }
        }

        val host = OverlayBrightnessWindowHost(
            backend = backend,
            isDestroying = { false },
            isAuthorizationPending = { authPending },
            syncPanelBrightness = { syncedValues += it },
            onScreenOff = { screenOffCalls += 1 },
            onFailure = { code, _ -> failures += code }
        )

        host.registerScreenOff()
        host.registerScreenOff()
        assertEquals(1, registeredCount)
        assertTrue(host.isScreenOffRegistered)

        // Clamps > 1f and respects authorizationPending visibility.
        authPending = true
        host.apply(1.5f)
        assertTrue(host.isAttached)
        assertEquals(1.0f, syncedValues.last(), 0f)
        assertEquals(1.0f, added.single().brightness, 0f)
        assertTrue(added.single().hidden)

        // Non-finite values normalize to BRIGHTNESS_OVERRIDE_NONE and detach the window.
        for (nonFinite in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            host.apply(nonFinite)
            assertFalse(host.isAttached)
            assertEquals(OverlayBrightnessWindowHost.BRIGHTNESS_OVERRIDE_NONE, syncedValues.last(), 0f)
        }
        assertEquals(1, removed.size)

        // Failure routes through onFailure instead of raw Log.e.
        authPending = false
        failAdd = true
        host.apply(0.6f)
        assertFalse(host.isAttached)
        assertEquals(listOf("BRIGHTNESS_REGISTER_FAIL"), failures)

        // Screen off broadcast checks action strictly.
        host.handleScreenOffBroadcast(Intent.ACTION_SCREEN_ON)
        assertEquals(0, screenOffCalls)
        host.handleScreenOffBroadcast(Intent.ACTION_SCREEN_OFF)
        assertEquals(1, screenOffCalls)

        // Destroy prevents further syncPanelBrightness callbacks, window creation, or receiver re-registration.
        failAdd = false
        host.apply(0.4f)
        assertTrue(host.isAttached)
        val syncCountBeforeDestroy = syncedValues.size
        host.destroy()
        host.destroy()
        assertTrue(host.isDestroyed)
        assertFalse(host.isAttached)
        assertEquals(1, unregisteredCount)

        host.apply(0.8f)
        assertEquals("Destroyed host must not call syncPanelBrightness", syncCountBeforeDestroy, syncedValues.size)
        assertFalse(host.isAttached)
        host.registerScreenOff()
        assertEquals(1, registeredCount)
        host.handleScreenOffBroadcast(Intent.ACTION_SCREEN_OFF)
        assertEquals(1, screenOffCalls)
    }

    @Test
    fun systemReceiverRegistry_filtersBlankPackageAndValidatesTimeIntentActions() {
        val packages = mutableListOf<String>()
        var timeChanges = 0

        val registry = OverlaySystemReceiverRegistry(
            registerReceiver = { _, _ -> },
            unregisterReceiver = { _ -> },
            onPackageChanged = { packages += it },
            onTimeChanged = { timeChanges += 1 },
            createPackageFilter = { IntentFilter() },
            createTimeFilter = { IntentFilter() }
        )

        // Blank, null, or unrelated package broadcasts are ignored.
        registry.handlePackageBroadcast(Intent.ACTION_PACKAGE_ADDED, null)
        registry.handlePackageBroadcast(Intent.ACTION_PACKAGE_ADDED, "")
        registry.handlePackageBroadcast(Intent.ACTION_PACKAGE_REMOVED, "   ")
        registry.handlePackageBroadcast(Intent.ACTION_SCREEN_OFF, "com.example.ignored")
        assertTrue(packages.isEmpty())

        registry.handlePackageBroadcast(Intent.ACTION_PACKAGE_ADDED, " com.example.one ")
        registry.handlePackageBroadcast(Intent.ACTION_PACKAGE_REPLACED, "com.example.two")
        assertEquals(listOf("com.example.one", "com.example.two"), packages)

        // Unrelated or null time broadcasts are ignored.
        registry.handleTimeBroadcast(null)
        registry.handleTimeBroadcast(Intent.ACTION_SCREEN_OFF)
        assertEquals(0, timeChanges)

        registry.handleTimeBroadcast(Intent.ACTION_TIME_CHANGED)
        registry.handleTimeBroadcast(Intent.ACTION_TIMEZONE_CHANGED)
        assertEquals(2, timeChanges)
    }

    @Test
    fun panelWindowHost_preservesVisibilityAcrossAccessibilityFallbackAndReleasesOnUnsafeStaleRemove() {
        data class FakePanelInstance(var visible: Boolean, var disposed: Boolean = false)

        class TrackingBackend : PanelWindowBackend<FakePanelInstance, String> {
            override val defaultManager = "ordinary"
            override var manager = defaultManager
            override var type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            private var current: FakePanelInstance? = null
            private var preservedVisible = false
            val instances = mutableListOf<FakePanelInstance>()
            val rollbackPreserveFlags = mutableListOf<Boolean>()
            var failAccAdd = false
            var failOrdinaryAdd = false
            var failUpdate = false
            var failRemoveNonIae = false

            override val view: FakePanelInstance get() = checkNotNull(current)

            override fun prepareForAttach(targetType: Int, targetManager: String) {
                val wasVisible = current?.visible ?: preservedVisible
                preservedVisible = false
                current?.disposed = true
                val next = FakePanelInstance(visible = wasVisible)
                instances += next
                current = next
                type = targetType
                manager = targetManager
            }

            override fun update(view: FakePanelInstance) {
                if (failUpdate) throw IllegalStateException("stale view")
            }

            override fun removeImmediate(view: FakePanelInstance) {
                if (failRemoveNonIae) throw IllegalStateException("binder dead")
            }

            override fun add(view: FakePanelInstance) {
                if (type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY && failAccAdd) {
                    throw IllegalStateException("acc bad token")
                }
                if (type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY && failOrdinaryAdd) {
                    throw IllegalStateException("ordinary add failed")
                }
            }

            override fun rollbackFailedAttach(preserveVisibilityForFallback: Boolean) {
                rollbackPreserveFlags += preserveVisibilityForFallback
                val existing = current
                preservedVisible = preserveVisibilityForFallback && (existing?.visible == true || preservedVisible)
                current = null
                existing?.disposed = true
            }
        }

        val backend = TrackingBackend()
        val host = PanelWindowHost(backend) { _, _ -> }

        // Attach ordinary window and make panel visible.
        host.recover(highestOverlay = false, accessibilityAvailable = false) { null }
        assertTrue(host.registered)
        backend.view.visible = true

        // Migrate to accessibility overlay which fails add -> fallback ordinary window MUST remain visible!
        backend.failAccAdd = true
        host.recover(highestOverlay = true, accessibilityAvailable = true) { "acc" }
        assertTrue(host.registered)
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, host.activeType)
        assertEquals(listOf(true), backend.rollbackPreserveFlags)
        assertTrue("Fallback ordinary panel must preserve wasVisible=true", backend.view.visible)

        // Stale update + non-IAE removal failure MUST release instance via rollbackFailedAttach(false).
        val activeBeforeStale = backend.view
        backend.failUpdate = true
        backend.failRemoveNonIae = true
        host.recover(highestOverlay = false, accessibilityAvailable = false) { null }
        assertFalse(host.registered)
        assertTrue("Leaked panel instance must be disposed when stale removal fails", activeBeforeStale.disposed)
        assertEquals(listOf(true, false), backend.rollbackPreserveFlags)

        // Fresh recovery after double-failure rollback starts hidden (no stale visibility carry-over).
        backend.failUpdate = false
        backend.failRemoveNonIae = false
        host.recover(highestOverlay = false, accessibilityAvailable = false) { null }
        assertTrue(host.registered)
        assertFalse(backend.view.visible)
    }

    @Test
    fun panelWindowDisposalSteps_executesAllRemainingStepsLogsExceptionsAndRethrowsFatalError() {
        val executed = mutableListOf<String>()
        val logged = mutableListOf<String>()

        val thrown = runCatching {
            runPanelWindowDisposalSteps(
                steps = listOf(
                    "step1" to { executed += "step1"; throw IllegalStateException("non-fatal") },
                    "step2" to { executed += "step2"; throw AssertionError("fatal boom") },
                    "step3" to { executed += "step3" },
                    "step4" to { executed += "step4" }
                ),
                onStepFailure = { step, _ -> logged += step }
            )
        }.exceptionOrNull()

        assertEquals(listOf("step1", "step2", "step3", "step4"), executed)
        assertEquals(listOf("step1"), logged)
        assertTrue(thrown is AssertionError)
        assertEquals("fatal boom", thrown?.message)
    }

    private class ClearingProbeViewModel : ViewModel() {
        var cleared = false
        override fun onCleared() {
            cleared = true
        }
    }

    @Test
    fun composeLifecycleOwner_onDestroyAlwaysClearsViewModelStoreEvenIfObserverThrows() {
        val owner = OverlayComposeLifecycleOwner(unsafeMainThreadCheck = true)
        owner.onCreate()
        val probeVm = ViewModelProvider(
            owner.viewModelStore,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = ClearingProbeViewModel() as T
            }
        )[ClearingProbeViewModel::class.java]
        assertFalse(probeVm.cleared)

        owner.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) {
                throw IllegalStateException("observer crash during destroy")
            }
        })

        val thrown = runCatching { owner.onDestroy() }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException)
        assertTrue(owner.isDestroyed)
        assertTrue("ViewModelStore.clear() must run inside finally even when ON_DESTROY observer throws", probeVm.cleared)
    }

    @Test
    fun lifecycleState_rollbackCollectorsStartAllowsCleanRetryAfterPartialInitFailure() {
        val state = OverlayServiceLifecycleState()
        state.markCreated()
        assertTrue(state.beginInitialization())
        assertTrue(state.claimCollectorsStart())
        assertFalse(state.claimCollectorsStart())

        // Roll back collectors & init when collector startup throws before READY.
        state.rollbackCollectorsStart()
        state.rollbackFailedInitialization()
        assertEquals(OverlayServicePhase.CREATED, state.phase)
        assertFalse(state.collectorsStarted)

        // Retry succeeds and transitions cleanly to READY.
        assertTrue(state.beginInitialization())
        assertTrue(state.claimCollectorsStart())
        state.markInitialized()
        assertEquals(OverlayServicePhase.READY, state.phase)
        assertTrue(state.collectorsStarted)
    }

    @Test
    fun ballGestureState_enforcesTapLongPressDragAndMouseExitSuppressionLifecycle() {
        val state = SuspensionBallGestureState()
        assertEquals(BallGesturePhase.IDLE, state.phase)

        // Press without moving allows detector single/double tap and swipe/immediate tap.
        state.onDown()
        assertEquals(BallGesturePhase.PRESSED, state.phase)
        assertTrue(state.canFireDetectorSingleTap(mouseActive = false, immediateSingleTapMode = false))
        assertFalse(state.canFireDetectorSingleTap(mouseActive = false, immediateSingleTapMode = true))
        assertTrue(state.canFireDetectorDoubleTap(mouseActive = false))
        assertTrue(state.canFireSwipeOrImmediateTap())

        // Moving past touch slop blocks taps & long-press while swipe remains eligible.
        state.onMove(exceededTouchSlop = true)
        assertFalse(state.canFireDetectorSingleTap(mouseActive = false, immediateSingleTapMode = false))
        assertEquals(BallLongPressTransition.IGNORED, state.onLongPress(mouseActive = false, positionLocked = false))
        assertTrue(state.canFireSwipeOrImmediateTap())
        state.finishGesture()

        // Locked long-press consumes gesture and blocks taps/swipes.
        state.onDown()
        assertEquals(BallLongPressTransition.EXECUTE_LOCKED_ACTION, state.onLongPress(mouseActive = false, positionLocked = true))
        assertTrue(state.longPressConsumed)
        assertFalse(state.canFireSwipeOrImmediateTap())
        assertFalse(state.canFireDetectorSingleTap(mouseActive = false, immediateSingleTapMode = false))
        state.finishGesture()

        // Unlocked long-press enters DRAGGING.
        state.onDown()
        assertEquals(BallLongPressTransition.START_DRAGGING, state.onLongPress(mouseActive = false, positionLocked = false))
        assertTrue(state.isDragging)
        assertFalse(state.canFireSwipeOrImmediateTap())

        // Exiting mouse mode mid-touch suppresses residual MOVE/UP until UP or fresh DOWN.
        state.onMouseTouchEvent(isUpOrCancel = false)
        state.onMouseModeChanged(active = false)
        assertTrue(state.isSuppressedUntilUp)
        assertTrue("Residual MOVE must be consumed", state.handleSuppressedEvent(isDown = false, isUpOrCancel = false))
        assertTrue(state.isSuppressedUntilUp)
        assertTrue("Residual UP must be consumed and clear suppression", state.handleSuppressedEvent(isDown = false, isUpOrCancel = true))
        assertEquals(BallGesturePhase.IDLE, state.phase)

        // Fresh DOWN while suppressed clears suppression and starts a normal gesture.
        state.onMouseTouchEvent(isUpOrCancel = false)
        state.onMouseModeChanged(active = false)
        assertTrue(state.isSuppressedUntilUp)
        assertFalse("Fresh DOWN must not be consumed by suppression", state.handleSuppressedEvent(isDown = true, isUpOrCancel = false))
        assertEquals(BallGesturePhase.IDLE, state.phase)
    }

    @Test
    fun managedOverlaySlot_propagatesFatalErrorWithoutSwallowing() {
        val slot = ManagedOverlaySlot<Any, String>("default-wm")
        val thrown = runCatching {
            slot.sync(
                highestOverlay = true,
                accessibilityAvailable = true,
                resolveAccessibilityManager = { "acc-wm" },
                createView = { Any() },
                add = { _, _, _ -> throw AssertionError("fatal add error") },
                update = { _, _, _ -> },
                removeImmediate = { _, _ -> }
            )
        }.exceptionOrNull()

        assertTrue(thrown is AssertionError)
        assertEquals("fatal add error", thrown?.message)
    }
}
