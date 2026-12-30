package com.example.globalminusone.service.overlay

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.BatteryCurrentUnitMode
import com.example.globalminusone.data.backup.WebDavEncryptedArchiveCodec
import com.example.globalminusone.data.backup.WebDavMkcolSocketClient
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.resolveEffectiveBaseUrlForDirs
import com.example.globalminusone.data.policy.BallSwipeDirection
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.service.overlay.BALL_HALO_PADDING_DP
import com.example.globalminusone.service.overlay.computeBallPercentFromWindowOrigin
import com.example.globalminusone.service.overlay.computeBallWindowGeometry
import com.example.globalminusone.service.overlay.computeEffectiveBallScale
import com.example.globalminusone.service.overlay.computeRubberBandOffset
import com.example.globalminusone.service.overlay.resolveBallSwipeDirection
import com.example.globalminusone.system.HardwareStatus
import com.example.globalminusone.system.normalizeBatteryCurrentMa
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class SuspensionBallGeometryAndWebDavTunnelTest {

    @Test
    fun `ball geometry round-trips edge percentages and respects halo padding`() {
        val density = 3f
        val radiusDp = 24
        val geom = computeBallWindowGeometry(
            screenWidth = 1080,
            screenHeight = 2400,
            radiusDp = radiusDp,
            density = density,
            posXPercent = 0.0f,
            posYPercent = 0.5f
        )
        val expectedPad = (BALL_HALO_PADDING_DP * density).toInt()
        assertEquals(expectedPad, geom.padPx)
        assertEquals((radiusDp * 2 * density).toInt(), geom.visualSizePx)
        assertEquals(geom.visualSizePx + expectedPad * 2, geom.windowSizePx)
        assertEquals(-expectedPad, geom.windowX)

        val (pctX, pctY) = computeBallPercentFromWindowOrigin(
            windowX = geom.windowX,
            windowY = geom.windowY,
            screenWidth = 1080,
            screenHeight = 2400,
            radiusDp = radiusDp,
            density = density
        )
        assertEquals(0.02f, pctX, 0.001f)
        assertEquals(0.5f, pctY, 0.01f)
    }

    @Test
    fun `ball rubber band, scale interpolation, and swipe direction behave monotonically`() {
        assertEquals(0f, computeRubberBandOffset(0f, 36f), 0.001f)
        val rightSmall = computeRubberBandOffset(20f, 36f)
        val rightHuge = computeRubberBandOffset(500f, 36f)
        assertTrue(rightSmall in 0f..36f)
        assertTrue(rightHuge in rightSmall..36f)
        assertEquals(-rightSmall, computeRubberBandOffset(-20f, 36f), 0.001f)

        assertTrue(computeEffectiveBallScale(1f, pressProgress = 1f, dragProgress = 0f, pulseProgress = 0f) < 1f)
        assertTrue(computeEffectiveBallScale(1f, pressProgress = 0f, dragProgress = 1f, pulseProgress = 0f) > 1f)
        assertTrue(computeEffectiveBallScale(1f, pressProgress = 0f, dragProgress = 0f, pulseProgress = 0.5f) > 1f)
        assertEquals(
            0.75f,
            computeEffectiveBallScale(0.5f, pressProgress = 1f, dragProgress = 0f, pulseProgress = 0f),
            0.001f
        )
        assertEquals(
            1.32f,
            computeEffectiveBallScale(1.4f, pressProgress = 0f, dragProgress = 1f, pulseProgress = 0.5f),
            0.001f
        )

        assertEquals(BallSwipeDirection.UP, resolveBallSwipeDirection(4f, -40f))
        assertEquals(BallSwipeDirection.DOWN, resolveBallSwipeDirection(-4f, 40f))
        assertEquals(BallSwipeDirection.LEFT, resolveBallSwipeDirection(-40f, 8f))
        assertEquals(BallSwipeDirection.RIGHT, resolveBallSwipeDirection(40f, -8f))
    }

    @Test
    fun `battery current normalization adapts fast-charge mA vs microamp standby and serializes`() {
        assertEquals(
            12_000,
            normalizeBatteryCurrentMa(12_000, isCharging = true, voltageMv = 8_800, mode = BatteryCurrentUnitMode.AUTO)
        )
        assertEquals(
            -8,
            normalizeBatteryCurrentMa(
                8_000,
                isCharging = false,
                voltageMv = 4_000,
                mode = BatteryCurrentUnitMode.AUTO,
                observedPeakAbsRaw = 450_000L
            )
        )
        assertEquals(
            -450,
            normalizeBatteryCurrentMa(450_000, isCharging = false, voltageMv = 4_000, mode = BatteryCurrentUnitMode.AUTO)
        )
        assertEquals(
            24,
            normalizeBatteryCurrentMa(24_000, isCharging = true, voltageMv = 12_000, mode = BatteryCurrentUnitMode.AUTO)
        )
        assertEquals(
            -8,
            normalizeBatteryCurrentMa(8_000, isCharging = false, mode = BatteryCurrentUnitMode.MICRO_AMP)
        )
        assertEquals(
            30_000,
            normalizeBatteryCurrentMa(30_000, isCharging = true, mode = BatteryCurrentUnitMode.MILLI_AMP)
        )

        val hw = HardwareStatus(0f, 0f, 0, 0f, 0f, 0, 80, false, 30f, 4000, totalRxBytes = 1024L, totalTxBytes = 2048L)
        assertEquals(3072L, hw.totalRxBytes + hw.totalTxBytes)

        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val encoded = json.encodeToString(AdvancedConfig(batteryCurrentUnitMode = BatteryCurrentUnitMode.MICRO_AMP))
        assertEquals(BatteryCurrentUnitMode.MICRO_AMP, json.decodeFromString<AdvancedConfig>(encoded).batteryCurrentUnitMode)
        assertEquals(BatteryCurrentUnitMode.AUTO, json.decodeFromString<AdvancedConfig>("{}").batteryCurrentUnitMode)
    }

    @Test
    fun `webdav client follows same-origin redirects on HEAD PUT GET and blocks cross-origin`() {
        val evilExecutor = Executors.newFixedThreadPool(2)
        val evilServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16).apply {
            executor = evilExecutor
        }
        val crossAuth = AtomicReference<String?>(null)
        evilServer.createContext("/leak") { ex ->
            crossAuth.set(ex.requestHeaders.getFirst("Authorization"))
            ex.sendResponseHeaders(200, -1)
            ex.close()
        }
        evilServer.start()

        val davExecutor = Executors.newFixedThreadPool(4)
        val davServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16).apply {
            executor = davExecutor
        }
        val storedBytes = AtomicReference<ByteArray>(ByteArray(0))
        davServer.createContext("/redirect") { ex ->
            ex.requestBody.use { it.readBytes() }
            val target = "/final?v=1"
            val code = if (ex.requestMethod == "PUT") 307 else 302
            ex.responseHeaders.set("Connection", "close")
            ex.responseHeaders.add("Location", target)
            ex.sendResponseHeaders(code, -1)
            ex.close()
        }
        davServer.createContext("/final") { ex ->
            val reqBytes = ex.requestBody.use { it.readBytes() }
            ex.responseHeaders.set("Connection", "close")
            when (ex.requestMethod) {
                "HEAD" -> ex.sendResponseHeaders(405, -1)
                "PUT" -> {
                    storedBytes.set(reqBytes)
                    ex.responseHeaders.add("ETag", "\"v2\"")
                    ex.sendResponseHeaders(201, -1)
                }
                "GET" -> {
                    val data = storedBytes.get()
                    ex.responseHeaders.add("ETag", "\"v2\"")
                    val isRange = ex.requestHeaders.getFirst("Range") != null
                    val body = if (isRange && data.isNotEmpty()) data.copyOfRange(0, 1) else data
                    ex.sendResponseHeaders(if (isRange) 206 else 200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                else -> ex.sendResponseHeaders(405, -1)
            }
            ex.close()
        }
        davServer.createContext("/evil") { ex ->
            ex.requestBody.use { it.readBytes() }
            ex.responseHeaders.set("Connection", "close")
            ex.responseHeaders.add("Location", "http://127.0.0.1:${evilServer.address.port}/leak")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        davServer.start()

        try {
            val port = davServer.address.port
            val cfg = WebDavSyncConfig(serverUrl = "http://127.0.0.1:$port", username = "u", password = "p")
            val payload = "encrypted-webdav-snapshot".toByteArray(Charsets.UTF_8)
            val (putCode, putTag) = WebDavSyncClient.uploadBytes(URL("http://127.0.0.1:$port/redirect"), payload, cfg)
            assertEquals(201, putCode)
            assertEquals("\"v2\"", putTag)

            val probe = WebDavSyncClient.probeRemoteValidator(URL("http://127.0.0.1:$port/redirect"), cfg)
            assertFalse("unexpected uncertain probe: $probe", probe.uncertain)
            assertTrue("expected exists: $probe", probe.exists)
            assertEquals("probe=$probe", "\"v2\"", probe.etag)

            val (downloaded, dlTag) = WebDavSyncClient.downloadBoundedBytes(URL("http://127.0.0.1:$port/redirect"), cfg)
            assertEquals("encrypted-webdav-snapshot", downloaded.toString(Charsets.UTF_8))
            assertEquals("\"v2\"", dlTag)

            assertTrue(
                runCatching { WebDavSyncClient.downloadBoundedBytes(URL("http://127.0.0.1:$port/evil"), cfg) }.isFailure
            )
            assertNull(crossAuth.get())

            val origin = URL("https://dav.example.com/root/")
            assertTrue(
                WebDavEncryptedArchiveCodec.verifySameOriginRedirect(
                    origin,
                    URL("https://dav.example.com/v2/?token=ok")
                ).isSuccess
            )
            assertTrue(
                WebDavEncryptedArchiveCodec.verifySameOriginRedirect(
                    origin,
                    URL("https://user:pass@dav.example.com/v2/")
                ).isFailure
            )

            val redirBase = resolveEffectiveBaseUrlForDirs(
                baseUrl = URL("https://dav.example.com/alias"),
                targetUrl = URL("https://dav.example.com/alias/SubA/SubB/snap.enc"),
                finalTargetUrl = URL("https://dav.example.com/v2/dav/SubA/SubB/snap.enc")
            )
            assertEquals("https://dav.example.com/v2/dav", redirBase.toString())
            val redirDirs = WebDavSyncClient.computeWebDavParentDirs(
                redirBase,
                URL("https://dav.example.com/v2/dav/SubA/SubB/snap.enc")
            )
            assertEquals(2, redirDirs.size)
            assertEquals("https://dav.example.com/v2/dav/SubA/", redirDirs[0].toString())
            assertEquals("https://dav.example.com/v2/dav/SubA/SubB/", redirDirs[1].toString())
        } finally {
            davServer.stop(0)
            evilServer.stop(0)
            davExecutor.shutdownNow()
            evilExecutor.shutdownNow()
        }
    }

    @Test
    fun `webdav mkcol supports system http proxy and connect tunnel preserves stream bytes`() {
        val requestLines = AtomicReference<String>("")
        val proxyServer = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val ready = CountDownLatch(1)
        val clientFinished = CountDownLatch(1)
        val worker = thread {
            ready.countDown()
            proxyServer.accept().use { client ->
                val raw = readHeadersUntilBlank(client)
                requestLines.set(raw)
                client.getOutputStream().write("HTTP/1.1 201 Created\r\nContent-Length: 0\r\n\r\n".toByteArray())
                client.getOutputStream().flush()
                clientFinished.await(3, TimeUnit.SECONDS)
            }
        }
        assertTrue(ready.await(2, TimeUnit.SECONDS))
        try {
            val selector = fixedHttpProxySelector(proxyServer.localPort)
            val code = WebDavMkcolSocketClient.mkcol(
                dirUrl = URL("http://127.0.0.1:8080/dav/Sub/"),
                basicAuthHeader = "Basic dTpw",
                connectTimeoutMs = 3_000,
                readTimeoutMs = 3_000,
                proxySelector = selector
            )
            assertEquals(201, code)
            val req = requestLines.get()
            assertTrue(req.startsWith("MKCOL http://127.0.0.1:8080/dav/Sub/ HTTP/1.1"))
            assertTrue(req.contains("Proxy-Connection: close"))
        } finally {
            clientFinished.countDown()
            worker.join(2_000)
            proxyServer.close()
        }

        verifyConnectTunnelBehavior()
    }

    @Test
    fun `transfer stash notifyDropListeners dispatches dropped ids cleanly`() {
        val captured = mutableSetOf<String>()
        TransferStashStore.registerDropListener { throw IllegalStateException("ignored") }
        TransferStashStore.registerDropListener { ids -> captured.addAll(ids) }
        TransferStashStore.notifyDropListeners(setOf("item-1", "item-2"))
        assertEquals(setOf("item-1", "item-2"), captured)
    }

    private fun verifyConnectTunnelBehavior() {
        val tunnelServer = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val capturedConnect = AtomicReference<String>("")
        val okClientDone = CountDownLatch(1)
        val okWorker = thread {
            tunnelServer.accept().use { client ->
                capturedConnect.set(readHeadersUntilBlank(client))
                client.getOutputStream().write(
                    "HTTP/1.1 200 Connection Established\r\nProxy-Agent: test\r\n\r\nPAYLOAD".toByteArray()
                )
                client.getOutputStream().flush()
                okClientDone.await(3, TimeUnit.SECONDS)
            }
        }
        try {
            Socket(InetAddress.getLoopbackAddress(), tunnelServer.localPort).use { sock ->
                sock.soTimeout = 3_000
                WebDavMkcolSocketClient.establishProxyConnectTunnel(sock, "dav.example.com:443")
                val tail = ByteArray(7)
                assertEquals(7, sock.getInputStream().read(tail))
                assertEquals("PAYLOAD", tail.toString(Charsets.US_ASCII))
            }
            assertTrue(capturedConnect.get().startsWith("CONNECT dav.example.com:443 HTTP/1.1"))
        } finally {
            okClientDone.countDown()
            okWorker.join(2_000)
            tunnelServer.close()
        }

        val denyServer = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val denyClientDone = CountDownLatch(1)
        val denyWorker = thread {
            denyServer.accept().use { client ->
                readHeadersUntilBlank(client)
                client.getOutputStream().write("HTTP/1.1 407 Proxy Auth Required\r\n\r\n".toByteArray())
                client.getOutputStream().flush()
                denyClientDone.await(3, TimeUnit.SECONDS)
            }
        }
        try {
            Socket(InetAddress.getLoopbackAddress(), denyServer.localPort).use { sock ->
                sock.soTimeout = 3_000
                val failed = runCatching {
                    WebDavMkcolSocketClient.establishProxyConnectTunnel(sock, "dav.example.com:443")
                }.exceptionOrNull()
                assertTrue(failed is IOException)
            }
        } finally {
            denyClientDone.countDown()
            denyWorker.join(2_000)
            denyServer.close()
        }
    }

    private fun fixedHttpProxySelector(proxyPort: Int): ProxySelector = object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> =
            listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(InetAddress.getLoopbackAddress(), proxyPort)))
        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
    }

    private fun readHeadersUntilBlank(sock: Socket): String {
        val sb = StringBuilder()
        val input = sock.getInputStream()
        while (true) {
            val b = input.read()
            if (b == -1) break
            sb.append(b.toChar())
            val n = sb.length
            if (n >= 4 && sb[n - 4] == '\r' && sb[n - 3] == '\n' && sb[n - 2] == '\r' && sb[n - 1] == '\n') {
                break
            }
        }
        return sb.toString()
    }
}
