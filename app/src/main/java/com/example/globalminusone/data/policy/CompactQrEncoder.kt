package com.example.globalminusone.data.policy

internal class QrMatrix(val size: Int, val modules: BooleanArray) {
    fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

/** Pure-Kotlin ISO/IEC 18004 Byte-mode QR encoder (Versions 1..10, EC Level L). */
internal object CompactQrEncoder {

    const val MAX_UTF8_BYTES = 271

    fun encode(text: String): QrMatrix? {
        if (text.isBlank()) return null
        val payload = text.encodeToByteArray()
        if (payload.isEmpty() || payload.size > MAX_UTF8_BYTES) return null
        val version = QrSpecTables.chooseVersion(payload.size) ?: return null
        val codewords = QrSpecTables.encodeCodewords(payload, version)
        return buildBestMaskedMatrix(version, codewords)
    }

    private fun buildBestMaskedMatrix(version: Int, codewords: ByteArray): QrMatrix {
        val size = 17 + version * 4
        val fnMask = BooleanArray(size * size)
        val baseModules = BooleanArray(size * size)
        placeFunctionPatterns(size, version, baseModules, fnMask)
        placeDataBits(size, codewords, baseModules, fnMask)
        var bestPenalty = Int.MAX_VALUE
        var bestModules = baseModules
        for (mask in 0 until 8) {
            val candidate = baseModules.copyOf()
            applyDataMask(size, mask, candidate, fnMask)
            writeFormatBits(size, mask, candidate)
            if (version >= 7) writeVersionBits(size, version, candidate)
            val p = QrSpecTables.evaluatePenalty(size, candidate)
            if (p < bestPenalty) { bestPenalty = p; bestModules = candidate }
        }
        return QrMatrix(size, bestModules)
    }

    private fun placeFunctionPatterns(size: Int, version: Int, mod: BooleanArray, fn: BooleanArray) {
        placeFinderSquare(size, 0, 0, mod, fn)
        placeFinderSquare(size, size - 7, 0, mod, fn)
        placeFinderSquare(size, 0, size - 7, mod, fn)
        for (i in 8 until size - 8) {
            setFn(size, i, 6, i % 2 == 0, mod, fn)
            setFn(size, 6, i, i % 2 == 0, mod, fn)
        }
        placeAllAlignments(size, version, mod, fn)
        setFn(size, 8, size - 8, true, mod, fn)
        reserveFormatAndVersion(size, version, fn)
    }

    private fun placeFinderSquare(size: Int, x0: Int, y0: Int, mod: BooleanArray, fn: BooleanArray) {
        for (dy in -1..7) for (dx in -1..7) {
            val x = x0 + dx; val y = y0 + dy
            if (x !in 0 until size || y !in 0 until size) continue
            val border = (dx in 0..6 && (dy == 0 || dy == 6)) || (dy in 0..6 && (dx == 0 || dx == 6))
            setFn(size, x, y, border || (dx in 2..4 && dy in 2..4), mod, fn)
        }
    }

    private fun placeAllAlignments(size: Int, version: Int, mod: BooleanArray, fn: BooleanArray) {
        val centers = QrSpecTables.ALIGNMENT_CENTERS[version - 1]
        for (cy in centers) for (cx in centers) {
            if (fn[cy * size + cx]) continue
            for (dy in -2..2) for (dx in -2..2) {
                setFn(size, cx + dx, cy + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1, mod, fn)
            }
        }
    }

    private fun setFn(size: Int, x: Int, y: Int, dark: Boolean, mod: BooleanArray, fn: BooleanArray) {
        mod[y * size + x] = dark
        fn[y * size + x] = true
    }

    private fun reserveFormatAndVersion(size: Int, version: Int, fn: BooleanArray) {
        for (i in 0..8) if (i != 6) { fn[8 * size + i] = true; fn[i * size + 8] = true }
        for (i in size - 8 until size) fn[8 * size + i] = true
        for (i in size - 7 until size) fn[i * size + 8] = true
        if (version >= 7) {
            for (i in 0 until 6) for (j in 0 until 3) {
                fn[i * size + (size - 11 + j)] = true
                fn[(size - 11 + j) * size + i] = true
            }
        }
    }

    private fun placeDataBits(size: Int, codewords: ByteArray, mod: BooleanArray, fn: BooleanArray) {
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var up = true
        var col = size - 1
        while (col >= 1) {
            if (col == 6) col--
            for (step in 0 until size) {
                val y = if (up) size - 1 - step else step
                for (dx in 0..1) {
                    val idx = y * size + (col - dx)
                    if (!fn[idx] && bitIdx < totalBits) {
                        val b = codewords[bitIdx ushr 3].toInt() and 0xFF
                        mod[idx] = ((b ushr (7 - (bitIdx and 7))) and 1) != 0
                        bitIdx++
                    }
                }
            }
            up = !up
            col -= 2
        }
    }

    private fun applyDataMask(size: Int, mask: Int, mod: BooleanArray, fn: BooleanArray) {
        for (y in 0 until size) for (x in 0 until size) {
            val idx = y * size + x
            if (!fn[idx] && maskBit(mask, x, y)) mod[idx] = !mod[idx]
        }
    }

    private fun maskBit(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> ((y / 2) + (x / 3)) % 2 == 0
        5 -> (x * y) % 2 + (x * y) % 3 == 0
        6 -> (((x * y) % 2 + (x * y) % 3) % 2) == 0
        else -> (((x + y) % 2 + (x * y) % 3) % 2) == 0
    }

    private fun writeFormatBits(size: Int, mask: Int, mod: BooleanArray) {
        val data = (0b01 shl 3) or mask
        var rem = data
        repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
        val bits = ((data shl 10) or rem) xor 0x5412
        for (i in 0 until 6) mod[i * size + 8] = ((bits ushr i) and 1) != 0
        mod[7 * size + 8] = ((bits ushr 6) and 1) != 0
        mod[8 * size + 8] = ((bits ushr 7) and 1) != 0
        mod[8 * size + 7] = ((bits ushr 8) and 1) != 0
        for (i in 9 until 15) mod[8 * size + (14 - i)] = ((bits ushr i) and 1) != 0
        for (i in 0 until 8) mod[8 * size + (size - 1 - i)] = ((bits ushr i) and 1) != 0
        for (i in 8 until 15) mod[(size - 15 + i) * size + 8] = ((bits ushr i) and 1) != 0
    }

    private fun writeVersionBits(size: Int, version: Int, mod: BooleanArray) {
        var rem = version
        repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
        val bits = (version shl 12) or rem
        for (i in 0 until 18) {
            val bit = ((bits ushr i) and 1) != 0
            val a = i / 3; val b = size - 11 + i % 3
            mod[a * size + b] = bit; mod[b * size + a] = bit
        }
    }
}
