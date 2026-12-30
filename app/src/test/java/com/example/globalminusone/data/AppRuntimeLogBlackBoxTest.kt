package com.example.globalminusone.data

import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.ProcessExitSnapshot
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.diagnostics.RuntimeLogEntry
import com.example.globalminusone.data.diagnostics.RuntimeLogLevel
import com.example.globalminusone.data.diagnostics.formatProcessExitMessage
import com.example.globalminusone.data.diagnostics.isAbnormalProcessExitReason
import com.example.globalminusone.data.diagnostics.pickLatestAbnormalExit
import com.example.globalminusone.data.diagnostics.shouldPersistRecentEvent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppRuntimeLogBlackBoxTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun recentCriticalEventsPersistAcrossRestartRespectCapAndClearCleanly() = runTest {
        val dir = tempFolder.newFolder("diag_recent")
        try {
            AppRuntimeLogStore.initDiskDirForTest(dir)
            AppRuntimeLogStore.clearLogsAndVerifyDisk()

            // Non-persisted events: low-priority SCENARIO WARN and ordinary OVERLAY INFO must be excluded;
            // critical fault domains (STORAGE/PRIVILEGE/BACKUP/OVERLAY/AI_AGENT/CRASH) WARN & any ERROR persist.
            assertFalse(shouldPersistRecentEvent(RuntimeLogEntry(1L, 100L, RuntimeLogLevel.WARN, RuntimeLogCategory.SCENARIO, "SC", "msg")))
            assertFalse(shouldPersistRecentEvent(RuntimeLogEntry(2L, 100L, RuntimeLogLevel.INFO, RuntimeLogCategory.OVERLAY, "OTHER_INFO", "msg")))
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(3L, 100L, RuntimeLogLevel.INFO, RuntimeLogCategory.OVERLAY, "OVERLAY_DESTROY", "bye")))
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(4L, 100L, RuntimeLogLevel.WARN, RuntimeLogCategory.AI_AGENT, "AI_POOL_PARSE_FAIL", "warn")))
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(5L, 100L, RuntimeLogLevel.WARN, RuntimeLogCategory.STORAGE, "ST_WARN", "warn")))
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(6L, 100L, RuntimeLogLevel.WARN, RuntimeLogCategory.PRIVILEGE, "PRIV_WARN", "warn")))
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(7L, 100L, RuntimeLogLevel.WARN, RuntimeLogCategory.BACKUP, "BK_WARN", "warn")))
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(8L, 100L, RuntimeLogLevel.ERROR, RuntimeLogCategory.FILE, "FILE_ERR", "err")))

            AppRuntimeLogStore.warn(RuntimeLogCategory.SCENARIO, "SKIP_SCENARIO", "should not persist")
            AppRuntimeLogStore.info(RuntimeLogCategory.OVERLAY, "SKIP_INFO", "should not persist")
            AppRuntimeLogStore.info(RuntimeLogCategory.OVERLAY, "OVERLAY_DESTROY", "reason=onDestroy")
            repeat(35) { idx ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OVERLAY,
                    "EVT_$idx",
                    "overlay warning #$idx Bearer sk-secret-token-$idx"
                )
            }
            AppRuntimeLogStore.flushDiskIoForTest()

            val recentFile = File(dir, AppRuntimeLogStore.FILE_RECENT_EVENTS)
            assertTrue(recentFile.isFile)
            val persistedLines = recentFile.readLines().filter { it.isNotBlank() }
            assertEquals(AppRuntimeLogStore.MAX_PERSISTED_RECENT_EVENTS, persistedLines.size)
            assertFalse(recentFile.readText().contains("sk-secret-token"))

            // Simulate process restart: wipe in-memory ring without deleting disk file, then reload.
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
            assertTrue(AppRuntimeLogStore.entries.value.isEmpty())

            AppRuntimeLogStore.initDiskDirForTest(dir)
            AppRuntimeLogStore.loadRecentEventsFromDir(dir)
            val reloaded = AppRuntimeLogStore.entries.value
            assertEquals(AppRuntimeLogStore.MAX_PERSISTED_RECENT_EVENTS, reloaded.size)
            assertEquals("EVT_5", reloaded.first().code)
            assertEquals("EVT_34", reloaded.last().code)
            assertTrue(reloaded.none { it.code == "SKIP_SCENARIO" || it.code == "SKIP_INFO" })

            // Sanitized report format remains intact and includes replayed events.
            val report = AppRuntimeLogStore.formatSanitizedReport("健康状态正常", limit = 5)
            assertTrue(report.contains("=== GlobalMinusOne 脱敏运行诊断报告 ==="))
            assertTrue(report.contains("--- 最近事件 (5 条) ---"))
            assertTrue(report.contains("EVT_34"))
            assertFalse(report.contains("sk-secret-token"))

            // clearLogsAndVerifyDisk removes both errors.log and recent_events.jsonl.
            val receipt = AppRuntimeLogStore.clearLogsAndVerifyDisk()
            assertTrue(receipt.memoryCleared)
            assertTrue(receipt.diskConfirmed)
            assertFalse(recentFile.exists())
            assertTrue(AppRuntimeLogStore.entries.value.isEmpty())
        } finally {
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
        }
    }

    @Test
    fun historicalProcessExitFiltersFormatsSanitizesAndDeduplicatesByTimestamp() = runTest {
        val dir = tempFolder.newFolder("diag_exit")
        try {
            AppRuntimeLogStore.initDiskDirForTest(dir)
            AppRuntimeLogStore.clearLogsAndVerifyDisk()

            assertFalse(isAbnormalProcessExitReason(1))  // REASON_EXIT_SELF
            assertFalse(isAbnormalProcessExitReason(16)) // REASON_PACKAGE_UPDATED
            assertTrue(isAbnormalProcessExitReason(3))   // REASON_LOW_MEMORY
            assertTrue(isAbnormalProcessExitReason(14))  // REASON_FREEZER

            val exits = listOf(
                ProcessExitSnapshot(timestampMs = 1_700_000_005_000L, reason = 1, importance = 100, pssKb = 1024, rssKb = 2048, description = "normal exit"),
                ProcessExitSnapshot(timestampMs = 1_700_000_004_000L, reason = 16, importance = 125, pssKb = 1024, rssKb = 2048, description = "updated"),
                ProcessExitSnapshot(timestampMs = 1_700_000_002_000L, reason = 14, importance = 300, pssKb = 51_200, rssKb = 81_920, description = "frozen"),
                ProcessExitSnapshot(
                    timestampMs = 1_700_000_003_000L,
                    reason = 3,
                    importance = 125,
                    pssKb = 131_072,
                    rssKb = 204_800,
                    description = "lmkd killed token=secret999"
                )
            )
            val picked = pickLatestAbnormalExit(exits)
            assertNotNull(picked)
            assertEquals(1_700_000_003_000L, picked!!.timestampMs)

            val formatted = formatProcessExitMessage(picked)
            assertTrue(formatted.contains("reason=LOW_MEMORY"))
            assertTrue(formatted.contains("importance=FOREGROUND_SERVICE(125)"))
            assertTrue(formatted.contains("pss=128.0MB"))
            assertTrue(formatted.contains("rss=200.0MB"))
            assertFalse(formatted.contains("secret999"))
            assertTrue(formatted.contains("[REDACTED]"))

            // First call records LAST_PROCESS_EXIT; repeated call with same timestamp deduplicates.
            assertTrue(AppRuntimeLogStore.recordHistoricalProcessExitIfNew(dir, exits))
            assertFalse(AppRuntimeLogStore.recordHistoricalProcessExitIfNew(dir, exits))
            AppRuntimeLogStore.flushDiskIoForTest()

            val exitLogs = AppRuntimeLogStore.query(category = RuntimeLogCategory.CRASH, limit = 10)
                .filter { it.code == "LAST_PROCESS_EXIT" }
            assertEquals(1, exitLogs.size)
            assertEquals(RuntimeLogLevel.ERROR, exitLogs.single().level)
            assertTrue(exitLogs.single().message.contains("reason=LOW_MEMORY"))
        } finally {
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
        }
    }
}
