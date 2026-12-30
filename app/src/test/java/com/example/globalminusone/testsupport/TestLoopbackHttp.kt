package com.example.globalminusone.testsupport

import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

internal data class LoopbackHttpServerHandle(
    val server: HttpServer,
    private val pool: ExecutorService
) {
    val port: Int get() = server.address.port

    fun stop() {
        runCatching { server.stop(0) }
        runCatching { pool.shutdownNow() }
    }
}

internal fun startLoopbackHttpServer(
    useLoopbackInetAddress: Boolean = false,
    backlog: Int = 16,
    configure: (HttpServer) -> Unit
): LoopbackHttpServerHandle {
    val addr = if (useLoopbackInetAddress) {
        InetSocketAddress(InetAddress.getLoopbackAddress(), 0)
    } else {
        InetSocketAddress("127.0.0.1", 0)
    }
    val pool = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "gmo-test-loopback-http").apply { isDaemon = true }
    }
    val server = HttpServer.create(addr, backlog).apply {
        executor = pool
    }
    try {
        configure(server)
        server.start()
        return LoopbackHttpServerHandle(server, pool)
    } catch (t: Throwable) {
        runCatching { server.stop(0) }
        runCatching { pool.shutdownNow() }
        throw t
    }
}
