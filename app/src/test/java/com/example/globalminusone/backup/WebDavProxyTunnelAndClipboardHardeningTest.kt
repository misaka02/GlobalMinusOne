package com.example.globalminusone.backup

import com.example.globalminusone.browser.EmbeddedContentViewport
import com.example.globalminusone.data.backup.BackupPreference
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.WebDavMkcolSocketClient
import com.example.globalminusone.data.backup.WebDavMkcolSocketClient.SelectedProxy
import com.example.globalminusone.service.embedded.ApplicationContentViewportStore
import com.example.globalminusone.system.resolveClipboardPayload
import com.example.globalminusone.system.truncateForClipboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.SocketAddress
import java.net.URI
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import com.example.globalminusone.testsupport.startLoopbackHttpServer

class WebDavProxyTunnelAndClipboardHardeningTest {

    @Test
    fun `truncateForClipboard preserves short text and never splits surrogate pairs`() {
        assertEquals("hello", truncateForClipboard("hello", maxChars = 10))
        assertEquals("hello", truncateForClipboard("hello", maxChars = 5))
        assertEquals("hel", truncateForClipboard("hello", maxChars = 3))
        assertEquals("", truncateForClipboard("hello", maxChars = 0))

        val emojiPayload = "a\uD83D\uDE00b"
        assertEquals("a", truncateForClipboard(emojiPayload, maxChars = 2))
        assertEquals("a\uD83D\uDE00", truncateForClipboard(emojiPayload, maxChars = 3))
        assertFalse(Character.isHighSurrogate(truncateForClipboard(emojiPayload, maxChars = 2).last()))

        assertEquals("abc", resolveClipboardPayload("abcdef", maxChars = 3, truncateOnOverflow = true))
        assertEquals(null, resolveClipboardPayload("abcdef", maxChars = 3, truncateOnOverflow = false))
        assertEquals("abc", resolveClipboardPayload("abc", maxChars = 3, truncateOnOverflow = false))
    }

    @Test
    fun `webdav mkcol selectProxy respects ProxySelector order and supports SOCKS and DIRECT`() {
        val url = URL("https://dav.example.com/root/")
        val httpProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.local", 8080))
        val socksProxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("socks.local", 1080))
        val invalidHttp = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("bad.local", 0))

        assertEquals(SelectedProxy.Direct, WebDavMkcolSocketClient.selectProxy(url, null))
        assertEquals(
            SelectedProxy.Direct,
            WebDavMkcolSocketClient.selectProxy(url, fixedSelector(listOf(Proxy.NO_PROXY, httpProxy)))
        )
        assertTrue(
            WebDavMkcolSocketClient.selectProxy(url, fixedSelector(listOf(socksProxy, httpProxy))) is SelectedProxy.Socks
        )
        val pickedHttp = WebDavMkcolSocketClient.selectProxy(url, fixedSelector(listOf(invalidHttp, httpProxy)))
        assertTrue(pickedHttp is SelectedProxy.Http)
        assertEquals(8080, (pickedHttp as SelectedProxy.Http).address.port)
    }

    @Test
    fun `webdav mkcol follows same-origin 308 redirect and blocks cross-origin 301`() {
        val receivedPaths = mutableListOf<String>()
        val receivedAuth = mutableListOf<String?>()
        val evilHits = AtomicInteger(0)
        val evilHandle = startLoopbackHttpServer(useLoopbackInetAddress = true) { evil ->
            evil.createContext("/") { ex ->
                evilHits.incrementAndGet()
                ex.requestBody.use { it.readBytes() }
                ex.responseHeaders.set("Connection", "close")
                ex.sendResponseHeaders(200, -1)
                ex.close()
            }
        }
        val evilServer = evilHandle.server

        val davHandle = startLoopbackHttpServer(useLoopbackInetAddress = true) { dav ->
            dav.createContext("/old/") { ex ->
                ex.requestBody.use { it.readBytes() }
                ex.responseHeaders.set("Connection", "close")
                ex.responseHeaders.add("Location", "/v2/Sub/")
                ex.sendResponseHeaders(308, -1)
                ex.close()
            }
            dav.createContext("/v2/Sub/") { ex ->
                receivedPaths += "${ex.requestMethod} ${ex.requestURI}"
                receivedAuth += ex.requestHeaders.getFirst("Authorization")
                ex.requestBody.use { it.readBytes() }
                ex.responseHeaders.set("Connection", "close")
                ex.sendResponseHeaders(201, -1)
                ex.close()
            }
            dav.createContext("/cross/") { ex ->
                ex.requestBody.use { it.readBytes() }
                ex.responseHeaders.set("Connection", "close")
                ex.responseHeaders.add("Location", "http://127.0.0.1:${evilServer.address.port}/leak/")
                ex.sendResponseHeaders(301, -1)
                ex.close()
            }
        }
        val davServer = davHandle.server

        try {
            val port = davServer.address.port
            val code = WebDavMkcolSocketClient.mkcol(
                dirUrl = URL("http://127.0.0.1:$port/old/"),
                basicAuthHeader = "Basic dTpw",
                connectTimeoutMs = 3_000,
                readTimeoutMs = 3_000,
                proxySelector = null
            )
            assertEquals(201, code)
            assertEquals(listOf("MKCOL /v2/Sub/"), receivedPaths)
            assertEquals(listOf("Basic dTpw"), receivedAuth)

            val blocked = runCatching {
                WebDavMkcolSocketClient.mkcol(
                    dirUrl = URL("http://127.0.0.1:$port/cross/"),
                    basicAuthHeader = "Basic dTpw",
                    connectTimeoutMs = 3_000,
                    readTimeoutMs = 3_000,
                    proxySelector = null
                )
            }.exceptionOrNull()
            assertTrue("expected IllegalStateException, actual=$blocked", blocked is IllegalStateException)
            assertEquals(0, evilHits.get())
        } finally {
            davHandle.stop()
            evilHandle.stop()
        }
    }

    @Test
    fun `webdav mkcol tunnels over SOCKS5 proxy without local DNS lookup`() {
        val socksServer = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val capturedRequest = AtomicReference("")
        val capturedAtyp = AtomicInteger(-1)
        val capturedHost = AtomicReference("")
        val ready = CountDownLatch(1)
        val clientFinished = CountDownLatch(1)
        val worker = thread {
            ready.countDown()
            socksServer.accept().use { client ->
                client.soTimeout = 3_000
                val input = client.getInputStream()
                val out = client.getOutputStream()

                // RFC 1928 greeting: VER(5), NMETHODS, METHODS...
                assertEquals(5, input.read())
                val nMethods = input.read()
                assertTrue(nMethods > 0)
                readExact(input, nMethods)
                out.write(byteArrayOf(0x05, 0x00))
                out.flush()

                // CONNECT request: VER(5), CMD(1), RSV(0), ATYP, DST.ADDR, DST.PORT
                assertEquals(5, input.read())
                assertEquals(1, input.read())
                assertEquals(0, input.read())
                val atyp = input.read()
                capturedAtyp.set(atyp)
                when (atyp) {
                    1 -> readExact(input, 4)
                    3 -> {
                        val len = input.read()
                        capturedHost.set(readExact(input, len).toString(Charsets.US_ASCII))
                    }
                    4 -> readExact(input, 16)
                    else -> error("Unexpected SOCKS atyp=$atyp")
                }
                readExact(input, 2)
                out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 80))
                out.flush()

                capturedRequest.set(readHttpHeaders(input))
                out.write("HTTP/1.1 201 Created\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                clientFinished.await(3, TimeUnit.SECONDS)
            }
        }
        assertTrue(ready.await(2, TimeUnit.SECONDS))
        try {
            val selector = fixedSelector(
                listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress(InetAddress.getLoopbackAddress(), socksServer.localPort)))
            )
            val code = WebDavMkcolSocketClient.mkcol(
                dirUrl = URL("http://dav.socks-proxy.invalid:8080/dav/Socks/"),
                basicAuthHeader = "Basic dTpw",
                connectTimeoutMs = 3_000,
                readTimeoutMs = 3_000,
                proxySelector = selector
            )
            assertEquals(201, code)
            assertEquals(3, capturedAtyp.get())
            assertEquals("dav.socks-proxy.invalid", capturedHost.get())
            assertTrue(capturedRequest.get().startsWith("MKCOL /dav/Socks/ HTTP/1.1"))
        } finally {
            clientFinished.countDown()
            worker.join(2_000)
            socksServer.close()
        }
    }

    @Test
    fun `embedded viewport decode and native backup preference validation fail cleanly without NPE`() {
        val decoded = ApplicationContentViewportStore.decode("1.5,0.2,-0.1")
        assertEquals(1.5f, decoded.zoom, 0.001f)
        assertEquals(EmbeddedContentViewport(), ApplicationContentViewportStore.decode("1.5,NaN,0"))
        assertEquals(EmbeddedContentViewport(), ApplicationContentViewportStore.decode("bad"))

        val invalidPrefs = mapOf(
            "bookmarks" to BackupPreference(type = "string", value = """[{"url":123,"title":"bad"}]""")
        )
        val err = runCatching {
            NativeBackupCodec.validatePreferences(invalidPrefs, library = true)
        }.exceptionOrNull()
        assertTrue(err is IllegalArgumentException)
    }

    private fun fixedSelector(proxies: List<Proxy>): ProxySelector = object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> = proxies
        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(buf, offset, count - offset)
            check(n > 0) { "Unexpected EOF at $offset/$count" }
            offset += n
        }
        return buf
    }

    private fun readHttpHeaders(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        var tail = 0
        var b = input.read()
        while (b != -1 && tail != 0x0D0A0D0A) {
            buf.write(b)
            tail = (tail shl 8) or (b and 0xFF)
            b = if (tail == 0x0D0A0D0A) -1 else input.read()
        }
        return buf.toString(Charsets.US_ASCII.name())
    }
}
