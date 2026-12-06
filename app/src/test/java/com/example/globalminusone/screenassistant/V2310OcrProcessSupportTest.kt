package com.example.globalminusone.screenassistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStream
import java.io.StringReader
import java.io.Writer
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class V2310OcrProcessSupportTest {

    @Test
    fun `A2-5 R4-39 copyBoundedWithTimeout aborts stalled FD copy within budget and cleans partial file`() {
        val dir = Files.createTempDirectory("gmo_a25_ocr_").toFile()
        val exec = ShizukuOcrProcessSupport.newIoExecutor("test-ocr-io")
        try {
            val dest = File(dir, "req.raw")
            val stalled = object : InputStream() {
                override fun read(): Int = read(ByteArray(1), 0, 1)
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    Thread.sleep(5_000L)
                    return -1
                }
            }
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(120L)
            val err = assertThrows(IllegalStateException::class.java) {
                ShizukuOcrProcessSupport.copyBoundedWithTimeout(exec, stalled, dest, 1024L * 1024L, deadline)
            }
            assertTrue(err.message.orEmpty().contains("frame copy"))
            assertFalse(dest.exists())
        } finally {
            exec.shutdownNow()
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
        }
    }
}
