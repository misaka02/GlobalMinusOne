package com.example.globalminusone.customcard

import com.example.globalminusone.data.backup.WEB_DAV_PROVIDER_PRESETS
import com.example.globalminusone.data.backup.WebDavEncryptedArchiveCodec
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.buildWebDavHistorySnapshotPath
import com.example.globalminusone.data.backup.computeWebDavHistoryRotation
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.policy.QuickSearchResultKind
import com.example.globalminusone.data.policy.SpotlightCommandPolicy
import com.example.globalminusone.data.policy.matchUnifiedExtras
import com.example.globalminusone.data.policy.resolveSpotlightLocalActions
import com.example.globalminusone.data.policy.tryEvaluateSpotlightConverter
import com.example.globalminusone.system.customcard.CustomCardHostGateway
import com.example.globalminusone.system.customcard.DeclarativeHostActionExecutor
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomCardStorageConcurrencyAndSpotlightConverterTest {

    private fun withLocalTempDir(block: (File) -> Unit) {
        val dir = File("build/tmp/test-v2190-${UUID.randomUUID()}")
        dir.mkdirs()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun installStorageTestCard(store: CustomCardPackageStore, id: String) {
        val cardJson = """
            {
              "manifest": {
                "schemaVersion":1,"id":"$id","name":"原子存储测试",
                "version":"1.0.0","runtime":"DECLARATIVE","entry":"card.json",
                "permissions":["storage","clipboard.read"]
              },
              "spec":{"body":[{"type":"text","text":"ok"}]}
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        store.commitImport(store.inspectPackage(cardJson, "$id.gmocard.json").getOrThrow()).getOrThrow()
    }

    private fun runConcurrently(threads: Int, block: (Int) -> Unit) {
        val ready = CountDownLatch(threads)
        val go = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val errors = CopyOnWriteArrayList<Throwable>()
        val pool = Executors.newFixedThreadPool(threads)
        try {
            repeat(threads) { idx ->
                pool.execute {
                    ready.countDown()
                    go.await(5, TimeUnit.SECONDS)
                    runCatching { block(idx) }.onFailure { errors.add(it) }
                    done.countDown()
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            go.countDown()
            assertTrue(done.await(15, TimeUnit.SECONDS))
            if (errors.isNotEmpty()) throw errors.first()
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun concurrentStorageToggleWritesNeverOverwriteSiblingKeys() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            installStorageTestCard(store, "user.v219.toggle")
            val perms = setOf(CustomCardPermission.STORAGE)
            val emptyCtx = DeclarativeEvalContext()

            runConcurrently(8) { idx ->
                DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                    null, store, "user.v219.toggle", perms,
                    DeclarativeAction(type = "storage_toggle", key = "k$idx"), emptyCtx, null
                )
            }
            val saved = store.readStorage("user.v219.toggle")
            assertEquals(8, saved.size)
            for (idx in 0 until 8) {
                assertEquals("true", saved["k$idx"])
            }
        }
    }

    @Test
    fun concurrentStorageIncrementAccumulatesExactTotal() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            installStorageTestCard(store, "user.v219.inc")
            val perms = setOf(CustomCardPermission.STORAGE)
            val action = DeclarativeAction(type = "storage_inc", key = "hits", delta = 1.0)

            runConcurrently(20) {
                CustomCardHostGateway.executeStorageMutation(
                    store, "user.v219.inc", perms, action, DeclarativeEvalContext()
                )
            }
            assertEquals("20", store.readStorage("user.v219.inc")["hits"])
        }
    }

    @Test
    fun concurrentStorageListAddPreservesAllItemsAndRespectsCap() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            installStorageTestCard(store, "user.v219.list")
            val perms = setOf(CustomCardPermission.STORAGE)

            runConcurrently(16) { idx ->
                DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                    null, store, "user.v219.list", perms,
                    DeclarativeAction(type = "storage_list_add", key = "items", value = "item-$idx"),
                    DeclarativeEvalContext(), null
                )
            }
            val arr = Json.parseToJsonElement(store.readStorage("user.v219.list")["items"]!!) as JsonArray
            val values = arr.map { (it as JsonPrimitive).content }.toSet()
            assertEquals(16, values.size)
            for (idx in 0 until 16) assertTrue("item-$idx" in values)

            // Adding past the 50-item cap keeps newest 50 items safely.
            repeat(40) { extra ->
                DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                    null, store, "user.v219.list", perms,
                    DeclarativeAction(type = "storage_list_add", key = "items", value = "overflow-$extra"),
                    DeclarativeEvalContext(), null
                )
            }
            val capped = Json.parseToJsonElement(store.readStorage("user.v219.list")["items"]!!) as JsonArray
            assertEquals(50, capped.size)
        }
    }

    @Test
    fun mixedStorageSetAndListRemoveKeepUnrelatedKeysIntact() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            installStorageTestCard(store, "user.v219.mix")
            val perms = setOf(CustomCardPermission.STORAGE)
            store.writeStorage("user.v219.mix", mapOf("tags" to "[\"a\",\"b\",\"c\"]", "keep" to "yes")).getOrThrow()

            runConcurrently(6) { idx ->
                if (idx % 2 == 0) {
                    CustomCardHostGateway.executeStorageMutation(
                        store, "user.v219.mix", perms,
                        DeclarativeAction(type = "storage_set", key = "note$idx", value = "v$idx"),
                        DeclarativeEvalContext()
                    )
                } else {
                    DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                        null, store, "user.v219.mix", perms,
                        DeclarativeAction(type = "storage_list_remove", key = "tags", value = "a"),
                        DeclarativeEvalContext(), null
                    )
                }
            }
            val saved = store.readStorage("user.v219.mix")
            assertEquals("yes", saved["keep"])
            assertEquals("v0", saved["note0"])
            assertEquals("v2", saved["note2"])
            assertEquals("v4", saved["note4"])
            assertEquals("[\"b\",\"c\"]", saved["tags"])
        }
    }

    @Test
    fun clipboardAndStorageSetIgnoreStaleEvalContextKeysOnDisk() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            installStorageTestCard(store, "user.v219.stale")
            val perms = setOf(CustomCardPermission.STORAGE, CustomCardPermission.CLIPBOARD_READ)
            store.writeStorage("user.v219.stale", mapOf("fresh" to "disk-value", "counter" to "5")).getOrThrow()

            val staleCtx = DeclarativeEvalContext(storage = mapOf("counter" to "1"))
            CustomCardHostGateway.executeStorageMutation(
                store, "user.v219.stale", perms,
                DeclarativeAction(type = "storage_set", key = "title", value = "new"),
                staleCtx
            )
            CustomCardHostGateway.applyClipboardToStorage(
                store, "user.v219.stale", perms, "clip", "copied-text"
            )
            val saved = store.readStorage("user.v219.stale")
            assertEquals("disk-value", saved["fresh"])
            assertEquals("5", saved["counter"])
            assertEquals("new", saved["title"])
            assertEquals("copied-text", saved["clip"])
        }
    }

    @Test
    fun spotlightLocalActionsExposeAllTwelveBuiltinSlashCommands() {
        val all = resolveSpotlightLocalActions("/")
        assertEquals(12, all.size)
        assertTrue(all.all { it.kind == QuickSearchResultKind.ACTION })
        val cmds = all.map { it.payload }.toSet()
        assertTrue(SpotlightCommandPolicy.ACTION_OPEN_SYNC in cmds)
        assertTrue(SpotlightCommandPolicy.ACTION_OPEN_STASH in cmds)
        assertTrue(SpotlightCommandPolicy.ACTION_OPEN_MONITOR in cmds)
        assertTrue(SpotlightCommandPolicy.ACTION_OPEN_CARDS in cmds)
        assertTrue(SpotlightCommandPolicy.ACTION_ENTER_EDIT in cmds)
        assertTrue(SpotlightCommandPolicy.ACTION_CLEAR_UNPINNED in cmds)
        assertTrue(SpotlightCommandPolicy.ACTION_OPEN_AGENT in cmds)
        assertTrue(SpotlightCommandPolicy.ACTION_OPEN_DIAGNOSTICS in cmds)

        val matched = matchUnifiedExtras(emptyList(), "/", t9Mode = false, maxResults = 8)
        assertEquals(12, matched.size)
        val filtered = matchUnifiedExtras(emptyList(), "/st", t9Mode = false, maxResults = 8)
        assertEquals(listOf(SpotlightCommandPolicy.ACTION_OPEN_STASH), filtered.map { it.payload })
    }

    @Test
    fun spotlightConverterHandlesTimestampsBidirectionally() {
        val nowItem = tryEvaluateSpotlightConverter("ts", nowMillis = 1_700_000_000_123L, zoneId = ZoneOffset.UTC)
        assertEquals("1700000000", nowItem?.payload)
        val tsNowItem = tryEvaluateSpotlightConverter("ts now", nowMillis = 1_700_000_000_999L, zoneId = ZoneOffset.UTC)
        assertEquals("1700000000", tsNowItem?.payload)

        val secItem = tryEvaluateSpotlightConverter("ts 1700000000", zoneId = ZoneOffset.UTC)
        assertEquals("2023-11-14 22:13:20", secItem?.payload)
        val msItem = tryEvaluateSpotlightConverter("ts 1700000000000", zoneId = ZoneOffset.UTC)
        assertEquals("2023-11-14 22:13:20", msItem?.payload)

        val dateTimeItem = tryEvaluateSpotlightConverter("ts 2023-11-14 22:13:20", zoneId = ZoneOffset.UTC)
        assertEquals("1700000000", dateTimeItem?.payload)
        val dateOnlyItem = tryEvaluateSpotlightConverter("ts 2023-11-14", zoneId = ZoneOffset.UTC)
        assertEquals("1699920000", dateOnlyItem?.payload)
    }

    @Test
    fun spotlightConverterHandlesRadixConversionsSafely() {
        assertEquals("255", tryEvaluateSpotlightConverter("0xff")?.payload)
        assertEquals("42", tryEvaluateSpotlightConverter("0b101010")?.payload)
        assertEquals("0xFF", tryEvaluateSpotlightConverter("hex 255")?.payload)
        assertEquals("0b101010", tryEvaluateSpotlightConverter("bin 42")?.payload)
        assertEquals("0o100", tryEvaluateSpotlightConverter("oct 64")?.payload)
        assertEquals("-0x2A", tryEvaluateSpotlightConverter("hex -42")?.payload)
    }

    @Test
    fun spotlightConverterHandlesTemperatureLengthMassDataAndTimeUnits() {
        assertEquals("97.7", tryEvaluateSpotlightConverter("36.5c to f")?.payload)
        assertEquals("0", tryEvaluateSpotlightConverter("32f -> c")?.payload)
        assertEquals("273.15", tryEvaluateSpotlightConverter("0c = k")?.payload)
        assertEquals("1500", tryEvaluateSpotlightConverter("1.5km to m")?.payload)
        assertEquals("0.000001", tryEvaluateSpotlightConverter("1mm to km")?.payload)
        assertEquals("30.48", tryEvaluateSpotlightConverter("12 in to cm")?.payload)
        assertEquals("2000", tryEvaluateSpotlightConverter("2kg to g")?.payload)
        assertEquals("2048", tryEvaluateSpotlightConverter("2gb to mb")?.payload)
        assertEquals("150", tryEvaluateSpotlightConverter("2.5h to min")?.payload)
    }

    @Test
    fun spotlightConverterRejectsInvalidOrIncompatibleInputsCleanly() {
        assertNull(tryEvaluateSpotlightConverter("10kg to km"))
        assertNull(tryEvaluateSpotlightConverter("0xZZ"))
        assertNull(tryEvaluateSpotlightConverter("0b102"))
        assertNull(tryEvaluateSpotlightConverter("ts invalid-date"))
        assertNull(tryEvaluateSpotlightConverter("0xfffffffffffffffff"))
    }

    @Test
    fun webDavProviderPresetsValidateAgainstHttpsPolicy() {
        assertEquals(4, WEB_DAV_PROVIDER_PRESETS.size)
        WEB_DAV_PROVIDER_PRESETS.forEach { preset ->
            assertTrue(preset.serverUrl.startsWith("https://"))
            val resolved = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
                preset.serverUrl, preset.remotePath, verifyDnsOnConnect = false
            )
            assertTrue("Preset ${preset.id} should resolve cleanly", resolved.isSuccess)
        }
    }

    @Test
    fun webDavHistoryPathAndRotationLogicWorkAcrossRootAndNestedPaths() {
        assertEquals(
            "GlobalMinusOne/history/snapshot-20261203-021500.gmo.enc",
            buildWebDavHistorySnapshotPath("GlobalMinusOne/snapshot-v1.gmo.enc", "20261203-021500")
        )
        assertEquals(
            "history/snapshot-20261203-021500.gmo.enc",
            buildWebDavHistorySnapshotPath("snapshot-v1.gmo.enc", "20261203-021500")
        )
        val rotation = computeWebDavHistoryRotation(
            existingPaths = listOf(
                "other-dir/history/foreign.gmo.enc",
                "h/1.gmo.enc",
                "h/2.gmo.enc",
                "h/3.gmo.enc"
            ),
            newPath = "h/4.gmo.enc",
            keepCount = 3
        )
        assertEquals(listOf("h/2.gmo.enc", "h/3.gmo.enc", "h/4.gmo.enc"), rotation.kept)
        assertEquals(listOf("h/1.gmo.enc"), rotation.expired)
    }

    @Test
    fun webDavHistoryRotationDisabledClearsTrackedPathsAndSanitizesBounds() {
        assertEquals(0, com.example.globalminusone.data.backup.sanitizeHistoryRetentionCount(-3))
        assertEquals(5, com.example.globalminusone.data.backup.sanitizeHistoryRetentionCount(99))
        val disabled = computeWebDavHistoryRotation(
            existingPaths = listOf("h/1.gmo.enc", " ", "h/1.gmo.enc", "h/2.gmo.enc"),
            newPath = "h/3.gmo.enc",
            keepCount = 0
        )
        assertTrue(disabled.kept.isEmpty())
        assertEquals(listOf("h/1.gmo.enc", "h/2.gmo.enc"), disabled.expired)
    }

    @Test
    fun webDavLoopbackUploadsCreatesHistoryDirAndDeletesExpiredSnapshots() {
        val requests = CopyOnWriteArrayList<String>()
        val existingHistory = linkedSetOf(
            "GlobalMinusOne/history/snapshot-01.gmo.enc",
            "GlobalMinusOne/history/snapshot-02.gmo.enc",
            "GlobalMinusOne/history/snapshot-03.gmo.enc"
        )
        var historyDirCreated = false
        var rejectDelete = false
        val serverExecutor = Executors.newFixedThreadPool(4)
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16).apply {
            executor = serverExecutor
        }
        server.createContext("/") { ex ->
            val path = ex.requestURI.path.trimStart('/')
            requests += "${ex.requestMethod} /$path"
            ex.requestBody.use { it.readBytes() }
            val status = when (ex.requestMethod) {
                "MKCOL" -> {
                    if (path.endsWith("history/")) historyDirCreated = true
                    201
                }
                "PUT" -> if (historyDirCreated) 201 else 404
                "DELETE" -> if (rejectDelete) 405 else 204
                else -> 200
            }
            ex.responseHeaders.set("Connection", "close")
            ex.sendResponseHeaders(status, -1)
            ex.close()
        }
        server.start()
        try {
            val base = URL("http://127.0.0.1:${server.address.port}/dav")
            val cfg = WebDavSyncConfig(
                serverUrl = base.toString(),
                username = "u",
                password = "p",
                remotePath = "GlobalMinusOne/snapshot-v1.gmo.enc",
                encryptionPassphrase = "secret-password",
                historyRetentionCount = 3
            )
            // Note: WebDavMkcolSocketClient runs MKCOL; let HttpServer accept MKCOL via default 200 handler too.
            val (kept1, deleted1) = WebDavSyncClient.uploadAndRotateHistorySnapshots(
                baseUrl = base,
                config = cfg,
                encrypted = byteArrayOf(1, 2, 3),
                existingPaths = existingHistory.toList(),
                keepCount = 3,
                stamp = "04",
                verifyDnsOnConnect = false
            )
            assertEquals(3, kept1.size)
            assertEquals("GlobalMinusOne/history/snapshot-04.gmo.enc", kept1.last())
            assertEquals(1, deleted1)
            assertTrue(requests.any { it.startsWith("MKCOL ") })
            assertTrue(requests.any { it == "DELETE /dav/GlobalMinusOne/history/snapshot-01.gmo.enc" })

            // Server rejecting DELETE (405) preserves failed expired path so a later upload retries cleanup.
            rejectDelete = true
            val (kept2, deleted2) = WebDavSyncClient.uploadAndRotateHistorySnapshots(
                baseUrl = base,
                config = cfg,
                encrypted = byteArrayOf(4, 5, 6),
                existingPaths = kept1,
                keepCount = 3,
                stamp = "05",
                verifyDnsOnConnect = false
            )
            assertEquals(4, kept2.size)
            assertEquals("GlobalMinusOne/history/snapshot-02.gmo.enc", kept2.first())
            assertEquals(0, deleted2)

            rejectDelete = false
            val (kept3, deleted3) = WebDavSyncClient.uploadAndRotateHistorySnapshots(
                baseUrl = base,
                config = cfg,
                encrypted = byteArrayOf(7, 8, 9),
                existingPaths = kept2,
                keepCount = 3,
                stamp = "06",
                verifyDnsOnConnect = false
            )
            assertEquals(3, kept3.size)
            assertEquals(2, deleted3)
        } finally {
            server.stop(0)
            serverExecutor.shutdownNow()
        }
    }
}
