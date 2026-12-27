package com.example.people.engine

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.people.domain.FaceEmbeddingMath
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * On-device CPU-only Qualcomm MobileFaceNet embedder using LiteRT (`org.tensorflow.lite.Interpreter`).
 *
 * Exact verified model contract (`app/src/main/assets/face_embedder.tflite`):
 * - Two inputs named `img1` and `img2`, each float32 [1, 3, 112, 112] (NCHW), RGB, pixel / 255.0f
 * - Output float32 [2, 128], one row per input
 * - For a single face, passes it in both `img1` and `img2` and reads row 0
 * - Output embeddings are L2-normalized
 * - CPU only (no GPU or NNAPI delegates)
 */
class MobileFaceNetEmbedder(
    private val context: Context
) : Closeable {

    private var interpreter: Interpreter? = null
    private var modelBuffer: ByteBuffer? = null
    private var img1InputIndex: Int = 0
    private var img2InputIndex: Int = 1
    private var outputIndex: Int = 0
    private var initFailed: Boolean = false

    private val lock = Any()
    private val reusablePixels = IntArray(FaceEmbeddingMath.INPUT_SIZE * FaceEmbeddingMath.INPUT_SIZE)
    private val img1Buffer: ByteBuffer =
        ByteBuffer.allocateDirect(FaceEmbeddingMath.INPUT_BYTE_SIZE).order(ByteOrder.nativeOrder())
    private val img2Buffer: ByteBuffer =
        ByteBuffer.allocateDirect(FaceEmbeddingMath.INPUT_BYTE_SIZE).order(ByteOrder.nativeOrder())
    private val outputRows: Array<FloatArray> =
        Array(2) { FloatArray(FaceEmbeddingMath.EMBEDDING_DIM) }

    fun ensureLoaded(): Boolean = synchronized(lock) {
        if (interpreter != null) return true
        if (initFailed) return false
        return try {
            val loadedBuffer = loadModelBuffer()
            val options = Interpreter.Options().apply {
                setNumThreads(CPU_THREADS)
                setUseNNAPI(false)
            }
            val interp = Interpreter(loadedBuffer, options)
            img1InputIndex = findTensorIndexByName(interp, "img1", fallback = 0)
            img2InputIndex = findTensorIndexByName(interp, "img2", fallback = 1)
            outputIndex = 0
            modelBuffer = loadedBuffer
            interpreter = interp
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to load $MODEL_ASSET_NAME; face embedding disabled", t)
            initFailed = true
            false
        }
    }

    private fun loadModelBuffer(): ByteBuffer {
        val mapped = runCatching {
            val afd = context.assets.openFd(MODEL_ASSET_NAME)
            afd.use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).use { fis ->
                    fis.channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        descriptor.startOffset,
                        descriptor.declaredLength
                    )
                }
            }
        }.getOrNull()
        if (mapped != null) return mapped

        val bytes = context.assets.open(MODEL_ASSET_NAME).use { it.readBytes() }
        return ByteBuffer.allocateDirect(bytes.size)
            .order(ByteOrder.nativeOrder())
            .apply {
                put(bytes)
                rewind()
            }
    }

    /**
     * Generates L2-normalized 128-dim embeddings for a list of 112x112 face crop Bitmaps.
     * Pairs two faces per inference call; for a single face (or odd trailing face), passes it in
     * both `img1` and `img2` and reads row 0.
     *
     * Returns null if the model is unavailable or inference fails — never returns fake vectors.
     */
    fun embedAlignedFaces(crops: List<Bitmap>): List<FloatArray?>? = synchronized(lock) {
        if (crops.isEmpty()) return emptyList()
        if (!ensureLoaded()) return null
        val interp = interpreter ?: return null

        val results = arrayOfNulls<FloatArray>(crops.size)
        var i = 0
        while (i < crops.size) {
            val first = crops[i]
            val second = if (i + 1 < crops.size) crops[i + 1] else null
            try {
                packBitmapIntoBuffer(first, img1Buffer)
                if (second != null) {
                    packBitmapIntoBuffer(second, img2Buffer)
                } else {
                    // Single face: pass it in both img1 and img2 and use row 0.
                    img1Buffer.rewind()
                    img2Buffer.clear()
                    img2Buffer.put(img1Buffer)
                    img1Buffer.rewind()
                    img2Buffer.rewind()
                }

                // Clear output buffer prior to inference
                outputRows[0].fill(0f)
                outputRows[1].fill(0f)

                val inputs: Array<Any> = if (img1InputIndex == 1 && img2InputIndex == 0) {
                    arrayOf(img2Buffer, img1Buffer)
                } else {
                    arrayOf(img1Buffer, img2Buffer)
                }
                val outputs: MutableMap<Int, Any> = HashMap(1)
                outputs[outputIndex] = outputRows

                interp.runForMultipleInputsOutputs(inputs, outputs)

                results[i] = FaceEmbeddingMath.l2Normalize(outputRows[0].copyOf())
                if (second != null) {
                    results[i + 1] = FaceEmbeddingMath.l2Normalize(outputRows[1].copyOf())
                }
            } catch (t: Throwable) {
                Log.w(TAG, "MobileFaceNet inference failed for face index $i", t)
                results[i] = null
                if (second != null) results[i + 1] = null
            }
            i += 2
        }
        return results.toList()
    }

    private fun packBitmapIntoBuffer(bitmap: Bitmap, target: ByteBuffer) {
        val scaled = if (bitmap.width == FaceEmbeddingMath.INPUT_SIZE && bitmap.height == FaceEmbeddingMath.INPUT_SIZE) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, FaceEmbeddingMath.INPUT_SIZE, FaceEmbeddingMath.INPUT_SIZE, true)
        }
        val argbBitmap = if (scaled.config == Bitmap.Config.ARGB_8888) {
            scaled
        } else {
            scaled.copy(Bitmap.Config.ARGB_8888, false)
        }
        try {
            argbBitmap.getPixels(
                reusablePixels,
                0,
                FaceEmbeddingMath.INPUT_SIZE,
                0,
                0,
                FaceEmbeddingMath.INPUT_SIZE,
                FaceEmbeddingMath.INPUT_SIZE
            )
            FaceEmbeddingMath.packArgbToNchwBuffer(reusablePixels, target)
        } finally {
            if (argbBitmap !== scaled) argbBitmap.recycle()
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun findTensorIndexByName(interp: Interpreter, name: String, fallback: Int): Int {
        val count = interp.inputTensorCount
        for (idx in 0 until count) {
            val tensorName = runCatching { interp.getInputTensor(idx).name() }.getOrNull().orEmpty()
            if (tensorName.equals(name, ignoreCase = true) || tensorName.endsWith("/$name", ignoreCase = true)) {
                return idx
            }
        }
        return fallback.coerceIn(0, (count - 1).coerceAtLeast(0))
    }

    override fun close() = synchronized(lock) {
        runCatching { interpreter?.close() }
        interpreter = null
        modelBuffer = null
    }

    companion object {
        private const val TAG = "MobileFaceNetEmbedder"
        const val MODEL_ASSET_NAME = "face_embedder.tflite"
        private const val CPU_THREADS = 2
    }
}
