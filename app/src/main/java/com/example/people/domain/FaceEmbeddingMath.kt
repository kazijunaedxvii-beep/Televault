package com.example.people.domain

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Pure JVM math and tensor-packing utilities matching Qualcomm MobileFaceNet TFLite float specs:
 * - Two inputs `img1` and `img2`, each float32 [1, 3, 112, 112] (NCHW), RGB, normalized pixel / 255.0f
 * - Output float32 [2, 128], one row per input
 * - L2-normalized 128-dim embedding vectors
 */
object FaceEmbeddingMath {
    const val INPUT_SIZE = 112
    const val INPUT_CHANNELS = 3
    const val EMBEDDING_DIM = 128
    const val INPUT_FLOAT_COUNT = INPUT_CHANNELS * INPUT_SIZE * INPUT_SIZE
    const val INPUT_BYTE_SIZE = INPUT_FLOAT_COUNT * 4

    /**
     * Packs an ARGB pixel array of size (112 * 112) into a direct float32 ByteBuffer
     * with NCHW [1, 3, 112, 112] layout, RGB channel order, and pixel / 255.0f scaling.
     */
    fun packArgbToNchwBuffer(argbPixels: IntArray, target: ByteBuffer? = null): ByteBuffer {
        require(argbPixels.size == INPUT_SIZE * INPUT_SIZE) {
            "Expected ${INPUT_SIZE * INPUT_SIZE} pixels, got ${argbPixels.size}"
        }
        val buffer = target ?: ByteBuffer.allocateDirect(INPUT_BYTE_SIZE).order(ByteOrder.nativeOrder())
        buffer.clear()
        val planeSize = INPUT_SIZE * INPUT_SIZE
        val inv255 = 1f / 255f

        // Channel 0: R plane
        for (i in 0 until planeSize) {
            val r = (argbPixels[i] shr 16) and 0xFF
            buffer.putFloat(r * inv255)
        }
        // Channel 1: G plane
        for (i in 0 until planeSize) {
            val g = (argbPixels[i] shr 8) and 0xFF
            buffer.putFloat(g * inv255)
        }
        // Channel 2: B plane
        for (i in 0 until planeSize) {
            val b = argbPixels[i] and 0xFF
            buffer.putFloat(b * inv255)
        }
        buffer.rewind()
        return buffer
    }

    /**
     * Packs ARGB pixels into a flat float array with NCHW [1, 3, 112, 112] layout for pure JVM tests.
     */
    fun packArgbToNchwFloatArray(argbPixels: IntArray): FloatArray {
        require(argbPixels.size == INPUT_SIZE * INPUT_SIZE) {
            "Expected ${INPUT_SIZE * INPUT_SIZE} pixels, got ${argbPixels.size}"
        }
        val planeSize = INPUT_SIZE * INPUT_SIZE
        val out = FloatArray(INPUT_FLOAT_COUNT)
        val inv255 = 1f / 255f
        for (i in 0 until planeSize) {
            val px = argbPixels[i]
            out[i] = ((px shr 16) and 0xFF) * inv255
            out[planeSize + i] = ((px shr 8) and 0xFF) * inv255
            out[planeSize * 2 + i] = (px and 0xFF) * inv255
        }
        return out
    }

    /**
     * Returns an L2-normalized copy of [vector]. If the vector is empty, zero-length, or contains
     * non-finite values, returns an array of zeros of the same size.
     */
    fun l2Normalize(vector: FloatArray): FloatArray {
        if (vector.isEmpty()) return FloatArray(0)
        var sumSq = 0.0
        for (v in vector) {
            if (!v.isFinite()) return FloatArray(vector.size)
            sumSq += (v.toDouble() * v.toDouble())
        }
        if (sumSq <= 1e-12) return FloatArray(vector.size)
        val invNorm = (1.0 / sqrt(sumSq)).toFloat()
        return FloatArray(vector.size) { i ->
            val n = vector[i] * invNorm
            if (n.isFinite()) n else 0f
        }
    }

    /**
     * Safe cosine similarity in [-1f, 1f]. Returns 0f for mismatched lengths, zero vectors, or NaN/Inf.
     */
    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val va = a[i]
            val vb = b[i]
            if (!va.isFinite() || !vb.isFinite()) return 0f
            dot += va.toDouble() * vb.toDouble()
            normA += va.toDouble() * va.toDouble()
            normB += vb.toDouble() * vb.toDouble()
        }
        if (normA <= 1e-12 || normB <= 1e-12) return 0f
        val raw = (dot / (sqrt(normA) * sqrt(normB))).toFloat()
        return if (raw.isFinite()) raw.coerceIn(-1f, 1f) else 0f
    }

    /**
     * Computes the L2-normalized centroid (element-wise mean followed by L2 norm) of non-empty embeddings.
     */
    fun computeCentroid(embeddings: List<FloatArray>, dim: Int = EMBEDDING_DIM): FloatArray {
        if (embeddings.isEmpty()) return FloatArray(dim)
        val acc = DoubleArray(dim)
        var count = 0
        for (emb in embeddings) {
            if (emb.size != dim) continue
            var valid = true
            for (v in emb) {
                if (!v.isFinite()) {
                    valid = false
                    break
                }
            }
            if (!valid) continue
            for (i in 0 until dim) {
                acc[i] += emb[i].toDouble()
            }
            count++
        }
        if (count == 0) return FloatArray(dim)
        val mean = FloatArray(dim) { i -> (acc[i] / count.toDouble()).toFloat() }
        return l2Normalize(mean)
    }

    fun toByteArray(vector: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vector) buf.putFloat(if (v.isFinite()) v else 0f)
        return buf.array()
    }

    fun fromByteArray(bytes: ByteArray?): FloatArray {
        if (bytes == null || bytes.isEmpty() || bytes.size % 4 != 0) return FloatArray(0)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = bytes.size / 4
        return FloatArray(count) { buf.getFloat() }
    }
}
