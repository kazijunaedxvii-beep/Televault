package com.example.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import coil.ImageLoader
import coil.decode.ContentMetadata
import coil.decode.DecodeResult
import coil.decode.Decoder
import coil.decode.ImageSource
import coil.decode.ResourceMetadata
import coil.fetch.SourceResult
import coil.request.Options
import coil.size.Dimension
import coil.size.pxOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Unified, resilient static-image decoder for Coil and safe viewer fallback decoding.
 *
 * Handles:
 * - `content://` (MediaStore, SAF DocumentProvider, FileProvider), `file://`, raw `File`, and `ByteArray`
 * - JPEG, JPG, PNG, WebP, HEIC/HEIF, AVIF, BMP, DNG/RAW (even with mismatched extensions or odd MIME types)
 * - Display P3 / AdobeRGB / CMYK / unusual ICC color profiles via safe software sRGB fallback
 * - EXIF orientation & mirror tags accurately (without failing the image if EXIF metadata is malformed)
 * - Large panoramas / multi-megapixel cameras bounded safely within display & OpenGL limits
 */
class ResilientImageDecoder(
    private val context: Context,
    private val source: ImageSource,
    private val mimeType: String?,
    private val options: Options
) : Decoder {

    override suspend fun decode(): DecodeResult? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val targetMaxPx = resolveTargetMaxPx(options)
        val preferRgb565 = options.allowRgb565 &&
            !mimeType.equals("image/png", ignoreCase = true) &&
            !mimeType.equals("image/webp", ignoreCase = true)

        val allowHw = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            options.config == Bitmap.Config.HARDWARE &&
            !isRobolectricRuntime()
        val decoded = decodeFromImageSource(
            context = context,
            source = source,
            mimeType = mimeType,
            targetMaxPx = targetMaxPx,
            allowHardware = allowHw,
            preferRgb565 = preferRgb565
        ) ?: return@withContext null

        DecodeResult(
            drawable = BitmapDrawable(context.resources, decoded.bitmap),
            isSampled = decoded.isSampled
        )
    }

    class Factory(private val context: Context) : Decoder.Factory {
        override fun create(
            result: SourceResult,
            options: Options,
            imageLoader: ImageLoader
        ): Decoder? {
            val mime = result.mimeType?.lowercase()?.trim()
            if (mime != null && mime.startsWith("video/")) return null
            if (mime == "image/gif" || isAnimatedContainer(result.source.source())) return null

            return ResilientImageDecoder(
                context = context.applicationContext,
                source = result.source,
                mimeType = mime,
                options = options
            )
        }
    }

    data class DecodedBitmapOutcome(
        val bitmap: Bitmap,
        val isSampled: Boolean
    )

    companion object {
        private const val TAG = "ResilientImageDecoder"
        private const val DEFAULT_MAX_SIDE_PX = 2400
        private const val ABSOLUTE_MAX_SIDE_PX = 3072
        private const val MAX_BITMAP_BYTE_BUDGET = 28L * 1024L * 1024L // 28 MB per decoded image
        private const val MAX_STREAM_BUFFER_BYTES = 24 * 1024 * 1024

        private val GIF_HEADER_87A = "GIF87a".encodeUtf8()
        private val GIF_HEADER_89A = "GIF89a".encodeUtf8()
        private val RIFF_HEADER = "RIFF".encodeUtf8()
        private val WEBP_HEADER = "WEBP".encodeUtf8()
        private val VP8X_CHUNK = "VP8X".encodeUtf8()

        private fun isRobolectricRuntime(): Boolean =
            Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

        internal fun isAnimatedContainer(source: BufferedSource): Boolean {
            return runCatching {
                val peek = source.peek()
                if (peek.rangeEquals(0, GIF_HEADER_87A) || peek.rangeEquals(0, GIF_HEADER_89A)) {
                    return@runCatching true
                }
                // Check WebP VP8X animation flag (byte 20 bit 1 -> 0x02)
                if (peek.rangeEquals(0, RIFF_HEADER) &&
                    peek.rangeEquals(8, WEBP_HEADER) &&
                    peek.rangeEquals(12, VP8X_CHUNK) &&
                    peek.request(21)
                ) {
                    val flags = peek.buffer[20].toInt()
                    return@runCatching (flags and 0x02) != 0
                }
                false
            }.getOrDefault(false)
        }

        private fun resolveTargetMaxPx(options: Options): Int {
            val w = options.size.width.let {
                if (it is Dimension.Pixels) it.px else DEFAULT_MAX_SIDE_PX
            }
            val h = options.size.height.let {
                if (it is Dimension.Pixels) it.px else DEFAULT_MAX_SIDE_PX
            }
            val maxDim = max(w, h).coerceIn(256, ABSOLUTE_MAX_SIDE_PX)
            return if (options.size.width == Dimension.Undefined && options.size.height == Dimension.Undefined) {
                DEFAULT_MAX_SIDE_PX
            } else {
                maxDim
            }
        }

        /**
         * Standalone viewer fallback entry point for any supported payload (`Uri`, `String`, `File`, `ByteArray`).
         */
        suspend fun decodePayloadSafely(
            context: Context,
            payload: Any,
            targetMaxPx: Int
        ): Bitmap? = withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            val boundedTarget = targetMaxPx.coerceIn(512, ABSOLUTE_MAX_SIDE_PX)
            when (payload) {
                is ByteArray -> decodeByteArraySafely(
                    context = context,
                    bytes = payload,
                    targetMaxPx = boundedTarget,
                    allowHardware = false,
                    preferRgb565 = false
                )?.bitmap
                is File -> decodeFileSafely(
                    file = payload,
                    targetMaxPx = boundedTarget,
                    allowHardware = false,
                    preferRgb565 = false
                )?.bitmap
                is Uri -> decodeUriSafely(
                    context = context,
                    uri = payload,
                    targetMaxPx = boundedTarget,
                    allowHardware = false,
                    preferRgb565 = false
                )?.bitmap
                is String -> {
                    val trimmed = payload.trim()
                    if (trimmed.isEmpty()) return@withContext null
                    if (trimmed.startsWith("/")) {
                        decodeFileSafely(
                            file = File(trimmed),
                            targetMaxPx = boundedTarget,
                            allowHardware = false,
                            preferRgb565 = false
                        )?.bitmap
                    } else {
                        decodeUriSafely(
                            context = context,
                            uri = Uri.parse(trimmed),
                            targetMaxPx = boundedTarget,
                            allowHardware = false,
                            preferRgb565 = false
                        )?.bitmap
                    }
                }
                else -> null
            }
        }

        @OptIn(coil.annotation.ExperimentalCoilApi::class)
        private suspend fun decodeFromImageSource(
            context: Context,
            source: ImageSource,
            mimeType: String?,
            targetMaxPx: Int,
            allowHardware: Boolean,
            preferRgb565: Boolean
        ): DecodedBitmapOutcome? {
            currentCoroutineContext().ensureActive()

            // Fast path 1: Local file already on disk (via Coil DiskCache or ImageSource.fileOrNull())
            val existingFile = source.fileOrNull()?.toFile()
            if (existingFile != null && existingFile.exists() && existingFile.length() > 0L) {
                decodeFileSafely(existingFile, targetMaxPx, allowHardware, preferRgb565)?.let {
                    return it
                }
            }

            // Fast path 2: Direct Android ContentResolver metadata (supports content:// MediaStore/SAF & Exif natively)
            val metadata = source.metadata
            if (metadata is ContentMetadata) {
                decodeUriSafely(context, metadata.uri, targetMaxPx, allowHardware, preferRgb565)?.let {
                    return it
                }
            } else if (metadata is ResourceMetadata) {
                // Leave Resource drawables cleanly handled by fallback if needed, or decode via stream below
            }

            // Fallback path 3: Stream / BufferedSource (ByteArray, assets, non-file streams)
            return decodeBufferedSourceSafely(
                context = context,
                buffered = source.source(),
                targetMaxPx = targetMaxPx,
                allowHardware = allowHardware,
                preferRgb565 = preferRgb565
            )
        }

        internal suspend fun decodeUriSafely(
            context: Context,
            uri: Uri,
            targetMaxPx: Int,
            allowHardware: Boolean,
            preferRgb565: Boolean
        ): DecodedBitmapOutcome? {
            currentCoroutineContext().ensureActive()
            if (uri.scheme.equals("file", ignoreCase = true)) {
                val f = uri.path?.let(::File) ?: return null
                return decodeFileSafely(f, targetMaxPx, allowHardware, preferRgb565)
            }

            // 1. Try API 28+ ImageDecoder directly on ContentResolver (handles HEIC, Display P3, EXIF natively)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !isRobolectricRuntime()) {
                val imageDecoderSrc = runCatching {
                    ImageDecoder.createSource(context.contentResolver, uri)
                }.getOrNull()
                if (imageDecoderSrc != null) {
                    decodeWithAndroidImageDecoder(imageDecoderSrc, targetMaxPx, allowHardware)?.let {
                        return it
                    }
                }
            }

            currentCoroutineContext().ensureActive()

            // 2. Try FileDescriptor-backed BitmapFactory + ExifInterface (zero disk copy when startOffset == 0)
            val pfdResult = if (!isRobolectricRuntime()) {
                runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        val fd = afd.fileDescriptor
                        if (afd.startOffset == 0L && fd != null && fd.valid()) {
                            val orient = runCatching {
                                context.contentResolver.openInputStream(uri)?.use { exifStream ->
                                    ExifInterface(exifStream).getAttributeInt(
                                        ExifInterface.TAG_ORIENTATION,
                                        ExifInterface.ORIENTATION_NORMAL
                                    )
                                }
                            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
                            decodeFileDescriptorWithBitmapFactory(fd, orient, targetMaxPx, preferRgb565)
                        } else null
                    }
                }.getOrNull()
            } else null
            if (pfdResult != null) return pfdResult

            currentCoroutineContext().ensureActive()

            // 3. Stream rescue via InputStream -> temp file or ByteArray (handles stream-only SAF/messaging URIs)
            val tempFile = createScopedTempFile(context)
            return try {
                val copied = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(tempFile).use { out ->
                            input.copyTo(out)
                            out.flush()
                        }
                        tempFile.length() > 0L
                    } ?: false
                }.getOrDefault(false)
                if (!copied) null
                else decodeFileSafely(tempFile, targetMaxPx, allowHardware = false, preferRgb565 = preferRgb565)
            } finally {
                runCatching { tempFile.delete() }
            }
        }

        internal suspend fun decodeFileSafely(
            file: File,
            targetMaxPx: Int,
            allowHardware: Boolean,
            preferRgb565: Boolean
        ): DecodedBitmapOutcome? {
            currentCoroutineContext().ensureActive()
            if (!file.exists() || !file.isFile || file.length() <= 0L) return null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !isRobolectricRuntime()) {
                val src = runCatching { ImageDecoder.createSource(file) }.getOrNull()
                if (src != null) {
                    decodeWithAndroidImageDecoder(src, targetMaxPx, allowHardware)?.let {
                        return it
                    }
                }
            }

            currentCoroutineContext().ensureActive()
            val orient = runCatching {
                ExifInterface(file.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) {
                return null
            }

            var sample = computeSafeSampleSize(rawW, rawH, targetMaxPx)
            while (sample <= 32) {
                currentCoroutineContext().ensureActive()
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inScaled = false
                    inPreferredConfig = if (preferRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
                    }
                }
                val rawBmp = try {
                    BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                } catch (_: OutOfMemoryError) {
                    null
                } catch (_: Throwable) {
                    null
                }
                if (rawBmp != null) {
                    val oriented = applyExifOrientation(rawBmp, orient)
                    val finalBmp = downscaleIfExceedsMax(oriented, targetMaxPx)
                    return DecodedBitmapOutcome(
                        bitmap = finalBmp,
                        isSampled = sample > 1 || finalBmp.width < rawW || finalBmp.height < rawH
                    )
                }
                sample *= 2
            }
            return null
        }

        private suspend fun decodeBufferedSourceSafely(
            context: Context,
            buffered: BufferedSource,
            targetMaxPx: Int,
            allowHardware: Boolean,
            preferRgb565: Boolean
        ): DecodedBitmapOutcome? {
            currentCoroutineContext().ensureActive()
            val peek = buffered.peek()
            // Read up to 24 MB in memory directly; spill larger streams to a unique temp file
            val bytesBuffer = okio.Buffer()
            var totalRead = 0L
            while (totalRead <= MAX_STREAM_BUFFER_BYTES) {
                val read = peek.read(bytesBuffer, 64L * 1024L)
                if (read <= 0L) break
                totalRead += read
            }
            if (totalRead <= MAX_STREAM_BUFFER_BYTES) {
                val bytes = bytesBuffer.readByteArray()
                if (bytes.isEmpty()) return null
                return decodeByteArraySafely(context, bytes, targetMaxPx, allowHardware, preferRgb565)
            }

            val tempFile = createScopedTempFile(context)
            return try {
                FileOutputStream(tempFile).use { out ->
                    bytesBuffer.writeTo(out)
                    val chunk = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = peek.read(chunk)
                        if (n <= 0) break
                        out.write(chunk, 0, n)
                    }
                    out.flush()
                }
                decodeFileSafely(tempFile, targetMaxPx, allowHardware, preferRgb565)
            } finally {
                runCatching { tempFile.delete() }
            }
        }

        internal suspend fun decodeByteArraySafely(
            context: Context,
            bytes: ByteArray,
            targetMaxPx: Int,
            allowHardware: Boolean,
            preferRgb565: Boolean
        ): DecodedBitmapOutcome? {
            currentCoroutineContext().ensureActive()
            if (bytes.isEmpty()) return null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !isRobolectricRuntime()) {
                val src = runCatching {
                    ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                }.getOrNull()
                if (src != null) {
                    decodeWithAndroidImageDecoder(src, targetMaxPx, allowHardware)?.let {
                        return it
                    }
                }
            }

            currentCoroutineContext().ensureActive()
            val orient = runCatching {
                ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) {
                return null
            }

            var sample = computeSafeSampleSize(rawW, rawH, targetMaxPx)
            while (sample <= 32) {
                currentCoroutineContext().ensureActive()
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inScaled = false
                    inPreferredConfig = if (preferRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
                    }
                }
                val rawBmp = try {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                } catch (_: OutOfMemoryError) {
                    null
                } catch (_: Throwable) {
                    null
                }
                if (rawBmp != null) {
                    val oriented = applyExifOrientation(rawBmp, orient)
                    val finalBmp = downscaleIfExceedsMax(oriented, targetMaxPx)
                    return DecodedBitmapOutcome(
                        bitmap = finalBmp,
                        isSampled = sample > 1 || finalBmp.width < rawW || finalBmp.height < rawH
                    )
                }
                sample *= 2
            }
            return null
        }

        private fun decodeFileDescriptorWithBitmapFactory(
            fd: java.io.FileDescriptor,
            exifOrientation: Int,
            targetMaxPx: Int,
            preferRgb565: Boolean
        ): DecodedBitmapOutcome? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching { BitmapFactory.decodeFileDescriptor(fd, null, bounds) }
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return null

            var sample = computeSafeSampleSize(rawW, rawH, targetMaxPx)
            while (sample <= 32) {
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inScaled = false
                    inPreferredConfig = if (preferRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
                    }
                }
                val rawBmp = try {
                    BitmapFactory.decodeFileDescriptor(fd, null, decodeOpts)
                } catch (_: OutOfMemoryError) {
                    null
                } catch (_: Throwable) {
                    null
                }
                if (rawBmp != null) {
                    val oriented = applyExifOrientation(rawBmp, exifOrientation)
                    val finalBmp = downscaleIfExceedsMax(oriented, targetMaxPx)
                    return DecodedBitmapOutcome(
                        bitmap = finalBmp,
                        isSampled = sample > 1 || finalBmp.width < rawW || finalBmp.height < rawH
                    )
                }
                sample *= 2
            }
            return null
        }

        @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
        private fun decodeWithAndroidImageDecoder(
            source: ImageDecoder.Source,
            targetMaxPx: Int,
            allowHardware: Boolean
        ): DecodedBitmapOutcome? {
            val attempts = if (allowHardware) booleanArrayOf(true, false) else booleanArrayOf(false)
            for (useHw in attempts) {
                var wasSampled = false
                try {
                    val bmp = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        val srcW = info.size.width.coerceAtLeast(1)
                        val srcH = info.size.height.coerceAtLeast(1)
                        val maxSrc = max(srcW, srcH)
                        val limit = computeSafeTargetDimension(srcW, srcH, targetMaxPx)
                        if (maxSrc > limit) {
                            val scale = limit.toFloat() / maxSrc.toFloat()
                            val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
                            val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
                            decoder.setTargetSize(dstW, dstH)
                            wasSampled = true
                        }
                        decoder.allocator = if (useHw) {
                            ImageDecoder.ALLOCATOR_DEFAULT
                        } else {
                            ImageDecoder.ALLOCATOR_SOFTWARE
                        }
                        decoder.isMutableRequired = false
                        // Normalize wide-gamut / CMYK / odd ICC color spaces in software retry mode
                        if (!useHw) {
                            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                        }
                        // Allow progressive/partially incomplete downloads to render cleanly instead of blank error
                        decoder.setOnPartialImageListener { true }
                    }
                    if (bmp.width > 0 && bmp.height > 0) {
                        return DecodedBitmapOutcome(bitmap = bmp, isSampled = wasSampled)
                    } else {
                        bmp.recycle()
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "ImageDecoder attempt (hw=$useHw) fell back: ${t.message}")
                }
            }
            return null
        }

        internal fun computeSafeTargetDimension(rawW: Int, rawH: Int, requestedMaxPx: Int): Int {
            val cappedMax = requestedMaxPx.coerceIn(256, ABSOLUTE_MAX_SIDE_PX)
            val maxSide = max(rawW, rawH).coerceAtLeast(1)
            val scale = cappedMax.toFloat() / maxSide.toFloat()
            val projectedW = (rawW * scale).coerceAtLeast(1f)
            val projectedH = (rawH * scale).coerceAtLeast(1f)
            val projectedBytes = projectedW * projectedH * 4f
            return if (projectedBytes > MAX_BITMAP_BYTE_BUDGET) {
                val factor = kotlin.math.sqrt(MAX_BITMAP_BYTE_BUDGET / projectedBytes)
                (cappedMax * factor).roundToInt().coerceIn(256, cappedMax)
            } else {
                cappedMax
            }
        }

        internal fun computeSafeSampleSize(rawW: Int, rawH: Int, targetMaxPx: Int): Int {
            if (rawW <= 0 || rawH <= 0) return 1
            val safeTarget = computeSafeTargetDimension(rawW, rawH, targetMaxPx)
            var sample = 1
            val maxSide = max(rawW, rawH)
            while ((maxSide / (sample * 2)) >= safeTarget) {
                sample *= 2
            }
            // Enforce byte budget even for unusually wide or tall aspect ratios
            while (((rawW.toLong() / sample) * (rawH.toLong() / sample) * 4L) > MAX_BITMAP_BYTE_BUDGET && sample < 32) {
                sample *= 2
            }
            return sample.coerceAtLeast(1)
        }

        internal fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                    matrix.setRotate(180f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(-90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
                else -> return bitmap
            }
            return try {
                val transformed = Bitmap.createBitmap(
                    bitmap,
                    0,
                    0,
                    bitmap.width,
                    bitmap.height,
                    matrix,
                    true
                )
                if (transformed !== bitmap && !bitmap.isRecycled) {
                    bitmap.recycle()
                }
                transformed
            } catch (_: OutOfMemoryError) {
                bitmap
            } catch (_: Throwable) {
                bitmap
            }
        }

        internal fun downscaleIfExceedsMax(bitmap: Bitmap, targetMaxPx: Int): Bitmap {
            val maxSide = max(bitmap.width, bitmap.height)
            val safeMax = targetMaxPx.coerceIn(256, ABSOLUTE_MAX_SIDE_PX)
            if (maxSide <= (safeMax * 1.18f).roundToInt() || bitmap.width <= 0 || bitmap.height <= 0) {
                return bitmap
            }
            val scale = safeMax.toFloat() / maxSide.toFloat()
            val dstW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val dstH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            return try {
                val scaled = Bitmap.createScaledBitmap(bitmap, dstW, dstH, true)
                if (scaled !== bitmap && !bitmap.isRecycled) {
                    bitmap.recycle()
                }
                scaled
            } catch (_: OutOfMemoryError) {
                bitmap
            }
        }

        private fun createScopedTempFile(context: Context): File {
            val dir = File(context.cacheDir, "viewer_decode_tmp").apply { mkdirs() }
            return File.createTempFile("imgdec_", ".tmp", dir)
        }
    }
}
