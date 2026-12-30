package com.example.globalminusone.screenassistant

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Wire codec for the ARM64 `gmo-ocr-native` JSON-Lines protocol and `GMOR` RGB24 image framing. */
internal object NativeOcrWireCodec {
    private const val MAX_REPLY_BYTES = 128 * 1024

    data class ParsedReply(
        val id: String,
        val ok: Boolean,
        val error: String,
        val elapsedMs: Long,
        val engine: String,
        val blocks: List<ScreenTextBlock>
    )

    fun encodeGmorRgb24(argbPixels: IntArray, width: Int, height: Int, out: OutputStream) {
        require(width in 1..8192 && height in 1..8192 && argbPixels.size >= width * height) {
            "Invalid GMOR dimensions"
        }
        val hdr = ByteBuffer.allocate(16)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put('G'.code.toByte())
            .put('M'.code.toByte())
            .put('O'.code.toByte())
            .put('R'.code.toByte())
            .putInt(width)
            .putInt(height)
            .putInt(2)
        out.write(hdr.array())
        val rowBuf = ByteArray(width * 3)
        for (y in 0 until height) {
            val rowOff = y * width
            var bi = 0
            for (x in 0 until width) {
                val c = argbPixels[rowOff + x]
                rowBuf[bi++] = ((c ushr 16) and 0xFF).toByte()
                rowBuf[bi++] = ((c ushr 8) and 0xFF).toByte()
                rowBuf[bi++] = (c and 0xFF).toByte()
            }
            out.write(rowBuf)
        }
        out.flush()
    }

    fun buildPrewarmJson(
        id: String,
        detPath: String,
        recPath: String,
        dictPath: String = "",
        threads: Int = 4
    ): String = buildJsonObject {
        put("id", singleLine(id))
        put("cmd", "prewarm")
        put("detPath", singleLine(detPath))
        put("recPath", singleLine(recPath))
        if (dictPath.isNotBlank()) put("dictPath", singleLine(dictPath))
        put("threads", threads.coerceIn(1, 6))
    }.toString()

    fun buildRecognizeJson(
        id: String,
        imagePath: String,
        detPath: String,
        recPath: String,
        dictPath: String = "",
        detMaxSide: Int = 1024,
        threads: Int = 4,
        skipBoxes: IntArray? = null
    ): String = buildJsonObject {
        put("id", singleLine(id))
        put("cmd", "recognize")
        put("imagePath", singleLine(imagePath))
        put("detPath", singleLine(detPath))
        put("recPath", singleLine(recPath))
        if (dictPath.isNotBlank()) put("dictPath", singleLine(dictPath))
        put("detMaxSide", detMaxSide.coerceIn(256, 1280))
        put("threads", threads.coerceIn(1, 6))
        if (skipBoxes != null && skipBoxes.size >= 4) {
            put("skipBoxes", buildJsonArray { skipBoxes.forEach { add(it) } })
        }
    }.toString()

    fun parseResponseJson(
        rawLine: String,
        frameWidth: Int,
        frameHeight: Int,
        originalWidth: Int,
        originalHeight: Int
    ): ParsedReply {
        require(rawLine.toByteArray(Charsets.UTF_8).size <= MAX_REPLY_BYTES) { "原生 OCR 回复过大" }
        require(frameWidth > 0 && frameHeight > 0 && originalWidth > 0 && originalHeight > 0) { "原生 OCR 图像尺寸无效" }
        val root = parseResponseRoot(rawLine)
        val id = root.str("id")
        val ok = (root["ok"] as? JsonPrimitive)?.booleanOrNull ?: false
        val error = root.str("error")
        val elapsedMs = ((root["elapsedMs"] as? JsonPrimitive)?.longOrNull ?: 0L).coerceAtLeast(0L)
        val engine = root.str("engine", "arm64-cpu")
        if (!ok) {
            return ParsedReply(id, false, error.ifBlank { "原生 OCR 执行失败" }, elapsedMs, engine, emptyList())
        }
        val rows = root["blocks"] as? JsonArray ?: return ParsedReply(id, true, "", elapsedMs, engine, emptyList())
        require(rows.size <= 512) { "原生 OCR 返回文字块过多" }
        val blocks = rows.mapIndexedNotNull { idx, elem ->
            parseBlockRow(idx, elem as? JsonObject, frameWidth, frameHeight, originalWidth, originalHeight)
        }
        return ParsedReply(id, true, "", elapsedMs, engine, blocks)
    }

    private fun parseResponseRoot(rawLine: String): JsonObject {
        val parsedElement = try {
            Json.parseToJsonElement(rawLine)
        } catch (err: SerializationException) {
            throw IllegalStateException("原生 OCR 返回畸形 JSON", err)
        } catch (err: IllegalArgumentException) {
            throw IllegalStateException("原生 OCR 返回畸形 JSON", err)
        }
        return parsedElement as? JsonObject ?: throw IllegalStateException("原生 OCR 返回非 JSON 对象")
    }

    private fun parseBlockRow(
        idx: Int,
        row: JsonObject?,
        frameWidth: Int,
        frameHeight: Int,
        originalWidth: Int,
        originalHeight: Int
    ): ScreenTextBlock? {
        if (row == null) return null
        val rawText = row.str("text")
        val leadTrim = rawText.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
        val text = rawText.trim().take(8192).takeIf { it.isNotBlank() } ?: return null
        val rect = OcrExtensionGeometry.rescaleRect(
            row.intVal("left"),
            row.intVal("top"),
            row.intVal("right"),
            row.intVal("bottom"),
            frameWidth,
            frameHeight,
            originalWidth,
            originalHeight
        ) ?: return null
        val parsedSpans = parseCharSpans(
            row["s"] as? JsonArray,
            leadTrim,
            text.length,
            frameWidth,
            frameHeight,
            originalWidth,
            originalHeight
        )
        return ScreenTextBlock(
            id = "native_$idx",
            text = text,
            leftPx = rect.left,
            topPx = rect.top,
            rightPx = rect.right,
            bottomPx = rect.bottom,
            sourceTag = "原生加速 OCR",
            charSpans = parsedSpans
        )
    }

    private fun parseCharSpans(
        rawSpans: JsonArray?,
        leadTrim: Int,
        textLength: Int,
        frameWidth: Int,
        frameHeight: Int,
        originalWidth: Int,
        originalHeight: Int
    ): List<TextCharSpan> {
        if (rawSpans == null || rawSpans.size < 6) return emptyList()
        return buildList {
            var i = 0
            while (i + 5 < rawSpans.size) {
                val sIdx = (rawSpans.intAt(i) - leadTrim).coerceIn(0, textLength)
                val eIdx = (rawSpans.intAt(i + 1) - leadTrim).coerceIn(sIdx, textLength)
                if (eIdx > sIdx) {
                    OcrExtensionGeometry.rescaleRect(
                        rawSpans.intAt(i + 2),
                        rawSpans.intAt(i + 3),
                        rawSpans.intAt(i + 4),
                        rawSpans.intAt(i + 5),
                        frameWidth,
                        frameHeight,
                        originalWidth,
                        originalHeight
                    )?.let { sr -> add(TextCharSpan(sIdx, eIdx, sr.left, sr.top, sr.right, sr.bottom)) }
                }
                i += 6
            }
        }
    }

    private fun JsonObject.str(key: String, default: String = ""): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: default

    private fun JsonObject.intVal(key: String): Int =
        (this[key] as? JsonPrimitive)?.intOrNull ?: 0

    private fun JsonArray.intAt(idx: Int): Int =
        (this[idx] as? JsonPrimitive)?.intOrNull ?: 0

    private fun singleLine(v: String): String {
        require('\n' !in v && '\r' !in v) { "Single-line wire argument violation" }
        return v
    }
}
