package com.example.globalminusone.core.async

import java.net.HttpURLConnection
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dedicated daemon executor for aborting active [HttpURLConnection] instances on coroutine
 * cancellation, decoupled from caller-supplied IO dispatchers so single-threaded or saturated
 * dispatchers can never self-block on `conn.disconnect()`.
 */
internal object CancellableHttpDisconnect {
    private val threadSeq = AtomicInteger(1)
    private val executor = ThreadPoolExecutor(
        2,
        4,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(),
        ThreadFactory { runnable ->
            Thread(runnable, "gmo-http-disconnect-${threadSeq.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    fun disconnectAsync(conn: HttpURLConnection) {
        val task = Runnable { runCatchingCancellable { conn.disconnect() } }
        runCatchingCancellable { executor.execute(task) }
            .onFailure { task.run() }
    }
}
