package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.backup.BackupRecoveryCleanup
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.data.backup.RestoreTransactionJournal
import com.example.globalminusone.data.backup.VersionedWebDavConfig
import com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.backup.WebDavUploadOutcome
import com.example.globalminusone.data.backup.flushWebDavFlagPersistenceForTest
import com.example.globalminusone.data.backup.resetWebDavFlagMirrorForTest
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.storage.StashWriteOutcome
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.data.storage.addTextToStashWithResult
import com.example.globalminusone.data.storage.flushTransferStashPersistenceForTest
import com.example.globalminusone.data.storage.resetTransferStashStoreForTest
import com.example.globalminusone.system.ScenarioSignalProbe
import com.example.globalminusone.system.computeScenarioProbeMask
import com.example.globalminusone.system.file.decodeRootListing
import com.example.globalminusone.system.privilege.RootReadRequest
import com.example.globalminusone.system.privilege.rootReadCommand
import com.example.globalminusone.ui.panel.cards.formatClockForTimeZone
import com.example.globalminusone.ui.panel.tools.resolveCountdownTickDelayMs
import com.example.globalminusone.ui.settings.FileAccessCapability
import com.example.globalminusone.ui.settings.StoragePermissionRoute
import com.example.globalminusone.ui.settings.resolveStoragePermissionRows
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private class Wave2ControllablePrefs(
    private val failCommits: AtomicBoolean = AtomicBoolean(false)
) : SharedPreferences {
    private val map = ConcurrentHashMap<String, Any>()
    override fun getAll(): MutableMap<String, *> = HashMap(map)
    override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = key != null && map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearAll = false
        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) =
            apply { if (key != null) pending[key] = values?.toSet() }
        override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
        override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
        override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
        override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
        override fun clear() = apply { clearAll = true }
        override fun commit(): Boolean {
            if (failCommits.get()) return false
            synchronized(map) {
                if (clearAll) map.clear()
                removals.forEach { map.remove(it) }
                pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
            return true
        }
        override fun apply() {
            commit()
        }
    }
}

class V2320Wave2IoBackupPowerTest {

    @After
    fun tearDown() {
        resetTransferStashStoreForTest()
        resetWebDavFlagMirrorForTest()
        WebDavAutoSyncCoordinator.resetForTest()
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("gmo-v2320-w2").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun fakeContext(
        rootDir: File,
        failCommits: AtomicBoolean = AtomicBoolean(false)
    ): Context {
        val prefsMap = ConcurrentHashMap<String, Wave2ControllablePrefs>()
        val files = File(rootDir, "files").apply { mkdirs() }
        val cache = File(rootDir, "cache").apply { mkdirs() }
        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getCacheDir(): File = cache
            override fun getPackageName(): String = "com.example.globalminusone"
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                prefsMap.computeIfAbsent(name ?: "default") { Wave2ControllablePrefs(failCommits) }
        }
    }

    private fun repoFile(rel: String): File = File(rel).takeIf { it.exists() } ?: File("..", rel)

    @Test
    fun `w2_01 webdav save aborts cleanly on commit failure and persists toggles asynchronously`() = withTempDir { dir ->
        val failCommits = AtomicBoolean(true)
        val ctx = fakeContext(dir, failCommits)
        val initialGen = WebDavSyncCredentialsStore.currentConfigGeneration
        val initialMeta = WebDavSyncCredentialsStore.metadataVersion.value

        val saved = WebDavSyncCredentialsStore.save(
            ctx,
            WebDavSyncConfig(serverUrl = "https://dav.example.com/dav", username = "u", autoSyncWifiEnabled = true)
        )
        assertFalse(saved)
        assertEquals(initialGen, WebDavSyncCredentialsStore.currentConfigGeneration)
        assertEquals(initialMeta, WebDavSyncCredentialsStore.metadataVersion.value)

        failCommits.set(false)
        assertTrue(
            WebDavSyncCredentialsStore.save(
                ctx,
                WebDavSyncConfig(serverUrl = "https://dav.example.com/dav", username = "u", autoSyncWifiEnabled = false)
            )
        )
        val afterSaveGen = WebDavSyncCredentialsStore.currentConfigGeneration
        assertTrue(afterSaveGen > initialGen)

        val callbackLatch = CountDownLatch(1)
        val callbackResult = AtomicBoolean(false)
        WebDavSyncCredentialsStore.setAutoSyncWifiEnabled(ctx, true) { ok ->
            callbackResult.set(ok)
            callbackLatch.countDown()
        }
        assertTrue(WebDavSyncCredentialsStore.load(ctx).autoSyncWifiEnabled)
        assertTrue(callbackLatch.await(3, TimeUnit.SECONDS))
        assertTrue(callbackResult.get())
        assertTrue(WebDavSyncCredentialsStore.currentConfigGeneration > afterSaveGen)

        val toggleGen = WebDavSyncCredentialsStore.currentConfigGeneration
        WebDavSyncCredentialsStore.markPendingAutoSync(ctx, true, expectedGeneration = toggleGen)
        assertTrue(WebDavSyncCredentialsStore.isPendingAutoSync(ctx))
        flushWebDavFlagPersistenceForTest()
        resetWebDavFlagMirrorForTest()
        assertTrue(WebDavSyncCredentialsStore.isPendingAutoSync(ctx))
    }

    @Test
    fun `w2_02 stale webdav config generation mid-upload blocks metadata overwrite and ai executor passes liveGen`() = withTempDir { dir ->
        val ctx = fakeContext(dir)
        val mainPrefs = Wave2ControllablePrefs()
        val repo = MinusOneRepository(mainPrefs)

        assertTrue(
            WebDavSyncCredentialsStore.save(
                ctx,
                WebDavSyncConfig(serverUrl = "https://dav.a.example/dav", username = "u1", autoSyncWifiEnabled = false)
            )
        )
        val gen1 = WebDavSyncCredentialsStore.currentConfigGeneration
        val oldSnap = DecodedNativeBackup(NativeBackupPayload(repo.state.value), emptyMap())
        val cfgWithPassphrase = WebDavSyncConfig(
            serverUrl = "https://dav.a.example/dav",
            username = "u1",
            encryptionPassphrase = "secret-passphrase",
            autoSyncWifiEnabled = true
        )

        WebDavSyncCredentialsStore.setAutoSyncWifiEnabled(ctx, true)
        flushWebDavFlagPersistenceForTest()

        val outcome = runBlocking {
            WebDavAutoSyncCoordinator.runAutoSyncIfEligible(
                context = ctx,
                isUnmeteredWifiCheck = { true },
                snapshotCapture = { _, _ -> oldSnap },
                uploader = { _, _, _, _ ->
                    // Mutate endpoint mid-flight so generation increments.
                    WebDavSyncCredentialsStore.save(
                        ctx,
                        WebDavSyncConfig(
                            serverUrl = "https://dav.b.example/dav",
                            username = "u2",
                            autoSyncWifiEnabled = true
                        )
                    )
                    Result.success(WebDavUploadOutcome.Success("old-upload"))
                },
                configLoader = {
                    VersionedWebDavConfig(WebDavSyncCredentialsStore.currentConfigGeneration, cfgWithPassphrase)
                },
                repositoryProvider = { repo }
            )
        }
        assertEquals("STALE_CONFIG", outcome)
        val loadedAfter = WebDavSyncCredentialsStore.load(ctx)
        assertEquals("https://dav.b.example/dav", loadedAfter.serverUrl)
        assertNotEquals("old-upload", loadedAfter.lastSyncSummary)

        // Direct check: updateLastSyncMetadata ignores stale gen1 after config changed.
        WebDavSyncCredentialsStore.updateLastSyncMetadata(
            ctx,
            summary = "stale-summary",
            remoteValidator = "\"stale-tag\"",
            expectedGeneration = gen1
        )
        assertEquals("", WebDavSyncCredentialsStore.load(ctx).lastSyncSummary)
        assertEquals(cfgWithPassphrase.autoSyncWifiEnabled, true)

        val extraSrc = repoFile(
            "app/src/main/java/com/example/globalminusone/system/agent/SelfAgentLayoutExtraExecutors.kt"
        ).readText()
        assertTrue(extraSrc.contains("expectedGeneration = liveGen"))
        val coordSrc = repoFile(
            "app/src/main/java/com/example/globalminusone/data/backup/WebDavAutoSyncCoordinator.kt"
        ).readText()
        assertTrue(coordSrc.contains("expectedGeneration = startGen"))
    }

    @Test
    fun `w2_03 restore journal keeps multiple unresolved tx, protects all recovery zips, and blocks overlapping restore`() = withTempDir { dir ->
        val ctx = fakeContext(dir)
        val recoveryDir = File(ctx.filesDir, "native-backup-recovery").apply { mkdirs() }
        val z1 = File(recoveryDir, "before-100-a.zip").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val z2 = File(recoveryDir, "before-200-b.zip").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val z3 = File(recoveryDir, "before-300-c.zip").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val z4 = File(recoveryDir, "before-400-d.zip").apply { writeBytes(byteArrayOf(10, 11, 12)) }
        z1.setLastModified(100L)
        z2.setLastModified(200L)
        z3.setLastModified(300L)
        z4.setLastModified(400L)

        val tx1 = RestoreTransactionJournal.begin(ctx.filesDir, z1.name, "asset-1")
        RestoreTransactionJournal.markRollbackFailed(ctx.filesDir, tx1, "io_rollback_err")
        val tx2 = RestoreTransactionJournal.begin(ctx.filesDir, z2.name, "asset-2")

        val list = RestoreTransactionJournal.listUnresolved(ctx.filesDir)
        assertEquals(2, list.size)
        assertTrue(list.any { it.txId == tx1.txId && it.phase == RestoreTransactionJournal.PHASE_ROLLBACK_FAILED })
        assertTrue(list.any { it.txId == tx2.txId && it.phase == RestoreTransactionJournal.PHASE_IN_PROGRESS })

        BackupRecoveryCleanup.pruneOldRecoveryZips(ctx.filesDir, keepCount = 1)
        assertTrue("tx1 recovery zip must stay protected", z1.isFile)
        assertTrue("tx2 recovery zip must stay protected", z2.isFile)
        assertFalse("extra older unprotected zip z3 should prune under keepCount=1", z3.isFile)
        assertTrue("newest zip z4 kept under keepCount=1", z4.isFile)

        val repo = MinusOneRepository(Wave2ControllablePrefs())
        val store = NativeBackupStore(ctx, repo)
        val payload = DecodedNativeBackup(NativeBackupPayload(GlobalMinusOneState()), emptyMap())
        assertThrows(IllegalStateException::class.java) { store.restore(payload) }

        assertTrue(RestoreTransactionJournal.dismissUnresolved(ctx.filesDir, tx1.txId))
        assertEquals(1, RestoreTransactionJournal.listUnresolved(ctx.filesDir).size)
        assertTrue(RestoreTransactionJournal.dismissUnresolved(ctx.filesDir, tx2.txId))
        assertTrue(RestoreTransactionJournal.listUnresolved(ctx.filesDir).isEmpty())
    }

    @Test
    fun `w2_05 transfer stash persists asynchronously in order and surfaces commit failures`() = withTempDir { dir ->
        val failCommits = AtomicBoolean(false)
        val ctx = fakeContext(dir, failCommits)
        TransferStashStore.ensureLoaded(ctx, 1_000L)
        assertTrue(TransferStashStore.addText(ctx, "first"))
        assertTrue(TransferStashStore.addText(ctx, "second"))
        val firstId = TransferStashStore.items.value.last().id
        TransferStashStore.togglePin(ctx, firstId)
        TransferStashStore.setBurnAfterRead(ctx, true)
        assertEquals(2, TransferStashStore.items.value.size)

        flushTransferStashPersistenceForTest()
        assertNull(TransferStashStore.lastPersistError.value)
        resetTransferStashStoreForTest()
        TransferStashStore.ensureLoaded(ctx, 1_100L)
        assertEquals(2, TransferStashStore.items.value.size)
        assertTrue(TransferStashStore.burnAfterRead.value)

        failCommits.set(true)
        assertEquals(StashWriteOutcome.PERSIST_FAILED, addTextToStashWithResult(ctx, "will_fail_disk"))
        assertFalse(TransferStashStore.addText(ctx, "will_fail_disk_2"))
        assertEquals(2, TransferStashStore.items.value.size)
        assertNotNull(TransferStashStore.lastPersistError.value)
    }

    @Test
    fun `w2_07 countdown timer pauses periodic polling when panel is collapsed`() {
        assertNull(resolveCountdownTickDelayMs(running = false, expanded = true, remainingMs = 5_000L))
        assertEquals(400L, resolveCountdownTickDelayMs(running = true, expanded = true, remainingMs = 5_000L))
        assertEquals(5_000L, resolveCountdownTickDelayMs(running = true, expanded = false, remainingMs = 5_000L))
        assertEquals(50L, resolveCountdownTickDelayMs(running = true, expanded = false, remainingMs = 10L))
        assertEquals(0L, resolveCountdownTickDelayMs(running = true, expanded = false, remainingMs = 0L))
    }

    @Test
    fun `w2_08 scenario signal probe skips battery and bluetooth binder IPC when unneeded`() = withTempDir { dir ->
        val ctx = fakeContext(dir)
        val batteryCalls = AtomicInteger(0)
        val btCalls = AtomicInteger(0)

        // Disabled or LANDSCAPE/NIGHT-only or unrelated-package rules must not probe battery or BT.
        val nonIpcRules = listOf(
            ScenarioModeItem("com.other.app", "Other", systemCondition = ScenarioSystemCondition.CHARGING, enabled = true),
            ScenarioModeItem("com.game", "Disabled", systemCondition = ScenarioSystemCondition.BLUETOOTH_AUDIO, enabled = false),
            ScenarioModeItem("com.game", "Landscape", systemCondition = ScenarioSystemCondition.LANDSCAPE, enabled = true)
        )
        val sig1 = ScenarioSignalProbe.readSignals(
            ctx,
            foregroundPackage = "com.game",
            rules = nonIpcRules,
            probeCharging = { batteryCalls.incrementAndGet(); true },
            probeBluetoothAudio = { btCalls.incrementAndGet(); true },
            probeLandscape = { true }
        )
        assertEquals(0, batteryCalls.get())
        assertEquals(0, btCalls.get())
        assertTrue(sig1.isLandscape)
        assertFalse(sig1.isCharging)

        val globalChargingRule = listOf(
            ScenarioModeItem("", "Charging", systemCondition = ScenarioSystemCondition.CHARGING, enabled = true)
        )
        val sig2 = ScenarioSignalProbe.readSignals(
            ctx,
            foregroundPackage = "com.game",
            rules = globalChargingRule,
            probeCharging = { batteryCalls.incrementAndGet(); true },
            probeBluetoothAudio = { btCalls.incrementAndGet(); true },
            probeLandscape = { false }
        )
        assertEquals(1, batteryCalls.get())
        assertEquals(0, btCalls.get())
        assertTrue(sig2.isCharging)

        val mask = computeScenarioProbeMask(
            listOf(ScenarioModeItem("com.game", "BT", systemCondition = ScenarioSystemCondition.BLUETOOTH_AUDIO, enabled = true)),
            "com.game"
        )
        assertFalse(mask.needCharging)
        assertTrue(mask.needBluetoothAudio)

        val a11ySrc = repoFile(
            "app/src/main/java/com/example/globalminusone/service/GlobalAccessibilityService.kt"
        ).readText()
        assertFalse(a11ySrc.contains("SystemController"))
    }

    @Test
    fun `w2_09 root directory listing uses batched stat tolerant of vanished entries`() {
        val cmd = rootReadCommand(RootReadRequest.ListDirectory("/data/local/tmp"))
        assertTrue(cmd.contains("GMO_BATCH_V1"))
        assertTrue(cmd.contains("stat -c"))
        assertFalse(cmd.contains("|| exit 74"))

        // Hex modes: 81a4 regular file, 41ed directory, a1ff symlink.
        val rs = "\u001e"
        val us = "\u001f"
        val payload = "GMO_BATCH_V1\u0000" +
            rs + "81a4 42 1700000000" + us + "/data/local/a b.txt\n" +
            rs + "41ed 0 1700000100" + us + "/data/local/sub dir\n" +
            rs + "a1ff 12 1700000200" + us + "/data/local/sym\n" +
            rs + "GMO_BATCH_END\u0000"
        val entries = decodeRootListing(payload.toByteArray(Charsets.UTF_8)) { "text/plain" }
        assertEquals(3, entries.size)
        assertEquals("a b.txt", entries[0].name)
        assertEquals(42L, entries[0].size)
        assertFalse(entries[0].isDirectory)
        assertEquals("sub dir", entries[1].name)
        assertTrue(entries[1].isDirectory)
        assertEquals("sym", entries[2].name)
        assertNotNull(entries[2].blockedReason)

        // Truncated response without GMO_BATCH_END must fail cleanly.
        val truncated = "GMO_BATCH_V1\u0000${rs}81a4 42 1700000000${us}/data/local/x"
        assertThrows(IllegalStateException::class.java) {
            decodeRootListing(truncated.toByteArray(Charsets.UTF_8)) { "text/plain" }
        }
    }

    @Test
    fun `w2_10 and w2_11 clock timezone formatting and storage SAF vs all-files permission rows`() {
        val utc = formatClockForTimeZone(0L, TimeZone.getTimeZone("UTC"))
        val shanghai = formatClockForTimeZone(0L, TimeZone.getTimeZone("Asia/Shanghai"))
        assertEquals("00:00", utc.first)
        assertEquals("08:00", shanghai.first)

        val safOnlyR = resolveStoragePermissionRows(
            sdkInt = Build.VERSION_CODES.R,
            fileCapability = FileAccessCapability.SAF_READ_ONLY,
            safCapability = FileAccessCapability.SAF_READ_ONLY
        )
        assertEquals(2, safOnlyR.size)
        assertEquals(StoragePermissionRoute.SAF_DIRECTORY_PICKER, safOnlyR[0].route)
        assertTrue(safOnlyR[0].title.contains("SAF 只读"))
        assertTrue(safOnlyR[0].granted)
        assertEquals(StoragePermissionRoute.MANAGE_ALL_FILES, safOnlyR[1].route)
        assertFalse(safOnlyR[1].granted)

        val allFilesPlusSafRw = resolveStoragePermissionRows(
            sdkInt = Build.VERSION_CODES.R,
            fileCapability = FileAccessCapability.ALL_FILES,
            safCapability = FileAccessCapability.SAF_READ_WRITE
        )
        assertTrue(allFilesPlusSafRw[0].title.contains("SAF 可读写"))
        assertEquals(StoragePermissionRoute.SAF_DIRECTORY_PICKER, allFilesPlusSafRw[0].route)
        assertTrue(allFilesPlusSafRw[1].granted)
        assertEquals(StoragePermissionRoute.MANAGE_ALL_FILES, allFilesPlusSafRw[1].route)

        val legacyQ = resolveStoragePermissionRows(
            sdkInt = Build.VERSION_CODES.Q,
            fileCapability = FileAccessCapability.NONE,
            safCapability = FileAccessCapability.NONE
        )
        assertEquals(1, legacyQ.size)
        assertEquals(StoragePermissionRoute.SAF_DIRECTORY_PICKER, legacyQ[0].route)
        assertFalse(legacyQ[0].granted)
    }

    @Test
    fun `w2_04 and w2_06 main-thread listInstalled and KeyStore destination run on Dispatchers IO`() {
        val paths = listOf(
            "app/src/main/java/com/example/globalminusone/ui/panel/tools/AppUsageDetailPod.kt",
            "app/src/main/java/com/example/globalminusone/ui/settings/NativeBackupEntry.kt",
            "app/src/main/java/com/example/globalminusone/ui/settings/CustomCardManagerEntry.kt",
            "app/src/main/java/com/example/globalminusone/ui/panel/customcard/CustomCardEditorSection.kt"
        )
        paths.forEach { rel ->
            val src = repoFile(rel).readText()
            assertTrue("$rel should offload via Dispatchers.IO", src.contains("Dispatchers.IO"))
            assertFalse("$rel must not remember { store.listInstalled()", src.contains("remember(storeRevision) { store.listInstalled()"))
            assertFalse("$rel must not remember { describeUsageAiDestination", src.contains("remember(assistantConfig) { describeUsageAiDestination"))
        }
    }

    @Test
    fun `qodo r1 regression stash keeps cache file on failed remove commit and root listing preserves trailing newline`() = withTempDir { dir ->
        val failCommits = AtomicBoolean(false)
        val ctx = fakeContext(dir, failCommits)
        TransferStashStore.ensureLoaded(ctx)
        val cacheFile = File(TransferStashStore.stashCacheDir(ctx), "sample.bin").apply { writeText("payload") }
        assertTrue(TransferStashStore.addUri(ctx, "file://${cacheFile.absolutePath}", "sample.bin", localCachePath = cacheFile.absolutePath))
        flushTransferStashPersistenceForTest()
        val id = TransferStashStore.items.value.single().id

        failCommits.set(true)
        TransferStashStore.remove(ctx, id)
        flushTransferStashPersistenceForTest()
        assertNotNull(TransferStashStore.lastPersistError.value)
        assertTrue("Cache file must stay intact when commit fails", cacheFile.exists())

        val rs = "\u001e"
        val us = "\u001f"
        val cmd = rootReadCommand(RootReadRequest.ListDirectory("/data/local/tmp"))
        assertTrue(cmd.contains("case \"\$p\" in"))
        val payload = "GMO_BATCH_V1\u0000" +
            rs + "81a4 10 1700000000" + us + "/data/local/evil\n\n" +
            rs + "81a4 10 1700000000" + us + "/data/local/ok.txt\n" +
            rs + "GMO_BATCH_END\u0000"
        val entries = decodeRootListing(payload.toByteArray(Charsets.UTF_8)) { "text/plain" }
        assertEquals(2, entries.size)
        assertEquals("/data/local/evil\n", entries[0].location.path)
        assertNotNull(entries[0].blockedReason)
        assertEquals("/data/local/ok.txt", entries[1].location.path)
        assertNull(entries[1].blockedReason)
    }
}
