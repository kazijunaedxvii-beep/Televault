package com.example.core.security

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.min

/**
 * Parameters for RFC 9106 Argon2id key derivation.
 */
data class Argon2Params(
    val memoryKiB: Int = DEFAULT_MEMORY_KIB,
    val iterations: Int = DEFAULT_ITERATIONS,
    val parallelism: Int = DEFAULT_PARALLELISM,
    val hashLength: Int = DEFAULT_HASH_LENGTH,
    val version: Int = ARGON2_VERSION_13
) {
    companion object {
        const val ARGON2_VERSION_13: Int = 0x13
        const val DEFAULT_MEMORY_KIB: Int = 32_768 // 32 MiB
        const val DEFAULT_ITERATIONS: Int = 3
        const val DEFAULT_PARALLELISM: Int = 1
        const val DEFAULT_HASH_LENGTH: Int = 32
    }
}

/**
 * Pure-Kotlin RFC 9106 Argon2id (with BLAKE2b and HKDF-SHA256) so mobile builds
 * require zero native JNI/SO dependencies and stay verifiable in JVM unit tests.
 */
object Argon2id {
    private const val TYPE_ARGON2D = 0
    private const val TYPE_ARGON2I = 1
    private const val TYPE_ARGON2ID = 2
    private const val SYNC_POINTS = 4
    private const val BLOCK_LONGS = 128
    private const val BLOCK_BYTES = 1024

    fun derive(
        password: ByteArray,
        salt: ByteArray,
        params: Argon2Params = Argon2Params(),
        secret: ByteArray = ByteArray(0),
        associatedData: ByteArray = ByteArray(0)
    ): ByteArray = deriveInternal(
        type = TYPE_ARGON2ID,
        password = password,
        salt = salt,
        params = params,
        secret = secret,
        associatedData = associatedData
    )

    internal fun deriveWithType(
        type: Int,
        password: ByteArray,
        salt: ByteArray,
        params: Argon2Params,
        secret: ByteArray = ByteArray(0),
        associatedData: ByteArray = ByteArray(0)
    ): ByteArray = deriveInternal(
        type = type,
        password = password,
        salt = salt,
        params = params,
        secret = secret,
        associatedData = associatedData
    )

    private fun deriveInternal(
        type: Int,
        password: ByteArray,
        salt: ByteArray,
        params: Argon2Params,
        secret: ByteArray,
        associatedData: ByteArray
    ): ByteArray {
        val p = params.parallelism.coerceAtLeast(1)
        val t = params.iterations.coerceAtLeast(1)
        val tagLen = params.hashLength.coerceAtLeast(4)
        require(params.memoryKiB >= 8 * p) { "Argon2 memoryKiB must be >= 8 * parallelism" }
        require(salt.size >= 8) { "Argon2 salt must be at least 8 bytes" }

        val minBlocks = 2 * SYNC_POINTS * p
        val rawBlocks = params.memoryKiB.coerceAtLeast(minBlocks)
        val segmentLength = (rawBlocks / (SYNC_POINTS * p)).coerceAtLeast(2)
        val q = segmentLength * SYNC_POINTS // blocks per lane
        val mPrime = q * p

        val h0 = initialHash(
            p = p,
            tagLen = tagLen,
            m = params.memoryKiB,
            t = t,
            version = params.version,
            type = type,
            password = password,
            salt = salt,
            secret = secret,
            associatedData = associatedData
        )

        val memory = Array(mPrime) { LongArray(BLOCK_LONGS) }
        val h0Input = ByteArray(72)
        System.arraycopy(h0, 0, h0Input, 0, 64)
        try {
            for (lane in 0 until p) {
                writeLe32(h0Input, 64, 0)
                writeLe32(h0Input, 68, lane)
                bytesToBlock(variableHash(h0Input, BLOCK_BYTES), memory[lane * q])

                writeLe32(h0Input, 64, 1)
                writeLe32(h0Input, 68, lane)
                bytesToBlock(variableHash(h0Input, BLOCK_BYTES), memory[lane * q + 1])
            }

            val refBlock = LongArray(BLOCK_LONGS)
            val tmpR = LongArray(BLOCK_LONGS)
            val tmpQ = LongArray(BLOCK_LONGS)
            val zeroBlock = LongArray(BLOCK_LONGS)
            val inputAddrBlock = LongArray(BLOCK_LONGS)
            val addressBlock = LongArray(BLOCK_LONGS)

            for (pass in 0 until t) {
                for (slice in 0 until SYNC_POINTS) {
                    for (lane in 0 until p) {
                        val laneOffset = lane * q
                        val sliceOffset = laneOffset + slice * segmentLength
                        val startingIndex = if (pass == 0 && slice == 0) 2 else 0
                        val dataIndependent = (type == TYPE_ARGON2I) ||
                            (type == TYPE_ARGON2ID && pass == 0 && slice < 2)

                        if (dataIndependent) {
                            inputAddrBlock.fill(0L)
                            inputAddrBlock[0] = pass.toLong()
                            inputAddrBlock[1] = lane.toLong()
                            inputAddrBlock[2] = slice.toLong()
                            inputAddrBlock[3] = mPrime.toLong()
                            inputAddrBlock[4] = t.toLong()
                            inputAddrBlock[5] = type.toLong()
                            inputAddrBlock[6] = 0L
                        }

                        for (index in startingIndex until segmentLength) {
                            val currOffset = sliceOffset + index
                            val prevOffset = if (slice == 0 && index == 0) {
                                laneOffset + q - 1
                            } else {
                                currOffset - 1
                            }

                            val pseudoRand: Long = if (dataIndependent) {
                                val modIdx = index % BLOCK_LONGS
                                if (modIdx == 0 || index == startingIndex) {
                                    inputAddrBlock[6] = inputAddrBlock[6] + 1L
                                    compressG(zeroBlock, inputAddrBlock, addressBlock, tmpR, tmpQ)
                                    compressG(zeroBlock, addressBlock, addressBlock, tmpR, tmpQ)
                                }
                                addressBlock[modIdx]
                            } else {
                                memory[prevOffset][0]
                            }

                            val j1 = pseudoRand and 0xFFFFFFFFL
                            val j2 = (pseudoRand ushr 32) and 0xFFFFFFFFL

                            val refLane = if (pass == 0 && slice == 0) {
                                lane
                            } else {
                                (j2 % p.toLong()).toInt()
                            }

                            val sameLane = (refLane == lane)
                            val refAreaSize = if (pass == 0) {
                                if (sameLane) {
                                    slice * segmentLength + index - 1
                                } else {
                                    slice * segmentLength + if (index == 0) -1 else 0
                                }
                            } else {
                                if (sameLane) {
                                    q - segmentLength + index - 1
                                } else {
                                    q - segmentLength + if (index == 0) -1 else 0
                                }
                            }

                            val x = (j1 * j1) ushr 32
                            val y = (refAreaSize.toLong() * x) ushr 32
                            val zz = refAreaSize.toLong() - 1L - y
                            val startPos = if (pass == 0 || slice == SYNC_POINTS - 1) {
                                0
                            } else {
                                (slice + 1) * segmentLength
                            }
                            val relIdx = ((startPos.toLong() + zz) % q.toLong()).toInt()
                            val refOffset = refLane * q + relIdx

                            val prevBlock = memory[prevOffset]
                            val targetBlock = memory[currOffset]
                            System.arraycopy(memory[refOffset], 0, refBlock, 0, BLOCK_LONGS)

                            if (pass == 0) {
                                compressG(prevBlock, refBlock, targetBlock, tmpR, tmpQ)
                            } else {
                                compressG(prevBlock, refBlock, tmpQ, tmpR, tmpQ)
                                for (k in 0 until BLOCK_LONGS) {
                                    targetBlock[k] = targetBlock[k] xor tmpQ[k]
                                }
                            }
                        }
                    }
                }
            }

            val finalBlock = LongArray(BLOCK_LONGS)
            System.arraycopy(memory[q - 1], 0, finalBlock, 0, BLOCK_LONGS)
            for (lane in 1 until p) {
                val last = memory[lane * q + q - 1]
                for (k in 0 until BLOCK_LONGS) {
                    finalBlock[k] = finalBlock[k] xor last[k]
                }
            }
            val finalBytes = ByteArray(BLOCK_BYTES)
            blockToBytes(finalBlock, finalBytes)
            val derived = variableHash(finalBytes, tagLen)
            finalBlock.fill(0L)
            finalBytes.fill(0)
            return derived
        } finally {
            h0.fill(0)
            h0Input.fill(0)
            for (block in memory) {
                block.fill(0L)
            }
        }
    }

    private fun initialHash(
        p: Int,
        tagLen: Int,
        m: Int,
        t: Int,
        version: Int,
        type: Int,
        password: ByteArray,
        salt: ByteArray,
        secret: ByteArray,
        associatedData: ByteArray
    ): ByteArray {
        val totalSize = 40 + password.size + salt.size + secret.size + associatedData.size
        val buf = ByteArray(totalSize)
        var pos = 0
        writeLe32(buf, pos, p); pos += 4
        writeLe32(buf, pos, tagLen); pos += 4
        writeLe32(buf, pos, m); pos += 4
        writeLe32(buf, pos, t); pos += 4
        writeLe32(buf, pos, version); pos += 4
        writeLe32(buf, pos, type); pos += 4
        writeLe32(buf, pos, password.size); pos += 4
        System.arraycopy(password, 0, buf, pos, password.size); pos += password.size
        writeLe32(buf, pos, salt.size); pos += 4
        System.arraycopy(salt, 0, buf, pos, salt.size); pos += salt.size
        writeLe32(buf, pos, secret.size); pos += 4
        if (secret.isNotEmpty()) {
            System.arraycopy(secret, 0, buf, pos, secret.size); pos += secret.size
        }
        writeLe32(buf, pos, associatedData.size); pos += 4
        if (associatedData.isNotEmpty()) {
            System.arraycopy(associatedData, 0, buf, pos, associatedData.size)
        }
        val res = Blake2b.hash(buf, 64)
        buf.fill(0)
        return res
    }

    internal fun variableHash(input: ByteArray, outLen: Int): ByteArray {
        val withLen = ByteArray(4 + input.size)
        writeLe32(withLen, 0, outLen)
        System.arraycopy(input, 0, withLen, 4, input.size)
        if (outLen <= 64) {
            return Blake2b.hash(withLen, outLen)
        }
        val result = ByteArray(outLen)
        var vPrev = Blake2b.hash(withLen, 64)
        System.arraycopy(vPrev, 0, result, 0, 32)
        var outPos = 32
        var remaining = outLen - 32
        while (remaining > 64) {
            val vNext = Blake2b.hash(vPrev, 64)
            System.arraycopy(vNext, 0, result, outPos, 32)
            outPos += 32
            remaining -= 32
            vPrev.fill(0)
            vPrev = vNext
        }
        val vLast = Blake2b.hash(vPrev, remaining)
        System.arraycopy(vLast, 0, result, outPos, remaining)
        vPrev.fill(0)
        vLast.fill(0)
        withLen.fill(0)
        return result
    }

    private fun compressG(
        x: LongArray,
        y: LongArray,
        out: LongArray,
        tmpR: LongArray,
        tmpState: LongArray
    ) {
        for (i in 0 until BLOCK_LONGS) {
            val v = x[i] xor y[i]
            tmpR[i] = v
            tmpState[i] = v
        }
        for (r in 0 until 8) {
            val b = r * 16
            permute16(tmpState, b, 1)
        }
        for (c in 0 until 8) {
            permute16Column(tmpState, c * 2)
        }
        for (i in 0 until BLOCK_LONGS) {
            out[i] = tmpR[i] xor tmpState[i]
        }
    }

    private fun permute16(s: LongArray, base: Int, step: Int) {
        val i0 = base; val i1 = base + step; val i2 = base + 2 * step; val i3 = base + 3 * step
        val i4 = base + 4 * step; val i5 = base + 5 * step; val i6 = base + 6 * step; val i7 = base + 7 * step
        val i8 = base + 8 * step; val i9 = base + 9 * step; val i10 = base + 10 * step; val i11 = base + 11 * step
        val i12 = base + 12 * step; val i13 = base + 13 * step; val i14 = base + 14 * step; val i15 = base + 15 * step
        blakeRound(s, i0, i4, i8, i12)
        blakeRound(s, i1, i5, i9, i13)
        blakeRound(s, i2, i6, i10, i14)
        blakeRound(s, i3, i7, i11, i15)
        blakeRound(s, i0, i5, i10, i15)
        blakeRound(s, i1, i6, i11, i12)
        blakeRound(s, i2, i7, i8, i13)
        blakeRound(s, i3, i4, i9, i14)
    }

    private fun permute16Column(s: LongArray, colOffset: Int) {
        val i0 = colOffset; val i1 = colOffset + 1
        val i2 = colOffset + 16; val i3 = colOffset + 17
        val i4 = colOffset + 32; val i5 = colOffset + 33
        val i6 = colOffset + 48; val i7 = colOffset + 49
        val i8 = colOffset + 64; val i9 = colOffset + 65
        val i10 = colOffset + 80; val i11 = colOffset + 81
        val i12 = colOffset + 96; val i13 = colOffset + 97
        val i14 = colOffset + 112; val i15 = colOffset + 113
        blakeRound(s, i0, i4, i8, i12)
        blakeRound(s, i1, i5, i9, i13)
        blakeRound(s, i2, i6, i10, i14)
        blakeRound(s, i3, i7, i11, i15)
        blakeRound(s, i0, i5, i10, i15)
        blakeRound(s, i1, i6, i11, i12)
        blakeRound(s, i2, i7, i8, i13)
        blakeRound(s, i3, i4, i9, i14)
    }

    private fun blakeRound(s: LongArray, a: Int, b: Int, c: Int, d: Int) {
        var va = s[a]
        var vb = s[b]
        var vc = s[c]
        var vd = s[d]

        va = va + vb + 2L * (va and 0xFFFFFFFFL) * (vb and 0xFFFFFFFFL)
        vd = rotr64(vd xor va, 32)
        vc = vc + vd + 2L * (vc and 0xFFFFFFFFL) * (vd and 0xFFFFFFFFL)
        vb = rotr64(vb xor vc, 24)
        va = va + vb + 2L * (va and 0xFFFFFFFFL) * (vb and 0xFFFFFFFFL)
        vd = rotr64(vd xor va, 16)
        vc = vc + vd + 2L * (vc and 0xFFFFFFFFL) * (vd and 0xFFFFFFFFL)
        vb = rotr64(vb xor vc, 63)

        s[a] = va
        s[b] = vb
        s[c] = vc
        s[d] = vd
    }

    private fun rotr64(v: Long, n: Int): Long = (v ushr n) or (v shl (64 - n))

    private fun writeLe32(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun bytesToBlock(src: ByteArray, dst: LongArray) {
        for (i in 0 until BLOCK_LONGS) {
            val o = i * 8
            dst[i] = ((src[o].toLong() and 0xFFL)) or
                ((src[o + 1].toLong() and 0xFFL) shl 8) or
                ((src[o + 2].toLong() and 0xFFL) shl 16) or
                ((src[o + 3].toLong() and 0xFFL) shl 24) or
                ((src[o + 4].toLong() and 0xFFL) shl 32) or
                ((src[o + 5].toLong() and 0xFFL) shl 40) or
                ((src[o + 6].toLong() and 0xFFL) shl 48) or
                ((src[o + 7].toLong() and 0xFFL) shl 56)
        }
    }

    private fun blockToBytes(src: LongArray, dst: ByteArray) {
        for (i in 0 until BLOCK_LONGS) {
            val v = src[i]
            val o = i * 8
            dst[o] = (v and 0xFFL).toByte()
            dst[o + 1] = ((v ushr 8) and 0xFFL).toByte()
            dst[o + 2] = ((v ushr 16) and 0xFFL).toByte()
            dst[o + 3] = ((v ushr 24) and 0xFFL).toByte()
            dst[o + 4] = ((v ushr 32) and 0xFFL).toByte()
            dst[o + 5] = ((v ushr 40) and 0xFFL).toByte()
            dst[o + 6] = ((v ushr 48) and 0xFFL).toByte()
            dst[o + 7] = ((v ushr 56) and 0xFFL).toByte()
        }
    }
}

/**
 * Standard BLAKE2b (RFC 7693) unkeyed cryptographic hash (1..64 byte digest).
 */
internal object Blake2b {
    private val IV = longArrayOf(
        0x6a09e667f3bcc908L,
        -0x4498517a7b3558c5L,
        0x3c6ef372fe94f82bL,
        -0x5ab00ac5a0e2c90fL,
        0x510e527fade682d1L,
        -0x64fa9773d4c193e1L,
        0x1f83d9abfb41bd6bL,
        0x5be0cd19137e2179L
    )

    private val SIGMA = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15),
        intArrayOf(14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3),
        intArrayOf(11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4),
        intArrayOf(7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8),
        intArrayOf(9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13),
        intArrayOf(2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9),
        intArrayOf(12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11),
        intArrayOf(13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10),
        intArrayOf(6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5),
        intArrayOf(10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0),
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15),
        intArrayOf(14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3)
    )

    fun hash(input: ByteArray, outLen: Int): ByteArray {
        require(outLen in 1..64)
        val h = IV.copyOf()
        h[0] = h[0] xor (0x01010000L or outLen.toLong())

        val block = ByteArray(128)
        val m = LongArray(16)
        val v = LongArray(16)

        if (input.isEmpty()) {
            compress(h, block, m, v, 0L, isLast = true)
        } else {
            var offset = 0
            while (offset + 128 < input.size) {
                System.arraycopy(input, offset, block, 0, 128)
                offset += 128
                compress(h, block, m, v, offset.toLong(), isLast = false)
            }
            val rem = input.size - offset
            block.fill(0)
            System.arraycopy(input, offset, block, 0, rem)
            compress(h, block, m, v, input.size.toLong(), isLast = true)
        }

        val out = ByteArray(outLen)
        val digestBytes = ByteArray(64)
        for (i in 0 until 8) {
            val word = h[i]
            val o = i * 8
            digestBytes[o] = (word and 0xFFL).toByte()
            digestBytes[o + 1] = ((word ushr 8) and 0xFFL).toByte()
            digestBytes[o + 2] = ((word ushr 16) and 0xFFL).toByte()
            digestBytes[o + 3] = ((word ushr 24) and 0xFFL).toByte()
            digestBytes[o + 4] = ((word ushr 32) and 0xFFL).toByte()
            digestBytes[o + 5] = ((word ushr 40) and 0xFFL).toByte()
            digestBytes[o + 6] = ((word ushr 48) and 0xFFL).toByte()
            digestBytes[o + 7] = ((word ushr 56) and 0xFFL).toByte()
        }
        System.arraycopy(digestBytes, 0, out, 0, outLen)
        block.fill(0)
        m.fill(0L)
        v.fill(0L)
        h.fill(0L)
        digestBytes.fill(0)
        return out
    }

    private fun compress(
        h: LongArray,
        block: ByteArray,
        m: LongArray,
        v: LongArray,
        tLow: Long,
        isLast: Boolean
    ) {
        for (i in 0 until 16) {
            val o = i * 8
            m[i] = ((block[o].toLong() and 0xFFL)) or
                ((block[o + 1].toLong() and 0xFFL) shl 8) or
                ((block[o + 2].toLong() and 0xFFL) shl 16) or
                ((block[o + 3].toLong() and 0xFFL) shl 24) or
                ((block[o + 4].toLong() and 0xFFL) shl 32) or
                ((block[o + 5].toLong() and 0xFFL) shl 40) or
                ((block[o + 6].toLong() and 0xFFL) shl 48) or
                ((block[o + 7].toLong() and 0xFFL) shl 56)
        }
        for (i in 0 until 8) {
            v[i] = h[i]
            v[i + 8] = IV[i]
        }
        v[12] = v[12] xor tLow
        if (isLast) {
            v[14] = v[14] xor -1L
        }

        for (r in 0 until 12) {
            val s = SIGMA[r]
            g(v, 0, 4, 8, 12, m[s[0]], m[s[1]])
            g(v, 1, 5, 9, 13, m[s[2]], m[s[3]])
            g(v, 2, 6, 10, 14, m[s[4]], m[s[5]])
            g(v, 3, 7, 11, 15, m[s[6]], m[s[7]])
            g(v, 0, 5, 10, 15, m[s[8]], m[s[9]])
            g(v, 1, 6, 11, 12, m[s[10]], m[s[11]])
            g(v, 2, 7, 8, 13, m[s[12]], m[s[13]])
            g(v, 3, 4, 9, 14, m[s[14]], m[s[15]])
        }
        for (i in 0 until 8) {
            h[i] = h[i] xor v[i] xor v[i + 8]
        }
    }

    private fun g(v: LongArray, a: Int, b: Int, c: Int, d: Int, x: Long, y: Long) {
        var va = v[a]
        var vb = v[b]
        var vc = v[c]
        var vd = v[d]

        va = va + vb + x
        vd = rotr64(vd xor va, 32)
        vc = vc + vd
        vb = rotr64(vb xor vc, 24)
        va = va + vb + y
        vd = rotr64(vd xor va, 16)
        vc = vc + vd
        vb = rotr64(vb xor vc, 63)

        v[a] = va
        v[b] = vb
        v[c] = vc
        v[d] = vd
    }

    private fun rotr64(v: Long, n: Int): Long = (v ushr n) or (v shl (64 - n))
}

/**
 * HKDF-SHA256 (RFC 5869) and key zeroing helpers for Private Vault key wrapping.
 */
object VaultKdf {
    fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        outputLength: Int = 32
    ): ByteArray {
        require(outputLength in 1..(255 * 32))
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        return try {
            val out = ByteArray(outputLength)
            var t = ByteArray(0)
            var offset = 0
            var counter = 1
            while (offset < outputLength) {
                val input = ByteArray(t.size + info.size + 1)
                System.arraycopy(t, 0, input, 0, t.size)
                System.arraycopy(info, 0, input, t.size, info.size)
                input[input.size - 1] = counter.toByte()
                val nextT = hmacSha256(prk, input)
                input.fill(0)
                t.fill(0)
                t = nextT
                val toCopy = min(t.size, outputLength - offset)
                System.arraycopy(t, 0, out, offset, toCopy)
                offset += toCopy
                counter++
            }
            t.fill(0)
            out
        } finally {
            prk.fill(0)
        }
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
