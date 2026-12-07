package com.example.globalminusone

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import com.example.globalminusone.data.CURRENT_STATE_SCHEMA_VERSION
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.backup.BackupManifest
import com.example.globalminusone.data.backup.BackupRecoveryCleanup
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator
import com.example.globalminusone.data.backup.WebDavHttpException
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.customcard.CustomCardFileOps
import com.example.globalminusone.data.storage.AtomicStateFileStore
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.data.storage.UnsupportedFutureSchemaException
import com.example.globalminusone.screenassistant.AccessibilityScreenSnapshot
import com.example.globalminusone.screenassistant.BreenoLaunchOutcome
import com.example.globalminusone.screenassistant.ExtractedSubImageCandidate
import com.example.globalminusone.screenassistant.ScreenCaptureHub
import com.example.globalminusone.service.capture.CaptureSurfaceState
import com.example.globalminusone.service.capture.CapturedFrame
import com.example.globalminusone.service.capture.OverlayCaptureBackend
import com.example.globalminusone.service.capture.OverlayCaptureConfig
import com.example.globalminusone.service.capture.OverlayCaptureSession
import com.example.globalminusone.service.capture.OverlayCaptureSettings
import com.example.globalminusone.service.capture.OverlayCaptureUi
import com.example.globalminusone.service.capture.OverlayScreenCapturePipeline
import com.example.globalminusone.service.overlay.extractNotificationVerificationCodeFromFields
import com.example.globalminusone.system.agent.SelfAgentLayoutExtraExecutors
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.agent.SelfAgentSessionPersistQueue
import com.example.globalminusone.system.agent.SelfAgentSessionStore
import com.example.globalminusone.system.agent.WebDavUploadApprovalGuard
import com.example.globalminusone.system.customcard.CustomCardImageLoader
import com.example.globalminusone.system.launch.QuickActionIntentGuard
import com.example.globalminusone.system.privilege.RootExecutor
import com.example.globalminusone.system.privilege.RootProcessOutcome
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.ShizukuUserServiceClient
import com.example.globalminusone.system.privilege.UserRootSession
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class V2300ScreenAssistantStabilityAndAuditFixTest {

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

    private class RecordingPrefs : SharedPreferences {
        private val data = ConcurrentHashMap<String, Any>()
        val getStringCalls = AtomicInteger(0)

        override fun getAll(): MutableMap<String, *> = HashMap(data)
        override fun getString(key: String?, defValue: String?): String? {
            getStringCalls.incrementAndGet()
            return data[key] as? String ?: defValue
        }

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = key != null && data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val updates = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = put(key, value)
            override fun putStringSet(key: String?, values: MutableSet<String>?) = put(key, values?.toSet())
            override fun putInt(key: String?, value: Int) = put(key, value)
            override fun putLong(key: String?, value: Long) = put(key, value)
            override fun putFloat(key: String?, value: Float) = put(key, value)
            override fun putBoolean(key: String?, value: Boolean) = put(key, value)
            override fun remove(key: String?) = put(key, null)
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) data.clear()
                updates.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }

            private fun put(key: String?, value: Any?): SharedPreferences.Editor = apply {
                updates[requireNotNull(key)] = value
            }
        }
    }

    private class FakeAppContext(
        private val pkg: String = "com.example.globalminusone"
    ) : ContextWrapper(null) {
        private val prefsMap = ConcurrentHashMap<String, RecordingPrefs>()

        override fun getApplicationContext(): Context = this
        override fun getPackageName(): String = pkg
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            prefsMap.computeIfAbsent(name) { RecordingPrefs() }

        fun prefs(name: String): RecordingPrefs = prefsMap.computeIfAbsent(name) { RecordingPrefs() }
    }

    @Test
    fun `R5-02 shizuku user service client coalesces concurrent binds and isolates cancellation by generation`() = runBlocking {
        val binds = AtomicInteger(0)
        val unbinds = AtomicInteger(0)
        val capturedConns = CopyOnWriteArrayList<ServiceConnection>()
        val firstBindIssued = CompletableDeferred<Unit>()
        val client = ShizukuUserServiceClient(
            serviceClassName = "FakeService",
            tag = "test",
            processSuffix = "priv",
            version = 11,
            connectTimeoutMs = 5_000L,
            failureCooldownMs = 0L,
            clockMs = { 100L },
            bindAction = { _, conn ->
                binds.incrementAndGet()
                capturedConns += conn
                firstBindIssued.complete(Unit)
            },
            unbindAction = { _, _ ->
                unbinds.incrementAndGet()
            },
            mainDispatcherProvider = { Dispatchers.Unconfined }
        )
        val ctx = FakeAppContext()

        val caller1 = async { client.connect(ctx) }
        val caller2 = async { client.connect(ctx) }
        firstBindIssued.await()
        assertEquals(1, binds.get())

        // Cancelling caller1 must NOT teardown the shared pending bind for caller2.
        caller1.cancelAndJoin()
        assertEquals(0, unbinds.get())

        val liveBinder = FakeBinder(alive = true)
        capturedConns.single().onServiceConnected(ComponentName("com.example.globalminusone", "FakeService"), liveBinder)
        assertSame(liveBinder, caller2.await())
        assertSame(liveBinder, client.peekLiveBinder())
        assertEquals(0, unbinds.get())

        // Close generation 1, open generation 2, and verify late gen-1 callback unbinds itself without disturbing gen-2.
        client.close()
        assertEquals(1, unbinds.get())
        val gen2Connect = async { client.connect(ctx) }
        delay(20L)
        assertEquals(2, binds.get())
        val gen2Binder = FakeBinder(alive = true)
        capturedConns[1].onServiceConnected(ComponentName("com.example.globalminusone", "FakeService"), gen2Binder)
        assertSame(gen2Binder, gen2Connect.await())

        val staleBinder = FakeBinder(alive = true)
        capturedConns[0].onServiceConnected(ComponentName("com.example.globalminusone", "FakeService"), staleBinder)
        assertSame(gen2Binder, client.peekLiveBinder())
        assertEquals(2, unbinds.get())
    }

    @Test
    fun `R5-04 pipeline delivers captured frame when optional enrichment cancels independently`() = runBlocking {
        val parentJob = SupervisorJob(coroutineContext[Job])
        val scope = CoroutineScope(coroutineContext + parentJob)
        try {
            var deliveredFrame: String? = null
            var recycleCalls = 0
            val enrichmentEntered = CompletableDeferred<Unit>()
            val backend = object : OverlayCaptureBackend<String, String> {
                override val sdkInt: Int = 35
                override val hasOverlayPermission: Boolean = true
                override val currentAccessibility: String = "a11y"
                override val supportsFastDeferredCapture: Boolean = true
                override suspend fun captureNativeFast(source: String): Pair<String?, Int> = "valid-pixels" to 0
                override suspend fun collectEnrichedSnapshot(
                    source: String?,
                    trackedPackage: String,
                    extraObstructions: List<ExtractedSubImageCandidate>,
                    config: OverlayCaptureConfig
                ): AccessibilityScreenSnapshot {
                    enrichmentEntered.complete(Unit)
                    throw CancellationException("enrichment aborted independently")
                }

                override suspend fun capturePrivileged(
                    baseSnapshot: AccessibilityScreenSnapshot,
                    extraObstructions: List<ExtractedSubImageCandidate>,
                    allowRootPrompt: Boolean
                ): CapturedFrame<String>? = null

                override fun captureNative(source: String, reply: (String?, Int) -> Unit) = reply("valid-pixels", 0)
                override fun isRecycled(frame: String): Boolean = false
                override fun recycle(frame: String) {
                    recycleCalls++
                }

                override suspend fun launchBreeno(allowPrivilegedShell: Boolean) = BreenoLaunchOutcome(true, false, "ok", emptyList())
            }
            val settings = object : OverlayCaptureSettings {
                override fun readCaptureConfig() = OverlayCaptureConfig(usePrivilegedCapture = false, rootModeEnabled = false)
                override fun trackedForegroundPackage() = "com.demo.app"
                override fun allowBreenoPrivilegedShell() = false
            }
            val ui = object : OverlayCaptureUi {
                override val destroying = false
                override val panelVisible = false
                override fun dismissCaptureTools() {}
                override fun prepareCaptureSurface() = CaptureSurfaceState(false, false, emptyList())
                override fun restoreCaptureSurface() {}
                override fun requestAccessibilityPermission(closePanel: Boolean) {}
                override fun animateClosePanel() {}
                override fun showMessage(message: String, long: Boolean) {}
                override fun reportCaptureFailure(failure: Throwable) {}
            }

            val pipeline = OverlayScreenCapturePipeline(scope, OverlayCaptureSession(), backend, settings, ui)
            val job = pipeline.captureWithEnrichment("全局识屏") { frame, _, _ ->
                deliveredFrame = frame
            }
            assertNotNull(job)
            job?.join()
            assertEquals("valid-pixels", deliveredFrame)
            assertEquals(0, recycleCalls)
        } finally {
            parentJob.cancelAndJoin()
        }
    }

    @Test
    fun `R5-01 R5-03 R5-05 service version bumped uiautomator fallback removed and root preserves timeout`() = runBlocking {
        assertTrue(ScreenCaptureHub.USER_SERVICE_VERSION >= 11)
        val projectSrc = listOf(
            File("src/main/java/com/example/globalminusone"),
            File("app/src/main/java/com/example/globalminusone")
        ).first { it.isDirectory }
        val shizukuJava = File(projectSrc, "screenassistant/ShizukuPrivilegedService.java").readText()
        assertFalse("Must not invoke uiautomator dump", shizukuJava.contains("uiautomator dump"))
        assertFalse("Must not call streamFallbackXml", shizukuJava.contains("streamFallbackXml"))
        assertFalse("Must not call no-arg connect()", shizukuJava.contains("UiAutomation.class.getDeclaredMethod(\"connect\")"))
        val supportJava = File(projectSrc, "screenassistant/ShizukuOcrProcessSupport.java").readText()
        val stopIdx = shizukuJava.indexOf("private void stopOcrDaemon(boolean graceful)")
        val lockIdx = shizukuJava.indexOf("synchronized (ocrLock)", stopIdx)
        val shutdownIdx = shizukuJava.indexOf("shutdownDaemon(", stopIdx)
        assertTrue(stopIdx > 0 && lockIdx > stopIdx && shutdownIdx > lockIdx)
        assertTrue(supportJava.contains("destroyForcibly()"))

        try {
            UserRootSession.resetForTests(
                probe = { "/system/bin/su" },
                executor = RootExecutor { req ->
                    val prefix = req.entryMarker?.let { "$it:0\n" }.orEmpty()
                    RootProcessOutcome(0, if (req.command.contains("id -u")) "0\n".toByteArray() else byteArrayOf(), prefix, timedOut = !req.command.contains("id -u"))
                }
            )
            assertTrue(UserRootSession.requestAuthorization().succeeded)
            assertNull(UserRootSession.dumpUiHierarchyXml())
            assertEquals(RootStatus.Granted, UserRootSession.status.value)
        } finally {
            UserRootSession.resetForTests()
        }
    }

    @Test
    fun `R6-01 inactive corrupt or future profile never hides valid root home layout`() {
        val validState = GlobalMinusOneState(
            schemaVersion = 2,
            pages = listOf(PageConfig(id = "home", name = "Main home")),
            profiles = listOf(
                ConfigProfile(
                    id = "future_unused",
                    name = "Future Unused",
                    stateJson = ConfigurationCodec.encode(GlobalMinusOneState(schemaVersion = 99))
                ),
                ConfigProfile(
                    id = "corrupt_unused",
                    name = "Corrupt Unused",
                    stateJson = "{\"schemaVersion\":\"bad_type\",\"pages\":[]}"
                )
            )
        )
        val decoded = ConfigurationCodec.decodeValidatedState(ConfigurationCodec.encode(validState))
        assertEquals(CURRENT_STATE_SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals("Main home", decoded.pages.single().name)
        assertEquals(2, decoded.profiles.size)

        val rootFuture = ConfigurationCodec.encode(GlobalMinusOneState(schemaVersion = 99))
        assertThrows(UnsupportedFutureSchemaException::class.java) {
            ConfigurationCodec.decodeValidatedState(rootFuture)
        }
    }

    @Test
    fun `R4-10 quick action guard blocks private fileprovider authority and obfuscated schemes`() {
        val pkg = "com.example.globalminusone"
        assertThrows(IllegalArgumentException::class.java) {
            QuickActionIntentGuard.validateUriAndAuthority(pkg, "content://$pkg.files/secret.txt", "content", "$pkg.files")
        }
        // Unrelated external provider starting with "<pkg>." is allowed at lexical layer (resolved via PackageManager on device).
        QuickActionIntentGuard.validateUriAndAuthority(pkg, "content://$pkg.addon/item", "content", "$pkg.addon")
        assertThrows(IllegalArgumentException::class.java) {
            QuickActionIntentGuard.validateUriAndAuthority(pkg, "intent:#Intent;scheme=file;end", "file", null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            QuickActionIntentGuard.validateUriAndAuthority(pkg, "intent:#Intent;scheme=content;end", "content", "$pkg.files")
        }
        QuickActionIntentGuard.validateUriAndAuthority(pkg, "https://example.com/path?token=1", "https", "example.com")
        QuickActionIntentGuard.validateUriAndAuthority(pkg, "weixin://dl/scan", "weixin", "dl")

        val redacted = QuickActionIntentGuard.redactUriForLog("https://alice:secretPass@dav.example.com/dir?token=xyz")
        assertFalse(redacted.contains("secretPass"))
        assertFalse(redacted.contains("token=xyz"))
        assertTrue(redacted.contains("dav.example.com"))
    }

    @Test
    fun `R5-06 failed writeSync preserves prior scheduled pending state for subsequent flush`() {
        val sandbox = Files.createTempDirectory("gmo_atomic_store_").toFile()
        try {
            val stateFile = File(sandbox, "state.json")
            val blockingTempDir = File(sandbox, "state.json.tmp")
            val store = AtomicStateFileStore(targetFile = stateFile, debounceMs = 60_000L)

            store.scheduleWrite("v1-accepted")
            assertTrue(blockingTempDir.mkdirs())
            assertFalse(store.writeSync("v2-failed"))
            assertTrue(blockingTempDir.deleteRecursively())

            assertTrue(store.flushBlocking())
            assertEquals("v1-accepted", store.readDiskRawDirectly())

            // Undeletable backup directory blocks deleteSync instead of returning false-success.
            val blockingBakDir = File(sandbox, "state.json.bak").apply { mkdirs() }
            File(blockingBakDir, "nonempty.txt").writeText("lock")
            assertFalse(store.deleteSync())
            assertTrue(blockingBakDir.deleteRecursively())
            assertTrue(store.deleteSync())
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun `R5-07 corrupt or interrupted zips never evict oldest valid readable recovery zip`() {
        val filesDir = Files.createTempDirectory("gmo_recovery_prune_").toFile()
        try {
            val recoveryDir = File(filesDir, "native-backup-recovery").apply { mkdirs() }
            val validZip = File(recoveryDir, "before-001.zip")
            val cfgBytes = "{\"state\":{}}".toByteArray(Charsets.UTF_8)
            val manifestBytes = NativeBackupCodec.json.encodeToString(
                BackupManifest.serializer(),
                BackupManifest(hashes = mapOf("configuration.json" to NativeBackupCodec.sha256(cfgBytes)))
            ).toByteArray(Charsets.UTF_8)
            ZipOutputStream(validZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(manifestBytes)
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("configuration.json"))
                zos.write(cfgBytes)
                zos.closeEntry()
            }
            validZip.setLastModified(1_700_000_001_000L)

            for (i in 2..6) {
                val bad = File(recoveryDir, "before-00$i.zip")
                bad.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
                bad.setLastModified(1_700_000_000_000L + i * 10_000L)
            }
            val staleTmp = File(recoveryDir, "before-999.zip.tmp").apply {
                writeText("partial")
                setLastModified(System.currentTimeMillis() - 600_000L)
            }
            val activeTmp = File(recoveryDir, "before-998.zip.tmp").apply { writeText("in-progress") }

            val kept = BackupRecoveryCleanup.pruneOldRecoveryZips(filesDir, keepCount = 5)
            assertFalse(staleTmp.exists())
            assertTrue(activeTmp.exists())
            assertTrue(validZip.exists())
            assertEquals(listOf(validZip.name), kept.map { it.name })
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun `R4-32 orphaned card recovery restores from backup when target lacks manifest`() {
        val rootDir = Files.createTempDirectory("gmo_card_recovery_").toFile()
        try {
            val brokenTarget = File(rootDir, "user.card").apply { mkdirs() }
            File(brokenTarget, "partial.tmp").writeText("half")
            val backupDir = File(rootDir, "user.card.backup-${UUID.randomUUID()}").apply { mkdirs() }
            File(backupDir, "manifest.json").writeText("{\"id\":\"user.card\",\"restored\":true}")

            CustomCardFileOps.recoverOrphanedCardDirs(rootDir)
            val restoredManifest = File(rootDir, "user.card/manifest.json")
            assertTrue(restoredManifest.isFile)
            assertTrue(restoredManifest.readText().contains("restored"))
            assertFalse(backupDir.exists())
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun `R4-17 webdav client preserves WebDavHttpException through runCatchingIo`() = runBlocking {
        val handle = startLoopbackHttpServer(useLoopbackInetAddress = true) { server ->
            server.createContext("/") { ex ->
                ex.requestBody.use { it.readBytes() }
                ex.responseHeaders.add("Connection", "close")
                ex.sendResponseHeaders(403, -1)
                ex.close()
            }
        }
        val server = handle.server
        try {
            val ctx = FakeAppContext()
            val repo = MinusOneRepository(ctx.getSharedPreferences("repo", Context.MODE_PRIVATE))
            val cfg = WebDavSyncConfig(
                serverUrl = "http://127.0.0.1:${server.address.port}/dav",
                remotePath = "backup.enc",
                encryptionPassphrase = "secret-passphrase"
            )
            val result = WebDavSyncClient.uploadEncryptedSnapshot(
                context = ctx,
                repository = repo,
                config = cfg,
                forceOverwrite = true,
                preCapturedSnapshot = NativeBackupPayload(state = GlobalMinusOneState()) to byteArrayOf(1, 2, 3)
            )
            assertTrue(result.isFailure)
            val err = result.exceptionOrNull()
            assertTrue("Expected WebDavHttpException, got ${err?.javaClass}", err is WebDavHttpException)
            assertEquals(403, (err as WebDavHttpException).statusCode)
            assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(err))
        } finally {
            handle.stop()
        }
    }

    @Test
    fun `R4-30 leader cancellation in image loader wakes active waiter for retry instead of returning null`() = runBlocking {
        CustomCardImageLoader.resetRateLimitsForTest()
        try {
            val calls = AtomicInteger(0)
            val leaderEntered = CompletableDeferred<Unit>()
            val waiterReady = CompletableDeferred<Unit>()
            val leaderJob = launch {
                CustomCardImageLoader.fetchDeduplicated("shared-key", "card-x", cachedLookup = { null }) {
                    calls.incrementAndGet()
                    leaderEntered.complete(Unit)
                    awaitCancellation()
                }
            }
            leaderEntered.await()
            val waiterJob = async {
                waiterReady.complete(Unit)
                CustomCardImageLoader.fetchDeduplicated("shared-key", "card-x", cachedLookup = { null }) {
                    calls.incrementAndGet()
                    null
                }
            }
            waiterReady.await()
            delay(20L)
            leaderJob.cancelAndJoin()
            waiterJob.await()
            assertEquals(2, calls.get())
        } finally {
            CustomCardImageLoader.resetRateLimitsForTest()
        }
    }

    @Test
    fun `R4-18 agent background notice keeps foreground snapshot intact preserves rollback and prunes read tracking`() = runBlocking {
        val ctx = FakeAppContext()
        val sessionsFlow = MutableStateFlow<List<AgentSessionSummary>>(emptyList())
        val sid = "session-${UUID.randomUUID()}"
        val confirmMsg = AgentChatUiMessage(id = 1L, role = AgentMessageRole.ASSISTANT, text = "confirm card", actionsConfirmed = true)
        SelfAgentSessionStore.saveSession(ctx, sid, listOf(confirmMsg), updateActiveId = true)

        val fgTicket = SelfAgentSessionPersistQueue.nextTicket(sid)
        val fgMsgs = listOf(
            confirmMsg,
            AgentChatUiMessage(id = 2L, role = AgentMessageRole.USER, text = "follow-up")
        )
        val notice = AgentChatUiMessage(id = 9L, role = AgentMessageRole.SYSTEM_NOTICE, text = "batch rolled back")
        SelfAgentSessionPersistQueue.appendNoticeToBackgroundSession(
            context = ctx,
            sessionId = sid,
            notice = notice,
            sessionsFlow = sessionsFlow,
            rollbackConfirmedMessageId = 1L
        )
        SelfAgentSessionPersistQueue.persistOrdered(ctx, sid, fgMsgs, fgTicket, sessionsFlow)

        val persisted = SelfAgentSessionStore.loadState(ctx).second.first { it.id == sid }.messages
        assertEquals(listOf(1L, 2L, 9L), persisted.map { it.id })
        assertFalse(persisted.first { it.id == 1L }.actionsConfirmed)

        // Next foreground persist must not perform extra loadState read once notice IDs are pruned.
        val prefs = ctx.prefs("gmo_ai_agent_sessions_v1")
        val readsBefore = prefs.getStringCalls.get()
        val nextTicket = SelfAgentSessionPersistQueue.nextTicket(sid)
        SelfAgentSessionPersistQueue.persistOrdered(
            ctx, sid, fgMsgs + notice, nextTicket, sessionsFlow
        )
        assertEquals(1, prefs.getStringCalls.get() - readsBefore)
    }

    @Test
    fun `R5-11 regenerateLastReply preserves image-only history when screenshot cache is gone`() = runBlocking {
        val ctx = FakeAppContext()
        val repo = MinusOneRepository(ctx.getSharedPreferences("repo_regen", Context.MODE_PRIVATE))
        SelfAgentOrchestrator.startNewSession(ctx)
        val field = Class.forName("com.example.globalminusone.system.agent.SelfAgentOrchestratorKt")
            .getDeclaredField("_messages").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(null) as MutableStateFlow<List<AgentChatUiMessage>>
        val imageUser = AgentChatUiMessage(id = 10L, role = AgentMessageRole.USER, text = "", attachment = null)
        val reply = AgentChatUiMessage(id = 11L, role = AgentMessageRole.ASSISTANT, text = "old analysis")
        flow.value = listOf(imageUser, reply)

        SelfAgentOrchestrator.regenerateLastReply(ctx, repo)
        val after = SelfAgentOrchestrator.messages.value
        assertEquals(3, after.size)
        assertEquals(10L, after[0].id)
        assertEquals(11L, after[1].id)
        assertEquals(AgentMessageRole.SYSTEM_NOTICE, after[2].role)
    }

    @Test
    fun `R5-20 R4-21 field-isolated OTP extraction and WebDAV approval generation guard`() {
        assertNull(extractNotificationVerificationCodeFromFields(listOf("验证码", "281828 是订单编号")))
        assertEquals("281828", extractNotificationVerificationCodeFromFields(listOf("支付通知", "您的验证码为 281828，5分钟内有效")))

        val ctx = FakeAppContext()
        val davPrefs = ctx.prefs("gmo_webdav_sync_v1")
        davPrefs.edit()
            .putString("server_url", "https://dav.example.com/dav")
            .putString("remote_path", "/snap.enc")
            .putString("username", "alice")
            .apply()
        val meta = WebDavSyncCredentialsStore.loadTargetMetadataFast(ctx)
        assertEquals("https://dav.example.com/dav", meta.serverUrl)
        assertEquals("/snap.enc", meta.remotePath)
        assertEquals("alice", meta.username)

        val approved = WebDavUploadApprovalGuard.attachApprovedTarget(meta, buildJsonObject {})
        val liveCfg = WebDavSyncConfig(serverUrl = meta.serverUrl, remotePath = meta.remotePath, username = meta.username)
        WebDavUploadApprovalGuard.verifyApprovedTarget(liveCfg, approved, meta.configGeneration)
        assertThrows(IllegalStateException::class.java) {
            WebDavUploadApprovalGuard.verifyApprovedTarget(liveCfg, approved, meta.configGeneration + 1L)
        }
        assertTrue(SelfAgentLayoutExtraExecutors.describeWebDavUploadStageOp(null, meta).contains("dav.example.com (/snap.enc)"))
    }
}
