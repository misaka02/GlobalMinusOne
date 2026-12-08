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
import com.example.globalminusone.data.agent.AgentPromptBuilder
import com.example.globalminusone.screenassistant.ShizukuPipeExecutor
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.system.ai.computeInSampleSize
import com.example.globalminusone.system.ai.decodeBoundedAiTextFile
import com.example.globalminusone.system.ai.isTextLikeAiFile
import com.example.globalminusone.ui.panel.agent.formatAttachmentPreviewText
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalCoroutinesApi::class)
class V2250DragAiAttachmentAndAuditFixTest {
    private fun resolveSourceRoot(): File = listOf(
        File("src/main/java/com/example/globalminusone"),
        File("app/src/main/java/com/example/globalminusone")
    ).first { it.isDirectory }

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

        fun send(pass: PointerEventPass, pos: Offset, pressed: Boolean, consumed: Boolean = false) {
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
            if (consumed) change.consume()
            prevPos = pos
            prevPressed = pressed
            prevTime = clock.currentTime
            val cont = checkNotNull(pending)
            pending = null
            awaitingPass = null
            currentEvent = PointerEvent(listOf(change))
            cont.resume(currentEvent)
        }
    }

    @Test
    fun immediateHorizontalSwipeDoesNotStartCardDragWithoutLongPress() = runTest {
        val events = FakePointerEvents(testScheduler, backgroundScope)
        val ownership = PanelGestureOwnership()
        var starts = 0
        var ends = 0
        val job = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            (events as PointerInputScope).detectStationaryDragGestures(
                ownership = ownership,
                onDragStart = { starts++ },
                onDragEnd = { ends++ },
                onDragCancel = {},
                onDrag = { _, _ -> }
            )
        }
        events.send(PointerEventPass.Main, Offset(100f, 100f), true)
        runCurrent()
        advanceTimeBy(30)
        events.send(PointerEventPass.Final, Offset(132f, 102f), true)
        runCurrent()
        assertEquals(0, starts)
        assertFalse(ownership.active)
        events.send(PointerEventPass.Final, Offset(180f, 102f), false)
        runCurrent()
        assertEquals(0, starts)
        assertEquals(0, ends)
        assertFalse(ownership.active)
        job.cancelAndJoin()
    }

    @Test
    fun briefHoldBelowStandardLongPressTimeoutDoesNotStartDrag() = runTest {
        val events = FakePointerEvents(testScheduler, backgroundScope)
        val ownership = PanelGestureOwnership()
        var starts = 0
        val job = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            (events as PointerInputScope).detectStationaryDragGestures(
                ownership = ownership,
                onDragStart = { starts++ },
                onDragEnd = {},
                onDragCancel = {},
                onDrag = { _, _ -> }
            )
        }
        events.send(PointerEventPass.Main, Offset(100f, 100f), true)
        runCurrent()
        advanceTimeBy(180)
        events.send(PointerEventPass.Final, Offset(124f, 100f), true)
        runCurrent()
        assertEquals(0, starts)
        events.send(PointerEventPass.Final, Offset(124f, 100f), false)
        runCurrent()
        assertEquals(0, starts)
        assertFalse(ownership.active)
        job.cancelAndJoin()
    }

    @Test
    fun fullStationaryLongPressStartsDragAndReleasesOwnershipOnUp() = runTest {
        val events = FakePointerEvents(testScheduler, backgroundScope)
        val ownership = PanelGestureOwnership()
        var starts = 0
        var ends = 0
        val deltas = mutableListOf<Offset>()
        val job = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            (events as PointerInputScope).detectStationaryDragGestures(
                ownership = ownership,
                onDragStart = { starts++ },
                onDragEnd = { ends++ },
                onDragCancel = {},
                onDrag = { _, d -> deltas += d }
            )
        }
        events.send(PointerEventPass.Main, Offset(100f, 100f), true)
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        assertEquals(1, starts)
        assertTrue(ownership.verticalActive)
        events.send(PointerEventPass.Main, Offset(130f, 115f), true)
        runCurrent()
        assertEquals(listOf(Offset(30f, 15f)), deltas)
        events.send(PointerEventPass.Main, Offset(130f, 115f), false)
        runCurrent()
        assertEquals(1, ends)
        assertFalse(ownership.active)
        job.cancelAndJoin()
    }

    @Test
    fun consumedVerticalScrollCancelsHoldWhileFullStationaryHoldStartsDrag() = runTest {
        val events = FakePointerEvents(testScheduler, backgroundScope)
        val ownership = PanelGestureOwnership()
        var starts = 0
        var ends = 0
        val job = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            (events as PointerInputScope).detectStationaryDragGestures(
                ownership = ownership,
                onDragStart = { starts++ },
                onDragEnd = { ends++ },
                onDragCancel = {},
                onDrag = { _, _ -> }
            )
        }
        events.send(PointerEventPass.Main, Offset(100f, 100f), true)
        runCurrent()
        advanceTimeBy(40)
        events.send(PointerEventPass.Final, Offset(100f, 104f), true, consumed = true)
        runCurrent()
        events.send(PointerEventPass.Final, Offset(100f, 120f), false, consumed = true)
        runCurrent()
        assertEquals(0, starts)

        events.send(PointerEventPass.Main, Offset(100f, 100f), true)
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        assertEquals(1, starts)
        events.send(PointerEventPass.Main, Offset(100f, 140f), false)
        runCurrent()
        assertEquals(1, ends)
        job.cancelAndJoin()
    }

    @Test
    fun aiAttachmentTextFileDetectionAndBoundedDecoding() {
        val jsonBytes = "{\"hello\":true}".toByteArray(Charsets.UTF_8)
        assertTrue(isTextLikeAiFile("card.json", "application/json", jsonBytes))
        assertTrue(isTextLikeAiFile("notes", null, "Plain text note\nLine 2".toByteArray(Charsets.UTF_8)))

        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        assertFalse(isTextLikeAiFile("fake.txt", "text/plain", pngHeader))
        assertFalse(isTextLikeAiFile("archive.zip", "application/zip", byteArrayOf(0x50, 0x4B, 0x03, 0x04)))
        assertFalse(isTextLikeAiFile("bin.dat", "application/octet-stream", byteArrayOf(0x00, 0x01, 0x02, 0x03)))

        val bomAndLong = ("\uFEFF" + "a".repeat(300)).toByteArray(Charsets.UTF_8)
        val (decoded, truncated) = decodeBoundedAiTextFile(bomAndLong, maxChars = 150)
        assertTrue(truncated)
        assertFalse(decoded.startsWith("\uFEFF"))
        assertTrue(decoded.contains("已截断"))

        assertEquals(1, computeInSampleSize(800, 600, 1024))
        assertEquals(2, computeInSampleSize(4000, 3000, 1024))
    }

    @Test
    fun aiAttachmentPreviewAndPromptFormatting() {
        val imgAtt = CapturedScreenAttachment(
            id = 1L,
            capturedAtMs = 100L,
            sourceLabel = "本地图片：photo.png",
            ocrText = "",
            imageBase64Jpeg = "abc",
            width = 800,
            height = 600
        )
        assertTrue(formatAttachmentPreviewText(imgAtt, supportsVision = true).contains("800×600"))
        assertTrue(formatAttachmentPreviewText(imgAtt, supportsVision = false).contains("未开识图"))

        val fileAtt = CapturedScreenAttachment(
            id = 2L,
            capturedAtMs = 200L,
            sourceLabel = "本地文件：log.txt",
            ocrText = "E/Crash: sample",
            imageBase64Jpeg = "",
            width = 0,
            height = 0
        )
        assertTrue(formatAttachmentPreviewText(fileAtt, supportsVision = false).contains("15 字"))
        val prefix = AgentPromptBuilder.buildAttachmentContextPrefix(fileAtt.sourceLabel, 0, 0, "x".repeat(5000))
        assertTrue(prefix.contains("文件/文本附件"))
        assertTrue(prefix.length > 4500)
    }

    @Test
    fun shizukuPipeExecutorDrainsStderrAndEnforcesTimeout() {
        val isWindows = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")
        val heavyStderrCmd = if (isWindows) {
            arrayOf(
                "cmd", "/c",
                "(for /L %i in (1,1,1200) do @echo 012345678901234567890123456789012345678901234567890123456789>&2) & echo PIPE_OK"
            )
        } else {
            arrayOf(
                "sh", "-c",
                "i=0; while [ \$i -lt 1200 ]; do echo 012345678901234567890123456789012345678901234567890123456789 >&2; i=\$((i+1)); done; echo PIPE_OK"
            )
        }
        val out = ByteArrayOutputStream()
        val exit = ShizukuPipeExecutor.executePipe(heavyStderrCmd, out, 5000L, 64 * 1024)
        assertEquals(0, exit)
        assertTrue(out.toString("UTF-8").contains("PIPE_OK"))

        val hangCmd = if (isWindows) {
            arrayOf("ping", "-n", "6", "127.0.0.1")
        } else {
            arrayOf("sh", "-c", "exec sleep 5")
        }
        val startMs = System.currentTimeMillis()
        val timedOutExit = ShizukuPipeExecutor.executePipe(hangCmd, ByteArrayOutputStream(), 1000L, 64 * 1024)
        val elapsedMs = System.currentTimeMillis() - startMs
        assertEquals(-1, timedOutExit)
        assertTrue("Expected timeout termination within 4s, took ${elapsedMs}ms", elapsedMs < 4000L)
    }

    @Test
    fun v2250AuditGuardrailsSourceCheck() {
        val root = resolveSourceRoot()
        val pickerText = File(root, "WidgetPickerActivity.kt").readText()
        assertFalse(pickerText.contains("已取消小部件配置"))

        val overlaysText = File(root, "ui/panel/agent/AgentOverlaysAndDialogs.kt").readText()
        assertTrue(overlaysText.contains("withContext(Dispatchers.IO)"))

        val saSettingsText = File(root, "ui/settings/ScreenAssistantSettingsScreen.kt").readText()
        val fnIdx = saSettingsText.indexOf("fun saveEndpointSecret")
        assertTrue(fnIdx >= 0)
        val fnSlice = saSettingsText.substring(fnIdx, (fnIdx + 550).coerceAtMost(saSettingsText.length))
        assertTrue(fnSlice.contains("context.applicationContext"))

        val shizukuText = File(root, "screenassistant/ShizukuPrivilegedService.java").readText()
        assertTrue(shizukuText.contains("ShizukuPipeExecutor.executePipe"))

        val helperText = File(root, "system/file/FileAccessImportHelper.kt").readText()
        assertFalse(helperText.contains("if (reopenPod)"))
        assertTrue(helperText.contains("ScreenCaptureAiBridge.requestReopenPanelPod()"))

        val fileAccessText = File(root, "FileAccessActivity.kt").readText()
        assertFalse(fileAccessText.contains("reopenPod = false"))
    }
}
