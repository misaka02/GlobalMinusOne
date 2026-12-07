package com.example.globalminusone

import android.app.Activity
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import com.example.globalminusone.browser.BrowserCustomViewState
import com.example.globalminusone.browser.BrowserFileChooserBridge
import com.example.globalminusone.browser.PrivateHideAction
import com.example.globalminusone.browser.resolvePrivateHideAction
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.policy.CompactQrEncoder
import com.example.globalminusone.screenassistant.NativeOcrRunner
import com.example.globalminusone.screenassistant.ScreenTextInpainter
import com.example.globalminusone.service.screenassistant.ManagedBitmapLease
import com.example.globalminusone.system.customcard.DeclarativeHostActionExecutor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.io.Writer
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class V2330Wave4OcrBrowserQrAndSonarTest {

    @After
    fun tearDown() {
        BrowserFileChooserBridge.resetForTest()
        Thread.interrupted()
    }

    @Test
    fun a001_synthesizePerCharSpansHandlesTextLongerThanPixelWidthWithoutCrash() {
        val text = "ABCDEFGHIJKL" // 12 chars > 5px width
        val spans = ScreenTextInpainter.synthesizePerCharSpansPure(
            text = text,
            leftPx = 10,
            topPx = 20,
            rightPx = 15,
            bottomPx = 40,
            existingSpans = emptyList(),
            inkColumns = FloatArray(5) { 1f }
        )
        assertEquals(text.length, spans.size)
        spans.forEachIndexed { idx, span ->
            assertEquals(idx, span.startIndex)
            assertEquals(idx + 1, span.endIndex)
            assertTrue(span.leftPx in 10 until 15)
            assertTrue(span.rightPx in (span.leftPx + 1)..15)
        }
    }

    @Test
    fun a005_managedBitmapLeaseDefersRecycleUntilReaderReleases() {
        val recycled = AtomicBoolean(false)
        val lease = ManagedBitmapLease("bitmap-token") { recycled.set(true) }
        val entered = CountDownLatch(1)
        val allowExit = CountDownLatch(1)
        var readerSawToken = false

        val worker = Thread {
            readerSawToken = lease.useIfAlive { token ->
                entered.countDown()
                allowExit.await(2, TimeUnit.SECONDS)
                token == "bitmap-token"
            } == true
        }
        worker.start()
        assertTrue(entered.await(2, TimeUnit.SECONDS))

        // Retire while reader still holds lease: must NOT recycle yet.
        lease.retire()
        assertFalse(recycled.get())
        assertNull(lease.useIfAlive { it })

        allowExit.countDown()
        worker.join(2000L)
        assertTrue(readerSawToken)
        assertTrue(recycled.get())
    }

    @Test
    fun r9_01_terminateProcessNonBlockingDestroysFirstWithoutWritingOrBlocking() {
        val destroyed = AtomicBoolean(false)
        val writerClosed = AtomicBoolean(false)
        val writeAttempted = AtomicBoolean(false)
        val fakeProc = object : Process() {
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int = 0
            override fun exitValue(): Int = if (destroyed.get()) 137 else throw IllegalThreadStateException()
            override fun destroy() { destroyed.set(true) }
            override fun destroyForcibly(): Process { destroyed.set(true); return this }
        }
        val trapWriter = object : Writer(), Closeable {
            override fun write(cbuf: CharArray, off: Int, len: Int) { writeAttempted.set(true) }
            override fun flush() { Thread.sleep(5_000L) }
            override fun close() {
                assertTrue("Process must be forcibly killed before closing streams", destroyed.get())
                writerClosed.set(true)
            }
        }
        NativeOcrRunner.terminateProcessNonBlocking(fakeProc, trapWriter, null)
        assertTrue(destroyed.get())
        assertTrue(writerClosed.get())
        assertFalse(writeAttempted.get())
    }

    @Test
    fun a004_declarativeFilteredSortedListDeletesAndUpdatesOriginalStorageItem() {
        val filesDir = Files.createTempDirectory("v2330_wave4_card").toFile()
        try {
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            val cardJson = """
                {"manifest":{"schemaVersion":1,"id":"user.wave4.list","name":"List","version":"1.0.0",
                  "runtime":"DECLARATIVE","entry":"card.json","permissions":["storage"]},
                 "spec":{"body":[{"type":"text","text":"ok"}]}}
            """.trimIndent().toByteArray(Charsets.UTF_8)
            store.commitImport(store.inspectPackage(cardJson, "wave4.gmocard.json").getOrThrow()).getOrThrow()

            val initial = buildJsonArray {
                add(buildJsonObject { put("title", "Hidden"); put("visible", false); put("rank", 99) }) // orig 0
                add(buildJsonObject { put("title", "Beta"); put("visible", true); put("rank", 1) })    // orig 1
                add(buildJsonObject { put("title", "Alpha"); put("visible", true); put("rank", 5) })   // orig 2
            }
            store.writeStorage("user.wave4.list", mapOf("items" to initial.toString())).getOrThrow()

            val listNode = DeclarativeNode(
                type = "list",
                items = "storage.items",
                filterIf = "item.visible == true",
                sortBy = "item.rank",
                sortDesc = true,
                maxItems = 10
            )
            val baseCtx = DeclarativeEvalContext(storage = store.readStorage("user.wave4.list"))
            val items = DeclarativeTemplateEvaluator.resolveListItems(listNode, baseCtx)
            assertEquals(2, items.size)
            assertEquals(0, items[0].displayIndex)
            assertEquals(2, items[0].sourceIndex) // Alpha (orig 2) sorted first

            // Display rank {{index1}} must still read "1"
            val clickCtx = baseCtx.copy(
                item = items[0].value,
                index = items[0].displayIndex,
                sourceIndex = items[0].sourceIndex
            )
            assertEquals("1", DeclarativeTemplateEvaluator.renderText("{{index1}}", clickCtx))

            // Update first visible item ("Alpha" at orig 2) -> must NOT touch orig 0 ("Hidden") or orig 1 ("Beta")
            val perms = setOf(CustomCardPermission.STORAGE)
            val afterUpdate = DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                null, store, "user.wave4.list", perms,
                DeclarativeAction(type = "storage_list_update", key = "items", value = "{\"title\":\"Alpha-Updated\"}"),
                clickCtx, null
            )
            val updatedStorage = afterUpdate!!.updatedStorage!!
            val updatedArr = Json.parseToJsonElement(updatedStorage["items"]!!).jsonArray
            assertEquals("Hidden", updatedArr[0].let { (it as kotlinx.serialization.json.JsonObject)["title"]!!.jsonPrimitive.content })
            assertEquals("Beta", updatedArr[1].let { (it as kotlinx.serialization.json.JsonObject)["title"]!!.jsonPrimitive.content })
            assertEquals("Alpha-Updated", updatedArr[2].let { (it as kotlinx.serialization.json.JsonObject)["title"]!!.jsonPrimitive.content })

            // Delete second visible item ("Beta" at orig 1) -> must remove orig 1 and keep orig 0 & orig 2!
            val second = items[1] // Beta at orig 1
            val removeCtx = baseCtx.copy(
                storage = updatedStorage,
                item = second.value,
                index = second.displayIndex,
                sourceIndex = second.sourceIndex
            )
            val afterRemove = DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                null, store, "user.wave4.list", perms,
                DeclarativeAction(type = "storage_remove_at", key = "items", value = "{{index}}"),
                removeCtx, null
            )
            val afterArr = Json.parseToJsonElement(afterRemove!!.updatedStorage!!["items"]!!).jsonArray
            assertEquals(2, afterArr.size)
            assertEquals("Hidden", afterArr[0].let { (it as kotlinx.serialization.json.JsonObject)["title"]!!.jsonPrimitive.content })
            assertEquals("Alpha-Updated", afterArr[1].let { (it as kotlinx.serialization.json.JsonObject)["title"]!!.jsonPrimitive.content })
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun a007_a008_r8_09_browserChooserTokenIsolationFailureContractAndPrivateSuspend() {
        assertEquals(
            PrivateHideAction.KEEP_ACTIVE,
            resolvePrivateHideAction(visible = false, privateMode = true, gracePeriodSec = 0, suspendClear = true)
        )
        assertEquals(
            PrivateHideAction.CLEAR_IMMEDIATELY,
            resolvePrivateHideAction(visible = false, privateMode = true, gracePeriodSec = 0, suspendClear = false)
        )

        // A-008: Failed launcher returns false and MUST NOT invoke callback(null)
        val failCalls = AtomicInteger(0)
        val failCb = ValueCallback<Array<Uri>> { failCalls.incrementAndGet() }
        val launchedOk = BrowserFileChooserBridge.beginLaunch(failCb, ownerId = "o1", isPrivate = true) {
            throw IllegalStateException("activity launch failed")
        }
        assertFalse(launchedOk)
        assertEquals(0, failCalls.get())
        assertFalse(BrowserFileChooserBridge.isPreservingPrivate("o1"))

        // R8-09: Valid launch binds requestId + ownerId; stale requestId & wrong owner are ignored
        val results1 = mutableListOf<Array<Uri>?>()
        val cb1 = ValueCallback<Array<Uri>> { results1.add(it) }
        assertTrue(BrowserFileChooserBridge.beginLaunch(cb1, ownerId = "owner-A", isPrivate = true) { })
        val req1 = BrowserFileChooserBridge.currentPendingRequestIdForTest()!!
        assertTrue(BrowserFileChooserBridge.isPreservingPrivate("owner-A"))

        assertFalse(BrowserFileChooserBridge.completeFromActivityResult(Activity.RESULT_OK, null, req1 + 99L))
        assertFalse(BrowserFileChooserBridge.cancelForOwner("owner-B"))
        assertTrue(results1.isEmpty())

        assertTrue(BrowserFileChooserBridge.completeFromActivityResult(Activity.RESULT_CANCELED, null, req1))
        assertEquals(1, results1.size)
        assertNull(results1.single())
        assertFalse(BrowserFileChooserBridge.isPreservingPrivate("owner-A"))
    }

    @Test
    fun r11_02_customViewStateEnforcesOwnerTokenBeforeHiding() {
        val state = BrowserCustomViewState()
        val hiddenCount = AtomicInteger(0)
        val cb = WebChromeClient.CustomViewCallback { hiddenCount.incrementAndGet() }

        state.attachCallback(cb, ownerToken = 10L)
        state.hide(expectedOwnerToken = 9L)
        assertEquals(0, hiddenCount.get())

        state.hide(expectedOwnerToken = 10L)
        assertEquals(1, hiddenCount.get())

        state.hide()
        assertEquals(1, hiddenCount.get())
    }

    @Test
    fun a020_compactQrEncoderWritesValidIsoFormatBitsInBothCopiesAndPreservesDarkModule() {
        listOf(
            "https://example.com/q",
            "Wave4-V7-LongPayload-" + "A".repeat(160)
        ).forEach { payload ->
            val matrix = CompactQrEncoder.encode(payload)
            assertNotNull(matrix)
            val m = matrix!!
            val s = m.size
            assertTrue("Fixed dark module (8, size-8) must be dark", m.get(8, s - 8))

            fun bitAt(x: Int, y: Int): Int = if (m.get(x, y)) 1 else 0
            var copy1 = 0
            for (i in 0 until 6) copy1 = copy1 or (bitAt(8, i) shl i)
            copy1 = copy1 or (bitAt(8, 7) shl 6)
            copy1 = copy1 or (bitAt(8, 8) shl 7)
            copy1 = copy1 or (bitAt(7, 8) shl 8)
            for (i in 9 until 15) copy1 = copy1 or (bitAt(14 - i, 8) shl i)

            var copy2 = 0
            for (i in 0 until 8) copy2 = copy2 or (bitAt(s - 1 - i, 8) shl i)
            for (i in 8 until 15) copy2 = copy2 or (bitAt(8, s - 15 + i) shl i)

            assertEquals("Format bit copies must match bit-for-bit", copy1, copy2)
            val unmasked = copy1 xor 0x5412
            val ecLevel = (unmasked ushr 13) and 0b11
            assertEquals("EC level must be L (0b01)", 0b01, ecLevel)
            var rem = unmasked
            for (bit in 14 downTo 10) {
                if (((rem ushr bit) and 1) != 0) rem = rem xor (0x537 shl (bit - 10))
            }
            assertEquals("BCH(15,5) format remainder must be zero", 0, rem)
        }
    }
}
