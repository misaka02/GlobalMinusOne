package com.example.globalminusone.data.policy

/** ISO/IEC 18004 EC Level L codewords, Reed-Solomon ECC, and alignment tables (Versions 1..10). */
internal object QrSpecTables {
    val BLOCK_SPEC = arrayOf(
        intArrayOf(19, 7, 1, 19, 0, 0),
        intArrayOf(34, 10, 1, 34, 0, 0),
        intArrayOf(55, 15, 1, 55, 0, 0),
        intArrayOf(80, 20, 1, 80, 0, 0),
        intArrayOf(108, 26, 1, 108, 0, 0),
        intArrayOf(136, 18, 2, 68, 0, 0),
        intArrayOf(156, 20, 2, 78, 0, 0),
        intArrayOf(194, 24, 2, 97, 0, 0),
        intArrayOf(232, 30, 2, 116, 0, 0),
        intArrayOf(274, 18, 2, 68, 2, 69)
    )
    val ALIGNMENT_CENTERS = arrayOf(
        intArrayOf(),
        intArrayOf(6, 18),
        intArrayOf(6, 22),
        intArrayOf(6, 26),
        intArrayOf(6, 30),
        intArrayOf(6, 34),
        intArrayOf(6, 22, 38),
        intArrayOf(6, 24, 42),
        intArrayOf(6, 26, 46),
        intArrayOf(6, 28, 50)
    )
    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            gfExp[i] = x
            gfExp[i + 255] = x
            gfLog[x] = i
            x = if ((x and 0x80) != 0) ((x shl 1) xor 0x11D) and 0xFF else x shl 1
        }
    }

    fun chooseVersion(byteCount: Int): Int? {
        for (ver in 1..10) {
            val countBits = if (ver <= 9) 8 else 16
            if (4 + countBits + byteCount * 8 <= BLOCK_SPEC[ver - 1][0] * 8) return ver
        }
        return null
    }

    fun encodeCodewords(payload: ByteArray, version: Int): ByteArray {
        val spec = BLOCK_SPEC[version - 1]
        val totalDataCw = spec[0]
        val bits = ArrayList<Int>(totalDataCw * 8)
        appendBits(bits, 0b0100, 4)
        appendBits(bits, payload.size, if (version <= 9) 8 else 16)
        payload.forEach { appendBits(bits, it.toInt() and 0xFF, 8) }
        val term = minOf(4, totalDataCw * 8 - bits.size)
        repeat(term) { bits.add(0) }
        while (bits.size % 8 != 0) bits.add(0)
        val dataBytes = ByteArray(totalDataCw) { idx ->
            val bitOff = idx * 8
            if (bitOff < bits.size) readByte(bits, bitOff)
            else if ((idx - bits.size / 8) % 2 == 0) 0xEC.toByte() else 0x11.toByte()
        }
        return interleaveBlocks(dataBytes, spec)
    }

    private fun interleaveBlocks(data: ByteArray, spec: IntArray): ByteArray {
        val ecLen = spec[1]
        val g1Count = spec[2]; val g1Len = spec[3]
        val g2Count = spec[4]; val g2Len = spec[5]
        val dataBlocks = ArrayList<ByteArray>(g1Count + g2Count)
        val ecBlocks = ArrayList<ByteArray>(g1Count + g2Count)
        var offset = 0
        repeat(g1Count) {
            val blk = data.copyOfRange(offset, offset + g1Len)
            dataBlocks += blk; ecBlocks += rsRemainder(blk, ecLen)
            offset += g1Len
        }
        repeat(g2Count) {
            val blk = data.copyOfRange(offset, offset + g2Len)
            dataBlocks += blk; ecBlocks += rsRemainder(blk, ecLen)
            offset += g2Len
        }
        val out = ArrayList<Byte>(data.size + (g1Count + g2Count) * ecLen)
        for (i in 0 until maxOf(g1Len, g2Len)) for (blk in dataBlocks) if (i < blk.size) out += blk[i]
        for (i in 0 until ecLen) for (ec in ecBlocks) out += ec[i]
        return out.toByteArray()
    }

    private fun rsRemainder(data: ByteArray, ecLen: Int): ByteArray {
        val gen = IntArray(ecLen + 1).apply { this[0] = 1 }
        for (i in 0 until ecLen) {
            val root = gfExp[i]
            for (j in i + 1 downTo 1) gen[j] = gen[j] xor gfMul(gen[j - 1], root)
        }
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            for (i in 0 until ecLen - 1) rem[i] = rem[i + 1]
            rem[ecLen - 1] = 0
            for (i in 0 until ecLen) rem[i] = rem[i] xor gfMul(gen[i + 1], factor)
        }
        return ByteArray(ecLen) { rem[it].toByte() }
    }

    private fun gfMul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else gfExp[gfLog[a] + gfLog[b]]

    private fun appendBits(bits: MutableList<Int>, value: Int, bitCount: Int) {
        for (i in bitCount - 1 downTo 0) bits += (value ushr i) and 1
    }

    private fun readByte(bits: List<Int>, offset: Int): Byte {
        var b = 0
        for (i in 0 until 8) b = (b shl 1) or bits[offset + i]
        return b.toByte()
    }

    fun evaluatePenalty(size: Int, mod: BooleanArray): Int {
        var penalty = lineRunPenalty(size, mod, true) + lineRunPenalty(size, mod, false)
        for (y in 0 until size - 1) for (x in 0 until size - 1) {
            val c = mod[y * size + x]
            if (c == mod[y * size + x + 1] && c == mod[(y + 1) * size + x] && c == mod[(y + 1) * size + x + 1]) {
                penalty += 3
            }
        }
        return penalty
    }

    private fun lineRunPenalty(size: Int, mod: BooleanArray, horizontal: Boolean): Int =
        (0 until size).sumOf { outer -> singleLineRunPenalty(size, mod, outer, horizontal) }

    private fun singleLineRunPenalty(size: Int, mod: BooleanArray, outer: Int, horizontal: Boolean): Int {
        var penalty = 0
        var runLen = 1
        for (inner in 1 until size) {
            val cur = if (horizontal) mod[outer * size + inner] else mod[inner * size + outer]
            val prev = if (horizontal) mod[outer * size + inner - 1] else mod[(inner - 1) * size + outer]
            if (cur == prev) runLen++ else {
                if (runLen >= 5) penalty += 3 + (runLen - 5)
                runLen = 1
            }
        }
        return if (runLen >= 5) penalty + 3 + (runLen - 5) else penalty
    }
}
