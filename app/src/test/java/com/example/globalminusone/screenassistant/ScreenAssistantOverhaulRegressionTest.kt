package com.example.globalminusone.screenassistant

import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory

import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ScreenTranslateEngine
import com.example.globalminusone.data.TraditionalTranslateProvider
import com.example.globalminusone.data.storage.GitHubMirrorPrefixPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.io.StringWriter
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ScreenAssistantOverhaulRegressionTest {

    // --- 1. Dirty Capture / Hierarchy / ViewDebug / SystemViewCapture Stream Data ---

    @Test
    fun hierarchyParserHandlesEmptyTruncatedOverflowAndMalformedInputsSafely() {
        val empty = ScreenHierarchySnapshotParser.parseUiTree("", 1080, 2400)
        assertTrue(empty.textNodes.isEmpty())
        assertTrue(empty.mediaNodes.isEmpty())

        val dirtyGmou1 = """
            GMOU1
            O	10	20
            O	not_int	20	100	200
            N	0	0	10	20	300	80	com.android.systemui	android.widget.TextView	id/sys	SystemText
            N	0	0	10	20	300	80	com.example.reader	android.widget.TextView	id/title	Valid Title
            N	bad_depth	0	10	20	300	80	com.example.reader	android.widget.TextView	id/bad	BadDepth
            N	1	0	10	100
        """.trimIndent()
        val parsed = ScreenHierarchySnapshotParser.parseUiTree(dirtyGmou1, 1080, 2400)
        assertEquals("com.example.reader", parsed.foregroundPackage)
        assertEquals(1, parsed.textNodes.size)
        assertEquals("Valid Title", parsed.textNodes.first().text)

        val dirtyXml = """
            <hierarchy>
              <node package="com.example.app" class="android.widget.TextView" text="Overflow" bounds="[0,0][999999999999,100]" />
              <node package="com.example.app" class="android.widget.TextView" text="Truncated" bounds="[10,10]" />
              <node package="com.example.app" class="android.widget.TextView" text="OK &amp; Clean" bounds="[10,20][210,80]" />
            </hierarchy>
        """.trimIndent()
        val xmlSnap = ScreenHierarchySnapshotParser.parseXml(dirtyXml, 1080, 2400)
        assertEquals(1, xmlSnap.textNodes.size)
        assertEquals("OK & Clean", xmlSnap.textNodes.first().text)
    }

    @Test
    fun viewDebugDumpParserToleratesTruncatedFieldsBadDescriptorsAndDoneMarker() {
        val raw = """
            android.widget.FrameLayout@1a2b mLeft=1,0 mTop=1,0 mRight=4,1080 mBottom=4,2400
              invalid_descriptor_no_hash mLeft=1,0 mTop=1,0
              android.widget.ImageView@3c4d mLeft=2,40 mTop=2,80 getWidth()=3,400 getHeight()=3,300 mID=11,id/cover_iv
              android.widget.ImageView@5e6f mLeft=999,truncated
            DONE.
              android.widget.ImageView@7a8b mLeft=1,0 mTop=1,0 getWidth()=3,500 getHeight()=3,500
        """.trimIndent()
        val nodes = ViewDebugDumpParser.parseDump(raw, 0, 0, 1080, 2400)
        assertTrue(nodes.any { it.descriptor == "android.widget.ImageView@3c4d" && it.visible })
        assertFalse("Nodes after DONE. must be ignored", nodes.any { it.descriptor == "android.widget.ImageView@7a8b" })
        assertFalse("Malformed descriptor must be ignored", nodes.any { it.descriptor.startsWith("invalid_descriptor") })
    }

    @Test
    fun systemViewCaptureBridgeRejectsCorruptMagicTruncatedAndNonPngPayloads() {
        val badHeader = SystemViewCaptureBridge.parseDumpStream("NOPE1234567890123456789012345678".toByteArray())
        assertFalse(badHeader.ok)
        assertEquals(SystemViewCaptureBridge.STATUS_FAILED, badHeader.status)

        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeBytes("GMOX")
            out.writeInt(SystemViewCaptureBridge.STATUS_OK)
            out.writeInt(0) // diag len
            out.writeInt(1) // item count
            val desc = "android.widget.ImageView@1234".toByteArray()
            out.writeInt(desc.size)
            out.write(desc)
            out.writeInt(0) // errCode = OK
            out.writeInt(0) // errMsg len
            val fakePng = "NOT_A_PNG_HEADER_AT_ALL_12345678".toByteArray()
            out.writeInt(fakePng.size)
            out.write(fakePng)
        }
        val captureRes = SystemViewCaptureBridge.parseCaptureStream(baos.toByteArray())
        assertEquals(1, captureRes.items.size)
        assertTrue("Non-PNG bytes must be dropped", captureRes.items[0].pngBytes.isEmpty())
        assertTrue(captureRes.items[0].errMsg.contains("PNG"))

        // Truncated GMOX streams: short magic/header, truncated item header, and truncated PNG payload
        val shortGmox = SystemViewCaptureBridge.parseCaptureStream("GMOX".toByteArray())
        assertFalse(shortGmox.ok)
        assertEquals(SystemViewCaptureBridge.STATUS_FAILED, shortGmox.status)

        val truncHeader = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { out ->
                out.writeBytes("GMOX")
                out.writeInt(SystemViewCaptureBridge.STATUS_OK)
                out.writeInt(0)
                out.writeInt(2) // claims 2 items, ends immediately
            }
        }.toByteArray()
        val truncHeaderRes = SystemViewCaptureBridge.parseCaptureStream(truncHeader)
        assertTrue(truncHeaderRes.items.isEmpty())

        val truncPng = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { out ->
                out.writeBytes("GMOX")
                out.writeInt(SystemViewCaptureBridge.STATUS_OK)
                out.writeInt(0)
                out.writeInt(1)
                val desc = "android.widget.ImageView@9999".toByteArray()
                out.writeInt(desc.size)
                out.write(desc)
                out.writeInt(0)
                out.writeInt(0)
                out.writeInt(1024) // claims 1024 bytes PNG, only 8 bytes follow
                out.write(ByteArray(8))
            }
        }.toByteArray()
        val truncPngRes = SystemViewCaptureBridge.parseCaptureStream(truncPng)
        assertTrue("Truncated PNG item must be dropped safely", truncPngRes.items.isEmpty())
    }

    // --- 2. OCR Wire Codec, Catalog Metadata & ELF Header Validation ---

    @Test
    fun nativeOcrWireCodecRejectsMalformedJsonNonObjectAndInvalidDimensions() {
        assertThrows(IllegalStateException::class.java) {
            NativeOcrWireCodec.parseResponseJson("<html>502 Bad Gateway</html>", 100, 100, 100, 100)
        }
        assertThrows(IllegalStateException::class.java) {
            NativeOcrWireCodec.parseResponseJson("[1,2,3]", 100, 100, 100, 100)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativeOcrWireCodec.parseResponseJson("""{"id":"1","ok":true,"blocks":[]}""", 0, 100, 100, 100)
        }
        val errReply = NativeOcrWireCodec.parseResponseJson(
            """{"id":"r1","ok":false,"error":"","elapsedMs":-5}""",
            100, 100, 100, 100
        )
        assertFalse(errReply.ok)
        assertEquals(0L, errReply.elapsedMs)
        assertTrue(errReply.error.isNotBlank())
    }

    @Test
    fun nativeOcrCatalogAndElfHeaderRejectCorruptMetadataAndInvalidBinaries() {
        val validSha = "a".repeat(64)
        // Revoked catalog must NOT contain archive or files
        assertThrows(IllegalArgumentException::class.java) {
            NativeOcrCatalog(
                """
                {
                  "schemaVersion":1,"revision":2,"minAppVersionCode":1,"abi":"arm64-v8a",
                  "version":"1.0.1","ortVersion":"1.22.0","revoked":true,
                  "files":[{"name":"gmo-ocr-native","executable":true,"bytes":100,"sha256":"$validSha"}]
                }
                """.trimIndent()
            )
        }
        // Non-arm64 ABI rejected
        assertThrows(IllegalArgumentException::class.java) {
            NativeOcrCatalog(
                """
                {
                  "schemaVersion":1,"revision":2,"minAppVersionCode":1,"abi":"x86_64",
                  "version":"1.0.1","ortVersion":"1.22.0","revoked":true
                }
                """.trimIndent()
            )
        }
        // ELF64 AArch64 header check
        val validArm64Elf = ByteArray(24).apply {
            this[0] = 0x7F; this[1] = 'E'.code.toByte(); this[2] = 'L'.code.toByte(); this[3] = 'F'.code.toByte()
            this[4] = 2; this[5] = 1
            this[18] = 183.toByte(); this[19] = 0
        }
        assertTrue(OcrAssetStorageSupport.isElf64AArch64Header(validArm64Elf))
        val x86Elf = validArm64Elf.copyOf().apply { this[18] = 62; this[19] = 0 }
        assertFalse(OcrAssetStorageSupport.isElf64AArch64Header(x86Elf))
        assertFalse(OcrAssetStorageSupport.isElf64AArch64Header(ByteArray(12)))
    }

    @Test
    fun nativeOcrPublishedCatalogEnforcesAntiRollbackAndAcceptsRevocation() = runBlocking {
        val dir = Files.createTempDirectory("gmo_catalog_test_").toFile()
        try {
            val shaA = "1".repeat(64)
            val shaB = "2".repeat(64)
            val rev2Json = """
                {
                  "schemaVersion":1,"revision":2,"minAppVersionCode":1,"abi":"arm64-v8a",
                  "version":"1.0.1","ortVersion":"1.22.0","revoked":false,
                  "archive":{"name":"native.zip","url":"https://github.com/misaka02/GlobalMinusOne/releases/download/ocr-native-arm64-v2/native.zip","sha256":"$shaA","bytes":1024},
                  "files":[
                    {"name":"gmo-ocr-native","executable":true,"bytes":512,"sha256":"$shaA"},
                    {"name":"libonnxruntime.so","executable":false,"bytes":512,"sha256":"$shaB"}
                  ]
                }
            """.trimIndent()
            val rev1Json = rev2Json
                .replace("\"revision\":2", "\"revision\":1")
                .replace("ocr-native-arm64-v2", "ocr-native-arm64-v1")
            val rev3Revoked = """
                {
                  "schemaVersion":1,"revision":3,"minAppVersionCode":1,"abi":"arm64-v8a",
                  "version":"1.0.2","ortVersion":"1.22.0","revoked":true
                }
            """.trimIndent()

            fun releaseApiJson(tag: String, catalogJson: String): ByteArray {
                val bytes = catalogJson.toByteArray(Charsets.UTF_8)
                val digest = OcrAssetStorageSupport.sha256Hex(bytes)
                val url = "https://github.com/misaka02/GlobalMinusOne/releases/download/$tag/native-ocr-catalog-v1.json"
                return """
                    [{
                      "draft":false,"prerelease":false,"tag_name":"$tag",
                      "assets":[{
                        "name":"native-ocr-catalog-v1.json","state":"uploaded",
                        "size":${bytes.size},"digest":"sha256:$digest",
                        "browser_download_url":"$url"
                      }]
                    }]
                """.trimIndent().toByteArray(Charsets.UTF_8)
            }

            var currentTag = "ocr-native-arm64-v2"
            var currentCatalog = rev2Json
            val fakeHttp = CatalogHttp { url, _, _ ->
                if (url.contains("/releases?")) {
                    CatalogHttpResponse(200, releaseApiJson(currentTag, currentCatalog))
                } else {
                    CatalogHttpResponse(200, currentCatalog.toByteArray(Charsets.UTF_8))
                }
            }
            val published = NativeOcrPublishedCatalog(dir, appVersionCode = 200L, http = fakeHttp)
            val r2 = published.refresh()
            assertEquals(2L, r2?.revision)
            assertFalse(r2?.revoked ?: true)

            // Downgrade attempt to revision 1 must fail closed
            currentTag = "ocr-native-arm64-v1"
            currentCatalog = rev1Json
            val downgradeErr = runCatching { published.refresh() }.exceptionOrNull()
            assertTrue(downgradeErr is IllegalStateException)
            assertTrue(downgradeErr?.message.orEmpty().contains("回退"))

            // Revision 3 revocation must be accepted and persisted
            currentTag = "ocr-native-arm64-v3"
            currentCatalog = rev3Revoked
            val r3 = published.refresh()
            assertEquals(3L, r3?.revision)
            assertTrue(r3?.revoked == true)
            assertTrue(published.cached()?.revoked == true)
        } finally {
            dir.deleteRecursively()
        }
    }

    // --- 3. Shizuku IPC Truncated Parcel & Pipe Status Guards ---

    @Test
    fun shizukuBreenoSessionAndPipeStatusRejectTruncatedOrFailedReplies() {
        assertThrows(IllegalStateException::class.java) {
            ShizukuBreenoSession.parseReplyFields(
                hasExitInt = false,
                readExit = { 0 },
                hasStdout = { true },
                readStdout = { "" },
                hasStderr = { true },
                readStderr = { "" }
            )
        }
        assertThrows(IllegalStateException::class.java) {
            ShizukuBreenoSession.parseReplyFields(
                hasExitInt = true,
                readExit = { 0 },
                hasStdout = { false },
                readStdout = { "" },
                hasStderr = { true },
                readStderr = { "" }
            )
        }
        assertThrows(IllegalStateException::class.java) {
            ShizukuBreenoSession.parseReplyFields(
                hasExitInt = true,
                readExit = { 0 },
                hasStdout = { true },
                readStdout = { "ok" },
                hasStderr = { false },
                readStderr = { "" }
            )
        }
        val okReply = ShizukuBreenoSession.parseReplyFields(
            hasExitInt = true,
            readExit = { 0 },
            hasStdout = { true },
            readStdout = { "sent" },
            hasStderr = { true },
            readStderr = { null }
        )
        assertEquals(ShizukuBreenoWireReply(0, "sent", ""), okReply)

        assertTrue(ShizukuPrivilegedClient.isPipeStatusSuccessful(ShizukuPrivilegedService.OP_CAPTURE_SCREEN, 0))
        assertFalse(ShizukuPrivilegedClient.isPipeStatusSuccessful(ShizukuPrivilegedService.OP_CAPTURE_SCREEN, -1))
        assertFalse(ShizukuPrivilegedClient.isPipeStatusSuccessful(ShizukuPrivilegedService.OP_CAPTURE_SCREEN, null))
        assertTrue(ShizukuPrivilegedClient.isPipeStatusSuccessful(ShizukuPrivilegedService.OP_DUMP_UI_TREE, 42))
        assertFalse(ShizukuPrivilegedClient.isPipeStatusSuccessful(ShizukuPrivilegedService.OP_DUMP_UI_TREE, 0))
    }

    // --- 4. Translation Dirty Data, Rate Limits, Ultra-Long Text, Privacy Consent & Cancellation ---

    @Test
    fun translationParsersHandleMalformedJsonHtmlErrorsAndMyMemoryQuotaWarning() {
        assertThrows(IllegalStateException::class.java) {
            ScreenTranslateEngineImpl.parseGoogleWebTranslateResponse("<html>502 Bad Gateway</html>", "Hello")
        }
        assertThrows(IllegalStateException::class.java) {
            ScreenTranslateEngineImpl.parseMicrosoftEdgeBatchResponse("""{"error":"bad"}""", listOf("Hello"))
        }
        assertThrows(IllegalStateException::class.java) {
            parseLibreTranslateResponse("not-json", "Hello")
        }
        val rateLimitEx = assertThrows(TranslateHttpStatusException::class.java) {
            parseMyMemoryResponse(
                """{"responseStatus":429,"responseDetails":"MYMEMORY WARNING: YOU USED ALL AVAILABLE FREE TRANSLATIONS"}""",
                "Hello"
            )
        }
        assertEquals(429, rateLimitEx.statusCode)
        assertEquals("", ScreenOcrCoordinator.extractOpenAiContent("<html>proxy error</html>"))

        // Ultra-long single item & multi-item chunking must preserve all items without dropping or looping
        val ultraLong = "A".repeat(4500)
        val chunks = chunkTextsByLimits(listOf(ultraLong, "short", "B".repeat(3000)), maxCount = 8, maxChars = 1500, overheadPerItem = 12)
        assertEquals(3, chunks.size)
        assertEquals(listOf(ultraLong, "short", "B".repeat(3000)), chunks.flatten())
    }

    @Test
    fun translationBatchWorkersPropagateCancellationImmediatelyWithoutSwallowing() = runBlocking {
        val parentScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val entered = CompletableDeferred<Unit>()
        var cancellationObserved = false
        val blocks = listOf(
            ScreenTextBlock("b1", "Hello", 0, 0, 100, 30),
            ScreenTextBlock("b2", "World", 0, 40, 100, 70)
        )
        val job = parentScope.launch {
            try {
                translateLlmBatchesConcurrently(blocks, batchSize = 1, maxConcurrency = 1) {
                    entered.complete(Unit)
                    delay(5_000L)
                    Result.success(it)
                }
            } catch (c: CancellationException) {
                cancellationObserved = true
                throw c
            }
        }
        entered.await()
        job.cancel()
        job.join()
        parentScope.cancel()
        assertTrue("CancellationException must propagate out of translateLlmBatchesConcurrently", cancellationObserved)
    }

    @Test
    fun translateDisclosureConsentGateDistinguishesOfflineAndOnlineModes() {
        val offlineCfg = ScreenAssistantConfig(translateEngine = ScreenTranslateEngine.OFFLINE_LEXICON)
        val onlineCfg = ScreenAssistantConfig(
            translateEngine = ScreenTranslateEngine.TRADITIONAL_FREE,
            traditionalProvider = TraditionalTranslateProvider.AUTO
        )
        assertNull(ScreenTranslateNetworkDisclosure.buildFirstTimeOnlineNotice(offlineCfg))
        assertFalse(ScreenTranslateNetworkDisclosure.requiresFirstTimeConsent(offlineCfg, alreadyAcknowledged = false))
        assertTrue(ScreenTranslateNetworkDisclosure.requiresFirstTimeConsent(onlineCfg, alreadyAcknowledged = false))
        assertFalse(ScreenTranslateNetworkDisclosure.requiresFirstTimeConsent(onlineCfg, alreadyAcknowledged = true))
    }

    // --- 5. WorkSession Re-entry Cancellation, NaN Geometry, & Mirror Prefix Policy ---

    @Test
    fun workSessionSuppressesStaleCallbacksOnCloseAndNeverSwallowsCancellation() = runBlocking {
        val parent = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val failureCount = AtomicInteger(0)
        val session = ScreenAssistantWorkSession(parent) { _, _ -> failureCount.incrementAndGet() }

        val started = CompletableDeferred<Unit>()
        val hangingJob = session.launch("识别") {
            started.complete(Unit)
            delay(5_000L)
        }
        started.await()
        session.close()
        hangingJob.join()
        assertFalse(session.isActive)
        assertEquals("Closing session must cancel work without reporting error", 0, failureCount.get())

        val activeSession = ScreenAssistantWorkSession(parent) { _, _ -> failureCount.incrementAndGet() }
        val failingJob = activeSession.launch("翻译") {
            throw IllegalStateException("network down")
        }
        failingJob.join()
        assertEquals(1, failureCount.get())
        activeSession.close()
        parent.cancel()
    }

    @Test
    fun selectionPolicyAndMirrorPolicyGuardNaNAndUnsafeUrls() {
        assertEquals(0, ScreenTextSelectionPolicy.pointToCharIndex("Hello", Float.NaN, 0f, 100f))
        assertEquals(0 to 0, ScreenTextSelectionPolicy.horizontalDragRange("Hello", Float.NaN, 50f, 0f, 100f))
        assertTrue(ScreenTextSelectionPolicy.estimateNaturalTextSizePx(Float.NaN, Float.POSITIVE_INFINITY, 5, Float.NaN).isFinite())
        assertTrue(ScreenTextSelectionPolicy.computeCroppedDisplayScale(Float.NaN, 800f, 100, 100).isFinite())
        val rect = ScreenTextSelectionPolicy.computeFullDisplayRect(Float.NaN, Float.POSITIVE_INFINITY, 100, 100)
        assertTrue(rect.all { it.isFinite() })

        assertEquals("https://mirror.example.com", GitHubMirrorPrefixPolicy.normalizeMirrorPrefix(" https://mirror.example.com/ "))
        assertEquals(
            "https://mirror.example.com/https://github.com/misaka02/GlobalMinusOne/releases/tag/v1",
            GitHubMirrorPrefixPolicy.applyMirrorPrefix(
                "https://github.com/misaka02/GlobalMinusOne/releases/tag/v1",
                "https://mirror.example.com/"
            )
        )
        assertEquals(
            "https://example.org/file.bin",
            GitHubMirrorPrefixPolicy.applyMirrorPrefix("https://example.org/file.bin", "https://mirror.example.com")
        )
        assertThrows(IllegalArgumentException::class.java) {
            GitHubMirrorPrefixPolicy.normalizeMirrorPrefix("http://insecure.example.com")
        }
        assertThrows(IllegalArgumentException::class.java) {
            GitHubMirrorPrefixPolicy.normalizeMirrorPrefix("https://user:pass@mirror.example.com")
        }
    }

    // --- 6. P1 Concurrency, Cancellation, Timeout Budget & Local Import Regression Tests ---

    @Test
    fun screenTranslateEnginePropagatesCancellationAndIsolatesUsageStatsFailure() {
        val blocks = listOf(ScreenTextBlock("b1", "Hello world", 0, 0, 100, 30))
        val cfg = ScreenAssistantConfig(translateEngine = ScreenTranslateEngine.LLM_API)
        val failLogCount = AtomicInteger(0)

        assertThrows(CancellationException::class.java) {
            ScreenTranslateEngineImpl.finalizeMergedTranslation(
                blocks = blocks,
                targetIndices = listOf(0),
                partial = Result.failure(CancellationException("user cancelled")),
                config = cfg,
                targetLang = "zh-CN",
                onFailureLog = { failLogCount.incrementAndGet() }
            )
        }
        assertEquals("CancellationException must not trigger TRANSLATE_FAIL log", 0, failLogCount.get())

        assertThrows(AssertionError::class.java) {
            ScreenTranslateEngineImpl.finalizeMergedTranslation(
                blocks = blocks,
                targetIndices = listOf(0),
                partial = Result.failure(AssertionError("fatal error")),
                config = cfg,
                targetLang = "zh-CN",
                onFailureLog = { failLogCount.incrementAndGet() }
            )
        }
        assertEquals("Fatal Error must not trigger TRANSLATE_FAIL log", 0, failLogCount.get())

        assertThrows(CancellationException::class.java) {
            ScreenTranslateEngineImpl.mapOpenAiBatchResponse(
                postResult = Result.failure(CancellationException("aborted")),
                batch = blocks,
                rateLimitHint = "限流提示"
            ) { _, _ -> }
        }

        val rateLimitRes = ScreenTranslateEngineImpl.mapOpenAiBatchResponse(
            postResult = Result.failure(IllegalStateException("HTTP 429 too many requests")),
            batch = blocks,
            rateLimitHint = "大模型并发受限"
        ) { _, _ -> }
        assertTrue(rateLimitRes.isFailure)
        assertTrue(rateLimitRes.exceptionOrNull()?.message.orEmpty().contains("大模型并发受限"))

        val validOpenAiBody = """{"choices":[{"message":{"content":"{\"0\":\"你好世界\"}"}}]}"""
        val isolatedStatsRes = ScreenTranslateEngineImpl.mapOpenAiBatchResponse(
            postResult = Result.success(validOpenAiBody),
            batch = blocks,
            rateLimitHint = "限流提示"
        ) { _, _ ->
            throw IllegalStateException("simulated prefs write failure")
        }
        assertTrue("Usage stats error must not fail a valid translation", isolatedStatsRes.isSuccess)
        assertEquals("你好世界", isolatedStatsRes.getOrThrow().single().translatedText)
    }

    @Test
    fun nativeOcrFallbackRespectsPerRequestTimeoutAndIndependentShizukuBudget() = runBlocking {
        // 1. Root inference timeout must NEVER fall back to Shizuku
        var syncCalledOnTimeout = false
        val timeoutOutcome = NativeOcrRunner.executeRootWithShizukuFallback(
            rootOuterTimeoutMs = 500L,
            shizukuSyncTimeoutMs = 500L,
            shizukuRpcTimeoutMs = 500L,
            shizukuAuthorized = { true },
            runRoot = { NativeOcrRunner.RootRpcOutcome(reply = null, inferenceTimedOut = true, diagnostic = "Root inference timed out") },
            syncShizukuAssets = {
                syncCalledOnTimeout = true
                Triple("det", "rec", "dict")
            },
            runShizukuRpc = { """{"ok":true}""" to "" }
        )
        assertFalse("Root inference timeout must not trigger Shizuku fallback", syncCalledOnTimeout)
        assertNull(timeoutOutcome.reply)
        assertFalse(timeoutOutcome.usedShizuku)

        // 2. Root non-inference failure (even with "超时" in connect diag) falls back with independent sync + RPC budgets
        val fallbackOutcome = NativeOcrRunner.executeRootWithShizukuFallback(
            rootOuterTimeoutMs = 180L,
            shizukuSyncTimeoutMs = 400L,
            shizukuRpcTimeoutMs = 400L,
            shizukuAuthorized = { true },
            runRoot = {
                delay(90L)
                NativeOcrRunner.RootRpcOutcome(reply = null, inferenceTimedOut = false, diagnostic = "Root守护进程连接失败[su: 握手超时(4s)]")
            },
            syncShizukuAssets = {
                delay(150L) // 90 + 150 > 180ms rootOuterTimeoutMs: would fail if nested!
                Triple("det.onnx", "rec.onnx", "dict.txt")
            },
            runShizukuRpc = {
                delay(100L)
                """{"id":"1","ok":true,"blocks":[]}""" to ""
            }
        )
        assertTrue(fallbackOutcome.usedShizuku)
        assertEquals("""{"id":"1","ok":true,"blocks":[]}""", fallbackOutcome.reply)
    }

    @Test
    fun nativeOcrDaemonLifecycleGuardsAgainstConcurrentIdleAndStaleRevocation() = runBlocking {
        val destroyed = AtomicBoolean(false)
        val revokeClosed = AtomicBoolean(false)
        val fakeProc = object : Process() {
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int = 0
            override fun exitValue(): Int {
                if (!destroyed.get()) throw IllegalThreadStateException("running")
                return 0
            }
            override fun destroy() {
                destroyed.set(true)
            }
            override fun destroyForcibly(): Process {
                destroyed.set(true)
                return this
            }
        }
        val gen = NativeOcrRunner.installTestRootDaemon(
            epoch = 7L,
            process = fakeProc,
            writer = BufferedWriter(StringWriter()),
            reader = BufferedReader(StringReader("")),
            revokeHandle = Closeable { revokeClosed.set(true) }
        )
        try {
            // Stale generation destroy must not kill newer daemon
            assertFalse(NativeOcrRunner.destroyRootDaemon(expectedGeneration = gen - 1L))
            assertEquals(gen, NativeOcrRunner.activeRootDaemonGeneration())
            assertFalse(destroyed.get())

            // Idle shutdown while gate is locked must be refused atomically
            val epochNow = NativeOcrRunner.idleEpoch.incrementAndGet()
            NativeOcrRunner.gate.withLock {
                assertFalse(NativeOcrRunner.tryIdleShutdown(epochNow))
                assertEquals(gen, NativeOcrRunner.activeRootDaemonGeneration())
            }

            // Stale idleEpoch after gate unlock must also be refused
            assertFalse(NativeOcrRunner.tryIdleShutdown(epochNow - 1L))
            assertEquals(gen, NativeOcrRunner.activeRootDaemonGeneration())

            // Matching idleEpoch when gate is free destroys cleanly
            assertTrue(NativeOcrRunner.tryIdleShutdown(epochNow))
            assertNull(NativeOcrRunner.activeRootDaemonGeneration())
            assertTrue(destroyed.get())
            assertTrue(revokeClosed.get())
        } finally {
            NativeOcrRunner.destroyRootDaemon(expectedGeneration = gen)
        }
    }

    @Test
    fun shizukuPrivilegedClientShutdownRespectsOcrAndPipeGatesAtomically() = runBlocking {
        val fakeBinder = object : IBinder {
            override fun getInterfaceDescriptor(): String = "fake.shizuku"
            override fun pingBinder(): Boolean = true
            override fun isBinderAlive(): Boolean = true
            override fun queryLocalInterface(descriptor: String): IInterface? = null
            override fun dump(fd: FileDescriptor, args: Array<out String>?) = Unit
            override fun dumpAsync(fd: FileDescriptor, args: Array<out String>?) = Unit
            override fun transact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = true
            override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) = Unit
            override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int): Boolean = true
        }
        val shutdownSent = AtomicInteger(0)
        val unbound = AtomicInteger(0)

        // When OCR gate is locked, shutdown must not send OP_OCR_SHUTDOWN or unbind
        ShizukuPrivilegedClient.shizukuOcrGate.withLock {
            val outcome = ShizukuPrivilegedClient.performShutdown(
                unbindSharedService = true,
                peekBinder = { fakeBinder },
                hasInFlightConnect = { false },
                sendOcrShutdown = { shutdownSent.incrementAndGet(); true },
                closeMatchingBinder = {},
                closeSharedClient = { unbound.incrementAndGet() }
            )
            assertFalse(outcome.sentOcrShutdown)
            assertFalse(outcome.unboundService)
        }
        assertEquals(0, shutdownSent.get())
        assertEquals(0, unbound.get())

        // When pipe gate is locked (OCR idle), OCR shutdown may proceed but shared unbind must NOT happen
        ShizukuPrivilegedClient.shizukuGate.withLock {
            val outcome = ShizukuPrivilegedClient.performShutdown(
                unbindSharedService = true,
                peekBinder = { fakeBinder },
                hasInFlightConnect = { false },
                sendOcrShutdown = { shutdownSent.incrementAndGet(); true },
                closeMatchingBinder = {},
                closeSharedClient = { unbound.incrementAndGet() }
            )
            assertTrue(outcome.sentOcrShutdown)
            assertFalse(outcome.unboundService)
        }
        assertEquals(1, shutdownSent.get())
        assertEquals(0, unbound.get())

        // When an in-flight connect exists (gates idle), OCR shutdown may run but shared unbind must NOT happen
        val inFlightOutcome = ShizukuPrivilegedClient.performShutdown(
            unbindSharedService = true,
            peekBinder = { fakeBinder },
            hasInFlightConnect = { true },
            sendOcrShutdown = { shutdownSent.incrementAndGet(); true },
            closeMatchingBinder = {},
            closeSharedClient = { unbound.incrementAndGet() }
        )
        assertTrue(inFlightOutcome.sentOcrShutdown)
        assertFalse("In-flight connect must block shared client unbind", inFlightOutcome.unboundService)
        assertEquals(2, shutdownSent.get())
        assertEquals(0, unbound.get())

        // When both gates are idle and no in-flight connect, both OCR shutdown and unbind succeed
        val idleOutcome = ShizukuPrivilegedClient.performShutdown(
            unbindSharedService = true,
            peekBinder = { fakeBinder },
            hasInFlightConnect = { false },
            sendOcrShutdown = { shutdownSent.incrementAndGet(); true },
            closeMatchingBinder = {},
            closeSharedClient = { unbound.incrementAndGet() }
        )
        assertTrue(idleOutcome.sentOcrShutdown)
        assertTrue(idleOutcome.unboundService)
        assertEquals(3, shutdownSent.get())
        assertEquals(1, unbound.get())
    }

    @Test
    fun ocrModelStoreLocalNativeImportAvoidsV100WarningAndCleansOrphanHashes() = runBlocking {
        assertTrue("Streaming ZIP entry size -1L must be accepted", OcrModelStore.isAcceptableZipEntrySize(-1L))
        assertFalse(OcrModelStore.isAcceptableZipEntrySize(0L))
        assertFalse(OcrModelStore.isAcceptableZipEntrySize(128L * 1024 * 1024))

        val dir = Files.createTempDirectory("gmo_native_import_test_").toFile()
        val recordFile = File(dir, "installed-native-ocr-v1.json")
        fun makeArm64Elf(tagByte: Byte): ByteArray = ByteArray(64).apply {
            this[0] = 0x7F; this[1] = 'E'.code.toByte(); this[2] = 'L'.code.toByte(); this[3] = 'F'.code.toByte()
            this[4] = 2; this[5] = 1
            this[18] = 183.toByte(); this[19] = 0
            this[32] = tagByte
        }
        fun writeZip(dest: File, execBytes: ByteArray, ortBytes: ByteArray) {
            ZipOutputStream(FileOutputStream(dest)).use { zos ->
                zos.putNextEntry(ZipEntry("gmo-ocr-native"))
                zos.write(execBytes)
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("libonnxruntime.so"))
                zos.write(ortBytes)
                zos.closeEntry()
            }
        }
        try {
            val zip1 = File(dir, "local_v1.zip")
            writeZip(zip1, makeArm64Elf(1), makeArm64Elf(2))
            val rec1 = OcrModelStore.importNativeRuntimeArchiveFile(dir, recordFile, zip1, cachedCatalog = null)
            assertEquals(OcrModelStore.LOCAL_IMPORT_VERSION, rec1.version)
            assertTrue("Local import must never stamp legacy 1.0.0 warning version", rec1.version != "1.0.0")
            val oldHashes = rec1.members.map { it.sha256 }
            assertTrue(oldHashes.all { File(dir, it).isFile })

            val exec2 = makeArm64Elf(3)
            val ort2 = makeArm64Elf(4)
            val zip2 = File(dir, "official_v101.zip")
            writeZip(zip2, exec2, ort2)
            val shaExec2 = OcrModelStore.sha256Hex(exec2)
            val shaOrt2 = OcrModelStore.sha256Hex(ort2)
            val catalogV101 = NativeOcrCatalog(
                """
                {
                  "schemaVersion":1,"revision":2,"minAppVersionCode":1,"abi":"arm64-v8a",
                  "version":"1.0.1","ortVersion":"1.22.0","revoked":false,
                  "archive":{"name":"native.zip","url":"https://github.com/misaka02/GlobalMinusOne/releases/download/ocr-native-arm64-v2/native.zip","sha256":"$shaExec2","bytes":128},
                  "files":[
                    {"name":"gmo-ocr-native","executable":true,"bytes":${exec2.size},"sha256":"$shaExec2"},
                    {"name":"libonnxruntime.so","executable":false,"bytes":${ort2.size},"sha256":"$shaOrt2"}
                  ]
                }
                """.trimIndent()
            )
            val rec2 = OcrModelStore.importNativeRuntimeArchiveFile(dir, recordFile, zip2, cachedCatalog = catalogV101)
            assertEquals("1.0.1", rec2.version)
            assertEquals(2L, rec2.revision)
            assertTrue("New hashes must exist", rec2.members.all { File(dir, it.sha256).isFile })
            assertTrue("Old orphaned hashes must be deleted after upgrade", oldHashes.none { File(dir, it).exists() })

            // Corrupt/incomplete local ZIP import failure must roll back without deleting currently installed hashes.
            val currentHashes = rec2.members.map { it.sha256 }
            val badZip = File(dir, "broken.zip")
            ZipOutputStream(FileOutputStream(badZip)).use { zos ->
                zos.putNextEntry(ZipEntry("gmo-ocr-native"))
                zos.write(ByteArray(16) { 0x00 }) // invalid ELF header
                zos.closeEntry()
            }
            var importFailed = false
            try {
                OcrModelStore.importNativeRuntimeArchiveFile(dir, recordFile, badZip, cachedCatalog = null)
            } catch (_: Exception) {
                importFailed = true
            }
            assertTrue("Corrupt native ZIP import must fail", importFailed)
            assertTrue("Installed hashes must survive a failed import", currentHashes.all { File(dir, it).isFile })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun nativeOcrRunnerGuardsClearStagePreInferenceFallbackAndIdleDiagnostic() = runBlocking {
        // 1. destroyRootDaemon with mismatched generation/epoch must NOT wipe newer stage cache.
        val dummyProc = object : Process() {
            override fun getOutputStream() = java.io.ByteArrayOutputStream()
            override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun waitFor() = 0
            override fun exitValue() = throw IllegalThreadStateException("alive")
            override fun destroy() = Unit
        }
        val gen = NativeOcrRunner.installTestRootDaemon(
            epoch = 42L,
            process = dummyProc,
            writer = java.io.BufferedWriter(java.io.StringWriter()),
            reader = java.io.BufferedReader(java.io.StringReader(""))
        )
        try {
            NativeOcrRunner.setTestStageState(epoch = 42L, stamp = "v2:fresh")
            assertFalse(NativeOcrRunner.destroyRootDaemon(expectedGeneration = gen - 1, clearStage = true))
            assertEquals("v2:fresh", NativeOcrRunner.currentTestStageStamp())
            assertFalse(NativeOcrRunner.destroyRootDaemon(expectedEpoch = 41L, clearStage = true))
            assertEquals("v2:fresh", NativeOcrRunner.currentTestStageStamp())
            assertTrue(NativeOcrRunner.destroyRootDaemon(expectedGeneration = gen, clearStage = true))
            assertEquals("", NativeOcrRunner.currentTestStageStamp())
        } finally {
            NativeOcrRunner.destroyRootDaemon(clearStage = true)
        }

        // 2. Pre-inference outer timeout allows Shizuku fallback; post-inference timeout blocks it.
        var shizukuCalled = 0
        val preInferenceRes = NativeOcrRunner.executeRootWithShizukuFallback(
            rootOuterTimeoutMs = 40L,
            shizukuSyncTimeoutMs = 500L,
            shizukuRpcTimeoutMs = 500L,
            shizukuAuthorized = { true },
            inferenceStarted = { false },
            runRoot = {
                kotlinx.coroutines.delay(500L)
                NativeOcrRunner.RootRpcOutcome()
            },
            syncShizukuAssets = { Triple("det", "rec", "dict") },
            runShizukuRpc = {
                shizukuCalled++
                """{"ok":true}""" to ""
            }
        )
        assertTrue("Pre-inference Root hang must fall back to Shizuku", preInferenceRes.usedShizuku)
        assertEquals(1, shizukuCalled)

        val inInferenceRes = NativeOcrRunner.executeRootWithShizukuFallback(
            rootOuterTimeoutMs = 40L,
            shizukuSyncTimeoutMs = 500L,
            shizukuRpcTimeoutMs = 500L,
            shizukuAuthorized = { true },
            inferenceStarted = { true },
            runRoot = {
                kotlinx.coroutines.delay(500L)
                NativeOcrRunner.RootRpcOutcome()
            },
            syncShizukuAssets = { Triple("det", "rec", "dict") },
            runShizukuRpc = {
                shizukuCalled++
                """{"ok":true}""" to ""
            }
        )
        assertFalse("In-inference Root timeout must not trigger redundant Shizuku fallback", inInferenceRes.usedShizuku)
        assertEquals(1, shizukuCalled)

        // 3. recordDiagnosticIfIdle must not overwrite diagnostic while gate is held.
        assertTrue(NativeOcrRunner.recordDiagnosticIfIdle("idle-diag"))
        assertEquals("idle-diag", NativeOcrRunner.lastDiagnostic)
        NativeOcrRunner.gate.withLock {
            assertFalse(NativeOcrRunner.recordDiagnosticIfIdle("concurrent-invalid"))
            assertEquals("idle-diag", NativeOcrRunner.lastDiagnostic)
        }
    }

    @Test
    fun shizukuPrivilegedServiceRejectsDotAndTraversalTargetsAndVisionStatsFailureIsIsolated() {
        val workRoot = Files.createTempDirectory("gmo_shizuku_safe_target_").toFile()
        try {
            assertThrows(SecurityException::class.java) {
                ShizukuPrivilegedService.resolveSafeOcrTarget(workRoot, "", ".")
            }
            assertThrows(SecurityException::class.java) {
                ShizukuPrivilegedService.resolveSafeOcrTarget(workRoot, "", "..")
            }
            assertThrows(SecurityException::class.java) {
                ShizukuPrivilegedService.resolveSafeOcrTarget(workRoot, "..", "ok.onnx")
            }
            assertThrows(SecurityException::class.java) {
                ShizukuPrivilegedService.resolveSafeOcrTarget(workRoot, "models", "a..b.onnx")
            }
            val valid = ShizukuPrivilegedService.resolveSafeOcrTarget(workRoot, "models", "det_abc123.onnx")
            assertTrue(valid.canonicalPath.startsWith(workRoot.canonicalPath + File.separator))
        } finally {
            workRoot.deleteRecursively()
        }

        val before = AppRuntimeLogStore.entries.value.size
        assertFalse(ScreenOcrCoordinator.recordVisionOcrUsageSafely { throw IllegalStateException("disk full") })
        assertTrue(
            AppRuntimeLogStore.entries.value.drop(before)
                .any { it.category == RuntimeLogCategory.OCR && it.code == "VISION_OCR_USAGE_STAT_FAIL" }
        )
        assertTrue(ScreenOcrCoordinator.recordVisionOcrUsageSafely { /* success */ })
    }
}
