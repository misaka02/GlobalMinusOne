package com.example.globalminusone.screenassistant

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedWriter
import java.io.Writer

class ShizukuOcrProcessSupportWave4Test {

    @After
    fun tearDown() {
        Thread.interrupted()
    }

    @Test
    fun sr01_to_sr04_boundedTextRingTruncatesAndShutdownRestoresInterruptFlag() {
        val ring = ShizukuOcrProcessSupport.BoundedTextRing()
        ring.append("A".repeat(4000))
        ring.append("B".repeat(200))
        val snap = ring.snapshot()
        assertEquals(4096, snap.length)
        assertTrue(snap.endsWith("B".repeat(200)))
        ring.clear()
        assertEquals("", ring.snapshot())

        val blockingWriter = BufferedWriter(object : Writer() {
            override fun write(cbuf: CharArray, off: Int, len: Int) {
                Thread.sleep(2_000L)
            }
            override fun flush() = Unit
            override fun close() = Unit
        })
        val readExec = ShizukuOcrProcessSupport.newReadExecutor()
        Thread.currentThread().interrupt()
        try {
            ShizukuOcrProcessSupport.shutdownDaemon(null, blockingWriter, readExec, true)
            assertTrue(
                "InterruptedException during shutdownDaemon must restore interrupt flag",
                Thread.currentThread().isInterrupted
            )
        } finally {
            Thread.interrupted()
            readExec.shutdownNow()
        }
    }
}
