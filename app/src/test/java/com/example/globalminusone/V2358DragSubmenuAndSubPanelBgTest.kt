package com.example.globalminusone

import androidx.compose.ui.geometry.Offset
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
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.ui.panel.editor.detectStationaryDragGestures
import com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership
import com.example.globalminusone.ui.panel.layout.ResidentLoopPagerState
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
import java.io.File
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalCoroutinesApi::class)
class V2358DragSubmenuAndSubPanelBgTest {
    private fun sourceRoot(): File = listOf(
        File("src/main/java/com/example/globalminusone"),
        File("app/src/main/java/com/example/globalminusone")
    ).first { it.isDirectory }

    private fun readSource(relativePath: String): String = File(sourceRoot(), relativePath).readText()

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

        fun send(pass: PointerEventPass, pos: Offset, pressed: Boolean): PointerInputChange {
            assertEquals(pass, awaitingPass)
            val change = PointerInputChange(
                id = PointerId(1L),
                uptimeMillis = clock.currentTime,
                position = pos,
                pressed = pressed,
                previousUptimeMillis = prevTime,
                previousPosition = prevPos,
                previousPressed = prevPressed,
                isInitiallyConsumed = false,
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
    fun `initial-pass direct drag fires onPointerDown, consumes release, and succeeds on immediate repeat drag`() = runTest {
        val events = FakePointerEvents(testScheduler, backgroundScope)
        val ownership = PanelGestureOwnership()
        var downs = 0
        var starts = 0
        var ends = 0
        var heldClicks = 0
        val job = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            (events as PointerInputScope).detectStationaryDragGestures(
                ownership = ownership,
                dragPass = PointerEventPass.Initial,
                onPointerDown = { downs++ },
                onDragStart = { starts++ },
                onDragEnd = { ends++ },
                onDragCancel = {},
                onStationaryLongPress = { heldClicks++ },
                onDrag = { _, _ -> }
            )
        }
        // First stationary hold + release opens menu and consumes Initial release so children do not click.
        events.send(PointerEventPass.Main, Offset(80f, 80f), true)
        runCurrent()
        assertEquals(1, downs)
        advanceTimeBy(500)
        runCurrent()
        val consumedRelease = events.send(PointerEventPass.Initial, Offset(80f, 80f), false)
        runCurrent()
        assertTrue(consumedRelease.isConsumed)
        assertEquals(1, heldClicks)
        assertEquals(0, starts)
        assertFalse(ownership.active)

        // Immediate second stationary hold + move starts drag cleanly.
        events.send(PointerEventPass.Main, Offset(80f, 80f), true)
        runCurrent()
        assertEquals(2, downs)
        advanceTimeBy(500)
        runCurrent()
        events.send(PointerEventPass.Initial, Offset(110f, 95f), true)
        runCurrent()
        assertEquals(1, starts)
        assertTrue(ownership.horizontalActive)
        events.send(PointerEventPass.Initial, Offset(110f, 95f), false)
        runCurrent()
        assertEquals(1, ends)
        assertFalse(ownership.active)
        job.cancelAndJoin()
    }

    @Test
    fun `resolveSubPanelTheme preserves custom panelBgColorHex including pure black and aligns light-dark palette`() {
        val lightMain = ThemeConfig(
            isDarkMode = false,
            followSystemDark = true,
            panelBgColorHex = 0xFFF2F3F5L,
            panelBgAlphaPercent = 85
        )
        val customBlue = SubPanelConfig(
            id = "sp-blue",
            inheritAppearance = false,
            isDarkMode = true,
            panelBgColorHex = 0xFF162436L,
            panelBgAlphaPercent = 90
        )
        val resolvedBlue = resolveSubPanelTheme(lightMain, customBlue)
        assertEquals(0xFF162436L, resolvedBlue.panelBgColorHex)
        assertEquals(90, resolvedBlue.panelBgAlphaPercent)
        assertTrue(resolvedBlue.isDarkMode)
        assertEquals(0xFF1E222BL, resolvedBlue.defaultCardBgColorHex)
        assertEquals(0xFFF5F7FAL, resolvedBlue.defaultTextColorHex)

        val pureBlack = customBlue.copy(panelBgColorHex = 0xFF000000L, panelBgAlphaPercent = 75)
        assertEquals(0xFF000000L, resolveSubPanelTheme(lightMain, pureBlack).panelBgColorHex)

        val unsetColorWithAlpha = customBlue.copy(panelBgColorHex = 0L, panelBgAlphaPercent = 60, isDarkMode = false)
        assertEquals(0xFFF2F3F5L, resolveSubPanelTheme(lightMain, unsetColorWithAlpha).panelBgColorHex)
    }

    @Test
    fun `source guards verify fling guard, direct drag for all non-widget cards, inline app menus, and sub-panel bg picker`() {
        val pager = readSource("ui/panel/layout/ResidentLoopPager.kt")
        assertTrue(pager.substringAfter("performFling(").substringBefore("val width").contains("!state.canScrollNow()"))

        val pagerState = ResidentLoopPagerState(initialRealPage = 0, pageCount = 3)
        pagerState.pageWidthPx = 360f
        pagerState.canScrollNow = { false }
        assertEquals(0f, pagerState.scrollableState.dispatchRawDelta(64f), 0.001f)
        assertFalse(pagerState.dragActive)

        val grid = readSource("ui/panel/layout/GridLayoutPage.kt")
        assertTrue(grid.contains("savedItem.type != ComponentType.APP_WIDGET"))
        assertTrue(grid.contains("motionController.snapToCurrent()"))
        assertFalse(grid.contains("interaction.openMenu?.invoke()"))

        val free = readSource("ui/panel/layout/FreeLayoutPage.kt")
        assertTrue(free.contains("item.type != ComponentType.APP_WIDGET"))
        assertTrue(free.contains("dragOutsideEdit = canDirectDrag"))
        assertTrue(free.contains("motionController.snapToCurrent()"))

        val menu = readSource("ui/panel/cards/AppContextMenu.kt")
        val menuTargetSrc = menu.substringAfter("internal fun AppContextMenuTarget(")
            .substringBefore("internal fun ComponentDestinationDialog")
        assertTrue(menuTargetSrc.contains("buildAppContextSubViewModel("))
        assertTrue(menuTargetSrc.contains("默认打开方式"))
        assertFalse(menuTargetSrc.contains("PanelAlertDialog"))
        assertFalse(menuTargetSrc.contains("""subView = "props""""))
        val subViews = readSource("ui/panel/cards/AppContextInlineSubViews.kt")
        assertFalse(subViews.contains("AppCardInlinePropsBody"))
        assertFalse(subViews.contains("高级样式与坐标"))
        assertTrue(subViews.contains("AppCardInlineDestinationBody("))

        val propertyModals = readSource("ui/panel/editor/PanelPropertyModals.kt")
        assertFalse(propertyModals.substringAfter("ComponentEditQuickTabs(").substringBefore("ContainerSubSectionTabs(").contains("重置与删除"))
        assertFalse(propertyModals.substringAfter("ContainerSubSectionTabs(").substringBefore("ContainerSubTabChip(").contains("概览"))
        assertFalse(propertyModals.contains("在上方添加卡片"))
        assertTrue(propertyModals.contains("confirmDelete"))
        assertFalse(propertyModals.contains("""确认${'$'}confirmation？"""))

        val editSections = readSource("ui/panel/editor/ComponentEditSections.kt")
        val contentSec = editSections.substringAfter("ComponentEditContentSection(")
            .substringBefore("ComponentEditGeometrySection(")
        val geometrySec = editSections.substringAfter("ComponentEditGeometrySection(")
            .substringBefore("ComponentEditAppearanceSection(")
        assertFalse(contentSec.contains("PresentationModeSelectorRow("))
        assertFalse(geometrySec.contains("OrientationSelectorRow("))
        assertTrue(contentSec.contains("!isIconTile"))
        assertFalse(editSections.contains("""PropertyCategoryRow("内部排列""""))

        val subPanelEditor = readSource("ui/panel/editor/SubPanelEditorModal.kt")
        assertTrue(subPanelEditor.contains("SubPanelBackgroundColorPicker("))
        assertTrue(subPanelEditor.contains("panelBgColorHex"))
    }
}
