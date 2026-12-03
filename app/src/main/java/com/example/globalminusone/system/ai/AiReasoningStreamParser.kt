package com.example.globalminusone.system.ai

import java.util.Locale

/**
 * Stateful streaming parser separating reasoning chains (`reasoning_content` / `<think>` / `<thinking>`)
 * from final answer text, buffering partial tag boundaries cleanly across arbitrary SSE chunks.
 */
internal class AiReasoningStreamParser {
    private val reasoningBuf = StringBuilder()
    private val answerBuf = StringBuilder()
    private val pending = StringBuilder()
    private var inThinkTag = false
    private var trimLeadingAnswerWhitespace = false

    fun appendReasoning(delta: String) {
        if (delta.isNotEmpty()) reasoningBuf.append(delta)
    }

    fun appendContent(delta: String) {
        if (delta.isEmpty()) return
        pending.append(delta)
        drain(flushing = false)
    }

    fun flush() {
        drain(flushing = true)
    }

    fun currentReasoning(): String = reasoningBuf.toString()

    fun currentAnswer(): String = answerBuf.toString()

    fun isInThinkTag(): Boolean = inThinkTag

    private fun drain(flushing: Boolean) {
        while (pending.isNotEmpty()) {
            val lt = pending.indexOf('<')
            if (lt < 0) {
                emitToActiveBuffer(pending.toString())
                pending.setLength(0)
                return
            }
            if (lt > 0) {
                emitToActiveBuffer(pending.substring(0, lt))
                pending.delete(0, lt)
            }
            val action = consumeLeadingTag(flushing)
            if (action == TagAction.WAIT_MORE) return
            if (action == TagAction.NOT_A_TAG) {
                emitToActiveBuffer("<")
                pending.deleteCharAt(0)
            }
        }
    }

    private fun consumeLeadingTag(flushing: Boolean): TagAction {
        val bufStr = pending.toString()
        val lower = bufStr.lowercase(Locale.ROOT)
        val matchedOpen = OPEN_TAGS.firstOrNull { lower.startsWith(it) }
        if (matchedOpen != null) {
            pending.delete(0, matchedOpen.length)
            inThinkTag = true
            return TagAction.CONSUMED
        }
        val matchedClose = CLOSE_TAGS.firstOrNull { lower.startsWith(it) }
        if (matchedClose != null) {
            pending.delete(0, matchedClose.length)
            inThinkTag = false
            trimLeadingAnswerWhitespace = true
            return TagAction.CONSUMED
        }
        if (!flushing && ALL_TAGS.any { it.startsWith(lower) }) {
            return TagAction.WAIT_MORE
        }
        return TagAction.NOT_A_TAG
    }

    private fun emitToActiveBuffer(chunk: String) {
        if (chunk.isEmpty()) return
        if (inThinkTag) {
            reasoningBuf.append(chunk)
            return
        }
        if (trimLeadingAnswerWhitespace) {
            val trimmed = chunk.trimStart('\r', '\n', ' ')
            if (trimmed.isEmpty()) return
            trimLeadingAnswerWhitespace = false
            answerBuf.append(trimmed)
        } else {
            answerBuf.append(chunk)
        }
    }

    private enum class TagAction { CONSUMED, WAIT_MORE, NOT_A_TAG }

    companion object {
        private val OPEN_TAGS = listOf("<thinking>", "<think>")
        private val CLOSE_TAGS = listOf("</thinking>", "</think>")
        private val ALL_TAGS = OPEN_TAGS + CLOSE_TAGS

        fun splitStaticReasoningAndAnswer(rawContent: String, explicitReasoning: String = ""): Pair<String, String> {
            val parser = AiReasoningStreamParser()
            parser.appendReasoning(explicitReasoning)
            parser.appendContent(rawContent)
            parser.flush()
            return parser.currentReasoning().trim() to parser.currentAnswer().trim()
        }
    }
}
