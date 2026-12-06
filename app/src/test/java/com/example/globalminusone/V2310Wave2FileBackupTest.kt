package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.AppAppearanceOverride
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.backup.BackupExportMode
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.BackupPayloadConsistencyValidator
import com.example.globalminusone.data.backup.BackupPreference
import com.example.globalminusone.data.backup.BackupSourceSummary
import com.example.globalminusone.data.backup.CustomCardBackupCodec
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.RestoreTransactionJournal
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.backup.includesBrowserData
import com.example.globalminusone.data.backup.includesProfiles
import com.example.globalminusone.data.backup.mergeSelectedBackupState
import com.example.globalminusone.data.backup.scopeStateForExport
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardStorageReadResult
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.data.storage.ConfigurationStore
import com.example.globalminusone.data.storage.StashSharePolicy
import com.example.globalminusone.data.storage.TransferStashItem
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.data.storage.resetTransferStashStoreForTest
import com.example.globalminusone.system.EXTRA_GMO_SENSITIVE
import com.example.globalminusone.system.EXTRA_IS_SENSITIVE_COMPAT
import com.example.globalminusone.system.clearSensitiveClipboardGuardForTest
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.DuplicateDeleteCheckResult
import com.example.globalminusone.system.file.DuplicateDeleteGuard
import com.example.globalminusone.system.file.FileManagerConditionalOps
import com.example.globalminusone.system.file.FileManagerTransferHelper
import com.example.globalminusone.system.file.RootFileIo
import com.example.globalminusone.system.file.RootRecoveryReceiptStore
import com.example.globalminusone.system.file.RootRecoveryRecord
import com.example.globalminusone.system.file.SafTextRecoveryStore
import com.example.globalminusone.system.file.textFingerprint
import com.example.globalminusone.system.hasSensitiveClipMarker
import com.example.globalminusone.system.isLocallyRecordedSensitiveText
import com.example.globalminusone.system.privilege.AppShellExecutor
import com.example.globalminusone.system.privilege.ShellExecutionStatus
import com.example.globalminusone.system.recordSensitiveClipboardText
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class V2310Wave2FileBackupTest {

    @After
    fun tearDown() {
        clearSensitiveClipboardGuardForTest()
        resetTransferStashStoreForTest()
        RootFileIo.initPersistenceFile(null, forceReload = true)
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("gmo-v2310-w2").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private class MemoryPrefs : SharedPreferences {
        private val map = ConcurrentHashMap<String, Any>()
        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String?, defValue: String?): String? =
            (map[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = key != null && map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false
            private fun set(k: String?, v: Any?): SharedPreferences.Editor = apply {
                if (k != null) pending[k] = v
            }
            override fun putString(key: String?, value: String?) = set(key, value)
            override fun putStringSet(key: String?, values: MutableSet<String>?) = set(key, values?.toSet())
            override fun putInt(key: String?, value: Int) = set(key, value)
            override fun putLong(key: String?, value: Long) = set(key, value)
            override fun putFloat(key: String?, value: Float) = set(key, value)
            override fun putBoolean(key: String?, value: Boolean) = set(key, value)
            override fun remove(key: String?) = set(key, null)
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                synchronized(map) {
                    if (clearAll) map.clear()
                    pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                }
                return true
            }
            override fun apply() {
                commit()
            }
        }
    }

    private fun fakeContext(rootDir: File): Context {
        val prefsMap = ConcurrentHashMap<String, SharedPreferences>()
        val files = File(rootDir, "files").apply { mkdirs() }
        val cache = File(rootDir, "cache").apply { mkdirs() }
        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getCacheDir(): File = cache
            override fun getPackageName(): String = "com.example.globalminusone"
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                prefsMap.computeIfAbsent(name ?: "default") { MemoryPrefs() }
        }
    }

    private fun installDeclarativeCard(store: CustomCardPackageStore, id: String) {
        val cardJson = """
            {
              "manifest": {
                "schemaVersion":1,"id":"$id","name":"Wave2 Card",
                "version":"1.0.0","runtime":"DECLARATIVE","entry":"card.json",
                "permissions":["storage"]
              },
              "spec":{"body":[{"type":"text","text":"ok"}]}
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        store.commitImport(store.inspectPackage(cardJson, "$id.gmocard.json").getOrThrow()).getOrThrow()
    }

    @Test
    fun b1_1_verifiedMoveRejectsTargetTamperingOrSourceMutationBeforeDeletingSource() = withTempDir { dir ->
        runBlocking {
            val srcDir = File(dir, "src").apply { mkdirs() }
            val dstDir = File(dir, "dst").apply { mkdirs() }
            val srcFile = File(srcDir, "note.bin").apply { writeBytes(ByteArray(4096) { (it % 97).toByte() }) }
            val srcLoc = BrowserLocation("note.bin", path = srcFile.absolutePath)
            val dstRootLoc = BrowserLocation("dst", path = dstDir.absolutePath)
            val entry = BrowserEntry(srcLoc, "note.bin", false, "application/octet-stream", srcFile.length(), 1L)
            val sourceDeleted = AtomicBoolean(false)

            val adapter = object : FileManagerTransferHelper.TreeCopyAdapter {
                override suspend fun createNode(
                    parent: BrowserLocation,
                    name: String,
                    isDir: Boolean,
                    mime: String
                ): BrowserLocation = BrowserLocation(name, path = File(parent.path!!, name).absolutePath)

                override suspend fun listChildren(location: BrowserLocation): List<BrowserEntry> = emptyList()
                override fun openInput(location: BrowserLocation): InputStream = File(location.path!!).inputStream()
                override fun openOutput(location: BrowserLocation): OutputStream = File(location.path!!).outputStream()
                override suspend fun deletePartial(entry: BrowserEntry) {
                    entry.location.path?.let { File(it).deleteRecursively() }
                }
                override suspend fun onProgress(name: String) = Unit
            }

            // Good readback allows move finalization.
            val okManifest = FileManagerTransferHelper.VerifiedCopyManifest()
            val okTarget = FileManagerTransferHelper.copyTreeComputingManifest(entry, dstRootLoc, 0, adapter, okManifest)
            FileManagerTransferHelper.verifyAndDeleteMovedSource(
                entry, okManifest,
                { File(it.path!!).inputStream() }, { emptyList() },
                { sourceDeleted.set(true) }, {}
            )
            assertTrue(sourceDeleted.get())
            assertTrue(File(okTarget.path!!).isFile)

            // Corrupted target content aborts source deletion.
            sourceDeleted.set(false)
            File(okTarget.path!!).delete()
            val badManifest = FileManagerTransferHelper.VerifiedCopyManifest()
            val copiedBad = FileManagerTransferHelper.copyTreeComputingManifest(entry, dstRootLoc, 0, adapter, badManifest)
            File(copiedBad.path!!).writeBytes(byteArrayOf(1, 2, 3))
            val err = assertThrows(java.io.IOException::class.java) {
                runBlocking {
                    FileManagerTransferHelper.verifyAndDeleteMovedSource(
                        entry, badManifest,
                        { File(it.path!!).inputStream() }, { emptyList() },
                        { sourceDeleted.set(true) }, {}
                    )
                }
            }
            assertFalse(sourceDeleted.get())
            assertTrue(srcFile.exists())
            assertTrue(err.message.orEmpty().contains("校验未通过"))
        }
    }

    @Test
    fun b1_2_duplicateDeleteGuardRequiresLiveIdenticalTargetAndSurvivor() = withTempDir { dir ->
        runBlocking {
            val a = File(dir, "a.bin").apply { writeBytes("SAME_CONTENT_123".toByteArray()) }
            val b = File(dir, "b.bin").apply { writeBytes("SAME_CONTENT_123".toByteArray()) }
            val digest = FileManagerTransferHelper.computeStreamDigest(a.inputStream())
            val aEntry = BrowserEntry(BrowserLocation("a.bin", path = a.absolutePath), "a.bin", false, "text/plain", a.length(), 1L)
            val bEntry = BrowserEntry(BrowserLocation("b.bin", path = b.absolutePath), "b.bin", false, "text/plain", b.length(), 1L)

            val verified = DuplicateDeleteGuard.verifyDuplicateHasIdenticalSurvivor(
                aEntry, listOf(bEntry), digest.sha256, digest.bytes
            ) { loc -> File(loc.path!!).inputStream() }
            assertTrue(verified is DuplicateDeleteCheckResult.VerifiedDuplicate)

            // Mutate surviving peer -> must force manual confirmation.
            b.writeBytes("CHANGED_IN_DISK!".toByteArray())
            val survivorChanged = DuplicateDeleteGuard.verifyDuplicateHasIdenticalSurvivor(
                aEntry, listOf(bEntry), digest.sha256, digest.bytes
            ) { loc -> File(loc.path!!).inputStream() }
            assertTrue(survivorChanged is DuplicateDeleteCheckResult.ChangedNeedsManualConfirm)

            // Restore survivor, mutate target -> must also force manual confirmation.
            b.writeBytes("SAME_CONTENT_123".toByteArray())
            a.writeBytes("UNIQUE_NEW_BYTES".toByteArray())
            val targetChanged = DuplicateDeleteGuard.verifyDuplicateHasIdenticalSurvivor(
                aEntry, listOf(bEntry), digest.sha256, digest.bytes
            ) { loc -> File(loc.path!!).inputStream() }
            assertTrue(targetChanged is DuplicateDeleteCheckResult.ChangedNeedsManualConfirm)
        }
    }

    @Test
    fun b1_3_conditionalRenameAndTextWriteNeverClobberUnexpectedTarget() = withTempDir { dir ->
        val src = File(dir, "source.txt").apply { writeText("hello") }
        val existing = File(dir, "dest.txt").apply { writeText("precious") }

        assertThrows(IllegalStateException::class.java) {
            FileManagerConditionalOps.renameLocalWithoutOverwrite(src, existing)
        }
        assertEquals("hello", src.readText())
        assertEquals("precious", existing.readText())

        val renamed = File(dir, "clean_dest.txt")
        FileManagerConditionalOps.renameLocalWithoutOverwrite(src, renamed)
        assertFalse(src.exists())
        assertEquals("hello", renamed.readText())

        // External write invalidates fingerprint check inside writeLocalTextConditionally.
        val originalFp = textFingerprint("v1".toByteArray())
        renamed.writeText("external_v2")
        assertThrows(IllegalStateException::class.java) {
            FileManagerConditionalOps.writeLocalTextConditionally(renamed, originalFp, "mine_v3".toByteArray())
        }
        assertEquals("external_v2", renamed.readText())
    }

    @Test
    fun b1_4_shareUriGrantValidationAndOutcomeFormattingAndSharedCacheProtection() = withTempDir { dir ->
        assertFalse(StashSharePolicy.isAcceptableShareUri("file", "local", hasExplicitReadGrant = true))
        assertFalse(StashSharePolicy.isAcceptableShareUri("content", "", hasExplicitReadGrant = true))
        assertFalse(StashSharePolicy.isAcceptableShareUri("content", "com.demo.provider", hasExplicitReadGrant = false))
        assertTrue(StashSharePolicy.isAcceptableShareUri("content", "com.demo.provider", hasExplicitReadGrant = true))

        val outcome = StashIngestOutcome(savedCount = 2, failedCount = 1, truncatedCount = 3)
        val toast = formatStashIngestToast(outcome)
        assertTrue(toast.contains("已暂存 2 项"))
        assertTrue(toast.contains("1 项读取或授权失败"))
        assertTrue(toast.contains("3 项已忽略"))

        val failedOnly = formatStashIngestToast(StashIngestOutcome(savedCount = 0, failedCount = 2))
        assertTrue(failedOnly.contains("2 项"))
        assertTrue(failedOnly.contains("失败"))

        val sharedFile = File(dir, "shared.bin").apply { writeText("data") }.canonicalFile
        val remaining = listOf(
            TransferStashItem(
                id = "stay",
                kind = TransferStashKind.URI,
                title = "stay",
                uriString = "content://ext.auth/doc/1",
                localCachePath = sharedFile.absolutePath
            )
        )
        assertTrue(StashSharePolicy.isCacheFileStillReferenced(remaining, sharedFile))
        assertTrue(StashSharePolicy.isExternalUriStillReferenced(remaining, "content://ext.auth/doc/1"))
        assertFalse(StashSharePolicy.isExternalUriStillReferenced(remaining, "content://ext.auth/doc/2"))
    }

    @Test
    fun b1_5_corruptOrMissingMetadataExposesOrphanSafBackupsWithoutAutoOverwrite() = withTempDir { dir ->
        val store = SafTextRecoveryStore(dir)
        val target = "content://synthetic/doc/9"
        val orig = "recover me safely".toByteArray()
        val err = runCatching {
            store.save(target, "doc9.txt", orig, "bad".toByteArray(), { orig }) {
                throw java.io.IOException("simulated fail")
            }
        }.exceptionOrNull()
        assertNotNull(err)

        val pending = requireNotNull(store.pending(target))
        // Corrupt the metadata file.
        File(dir, "${pending.id}.properties").writeText("corrupt_without_required_keys=true")

        assertNull(store.pending(target))
        val orphans = store.listOrphans()
        assertEquals(1, orphans.size)
        assertEquals(pending.id, orphans.first().id)
        assertArrayEquals(orig, store.orphanFile(orphans.first()).readBytes())
        assertTrue(store.dismissOrphan(orphans.first()))
        assertTrue(store.listOrphans().isEmpty())
    }

    @Test
    fun b1_6_sensitiveClipboardWorksAcrossApiLevelsWithMonotonicWindow() {
        assertTrue(hasSensitiveClipMarker { key -> key == EXTRA_IS_SENSITIVE_COMPAT })
        assertTrue(hasSensitiveClipMarker { key -> key == EXTRA_GMO_SENSITIVE })
        assertFalse(hasSensitiveClipMarker { false })

        recordSensitiveClipboardText("otp-849201", nowMs = 1_000L)
        assertTrue(isLocallyRecordedSensitiveText("otp-849201", nowMs = 60_000L))
        assertFalse(isLocallyRecordedSensitiveText("otp-849201", nowMs = 122_000L))
    }

    @Test
    fun b1_7_boundedLocalShellHardStopsBurstingProcessAndReportsDistinctStatus() = withTempDir { dir ->
        runBlocking {
            val javaExe = File(System.getProperty("java.home"), "bin/java")
                .let { if (File(it.path + ".exe").exists()) File(it.path + ".exe") else it }
                .absolutePath
            val helper = File(dir, "BurstOut.java").apply {
                writeText(
                    """
                    public class BurstOut {
                        public static void main(String[] args) {
                            byte[] block = new byte[4096];
                            java.util.Arrays.fill(block, (byte) 'A');
                            for (int i = 0; i < 32; i++) {
                                System.out.write(block, 0, block.length);
                            }
                            System.out.flush();
                        }
                    }
                    """.trimIndent()
                )
            }
            val res = AppShellExecutor.executeBoundedLocalProcess(
                commandArgs = listOf(javaExe, helper.absolutePath),
                timeoutMs = 10_000L,
                outputLimitBytes = 8192,
                displayLimitBytes = 1024
            )
            assertEquals(ShellExecutionStatus.OUTPUT_LIMIT_EXCEEDED, res.status)
            assertTrue(res.outputTruncated)
            assertTrue(ShellExecutionMode.NORMAL.outputLimitDescription().contains("64 KB"))
            assertTrue(ShellExecutionMode.SHIZUKU.outputLimitDescription().contains("ADB"))
        }
    }

    @Test
    fun b2_1_corruptCardStorageNeverForgesEmptySnapshot() = withTempDir { dir ->
        val ctx = fakeContext(dir)
        val store = CustomCardPackageStore.forAppFilesDir(ctx.filesDir)
        installDeclarativeCard(store, "w2.storage.card")
        assertEquals(CustomCardStorageReadResult.Missing, store.readStorageResult("w2.storage.card"))

        store.writeStorage("w2.storage.card", mapOf("k" to "v")).getOrThrow()
        assertTrue(store.readStorageResult("w2.storage.card") is CustomCardStorageReadResult.Available)

        // Corrupt storage.json directly on disk.
        File(File(ctx.filesDir, "custom_cards/w2.storage.card"), "storage.json").writeText("{bad_json")
        assertTrue(store.readStorageResult("w2.storage.card") is CustomCardStorageReadResult.Corrupt)

        val state = GlobalMinusOneState()
        val warnings = mutableListOf<String>()
        val nonStrict = CustomCardBackupCodec.captureForBackup(
            filesDir = ctx.filesDir,
            mode = BackupExportMode.FULL,
            scopedState = state,
            includeCustomCards = true,
            includeStorage = true,
            warnings = warnings,
            failOnCardError = false
        )
        assertEquals(false, nonStrict.states.getValue("w2.storage.card").storageIncluded)
        assertTrue(warnings.any { it.contains("存储损坏") })

        assertThrows(IllegalStateException::class.java) {
            CustomCardBackupCodec.captureForBackup(
                filesDir = ctx.filesDir,
                mode = BackupExportMode.FULL,
                scopedState = state,
                includeCustomCards = true,
                includeStorage = true,
                warnings = mutableListOf(),
                failOnCardError = true
            )
        }
    }

    @Test
    fun b2_2_restoreWritableGateBlocksFutureSchemaPreIoAndJournalRoundTrips() = withTempDir { dir ->
        val ctx = fakeContext(dir)
        val prefs = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        prefs.edit().putString("state_json_v5", """{"schemaVersion":999}""").commit()
        val cfgStore = ConfigurationStore(prefs)
        cfgStore.loadInitialState()
        assertThrows(IllegalStateException::class.java) { cfgStore.checkWritableForRestore() }

        val entry = RestoreTransactionJournal.begin(dir, "before-1.zip", "asset-1")
        val loaded = RestoreTransactionJournal.readPending(dir)
        assertNotNull(loaded)
        assertEquals(entry.txId, loaded?.txId)
        RestoreTransactionJournal.markRollbackFailed(dir, entry, "disk_io")
        assertTrue(RestoreTransactionJournal.readPending(dir)?.phase?.startsWith("ROLLBACK_FAILED") == true)
        RestoreTransactionJournal.completeAndClear(dir, entry.txId)
        assertNull(RestoreTransactionJournal.readPending(dir))
    }

    @Test
    fun b2_3_cardSyncSuppressionIsThreadLocalAndWebDavWritesCheckGeneration() = withTempDir { dir ->
        val ctx = fakeContext(dir)
        val otherSuppressed = AtomicBoolean(true)
        val entered = CountDownLatch(1)
        val checked = CountDownLatch(1)

        val worker = Thread {
            CustomCardStoreRegistry.withSyncNotificationsSuppressed {
                entered.countDown()
                checked.await(3, TimeUnit.SECONDS)
                assertTrue(CustomCardStoreRegistry.isSyncSuppressed())
            }
        }
        worker.start()
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        otherSuppressed.set(CustomCardStoreRegistry.isSyncSuppressed())
        checked.countDown()
        worker.join(3000)
        assertFalse(otherSuppressed.get())

        val startGen = WebDavSyncCredentialsStore.currentConfigGeneration
        val staleGen = startGen - 1L
        WebDavSyncCredentialsStore.updateLastSyncMetadata(
            ctx, summary = "stale", remoteValidator = "\"stale\"", expectedGeneration = staleGen
        )
        assertEquals("", WebDavSyncCredentialsStore.load(ctx).lastSyncSummary)
        WebDavSyncCredentialsStore.updateHistorySnapshotPaths(ctx, listOf("/stale.enc"), expectedGeneration = staleGen)
        assertTrue(WebDavSyncCredentialsStore.load(ctx).historySnapshotPaths.isEmpty())

        WebDavSyncCredentialsStore.updateHistorySnapshotPaths(ctx, listOf("/fresh.enc"), expectedGeneration = startGen)
        assertEquals(listOf("/fresh.enc"), WebDavSyncCredentialsStore.load(ctx).historySnapshotPaths)
    }

    @Test
    fun b2_4_backupConsistencyRejectsTamperedModeClaimsAndPreservesLegacyNullSummary() {
        val baseState = GlobalMinusOneState()
        val tamperedSettings = NativeBackupPayload(
            state = baseState,
            browserSettings = mapOf("night_mode" to BackupPreference("boolean", "true")),
            exportSummary = BackupSourceSummary(
                exportMode = BackupExportMode.SETTINGS_ONLY.name,
                includesBrowserData = false,
                includesProfiles = false
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            BackupPayloadConsistencyValidator.validate(tamperedSettings)
        }

        val tamperedSelectedPages = NativeBackupPayload(
            state = baseState,
            exportSummary = BackupSourceSummary(
                exportMode = BackupExportMode.SELECTED_PAGES.name,
                includesBrowserData = false,
                includesProfiles = true
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            BackupPayloadConsistencyValidator.validate(tamperedSelectedPages)
        }
        assertFalse(tamperedSelectedPages.includesProfiles())
        assertFalse(tamperedSettings.includesBrowserData())

        // Legacy payload without exportSummary stays accepted.
        val legacyPayload = NativeBackupPayload(state = baseState, exportSummary = null)
        BackupPayloadConsistencyValidator.validate(legacyPayload)
    }

    @Test
    fun b2_5_templateExportAndMergeUseWhitelistAndFilterAppOverridesByPages() {
        val p1 = PageConfig(
            id = "p1",
            name = "Page1",
            components = listOf(ComponentItem(type = ComponentType.APP_ICON, packageName = "com.keep.app"))
        )
        val p2 = PageConfig(
            id = "p2",
            name = "Page2",
            components = listOf(ComponentItem(type = ComponentType.APP_ICON, packageName = "com.drop.app"))
        )
        val dirtyState = GlobalMinusOneState(
            pages = listOf(p1, p2),
            advancedConfig = AdvancedConfig(
                gridColumns = 24,
                rootModeEnabled = true,
                blacklistPackages = setOf("com.bank.secret"),
                autoCopyVerificationCode = true,
                scenarioModes = listOf(ScenarioModeItem(packageName = "com.example.work", appLabel = "Work"))
            ),
            appAppearanceOverrides = mapOf(
                "com.keep.app" to AppAppearanceOverride(displayName = "Keep"),
                "com.drop.app" to AppAppearanceOverride(displayName = "Drop")
            )
        )

        val settingsScoped = scopeStateForExport(dirtyState, BackupExportMode.SETTINGS_ONLY)
        assertEquals(24, settingsScoped.advancedConfig.gridColumns)
        assertFalse(settingsScoped.advancedConfig.rootModeEnabled)
        assertTrue(settingsScoped.advancedConfig.blacklistPackages.isEmpty())
        assertFalse(settingsScoped.advancedConfig.autoCopyVerificationCode)
        assertTrue(settingsScoped.advancedConfig.scenarioModes.isEmpty())
        assertTrue(settingsScoped.appAppearanceOverrides.isEmpty())

        val selectedScoped = scopeStateForExport(dirtyState, BackupExportMode.SELECTED_PAGES, setOf("p1"))
        assertFalse(selectedScoped.advancedConfig.rootModeEnabled)
        assertEquals(setOf("com.keep.app"), selectedScoped.appAppearanceOverrides.keys)

        val hostState = GlobalMinusOneState(
            pages = listOf(p2),
            advancedConfig = AdvancedConfig(
                gridColumns = 32,
                rootModeEnabled = true,
                blacklistPackages = setOf("com.host.only")
            )
        )
        val merged = mergeSelectedBackupState(
            current = hostState,
            incoming = dirtyState,
            selection = BackupImportSelection(
                importThemeAndPanel = true,
                restoreFullUserData = false
            )
        )
        assertEquals(24, merged.advancedConfig.gridColumns)
        assertEquals(setOf("com.host.only"), merged.advancedConfig.blacklistPackages)
    }

    @Test
    fun b2_6_transferStashPrunesExpiredUnpinnedEvenAfterAlreadyLoaded() = withTempDir { dir ->
        val ctx = fakeContext(dir)
        val t0 = System.currentTimeMillis()
        TransferStashStore.ensureLoaded(ctx, t0)
        TransferStashStore.setAutoExpireDays(ctx, 1)
        assertTrue(TransferStashStore.addText(ctx, "pinned_note"))
        val pinnedId = TransferStashStore.items.value.first().id
        TransferStashStore.togglePin(ctx, pinnedId)
        assertTrue(TransferStashStore.addText(ctx, "ephemeral_note"))
        val expireMs = 2L * 24 * 60 * 60_000L
        assertEquals(2, TransferStashStore.items.value.size)

        assertFalse(TransferStashStore.pruneExpiredIfNeeded(ctx, t0 + 5_000L))
        assertTrue(TransferStashStore.pruneExpiredIfNeeded(ctx, t0 + expireMs))
        assertEquals(listOf("pinned_note"), TransferStashStore.items.value.map { it.textPayload })
    }

    @Test
    fun b2_7_rootRecoveryReceiptsPersistAndReloadAcrossProcessRestart() = withTempDir { dir ->
        val receiptFile = File(dir, "root-recovery-receipts.json")
        val rec = RootRecoveryRecord(
            target = "/data/local/test.conf",
            backupPath = "/data/local/.gmo-recovery-1/original",
            originalHash = "a".repeat(64),
            newHash = "b".repeat(64),
            status = "保存并读回一致",
            completed = true
        )
        RootRecoveryReceiptStore.saveAtomic(receiptFile, listOf(rec))

        RootFileIo.initPersistenceFile(receiptFile, forceReload = true)
        val reloaded = RootFileIo.recoveryRecords.value
        assertEquals(1, reloaded.size)
        assertEquals(rec.id, reloaded.first().id)

        RootFileIo.dismissRecoveryRecord(reloaded.first())
        assertTrue(RootFileIo.recoveryRecords.value.isEmpty())
        assertTrue(RootRecoveryReceiptStore.load(receiptFile).isEmpty())
    }
}
