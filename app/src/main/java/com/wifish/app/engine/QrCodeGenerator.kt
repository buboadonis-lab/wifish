package com.wifish.app.engine

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code encoder (Model 2, Byte mode, Error Correction Level M, Versions 1..6).
 * Zero external dependencies so Wi-Fi QR sharing works completely offline.
 */
object QrCodeGenerator {

    data class QrMatrix(
        val size: Int,
        val modules: Array<BooleanArray>
    ) {
        fun get(x: Int, y: Int): Boolean = modules[y][x]
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is QrMatrix) return false
            return size == other.size && modules.contentDeepEquals(other.modules)
        }
        override fun hashCode(): Int = 31 * size + modules.contentDeepHashCode()
    }

    private data class BlockSpec(
        val version: Int,
        val size: Int,
        val totalCodewords: Int,
        val ecPerBlock: Int,
        val numBlocksGroup1: Int,
        val dataPerBlockGroup1: Int,
        val numBlocksGroup2: Int,
        val dataPerBlockGroup2: Int,
        val alignmentCenters: IntArray
    )

    // Verified ISO/IEC 18004 Table 9 (EC Level M) for Versions 1..6
    private val SPECS = listOf(
        BlockSpec(1, 21, 26, 10, 1, 16, 0, 0, intArrayOf()),
        BlockSpec(2, 25, 44, 16, 1, 28, 0, 0, intArrayOf(6, 18)),
        BlockSpec(3, 29, 70, 26, 1, 44, 0, 0, intArrayOf(6, 22)),
        BlockSpec(4, 33, 100, 18, 2, 32, 0, 0, intArrayOf(6, 26)),
        BlockSpec(5, 37, 134, 24, 2, 43, 0, 0, intArrayOf(6, 30)),
        BlockSpec(6, 41, 172, 16, 4, 27, 0, 0, intArrayOf(6, 34))
    )

    // GF(256) primitive polynomial 0x11D
    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    fun buildWifiQrPayload(
        ssid: String,
        password: String,
        securityLabel: String,
        hiddenSsid: Boolean
    ): String {
        val secType = when {
            securityLabel.contains("Open", ignoreCase = true) && !securityLabel.contains("OWE", ignoreCase = true) -> "nopass"
            securityLabel.contains("WPA3", ignoreCase = true) -> "SAE"
            else -> "WPA"
        }
        val escapedSsid = escapeWifiQrField(ssid)
        val escapedPass = escapeWifiQrField(password)
        val hiddenPart = if (hiddenSsid) "true" else "false"
        return if (secType == "nopass") {
            "WIFI:T:nopass;S:$escapedSsid;H:$hiddenPart;;"
        } else {
            "WIFI:T:$secType;S:$escapedSsid;P:$escapedPass;H:$hiddenPart;;"
        }
    }

    fun generate(content: String): QrMatrix {
        val payloadBytes = content.toByteArray(Charsets.UTF_8)
        val spec = SPECS.firstOrNull { candidate ->
            val totalDataCodewords = candidate.numBlocksGroup1 * candidate.dataPerBlockGroup1 +
                candidate.numBlocksGroup2 * candidate.dataPerBlockGroup2
            // Byte mode: 4 bits mode + 8 bits length + 8*N bytes + 4 bits terminator
            val neededBits = 4 + 8 + payloadBytes.size * 8
            neededBits <= totalDataCodewords * 8
        } ?: throw IllegalArgumentException("Wi-Fi QR payload too long for Version 6 QR (${payloadBytes.size} bytes).")

        val dataCodewordsCount = spec.numBlocksGroup1 * spec.dataPerBlockGroup1 +
            spec.numBlocksGroup2 * spec.dataPerBlockGroup2

        val dataCodewords = encodeDataCodewords(payloadBytes, dataCodewordsCount)
        val finalCodewords = interleaveWithErrorCorrection(dataCodewords, spec)

        val size = spec.size
        val modules = Array(size) { BooleanArray(size) }
        val isFunction = Array(size) { BooleanArray(size) }

        drawFinderPattern(modules, isFunction, 0, 0)
        drawFinderPattern(modules, isFunction, size - 7, 0)
        drawFinderPattern(modules, isFunction, 0, size - 7)
        drawTimingPatterns(modules, isFunction)

        if (spec.alignmentCenters.isNotEmpty()) {
            drawAlignmentPatterns(modules, isFunction, spec.alignmentCenters)
        }
        reserveFormatInfo(isFunction, size)

        placeDataBits(modules, isFunction, finalCodewords)

        // Choose best mask (0..7) by ISO 18004 penalty score
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules: Array<BooleanArray>? = null

        for (mask in 0..7) {
            val candidate = Array(size) { y -> modules[y].copyOf() }
            applyMask(candidate, isFunction, mask)
            drawFormatInfo(candidate, mask)
            val penalty = computePenalty(candidate, size)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestModules = candidate
            }
        }

        return QrMatrix(size = size, modules = bestModules ?: modules)
    }

    private fun escapeWifiQrField(value: String): String {
        val sb = StringBuilder()
        value.forEach { ch ->
            if (ch == '\\' || ch == ';' || ch == ',' || ch == ':' || ch == '"') {
                sb.append('\\')
            }
            sb.append(ch)
        }
        return sb.toString()
    }

    private fun encodeDataCodewords(payload: ByteArray, capacity: Int): ByteArray {
        val bits = ArrayList<Boolean>(capacity * 8)
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bits.add(((value ushr i) and 1) == 1)
            }
        }

        // Byte mode indicator: 0100
        appendBits(0b0100, 4)
        // Character count (8 bits for Versions 1..9 in Byte mode)
        appendBits(payload.size, 8)
        // Payload bytes
        payload.forEach { b -> appendBits(b.toInt() and 0xFF, 8) }
        // Terminator (up to 4 zero bits)
        val remaining = capacity * 8 - bits.size
        appendBits(0, minOf(4, remaining))
        // Pad to byte boundary
        while (bits.size % 8 != 0) {
            bits.add(false)
        }

        val out = ByteArray(capacity)
        val byteLen = bits.size / 8
        for (i in 0 until byteLen) {
            var v = 0
            for (b in 0 until 8) {
                v = (v shl 1) or (if (bits[i * 8 + b]) 1 else 0)
            }
            out[i] = v.toByte()
        }
        // Pad codewords 0xEC, 0x11 alternating
        var padToggle = false
        for (i in byteLen until capacity) {
            out[i] = (if (!padToggle) 0xEC else 0x11).toByte()
            padToggle = !padToggle
        }
        return out
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }

    private fun computeGeneratorPoly(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val factor = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], factor)
            }
            poly = next
        }
        return poly
    }

    private fun computeEcBytes(data: ByteArray, ecCount: Int): ByteArray {
        val gen = computeGeneratorPoly(ecCount)
        val rem = IntArray(ecCount)
        for (byteVal in data) {
            val factor = (byteVal.toInt() and 0xFF) xor rem[0]
            for (i in 0 until ecCount - 1) {
                rem[i] = rem[i + 1]
            }
            rem[ecCount - 1] = 0
            if (factor != 0) {
                for (i in 0 until ecCount) {
                    rem[i] = rem[i] xor gfMul(gen[i + 1], factor)
                }
            }
        }
        return ByteArray(ecCount) { rem[it].toByte() }
    }

    private fun interleaveWithErrorCorrection(data: ByteArray, spec: BlockSpec): ByteArray {
        val dataBlocks = mutableListOf<ByteArray>()
        val ecBlocks = mutableListOf<ByteArray>()
        var offset = 0

        repeat(spec.numBlocksGroup1) {
            val block = data.copyOfRange(offset, offset + spec.dataPerBlockGroup1)
            offset += spec.dataPerBlockGroup1
            dataBlocks += block
            ecBlocks += computeEcBytes(block, spec.ecPerBlock)
        }
        repeat(spec.numBlocksGroup2) {
            val block = data.copyOfRange(offset, offset + spec.dataPerBlockGroup2)
            offset += spec.dataPerBlockGroup2
            dataBlocks += block
            ecBlocks += computeEcBytes(block, spec.ecPerBlock)
        }

        val result = ByteArray(spec.totalCodewords)
        var outIdx = 0
        val maxDataLen = maxOf(spec.dataPerBlockGroup1, spec.dataPerBlockGroup2)
        for (i in 0 until maxDataLen) {
            for (block in dataBlocks) {
                if (i < block.size) {
                    result[outIdx++] = block[i]
                }
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (ec in ecBlocks) {
                result[outIdx++] = ec[i]
            }
        }
        return result
    }

    private fun setFunc(modules: Array<BooleanArray>, isFunction: Array<BooleanArray>, x: Int, y: Int, dark: Boolean) {
        if (x in modules.indices && y in modules.indices) {
            modules[y][x] = dark
            isFunction[y][x] = true
        }
    }

    private fun drawFinderPattern(modules: Array<BooleanArray>, isFunction: Array<BooleanArray>, left: Int, top: Int) {
        for (dy in -1..7) {
            for (dx in -1..7) {
                val x = left + dx
                val y = top + dy
                if (x !in modules.indices || y !in modules.indices) continue
                val dist = maxOf(kotlin.math.abs(dx - 3), kotlin.math.abs(dy - 3))
                val dark = dist != 2 && dist != 4
                setFunc(modules, isFunction, x, y, dark)
            }
        }
    }

    private fun drawTimingPatterns(modules: Array<BooleanArray>, isFunction: Array<BooleanArray>) {
        val size = modules.size
        for (i in 0 until size) {
            if (!isFunction[6][i]) setFunc(modules, isFunction, i, 6, i % 2 == 0)
            if (!isFunction[i][6]) setFunc(modules, isFunction, 6, i, i % 2 == 0)
        }
    }

    private fun drawAlignmentPatterns(modules: Array<BooleanArray>, isFunction: Array<BooleanArray>, centers: IntArray) {
        for (cy in centers) {
            for (cx in centers) {
                if (isFunction[cy][cx]) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFunc(modules, isFunction, cx + dx, cy + dy, dist != 1)
                    }
                }
            }
        }
    }

    private fun reserveFormatInfo(isFunction: Array<BooleanArray>, size: Int) {
        for (i in 0..8) {
            if (i != 6) {
                isFunction[8][i] = true
                isFunction[i][8] = true
            }
        }
        for (i in 0..7) {
            isFunction[8][size - 1 - i] = true
            isFunction[size - 1 - i][8] = true
        }
        isFunction[size - 8][8] = true // Dark module
    }

    private fun placeDataBits(modules: Array<BooleanArray>, isFunction: Array<BooleanArray>, codewords: ByteArray) {
        val size = modules.size
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var right = size - 1
        var upward = true

        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                val y = if (upward) size - 1 - vert else vert
                for (dx in 0..1) {
                    val x = right - dx
                    if (!isFunction[y][x]) {
                        var dark = false
                        if (bitIdx < totalBits) {
                            val byteVal = codewords[bitIdx ushr 3].toInt() and 0xFF
                            dark = ((byteVal ushr (7 - (bitIdx and 7))) and 1) == 1
                        }
                        modules[y][x] = dark
                        bitIdx++
                    }
                }
            }
            upward = !upward
            right -= 2
        }
    }

    private fun applyMask(modules: Array<BooleanArray>, isFunction: Array<BooleanArray>, mask: Int) {
        val size = modules.size
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (isFunction[y][x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (y / 2 + x / 3) % 2 == 0
                    5 -> ((x * y) % 2 + (x * y) % 3) == 0
                    6 -> (((x * y) % 2 + (x * y) % 3) % 2) == 0
                    7 -> (((x + y) % 2 + (x * y) % 3) % 2) == 0
                    else -> false
                }
                if (invert) modules[y][x] = !modules[y][x]
            }
        }
    }

    private fun drawFormatInfo(modules: Array<BooleanArray>, mask: Int) {
        val size = modules.size
        // Error Correction Level M indicator bits = 00 (0b00)
        val data = (0b00 shl 3) or mask
        var rem = data
        repeat(10) {
            rem = (rem shl 1) xor (if ((rem and 0x200) != 0) 0x537 else 0)
        }
        val formatBits = ((data shl 10) or rem) xor 0x5412

        fun getBit(i: Int): Boolean = ((formatBits ushr i) and 1) == 1

        // Top-left copy
        for (i in 0..5) modules[8][i] = getBit(i)
        modules[8][7] = getBit(6)
        modules[8][8] = getBit(7)
        modules[7][8] = getBit(8)
        for (i in 9..14) modules[14 - i][8] = getBit(i)

        // Second copy around bottom-left and top-right finders (ISO/IEC 18004 Fig. 25)
        for (i in 0..6) modules[size - 1 - i][8] = getBit(i)
        for (i in 7..14) modules[8][size - 15 + i] = getBit(i)

        // Fixed dark module
        modules[size - 8][8] = true
    }

    private fun computePenalty(modules: Array<BooleanArray>, size: Int): Int {
        var penalty = 0
        // Rule 1: adjacent same-color modules in rows and columns
        for (y in 0 until size) {
            var runColor = modules[y][0]
            var runLen = 1
            for (x in 1 until size) {
                if (modules[y][x] == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = modules[y][x]
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runColor = modules[0][x]
            var runLen = 1
            for (y in 1 until size) {
                if (modules[y][x] == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = modules[y][x]
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        // Rule 2: 2x2 same-color blocks
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y][x]
                if (c == modules[y][x + 1] && c == modules[y + 1][x] && c == modules[y + 1][x + 1]) {
                    penalty += 3
                }
            }
        }
        return penalty
    }
}
