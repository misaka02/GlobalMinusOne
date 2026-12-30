package com.example.globalminusone.screenassistant

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityEvent
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.NotificationPreferencesConfig
import com.example.globalminusone.screenassistant.NativeOcrStageCommand
import com.example.globalminusone.screenassistant.ScreenAssistantAttachmentManager
import com.example.globalminusone.data.security.SecretCipherEnvelope
import com.example.globalminusone.screenassistant.validateApiEndpointForConnect
import com.example.globalminusone.screenassistant.validateApiEndpointUrl
import com.example.globalminusone.service.overlay.AccessibilityServiceCapabilityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.InetAddress
import javax.crypto.KeyGenerator
import com.example.globalminusone.MAX_STASH_COPY_BYTES
import com.example.globalminusone.StashIngestOutcome
import com.example.globalminusone.formatStashIngestToast
import com.example.globalminusone.isWithinStashCopyLimit
import com.example.globalminusone.sanitizeStashFileName

class StashHardeningAndSecretCipherTest {

    @Test
    fun `stash copy limit permits unknown size and enforces 32MB ceiling`() {
        assertTrue(isWithinStashCopyLimit(null))
        assertTrue(isWithinStashCopyLimit(-1L))
        assertTrue(isWithinStashCopyLimit(0L))
        assertTrue(isWithinStashCopyLimit(MAX_STASH_COPY_BYTES))
        assertFalse(isWithinStashCopyLimit(MAX_STASH_COPY_BYTES + 1L))
    }

    @Test
    fun `stash file sanitization and outcome toast formatting remain deterministic`() {
        assertEquals("shared_file", sanitizeStashFileName("   "))
        assertEquals("__etc_passwd.txt", sanitizeStashFileName("../etc/passwd.txt"))
        assertTrue(formatStashIngestToast(StashIngestOutcome(savedCount = 2, skippedOversizeCount = 1)).contains("跳过"))
        assertTrue(formatStashIngestToast(StashIngestOutcome(savedCount = 0, skippedOversizeCount = 1)).contains("32 MB"))
        assertTrue(formatStashIngestToast(StashIngestOutcome(savedCount = 0, skippedOversizeCount = 0)).contains("未检测到"))
    }

    @Test
    fun `accessibility capability policy stays minimal idle and elevates only when needed`() {
        val idleReq = AccessibilityServiceCapabilityPolicy.requirements(
            config = AdvancedConfig(),
            inspectingScreenNow = false
        )
        assertFalse(idleReq.listenNotifications)
        assertFalse(idleReq.inspectScreenTree)

        val otpReq = AccessibilityServiceCapabilityPolicy.requirements(
            config = AdvancedConfig(autoCopyVerificationCode = true),
            inspectingScreenNow = false
        )
        assertTrue(otpReq.listenNotifications)
        assertFalse(otpReq.inspectScreenTree)

        val allowedPkgReq = AccessibilityServiceCapabilityPolicy.requirements(
            config = AdvancedConfig(
                notificationPreferences = NotificationPreferencesConfig(allowedPackages = setOf("com.example.chat"))
            ),
            inspectingScreenNow = true
        )
        assertTrue(allowedPkgReq.listenNotifications)
        assertTrue(allowedPkgReq.inspectScreenTree)

        val idleSpec = AccessibilityServiceCapabilityPolicy.resolve(AdvancedConfig(), inspectingScreenNow = false)
        assertEquals(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, idleSpec.eventTypes)
        assertTrue((idleSpec.flags and AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS) != 0)
        assertTrue((idleSpec.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS) != 0)
        assertTrue((idleSpec.flags and AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS) != 0)

        val activeSpec = AccessibilityServiceCapabilityPolicy.resolve(AdvancedConfig(), inspectingScreenNow = true)
        assertEquals(idleSpec.flags, activeSpec.flags)
        val otpSpec = AccessibilityServiceCapabilityPolicy.resolve(
            AdvancedConfig(autoCopyVerificationCode = true),
            inspectingScreenNow = false
        )
        assertTrue((otpSpec.eventTypes and AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) != 0)
    }

    @Test
    fun `secret cipher envelope encrypts with unique IV and rejects tampered ciphertext`() {
        val generator = KeyGenerator.getInstance("AES").apply { init(256) }
        val key = generator.generateKey()
        val secret = "sk-test-1234567890-abcdef"

        val encA = SecretCipherEnvelope.encryptWithKey(secret, key)
        val encB = SecretCipherEnvelope.encryptWithKey(secret, key)

        assertTrue(SecretCipherEnvelope.isEncrypted(encA))
        assertFalse(SecretCipherEnvelope.isEncrypted("enc_v1:legacy-plain-api-key"))
        assertNotEquals(encA, encB)
        assertFalse(encA.contains(secret))
        assertEquals(secret, SecretCipherEnvelope.decryptWithKey(encA, key))

        val tampered = encA.dropLast(2) + if (encA.endsWith("AA")) "BB" else "AA"
        assertTrue(runCatching { SecretCipherEnvelope.decryptWithKey(tampered, key) }.isFailure)
    }

    @Test
    fun `api endpoint url policy requires https for public hosts and verifies local http resolution`() {
        assertTrue(validateApiEndpointUrl("https://api.openai.com/v1").isSuccess)
        assertTrue(validateApiEndpointUrl("http://127.0.0.1:8080/ocr").isSuccess)
        assertTrue(validateApiEndpointUrl("http://localhost:5000/translate").isSuccess)
        assertTrue(validateApiEndpointUrl("http://[::1]:5000/translate").isSuccess)
        assertTrue(validateApiEndpointUrl("http://[fd12:3456:789a::1]:11434/v1").isSuccess)
        assertTrue(validateApiEndpointUrl("http://[fe80::1%25wlan0]:8080/ocr").isSuccess)
        assertTrue(validateApiEndpointUrl("http://192.168.1.25:11434/v1").isSuccess)
        assertTrue(validateApiEndpointUrl("http://10.0.0.5:8000/v1").isSuccess)
        assertTrue(validateApiEndpointUrl("http://172.16.4.2:8000/v1").isSuccess)

        // `.local` must NOT bypass syntax check without runtime private-IP DNS resolution proof.
        assertTrue(validateApiEndpointUrl("http://evil.local/v1").isFailure)
        assertTrue(
            validateApiEndpointForConnect("http://nas.local:11434/v1") {
                arrayOf(InetAddress.getByAddress("nas.local", byteArrayOf(192.toByte(), 168.toByte(), 1, 50)))
            }.isSuccess
        )
        assertTrue(
            validateApiEndpointForConnect("http://evil.local/v1") {
                arrayOf(InetAddress.getByAddress("evil.local", byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
            }.isFailure
        )

        val publicHttp = validateApiEndpointUrl("http://api.example.com/v1")
        assertTrue(publicHttp.isFailure)
        assertTrue(publicHttp.exceptionOrNull()?.message.orEmpty().contains("https://"))

        assertTrue(validateApiEndpointUrl("ftp://127.0.0.1/file").isFailure)
        assertTrue(validateApiEndpointUrl("not a url").isFailure)
    }

    @Test
    fun `root ocr stage command uses root-only dir and attachment stream enforces byte limit`() {
        val cmd = NativeOcrStageCommand.buildStageCommand(
            execPath = "/data/user/0/pkg/files/gmo-ocr",
            ortPath = "/data/user/0/pkg/files/libort.so",
            execSha256 = "a".repeat(64),
            ortSha256 = "b".repeat(64),
            stamp = "v2:test"
        )
        assertFalse(cmd.contains("/data/local/tmp"))
        assertTrue(cmd.contains("/data/local/gmo-ocr-root-v1"))
        assertTrue(cmd.contains("chmod 0700"))
        assertTrue(cmd.contains("chown 0:0"))
        assertTrue(cmd.contains("sha256sum"))

        val small = ScreenAssistantAttachmentManager.readBoundedUtf8Stream(
            ByteArrayInputStream("hello\tworld\n".toByteArray()),
            maxBytes = 32L
        )
        assertEquals("hello\tworld\n", small)
        assertTrue(
            runCatching {
                ScreenAssistantAttachmentManager.readBoundedUtf8Stream(
                    ByteArrayInputStream(ByteArray(64) { 'a'.code.toByte() }),
                    maxBytes = 32L
                )
            }.isFailure
        )
    }
}
