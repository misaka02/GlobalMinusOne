package com.example.globalminusone.data

import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.CrashSnapshot
import com.example.globalminusone.data.diagnostics.ProcessExitSnapshot
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.diagnostics.RuntimeLogEntry
import com.example.globalminusone.data.diagnostics.RuntimeLogLevel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * Behavioral regression tests for hardened [AppRuntimeLogStore] diagnostics:
 * - Dual clear epochs prevent cleared logs/crashes from resurrecting on delayed disk replay;
 * - Oversized corrupt files are strictly bounded without OOM;
 * - Crash snapshots write atomically without leaving `.tmp` files;
 * - Report export enforces second-pass redaction on legacy unredacted disk records.
 */
class AppRuntimeLogHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val rawJson = Json { encodeDefaults = true }

    @Test
    fun clearEpochAndCrashEpoch_preventStaleReloadResurrection() = runTest {
        val dir = tempFolder.newFolder("diag_epochs")
        try {
            AppRuntimeLogStore.initDiskDirForTest(dir)
            AppRuntimeLogStore.clearLogsAndVerifyDisk()
            AppRuntimeLogStore.clearLastCrashAndVerifyDisk()

            val staleLogEpoch = AppRuntimeLogStore.currentLogClearEpochForTest()
            val staleCrashEpoch = AppRuntimeLogStore.currentCrashClearEpochForTest()

            // Prepare persisted files on disk as if they existed before the user pressed Clear.
            val recentFile = File(dir, AppRuntimeLogStore.FILE_RECENT_EVENTS)
            val persistedEntry = RuntimeLogEntry(
                id = 1L,
                timestampMs = 1_700_000_000_000L,
                level = RuntimeLogLevel.ERROR,
                category = RuntimeLogCategory.STORAGE,
                code = "OLD_ERR",
                message = "should not resurrect"
            )
            recentFile.writeText(rawJson.encodeToString(RuntimeLogEntry.serializer(), persistedEntry) + "\n")

            val crashSnapshot = CrashSnapshot(
                timestampMs = 1_700_000_000_500L,
                threadName = "main",
                summary = "IllegalStateException: stale crash",
                redactedTrace = "at com.example.App.run(App.kt:1)"
            )
            AppRuntimeLogStore.persistCrashSnapshotAtomically(dir, crashSnapshot)

            // User clears logs and crash snapshot -> epochs advance.
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
            AppRuntimeLogStore.clearLastCrash()
            AppRuntimeLogStore.flushDiskIoForTest()

            // A delayed async startup load carrying the old epochs must drop results without resurrecting state.
            AppRuntimeLogStore.loadRecentEventsFromDir(dir, expectedEpoch = staleLogEpoch)
            AppRuntimeLogStore.loadLastCrashFromDir(
                dir,
                expectedCrashEpoch = staleCrashEpoch,
                expectedLogEpoch = staleLogEpoch
            )
            assertTrue("Cleared log ring must stay empty on stale replay", AppRuntimeLogStore.entries.value.isEmpty())
            assertNull("Cleared crash snapshot must stay null on stale replay", AppRuntimeLogStore.lastCrash.value)
        } finally {
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
            AppRuntimeLogStore.clearLastCrash()
            AppRuntimeLogStore.flushDiskIoForTest()
        }
    }

    @Test
    fun oversizedFilesAreBoundedAndCrashSnapshotPersistsAtomically() = runTest {
        val dir = tempFolder.newFolder("diag_bounds")
        try {
            AppRuntimeLogStore.initDiskDirForTest(dir)
            AppRuntimeLogStore.clearLogsAndVerifyDisk()
            AppRuntimeLogStore.clearLastCrashAndVerifyDisk()

            // Oversized corrupt last_crash.json (> 64 KiB) is safely skipped without OOM or publishing garbage.
            val crashFile = File(dir, AppRuntimeLogStore.FILE_LAST_CRASH)
            crashFile.writeText("{\"summary\":\"" + "A".repeat(100_000) + "\"}")
            AppRuntimeLogStore.loadLastCrashFromDir(dir)
            assertNull(AppRuntimeLogStore.lastCrash.value)

            // Atomic persistence overwrites cleanly with zero leftover .tmp file.
            val validCrash = CrashSnapshot(
                timestampMs = 1_700_000_111_000L,
                threadName = "worker-1",
                summary = "RuntimeException: boom",
                redactedTrace = "trace"
            )
            AppRuntimeLogStore.persistCrashSnapshotAtomically(dir, validCrash)
            assertFalse(File(dir, "${AppRuntimeLogStore.FILE_LAST_CRASH}.tmp").exists())
            AppRuntimeLogStore.loadLastCrashFromDir(dir)
            AppRuntimeLogStore.flushDiskIoForTest()
            assertNotNull(AppRuntimeLogStore.lastCrash.value)
            assertEquals("worker-1", AppRuntimeLogStore.lastCrash.value?.threadName)

            // Oversized recent_events.jsonl (> 64 KiB) uses bounded tail read and still recovers valid tail records.
            val recentFile = File(dir, AppRuntimeLogStore.FILE_RECENT_EVENTS)
            val junkPrefix = "not-json-" + "X".repeat(90_000) + "\n"
            val tailEntry = RuntimeLogEntry(
                id = 9L,
                timestampMs = 1_700_000_222_000L,
                level = RuntimeLogLevel.ERROR,
                category = RuntimeLogCategory.OVERLAY,
                code = "TAIL_SURVIVED",
                message = "bounded tail entry"
            )
            recentFile.writeText(junkPrefix + rawJson.encodeToString(RuntimeLogEntry.serializer(), tailEntry) + "\n")
            AppRuntimeLogStore.loadRecentEventsFromDir(dir)
            assertTrue(AppRuntimeLogStore.entries.value.any { it.code == "TAIL_SURVIVED" })
        } finally {
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
            AppRuntimeLogStore.clearLastCrash()
            AppRuntimeLogStore.flushDiskIoForTest()
        }
    }

    @Test
    fun formatSanitizedReport_appliesSecondPassRedactionToLegacyUnredactedDiskRecords() = runTest {
        val dir = tempFolder.newFolder("diag_redact")
        try {
            AppRuntimeLogStore.initDiskDirForTest(dir)
            AppRuntimeLogStore.clearLogsAndVerifyDisk()
            AppRuntimeLogStore.clearLastCrashAndVerifyDisk()

            val legacyCrash = CrashSnapshot(
                timestampMs = 1_700_000_333_000L,
                threadName = "auth-Bearer superSecretTok99",
                summary = "Auth failed for sk-legacySecretKey1234567890",
                redactedTrace = "url=https://alice:topSecretPass@dav.example.com/dav"
            )
            File(dir, AppRuntimeLogStore.FILE_LAST_CRASH)
                .writeText(rawJson.encodeToString(CrashSnapshot.serializer(), legacyCrash))

            val legacyEntry = RuntimeLogEntry(
                id = 2L,
                timestampMs = 1_700_000_334_000L,
                level = RuntimeLogLevel.ERROR,
                category = RuntimeLogCategory.WEBDAV,
                code = "LEGACY_SYNC",
                message = "failed with token=legacyRawToken98765",
                refId = "Bearer refToken123456"
            )
            File(dir, AppRuntimeLogStore.FILE_RECENT_EVENTS)
                .writeText(rawJson.encodeToString(RuntimeLogEntry.serializer(), legacyEntry) + "\n")

            AppRuntimeLogStore.loadLastCrashFromDir(dir)
            AppRuntimeLogStore.flushDiskIoForTest()
            AppRuntimeLogStore.loadRecentEventsFromDir(dir)

            val report = AppRuntimeLogStore.formatSanitizedReport(
                healthSummary = "apiKey=healthSecret8888",
                limit = 20
            )
            assertFalse(report.contains("superSecretTok99"))
            assertFalse(report.contains("sk-legacySecretKey1234567890"))
            assertFalse(report.contains("topSecretPass"))
            assertFalse(report.contains("legacyRawToken98765"))
            assertFalse(report.contains("refToken123456"))
            assertFalse(report.contains("healthSecret8888"))
            assertTrue(report.contains("[REDACTED]"))
        } finally {
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
            AppRuntimeLogStore.clearLastCrash()
            AppRuntimeLogStore.flushDiskIoForTest()
        }
    }

    @Test
    fun independentClearEpochAndCrashClearEpoch_andProcessExitEpochGuard() = runTest {
        val dir = tempFolder.newFolder("diag_independent_epochs")
        try {
            AppRuntimeLogStore.initDiskDirForTest(dir)
            AppRuntimeLogStore.clearLogsAndVerifyDisk()
            AppRuntimeLogStore.clearLastCrashAndVerifyDisk()

            val crashSnapshot = CrashSnapshot(
                timestampMs = 1_700_000_444_000L,
                threadName = "main",
                summary = "IllegalStateException: preserved crash",
                redactedTrace = "at com.example.App.main(App.kt:9)"
            )
            AppRuntimeLogStore.persistCrashSnapshotAtomically(dir, crashSnapshot)

            val staleLogEpoch = AppRuntimeLogStore.currentLogClearEpochForTest()
            val validCrashEpoch = AppRuntimeLogStore.currentCrashClearEpochForTest()

            // Clearing ONLY logs advances clearEpoch while keeping crashClearEpoch intact.
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
            AppRuntimeLogStore.flushDiskIoForTest()
            assertEquals(validCrashEpoch, AppRuntimeLogStore.currentCrashClearEpochForTest())
            assertTrue(AppRuntimeLogStore.currentLogClearEpochForTest() > staleLogEpoch)

            // loadLastCrashFromDir with matching crash epoch + stale log epoch must still publish lastCrash,
            // while refusing to resurrect PREVIOUS_CRASH into the cleared log ring.
            AppRuntimeLogStore.loadLastCrashFromDir(
                dir,
                expectedCrashEpoch = validCrashEpoch,
                expectedLogEpoch = staleLogEpoch
            )
            assertNotNull("Valid crashClearEpoch must still allow crash snapshot load", AppRuntimeLogStore.lastCrash.value)
            assertTrue("Stale clearEpoch must block PREVIOUS_CRASH log resurrection", AppRuntimeLogStore.entries.value.isEmpty())

            // Stale expectedEpoch on recordHistoricalProcessExitIfNew must also refuse to resurrect LAST_PROCESS_EXIT.
            val exits = listOf(
                ProcessExitSnapshot(
                    timestampMs = 1_700_000_555_000L,
                    reason = 4,
                    importance = 100,
                    pssKb = 2048,
                    rssKb = 4096,
                    description = "stale crash exit"
                )
            )
            assertFalse(AppRuntimeLogStore.recordHistoricalProcessExitIfNew(dir, exits, expectedEpoch = staleLogEpoch))
            assertTrue(AppRuntimeLogStore.entries.value.isEmpty())

            // Clearing ONLY crash snapshot advances crashClearEpoch without clearing existing log entries.
            AppRuntimeLogStore.info(RuntimeLogCategory.STORAGE, "KEEP_ME", "log survives crash clear")
            val staleCrashEpoch = AppRuntimeLogStore.currentCrashClearEpochForTest()
            val freshLogEpoch = AppRuntimeLogStore.currentLogClearEpochForTest()
            AppRuntimeLogStore.clearLastCrash()
            AppRuntimeLogStore.flushDiskIoForTest()
            assertNull(AppRuntimeLogStore.lastCrash.value)
            assertEquals(1, AppRuntimeLogStore.entries.value.size)

            AppRuntimeLogStore.loadLastCrashFromDir(
                dir,
                expectedCrashEpoch = staleCrashEpoch,
                expectedLogEpoch = freshLogEpoch
            )
            assertNull("Stale crashClearEpoch must block crash resurrection", AppRuntimeLogStore.lastCrash.value)
            assertTrue(AppRuntimeLogStore.entries.value.none { it.code == "PREVIOUS_CRASH" })
            assertTrue(AppRuntimeLogStore.entries.value.any { it.code == "KEEP_ME" })
        } finally {
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
            AppRuntimeLogStore.clearLastCrash()
            AppRuntimeLogStore.flushDiskIoForTest()
        }
    }

    @Test
    fun oversizedValidJsonCrashSnapshotIsRejectedAndFailedAtomicWriteCleansTmp() = runTest {
        val dir = tempFolder.newFolder("diag_valid_oversize")
        try {
            AppRuntimeLogStore.initDiskDirForTest(dir)
            AppRuntimeLogStore.clearLogsAndVerifyDisk()
            AppRuntimeLogStore.clearLastCrashAndVerifyDisk()

            // Valid, deserializable CrashSnapshot JSON exceeding MAX_CRASH_FILE_BYTES (64 KiB) must be blocked by size cap.
            val validOversizedSnapshot = CrashSnapshot(
                timestampMs = 1_700_000_666_000L,
                threadName = "main",
                summary = "OutOfMemoryError: huge trace",
                redactedTrace = "at com.example.Deep.frame(Deep.kt:1)\n".repeat(2500)
            )
            val validOversizedJson = rawJson.encodeToString(CrashSnapshot.serializer(), validOversizedSnapshot)
            assertTrue(validOversizedJson.toByteArray(Charsets.UTF_8).size > AppRuntimeLogStore.MAX_CRASH_FILE_BYTES)
            // Sanity check: the JSON itself is strictly valid and decodable if not size-bounded.
            assertEquals(validOversizedSnapshot, rawJson.decodeFromString(CrashSnapshot.serializer(), validOversizedJson))

            File(dir, AppRuntimeLogStore.FILE_LAST_CRASH).writeText(validOversizedJson)
            AppRuntimeLogStore.loadLastCrashFromDir(dir)
            assertNull("Structurally valid >64 KiB crash snapshot must still be rejected by byte limit", AppRuntimeLogStore.lastCrash.value)

            // When target cannot be replaced (e.g. blocked by a non-empty directory), atomic write throws IOException,
            // cleans up its .tmp file, and never corrupts the existing target entry.
            val blockedDir = tempFolder.newFolder("diag_atomic_fail")
            val blockingTargetDir = File(blockedDir, AppRuntimeLogStore.FILE_LAST_CRASH).apply { mkdirs() }
            val sentinel = File(blockingTargetDir, "keep.txt").apply { writeText("sentinel") }
            val smallSnapshot = CrashSnapshot(
                timestampMs = 1_700_000_777_000L,
                threadName = "worker",
                summary = "IllegalStateException: test",
                redactedTrace = "trace"
            )
            assertThrows(IOException::class.java) {
                AppRuntimeLogStore.persistCrashSnapshotAtomically(blockedDir, smallSnapshot)
            }
            assertFalse("Failed atomic write must not leave .tmp behind", File(blockedDir, "${AppRuntimeLogStore.FILE_LAST_CRASH}.tmp").exists())
            assertEquals("sentinel", sentinel.readText())
        } finally {
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
            AppRuntimeLogStore.clearLastCrash()
            AppRuntimeLogStore.flushDiskIoForTest()
        }
    }
}
