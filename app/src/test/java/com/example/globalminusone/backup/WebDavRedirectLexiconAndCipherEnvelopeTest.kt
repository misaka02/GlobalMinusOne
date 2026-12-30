package com.example.globalminusone.backup

import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.backup.WebDavEncryptedArchiveCodec
import com.example.globalminusone.data.backup.WebDavMkcolSocketClient
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.policy.BallSwipeDirection
import com.example.globalminusone.data.policy.EndpointUrlPolicy
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.security.SecretCipherEnvelope
import com.example.globalminusone.screenassistant.openValidatedHttpConnection
import com.example.globalminusone.system.computeBatteryPowerWatts
import com.example.globalminusone.system.computeSpeedBytesPerSec
import com.example.globalminusone.system.normalizeBatteryCurrentMa
import com.example.globalminusone.ui.panel.cards.AppUsageTransition
import com.example.globalminusone.ui.panel.cards.summarizeAppUsage
import com.example.globalminusone.ui.settings.SettingsSearchIndex
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.KeyGenerator
import com.example.globalminusone.testsupport.startLoopbackHttpServer

class WebDavRedirectLexiconAndCipherEnvelopeTest {

    @Test
    fun `webdav options handles trailing slash same-origin 301 and blocks cross-origin auth leak`() {
        val crossAuth = AtomicReference<String?>(null)
        val targetHandle = startLoopbackHttpServer(useLoopbackInetAddress = true) { target ->
            target.createContext("/target") { ex ->
                crossAuth.set(ex.requestHeaders.getFirst("Authorization"))
                ex.sendResponseHeaders(200, -1)
                ex.close()
            }
        }
        val targetServer = targetHandle.server

        val davHandle = startLoopbackHttpServer(useLoopbackInetAddress = true) { dav ->
            dav.createContext("/dav/") { ex ->
                when {
                    ex.requestMethod == "OPTIONS" -> ex.sendResponseHeaders(200, -1)
                    ex.requestMethod == "MKCOL" -> ex.sendResponseHeaders(201, -1)
                    else -> ex.sendResponseHeaders(405, -1)
                }
                ex.close()
            }
            dav.createContext("/alias/") { ex ->
                ex.responseHeaders.add("Location", "http://127.0.0.1:${dav.address.port}/dav/")
                ex.sendResponseHeaders(301, -1)
                ex.close()
            }
            dav.createContext("/evil/") { ex ->
                ex.responseHeaders.add("Location", "http://127.0.0.1:${targetServer.address.port}/target")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
        }
        val davServer = davHandle.server

        try {
            val port = davServer.address.port
            val okRes = runBlocking {
                WebDavSyncClient.testConnection(
                    WebDavSyncConfig(serverUrl = "http://127.0.0.1:$port/alias", username = "u", password = "p")
                )
            }
            assertTrue("Loopback request failed: ${okRes.exceptionOrNull()?.stackTraceToString()}", okRes.isSuccess)

            val mkcolCode = WebDavMkcolSocketClient.mkcol(
                dirUrl = URL("http://127.0.0.1:$port/dav/My%20Backup/"),
                basicAuthHeader = "Basic dTpw",
                connectTimeoutMs = 3000,
                readTimeoutMs = 3000
            )
            assertEquals(201, mkcolCode)

            val crossRes = runBlocking {
                WebDavSyncClient.testConnection(
                    WebDavSyncConfig(serverUrl = "http://127.0.0.1:$port/evil", username = "u", password = "p")
                )
            }
            assertTrue(crossRes.isFailure)
            assertNull(crossAuth.get())
        } finally {
            davHandle.stop()
            targetHandle.stop()
        }
    }

    @Test
    fun `lexicon download follows validated 302 redirect and url policy blocks userinfo or query`() {
        val handle = startLoopbackHttpServer(useLoopbackInetAddress = true) { server ->
            server.createContext("/start") { ex ->
                ex.responseHeaders.add("Location", "/final.tsv")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            server.createContext("/final.tsv") { ex ->
                val body = "hello\t你好".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
        }
        val server = handle.server
        try {
            val conn = openValidatedHttpConnection(URL("http://127.0.0.1:${server.address.port}/start"))
            try {
                assertEquals(200, conn.responseCode)
                assertEquals("hello\t你好", conn.inputStream.bufferedReader().readText())
            } finally {
                conn.disconnect()
            }
        } finally {
            handle.stop()
        }

        assertTrue(WebDavEncryptedArchiveCodec.validateWebDavBaseUrl("https://u:p@dav.example.com/dav").isFailure)
        assertTrue(WebDavEncryptedArchiveCodec.validateWebDavBaseUrl("https://dav.example.com/dav?token=1").isFailure)
        assertTrue(EndpointUrlPolicy.validateSyntactic("https://dav.example.com/dav#frag", "bad", "https", rejectUserInfoAndQuery = true).isFailure)
    }

    @Test
    fun `shared secret cipher envelope validates iv length and rejects corrupt tag`() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val enc = SecretCipherEnvelope.encryptWithKey("webdav-passphrase", key)
        assertTrue(SecretCipherEnvelope.isEncrypted(enc))
        assertEquals("webdav-passphrase", SecretCipherEnvelope.decryptWithKey(enc, key))
        assertFalse(SecretCipherEnvelope.isEncrypted("enc_v1:AQID:AQID"))
        assertTrue(runCatching { SecretCipherEnvelope.decryptWithKey("enc_v1:AQID:AQID", key) }.isFailure)
    }

    @Test
    fun `trigger mode profiles preserve independent configs across switches and enforce safe ball behavior`() {
        val initial = TriggerConfig(triggerWay = TriggerWay.SLIDE, touchHeightPercent = 28, touchOffsetPercent = 40)
        val toSidePull = TriggerModeProfilePolicy.switchTriggerWay(initial, TriggerWay.SIDE_PULLDOWN)
        assertEquals(TriggerWay.SIDE_PULLDOWN, toSidePull.triggerWay)
        assertEquals(TriggerPosition.LEFT, toSidePull.triggerPosition)

        val editedSidePull = TriggerModeProfilePolicy.syncActiveProfile(
            toSidePull.withPosition(TriggerPosition.RIGHT).withTouchGeometry(offsetPercent = 20, heightPercent = 35, widthPercent = 5)
        )
        val toBall = TriggerModeProfilePolicy.switchTriggerWay(editedSidePull, TriggerWay.SUSPENSION_BALL)
        assertEquals(TriggerWay.SUSPENSION_BALL, toBall.triggerWay)

        val backToSlide = TriggerModeProfilePolicy.switchTriggerWay(toBall, TriggerWay.SLIDE)
        assertEquals(28, backToSlide.touchHeightPercent)
        assertEquals(40, backToSlide.touchOffsetPercent)

        val backToSidePull = TriggerModeProfilePolicy.switchTriggerWay(backToSlide, TriggerWay.SIDE_PULLDOWN)
        assertEquals(TriggerPosition.RIGHT, backToSidePull.triggerPosition)
        assertEquals(35, backToSidePull.touchHeightPercent)

        val defaultBall = SuspensionBallConfig(longPressAction = GestureAction.LOCK, positionLocked = false)
        assertNull(TriggerModeProfilePolicy.resolveBallLongPressOutcome(defaultBall, dragged = false))
        assertEquals(GestureAction.NONE, TriggerModeProfilePolicy.resolveBallSwipeAction(defaultBall, BallSwipeDirection.LEFT))
        val lockedCustomBall = defaultBall.copy(
            positionLocked = true,
            interactionMode = SuspensionBallInteractionMode.CUSTOM_GESTURES,
            swipeLeftAction = GestureAction.BACK,
            defaultShowSide = ShowSideMode.FOLLOW_TRIGGER,
            posXPercent = 0.85f
        )
        assertEquals(GestureAction.LOCK, TriggerModeProfilePolicy.resolveBallLongPressOutcome(lockedCustomBall, dragged = false))
        assertEquals(GestureAction.BACK, TriggerModeProfilePolicy.resolveBallSwipeAction(lockedCustomBall, BallSwipeDirection.LEFT))
        assertEquals(TriggerSide.RIGHT, TriggerModeProfilePolicy.resolveBallOpenSide(lockedCustomBall))
    }

    @Test
    fun `usage summary computes per-app ranking hourly buckets and monitor normalizes units`() {
        val start = 0L
        val end = 24L * 3_600_000L
        val summary = summarizeAppUsage(
            events = listOf(
                AppUsageTransition("com.a", 1_000L, foreground = true, className = "Main"),
                AppUsageTransition("com.a", 3_601_000L, foreground = false, className = "Main"),
                AppUsageTransition("com.b", 4_000_000L, foreground = true, className = "Home"),
                AppUsageTransition("com.b", 4_600_000L, foreground = false, className = "Home")
            ),
            start = start,
            end = end
        )
        assertEquals(2, summary.perApp.size)
        assertEquals("com.a", summary.perApp[0].packageName)
        assertEquals(3_600_000L, summary.perApp[0].foregroundMillis)
        assertTrue(summary.perApp[0].hourlyMillis[0] > 3_500_000L)
        assertEquals(600_000L, summary.perApp[1].foregroundMillis)

        assertEquals(-450, normalizeBatteryCurrentMa(450_000, isCharging = false))
        assertEquals(1800, normalizeBatteryCurrentMa(-1800, isCharging = true))
        assertEquals(4.5f, computeBatteryPowerWatts(1000, 4500), 0.01f)
        assertEquals(2048L, computeSpeedBytesPerSec(4096L, 2000L))
    }

    @Test
    fun `subpanel kind defaults cleanly for legacy json and search index discovers all new settings`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val fileSub = SubPanelConfig(id = "f1", name = "我的文件", kind = SubPanelKind.FILE_MANAGER)
        val decoded = json.decodeFromString<SubPanelConfig>(json.encodeToString(fileSub))
        assertEquals(SubPanelKind.FILE_MANAGER, decoded.kind)

        val legacyDecoded = json.decodeFromString<SubPanelConfig>("""{"id":"old","name":"旧子面板"}""")
        assertEquals(SubPanelKind.CARDS, legacyDecoded.kind)

        assertTrue(SettingsSearchIndex.search("WebDAV").any { it.id == "cfg_webdav_sync" })
        assertTrue(SettingsSearchIndex.search("Spotlight").any { it.id == "extend_spotlight_prefix" })
        assertTrue(SettingsSearchIndex.search("Markdown").any { it.id == "card_markdown_note" })
        assertTrue(SettingsSearchIndex.search("中转站").any { it.id == "card_transfer_stash" })
        assertTrue(SettingsSearchIndex.search("独立浏览器").any { it.id == "panel_standalone_subpanel" })
        assertTrue(SettingsSearchIndex.search("功耗网速").any { it.id == "panel_live_monitor" })
        assertTrue(SettingsSearchIndex.search("使用排行").any { it.id == "panel_usage_ranking" })
    }

    @Test
    fun `redirect target verification blocks cross-origin SSRF to private and loopback hosts`() {
        val origin = URL("https://cdn.example.com/lexicon.tsv.gz")
        val sameOrigin = URL("https://cdn.example.com/v2/lexicon.tsv.gz")
        assertTrue(
            EndpointUrlPolicy.verifyRedirectTarget(origin, sameOrigin, "HTTPS required") {
                arrayOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
            }.isSuccess
        )

        val publicNext = URL("https://mirror.example.org/lexicon.tsv.gz")
        assertTrue(
            EndpointUrlPolicy.verifyRedirectTarget(origin, publicNext, "HTTPS required") {
                arrayOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
            }.isSuccess
        )

        val localIp = URL("http://127.0.0.1:8080/secret")
        assertTrue(EndpointUrlPolicy.verifyRedirectTarget(origin, localIp, "HTTPS required").isFailure)

        val metadataHttps = URL("https://169.254.169.254/latest/meta-data")
        assertTrue(EndpointUrlPolicy.verifyRedirectTarget(origin, metadataHttps, "HTTPS required").isFailure)

        val dnsRebind = URL("https://rebind.example.com/lexicon")
        assertTrue(
            EndpointUrlPolicy.verifyRedirectTarget(origin, dnsRebind, "HTTPS required") {
                arrayOf(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 5)))
            }.isFailure
        )
    }
}
