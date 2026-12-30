package com.example.globalminusone.customcard

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.backup.BackupExportMode
import com.example.globalminusone.data.backup.CustomCardBackupCodec
import com.example.globalminusone.data.backup.CustomCardBackupState
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.PanelBackupPageImportBridge
import com.example.globalminusone.data.backup.scopeStateForExport
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.PanelCustomCardImportTarget
import com.example.globalminusone.data.panels.SafeZipReader
import com.example.globalminusone.system.TodayUsageTransition
import com.example.globalminusone.system.UsageTodayStatsProvider
import com.example.globalminusone.system.customcard.CustomCardWebBridgeHandler
import com.example.globalminusone.system.customcard.WebCardHostCallbacks
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Calendar
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomCardExportBackupAndZipSafetyTest {

    private fun withLocalTempDir(block: (File) -> Unit) {
        val dir = File("build/tmp/test-v2170-${UUID.randomUUID()}")
        dir.mkdirs()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private class DummyCallbacks : WebCardHostCallbacks {
        override fun readActivePackage(): String = "com.example.demo"
        override fun readThemeJson(): JsonObject = buildJsonObject { put("isDark", false) }
        override fun showToast(message: String) = Unit
        override fun copyText(text: String) = Unit
        override fun readClipboard(): String = "secret-clip"
        override fun writeStash(text: String): Boolean = true
        override fun openUri(url: String): Boolean = true
        override fun requestExpandPod() = Unit
    }

    @Test
    fun exportCardZipBytesExcludesPrivateMetaAndStorageAndRoundTrips() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            val baos = ByteArrayOutputStream()
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(
                    """
                    {
                      "schemaVersion":1,
                      "id":"user.web.shareable",
                      "name":"可分享卡片",
                      "version":"1.2.3",
                      "runtime":"WEBVIEW",
                      "entry":"index.html",
                      "permissions":["storage"]
                    }
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                )
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("index.html"))
                zos.write("<html><body><script src=\"app.js\"></script></body></html>".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("app.js"))
                zos.write("console.log('ok');".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            val staged = store.inspectPackage(baos.toByteArray(), "shareable.gmocard.zip").getOrThrow()
            store.commitImport(staged).getOrThrow()
            store.writeStorage("user.web.shareable", mapOf("token" to "private-secret")).getOrThrow()
            store.setPermissionRevoked("user.web.shareable", "storage", true)

            val exported = store.exportCardZipBytes("user.web.shareable").getOrThrow()
            val entries = SafeZipReader.readEntriesFromBytes(exported, 64, 5_000_000, 16_000_000) {}
            assertTrue("manifest.json" in entries)
            assertTrue("index.html" in entries)
            assertTrue("app.js" in entries)
            assertFalse("meta.json" in entries)
            assertFalse("storage.json" in entries)

            withLocalTempDir { otherFilesDir ->
                val targetStore = CustomCardPackageStore.forAppFilesDir(otherFilesDir)
                val reStaged = targetStore.inspectPackage(exported, "exported.gmocard.zip").getOrThrow()
                val installed = targetStore.commitImport(reStaged).getOrThrow()
                assertEquals("user.web.shareable", installed.manifest.id)
                assertTrue(targetStore.readStorage("user.web.shareable").isEmpty())
            }
        }
    }

    @Test
    fun runtimePermissionRevocationEnforcedAndPreservedAcrossUpgrades() {
        withLocalTempDir { filesDir ->
            runBlocking {
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            val html = """
                <!doctype html><html><head>
                <script type="application/gmo-manifest+json">
                {
                  "id":"user.perm.toggle",
                  "name":"权限控制卡",
                  "runtime":"WEBVIEW",
                  "permissions":["storage","clipboard.read","network"],
                  "allowedDomains":["api.github.com"]
                }
                </script></head><body>ok</body></html>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            val staged = store.inspectPackage(html, "perm.html").getOrThrow()
            store.commitImport(staged).getOrThrow()
            store.writeStorage("user.perm.toggle", mapOf("k" to "v")).getOrThrow()

            assertTrue(store.setPermissionRevoked("user.perm.toggle", CustomCardPermission.CLIPBOARD_READ.key, true))
            assertTrue(store.setPermissionRevoked("user.perm.toggle", CustomCardPermission.NETWORK.key, true))

            val loaded = store.loadCard("user.perm.toggle")!!
            val eff = loaded.record.effectiveManifest()
            assertFalse(CustomCardPermission.CLIPBOARD_READ in eff.parsedPermissions())
            assertFalse(CustomCardPermission.NETWORK in eff.parsedPermissions())
            assertTrue(eff.normalizedDomains().isEmpty())
            assertTrue(CustomCardPermission.STORAGE in eff.parsedPermissions())

            val caps = CustomCardWebBridgeHandler.dispatch(
                "capabilities", "{}", eff, emptyMap(), store, DummyCallbacks()
            ).getOrThrow() as JsonObject
            val capKeys = caps["permissions"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(listOf("storage"), capKeys)

            val revokedClip = CustomCardWebBridgeHandler.dispatch(
                "readClipboard", "{}", eff, emptyMap(), store, DummyCallbacks()
            )
            assertTrue(revokedClip.isFailure)

            val revokedNet = CustomCardWebBridgeHandler.dispatch(
                "fetch", "{\"url\":\"https://api.github.com/zen\"}", eff, emptyMap(), store, DummyCallbacks()
            )
            assertTrue(revokedNet.isFailure)

            // Re-importing the card preserves existing revocations for retained permissions.
            val upgraded = store.commitImport(store.inspectPackage(html, "perm.html").getOrThrow()).getOrThrow()
            assertEquals(listOf("clipboard.read", "network"), upgraded.meta.revokedPermissions)

            // Re-enabling restores access immediately.
            assertTrue(store.setPermissionRevoked("user.perm.toggle", CustomCardPermission.CLIPBOARD_READ.key, false))
            val restoredEff = store.loadCard("user.perm.toggle")!!.record.effectiveManifest()
            val okClip = CustomCardWebBridgeHandler.dispatch(
                "readClipboard", "{}", restoredEff, emptyMap(), store, DummyCallbacks()
            )
            assertEquals("secret-clip", okClip.getOrThrow().jsonPrimitive.content)
            }
        }
    }

    @Test
    fun backupCodecIncludesAndRestoresCustomCardsWithSelectiveStorageAndIntegrity() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            val cardJson = """
                {
                  "manifest":{"schemaVersion":1,"id":"user.backup.card","name":"备份卡","runtime":"DECLARATIVE","entry":"card.json","permissions":["storage"]},
                  "spec":{"body":[{"type":"text","text":"{{storage.counter}}"}]}
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            store.commitImport(store.inspectPackage(cardJson, "backup.gmocard.json").getOrThrow()).getOrThrow()
            store.writeStorage("user.backup.card", mapOf("counter" to "42")).getOrThrow()
            store.setPermissionRevoked("user.backup.card", "storage", true)

            val state = GlobalMinusOneState(
                pages = listOf(
                    PageConfig(
                        id = "page-1",
                        name = "P1",
                        components = listOf(
                            ComponentItem(type = ComponentType.CUSTOM_CARD, title = "备份卡", customCardId = "user.backup.card")
                        )
                    )
                )
            )
            val noStorageCap = CustomCardBackupCodec.captureForBackup(
                filesDir, BackupExportMode.SELECTED_PAGES, state, includeCustomCards = true, includeStorage = false, mutableListOf()
            )
            assertEquals(mapOf("user.backup.card" to "custom_cards/user.backup.card.gmocard.zip"), noStorageCap.packages)
            assertTrue(noStorageCap.states["user.backup.card"]!!.storage.isEmpty())
            assertEquals(listOf("storage"), noStorageCap.states["user.backup.card"]!!.revokedPermissions)

            val fullCap = CustomCardBackupCodec.captureForBackup(
                filesDir, BackupExportMode.FULL, state, includeCustomCards = true, includeStorage = true, mutableListOf()
            )
            assertEquals(mapOf("counter" to "42"), fullCap.states["user.backup.card"]!!.storage)

            val payload = NativeBackupPayload(
                state = state,
                customCardPackages = fullCap.packages,
                customCardStates = fullCap.states
            )
            val encoded = ByteArrayOutputStream().apply {
                NativeBackupCodec.write(this, DecodedNativeBackup(payload, emptyMap(), fullCap.archives))
            }.toByteArray()
            val decoded = NativeBackupCodec.read(ByteArrayInputStream(encoded))
            assertEquals(fullCap.packages, decoded.payload.customCardPackages)
            assertEquals(mapOf("counter" to "42"), decoded.payload.customCardStates["user.backup.card"]!!.storage)

            withLocalTempDir { restoreDir ->
                val staged = CustomCardBackupCodec.stageForRestore(restoreDir, decoded)
                CustomCardBackupCodec.commitStagedCards(restoreDir, staged, includeStorage = true)
                val restoredStore = CustomCardPackageStore.forAppFilesDir(restoreDir)
                val rec = restoredStore.loadCard("user.backup.card")!!.record
                assertEquals(listOf("storage"), rec.meta.revokedPermissions)
                assertEquals(mapOf("counter" to "42"), restoredStore.readStorage("user.backup.card"))
            }

            // Tampered entry fails validation / SHA-256 verification.
            val badPathPayload = payload.copy(
                customCardPackages = mapOf("user.backup.card" to "custom_cards/other.gmocard.zip"),
                customCardStates = emptyMap()
            )
            assertTrue(runCatching { NativeBackupCodec.validatePayload(badPathPayload) }.isFailure)
            val v1Compatible = NativeBackupCodec.read(
                ByteArrayInputStream(
                    ByteArrayOutputStream().apply {
                        NativeBackupCodec.write(this, DecodedNativeBackup(NativeBackupPayload(state = state), emptyMap()))
                    }.toByteArray()
                )
            )
            assertTrue(v1Compatible.payload.customCardPackages.isEmpty())
            assertTrue(v1Compatible.customCardArchives.isEmpty())
        }
    }

    @Test
    fun panelImportBridgesSupportSingleConsumeAndClear() {
        CustomCardPanelImportBridge.clear()
        PanelBackupPageImportBridge.clear()
        val target = PanelCustomCardImportTarget(pageId = "p1", containerId = "c1", targetGridCell = 1 to 2)
        val seq1 = CustomCardPanelImportBridge.publish(target = target, cancelled = true)
        assertNotNull(CustomCardPanelImportBridge.pending.value)
        assertFalse(CustomCardPanelImportBridge.consume(seq1 - 1))
        assertTrue(CustomCardPanelImportBridge.consume(seq1))
        assertFalse(CustomCardPanelImportBridge.consume(seq1))
        assertNull(CustomCardPanelImportBridge.pending.value)

        val bSeq = PanelBackupPageImportBridge.publish(errorMessage = "bad archive")
        assertEquals("bad archive", PanelBackupPageImportBridge.pending.value?.errorMessage)
        assertTrue(PanelBackupPageImportBridge.consume(bSeq))
        assertNull(PanelBackupPageImportBridge.pending.value)
    }

    @Test
    fun usageTodayStatsProviderDayKeyAndLongSessionRollover() {
        val dayOne = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 2, 23, 59, 0) }
        val dayTwo = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 3, 0, 0, 10) }
        assertTrue(UsageTodayStatsProvider.localDayKey(dayOne) != UsageTodayStatsProvider.localDayKey(dayTwo))

        val startMs = 1_000_000_000L
        val endMs = startMs + 3_600_000L
        val snapshot = UsageTodayStatsProvider.summarizeTransitions(
            events = listOf(
                TodayUsageTransition("com.long.reader", startMs - 36L * 3_600_000L, foreground = true, className = "Main")
            ),
            startMs = startMs,
            endMs = endMs
        )
        assertEquals(60, snapshot.totalMinutes)
        assertEquals(1, snapshot.topApps.size)
        assertEquals(3_600_000L, snapshot.topApps.first().foregroundMillis)
    }

    @Test
    fun zipExtractorRejectsDotSegmentsAndCaseCollidingPaths() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            val safeManifest = """{"schemaVersion":1,"id":"user.zip.sec","name":"Sec","runtime":"DECLARATIVE","entry":"card.json"}"""
            val evilManifest = """{"schemaVersion":1,"id":"user.zip.sec","name":"Sec","runtime":"DECLARATIVE","entry":"card.json","permissions":["clipboard.read"]}"""
            val cardSpec = """{"body":[{"type":"text","text":"ok"}]}"""

            val dotCollision = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zos ->
                    zos.putNextEntry(ZipEntry("manifest.json")); zos.write(safeManifest.toByteArray()); zos.closeEntry()
                    zos.putNextEntry(ZipEntry("./manifest.json")); zos.write(evilManifest.toByteArray()); zos.closeEntry()
                    zos.putNextEntry(ZipEntry("card.json")); zos.write(cardSpec.toByteArray()); zos.closeEntry()
                }
            }.toByteArray()
            assertTrue(store.inspectPackage(dotCollision, "dot.gmocard.zip").isFailure)

            val caseCollision = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zos ->
                    zos.putNextEntry(ZipEntry("manifest.json")); zos.write(safeManifest.toByteArray()); zos.closeEntry()
                    zos.putNextEntry(ZipEntry("Manifest.json")); zos.write(evilManifest.toByteArray()); zos.closeEntry()
                    zos.putNextEntry(ZipEntry("card.json")); zos.write(cardSpec.toByteArray()); zos.closeEntry()
                }
            }.toByteArray()
            assertTrue(store.inspectPackage(caseCollision, "case.gmocard.zip").isFailure)
        }
    }

    @Test
    fun snapshotPriorCardsFailsClosedAndRollbackRestoresPriorCard() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            val v1Card = """{"manifest":{"schemaVersion":1,"id":"user.rollback.card","name":"V1","runtime":"DECLARATIVE","entry":"card.json","permissions":["storage"]},"spec":{"body":[{"type":"text","text":"v1"}]}}"""
            store.commitImport(store.inspectPackage(v1Card.toByteArray(), "v1.gmocard.json").getOrThrow()).getOrThrow()
            store.writeStorage("user.rollback.card", mapOf("k" to "v1")).getOrThrow()

            val priors = CustomCardBackupCodec.snapshotPriorCards(filesDir, listOf("user.rollback.card", "user.new.card"))
            assertTrue(priors[0].existed)
            assertFalse(priors[1].existed)

            val v2Card = """{"manifest":{"schemaVersion":1,"id":"user.rollback.card","name":"V2","runtime":"DECLARATIVE","entry":"card.json"},"spec":{"body":[{"type":"text","text":"v2"}]}}"""
            store.commitImport(store.inspectPackage(v2Card.toByteArray(), "v2.gmocard.json").getOrThrow()).getOrThrow()
            assertTrue(CustomCardBackupCodec.rollbackCards(filesDir, priors))
            assertEquals("V1", store.loadCard("user.rollback.card")!!.record.manifest.name)
            assertEquals(mapOf("k" to "v1"), store.readStorage("user.rollback.card"))

            // Corrupt existing directory lacking manifest.json must fail closed rather than marking existed = false.
            val brokenDir = File(filesDir, "custom_cards/user.broken.card").apply { mkdirs() }
            File(brokenDir, "dangling.txt").writeText("keep")
            assertTrue(runCatching { CustomCardBackupCodec.snapshotPriorCards(filesDir, listOf("user.broken.card")) }.isFailure)
        }
    }

    private fun buildDeclarativeCardZip(cardId: String, name: String): ByteArray {
        val manifest =
            """{"schemaVersion":1,"id":"$cardId","name":"$name","runtime":"DECLARATIVE",""" +
                """"entry":"card.json","permissions":["storage"]}"""
        val spec = """{"body":[{"type":"text","text":"ok"}]}"""
        return ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json")); zos.write(manifest.toByteArray()); zos.closeEntry()
                zos.putNextEntry(ZipEntry("card.json")); zos.write(spec.toByteArray()); zos.closeEntry()
            }
        }.toByteArray()
    }

    @Test
    fun backupRestore_stageForRestoreFiltersAllowedCardIdsAndRollbackRestoresRawStorageBytes() {
        withLocalTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            val cardA = "user.filter.card_a"
            val cardB = "user.filter.card_b"
            val zipA = buildDeclarativeCardZip(cardA, "Card A v1")
            val zipB = buildDeclarativeCardZip(cardB, "Card B v1")
            store.commitImport(store.inspectPackage(zipA, "a.gmocard.zip").getOrThrow()).getOrThrow()

            val storageA = File(File(filesDir, "custom_cards"), "$cardA/storage.json")
            val exactRawStorage = "{\n  \"keepKey\": \"exact-value\",\n  \"count\": \"42\"\n}\n"
                .toByteArray(Charsets.UTF_8)
            storageA.writeBytes(exactRawStorage)

            val incomingState = GlobalMinusOneState(
                pages = listOf(
                    PageConfig(
                        id = "page-a",
                        name = "Page A",
                        components = listOf(
                            ComponentItem(type = ComponentType.CUSTOM_CARD, title = "A", customCardId = cardA)
                        )
                    ),
                    PageConfig(
                        id = "page-b",
                        name = "Page B",
                        components = listOf(
                            ComponentItem(type = ComponentType.CUSTOM_CARD, title = "B", customCardId = cardB)
                        )
                    )
                )
            )
            val scoped = scopeStateForExport(incomingState, BackupExportMode.SELECTED_PAGES, setOf("page-a"))
            val neededCards = CustomCardBackupCodec.collectReferencedCardIds(scoped)
            assertEquals(setOf(cardA), neededCards)

            val incomingPayload = NativeBackupPayload(
                state = incomingState,
                customCardPackages = mapOf(
                    cardA to "custom_cards/$cardA.gmocard.zip",
                    cardB to "custom_cards/$cardB.gmocard.zip"
                ),
                customCardStates = mapOf(
                    cardA to CustomCardBackupState(storage = mapOf("keepKey" to "overwritten")),
                    cardB to CustomCardBackupState()
                )
            )
            val encoded = ByteArrayOutputStream().apply {
                NativeBackupCodec.write(
                    this,
                    DecodedNativeBackup(
                        payload = incomingPayload,
                        assets = emptyMap(),
                        customCardArchives = mapOf(
                            "custom_cards/$cardA.gmocard.zip" to buildDeclarativeCardZip(cardA, "Card A v2"),
                            "custom_cards/$cardB.gmocard.zip" to zipB
                        )
                    )
                )
            }.toByteArray()
            val decoded = NativeBackupCodec.read(ByteArrayInputStream(encoded))

            val filteredStaged = CustomCardBackupCodec.stageForRestore(
                filesDir = filesDir,
                backup = decoded,
                allowedCardIds = neededCards
            )
            assertEquals(listOf(cardA), filteredStaged.map { it.cardId })

            val priors = CustomCardBackupCodec.snapshotPriorCards(filesDir, filteredStaged.map { it.cardId })
            CustomCardBackupCodec.commitStagedCards(filesDir, filteredStaged, includeStorage = true)
            assertFalse(storageA.readBytes().contentEquals(exactRawStorage))
            assertEquals("Card A v2", store.loadCard(cardA)!!.record.manifest.name)

            assertTrue(CustomCardBackupCodec.rollbackCards(filesDir, priors))
            assertEquals("Card A v1", store.loadCard(cardA)!!.record.manifest.name)
            assertTrue(storageA.readBytes().contentEquals(exactRawStorage))
            assertFalse(File(File(filesDir, "custom_cards"), cardB).exists())
        }
    }
}
