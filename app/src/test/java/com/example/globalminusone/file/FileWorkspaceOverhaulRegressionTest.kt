package com.example.globalminusone.file

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.ui.geometry.Offset
import com.example.globalminusone.core.ports.ActionPickerRequest
import com.example.globalminusone.core.ports.ActivityEntryRequests
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner
import com.example.globalminusone.core.ports.FileAccessRequest
import com.example.globalminusone.core.ports.PhotoCubePickerRequest
import com.example.globalminusone.core.ports.WidgetPickerRequest
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.DuplicateDeleteCheckResult
import com.example.globalminusone.system.file.DuplicateDeleteGuard
import com.example.globalminusone.system.file.FileAccessLaunchGuard
import com.example.globalminusone.system.file.FileCategory
import com.example.globalminusone.system.file.FilePreviewFormats
import com.example.globalminusone.system.file.FilePreviewLoader
import com.example.globalminusone.system.file.FileScanResult
import com.example.globalminusone.system.file.FileStorageAnalyzerEngine
import com.example.globalminusone.system.file.FileSymlinkDeleteHelper
import com.example.globalminusone.system.file.FileTextEditService
import com.example.globalminusone.system.file.computeStreamChecksumsSuspend
import com.example.globalminusone.system.file.dispatchFileAccessRequest
import com.example.globalminusone.system.file.executeDeleteKeepingAnalyzerCache
import com.example.globalminusone.system.readBoundedStreamBytes
import com.example.globalminusone.ui.panel.file.FileBrowserDirectoryState
import com.example.globalminusone.ui.panel.file.FileWorkspacePathPolicy
import com.example.globalminusone.ui.panel.file.MediaPreviewPolicy
import com.example.globalminusone.ui.panel.file.imagePanLimit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class FileWorkspaceOverhaulRegressionTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeActivityRequests(
        private val launchResult: Boolean = true
    ) : ActivityEntryRequests {
        val fileRequests = mutableListOf<FileAccessRequest>()
        override fun openMainSettings(openScreen: String?, forceSettings: Boolean): Boolean = false
        override fun openWidgetPicker(request: WidgetPickerRequest): Boolean = false
        override fun openPhotoCubePicker(request: PhotoCubePickerRequest): Boolean = false
        override fun openFileAccess(request: FileAccessRequest): Boolean {
            fileRequests += request
            return launchResult
        }
    }

    private class OwnerContext(
        override val activityEntryRequests: ActivityEntryRequests
    ) : ContextWrapper(null), ActivityEntryRequestsOwner {
        override fun getApplicationContext(): Context = this
    }

    private class PlainContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }

    private class FilesDirContext(private val dir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = dir
    }

    @Test
    fun `FileTextEditService createText cleans up orphan file under NonCancellable on cancellation`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val ctx = FilesDirContext(tempFolder.root)
        val resolver = object : ContentResolver(ctx) {}
        val workDir = tempFolder.newFolder("create-text-cancel")
        val parent = BrowserLocation("work", path = workDir.absolutePath)
        val mutatedCount = AtomicInteger(0)
        var cleanupSawActiveContext = false
        var failCleanup = false
        var activeJob: kotlinx.coroutines.Job? = null

        val service = FileTextEditService(
            appContext = ctx,
            resolver = resolver,
            canWrite = { true },
            checkedLocalFile = { File(requireNotNull(it.path)) },
            resolveUri = { _, _ -> error("unused") },
            openInput = { File(requireNotNull(it.path)).inputStream() },
            openOutput = { loc ->
                val target = File(requireNotNull(loc.path))
                object : OutputStream() {
                    override fun write(b: Int) {
                        target.appendBytes(byteArrayOf(b.toByte()))
                        activeJob?.cancel(CancellationException("cancelled-during-write"))
                        throw CancellationException("cancelled-during-write")
                    }

                    override fun write(b: ByteArray, off: Int, len: Int) {
                        target.writeBytes(b.copyOfRange(off, off + minOf(len, 4)))
                        activeJob?.cancel(CancellationException("cancelled-during-write"))
                        throw CancellationException("cancelled-during-write")
                    }
                }
            },
            createNode = { _, name, _ ->
                val file = File(workDir, name).apply { createNewFile() }
                BrowserLocation(name, path = file.absolutePath)
            },
            deleteCreated = { entry ->
                cleanupSawActiveContext = currentCoroutineContext().isActive
                if (failCleanup) throw IOException("cleanup-io-error")
                assertTrue(File(requireNotNull(entry.location.path)).delete())
            },
            onMutated = { _, _ -> mutatedCount.incrementAndGet() },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher
        )

        val job1 = launch(dispatcher) {
            service.createText(parent, "orphan.txt", "partial-content")
        }
        activeJob = job1
        testScheduler.advanceUntilIdle()
        assertTrue("Job must be cancelled", job1.isCancelled)
        assertTrue("Orphan cleanup must run under NonCancellable active context", cleanupSawActiveContext)
        assertFalse("Orphan file must not remain on disk", File(workDir, "orphan.txt").exists())
        assertEquals(1, mutatedCount.get())

        // Even if deleteCreated itself fails under real job cancellation, failure is logged and mutated counter updated.
        failCleanup = true
        cleanupSawActiveContext = false
        val beforeLogs = AppRuntimeLogStore.entries.value.size
        val job2 = launch(dispatcher) {
            service.createText(parent, "orphan2.txt", "partial-content-2")
        }
        activeJob = job2
        testScheduler.advanceUntilIdle()
        assertTrue("Second job must be cancelled", job2.isCancelled)
        assertTrue("Second cleanup must also see active NonCancellable context", cleanupSawActiveContext)
        assertEquals(2, mutatedCount.get())
        assertTrue(
            AppRuntimeLogStore.entries.value.drop(beforeLogs)
                .any { it.category == RuntimeLogCategory.FILE && it.code == "CREATE_TEXT_CLEANUP_FAIL" }
        )
    }

    @Test
    fun `executeDeleteKeepingAnalyzerCache invalidates caches when cancelled mid-delete`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val root = BrowserLocation("root", path = "/virtual")
        val file1 = BrowserEntry(BrowserLocation("a.bin", path = "/virtual/a.bin"), "a.bin", false, "application/octet-stream", 4L, 10L, parentLocation = root)
        val file2 = BrowserEntry(BrowserLocation("b.bin", path = "/virtual/b.bin"), "b.bin", false, "application/octet-stream", 4L, 20L, parentLocation = root)
        val engine = FileStorageAnalyzerEngine(
            permissionKey = { "perm-v1" },
            checkRead = {},
            listDirectory = { loc -> if (loc.key == root.key) listOf(file1, file2) else emptyList() },
            openStream = { ByteArrayInputStream("same".toByteArray()) },
            ioDispatcher = dispatcher,
            scanCache = LinkedHashMap(),
            duplicateCache = LinkedHashMap()
        )

        engine.scan(root, force = true) {}
        engine.findDuplicateFiles(root, force = true)
        assertNotNull(engine.cachedScan(root))
        assertNotNull(engine.cachedDuplicates(root))

        val dirInvalidations = AtomicInteger(0)
        val appliedDeletes = AtomicInteger(0)
        try {
            executeDeleteKeepingAnalyzerCache(
                entry = BrowserEntry(root, "root", true, "vnd.android.document/directory", null, null),
                deleteAction = { throw CancellationException("cancelled-mid-recursive-delete") },
                invalidateDirectories = { dirInvalidations.incrementAndGet() },
                applyDeleted = { appliedDeletes.incrementAndGet(); engine.applyDeleted(it) },
                clearAnalyzerCache = { engine.clearCache() }
            )
            fail("Expected CancellationException to propagate")
        } catch (expected: CancellationException) {
            assertEquals("cancelled-mid-recursive-delete", expected.message)
        }
        assertEquals(1, dirInvalidations.get())
        assertEquals(0, appliedDeletes.get())
        assertNull("Scan cache must be cleared on cancelled delete", engine.cachedScan(root))
        assertNull("Duplicate cache must be cleared on cancelled delete", engine.cachedDuplicates(root))

        // Successful delete keeps analyzer cache updated in-place instead of clearing.
        engine.scan(root, force = true) {}
        engine.findDuplicateFiles(root, force = true)
        executeDeleteKeepingAnalyzerCache(
            entry = file2,
            deleteAction = {},
            invalidateDirectories = { dirInvalidations.incrementAndGet() },
            applyDeleted = { appliedDeletes.incrementAndGet(); engine.applyDeleted(it) },
            clearAnalyzerCache = { engine.clearCache() }
        )
        assertEquals(2, dirInvalidations.get())
        assertEquals(1, appliedDeletes.get())
        assertEquals(1L, engine.cachedScan(root)!!.files)
        assertTrue(engine.cachedDuplicates(root)!!.isEmpty())
    }

    @Test
    fun `applyDeleted directory prunes duplicateCache and duplicate scan enforces permission and root cause`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val root = BrowserLocation("root", path = "/root")
        val sub = BrowserLocation("sub", path = "/root/sub")
        val sub2 = BrowserLocation("sub2", path = "/root/sub2")
        val keep = BrowserLocation("keep", path = "/root/keep")
        val other = BrowserLocation("other", path = "/root/other")

        val subA = BrowserEntry(BrowserLocation("a.bin", path = "/root/sub/a.bin"), "a.bin", false, "application/octet-stream", 4L, 10L, parentLocation = sub)
        val keepA = BrowserEntry(BrowserLocation("a_copy.bin", path = "/root/keep/a_copy.bin"), "a_copy.bin", false, "application/octet-stream", 4L, 20L, parentLocation = keep)
        val subB1 = BrowserEntry(BrowserLocation("b1.bin", path = "/root/sub/b1.bin"), "b1.bin", false, "application/octet-stream", 5L, 10L, parentLocation = sub)
        val subB2 = BrowserEntry(BrowserLocation("b2.bin", path = "/root/sub/b2.bin"), "b2.bin", false, "application/octet-stream", 5L, 20L, parentLocation = sub)
        val otherC1 = BrowserEntry(BrowserLocation("c1.bin", path = "/root/other/c1.bin"), "c1.bin", false, "application/octet-stream", 6L, 10L, parentLocation = other)
        val otherC2 = BrowserEntry(BrowserLocation("c2.bin", path = "/root/other/c2.bin"), "c2.bin", false, "application/octet-stream", 6L, 20L, parentLocation = other)
        val sub2D1 = BrowserEntry(BrowserLocation("d1.bin", path = "/root/sub2/d1.bin"), "d1.bin", false, "application/octet-stream", 7L, 10L, parentLocation = sub2)
        val sub2D2 = BrowserEntry(BrowserLocation("d2.bin", path = "/root/sub2/d2.bin"), "d2.bin", false, "application/octet-stream", 7L, 20L, parentLocation = sub2)

        val tree = mapOf(
            root.key to listOf(
                BrowserEntry(sub, "sub", true, "vnd.android.document/directory", null, null, parentLocation = root),
                BrowserEntry(sub2, "sub2", true, "vnd.android.document/directory", null, null, parentLocation = root),
                BrowserEntry(keep, "keep", true, "vnd.android.document/directory", null, null, parentLocation = root),
                BrowserEntry(other, "other", true, "vnd.android.document/directory", null, null, parentLocation = root)
            ),
            sub.key to listOf(subA, subB1, subB2),
            sub2.key to listOf(sub2D1, sub2D2),
            keep.key to listOf(keepA),
            other.key to listOf(otherC1, otherC2)
        )
        val payloads = mapOf(
            subA.location.key to "aaaa".toByteArray(),
            keepA.location.key to "aaaa".toByteArray(),
            subB1.location.key to "bbbbb".toByteArray(),
            subB2.location.key to "bbbbb".toByteArray(),
            otherC1.location.key to "cccccc".toByteArray(),
            otherC2.location.key to "cccccc".toByteArray(),
            sub2D1.location.key to "ddddddd".toByteArray(),
            sub2D2.location.key to "ddddddd".toByteArray()
        )
        val engine = FileStorageAnalyzerEngine(
            permissionKey = { "perm-v1" },
            checkRead = {},
            listDirectory = { loc -> tree[loc.key].orEmpty() },
            openStream = { loc -> ByteArrayInputStream(payloads.getValue(loc.key)) },
            ioDispatcher = dispatcher,
            scanCache = LinkedHashMap(),
            duplicateCache = LinkedHashMap()
        )

        assertEquals(4, engine.findDuplicateFiles(root, force = true).size)
        assertEquals(1, engine.findDuplicateFiles(sub, force = true).size)

        engine.applyDeleted(BrowserEntry(sub, "sub", true, "vnd.android.document/directory", null, null, parentLocation = root))
        assertNull("Deleted directory's own duplicate cache must be evicted", engine.cachedDuplicates(sub))
        val remaining = engine.cachedDuplicates(root)!!
        assertEquals(2, remaining.size)
        val remainingPaths = remaining.flatMap { g -> g.entries.map { it.location.key } }.toSet()
        assertFalse(remainingPaths.any { it.startsWith("/root/sub/") })
        assertTrue(otherC1.location.key in remainingPaths)
        assertTrue(sub2D1.location.key in remainingPaths)

        // SAF directory deletion (opaque documentId) must clear duplicateCache rather than leaving ghost entries.
        val safRoot = BrowserLocation("saf", rootUri = "content://tree/root", documentId = "doc-root")
        val safSub = BrowserLocation("safSub", rootUri = "content://tree/root", documentId = "opaque-sub")
        val safF1 = BrowserEntry(BrowserLocation("x1", rootUri = "content://tree/root", documentId = "opaque-1"), "x1", false, "text/plain", 3L, 1L, parentLocation = safSub)
        val safF2 = BrowserEntry(BrowserLocation("x2", rootUri = "content://tree/root", documentId = "opaque-2"), "x2", false, "text/plain", 3L, 2L, parentLocation = safRoot)
        val safEngine = FileStorageAnalyzerEngine(
            permissionKey = { "perm-saf" },
            checkRead = {},
            listDirectory = { loc ->
                when (loc.key) {
                    safRoot.key -> listOf(
                        BrowserEntry(safSub, "safSub", true, "vnd.android.document/directory", null, null, parentLocation = safRoot),
                        safF2
                    )
                    safSub.key -> listOf(safF1)
                    else -> emptyList()
                }
            },
            openStream = { ByteArrayInputStream("xyz".toByteArray()) },
            ioDispatcher = dispatcher,
            scanCache = LinkedHashMap(),
            duplicateCache = LinkedHashMap()
        )
        assertEquals(1, safEngine.findDuplicateFiles(safRoot, force = true).size)
        safEngine.applyDeleted(BrowserEntry(safSub, "safSub", true, "vnd.android.document/directory", null, null, parentLocation = safRoot))
        assertNull("SAF directory deletion must invalidate duplicateCache", safEngine.cachedDuplicates(safRoot))

        // Permission change before duplicateCache write must reject caching.
        var perm = "perm-1"
        val permEngine = FileStorageAnalyzerEngine(
            permissionKey = { perm },
            checkRead = {},
            listDirectory = {
                perm = "perm-2"
                emptyList()
            },
            openStream = { ByteArrayInputStream(ByteArray(0)) },
            ioDispatcher = dispatcher,
            scanCache = LinkedHashMap(),
            duplicateCache = LinkedHashMap()
        )
        try {
            permEngine.findDuplicateFiles(root, force = true)
            fail("Expected permission change failure before writing duplicateCache")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("权限发生变化"))
        }
        assertNull(permEngine.cachedDuplicates(root))

        // Root list failure in findDuplicateFiles must preserve original IOException cause.
        val rootFailure = IOException("storage-unmounted")
        val failingEngine = FileStorageAnalyzerEngine(
            permissionKey = { "perm-1" },
            checkRead = {},
            listDirectory = { throw rootFailure },
            openStream = { ByteArrayInputStream(ByteArray(0)) },
            ioDispatcher = dispatcher,
            scanCache = LinkedHashMap(),
            duplicateCache = LinkedHashMap()
        )
        try {
            failingEngine.findDuplicateFiles(root, force = true)
            fail("Expected root list failure")
        } catch (expected: IllegalStateException) {
            assertEquals("无法读取根目录", expected.message)
            assertTrue(
                "Root failure cause must be preserved in exception chain",
                generateSequence(expected.cause) { it.cause }.any { it === rootFailure }
            )
        }
    }

    @Test
    fun `dispatchFileAccessRequest routes via ActivityEntryRequests and debounces rapid calls`() {
        FileAccessLaunchGuard.resetForTest()
        val fake = FakeActivityRequests(launchResult = true)
        val ctx = OwnerContext(fake)
        var failureCount = 0

        val req = FileAccessRequest.PickFileShortcut(
            pageId = "page-1",
            componentId = "card-9",
            containerId = "folder-2",
            beforeComponentId = "before-3",
            targetGridCol = 2,
            targetGridRow = 4
        )
        assertTrue(dispatchFileAccessRequest(ctx, req, "TEST_FAIL") { failureCount++ })
        assertEquals(listOf(req), fake.fileRequests)
        assertEquals(0, failureCount)

        // Immediate repeat within 600ms debounce window is dropped without triggering failure callback.
        assertFalse(dispatchFileAccessRequest(ctx, FileAccessRequest.AuthorizeSharedFiles, "TEST_FAIL") { failureCount++ })
        assertEquals(1, fake.fileRequests.size)
        assertEquals(0, failureCount)
    }

    @Test
    fun `dispatchFileAccessRequest reports failure and logs when owner missing or launch rejected`() {
        FileAccessLaunchGuard.resetForTest()
        val beforeLogs = AppRuntimeLogStore.entries.value.size
        var missingFailures = 0
        assertFalse(
            dispatchFileAccessRequest(
                PlainContext(),
                FileAccessRequest.AddDirectory(returnToSettings = false, writable = true, replaceUri = "content://tree/1"),
                "TEST_OWNER_MISSING"
            ) { missingFailures++ }
        )
        assertEquals(1, missingFailures)
        assertTrue(
            AppRuntimeLogStore.entries.value.drop(beforeLogs)
                .any { it.category == RuntimeLogCategory.FILE && it.code == "TEST_OWNER_MISSING" }
        )

        FileAccessLaunchGuard.resetForTest()
        val rejecting = FakeActivityRequests(launchResult = false)
        var rejectFailures = 0
        assertFalse(
            dispatchFileAccessRequest(
                OwnerContext(rejecting),
                FileAccessRequest.PickBackupPageFile,
                "TEST_LAUNCH_REJECTED"
            ) { rejectFailures++ }
        )
        assertEquals(1, rejectFailures)
        assertEquals(listOf(FileAccessRequest.PickBackupPageFile), rejecting.fileRequests)
    }

    @Test
    fun `duplicate detector prefix pre-filter skips full reads for large mismatched same-size files`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val root = BrowserLocation("root", path = "/virtual")
        val size = 128 * 1024 // > 64 KB threshold
        val bytesA = ByteArray(size) { 0x11 }.also { it[0] = 0x01 }
        val bytesB = ByteArray(size) { 0x11 }.also { it[0] = 0x02 }
        val bytesC1 = ByteArray(size) { 0x55 }
        val bytesC2 = ByteArray(size) { 0x55 }
        val zeroBytes = ByteArray(0)

        val entries = listOf(
            BrowserEntry(BrowserLocation("a.bin", path = "/virtual/a.bin"), "a.bin", false, "application/octet-stream", size.toLong(), 1000L, parentLocation = root),
            BrowserEntry(BrowserLocation("b.bin", path = "/virtual/b.bin"), "b.bin", false, "application/octet-stream", size.toLong(), 2000L, parentLocation = root),
            BrowserEntry(BrowserLocation("c.bin", path = "/virtual/c.bin"), "c.bin", false, "application/octet-stream", size.toLong(), 1500L, parentLocation = root),
            BrowserEntry(BrowserLocation("c_copy.bin", path = "/virtual/c_copy.bin"), "c_copy.bin", false, "application/octet-stream", size.toLong(), 2500L, parentLocation = root),
            BrowserEntry(BrowserLocation("empty1.txt", path = "/virtual/empty1.txt"), "empty1.txt", false, "text/plain", 0L, 1000L, parentLocation = root),
            BrowserEntry(BrowserLocation("empty2.txt", path = "/virtual/empty2.txt"), "empty2.txt", false, "text/plain", 0L, 2000L, parentLocation = root)
        )
        val payload = mapOf(
            "/virtual/a.bin" to bytesA,
            "/virtual/b.bin" to bytesB,
            "/virtual/c.bin" to bytesC1,
            "/virtual/c_copy.bin" to bytesC2,
            "/virtual/empty1.txt" to zeroBytes,
            "/virtual/empty2.txt" to zeroBytes
        )
        val bytesReadByPath = mutableMapOf<String, AtomicLong>()
        val engine = FileStorageAnalyzerEngine(
            permissionKey = { "perm-v1" },
            checkRead = {},
            listDirectory = { loc -> if (loc.key == root.key) entries else emptyList() },
            openStream = { loc ->
                val counter = bytesReadByPath.getOrPut(loc.path!!) { AtomicLong(0L) }
                val raw = payload.getValue(loc.path!!)
                object : FilterInputStream(ByteArrayInputStream(raw)) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        val n = super.read(b, off, len)
                        if (n > 0) counter.addAndGet(n.toLong())
                        return n
                    }
                }
            },
            ioDispatcher = dispatcher,
            scanCache = LinkedHashMap(),
            duplicateCache = LinkedHashMap()
        )

        val groups = engine.findDuplicateFiles(root, force = true)
        assertEquals(1, groups.size)
        val dupGroup = groups.single()
        assertEquals(size.toLong(), dupGroup.sizeBytes)
        assertEquals(listOf("c.bin", "c_copy.bin"), dupGroup.entries.map { it.name })
        // Mismatched a.bin & b.bin should only read their 4 KB prefix, never the full 128 KB payload!
        assertEquals(FileStorageAnalyzerEngine.QUICK_PREFIX_BYTES.toLong(), bytesReadByPath["/virtual/a.bin"]?.get())
        assertEquals(FileStorageAnalyzerEngine.QUICK_PREFIX_BYTES.toLong(), bytesReadByPath["/virtual/b.bin"]?.get())
        // Zero-byte files must never be opened or grouped as duplicates.
        assertFalse("/virtual/empty1.txt" in bytesReadByPath)
    }

    @Test
    fun `DuplicateDeleteGuard propagates CancellationException instead of swallowing it`() = runTest {
        val target = BrowserEntry(BrowserLocation("a.txt", path = "/v/a.txt"), "a.txt", false, "text/plain", 4L, 1L)
        val peer = BrowserEntry(BrowserLocation("b.txt", path = "/v/b.txt"), "b.txt", false, "text/plain", 4L, 2L)
        val content = "abcd".toByteArray()
        val expectedSha = DuplicateDeleteGuard.computeBoundedSha256(ByteArrayInputStream(content), 1024)!!.second

        // Target openStream throws CancellationException -> MUST rethrow!
        try {
            DuplicateDeleteGuard.verifyDuplicateHasIdenticalSurvivor(
                target = target,
                survivingPeers = listOf(peer),
                expectedSha256 = expectedSha,
                expectedSize = 4L
            ) { throw CancellationException("cancelled-on-target") }
            fail("Expected CancellationException to propagate")
        } catch (expected: CancellationException) {
            assertEquals("cancelled-on-target", expected.message)
        }

        // Peer openStream throws CancellationException -> MUST rethrow!
        try {
            DuplicateDeleteGuard.verifyDuplicateHasIdenticalSurvivor(
                target = target,
                survivingPeers = listOf(peer),
                expectedSha256 = expectedSha,
                expectedSize = 4L
            ) { loc ->
                if (loc.key == target.location.key) ByteArrayInputStream(content)
                else throw CancellationException("cancelled-on-peer")
            }
            fail("Expected CancellationException to propagate on peer")
        } catch (expected: CancellationException) {
            assertEquals("cancelled-on-peer", expected.message)
        }

        // Regular IOException on peer still gracefully returns ChangedNeedsManualConfirm.
        val ioResult = DuplicateDeleteGuard.verifyDuplicateHasIdenticalSurvivor(
            target = target,
            survivingPeers = listOf(peer),
            expectedSha256 = expectedSha,
            expectedSize = 4L
        ) { loc ->
            if (loc.key == target.location.key) ByteArrayInputStream(content)
            else throw IOException("permission revoked")
        }
        assertTrue(ioResult is DuplicateDeleteCheckResult.ChangedNeedsManualConfirm)
    }

    @Test
    fun `computeStreamChecksumsSuspend emits incremental progress and enforces size bound`() = runTest {
        val payload = ByteArray(256 * 1024) { (it % 251).toByte() }
        val progressSteps = mutableListOf<Long>()
        val checksums = computeStreamChecksumsSuspend(
            stream = ByteArrayInputStream(payload),
            maxBytes = 512 * 1024L,
            progressStepBytes = 64 * 1024L,
            onProgress = { progressSteps += it }
        )
        assertEquals(payload.size.toLong(), checksums.byteCount)
        assertTrue("Expected multiple progress callbacks, got $progressSteps", progressSteps.size >= 4)
        assertEquals(payload.size.toLong(), progressSteps.last())

        try {
            computeStreamChecksumsSuspend(
                stream = ByteArrayInputStream(payload),
                maxBytes = 100 * 1024L
            )
            fail("Expected size limit exception")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("上限"))
        }
    }

    @Test
    fun `FileStorageAnalyzerEngine scan handles nested dirs, blocked subdirs, empty dirs, and in-place mutation`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val root = BrowserLocation("root", path = "/root")
        val sub = BrowserLocation("sub", path = "/root/sub")
        val emptyDir = BrowserLocation("empty", path = "/root/empty")
        val blockedDir = BrowserLocation("data", path = "/root/Android/data")
        val bigApk = BrowserEntry(BrowserLocation("app.apk", path = "/root/sub/app.apk"), "app.apk", false, "application/vnd.android.package-archive", 12L * 1024 * 1024, 100L)
        val doc = BrowserEntry(BrowserLocation("readme.md", path = "/root/readme.md"), "readme.md", false, "text/markdown", 2048L, 200L)

        val tree = mapOf(
            root.key to listOf(
                BrowserEntry(sub, "sub", true, "vnd.android.document/directory", null, null),
                BrowserEntry(emptyDir, "empty", true, "vnd.android.document/directory", null, null),
                BrowserEntry(blockedDir, "data", true, "vnd.android.document/directory", null, null, blockedReason = "受保护"),
                doc
            ),
            sub.key to listOf(bigApk),
            emptyDir.key to emptyList()
        )
        val scanCache = LinkedHashMap<String, FileStorageAnalyzerEngine.ScanCacheEntry>()
        val engine = FileStorageAnalyzerEngine(
            permissionKey = { "perm-ok" },
            checkRead = {},
            listDirectory = { loc -> tree[loc.key].orEmpty() },
            openStream = { ByteArrayInputStream(ByteArray(0)) },
            ioDispatcher = dispatcher,
            scanCache = scanCache,
            duplicateCache = LinkedHashMap()
        )

        val scan = engine.scan(root, force = true) {}
        assertEquals(2L, scan.files)
        assertEquals(1L, scan.inaccessibleDirectories)
        assertEquals(listOf(emptyDir), scan.emptyDirectories)
        assertEquals(listOf(bigApk.location.key), scan.largeFiles.map { it.location.key })
        assertEquals(listOf(bigApk.location.key), scan.apkFiles.map { it.location.key })

        engine.applyDeleted(bigApk.copy(parentLocation = sub))
        val afterDel = engine.cachedScan(root)!!
        assertEquals(1L, afterDel.files)
        assertTrue(afterDel.largeFiles.isEmpty())
        assertTrue(afterDel.apkFiles.isEmpty())

        engine.applyEmptyDirectoryDeleted(emptyDir)
        assertTrue(engine.cachedScan(root)!!.emptyDirectories.isEmpty())
    }

    @Test
    fun `readBoundedStreamBytes and FilePreviewFormats defend dirty inputs, Zip-Slip, XXE, and encodings`() {
        assertArrayEquals(ByteArray(0), readBoundedStreamBytes(ByteArrayInputStream(ByteArray(0)), 16, "too big"))
        val exact = byteArrayOf(1, 2, 3, 4)
        assertArrayEquals(exact, readBoundedStreamBytes(ByteArrayInputStream(exact), 4, "too big"))
        try {
            readBoundedStreamBytes(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5)), 4, "OVER_4B")
            fail("Expected bound violation")
        } catch (expected: IllegalArgumentException) {
            assertEquals("OVER_4B", expected.message)
        }

        // Text decoding edge cases
        assertEquals("" to "UTF-8", FilePreviewFormats.decodeText(ByteArray(0), truncated = false))
        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 'A'.code.toByte(), 0x00)
        assertEquals("A" to "UTF-16LE", FilePreviewFormats.decodeText(utf16Le, truncated = false))
        val gbkBytes = "中文测试".toByteArray(Charset.forName("GB18030"))
        assertEquals("中文测试" to "GB18030 / GBK", FilePreviewFormats.decodeText(gbkBytes, truncated = false))
        try {
            FilePreviewFormats.decodeText(byteArrayOf(0x41, 0x00, 0x42), truncated = false)
            fail("Expected binary NUL rejection")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("二进制"))
        }

        // Zip-Slip & XXE defenses
        assertTrue(FilePreviewFormats.isUnsafeArchivePath("../escape.txt"))
        assertTrue(FilePreviewFormats.isUnsafeArchivePath("dir/../../escape.txt"))
        assertTrue(FilePreviewFormats.isUnsafeArchivePath("/etc/passwd"))
        assertTrue(FilePreviewFormats.isUnsafeArchivePath("C:\\Windows\\win.ini"))
        assertTrue(FilePreviewFormats.isUnsafeArchivePath("bad\u0000name.txt"))
        assertFalse(FilePreviewFormats.isUnsafeArchivePath("safe/sub/file.txt"))

        val zipSlipFile = tempFolder.newFile("slip.zip")
        ZipOutputStream(FileOutputStream(zipSlipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("../evil.sh"))
            zos.write("echo hi".toByteArray())
            zos.closeEntry()
        }
        val zipSummary = FilePreviewFormats.summary(zipSlipFile, "zip")
        assertTrue(zipSummary.contains("安全警告"))
        assertTrue(zipSummary.contains("路径穿越风险"))

        val xxeDocx = tempFolder.newFile("xxe.docx")
        ZipOutputStream(FileOutputStream(xxeDocx)).use { zos ->
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write("<?xml version=\"1.0\"?><!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><doc/>".toByteArray())
            zos.closeEntry()
        }
        try {
            FilePreviewFormats.summary(xxeDocx, "docx")
            fail("Expected DTD/XXE rejection")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("DTD"))
        }
    }

    @Test
    fun `FilePreviewLoader PDF render dimensions guard rejects zero or negative and bounds huge pages`() {
        try {
            FilePreviewLoader.computePdfRenderDimensions(0, 800)
            fail("Expected rejection for zero page width")
        } catch (_: IllegalStateException) {
            // expected
        }
        try {
            FilePreviewLoader.computePdfRenderDimensions(600, -10)
            fail("Expected rejection for negative page height")
        } catch (_: IllegalStateException) {
            // expected
        }
        val (w, h) = FilePreviewLoader.computePdfRenderDimensions(10_000, 10_000)
        assertTrue(w in 1..1600 && h in 1..1600)
        assertTrue(w.toLong() * h.toLong() <= 2_100_000L)
    }

    @Test
    fun `FileSymlinkDeleteHelper blocks Android data and obb deletion`() {
        val sharedRoot = tempFolder.newFolder("shared-protected")
        val androidData = File(sharedRoot, "Android/data/com.other").apply { mkdirs() }
        val androidObb = File(sharedRoot, "Android/obb/com.other").apply { mkdirs() }

        try {
            FileSymlinkDeleteHelper.resolveCheckedLocalDeleteTarget(sharedRoot, androidData.path)
            fail("Expected Android/data rejection")
        } catch (_: IllegalStateException) {
            // expected
        }
        try {
            FileSymlinkDeleteHelper.resolveCheckedLocalDeleteTarget(sharedRoot, androidObb.path)
            fail("Expected Android/obb rejection")
        } catch (_: IllegalStateException) {
            // expected
        }
    }

    @Test
    fun `FileSymlinkDeleteHelper never follows symlink outside root`() {
        val sharedRoot = tempFolder.newFolder("shared-symlink")
        val outsideDir = tempFolder.newFolder("outside")
        val outsideSecret = File(outsideDir, "secret.txt").apply { writeText("DO_NOT_DELETE") }

        val linkPath = File(sharedRoot, "escape-link").toPath()
        val createdLink = try {
            Files.createSymbolicLink(linkPath, outsideDir.toPath())
            true
        } catch (_: Exception) {
            false
        }
        assumeTrue("Host OS does not permit creating symbolic links without elevated privileges", createdLink)

        FileSymlinkDeleteHelper.deleteLocalPathWithoutFollowingSymlinks(sharedRoot, linkPath.toFile())
        assertFalse(Files.exists(linkPath))
        assertTrue("Outside target must never be deleted via symlink!", outsideSecret.exists())
        assertEquals("DO_NOT_DELETE", outsideSecret.readText())
    }

    @Test
    fun `FileWorkspacePathPolicy rejects traversal and control chars while allowing special names`() {
        val root = BrowserLocation("shared", path = "/storage/emulated/0")
        val sub = BrowserLocation("Docs", path = "/storage/emulated/0/Docs")
        for (bad in listOf("", "   ", "bad\u0000name", "line\nbreak", "cr\rname", "../../etc")) {
            try {
                FileWorkspacePathPolicy.plan(bad, listOf(root, sub))
                fail("Expected IllegalArgumentException for '$bad'")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
        val ok = FileWorkspacePathPolicy.plan("项目 (2026) #1/笔记.md", listOf(root, sub))
        assertEquals(listOf("项目 (2026) #1", "笔记.md"), ok.segments)
    }

    @Test
    fun `FileBrowserDirectoryState propagates CancellationException thrown during cache invalidation`() = runTest {
        val state = FileBrowserDirectoryState()
        val loc = BrowserLocation("dir", path = "/storage/emulated/0/dir")
        try {
            state.load(
                current = loc,
                cached = { throw IOException("boom") },
                fresh = { false },
                list = { emptyList() },
                invalidateCache = { throw CancellationException("cancel-in-invalidate") },
                filterCached = { it }
            )
            fail("Expected CancellationException to propagate out of invalidateCache")
        } catch (expected: CancellationException) {
            assertEquals("cancel-in-invalidate", expected.message)
        }
    }

    @Test
    fun `MediaPreviewPolicy and imagePanLimit handle collapse, unknown video duration, and non-finite inputs`() {
        assertFalse(MediaPreviewPolicy.shouldAutoStartPreparedAudio(windowContentVisible = false))
        assertTrue(MediaPreviewPolicy.shouldAutoStartPreparedAudio(windowContentVisible = true))

        // Unknown/zero duration must NOT jump backward to 0 on +10s seek!
        assertEquals(25_000, MediaPreviewPolicy.computeVideoSeekTargetMs(15_000, durationMs = 0, deltaMs = 10_000))
        assertEquals(25_000, MediaPreviewPolicy.computeVideoSeekTargetMs(15_000, durationMs = -1, deltaMs = 10_000))
        assertEquals(0, MediaPreviewPolicy.computeVideoSeekTargetMs(5_000, durationMs = 60_000, deltaMs = -10_000))
        assertEquals(60_000, MediaPreviewPolicy.computeVideoSeekTargetMs(55_000, durationMs = 60_000, deltaMs = 10_000))
        assertEquals(0, MediaPreviewPolicy.sanitizeAudioPositionMs(-50, 1000))
        assertEquals(1000, MediaPreviewPolicy.sanitizeAudioPositionMs(2000, 1000))
        assertEquals("0:00", MediaPreviewPolicy.formatMediaTime(-100))
        assertEquals("1:05", MediaPreviewPolicy.formatMediaTime(65_000))

        // Non-finite scales and zero dimensions produce finite, non-negative pan limits.
        assertEquals(Offset.Zero, imagePanLimit(0, 500, 400, 300, 2f))
        assertEquals(Offset.Zero, imagePanLimit(500, 500, 400, 300, Float.NaN))
        assertEquals(Offset.Zero, imagePanLimit(500, 500, 400, 300, Float.POSITIVE_INFINITY))
        val zoomed = imagePanLimit(400, 400, 400, 400, 2f)
        assertEquals(200f, zoomed.x, 0.01f)
        assertEquals(200f, zoomed.y, 0.01f)
    }

    @Test
    fun `FileStorageAnalyzerEngine applyDeleted evicts scanCache for deleted directory and skips SAF Android data subpaths`() {
        val scanCache = LinkedHashMap<String, FileStorageAnalyzerEngine.ScanCacheEntry>()
        val dupCache = LinkedHashMap<String, FileStorageAnalyzerEngine.DuplicateCacheEntry>()
        val engine = FileStorageAnalyzerEngine(
            permissionKey = { "perm-1" },
            checkRead = {},
            listDirectory = { emptyList() },
            openStream = { error("unused") },
            scanCache = scanCache,
            duplicateCache = dupCache
        )
        val rootLoc = BrowserLocation("root", path = "/storage/emulated/0")
        val targetDirLoc = BrowserLocation("sub", path = "/storage/emulated/0/Work")
        val childDirLoc = BrowserLocation("nested", path = "/storage/emulated/0/Work/Nested")
        val siblingDirLoc = BrowserLocation("other", path = "/storage/emulated/0/Other")
        val dummyScan = FileScanResult(
            groups = emptyMap(),
            directories = 1L,
            completedAt = 100L
        )
        scanCache[rootLoc.key] = FileStorageAnalyzerEngine.ScanCacheEntry("perm-1", dummyScan)
        scanCache[targetDirLoc.key] = FileStorageAnalyzerEngine.ScanCacheEntry("perm-1", dummyScan)
        scanCache[childDirLoc.key] = FileStorageAnalyzerEngine.ScanCacheEntry("perm-1", dummyScan)
        scanCache[siblingDirLoc.key] = FileStorageAnalyzerEngine.ScanCacheEntry("perm-1", dummyScan)

        val deletedDirEntry = BrowserEntry(
            location = targetDirLoc,
            name = "Work",
            isDirectory = true,
            mimeType = "",
            size = null,
            modified = 10L,
            parentLocation = rootLoc
        )
        engine.applyDeleted(deletedDirEntry)

        assertFalse("Deleted directory scanCache key must be evicted", scanCache.containsKey(targetDirLoc.key))
        assertFalse("Descendant directory scanCache key must be evicted", scanCache.containsKey(childDirLoc.key))
        assertTrue("Sibling scanCache key must be preserved", scanCache.containsKey(siblingDirLoc.key))
        assertTrue("Parent scanCache key remains updated", scanCache.containsKey(rootLoc.key))

        // SAF Android/data & Android/obb subpaths with leading ':' must be skipped as duplicate candidates.
        val safAndroidDataChild = BrowserEntry(
            location = BrowserLocation("x.png", rootUri = "content://tree/primary", documentId = "primary:Android/data/com.foo/files/x.png"),
            name = "x.png",
            isDirectory = false,
            mimeType = "image/png",
            size = 1024L,
            modified = 10L
        )
        val safAndroidObbChild = BrowserEntry(
            location = BrowserLocation("patch.obb", rootUri = "content://tree/sd", documentId = "1234-5678:Android/obb/com.bar/patch.obb"),
            name = "patch.obb",
            isDirectory = false,
            mimeType = "application/octet-stream",
            size = 1024L,
            modified = 10L
        )
        val normalSafFile = BrowserEntry(
            location = BrowserLocation("photo.jpg", rootUri = "content://tree/primary", documentId = "primary:DCIM/Camera/photo.jpg"),
            name = "photo.jpg",
            isDirectory = false,
            mimeType = "image/jpeg",
            size = 1024L,
            modified = 10L
        )
        assertTrue(FileStorageAnalyzerEngine.shouldSkipDuplicateCandidate(safAndroidDataChild))
        assertTrue(FileStorageAnalyzerEngine.shouldSkipDuplicateCandidate(safAndroidObbChild))
        assertFalse(FileStorageAnalyzerEngine.shouldSkipDuplicateCandidate(normalSafFile))

        // Exact segment boundary: Android/data_backup, Android/dataset, Android/obb_archive, and MyAndroid/data must NOT be skipped.
        val legitimateLookalikes = listOf(
            BrowserLocation("a.txt", path = "/storage/emulated/0/Android/data_backup/a.txt"),
            BrowserLocation("b.csv", path = "/storage/emulated/0/Android/dataset/b.csv"),
            BrowserLocation("c.bin", path = "/storage/emulated/0/Android/obb_archive/c.bin"),
            BrowserLocation("d.txt", path = "/storage/emulated/0/MyAndroid/data/d.txt"),
            BrowserLocation("e.txt", rootUri = "content://tree/primary", documentId = "primary:Android/data_backup/e.txt"),
            BrowserLocation("f.csv", rootUri = "content://tree/primary", documentId = "primary:Android/dataset/f.csv")
        )
        for (loc in legitimateLookalikes) {
            val entry = BrowserEntry(loc, loc.title, false, "application/octet-stream", 1024L, 10L)
            assertFalse("Must not skip legitimate path ${loc.path ?: loc.documentId}", FileStorageAnalyzerEngine.shouldSkipDuplicateCandidate(entry))
        }

        // Exact protected directories (with or without trailing slash/children) must still be skipped.
        val protectedPaths = listOf(
            BrowserLocation("data", path = "/storage/emulated/0/Android/data"),
            BrowserLocation("obb", path = "/storage/emulated/0/Android/obb/"),
            BrowserLocation("child", path = "/storage/emulated/0/Android/data/com.app/cache.bin"),
            BrowserLocation("safData", rootUri = "content://tree/primary", documentId = "primary:Android/data")
        )
        for (loc in protectedPaths) {
            val entry = BrowserEntry(loc, loc.title, false, "application/octet-stream", 1024L, 10L)
            assertTrue("Must skip protected path ${loc.path ?: loc.documentId}", FileStorageAnalyzerEngine.shouldSkipDuplicateCandidate(entry))
        }

        // Root path "/" boundary: descendants under "/" must match while non-POSIX keys do not.
        assertTrue(FileStorageAnalyzerEngine.isSameOrDescendantKey("/", "/"))
        assertTrue(FileStorageAnalyzerEngine.isSameOrDescendantKey("/storage/emulated/0", "/"))
        assertTrue(FileStorageAnalyzerEngine.isSameOrDescendantKey("/storage/emulated/0/Work/", "/"))
        assertFalse(FileStorageAnalyzerEngine.isSameOrDescendantKey("content://tree/primary|doc", "/"))
        assertFalse(FileStorageAnalyzerEngine.isSameOrDescendantKey("", "/"))
        assertFalse(FileStorageAnalyzerEngine.isSameOrDescendantKey("/storage/emulated/0/Work2", "/storage/emulated/0/Work"))

        // applyDeleted on root "/" evicts descendant local scanCache/duplicateCache entries without touching SAF keys.
        val posixRootLoc = BrowserLocation("root", path = "/")
        val safRootLoc = BrowserLocation("saf", rootUri = "content://tree/primary", documentId = "primary:")
        scanCache.clear()
        dupCache.clear()
        scanCache[posixRootLoc.key] = FileStorageAnalyzerEngine.ScanCacheEntry("perm-1", dummyScan)
        scanCache[rootLoc.key] = FileStorageAnalyzerEngine.ScanCacheEntry("perm-1", dummyScan)
        scanCache[safRootLoc.key] = FileStorageAnalyzerEngine.ScanCacheEntry("perm-1", dummyScan)
        dupCache[rootLoc.key] = FileStorageAnalyzerEngine.DuplicateCacheEntry(
            "perm-1",
            com.example.globalminusone.system.file.DuplicateScanResult(emptyList())
        )
        engine.applyDeleted(
            BrowserEntry(
                location = posixRootLoc,
                name = "/",
                isDirectory = true,
                mimeType = "",
                size = null,
                modified = 10L
            )
        )
        assertFalse("Root '/' key itself must be evicted", scanCache.containsKey(posixRootLoc.key))
        assertFalse("Descendant '/storage/emulated/0' must be evicted when '/' is deleted", scanCache.containsKey(rootLoc.key))
        assertFalse("Descendant duplicateCache entry must be evicted when '/' is deleted", dupCache.containsKey(rootLoc.key))
        assertTrue("Unrelated SAF cache key must remain untouched", scanCache.containsKey(safRootLoc.key))
    }

    @Test
    fun `FileTextEditService saveText invokes onMutated in finally even when write throws`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val ctx = FilesDirContext(tempFolder.root)
        val resolver = object : ContentResolver(ctx) {}
        val workDir = tempFolder.newFolder("save-text-finally")
        val targetFile = File(workDir, "note.txt").apply { writeText("before") }
        val loc = BrowserLocation("note.txt", path = targetFile.absolutePath)
        val entry = BrowserEntry(loc, "note.txt", false, "text/plain", targetFile.length(), targetFile.lastModified())
        val mutatedCount = AtomicInteger(0)

        val service = FileTextEditService(
            appContext = ctx,
            resolver = resolver,
            canWrite = { true },
            checkedLocalFile = { throw IOException("simulated disk failure") },
            resolveUri = { _, _ -> error("unused") },
            openInput = { targetFile.inputStream() },
            openOutput = { error("unused") },
            createNode = { _, _, _ -> error("unused") },
            deleteCreated = {},
            onMutated = { _, _ -> mutatedCount.incrementAndGet() },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher
        )
        val opened = service.readText(entry)
        try {
            service.saveText(entry, opened.fingerprint, "after")
            fail("Expected IOException")
        } catch (e: IOException) {
            assertEquals("simulated disk failure", e.message)
        }
        assertEquals("onMutated must run in finally on failed saveText", 1, mutatedCount.get())
    }

    @Test
    fun `truncated empty duplicate scan shows truncation banner without clean claim and rescan clears flags`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val root = BrowserLocation("dups-root", path = "/storage/emulated/0/dups-empty-trunc")
        // 51 distinct-size buckets of 2 files each with distinct bytes: exceeds 50-bucket cap while yielding 0 duplicate groups.
        val entries = ArrayList<BrowserEntry>(102)
        val contentByKey = HashMap<String, ByteArray>(102)
        for (bucket in 1..51) {
            val size = (bucket * 16).toLong()
            for (copy in 0..1) {
                val loc = BrowserLocation("b${bucket}_$copy.bin", path = "/storage/emulated/0/dups-empty-trunc/b${bucket}_$copy.bin")
                entries += BrowserEntry(loc, loc.title, false, "application/octet-stream", size, bucket.toLong())
                contentByKey[loc.key] = ByteArray(size.toInt()) { idx -> ((bucket * 3 + copy * 17 + idx) and 0xFF).toByte() }
            }
        }
        val engine = FileStorageAnalyzerEngine(
            permissionKey = { "perm-trunc" },
            checkRead = {},
            listDirectory = { if (it.key == root.key) entries else emptyList() },
            openStream = { loc -> java.io.ByteArrayInputStream(checkNotNull(contentByKey[loc.key])) },
            scanCache = linkedMapOf(),
            duplicateCache = linkedMapOf(),
            ioDispatcher = dispatcher
        )
        val scan = engine.findDuplicateFilesDetailed(root, force = true)
        assertTrue("51 size buckets must mark scan truncated=true", scan.truncated)
        assertTrue("Non-matching pairs must produce empty duplicate groups", scan.groups.isEmpty())
        assertTrue("Truncation reasons must explain bucket cap", scan.truncationReasons.isNotEmpty())

        val analyzer = com.example.globalminusone.ui.panel.file.FileManagementAnalyzerState()
        val inspector = com.example.globalminusone.ui.panel.file.FileInspectorState()
        analyzer.publishDuplicateScan(scan)
        assertTrue(analyzer.duplicateTruncated.value)
        assertEquals(scan.truncationReasons, analyzer.duplicateTruncationReasons.value)

        val truncEmptyUi = com.example.globalminusone.ui.panel.file.resolveDuplicateEmptyPresentation(
            truncated = analyzer.duplicateTruncated.value,
            reasons = analyzer.duplicateTruncationReasons.value
        )
        assertTrue("Truncated empty state must render truncation banner", truncEmptyUi.showTruncationBanner)
        assertTrue(truncEmptyUi.truncationSummary.orEmpty().contains("结果已截断"))
        assertTrue(truncEmptyUi.truncationSummary.orEmpty().contains("50"))
        assertFalse(
            "Truncated empty state must NEVER claim directory is clean",
            truncEmptyUi.emptyCardText.contains("很干净")
        )

        val cleanEmptyUi = com.example.globalminusone.ui.panel.file.resolveDuplicateEmptyPresentation(
            truncated = false,
            reasons = emptyList()
        )
        assertFalse(cleanEmptyUi.showTruncationBanner)
        assertNull(cleanEmptyUi.truncationSummary)
        assertTrue(cleanEmptyUi.emptyCardText.contains("很干净"))

        // Rescan must clear duplicateGroups AND duplicateTruncated / duplicateTruncationReasons together.
        inspector.open(entries.first())
        com.example.globalminusone.ui.panel.file.resetAnalyzerStateForRescan(analyzer, inspector)
        assertNull(analyzer.duplicateGroups.value)
        assertFalse("onRescan must reset duplicateTruncated to false", analyzer.duplicateTruncated.value)
        assertTrue("onRescan must clear duplicateTruncationReasons", analyzer.duplicateTruncationReasons.value.isEmpty())
        assertNull(inspector.entry.value)
    }
}
