package com.example.globalminusone.screenassistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStream
import java.io.Reader
import java.io.StringReader
import java.io.Writer
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class OcrProcessTimeoutSupportTest {

    @Test
    fun `A2-5 R4-39 copyBoundedWithTimeout aborts stalled FD copy within budget and cleans partial file`() {
        val dir = Files.createTempDirectory("gmo_a25_ocr_").toFile()
        val exec = ShizukuOcrProcessSupport.newIoExecutor("test-ocr-io")
        try {
            repeat(5) { idx ->
                val dest = File(dir, "req_$idx.raw")
                val stalled = object : InputStream() {
                    override fun read(): Int = read(ByteArray(1), 0, 1)
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        Thread.sleep(5_000L)
                        return -1
                    }
                }
                val startNanos = System.nanoTime()
                val deadline = startNanos + TimeUnit.MILLISECONDS.toNanos(120L)
                val err = assertThrows(IllegalStateException::class.java) {
                    ShizukuOcrProcessSupport.copyBoundedWithTimeout(exec, stalled, dest, 1024L * 1024L, deadline)
                }
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
                assertTrue(err.message.orEmpty().contains("frame copy"))
                assertTrue("Stalled copy must abort promptly, elapsed=${elapsedMs}ms", elapsedMs < 2_000L)
                assertFalse("Partial file must be deleted cleanly even on Windows (iter=$idx)", dest.exists())
            }
        } finally {
            exec.shutdownNow()
            exec.awaitTermination(2L, TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `A2-5 R4-39 writeLineWithTimeout and readLineBeforeDeadline enforce unified transaction deadline`() {
        val exec = ShizukuOcrProcessSupport.newIoExecutor("test-ocr-wr")
        try {
            val writer = BufferedWriter(object : Writer() {
                override fun write(cbuf: CharArray, off: Int, len: Int) = Unit
                override fun flush() = Unit
                override fun close() = Unit
            })
            val expired = System.nanoTime() - 1_000_000L
            val writeErr = assertThrows(IllegalStateException::class.java) {
                ShizukuOcrProcessSupport.writeLineWithTimeout(exec, writer, "{}", expired)
            }
            assertTrue(writeErr.message.orEmpty().contains("command write"))

            val reader = BufferedReader(StringReader("{}\n"))
            val readErr = assertThrows(IllegalStateException::class.java) {
                ShizukuOcrProcessSupport.readLineBeforeDeadline(exec, reader, expired, "execution")
            }
            assertTrue(readErr.message.orEmpty().contains("execution"))
        } finally {
            exec.shutdownNow()
            exec.awaitTermination(2L, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `writeLineWithTimeout and readLineBeforeDeadline abort blocking streams within elapsed upper bound`() {
        val writeExec = ShizukuOcrProcessSupport.newIoExecutor("test-ocr-block-w")
        val readExec = ShizukuOcrProcessSupport.newIoExecutor("test-ocr-block-r")
        val writeRelease = CountDownLatch(1)
        val readRelease = CountDownLatch(1)
        try {
            val blockingWriter = BufferedWriter(object : Writer() {
                override fun write(cbuf: CharArray, off: Int, len: Int) {
                    writeRelease.await(5L, TimeUnit.SECONDS)
                }

                override fun flush() {
                    writeRelease.await(5L, TimeUnit.SECONDS)
                }

                override fun close() {
                    writeRelease.countDown()
                }
            })
            val tWrite = System.nanoTime()
            val writeErr = assertThrows(IllegalStateException::class.java) {
                ShizukuOcrProcessSupport.writeLineWithTimeout(
                    writeExec,
                    blockingWriter,
                    """{"id":"1"}""",
                    tWrite + TimeUnit.MILLISECONDS.toNanos(120L)
                )
            }
            val writeElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - tWrite)
            assertTrue(writeErr.message.orEmpty().contains("command write"))
            assertTrue("Blocking write must time out within bound, elapsed=${writeElapsedMs}ms", writeElapsedMs < 1_500L)

            val blockingReader = BufferedReader(object : Reader() {
                override fun read(cbuf: CharArray, off: Int, len: Int): Int {
                    readRelease.await(5L, TimeUnit.SECONDS)
                    return -1
                }

                override fun close() {
                    readRelease.countDown()
                }
            })
            val tRead = System.nanoTime()
            val readErr = assertThrows(IllegalStateException::class.java) {
                ShizukuOcrProcessSupport.readLineBeforeDeadline(
                    readExec,
                    blockingReader,
                    tRead + TimeUnit.MILLISECONDS.toNanos(120L),
                    "execution"
                )
            }
            val readElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - tRead)
            assertTrue(readErr.message.orEmpty().contains("execution"))
            assertTrue("Blocking read must time out within bound, elapsed=${readElapsedMs}ms", readElapsedMs < 1_500L)
        } finally {
            writeRelease.countDown()
            readRelease.countDown()
            writeExec.shutdownNow()
            readExec.shutdownNow()
            writeExec.awaitTermination(2L, TimeUnit.SECONDS)
            readExec.awaitTermination(2L, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `copyBoundedWithTimeout rejects maxBytes overflow and multi-stage deadline deducts prior stage time`() {
        val dir = Files.createTempDirectory("gmo_ocr_budget_").toFile()
        val exec = ShizukuOcrProcessSupport.newIoExecutor("test-ocr-budget")
        try {
            // 1. Payload exceeding maxBytes must throw and delete partial destination file.
            val dest = File(dir, "oversize.raw")
            val bigStream = java.io.ByteArrayInputStream(ByteArray(2048) { 0x5A })
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L)
            assertThrows(IllegalStateException::class.java) {
                ShizukuOcrProcessSupport.copyBoundedWithTimeout(exec, bigStream, dest, 512L, deadline)
            }
            assertFalse("Oversize partial file must be cleaned up", dest.exists())

            // 2. Shared deadlineNanos across stage 1 (copy) -> stage 2 (readLine) deducts stage 1 elapsed time.
            val sharedDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200L)
            val slowCopy = object : InputStream() {
                private var done = false
                override fun read(): Int = read(ByteArray(1), 0, 1)
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (done) return -1
                    Thread.sleep(110L)
                    b[off] = 1
                    done = true
                    return 1
                }
            }
            val stage1File = File(dir, "stage1.raw")
            ShizukuOcrProcessSupport.copyBoundedWithTimeout(exec, slowCopy, stage1File, 1024L, sharedDeadline)
            assertTrue(stage1File.isFile)

            val stage2Latch = CountDownLatch(1)
            val blockingReader = BufferedReader(object : Reader() {
                override fun read(cbuf: CharArray, off: Int, len: Int): Int {
                    stage2Latch.await(5L, TimeUnit.SECONDS)
                    return -1
                }

                override fun close() {
                    stage2Latch.countDown()
                }
            })
            val tStage2 = System.nanoTime()
            try {
                assertThrows(IllegalStateException::class.java) {
                    ShizukuOcrProcessSupport.readLineBeforeDeadline(exec, blockingReader, sharedDeadline, "stage2")
                }
                val stage2ElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - tStage2)
                assertTrue(
                    "Stage 2 must only get remaining budget (~90ms), elapsed=${stage2ElapsedMs}ms",
                    stage2ElapsedMs < 800L
                )
            } finally {
                stage2Latch.countDown()
            }
        } finally {
            exec.shutdownNow()
            exec.awaitTermination(2L, TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }
}
