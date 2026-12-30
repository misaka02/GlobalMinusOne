package com.example.globalminusone.backup

import com.example.globalminusone.core.result.AppErrorKind
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.backup.BackupRecoveryCleanup
import com.example.globalminusone.data.backup.CloudBackupArchiveHelper
import com.example.globalminusone.data.backup.CloudSyncErrorClassifier
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.RestoreTransactionJournal
import com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator
import com.example.globalminusone.data.backup.WebDavEncryptedArchiveCodec
import com.example.globalminusone.data.backup.WebDavHttpException
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.VersionedWebDavConfig
import com.example.globalminusone.data.backup.sanitizeExternalBackupShellCards
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.policy.ShellCommandSpec
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.data.policy.runWithInterruptibleDecodeTimeout
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.testsupport.FakeTestContext
import com.example.globalminusone.testsupport.MemoryPreferences
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupAndCloudSyncHardeningTest {

    @Test
    fun runCloudIoPropagatesCancellationExceptionWithoutSwallowing() = runTest {
        var caughtCancellation = false
        try {
            CloudBackupArchiveHelper.runCloudIo(Dispatchers.Unconfined, "TestCloud") {
                throw CancellationException("caller cancelled")
            }
        } catch (e: CancellationException) {
            caughtCancellation = e.message == "caller cancelled"
        }
        assertTrue("runCloudIo must propagate CancellationException", caughtCancellation)
    }

    @Test
    fun webDavAutoSyncCoordinatorPropagatesCancellationFromUploader() = runTest {
        WebDavAutoSyncCoordinator.resetForTest()
        val tempDir = Files.createTempDirectory("gmo-autosync-cancel").toFile()
        val fakeCtx = FakeTestContext(tempDir)
        val repo = MinusOneRepository(MemoryPreferences())
        val state = GlobalMinusOneState(pages = listOf(PageConfig(id = "p1", name = "Main")))
        val snapshot = DecodedNativeBackup(NativeBackupPayload(state = state), emptyMap())
        val cfg = WebDavSyncConfig(
            serverUrl = "https://dav.example.com/dav",
            encryptionPassphrase = "secret-passphrase",
            autoSyncWifiEnabled = true
        )
        var cancelled = false
        try {
            WebDavAutoSyncCoordinator.runAutoSyncIfEligible(
                context = fakeCtx,
                isUnmeteredWifiCheck = { true },
                snapshotCapture = { _, _ -> snapshot },
                uploader = { _, _, _, _ -> throw CancellationException("sync job cancelled") },
                configLoader = { VersionedWebDavConfig(generation = 1L, config = cfg) },
                repositoryProvider = { repo }
            )
        } catch (e: CancellationException) {
            cancelled = e.message == "sync job cancelled"
        } finally {
            WebDavAutoSyncCoordinator.resetForTest()
            tempDir.deleteRecursively()
        }
        assertTrue("WebDavAutoSyncCoordinator must propagate CancellationException", cancelled)
    }

    @Test
    fun cardImageDecodeTimeoutPropagatesCancellationAndSwallowsCloseErrorOnCancel() = runBlocking {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val active = AtomicReference<Closeable?>(null)
            var caughtCancel = false
            try {
                runWithInterruptibleDecodeTimeout(executor, 5_000L, active) {
                    throw CancellationException("decode cancelled")
                }
            } catch (e: CancellationException) {
                caughtCancel = e.message == "decode cancelled"
            }
            assertTrue("runWithInterruptibleDecodeTimeout must propagate CancellationException", caughtCancel)

            val closeAttempted = AtomicBoolean(false)
            val throwingCloseable = Closeable {
                closeAttempted.set(true)
                throw IOException("close failure")
            }
            active.set(throwingCloseable)
            var timedOut = false
            try {
                runWithInterruptibleDecodeTimeout(executor, 60L, active) {
                    Thread.sleep(5_000L)
                }
            } catch (_: CancellationException) {
                timedOut = true
            }
            assertTrue(timedOut)
            assertTrue(closeAttempted.get())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun cloudSyncErrorClassifierCategorizesFailuresDeterministically() {
        assertEquals(AppErrorKind.AUTH, CloudSyncErrorClassifier.classify(WebDavHttpException(401, "auth")))
        assertEquals(AppErrorKind.AUTH, CloudSyncErrorClassifier.classify(WebDavHttpException(403, "forbidden")))
        assertEquals(AppErrorKind.CONFLICT, CloudSyncErrorClassifier.classify(WebDavHttpException(412, "precondition")))
        assertEquals(AppErrorKind.NETWORK, CloudSyncErrorClassifier.classify(WebDavHttpException(503, "unavailable")))
        assertEquals(AppErrorKind.AUTH, CloudSyncErrorClassifier.classify(IllegalStateException("Google invalid_grant")))
        assertEquals(AppErrorKind.CONFLICT, CloudSyncErrorClassifier.classify(IllegalStateException("远端存在并发冲突")))
        assertEquals(AppErrorKind.VALIDATION, CloudSyncErrorClassifier.classify(SerializationException("bad json")))
        assertEquals(AppErrorKind.VALIDATION, CloudSyncErrorClassifier.classify(GeneralSecurityException("bad tag")))
        assertEquals(AppErrorKind.VALIDATION, CloudSyncErrorClassifier.classify(IllegalArgumentException("bad arg")))
        assertEquals(AppErrorKind.NETWORK, CloudSyncErrorClassifier.classify(IOException("timeout")))
        assertEquals(AppErrorKind.STORAGE, CloudSyncErrorClassifier.classify(IllegalStateException("disk full")))
    }

    @Test
    fun encryptedArchiveCodecRejectsCorruptedHeaderIterationsAndTamperedCiphertext() {
        val plain = "valid-backup-zip-bytes".toByteArray(Charsets.UTF_8)
        val encrypted = WebDavEncryptedArchiveCodec.encryptSnapshot(plain, "passphrase-1234", iterations = 10_000)

        // Wrong passphrase fails.
        assertTrue(runCatching { WebDavEncryptedArchiveCodec.decryptSnapshot(encrypted, "wrong-passphrase") }.isFailure)
        // Truncated header fails.
        assertTrue(runCatching { WebDavEncryptedArchiveCodec.decryptSnapshot(encrypted.copyOf(16), "passphrase-1234") }.isFailure)
        // Corrupted magic fails.
        val badMagic = encrypted.copyOf().apply { this[0] = 'X'.code.toByte() }
        assertFalse(WebDavEncryptedArchiveCodec.isEncryptedSnapshot(badMagic))
        assertTrue(runCatching { WebDavEncryptedArchiveCodec.decryptSnapshot(badMagic, "passphrase-1234") }.isFailure)
        // Unsupported version fails.
        val badVersion = encrypted.copyOf().apply { this[4] = 9 }
        assertTrue(runCatching { WebDavEncryptedArchiveCodec.decryptSnapshot(badVersion, "passphrase-1234") }.isFailure)
        // Out-of-bounds iteration count fails.
        val badIterLow = encrypted.copyOf()
        ByteBuffer.wrap(badIterLow, 5, 4).putInt(100)
        assertTrue(runCatching { WebDavEncryptedArchiveCodec.decryptSnapshot(badIterLow, "passphrase-1234") }.isFailure)
        val badIterHigh = encrypted.copyOf()
        ByteBuffer.wrap(badIterHigh, 5, 4).putInt(9_000_000)
        assertTrue(runCatching { WebDavEncryptedArchiveCodec.decryptSnapshot(badIterHigh, "passphrase-1234") }.isFailure)
        // Tampered ciphertext/GCM tag fails.
        val tamperedBody = encrypted.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 0x55).toByte() }
        assertTrue(runCatching { WebDavEncryptedArchiveCodec.decryptSnapshot(tamperedBody, "passphrase-1234") }.isFailure)
        // Tampered header AAD byte (salt) fails.
        val tamperedSalt = encrypted.copyOf().apply { this[12] = (this[12].toInt() xor 0x01).toByte() }
        assertTrue(runCatching { WebDavEncryptedArchiveCodec.decryptSnapshot(tamperedSalt, "passphrase-1234") }.isFailure)
    }

    @Test
    fun backupRecoveryAndJournalRejectInvalidUtf8AndCorruptJournalFiles() {
        val tempDir = Files.createTempDirectory("gmo-backup-hardening").toFile()
        try {
            val badUtf8Bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x80.toByte())
            val invalidZip = File(tempDir, "before-bad-utf8.zip")
            ZipOutputStream(invalidZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(badUtf8Bytes)
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("configuration.json"))
                zos.write("{}".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            assertFalse(BackupRecoveryCleanup.isReadableRecoveryZip(invalidZip))
            assertTrue(runCatching { NativeBackupCodec.read(invalidZip.inputStream()) }.isFailure)

            val journalDir = File(tempDir, "native-backup-recovery").apply { mkdirs() }
            File(journalDir, "restore-tx-corrupt.journal").writeText("{not valid json", Charsets.UTF_8)
            val unresolved = RestoreTransactionJournal.listUnresolved(tempDir)
            assertEquals(1, unresolved.size)
            assertEquals(RestoreTransactionJournal.PHASE_CORRUPT_JOURNAL, unresolved.single().phase)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun webDavDownloadPreviewReturnsFailureOnMalformedJsonInsideEncryptedArchive() = runTest {
        val badConfigBytes = "{broken json".toByteArray(Charsets.UTF_8)
        val manifestJson = """{"format":"GlobalMinusOne","version":1,"hashes":{"configuration.json":"${NativeBackupCodec.sha256(badConfigBytes)}"}}"""
        val zipBytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(manifestJson.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("configuration.json"))
                zos.write(badConfigBytes)
                zos.closeEntry()
            }
        }.toByteArray()
        val encrypted = WebDavEncryptedArchiveCodec.encryptSnapshot(zipBytes, "passphrase-1234", iterations = 10_000)

        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/dav/GlobalMinusOne/snapshot-v1.gmo.enc") { ex ->
            ex.responseHeaders.add("ETag", "\"etag-bad-json\"")
            ex.sendResponseHeaders(200, encrypted.size.toLong())
            ex.responseBody.use { it.write(encrypted) }
        }
        val tempDir = Files.createTempDirectory("gmo-webdav-badjson").toFile()
        server.start()
        try {
            val fakeCtx = FakeTestContext(tempDir)
            val repo = MinusOneRepository(MemoryPreferences())
            val cfg = WebDavSyncConfig(
                serverUrl = "http://127.0.0.1:${server.address.port}/dav",
                remotePath = "GlobalMinusOne/snapshot-v1.gmo.enc",
                encryptionPassphrase = "passphrase-1234"
            )
            val res = WebDavSyncClient.downloadAndPreviewSnapshot(fakeCtx, repo, cfg, ioDispatcher = Dispatchers.IO)
            assertTrue("Malformed remote configuration.json must yield Result.failure", res.isFailure)
            assertTrue(
                "Error should explain parse failure, got: ${res.exceptionOrNull()?.message}",
                res.exceptionOrNull()?.message.orEmpty().contains("解析失败") ||
                    res.exceptionOrNull() is IllegalArgumentException ||
                    res.exceptionOrNull() is IllegalStateException
            )
        } finally {
            server.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun sanitizeExternalBackupShellCardsHardensPagesLibraryAndProfilesWithoutCrashingOnCorruptProfile() {
        val unsafeRootCard = ComponentItem(
            id = "shell-root",
            type = ComponentType.SHELL_COMMAND,
            intentUri = ShellCommandSpec(
                command = "id",
                mode = ShellExecutionMode.ROOT,
                requireConfirm = false
            ).encodeToIntentUri()
        )
        val nestedProfileState = GlobalMinusOneState(
            pages = listOf(PageConfig(id = "p-snap", name = "Snap", components = listOf(unsafeRootCard)))
        )
        val state = GlobalMinusOneState(
            pages = listOf(PageConfig(id = "p-main", name = "Main", components = listOf(unsafeRootCard))),
            subPanelLibrary = listOf(
                SubPanelTemplate(
                    id = "tpl-1",
                    name = "Tpl",
                    pages = listOf(PageConfig(id = "p-tpl", name = "TplPage", components = listOf(unsafeRootCard)))
                )
            ),
            profiles = listOf(
                ConfigProfile(
                    id = "prof-ok",
                    name = "Valid",
                    stateJson = NativeBackupCodec.json.encodeToString(GlobalMinusOneState.serializer(), nestedProfileState)
                ),
                ConfigProfile(id = "prof-bad", name = "Broken", stateJson = "{corrupt")
            )
        )

        val cleaned = sanitizeExternalBackupShellCards(state)
        assertTrue(ShellCommandSpec.fromComponent(cleaned.pages[0].components[0]).requireConfirm)
        assertTrue(ShellCommandSpec.fromComponent(cleaned.subPanelLibrary[0].pages[0].components[0]).requireConfirm)
        val decodedProf = NativeBackupCodec.json.decodeFromString<GlobalMinusOneState>(cleaned.profiles[0].stateJson)
        assertTrue(ShellCommandSpec.fromComponent(decodedProf.pages[0].components[0]).requireConfirm)
        assertEquals("{corrupt", cleaned.profiles[1].stateJson)
    }
}
