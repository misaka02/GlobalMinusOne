package com.example.globalminusone.data

import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.diagnostics.RuntimeLogEntry
import com.example.globalminusone.data.diagnostics.RuntimeLogLevel
import com.example.globalminusone.data.diagnostics.shouldPersistRecentEvent
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimeLogCategoryCompatibilityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun allSixNewCategories_serializeAndDeserializeCleanlyAlongsideLegacyJson() {
        val newCategories = listOf(
            RuntimeLogCategory.FILE,
            RuntimeLogCategory.BROWSER,
            RuntimeLogCategory.EMBEDDED,
            RuntimeLogCategory.BACKUP,
            RuntimeLogCategory.PRIVILEGE,
            RuntimeLogCategory.UPDATE
        )
        newCategories.forEachIndexed { idx, category ->
            val original = RuntimeLogEntry(
                id = idx + 1L,
                timestampMs = 1_700_000_000_000L + idx,
                level = RuntimeLogLevel.ERROR,
                category = category,
                code = "CODE_${category.name}",
                message = "msg-${category.label}",
                refId = "ref-$idx"
            )
            val encoded = json.encodeToString(RuntimeLogEntry.serializer(), original)
            val decoded = json.decodeFromString(RuntimeLogEntry.serializer(), encoded)
            assertEquals(original, decoded)
            assertTrue(category.label.isNotBlank())
        }

        // Legacy persisted JSON line from pre-Step 3.2 without optional refId field still decodes cleanly
        val legacyLine = """{"id":9,"timestampMs":1700000000100,"level":"WARN","category":"WEBDAV","code":"SYNC_401","message":"auth expired"}"""
        val legacyDecoded = json.decodeFromString(RuntimeLogEntry.serializer(), legacyLine)
        assertEquals(RuntimeLogCategory.WEBDAV, legacyDecoded.category)
        assertEquals(RuntimeLogLevel.WARN, legacyDecoded.level)
        assertEquals("SYNC_401", legacyDecoded.code)
        assertEquals("", legacyDecoded.refId)
    }

    @Test
    fun newCategories_persistCriticalEventsAndReloadAcrossDiskRestart() = runTest {
        val dir = tempFolder.newFolder("diag_new_cats")
        try {
            AppRuntimeLogStore.initDiskDirForTest(dir)
            AppRuntimeLogStore.clearLogsAndVerifyDisk()

            // Verify persistence filter matrix for newly added domains
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(1L, 1L, RuntimeLogLevel.WARN, RuntimeLogCategory.PRIVILEGE, "ROOT_DENIED", "warn")))
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(2L, 1L, RuntimeLogLevel.WARN, RuntimeLogCategory.BACKUP, "DRIVE_429", "warn")))
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(3L, 1L, RuntimeLogLevel.ERROR, RuntimeLogCategory.FILE, "SAF_REVOKED", "err")))
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(4L, 1L, RuntimeLogLevel.ERROR, RuntimeLogCategory.BROWSER, "RENDER_GONE", "err")))
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(5L, 1L, RuntimeLogLevel.ERROR, RuntimeLogCategory.EMBEDDED, "TASK_LOST", "err")))
            assertTrue(shouldPersistRecentEvent(RuntimeLogEntry(6L, 1L, RuntimeLogLevel.ERROR, RuntimeLogCategory.UPDATE, "SHA_MISMATCH", "err")))
            assertFalse(shouldPersistRecentEvent(RuntimeLogEntry(7L, 1L, RuntimeLogLevel.INFO, RuntimeLogCategory.FILE, "FILE_OPEN", "info")))

            AppRuntimeLogStore.info(RuntimeLogCategory.FILE, "INFO_SKIP", "ordinary file open")
            AppRuntimeLogStore.warn(RuntimeLogCategory.PRIVILEGE, "SHIZUKU_DEAD", "binder died")
            AppRuntimeLogStore.warn(RuntimeLogCategory.BACKUP, "GDRIVE_RETRY", "transient 503")
            AppRuntimeLogStore.error(RuntimeLogCategory.FILE, "SAF_REVOKED", "permission lost")
            AppRuntimeLogStore.error(RuntimeLogCategory.BROWSER, "WEBVIEW_CRASH", "renderer died")
            AppRuntimeLogStore.error(RuntimeLogCategory.EMBEDDED, "EMBED_FAIL", "display lost")
            AppRuntimeLogStore.error(RuntimeLogCategory.UPDATE, "APK_VERIFY_FAIL", "sha mismatch")
            AppRuntimeLogStore.flushDiskIoForTest()

            val recentFile = File(dir, AppRuntimeLogStore.FILE_RECENT_EVENTS)
            assertTrue(recentFile.isFile)

            // Simulate process restart and reload from disk
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
            assertTrue(AppRuntimeLogStore.entries.value.isEmpty())

            AppRuntimeLogStore.initDiskDirForTest(dir)
            AppRuntimeLogStore.loadRecentEventsFromDir(dir)

            val reloadedCodes = AppRuntimeLogStore.entries.value.map { it.code }.toSet()
            assertFalse("Ordinary FILE INFO should not persist", "INFO_SKIP" in reloadedCodes)
            assertTrue("SHIZUKU_DEAD" in reloadedCodes)
            assertTrue("GDRIVE_RETRY" in reloadedCodes)
            assertTrue("SAF_REVOKED" in reloadedCodes)
            assertTrue("WEBVIEW_CRASH" in reloadedCodes)
            assertTrue("EMBED_FAIL" in reloadedCodes)
            assertTrue("APK_VERIFY_FAIL" in reloadedCodes)
        } finally {
            AppRuntimeLogStore.initDiskDirForTest(null)
            AppRuntimeLogStore.clearLogs()
        }
    }
}
