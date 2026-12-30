package com.example.globalminusone.screenassistant

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.ServiceConnection
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import com.example.globalminusone.data.TraditionalTranslateProvider
import com.example.globalminusone.screenassistant.AccessibilityScreenSnapshot
import com.example.globalminusone.screenassistant.ExtractedSubImageCandidate
import com.example.globalminusone.screenassistant.LlmBatchTranslateOutcome
import com.example.globalminusone.screenassistant.OcrRecognitionResult
import com.example.globalminusone.screenassistant.ScreenCaptureHub
import com.example.globalminusone.screenassistant.ScreenOcrCoordinator
import com.example.globalminusone.screenassistant.ScreenTextBlock
import com.example.globalminusone.screenassistant.ScreenTranslateEngineImpl
import com.example.globalminusone.screenassistant.TraditionalProviderCooldowns
import com.example.globalminusone.screenassistant.TranslateHttpStatusException
import com.example.globalminusone.screenassistant.buildLlmPartialWarning
import com.example.globalminusone.screenassistant.isRateLimitError
import com.example.globalminusone.screenassistant.parseRetryAfterMs
import com.example.globalminusone.screenassistant.translateLlmBatchesConcurrently
import com.example.globalminusone.service.capture.CropBox
import com.example.globalminusone.service.capture.CropDragHandle
import com.example.globalminusone.service.capture.RegionCropGeometry
import com.example.globalminusone.service.capture.RegionAiLinkageHelper
import com.example.globalminusone.service.capture.RegionTouchGesture
import com.example.globalminusone.service.capture.ScreenAssistantFrameSnapshot
import com.example.globalminusone.system.privilege.ShizukuUserServiceClient
import java.io.FileDescriptor
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOcrAndTranslationPipelineTest {

    private class FakeBinder(var alive: Boolean = true) : IBinder {
        override fun getInterfaceDescriptor(): String = "fake.descriptor"
        override fun pingBinder(): Boolean = alive
        override fun isBinderAlive(): Boolean = alive
        override fun queryLocalInterface(descriptor: String): IInterface? = null
        override fun dump(fd: FileDescriptor, args: Array<out String>?) = Unit
        override fun dumpAsync(fd: FileDescriptor, args: Array<out String>?) = Unit
        override fun transact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = true
        override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) = Unit
        override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int): Boolean = true
    }

    private class FakePkgContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getPackageName(): String = "com.example.globalminusone"
    }

    @Test
    fun `A-022 resolveTouchStart locks annotate inside box and resize handles on border`() {
        val box = CropBox(100f, 200f, 500f, 700f)

        val (insideAnnotate, h1) = RegionCropGeometry.resolveTouchStart(
            annotateMode = true, selection = box, x = 300f, y = 450f, handleHitRadiusPx = 36f
        )
        assertEquals(RegionTouchGesture.ANNOTATE, insideAnnotate)
        assertEquals(CropDragHandle.NONE, h1)

        val (cornerGesture, h2) = RegionCropGeometry.resolveTouchStart(
            annotateMode = true, selection = box, x = 502f, y = 698f, handleHitRadiusPx = 36f
        )
        assertEquals(RegionTouchGesture.DRAG_SELECTION, cornerGesture)
        assertEquals(CropDragHandle.BOTTOM_RIGHT, h2)

        val (edgeGesture, h3) = RegionCropGeometry.resolveTouchStart(
            annotateMode = true, selection = box, x = 96f, y = 450f, handleHitRadiusPx = 36f
        )
        assertEquals(RegionTouchGesture.DRAG_SELECTION, edgeGesture)
        assertEquals(CropDragHandle.LEFT, h3)

        val (moveGesture, h4) = RegionCropGeometry.resolveTouchStart(
            annotateMode = false, selection = box, x = 300f, y = 450f, handleHitRadiusPx = 36f
        )
        assertEquals(RegionTouchGesture.DRAG_SELECTION, moveGesture)
        assertEquals(CropDragHandle.INSIDE_MOVE, h4)
    }

    @Test
    fun `R9-08 resolveEnrichedSnapshot times out hung enriched deferred and cancels it`() = runBlocking {
        val hung = CompletableDeferred<AccessibilityScreenSnapshot>()
        val initialBlock = ScreenTextBlock("b1", "Visible inside crop", 110, 210, 260, 250)
        val snapshot = ScreenAssistantFrameSnapshot(
            initial = AccessibilityScreenSnapshot(
                textNodes = listOf(initialBlock),
                mediaNodes = emptyList(),
                foregroundPackage = "com.demo.app"
            ),
            enriched = hung
        )

        val resolved = RegionAiLinkageHelper.resolveEnrichedSnapshot(
            snapshot = snapshot,
            enrichTimeoutMs = 40L
        )
        assertTrue(hung.isCancelled)
        assertEquals(1, resolved.textNodes.size)
        assertEquals("Visible inside crop", resolved.textNodes.first().text)
        assertEquals(110, resolved.textNodes.first().leftPx)
    }

    @Test
    fun `A-037 traditional provider cooldowns track 429 Retry-After independently`() {
        var nowMs = 1_000_000L
        val cooldowns = TraditionalProviderCooldowns { nowMs }

        assertEquals(15_000L, parseRetryAfterMs("3"))
        assertEquals(45_000L, parseRetryAfterMs("45"))
        assertEquals(300_000L, parseRetryAfterMs("900"))
        assertNull(parseRetryAfterMs("bad"))
        assertTrue(isRateLimitError(TranslateHttpStatusException(429, 45_000L, "Edge HTTP 429")))
        assertFalse(isRateLimitError(TranslateHttpStatusException(500, null, "HTTP 500")))

        cooldowns.markRateLimited(TraditionalTranslateProvider.BING_WEB, parseRetryAfterMs("45"))
        assertTrue(cooldowns.isCoolingDown(TraditionalTranslateProvider.BING_WEB))
        assertFalse(cooldowns.isCoolingDown(TraditionalTranslateProvider.GOOGLE_WEB))

        nowMs += 44_999L
        assertTrue(cooldowns.isCoolingDown(TraditionalTranslateProvider.BING_WEB))
        nowMs += 2L
        assertFalse(cooldowns.isCoolingDown(TraditionalTranslateProvider.BING_WEB))
    }

    @Test
    fun `R8-01 delimited batch repair shares fallback budget even when delimiter parse succeeds`() = runBlocking {
        val inputs = (0 until 6).map { "Hello world item $it" }
        val calls = AtomicInteger(0)
        val t0 = System.currentTimeMillis()
        val result = ScreenTranslateEngineImpl.batchTranslateViaDelimited(
            texts = inputs,
            targetLang = "zh-CN",
            maxChunkSize = 10,
            fallbackMaxConcurrency = 2,
            fallbackBudgetMs = 80L
        ) { query, _ ->
            if (calls.getAndIncrement() == 0) {
                inputs.indices.joinToString("\n") { idx -> "||G$idx|| Hello world item $idx" }
            } else {
                try {
                    awaitCancellation()
                } finally {
                    Unit
                }
            }
        }
        val elapsed = System.currentTimeMillis() - t0
        assertTrue("Expected partial repair to time out within budget, elapsed=${elapsed}ms", result.timedOut)
        assertTrue("Elapsed ${elapsed}ms exceeded bounded budget", elapsed < 1_000L)
        assertEquals(inputs.size, result.items.size)
    }

    @Test
    fun `R8-02 R8-03 llm batch reports missing keys in outcome and per-request warning`() = runBlocking {
        val blocks = (0 until 4).map { idx ->
            ScreenTextBlock("id_$idx", "English $idx", 0, idx * 20, 120, idx * 20 + 16)
        }
        val outcome = translateLlmBatchesConcurrently(blocks, batchSize = 4, maxConcurrency = 1) { batch ->
            Result.success(
                listOf(
                    batch[0].copy(translatedText = "中文0"),
                    batch[1].copy(translatedText = null),
                    batch[2].copy(translatedText = "中文2"),
                    batch[3].copy(translatedText = "")
                )
            )
        }
        assertEquals(1, outcome.succeededBatches)
        assertEquals(0, outcome.failedBatches)
        assertEquals(2, outcome.missingItems)

        val warning = buildLlmPartialWarning(outcome, blocks.size)
        assertNotNull(warning)
        assertTrue(warning!!.contains("2/4"))

        val cleanOutcome = LlmBatchTranslateOutcome(
            blocks = blocks.mapIndexed { i, b -> b.copy(translatedText = "译$i") },
            succeededBatches = 1,
            failedBatches = 0,
            firstError = null,
            missingItems = 0
        )
        assertNull(buildLlmPartialWarning(cleanOutcome, blocks.size))
    }

    @Test
    fun `R9-02 closeIfBinderMatches ignores stale binder or active bind and matches exact live binder`() = runBlocking {
        val binds = AtomicInteger(0)
        val unbinds = AtomicInteger(0)
        val conns = CopyOnWriteArrayList<ServiceConnection>()
        val bindIssued = CompletableDeferred<Unit>()
        val client = ShizukuUserServiceClient(
            serviceClassName = "FakeService",
            tag = "test",
            processSuffix = "priv",
            version = 12,
            connectTimeoutMs = 5_000L,
            bindAction = { _, conn ->
                binds.incrementAndGet()
                conns += conn
                bindIssued.complete(Unit)
            },
            unbindAction = { _, _ -> unbinds.incrementAndGet() },
            mainDispatcherProvider = { Dispatchers.Unconfined }
        )
        val ctx = FakePkgContext()

        val deferred = async { client.connect(ctx) }
        bindIssued.await()
        assertTrue(client.hasInFlightConnect())
        val staleBinder = FakeBinder()
        assertFalse(client.closeIfBinderMatches(staleBinder))
        assertEquals(0, unbinds.get())

        val liveBinder = FakeBinder()
        conns.single().onServiceConnected(ComponentName(ctx.packageName, "FakeService"), liveBinder)
        assertSame(liveBinder, deferred.await())
        assertFalse(client.hasInFlightConnect())
        assertFalse(client.closeIfBinderMatches(staleBinder))
        assertSame(liveBinder, client.peekLiveBinder())

        assertTrue(client.closeIfBinderMatches(liveBinder))
        assertNull(client.peekLiveBinder())
        assertEquals(1, unbinds.get())

        ScreenCaptureHub.shutdownShizuku()
        assertFalse(ScreenCaptureHub.isShizukuSharedBusy())
    }

    @Test
    fun `R9-04 mergeSnapshots prevents cross-package and cross-generation node pollution`() {
        val appAText = ScreenTextBlock("a1", "App A text", 10, 10, 100, 40)
        val appBText = ScreenTextBlock("b1", "App B text", 10, 50, 100, 80)
        val appAMedia = ExtractedSubImageCandidate("ma", 10, 100, 120, 220, "界面视觉节点", 0.9f)
        val appBMedia = ExtractedSubImageCandidate("mb", 130, 100, 240, 220, "界面视觉节点", 0.9f)

        val snapA = AccessibilityScreenSnapshot(
            textNodes = listOf(appAText),
            mediaNodes = listOf(appAMedia),
            foregroundPackage = "com.example.appa",
            captureGeneration = 2L
        )
        val snapB = AccessibilityScreenSnapshot(
            textNodes = listOf(appBText),
            mediaNodes = listOf(appBMedia),
            foregroundPackage = "com.example.appb",
            captureGeneration = 2L
        )

        val pkgFiltered = ScreenCaptureHub.mergeSnapshots(
            primary = snapA,
            uiDump = snapB,
            expectedForegroundPackage = "com.example.appb"
        )
        assertEquals("com.example.appb", pkgFiltered.foregroundPackage)
        assertEquals(listOf("App B text"), pkgFiltered.textNodes.map { it.text })
        assertEquals(listOf("mb"), pkgFiltered.mediaNodes.map { it.id })

        val staleGen = snapA.copy(captureGeneration = 1L, foregroundPackage = "com.example.appa")
        val freshGen = snapA.copy(
            textNodes = listOf(appBText),
            mediaNodes = listOf(appBMedia),
            captureGeneration = 3L
        )
        val genFiltered = ScreenCaptureHub.mergeSnapshots(primary = staleGen, uiDump = freshGen)
        assertEquals(3L, genFiltered.captureGeneration)
        assertEquals(listOf("App B text"), genFiltered.textNodes.map { it.text })

        val sameAppMerged = ScreenCaptureHub.mergeSnapshots(
            primary = snapA,
            uiDump = AccessibilityScreenSnapshot(
                textNodes = listOf(appBText),
                mediaNodes = listOf(appBMedia),
                foregroundPackage = "com.example.appa",
                captureGeneration = 2L
            )
        )
        assertEquals(2, sameAppMerged.textNodes.size)
        assertEquals(2, sameAppMerged.mediaNodes.size)
        delayCheckNoop()
    }

    @Test
    fun `R9-05 explicit native OCR failure preserves hierarchy text with warning`() = runBlocking {
        val node = ScreenTextBlock("n1", "原生界面文字", 0, 0, 100, 30)
        val snap = AccessibilityScreenSnapshot(textNodes = listOf(node), mediaNodes = emptyList())

        val failedNative = OcrRecognitionResult(emptyList(), "原生加速 OCR", "尚未下载 PP-OCR 模型")
        val preserved = ScreenOcrCoordinator.fallbackToHierarchyOnFailure(failedNative, snap)
        assertEquals(listOf(node), preserved.blocks)
        assertTrue(preserved.note.contains("已保留屏幕原生文本"))

        val genuineEmpty = OcrRecognitionResult(emptyList(), "原生加速 OCR", "")
        val untouched = ScreenOcrCoordinator.fallbackToHierarchyOnFailure(genuineEmpty, snap)
        assertTrue(untouched.blocks.isEmpty())
    }

    private fun delayCheckNoop() {
        runBlocking { delay(1L) }
    }
}
