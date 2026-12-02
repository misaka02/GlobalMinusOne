package com.example.globalminusone

import android.content.SharedPreferences
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.AppearanceConfig
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.FileBrowserConfig
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.backup.WebDavMkcolSocketClient
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.state.profilesSliceFlow
import com.example.globalminusone.data.state.restoreGuardSliceFlow
import com.example.globalminusone.data.state.selectSlice
import com.example.globalminusone.data.state.settingsThemeSliceFlow
import com.example.globalminusone.data.state.toPanelRenderSnapshot
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.data.storage.ConfigurationStore
import com.example.globalminusone.service.overlay.captureWithInspectionRetry
import com.example.globalminusone.service.overlay.isInputMethodPackageName
import com.example.globalminusone.service.overlay.isTrackableForegroundPackage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class V2130ArchitectureAndStorageTest {

    private class ThreadSafeTestPrefs(initial: Map<String, Any?> = emptyMap()) : SharedPreferences {
        private val lock = Any()
        private val data = initial.toMutableMap()

        override fun getAll(): MutableMap<String, *> = synchronized(lock) { data.toMutableMap() }
        override fun getString(key: String?, defValue: String?): String? =
            synchronized(lock) { data[key] as? String ?: defValue }
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            synchronized(lock) {
                @Suppress("UNCHECKED_CAST")
                (data[key] as? Set<String>)?.toMutableSet() ?: defValues
            }
        override fun getInt(key: String?, defValue: Int): Int = synchronized(lock) { data[key] as? Int ?: defValue }
        override fun getLong(key: String?, defValue: Long): Long = synchronized(lock) { data[key] as? Long ?: defValue }
        override fun getFloat(key: String?, defValue: Float): Float = synchronized(lock) { data[key] as? Float ?: defValue }
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            synchronized(lock) { data[key] as? Boolean ?: defValue }
        override fun contains(key: String?): Boolean = synchronized(lock) { data.containsKey(key) }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = record(key, value)
            override fun putStringSet(key: String?, values: MutableSet<String>?) = record(key, values?.toSet())
            override fun putInt(key: String?, value: Int) = record(key, value)
            override fun putLong(key: String?, value: Long) = record(key, value)
            override fun putFloat(key: String?, value: Float) = record(key, value)
            override fun putBoolean(key: String?, value: Boolean) = record(key, value)
            override fun remove(key: String?) = record(key, null)
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() = synchronized(lock) {
                if (clearAll) data.clear()
                pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
            private fun record(key: String?, value: Any?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
        }
    }

    private fun withTempDir(block: (File) -> Unit) {
        val base = File("build/tmp/v2130-tests").apply { mkdirs() }.toPath()
        val dir = Files.createTempDirectory(base, "store-").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `state slices deduplicate unrelated updates across domains`() = runBlocking {
        val initial = GlobalMinusOneState(
            pages = listOf(PageConfig(id = "p1", name = "One")),
            profiles = listOf(ConfigProfile(id = "prof1", name = "P1")),
            activeProfileId = "prof1"
        )
        val flow = MutableStateFlow(initial)
        val collected = mutableListOf<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            flow.selectSlice { it.advancedConfig.batteryCurrentUnitMode.name }
                .take(2)
                .toList(collected)
        }
        flow.value = initial.copy(currentPageIndex = 2, noteText = "changed", fileBrowserConfig = FileBrowserConfig(showHidden = true))
        yield()
        assertEquals(listOf("AUTO"), collected)
        flow.value = initial.copy(
            advancedConfig = initial.advancedConfig.copy(
                batteryCurrentUnitMode = com.example.globalminusone.data.BatteryCurrentUnitMode.MICRO_AMP
            )
        )
        withTimeout(5_000L) { job.join() }
        assertEquals(listOf("AUTO", "MICRO_AMP"), collected)

        val renderA = initial.toPanelRenderSnapshot()
        val renderB = initial.copy(
            currentPageIndex = 3,
            profiles = emptyList(),
            activeProfileId = "other",
            fileBrowserConfig = FileBrowserConfig(showHidden = true),
            subPanelLibrary = listOf(SubPanelTemplate(id = "tpl1", name = "T"))
        ).toPanelRenderSnapshot()
        assertEquals(renderA, renderB)

        val repo = MinusOneRepository(ThreadSafeTestPrefs())
        val themeEmissions = async { repo.settingsThemeSliceFlow().take(1).toList() }.await()
        val guardEmissions = async { repo.restoreGuardSliceFlow().take(1).toList() }.await()
        val profilesEmissions = async { repo.profilesSliceFlow().take(1).toList() }.await()
        assertEquals(1, themeEmissions.size)
        assertEquals(AppearanceConfig().useDynamicColor, themeEmissions.first().useDynamicColor)
        assertFalse(guardEmissions.first().editMode)
        assertTrue(guardEmissions.first().restoreAllowed)
        assertTrue(profilesEmissions.first().profiles.isNotEmpty())
    }

    @Test
    fun `captureWithInspectionRetry retries once when windows empty and propagates cancellation`() = runBlocking {
        var reads = 0
        val delays = mutableListOf<Long>()
        val retried = captureWithInspectionRetry(
            justEnabledInspection = true,
            waitMs = 40L,
            hasWindows = { count: Int -> count > 0 },
            delayFn = { ms -> delays += ms }
        ) {
            reads++
            if (reads == 1) 0 else 2
        }
        assertEquals(2, retried)
        assertEquals(listOf(40L, 40L), delays)

        var cancelled = false
        try {
            captureWithInspectionRetry<Int>(
                justEnabledInspection = true,
                waitMs = 40L,
                hasWindows = { true },
                delayFn = { throw CancellationException("cancelled") },
                readPass = { 1 }
            )
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun `configuration store migrates legacy prefs, coalesces rapid writes, flushes, and handles corruption`() = withTempDir { dir ->
        val legacyState = GlobalMinusOneState(
            pages = listOf(PageConfig(id = "legacy", name = "Legacy")),
            noteText = "from-legacy"
        )
        val legacyRaw = ConfigurationCodec.encode(legacyState)
        val prefs = ThreadSafeTestPrefs(mapOf("state_json_v5" to legacyRaw))
        val stateFile = File(dir, "state_v5.json")
        val store = ConfigurationStore(prefs, stateFile = stateFile, debounceMs = 250L)

        val loaded = store.loadInitialState()
        assertFalse(loaded.corruptRecovered)
        assertEquals("from-legacy", loaded.state.noteText)
        assertTrue(stateFile.exists())
        assertTrue(prefs.getBoolean("state_v5_file_migrated", false))
        assertEquals(legacyRaw, prefs.getString("state_json_v5", null))

        val baseWrites = store.diskWriteCount()
        repeat(10) { idx ->
            assertTrue(store.accept(legacyState.copy(noteText = "burst-$idx")).isSuccess)
        }
        assertEquals("burst-9", ConfigurationCodec.decodeValidatedState(requireNotNull(store.readRaw())).noteText)
        assertEquals(baseWrites, store.diskWriteCount())
        assertTrue(store.flushBlocking())
        assertEquals(baseWrites + 1L, store.diskWriteCount())
        assertEquals("burst-9", ConfigurationCodec.decodeValidatedState(stateFile.readText(Charsets.UTF_8)).noteText)

        // Automatic background debounce settles multiple rapid writes into 1 disk commit without flushBlocking.
        val autoFile = File(dir, "auto-debounce.json")
        val autoStore = ConfigurationStore(ThreadSafeTestPrefs(), stateFile = autoFile, debounceMs = 40L)
        repeat(6) { idx ->
            assertTrue(autoStore.accept(legacyState.copy(noteText = "auto-$idx")).isSuccess)
        }
        val deadline = System.currentTimeMillis() + 2_000L
        while (autoStore.diskWriteCount() < 1L && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L)
        }
        assertEquals(1L, autoStore.diskWriteCount())
        assertEquals("auto-5", ConfigurationCodec.decodeValidatedState(autoFile.readText(Charsets.UTF_8)).noteText)

        // Pre-migration corrupt file falls back cleanly to valid legacy prefs.
        val fallbackDir = File(dir, "pre-mig").apply { mkdirs() }
        val fallbackFile = File(fallbackDir, "state_v5.json").apply { writeText("{corrupt", Charsets.UTF_8) }
        val preMigPrefs = ThreadSafeTestPrefs(mapOf("state_json_v5" to legacyRaw, "state_v5_file_migrated" to false))
        val preMigLoaded = ConfigurationStore(preMigPrefs, stateFile = fallbackFile, debounceMs = 60L).loadInitialState()
        assertFalse(preMigLoaded.corruptRecovered)
        assertEquals("from-legacy", preMigLoaded.state.noteText)
        assertTrue(preMigPrefs.getBoolean("state_v5_file_migrated", false))

        // Post-migration corrupt file enters safe recovery & preserves exact raw in backup.
        val postCorruptFile = File(dir, "post-corrupt.json").apply { writeText("{broken_file", Charsets.UTF_8) }
        val postPrefs = ThreadSafeTestPrefs(mapOf("state_v5_file_migrated" to true))
        val postStore = ConfigurationStore(postPrefs, stateFile = postCorruptFile, debounceMs = 60L)
        assertTrue(postStore.loadInitialState().corruptRecovered)
        val backup = postStore.ensureCorruptStateBackup()
        assertNotNull(backup)
        assertEquals("{broken_file", backup?.raw)

        // commitState and restoreRaw(null) operate synchronously and clear file cleanly.
        assertTrue(postStore.commitState(legacyState.copy(noteText = "committed")))
        assertEquals("committed", ConfigurationCodec.decodeValidatedState(postCorruptFile.readText(Charsets.UTF_8)).noteText)
        assertTrue(postStore.restoreRaw(null))
        assertFalse(postCorruptFile.exists())
        assertNull(postStore.readRaw())
    }

    @Test
    fun `repository with state file flushes pending edits before reload`() = withTempDir { dir ->
        val prefs = ThreadSafeTestPrefs()
        val stateFile = File(dir, "repo_state_v5.json")
        val repo1 = MinusOneRepository(prefs, stateFile = stateFile)
        repo1.updateNoteText("persisted-note")
        assertTrue(repo1.flushPendingPersistence())

        val repo2 = MinusOneRepository(prefs, stateFile = stateFile)
        assertEquals("persisted-note", repo2.state.value.noteText)
    }

    @Test
    fun `async debounced file write failure surfaces persistence error and recovers on flush`() = withTempDir { dir ->
        val blocker = File(dir, "blocked_parent").apply { writeText("regular-file", Charsets.UTF_8) }
        val stateFile = File(blocker, "state_v5.json")
        val prefs = ThreadSafeTestPrefs()
        val repo = MinusOneRepository(prefs, stateFile = stateFile)

        repo.updateNoteText("pending-after-io-error")
        val deadline = System.currentTimeMillis() + 2_500L
        while (repo.persistenceError.value == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L)
        }
        assertNotNull(repo.persistenceError.value)
        assertNotNull(repo.lastPersistenceFailure)

        assertTrue(blocker.delete())
        assertTrue(repo.flushPendingPersistence())
        assertNull(repo.persistenceError.value)

        val reloaded = MinusOneRepository(prefs, stateFile = stateFile)
        assertEquals("pending-after-io-error", reloaded.state.value.noteText)
    }

    @Test
    fun `ime segment filter preserves normal apps and webdav mkcol ignores oversized non-redirect headers`() {
        assertFalse(isInputMethodPackageName("com.example.timekeeper"))
        assertFalse(isInputMethodPackageName("com.prime.video"))
        assertFalse(isInputMethodPackageName("com.anime.player"))
        assertTrue(isTrackableForegroundPackage("com.example.globalminusone", "com.example.timekeeper"))

        assertTrue(isInputMethodPackageName("com.google.android.inputmethod.latin"))
        assertTrue(isInputMethodPackageName("com.vendor.ime"))
        assertTrue(isInputMethodPackageName("com.vendor.custom_ime"))
        assertFalse(isTrackableForegroundPackage("com.example.globalminusone", "com.vendor.ime"))
        assertFalse(isTrackableForegroundPackage("com.example.globalminusone", "com.android.systemui"))
        assertFalse(isTrackableForegroundPackage("com.example.globalminusone", "com.example.globalminusone"))

        val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val done = CountDownLatch(1)
        val worker = thread {
            try {
                server.accept().use { sock ->
                    sock.soTimeout = 3_000
                    val reader = sock.getInputStream().bufferedReader(Charsets.US_ASCII)
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val hugeHeader = "X-Huge: " + "a".repeat(12_000) + "\r\n"
                    val out = sock.getOutputStream()
                    out.write(("HTTP/1.1 201 Created\r\n" + hugeHeader + "Content-Length: 0\r\n\r\n").toByteArray(Charsets.US_ASCII))
                    out.flush()
                    done.await(3, TimeUnit.SECONDS)
                }
            } finally {
                runCatching { server.close() }
            }
        }
        try {
            val code = WebDavMkcolSocketClient.mkcol(
                dirUrl = URL("http://127.0.0.1:${server.localPort}/dav/test/"),
                basicAuthHeader = null,
                connectTimeoutMs = 3_000,
                readTimeoutMs = 3_000,
                proxySelector = null
            )
            assertEquals(201, code)
        } finally {
            done.countDown()
            worker.join(3_000)
        }
    }
}
