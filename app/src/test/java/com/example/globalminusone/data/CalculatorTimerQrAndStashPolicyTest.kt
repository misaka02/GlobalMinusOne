package com.example.globalminusone.data

import com.example.globalminusone.data.policy.CompactQrEncoder
import com.example.globalminusone.data.policy.CountdownTimerController
import com.example.globalminusone.data.policy.QuickCalculatorEngine
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashOperations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalculatorTimerQrAndStashPolicyTest {

    @Test
    fun calculatorEngineEvaluatesPrecedenceParenthesesAndDivisionSafely() {
        assertEquals("14", QuickCalculatorEngine.evaluate("2+3*4"))
        assertEquals("20", QuickCalculatorEngine.evaluate("(2+3)×4"))
        assertEquals("2.5", QuickCalculatorEngine.evaluate("10÷4"))
        assertEquals("-3", QuickCalculatorEngine.evaluate("-6+9÷3"))
        assertEquals("1", QuickCalculatorEngine.evaluate("7%3"))
        assertNull(QuickCalculatorEngine.evaluate("10÷(5-5)"))
        assertNull(QuickCalculatorEngine.evaluate("2+("))

        var expr = ""
        listOf("1", "2", "+", "3", ".", "5", "( )", "C").forEach {
            expr = QuickCalculatorEngine.appendToken(expr, it)
        }
        assertEquals("", expr)
    }

    @Test
    fun countdownTimerControllerTracksElapsedTimePauseResumeAndFinish() {
        var clockMs = 1_000L
        val timer = CountdownTimerController { clockMs }
        timer.selectPresetSeconds(120)
        assertEquals("02:00", CountdownTimerController.formatCountdown(timer.state.value.remainingMs))

        timer.startOrResume()
        clockMs += 45_000L
        val mid = timer.refresh()
        assertTrue(mid.running)
        assertEquals(75_000L, mid.remainingMs)
        assertEquals("01:15", CountdownTimerController.formatCountdown(mid.remainingMs))

        timer.pause()
        clockMs += 50_000L
        assertEquals(75_000L, timer.refresh().remainingMs)
        assertFalse(timer.state.value.running)

        timer.startOrResume()
        clockMs += 80_000L
        val done = timer.refresh()
        assertFalse(done.running)
        assertTrue(done.finished)
        assertEquals(0L, done.remainingMs)
        assertEquals("00:00", CountdownTimerController.formatCountdown(done.remainingMs))
    }

    @Test
    fun compactQrEncoderGeneratesValidMatricesForShortLongAndUtf8Text() {
        assertNull(CompactQrEncoder.encode(""))
        assertNull(CompactQrEncoder.encode("a".repeat(CompactQrEncoder.MAX_UTF8_BYTES + 1)))

        val v1 = CompactQrEncoder.encode("https://example.com")
        assertNotNull(v1)
        assertEquals(25, v1!!.size) // 19 bytes + 2 byte header/count -> 21 bytes fits Version 2 (25x25)
        // Top-left 7x7 finder outer ring corners must be dark
        assertTrue(v1.get(0, 0) && v1.get(6, 0) && v1.get(0, 6) && v1.get(6, 6))
        // Separator around top-left finder must be light
        assertFalse(v1.get(7, 0) || v1.get(7, 7) || v1.get(0, 7))
        // Dark module at (8, size - 8)
        assertTrue(v1.get(8, v1.size - 8))

        val v7Plus = CompactQrEncoder.encode("测试负一屏二维码-" + "x".repeat(160))
        assertNotNull(v7Plus)
        assertTrue(v7Plus!!.size >= 45)
        assertTrue(v7Plus.get(8, v7Plus.size - 8))
    }

    @Test
    fun transferStashOperationsHandlesAddPinBurnAfterReadCapAndJsonRoundTrip() {
        var list = emptyList<com.example.globalminusone.data.storage.TransferStashItem>()
        list = TransferStashOperations.addText(list, "第一段文本", nowMs = 100L, id = "1")
        list = TransferStashOperations.addUri(list, "content://media/1", "截图.png", "image/png", nowMs = 200L, id = "2")
        list = TransferStashOperations.togglePin(list, "1")
        assertTrue(list.first { it.id == "1" }.pinned)

        // Burn-after-read consumes unpinned item "2" but keeps pinned item "1"
        val afterConsume1 = TransferStashOperations.consumeItem(list, "1", burnAfterRead = true)
        assertEquals(2, afterConsume1.size)
        val afterConsume2 = TransferStashOperations.consumeItem(afterConsume1, "2", burnAfterRead = true)
        assertEquals(listOf("1"), afterConsume2.map { it.id })

        // Cap enforcement keeps pinned + newest items within MAX_ITEMS
        var capped = afterConsume2
        for (i in 1..40) {
            capped = TransferStashOperations.addText(capped, "item-$i", nowMs = i.toLong(), id = "id-$i")
        }
        assertEquals(TransferStashOperations.MAX_ITEMS, capped.size)
        assertTrue(capped.any { it.id == "1" && it.pinned })

        val decoded = TransferStashOperations.decode(TransferStashOperations.encode(list))
        assertEquals(2, decoded.size)
        assertEquals(TransferStashKind.URI, decoded.first { it.id == "2" }.kind)

        val afterRemove = TransferStashOperations.remove(list, "2")
        val dropped = TransferStashOperations.droppedItems(list, afterRemove)
        assertEquals(listOf("2"), dropped.map { it.id })
    }
}
