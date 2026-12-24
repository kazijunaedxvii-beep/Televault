package com.example.backup

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.compose.runtime.Immutable
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Compact multi-feature visual fingerprint combining:
 * - 64-bit perceptual DCT hash (pHash): invariant to resizing, compression, and gentle color/brightness edits
 * - 64-bit horizontal difference gradient hash (dHash): sensitive to structural layout and framing
 * - 64-bit Z-score normalized vertical/diagonal structure hash: robust against strong exposure shifts
 * - aspect ratio guard: prevents unrelated portrait vs landscape false positives
 */
@Immutable
data class PerceptualFingerprint(
    val pHash: Long,
    val dHash: Long,
    val normHash: Long,
    val aspectRatio: Float,
    val widthPx: Int,
    val heightPx: Int
)

enum class VisualMatchTier {
    NONE,
    POSSIBLE_SIMILAR,
    HIGH_CONFIDENCE_VISUAL
}

data class SimilarityMatch(
    val isSimilar: Boolean,
    val pHashDistance: Int,
    val dHashDistance: Int,
    val normDistance: Int,
    val similarityPercent: Int,
    val tier: VisualMatchTier = if (isSimilar) VisualMatchTier.POSSIBLE_SIMILAR else VisualMatchTier.NONE
)

object PerceptualImageHasher {

    private const val PHASH_SIZE = 32
    private const val DCT_LOW = 8
    private const val DHASH_W = 9
    private const val DHASH_H = 8
    private const val MAX_CACHE_ENTRIES = 6_000

    private val fingerprintCache = ConcurrentHashMap<String, PerceptualFingerprint>()

    // Precomputed 32x32 Type-II DCT cosine table for blazing fast hashing without allocations
    private val dctCos: Array<DoubleArray> = Array(DCT_LOW) { k ->
        DoubleArray(PHASH_SIZE) { n ->
            cos(((2 * n + 1) * k * PI) / (2.0 * PHASH_SIZE))
        }
    }

    fun clearCache() {
        fingerprintCache.clear()
    }

    fun buildCacheKey(uriString: String, sizeBytes: Long, dateModifiedMs: Long): String =
        "$uriString|$sizeBytes|$dateModifiedMs"

    fun getCached(uriString: String, sizeBytes: Long, dateModifiedMs: Long): PerceptualFingerprint? =
        fingerprintCache[buildCacheKey(uriString, sizeBytes, dateModifiedMs)]

    fun putCached(
        uriString: String,
        sizeBytes: Long,
        dateModifiedMs: Long,
        fingerprint: PerceptualFingerprint
    ) {
        if (fingerprintCache.size >= MAX_CACHE_ENTRIES) {
            val iter = fingerprintCache.keys.iterator()
            var removed = 0
            while (iter.hasNext() && removed < 1000) {
                iter.next()
                iter.remove()
                removed++
            }
        }
        fingerprintCache[buildCacheKey(uriString, sizeBytes, dateModifiedMs)] = fingerprint
    }

    /**
     * Computes a [PerceptualFingerprint] directly from an in-memory [Bitmap].
     * Pure pixel math — never uses filenames, folders, or timestamps.
     */
    fun computeFingerprintFromBitmap(
        bitmap: Bitmap,
        originalWidth: Int = bitmap.width,
        originalHeight: Int = bitmap.height
    ): PerceptualFingerprint? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val safeW = if (originalWidth > 0) originalWidth else bitmap.width
        val safeH = if (originalHeight > 0) originalHeight else bitmap.height
        val aspect = safeW.toFloat() / safeH.toFloat()

        val luma32 = sampleGrayscaleGrid(bitmap, PHASH_SIZE, PHASH_SIZE) ?: return null
        val luma9x8 = sampleGrayscaleGrid(bitmap, DHASH_W, DHASH_H) ?: return null

        val pHash = computeDctPHash(luma32)
        val dHash = computeDHash(luma9x8)
        val normHash = computeNormalizedGradientHash(luma9x8)

        return PerceptualFingerprint(
            pHash = pHash,
            dHash = dHash,
            normHash = normHash,
            aspectRatio = aspect,
            widthPx = safeW,
            heightPx = safeH
        )
    }

    /**
     * Pure-Kotlin pixel-array entry point (also directly usable from JVM unit tests).
     * Expects row-major ARGB packed ints of size `width * height`.
     */
    fun computeFingerprintFromPixels(
        argbPixels: IntArray,
        width: Int,
        height: Int
    ): PerceptualFingerprint? {
        if (width <= 0 || height <= 0 || argbPixels.size < width * height) return null
        val aspect = width.toFloat() / height.toFloat()
        val luma32 = resampleGrayscaleFromArgb(argbPixels, width, height, PHASH_SIZE, PHASH_SIZE)
        val luma9x8 = resampleGrayscaleFromArgb(argbPixels, width, height, DHASH_W, DHASH_H)
        return PerceptualFingerprint(
            pHash = computeDctPHash(luma32),
            dHash = computeDHash(luma9x8),
            normHash = computeNormalizedGradientHash(luma9x8),
            aspectRatio = aspect,
            widthPx = width,
            heightPx = height
        )
    }

    /**
     * Decodes a compact thumbnail from `uriString` (never loads full 12–48 MP originals into RAM)
     * and returns its cached or freshly computed [PerceptualFingerprint].
     */
    fun computeFingerprintFromUri(
        context: Context,
        uriString: String,
        sizeBytes: Long,
        dateModifiedMs: Long,
        knownWidth: Int = 0,
        knownHeight: Int = 0
    ): PerceptualFingerprint? {
        getCached(uriString, sizeBytes, dateModifiedMs)?.let { return it }
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null

        var outW = knownWidth
        var outH = knownHeight

        val decoded: Bitmap? = runCatching {
            // Try fast bounds read to preserve true original resolution for quality protection
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                var bw = bounds.outWidth
                var bh = bounds.outHeight
                val orient = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        ExifInterface(stream).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL
                        )
                    }
                }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
                if (orient == ExifInterface.ORIENTATION_ROTATE_90 ||
                    orient == ExifInterface.ORIENTATION_ROTATE_270 ||
                    orient == ExifInterface.ORIENTATION_TRANSPOSE ||
                    orient == ExifInterface.ORIENTATION_TRANSVERSE
                ) {
                    val tmp = bw
                    bw = bh
                    bh = tmp
                }
                outW = bw
                outH = bh
            }

            // Use OS thumbnail fast-path on API 29+ first; falls back to subsampled decode
            val osThumb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "content") {
                runCatching {
                    context.contentResolver.loadThumbnail(uri, Size(128, 128), null)
                }.getOrNull()
            } else {
                null
            }
            if (osThumb != null && !osThumb.isRecycled) {
                osThumb
            } else {
                val orient = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        ExifInterface(stream).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL
                        )
                    }
                }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
                val maxDim = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                var sample = 1
                while (maxDim / sample > 256) sample *= 2
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val rawBmp = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
                applyExifOrientation(rawBmp, orient)
            }
        }.getOrNull()

        if (decoded == null || decoded.isRecycled) return null
        val fp = try {
            val safeBmp = if (decoded.config == Bitmap.Config.HARDWARE) {
                decoded.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            } else {
                decoded
            }
            try {
                computeFingerprintFromBitmap(safeBmp, outW, outH)
            } finally {
                if (safeBmp !== decoded && !safeBmp.isRecycled) {
                    safeBmp.recycle()
                }
            }
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }

        if (fp != null) {
            putCached(uriString, sizeBytes, dateModifiedMs, fp)
        }
        return fp
    }

    /**
     * Compares two visual fingerprints using pHash + dHash + exposure-normalized gradient hash
     * with an aspect-ratio compatibility guard to eliminate portrait/landscape false positives.
     */
    fun compare(a: PerceptualFingerprint, b: PerceptualFingerprint): SimilarityMatch {
        val pDist = java.lang.Long.bitCount(a.pHash xor b.pHash)
        val dDist = java.lang.Long.bitCount(a.dHash xor b.dHash)
        val nDist = java.lang.Long.bitCount(a.normHash xor b.normHash)

        val safeArA = a.aspectRatio.coerceAtLeast(0.05f)
        val safeArB = b.aspectRatio.coerceAtLeast(0.05f)
        val arLogDiff = abs(ln((safeArA / safeArB).toDouble())).toFloat()
        // Allow up to ~1.45x crop/aspect difference; reject portrait-vs-landscape mismatches
        val aspectCompatible = arLogDiff <= 0.38f

        val pSim = 1f - (pDist / 64f)
        val dSim = 1f - (dDist / 64f)
        val nSim = 1f - (nDist / 64f)
        val combinedSim = ((pSim * 0.50f) + (dSim * 0.32f) + (nSim * 0.18f))
        val percent = (combinedSim * 100f).roundToInt().coerceIn(0, 100)

        // Conservative thresholds enforcing >= 80% visual similarity to catch bursts, resized/compressed
        // copies, screenshots, and brightness/contrast variations without flagging unrelated photos.
        val isHighConfidence = aspectCompatible && (
            (percent >= 92 && pDist <= 4 && dDist <= 6) ||
                (percent >= 90 && pDist <= 3 && dDist <= 8 && nDist <= 6)
            )
        val isSimilar = aspectCompatible && percent >= 80 && (
            (pDist <= 10 && dDist <= 14) ||
                (pDist <= 8) ||
                (dDist <= 8 && pDist <= 14) ||
                (nDist <= 8 && pDist <= 12)
            )
        val tier = when {
            isHighConfidence -> VisualMatchTier.HIGH_CONFIDENCE_VISUAL
            isSimilar -> VisualMatchTier.POSSIBLE_SIMILAR
            else -> VisualMatchTier.NONE
        }

        return SimilarityMatch(
            isSimilar = isSimilar,
            pHashDistance = pDist,
            dHashDistance = dDist,
            normDistance = nDist,
            similarityPercent = percent,
            tier = tier
        )
    }

    /**
     * Computes a [PerceptualFingerprint] strictly from in-memory thumbnail bytes.
     * NEVER writes to disk cache or retains entries in static memory maps, ensuring
     * 100k+ cloud scans maintain bounded RAM and leave zero persistent scan media cache.
     */
    fun computeFingerprintFromBytes(
        bytes: ByteArray,
        knownWidth: Int = 0,
        knownHeight: Int = 0
    ): PerceptualFingerprint? {
        if (bytes.isEmpty()) return null
        var outW = knownWidth
        var outH = knownHeight
        val decoded: Bitmap? = runCatching {
            val orient = runCatching {
                bytes.inputStream().use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0 && (outW <= 0 || outH <= 0)) {
                val swapped = orient == ExifInterface.ORIENTATION_ROTATE_90 ||
                    orient == ExifInterface.ORIENTATION_ROTATE_270 ||
                    orient == ExifInterface.ORIENTATION_TRANSPOSE ||
                    orient == ExifInterface.ORIENTATION_TRANSVERSE
                outW = if (swapped) bounds.outHeight else bounds.outWidth
                outH = if (swapped) bounds.outWidth else bounds.outHeight
            }
            val maxDim = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 256) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val rawBmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            applyExifOrientation(rawBmp, orient)
        }.getOrNull()

        if (decoded == null || decoded.isRecycled) return null
        return try {
            computeFingerprintFromBitmap(decoded, outW, outH)
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    /** 16-bit band extraction for O(N) multi-index LSH candidate lookup. */
    fun hashBand(hash: Long, bandIndex: Int): Int =
        ((hash ushr (bandIndex * 16)) and 0xFFFFL).toInt()

    /** Coarse log-aspect bucket (~10% bins) compatible with [compare]'s 0.38 log-diff guard. */
    fun aspectBucket(aspectRatio: Float): Int {
        if (aspectRatio <= 0f || !aspectRatio.isFinite()) return 0
        return (ln(aspectRatio.coerceIn(0.05f, 20f).toDouble()) * 10.0).roundToInt()
    }

    /**
     * Decodes a compact bitmap directly from a local [File] (e.g., cached cloud image or thumbnail)
     * and returns its cached or freshly computed [PerceptualFingerprint].
     */
    fun computeFingerprintFromFile(
        file: File,
        knownWidth: Int = 0,
        knownHeight: Int = 0
    ): PerceptualFingerprint? {
        if (!file.exists() || file.length() <= 0L) return null
        val key = "file://${file.absolutePath}"
        val size = file.length()
        val mtime = file.lastModified()
        getCached(key, size, mtime)?.let { return it }

        var outW = knownWidth
        var outH = knownHeight
        val decoded: Bitmap? = runCatching {
            val orient = runCatching {
                ExifInterface(file).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0 && (outW <= 0 || outH <= 0)) {
                val swapped = orient == ExifInterface.ORIENTATION_ROTATE_90 ||
                    orient == ExifInterface.ORIENTATION_ROTATE_270 ||
                    orient == ExifInterface.ORIENTATION_TRANSPOSE ||
                    orient == ExifInterface.ORIENTATION_TRANSVERSE
                outW = if (swapped) bounds.outHeight else bounds.outWidth
                outH = if (swapped) bounds.outWidth else bounds.outHeight
            }
            val maxDim = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 256) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val rawBmp = BitmapFactory.decodeFile(file.absolutePath, opts)
            applyExifOrientation(rawBmp, orient)
        }.getOrNull()

        if (decoded == null || decoded.isRecycled) return null
        val fp = try {
            computeFingerprintFromBitmap(decoded, outW, outH)
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
        if (fp != null) {
            putCached(key, size, mtime, fp)
        }
        return fp
    }

    private fun applyExifOrientation(bitmap: Bitmap?, orientation: Int): Bitmap? {
        if (bitmap == null || bitmap.isRecycled) return null
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val rotated = runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrNull() ?: return bitmap
        if (rotated !== bitmap && !bitmap.isRecycled) {
            bitmap.recycle()
        }
        return rotated
    }

    private const val DISK_CACHE_FILE = "perceptual_fp_cache_v1.tsv"

    @Volatile
    private var diskLoaded = false

    fun loadPersistentCache(context: Context) {
        if (diskLoaded) return
        synchronized(this) {
            if (diskLoaded) return
            diskLoaded = true
            runCatching {
                val f = File(context.cacheDir, DISK_CACHE_FILE)
                if (!f.exists() || f.length() <= 0L) return@runCatching
                f.forEachLine { line ->
                    val parts = line.split('\t')
                    if (parts.size == 7) {
                        val key = parts[0]
                        val fp = PerceptualFingerprint(
                            pHash = parts[1].toLongOrNull() ?: return@forEachLine,
                            dHash = parts[2].toLongOrNull() ?: return@forEachLine,
                            normHash = parts[3].toLongOrNull() ?: return@forEachLine,
                            aspectRatio = parts[4].toFloatOrNull() ?: return@forEachLine,
                            widthPx = parts[5].toIntOrNull() ?: 0,
                            heightPx = parts[6].toIntOrNull() ?: 0
                        )
                        fingerprintCache.putIfAbsent(key, fp)
                    }
                }
            }
        }
    }

    fun savePersistentCache(context: Context) {
        runCatching {
            val target = File(context.cacheDir, DISK_CACHE_FILE)
            val tmp = File(context.cacheDir, "$DISK_CACHE_FILE.tmp")
            val snapshot = fingerprintCache.entries.take(MAX_CACHE_ENTRIES)
            tmp.bufferedWriter().use { writer ->
                for ((key, fp) in snapshot) {
                    if (key.contains('\t') || key.contains('\n')) continue
                    writer.write("$key\t${fp.pHash}\t${fp.dHash}\t${fp.normHash}\t${fp.aspectRatio}\t${fp.widthPx}\t${fp.heightPx}\n")
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun computeDctPHash(luma32: DoubleArray): Long {
        // Separable 2D DCT: first transform rows for u in 0..7
        val temp = DoubleArray(PHASH_SIZE * DCT_LOW)
        for (y in 0 until PHASH_SIZE) {
            val rowOff = y * PHASH_SIZE
            val outOff = y * DCT_LOW
            for (u in 0 until DCT_LOW) {
                var sum = 0.0
                val cosRow = dctCos[u]
                for (x in 0 until PHASH_SIZE) {
                    sum += luma32[rowOff + x] * cosRow[x]
                }
                temp[outOff + u] = sum
            }
        }
        // Transform columns for v in 0..7
        val dct8 = DoubleArray(DCT_LOW * DCT_LOW)
        for (v in 0 until DCT_LOW) {
            val cosCol = dctCos[v]
            for (u in 0 until DCT_LOW) {
                var sum = 0.0
                for (y in 0 until PHASH_SIZE) {
                    sum += temp[y * DCT_LOW + u] * cosCol[y]
                }
                dct8[v * DCT_LOW + u] = sum
            }
        }

        // Median of 63 AC coefficients (exclude DC component [0] so brightness offsets cancel out)
        val ac = DoubleArray(63)
        System.arraycopy(dct8, 1, ac, 0, 63)
        ac.sort()
        val median = ac[31]

        var hash = 0L
        for (i in 0 until 64) {
            if (dct8[i] > median) {
                hash = hash or (1L shl i)
            }
        }
        return hash
    }

    private fun computeDHash(luma9x8: DoubleArray): Long {
        var hash = 0L
        var bit = 0
        for (y in 0 until DHASH_H) {
            val rowOff = y * DHASH_W
            for (x in 0 until (DHASH_W - 1)) {
                if (luma9x8[rowOff + x] > luma9x8[rowOff + x + 1]) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return hash
    }

    /**
     * Zero-mean unit-variance normalized vertical + diagonal gradient hash so strong
     * brightness/exposure/contrast edits keep nearly identical bit patterns.
     */
    private fun computeNormalizedGradientHash(luma9x8: DoubleArray): Long {
        var mean = 0.0
        for (v in luma9x8) mean += v
        mean /= luma9x8.size
        var variance = 0.0
        for (v in luma9x8) {
            val d = v - mean
            variance += d * d
        }
        val std = sqrt(variance / luma9x8.size).coerceAtLeast(1e-6)
        val norm = DoubleArray(luma9x8.size) { (luma9x8[it] - mean) / std }

        var hash = 0L
        var bit = 0
        for (y in 0 until DHASH_H) {
            val rowOff = y * DHASH_W
            val nextRowOff = ((y + 1).coerceAtMost(DHASH_H - 1)) * DHASH_W
            for (x in 0 until 8) {
                val g = (norm[rowOff + x] - norm[rowOff + x + 1]) +
                    0.5 * (norm[rowOff + x] - norm[nextRowOff + x])
                if (g > 0.0) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return hash
    }

    private fun sampleGrayscaleGrid(bitmap: Bitmap, dstW: Int, dstH: Int): DoubleArray? {
        return runCatching {
            val small = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(small)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(bitmap, Rect(0, 0, bitmap.width, bitmap.height), Rect(0, 0, dstW, dstH), paint)
                val pixels = IntArray(dstW * dstH)
                small.getPixels(pixels, 0, dstW, 0, 0, dstW, dstH)
                DoubleArray(pixels.size) { idx ->
                    val c = pixels[idx]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    0.299 * r + 0.587 * g + 0.114 * b
                }
            } finally {
                if (!small.isRecycled) small.recycle()
            }
        }.getOrNull()
    }

    private fun resampleGrayscaleFromArgb(
        argb: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): DoubleArray {
        val out = DoubleArray(dstW * dstH)
        val scaleX = srcW.toDouble() / dstW.toDouble()
        val scaleY = srcH.toDouble() / dstH.toDouble()
        for (dy in 0 until dstH) {
            val sy0 = (dy * scaleY).toInt().coerceIn(0, srcH - 1)
            val sy1 = ((dy + 1) * scaleY).toInt().coerceIn(sy0 + 1, srcH)
            for (dx in 0 until dstW) {
                val sx0 = (dx * scaleX).toInt().coerceIn(0, srcW - 1)
                val sx1 = ((dx + 1) * scaleX).toInt().coerceIn(sx0 + 1, srcW)
                var sum = 0.0
                var count = 0
                for (sy in sy0 until sy1) {
                    val row = sy * srcW
                    for (sx in sx0 until sx1) {
                        val c = argb[row + sx]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        sum += 0.299 * r + 0.587 * g + 0.114 * b
                        count++
                    }
                }
                out[dy * dstW + dx] = if (count > 0) sum / count else 0.0
            }
        }
        return out
    }
}
