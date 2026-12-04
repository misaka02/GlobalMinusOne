package com.example.globalminusone

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.CURRENT_STATE_SCHEMA_VERSION
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ROW_GAP_INHERIT
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.backup.CustomCardBackupState
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator
import com.example.globalminusone.data.backup.WebDavHttpException
import com.example.globalminusone.data.backup.WebDavMkcolSocketClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.customcard.CustomCardFileOps
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.data.storage.UnsupportedFutureSchemaException
import com.example.globalminusone.service.overlay.ScenarioAdjustmentTracker
import com.example.globalminusone.system.agent.SelfAgentLayoutExtraExecutors
import com.example.globalminusone.system.agent.SelfAgentSessionPersistQueue
import com.example.globalminusone.system.agent.WebDavUploadApprovalGuard
import com.example.globalminusone.system.customcard.CustomCardImageLoader
import com.example.globalminusone.system.customcard.runCatchingCancellable
import com.example.globalminusone.system.file.FileSymlinkDeleteHelper
import com.example.globalminusone.system.file.SafTextRecoveryStore
import com.example.globalminusone.system.launch.QuickActionIntentGuard
import com.example.globalminusone.system.privilege.AppShellExecutor
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class V2290StabilitySecurityAndAuditHardeningTest {

    @Test
    fun `symlink delete helper rejects escapes and unlinks symlink without touching target`() {
        val sandbox = Files.createTempDirectory("gmo_symlink_test_").toFile()
        try {
            val root = File(sandbox, "shared").apply { mkdirs() }
            val outside = File(sandbox, "outside").apply { mkdirs() }
            val secret = File(outside, "secret.txt").apply { writeText("keep-me") }
            val androidData = File(root, "Android/data/other").apply { mkdirs() }
            val nested = File(root, "normal/sub").apply { mkdirs() }
            File(nested, "item.txt").writeText("bye")

            assertThrows(IllegalStateException::class.java) {
                FileSymlinkDeleteHelper.resolveCheckedLocalDeleteTarget(root, outside.path)
            }
            assertThrows(IllegalStateException::class.java) {
                FileSymlinkDeleteHelper.resolveCheckedLocalDeleteTarget(root, androidData.path)
            }

            val normalParent = File(root, "normal")
            FileSymlinkDeleteHelper.deleteLocalPathWithoutFollowingSymlinks(root, normalParent)
            assertFalse(normalParent.exists())

            val linkPath = File(root, "ext_link").toPath()
            val linkCreated = try {
                Files.createSymbolicLink(linkPath, outside.toPath())
                true
            } catch (_: UnsupportedOperationException) {
                false
            } catch (_: java.nio.file.AccessDeniedException) {
                false
            }
            if (linkCreated) {
                FileSymlinkDeleteHelper.deleteLocalPathWithoutFollowingSymlinks(root, linkPath.toFile())
                assertFalse(Files.exists(linkPath, LinkOption.NOFOLLOW_LINKS))
                assertTrue(outside.exists())
                assertTrue(secret.isFile)
                assertEquals("keep-me", secret.readText())
            }
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun `custom card zip packing is deterministic and orphaned backup dirs recover cleanly`() {
        val sandbox = Files.createTempDirectory("gmo_card_ops_test_").toFile()
        try {
            val cardDir = File(sandbox, "user.demo").apply { mkdirs() }
            val manifestFile = File(cardDir, "manifest.json").apply { writeText("{\"id\":\"user.demo\"}") }
            val specFile = File(cardDir, "card.json").apply { writeText("{\"body\":[]}") }

            val zipFirst = CustomCardFileOps.packCardDirectoryToZip(cardDir)
            manifestFile.setLastModified(1_700_000_000_000L)
            specFile.setLastModified(1_700_123_456_789L)
            val zipSecond = CustomCardFileOps.packCardDirectoryToZip(cardDir)
            assertArrayEquals(zipFirst, zipSecond)

            val entries = mutableListOf<String>()
            ZipInputStream(ByteArrayInputStream(zipFirst)).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    entries += e.name
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }
            assertEquals(listOf("card.json", "manifest.json"), entries.sorted())

            val rollbackErr = CustomCardFileOps.CustomCardSwapRollbackIncompleteException("rollback pending")
            assertTrue(rollbackErr is IllegalStateException)

            val cardsRoot = File(sandbox, "cards_root").apply { mkdirs() }
            val orphanedBackup = File(cardsRoot, "user.demo.backup-${UUID.randomUUID()}").apply { mkdirs() }
            File(orphanedBackup, "manifest.json").writeText("{\"id\":\"user.demo\"}")
            CustomCardFileOps.recoverOrphanedCardDirs(cardsRoot)
            assertTrue(File(cardsRoot, "user.demo/manifest.json").isFile)
            assertFalse(orphanedBackup.exists())
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun `webdav auto sync digest includes asset bytes and retries only transient http failures`() {
        val state = GlobalMinusOneState(pages = listOf(PageConfig(id = "p1", name = "首页")))
        val payload = NativeBackupPayload(state = state, assets = mapOf("bg" to "assets/bg.bin"))
        val digestA = WebDavAutoSyncCoordinator.computeSnapshotSyncDigest(
            DecodedNativeBackup(payload = payload, assets = mapOf("assets/bg.bin" to byteArrayOf(1, 2, 3)))
        )
        val digestB = WebDavAutoSyncCoordinator.computeSnapshotSyncDigest(
            DecodedNativeBackup(payload = payload, assets = mapOf("assets/bg.bin" to byteArrayOf(1, 2, 4)))
        )
        assertNotEquals(digestA, digestB)

        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(WebDavHttpException(408, "timeout")))
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(WebDavHttpException(429, "rate limit")))
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(WebDavHttpException(500, "server error")))
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(WebDavHttpException(503, "unavailable")))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(WebDavHttpException(401, "unauthorized")))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(WebDavHttpException(403, "forbidden")))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(WebDavHttpException(404, "not found")))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(IllegalArgumentException("bad config")))
    }

    @Test
    fun `schema v1 migration updates nested subPanel and profiles and future schema throws typed error`() {
        val nestedLegacy = GlobalMinusOneState(
            schemaVersion = 1,
            pages = listOf(PageConfig(id = "np1", name = "Nested", gridRowGapDp = -1))
        )
        val legacyRoot = GlobalMinusOneState(
            schemaVersion = 1,
            pages = listOf(
                PageConfig(
                    id = "p1",
                    name = "Home",
                    gridRowGapDp = -1,
                    components = listOf(
                        ComponentItem(
                            id = "c1",
                            type = ComponentType.CONTAINER_BOX,
                            title = "Box",
                            containerRowGapDp = -1
                        )
                    )
                )
            ),
            subPanelLibrary = listOf(
                SubPanelTemplate(
                    id = "sub1",
                    pages = listOf(PageConfig(id = "sp1", name = "Sub", gridRowGapDp = -1))
                )
            ),
            profiles = listOf(ConfigProfile(id = "prof1", name = "Legacy", stateJson = ConfigurationCodec.encode(nestedLegacy)))
        )
        val decoded = ConfigurationCodec.decodeValidatedState(ConfigurationCodec.encode(legacyRoot))
        assertEquals(CURRENT_STATE_SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals(ROW_GAP_INHERIT, decoded.pages.first().gridRowGapDp)
        assertEquals(ROW_GAP_INHERIT, decoded.pages.first().components.first().containerRowGapDp)
        assertEquals(ROW_GAP_INHERIT, decoded.subPanelLibrary.first().pages.first().gridRowGapDp)
        val decodedProfile = ConfigurationCodec.decodeValidatedState(decoded.profiles.first().stateJson)
        assertEquals(CURRENT_STATE_SCHEMA_VERSION, decodedProfile.schemaVersion)
        assertEquals(ROW_GAP_INHERIT, decodedProfile.pages.first().gridRowGapDp)

        val futureRaw = ConfigurationCodec.encode(GlobalMinusOneState(schemaVersion = 999))
        val futureErr = assertThrows(UnsupportedFutureSchemaException::class.java) {
            ConfigurationCodec.decodeValidatedState(futureRaw)
        }
        assertEquals(999, futureErr.schemaVersion)

        assertFalse(CustomCardBackupState(storageIncluded = false, storage = mapOf("k" to "v")).hasEffectiveStorageSnapshot())
        assertTrue(CustomCardBackupState(storageIncluded = true, storage = emptyMap()).hasEffectiveStorageSnapshot())
        assertFalse(CustomCardBackupState(storageIncluded = null, storage = emptyMap()).hasEffectiveStorageSnapshot())
        assertTrue(CustomCardBackupState(storageIncluded = null, storage = mapOf("k" to "v")).hasEffectiveStorageSnapshot())
    }

    @Test
    fun `saf text recovery isolates corrupt and oversized properties files without blocking saves`() {
        val dir = Files.createTempDirectory("gmo_saf_recovery_test_").toFile()
        try {
            File(dir, "bad.properties").writeText("target=content://target/a\ncreated=not_a_number\n")
            File(dir, "huge.properties").writeBytes(ByteArray(16_500) { 'x'.code.toByte() })

            val store = SafTextRecoveryStore(dir)
            assertNull(store.pending("content://target/a"))

            val orig = "before".toByteArray(Charsets.UTF_8)
            val updated = "after".toByteArray(Charsets.UTF_8)
            var live = orig
            store.save(
                target = "content://target/a",
                name = "note.txt",
                original = orig,
                replacement = updated,
                read = { live },
                replace = { bytes -> live = bytes }
            )
            assertArrayEquals(updated, live)
            assertNull(store.pending("content://target/a"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `webdav mkcol encodes non-ascii paths without double escaping`() {
        val target = WebDavMkcolSocketClient.buildAsciiRequestTarget(URL("https://dav.example.com/我的备份/目录 1/"), false)
        assertTrue(target.all { it.code < 0x80 })
        assertTrue(target.contains("%E6%88%91"))
        assertTrue(target.contains("%20"))
        assertFalse(target.contains("?"))

        val preEncoded = WebDavMkcolSocketClient.buildAsciiRequestTarget(URL("https://dav.example.com/%E6%88%91/sub/"), false)
        assertEquals("/%E6%88%91/sub/", preEncoded)

        val proxied = WebDavMkcolSocketClient.buildAsciiRequestTarget(URL("http://dav.example.com:8080/备份/"), true)
        assertTrue(proxied.startsWith("http://dav.example.com:8080/"))
        assertTrue(proxied.all { it.code < 0x80 })
        assertTrue(proxied.contains("%E5%A4%87%E4%BB%BD"))
    }

    @Test
    fun `quick action intent guard blocks dangerous schemes while preserving web and third-party apps`() {
        val blocked = listOf(
            "file:///sdcard/secret.txt",
            "FILE:///etc/hosts",
            "javascript:alert(1)",
            "vbscript:msgbox(1)",
            "data:text/html,<b>hi</b>",
            "blob:https://example.com/1",
            "",
            "no-scheme-here"
        )
        blocked.forEach { uri ->
            assertNotNull("Expected blocked scheme for $uri", QuickActionIntentGuard.validateUriScheme(uri))
        }

        val allowed = listOf(
            "https://example.com/path?q=1",
            "http://127.0.0.1:8080",
            "weixin://dl/scan",
            "alipays://platformapi/startapp?appId=10000007",
            "action:android.settings.SETTINGS",
            "category:android.intent.category.APP_BROWSER",
            "intent:#Intent;scheme=https;end"
        )
        allowed.forEach { uri ->
            assertNull("Expected allowed scheme for $uri", QuickActionIntentGuard.validateUriScheme(uri))
        }
    }

    @Test
    fun `app shell executor decodeUtf8Bounded trims partial multi-byte sequences cleanly`() {
        val text = "你好世界🚀"
        val utf8 = text.toByteArray(Charsets.UTF_8)
        assertEquals(text, AppShellExecutor.decodeUtf8Bounded(utf8, truncated = false))
        assertEquals(text, AppShellExecutor.decodeUtf8Bounded(utf8, truncated = true))

        // Cut inside 3rd Chinese character '世' (bytes 6..8) -> only "你好" remains.
        assertEquals("你好", AppShellExecutor.decodeUtf8Bounded(utf8.copyOf(7), truncated = true))
        assertEquals("你好", AppShellExecutor.decodeUtf8Bounded(utf8.copyOf(8), truncated = true))
        // Cut inside 4-byte emoji '🚀' (bytes 12..15) -> only "你好世界" remains.
        for (len in 13..15) {
            val decoded = AppShellExecutor.decodeUtf8Bounded(utf8.copyOf(len), truncated = true)
            assertFalse("Unexpected replacement char at len=$len", '\uFFFD' in decoded)
            assertEquals("你好世界", decoded)
        }
    }

    @Test
    fun `scenario adjustment tracker refuses blind write on null read and write failure`() {
        val tracker = ScenarioAdjustmentTracker()
        var writes = 0
        tracker.apply(
            pkg = "com.demo.a",
            volumeTarget = 20,
            brightnessTarget = -1,
            readVolume = { null },
            writeVolume = { writes++; true },
            readBrightness = { null },
            writeBrightness = { true }
        )
        assertEquals(0, writes)
        assertNull(tracker.activePackage)

        tracker.apply(
            pkg = "com.demo.b",
            volumeTarget = 25,
            brightnessTarget = -1,
            readVolume = { 60 },
            writeVolume = { false },
            readBrightness = { null },
            writeBrightness = { true }
        )
        assertNull(tracker.activePackage)
        var restoreCalls = 0
        tracker.restoreAll(writeVolume = { restoreCalls++; true }, writeBrightness = { true })
        assertEquals(0, restoreCalls)

        var currentVol = 60
        tracker.apply(
            pkg = "com.demo.c",
            volumeTarget = 30,
            brightnessTarget = -1,
            readVolume = { currentVol },
            writeVolume = { v -> currentVol = v; true },
            readBrightness = { null },
            writeBrightness = { true }
        )
        assertEquals("com.demo.c", tracker.activePackage)
        assertEquals(30, currentVol)
        tracker.restoreAll(writeVolume = { v -> currentVol = v; true }, writeBrightness = { true })
        assertEquals(60, currentVol)
        assertNull(tracker.activePackage)
    }

    @Test
    fun `agent session persistence webdav approval guard cancellable helper and image dedup work`() = runBlocking {
        SelfAgentSessionPersistQueue.markTombstoned("s-tomb")
        assertTrue(SelfAgentSessionPersistQueue.isTombstoned("s-tomb"))
        SelfAgentSessionPersistQueue.clearTombstone("s-tomb")
        assertFalse(SelfAgentSessionPersistQueue.isTombstoned("s-tomb"))

        val m1 = AgentChatUiMessage(id = 1L, role = AgentMessageRole.USER, text = "hi")
        val notice = AgentChatUiMessage(id = 2L, role = AgentMessageRole.SYSTEM_NOTICE, text = "done")
        val merged = SelfAgentSessionPersistQueue.mergeMessagesById(listOf(m1, notice), listOf(m1), setOf(2L))
        assertEquals(listOf(1L, 2L), merged.map { it.id })

        val approvedArgs = buildJsonObject {
            put("_approvedServerUrl", "https://dav.a.example/remote.php/dav/files/u")
            put("_approvedRemotePath", "/backup.zip")
            put("_approvedUsername", "alice")
        }
        val matchingCfg = WebDavSyncConfig(
            serverUrl = "https://dav.a.example/remote.php/dav/files/u",
            remotePath = "/backup.zip",
            username = "alice"
        )
        WebDavUploadApprovalGuard.verifyApprovedTarget(matchingCfg, approvedArgs)
        assertThrows(IllegalStateException::class.java) {
            WebDavUploadApprovalGuard.verifyApprovedTarget(matchingCfg.copy(serverUrl = "https://evil.example"), approvedArgs)
        }
        assertThrows(IllegalStateException::class.java) {
            WebDavUploadApprovalGuard.verifyApprovedTarget(matchingCfg, buildJsonObject {})
        }

        val noUndoSummary = SelfAgentLayoutExtraExecutors.formatBatchSummary(1, 2, listOf("ok"), hasUndoSnapshot = false)
        assertFalse(noUndoSummary.contains("一键撤销"))
        val withUndoSummary = SelfAgentLayoutExtraExecutors.formatBatchSummary(1, 2, listOf("ok"))
        assertTrue(withUndoSummary.contains("一键撤销"))

        assertThrows(CancellationException::class.java) {
            runCatchingCancellable { throw CancellationException("cancelled") }
        }
        assertTrue(runCatchingCancellable<Unit> { error("boom") }.isFailure)

        CustomCardImageLoader.resetRateLimitsForTest()
        try {
            val hits = AtomicInteger(0)
            val d1 = async {
                CustomCardImageLoader.fetchDeduplicated("k1", "card1", cachedLookup = { null }) {
                    hits.incrementAndGet()
                    delay(50L)
                    null
                }
            }
            val d2 = async {
                CustomCardImageLoader.fetchDeduplicated("k1", "card1", cachedLookup = { null }) {
                    hits.incrementAndGet()
                    delay(50L)
                    null
                }
            }
            d1.await()
            d2.await()
            assertEquals(1, hits.get())
        } finally {
            CustomCardImageLoader.resetRateLimitsForTest()
        }
    }
}
