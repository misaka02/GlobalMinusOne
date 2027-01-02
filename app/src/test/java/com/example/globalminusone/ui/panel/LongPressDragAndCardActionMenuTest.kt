package com.example.globalminusone.ui.panel

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.IntSize
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.ui.panel.cards.ActionSheetPlacementEdge
import com.example.globalminusone.ui.panel.cards.buildCardOptionsSheetModel
import com.example.globalminusone.ui.panel.cards.computeActionSheetPlacement
import com.example.globalminusone.ui.panel.editor.detectStationaryDragGestures
import com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalCoroutinesApi::class)
class LongPressDragAndCardActionMenuTest {
    private class FakePointerEvents(
        private val clock: TestCoroutineScheduler,
        private val timers: CoroutineScope
    ) : PointerInputScope, AwaitPointerEventScope {
        override val density = 2f
        override val fontScale = 1f
        override val size = IntSize(600, 800)
        override val extendedTouchPadding = Size.Zero
        override val viewConfiguration = object : ViewConfiguration {
            override val longPressTimeoutMillis = 500L
            override val doubleTapTimeoutMillis = 300L
            override val doubleTapMinTimeMillis = 40L
            override val touchSlop = 16f
        }
        override var currentEvent = PointerEvent(emptyList())
            private set
        var awaitingPass: PointerEventPass? = null
            private set
        private var pending: Continuation<PointerEvent>? = null
        private var prevPos = Offset.Zero
        private var prevPressed = false
        private var prevTime = 0L

        override suspend fun <R> awaitPointerEventScope(block: suspend AwaitPointerEventScope.() -> R): R =
            suspendCancellableCoroutine { caller ->
                caller.invokeOnCancellation { cause ->
                    pending?.let {
                        pending = null
                        awaitingPass = null
                        it.resumeWithException(cause ?: CancellationException("cancelled"))
                    }
                }
                block.startCoroutine(this, object : Continuation<R> {
                    override val context = EmptyCoroutineContext
                    override fun resumeWith(result: Result<R>) { caller.resumeWith(result) }
                })
            }

        override suspend fun awaitPointerEvent(pass: PointerEventPass): PointerEvent =
            suspendCoroutine { cont ->
                check(pending == null)
                awaitingPass = pass
                pending = cont
            }

        private class EventTimeout : CancellationException("timeout")

        override suspend fun <T> withTimeoutOrNull(timeMillis: Long, block: suspend AwaitPointerEventScope.() -> T): T? = try {
            suspendCoroutine { caller ->
                val timeout = timers.launch {
                    delay(timeMillis)
                    pending?.let {
                        pending = null
                        awaitingPass = null
                        it.resumeWithException(EventTimeout())
                    }
                }
                block.startCoroutine(this, object : Continuation<T> {
                    override val context = EmptyCoroutineContext
                    override fun resumeWith(result: Result<T>) {
                        timeout.cancel()
                        caller.resumeWith(result)
                    }
                })
            }
        } catch (_: EventTimeout) {
            null
        }

        override suspend fun <T> withTimeout(timeMillis: Long, block: suspend AwaitPointerEventScope.() -> T): T =
            withTimeoutOrNull(timeMillis, block) ?: throw EventTimeout()

        fun send(
            pass: PointerEventPass,
            pos: Offset,
            pressed: Boolean,
            initiallyConsumed: Boolean = false
        ): PointerInputChange {
            assertEquals(pass, awaitingPass)
            val change = PointerInputChange(
                id = PointerId(1L),
                uptimeMillis = clock.currentTime,
                position = pos,
                pressed = pressed,
                previousUptimeMillis = prevTime,
                previousPosition = prevPos,
                previousPressed = prevPressed,
                isInitiallyConsumed = initiallyConsumed,
                type = PointerType.Touch
            )
            prevPos = pos
            prevPressed = pressed
            prevTime = clock.currentTime
            val cont = checkNotNull(pending)
            pending = null
            awaitingPass = null
            currentEvent = PointerEvent(listOf(change))
            cont.resume(currentEvent)
            return change
        }
    }

    @Test
    fun `consumed DOWN from child clickable still triggers stationary long-press menu and direct drag`() = runTest {
        val events = FakePointerEvents(testScheduler, backgroundScope)
        val ownership = PanelGestureOwnership()
        var previews = 0
        var menus = 0
        var drags = 0
        val job = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            (events as PointerInputScope).detectStationaryDragGestures(
                ownership = ownership,
                dragPass = PointerEventPass.Initial,
                onLongPressPreview = { previews++ },
                onStationaryLongPress = { menus++ },
                onDragStart = { drags++ },
                onDragEnd = {},
                onDragCancel = {},
                onDrag = { _, _ -> }
            )
        }
        // Real Compose Modifier.clickable consumes DOWN on Main before outer slot sees it.
        events.send(PointerEventPass.Main, Offset(80f, 80f), pressed = true, initiallyConsumed = true)
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        assertEquals(1, previews)
        val release = events.send(PointerEventPass.Initial, Offset(80f, 80f), pressed = false)
        runCurrent()
        assertTrue(release.isConsumed)
        assertEquals(1, menus)
        assertEquals(0, drags)

        // Second gesture with child-consumed DOWN + hold + move enters drag cleanly.
        events.send(PointerEventPass.Main, Offset(80f, 80f), pressed = true, initiallyConsumed = true)
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        events.send(PointerEventPass.Initial, Offset(120f, 95f), pressed = true)
        runCurrent()
        assertEquals(1, drags)
        events.send(PointerEventPass.Initial, Offset(120f, 95f), pressed = false)
        runCurrent()
        assertFalse(ownership.active)
        job.cancelAndJoin()
    }

    @Test
    fun `child claiming holdEpoch on Initial such as A-Z rail makes outer direct drag yield`() = runTest {
        val events = FakePointerEvents(testScheduler, backgroundScope)
        val ownership = PanelGestureOwnership()
        val railOwner = Any()
        var previews = 0
        var menus = 0
        var drags = 0
        val job = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            (events as PointerInputScope).detectStationaryDragGestures(
                ownership = ownership,
                dragPass = PointerEventPass.Initial,
                onLongPressPreview = { previews++ },
                onStationaryLongPress = { menus++ },
                onDragStart = { drags++ },
                onDragEnd = {},
                onDragCancel = {},
                onDrag = { _, _ -> }
            )
        }
        // Child claims holdEpoch at Initial (e.g. IndexedAppDrawer A-Z index rail).
        assertTrue(ownership.claimHold(testScheduler.currentTime, railOwner))
        events.send(PointerEventPass.Main, Offset(580f, 120f), pressed = true, initiallyConsumed = true)
        runCurrent()
        advanceTimeBy(600)
        runCurrent()
        ownership.releaseHold(railOwner)
        assertEquals(0, previews)
        assertEquals(0, menus)
        assertEquals(0, drags)
        assertFalse(ownership.active)
        job.cancelAndJoin()
    }

    @Test
    fun `computeActionSheetPlacement tracks top middle bottom anchors and centers invalid anchors`() {
        val viewport = IntSize(1080, 2200)
        val sheet = IntSize(280, 360)
        val topAnchor = computeActionSheetPlacement(Rect(100f, 120f, 300f, 240f), sheet, viewport, marginPx = 20, gapPx = 12)
        assertEquals(ActionSheetPlacementEdge.BELOW, topAnchor.edge)
        assertEquals(252, topAnchor.offset.y)

        val bottomAnchor = computeActionSheetPlacement(Rect(760f, 1960f, 980f, 2120f), sheet, viewport, marginPx = 20, gapPx = 12)
        assertEquals(ActionSheetPlacementEdge.ABOVE, bottomAnchor.edge)
        assertEquals(1960 - 12 - 360, bottomAnchor.offset.y)
        assertTrue(bottomAnchor.offset.x > 600)

        val nullFallback = computeActionSheetPlacement(null, sheet, viewport, marginPx = 20, gapPx = 12)
        assertEquals(ActionSheetPlacementEdge.CENTER_FALLBACK, nullFallback.edge)
        val nanFallback = computeActionSheetPlacement(Rect(Float.NaN, 100f, 200f, 200f), sheet, viewport, marginPx = 20, gapPx = 12)
        assertEquals(ActionSheetPlacementEdge.CENTER_FALLBACK, nanFallback.edge)
    }

    @Test
    fun `ordinary card menu exposes rename, transfer, linear reorder and omits cramped span buttons`() {
        val noteCard = ComponentItem(id = "n1", type = ComponentType.NOTE_CARD, title = "便签")
        val linearTransfers = mutableListOf<Boolean>()
        val linearMoves = mutableListOf<Boolean>()
        var renamed = false
        val linearModel = buildCardOptionsSheetModel(
            item = noteCard,
            pageIndex = 0,
            pageLayoutType = PageLayoutType.LINEAR,
            inFolderEdit = false,
            layoutLocked = false,
            layoutActions = null,
            canAddChild = false,
            canAddAbove = true,
            onDismiss = {},
            onAddChild = {},
            onAddAbove = {},
            onOpenProperties = {},
            onRequestDestructive = {},
            isEditMode = false,
            onEnterEdit = {},
            onTransfer = { linearTransfers += it },
            onMoveLinearOrder = { linearMoves += it; true },
            onRename = { renamed = true }
        )
        assertTrue(linearModel.segmentedGroups.isEmpty())
        val labels = linearModel.secondaryActions.map { it.label }
        assertTrue(labels.contains("重命名"))
        assertTrue(labels.contains("上移"))
        assertTrue(labels.contains("下移"))
        assertTrue(labels.contains("复制到"))
        assertTrue(labels.contains("移动到"))
        linearModel.secondaryActions.first { it.label == "重命名" }.onClick()
        linearModel.secondaryActions.first { it.label == "上移" }.onClick()
        linearModel.secondaryActions.first { it.label == "移动到" }.onClick()
        assertTrue(renamed)
        assertEquals(listOf(true), linearMoves)
        assertEquals(listOf(true), linearTransfers)
    }
}
