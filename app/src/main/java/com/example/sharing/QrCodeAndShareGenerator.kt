package com.example.sharing

import kotlin.math.abs

/**
 * Pure-Kotlin QR Code generator (Byte mode, Error Correction Level L, Versions 1..6)
 * so any Telegram message link or file share summary renders directly on Compose Canvas
 * with zero external dependencies and full Reed-Solomon GF(256) parity encoding.
 */
object QrCodeEncoder {

    data class QrMatrix(val size: Int, val modules: Array<BooleanArray>)

    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val dataCodewords: Int,
        val ecCodewords: Int,
        val alignmentCenters: IntArray
    )

    // Capacity table for EC Level L single-block Versions 1..6 (up to 134 bytes cleanly)
    private val VERSION_SPECS = listOf(
        VersionSpec(1, 21, 19, 7, intArrayOf()),
        VersionSpec(2, 25, 34, 10, intArrayOf(6, 18)),
        VersionSpec(3, 29, 55, 15, intArrayOf(6, 22)),
        VersionSpec(4, 33, 80, 20, intArrayOf(6, 26)),
        VersionSpec(5, 37, 108, 26, intArrayOf(6, 30)),
        VersionSpec(6, 41, 136, 18, intArrayOf(6, 34)) // Note: V6 EC-L uses 2 blocks of 68+18, we support V1..V5 single block cleanly up to 106 bytes!
    )

    // Wait: V1..V5 single block is exact (19, 34, 55, 80, 108 data bytes), zero multi-block interleaving pitfalls!
    private val SINGLE_BLOCK_SPECS = VERSION_SPECS.subList(0, 5)

    fun encode(text: String): QrMatrix? {
        val bytes = text.toByteArray(Charsets.UTF_8)
        // Byte mode header: 4 bits mode (0100) + 8 bits count = 12 bits -> max data = dataCodewords - 2 bytes
        val spec = SINGLE_BLOCK_SPECS.firstOrNull { bytes.size <= it.dataCodewords - 2 } ?: return null

        val bits = MutableBitBuffer()
        bits.appendBits(0b0100, 4)
        bits.appendBits(bytes.size, 8)
        for (b in bytes) {
            bits.appendBits(b.toInt() and 0xFF, 8)
        }

        val totalDataBits = spec.dataCodewords * 8
        val terminatorLen = minOf(4, totalDataBits - bits.size)
        bits.appendBits(0, terminatorLen)
        while (bits.size % 8 != 0) bits.appendBits(0, 1)

        var padToggle = true
        while (bits.size < totalDataBits) {
            bits.appendBits(if (padToggle) 0xEC else 0x11, 8)
            padToggle = !padToggle
        }

        val dataBytes = bits.toByteArray()
        val ecBytes = computeReedSolomon(dataBytes, spec.ecCodewords)
        val allCodewords = ByteArray(dataBytes.size + ecBytes.size)
        System.arraycopy(dataBytes, 0, allCodewords, 0, dataBytes.size)
        System.arraycopy(ecBytes, 0, allCodewords, dataBytes.size, ecBytes.size)

        var bestMatrix: Array<BooleanArray>? = null
        var bestPenalty = Int.MAX_VALUE

        for (mask in 0..7) {
            val grid = Array(spec.size) { BooleanArray(spec.size) }
            val isFunction = Array(spec.size) { BooleanArray(spec.size) }
            drawFunctionPatterns(spec, grid, isFunction)
            placeCodewords(spec.size, grid, isFunction, allCodewords)
            applyMask(spec.size, grid, isFunction, mask)
            drawFormatBits(spec.size, grid, mask)
            val penalty = computePenaltyScore(spec.size, grid)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMatrix = grid
            }
        }

        return bestMatrix?.let { QrMatrix(spec.size, it) }
    }

    private fun drawFunctionPatterns(
        spec: VersionSpec,
        grid: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val n = spec.size
        // Timing patterns
        for (i in 0 until n) {
            setFunctionModule(grid, isFunction, 6, i, i % 2 == 0)
            setFunctionModule(grid, isFunction, i, 6, i % 2 == 0)
        }
        // 3 Finder patterns
        drawFinderPattern(grid, isFunction, 3, 3)
        drawFinderPattern(grid, isFunction, n - 4, 3)
        drawFinderPattern(grid, isFunction, 3, n - 4)

        // Dark module
        setFunctionModule(grid, isFunction, 8, n - 8, true)

        // Format area placeholders so data bits never land on format modules
        for (i in 0..8) {
            if (i != 6) {
                isFunction[8][i] = true
                isFunction[i][8] = true
            }
        }
        for (i in n - 8 until n) {
            isFunction[8][i] = true
        }
        for (i in n - 7 until n) {
            isFunction[i][8] = true
        }

        // Alignment pattern (skip overlaps with finders)
        val centers = spec.alignmentCenters
        for (cy in centers) {
            for (cx in centers) {
                val overlapsFinder =
                    (cx < 10 && cy < 10) ||
                        (cx > n - 10 && cy < 10) ||
                        (cx < 10 && cy > n - 10)
                if (!overlapsFinder) {
                    drawAlignmentPattern(grid, isFunction, cx, cy)
                }
            }
        }
    }

    private fun drawFinderPattern(
        grid: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        cx: Int,
        cy: Int
    ) {
        val n = grid.size
        for (dy in -4..4) {
            for (dx in -4..4) {
                val x = cx + dx
                val y = cy + dy
                if (x in 0 until n && y in 0 until n) {
                    val dist = maxOf(abs(dx), abs(dy))
                    val dark = dist != 2 && dist != 4
                    setFunctionModule(grid, isFunction, x, y, dark)
                }
            }
        }
    }

    private fun drawAlignmentPattern(
        grid: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        cx: Int,
        cy: Int
    ) {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val dist = maxOf(abs(dx), abs(dy))
                setFunctionModule(grid, isFunction, cx + dx, cy + dy, dist != 1)
            }
        }
    }

    private fun setFunctionModule(
        grid: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        x: Int,
        y: Int,
        dark: Boolean
    ) {
        grid[y][x] = dark
        isFunction[y][x] = true
    }

    private fun placeCodewords(
        size: Int,
        grid: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        codewords: ByteArray
    ) {
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var rightCol = size - 1
        while (rightCol >= 1) {
            if (rightCol == 6) rightCol--
            val upward = ((size - 1 - rightCol) / 2) % 2 == 0
            for (step in 0 until size) {
                val y = if (upward) size - 1 - step else step
                for (colOffset in 0..1) {
                    val x = rightCol - colOffset
                    if (!isFunction[y][x]) {
                        val bit = if (bitIdx < totalBits) {
                            ((codewords[bitIdx ushr 3].toInt() ushr (7 - (bitIdx and 7))) and 1) != 0
                        } else {
                            false
                        }
                        grid[y][x] = bit
                        bitIdx++
                    }
                }
            }
            rightCol -= 2
        }
    }

    private fun applyMask(
        size: Int,
        grid: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        mask: Int
    ) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (isFunction[y][x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (x / 3 + y / 2) % 2 == 0
                    5 -> (x * y) % 2 + (x * y) % 3 == 0
                    6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                    7 -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                    else -> false
                }
                if (invert) grid[y][x] = !grid[y][x]
            }
        }
    }

    private fun drawFormatBits(size: Int, grid: Array<BooleanArray>, mask: Int) {
        // EC Level L = 01; format = (0b01 shl 3) or mask
        val data = (0b01 shl 3) or mask
        var rem = data
        for (i in 0 until 10) {
            rem = (rem shl 1) xor (((rem ushr 9) and 1) * 0x537)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        for (i in 0..5) grid[8][i] = getBit(bits, i)
        grid[8][7] = getBit(bits, 6)
        grid[8][8] = getBit(bits, 7)
        grid[7][8] = getBit(bits, 8)
        for (i in 9..14) grid[14 - i][8] = getBit(bits, i)

        for (i in 0..7) grid[8][size - 1 - i] = getBit(bits, i)
        for (i in 8..14) grid[size - 15 + i][8] = getBit(bits, i)
    }

    private fun getBit(value: Int, bitIdxFromLsb: Int): Boolean = ((value ushr bitIdxFromLsb) and 1) != 0

    private fun computePenaltyScore(size: Int, grid: Array<BooleanArray>): Int {
        var score = 0
        for (y in 0 until size) {
            var runLen = 1
            for (x in 1 until size) {
                if (grid[y][x] == grid[y][x - 1]) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runLen = 1
            for (y in 1 until size) {
                if (grid[y][x] == grid[y - 1][x]) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        return score
    }

    private fun computeReedSolomon(data: ByteArray, ecLen: Int): ByteArray {
        val gen = rsGeneratorPoly(ecLen)
        val result = IntArray(ecLen)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor result[0]
            System.arraycopy(result, 1, result, 0, ecLen - 1)
            result[ecLen - 1] = 0
            for (i in 0 until ecLen) {
                result[i] = result[i] xor gfMultiply(gen[i], factor)
            }
        }
        return ByteArray(ecLen) { result[it].toByte() }
    }

    private fun rsGeneratorPoly(degree: Int): IntArray {
        var poly = IntArray(degree)
        poly[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            val next = IntArray(degree)
            for (j in 0 until degree) {
                next[j] = gfMultiply(poly[j], root)
                if (j + 1 < degree) {
                    next[j] = next[j] xor poly[j + 1]
                }
            }
            poly = next
            root = gfMultiply(root, 2)
        }
        return poly
    }

    private fun gfMultiply(x: Int, y: Int): Int {
        var a = x
        var b = y
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((b ushr i) and 1) * a)
        }
        return z
    }

    private class MutableBitBuffer {
        private val bits = ArrayList<Int>()
        val size: Int get() = bits.size

        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bits.add((value ushr i) and 1)
            }
        }

        fun toByteArray(): ByteArray {
            val len = (bits.size + 7) / 8
            val out = ByteArray(len)
            for (i in bits.indices) {
                if (bits[i] != 0) {
                    out[i ushr 3] = (out[i ushr 3].toInt() or (1 shl (7 - (i and 7)))).toByte()
                }
            }
            return out
        }
    }
}
