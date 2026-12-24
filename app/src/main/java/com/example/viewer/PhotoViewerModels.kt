package com.example.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.exifinterface.media.ExifInterface
import com.example.core.util.HashUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class CropAspectPreset(val label: String, val ratio: Float?) {
    FREE("Free", null),
    ORIGINAL("Original", 0f), // resolved dynamically from image aspect
    SQUARE("1:1", 1f),
    FOUR_THREE("4:3", 4f / 3f),
    THREE_FOUR("3:4", 3f / 4f),
    SIXTEEN_NINE("16:9", 16f / 9f),
    NINE_SIXTEEN("9:16", 9f / 16f)
}

@Immutable
data class NormalizedCropRect(
    val left: Float = 0.08f,
    val top: Float = 0.08f,
    val right: Float = 0.92f,
    val bottom: Float = 0.92f
) {
    val width: Float get() = (right - left).coerceAtLeast(0.05f)
    val height: Float get() = (bottom - top).coerceAtLeast(0.05f)
}

@Immutable
data class PhotoExifInfo(
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val cameraModel: String? = null,
    val lensOrExposure: String? = null,
    val isoSpeed: String? = null,
    val dateTakenFormatted: String? = null,
    val orientationDegrees: Int = 0
)

object PhotoCropMath {
    const val MIN_CROP_SIZE = 0.10f

    fun clampRect(rect: NormalizedCropRect): NormalizedCropRect {
        var l = rect.left.coerceIn(0f, 1f - MIN_CROP_SIZE)
        var t = rect.top.coerceIn(0f, 1f - MIN_CROP_SIZE)
        var r = rect.right.coerceIn(l + MIN_CROP_SIZE, 1f)
        var b = rect.bottom.coerceIn(t + MIN_CROP_SIZE, 1f)
        if (r - l < MIN_CROP_SIZE) {
            if (l + MIN_CROP_SIZE <= 1f) r = l + MIN_CROP_SIZE else l = r - MIN_CROP_SIZE
        }
        if (b - t < MIN_CROP_SIZE) {
            if (t + MIN_CROP_SIZE <= 1f) b = t + MIN_CROP_SIZE else t = b - MIN_CROP_SIZE
        }
        return NormalizedCropRect(l, t, r, b)
    }

    fun applyAspectRatio(
        current: NormalizedCropRect,
        targetAspect: Float?,
        imageWidth: Float,
        imageHeight: Float
    ): NormalizedCropRect {
        if (targetAspect == null || targetAspect <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
            return clampRect(current)
        }
        // Normalized crop space maps [0..1]x[0..1] over imageWidth x imageHeight,
        // so normalized width / height ratio is targetAspect * (imageHeight / imageWidth).
        val normAspect = targetAspect * (imageHeight / imageWidth)
        val cx = (current.left + current.right) * 0.5f
        val cy = (current.top + current.bottom) * 0.5f

        var w = current.width
        var h = w / normAspect
        if (h > 0.92f) {
            h = 0.92f
            w = h * normAspect
        }
        if (w > 0.92f) {
            w = 0.92f
            h = w / normAspect
        }

        val halfW = (w * 0.5f).coerceAtLeast(MIN_CROP_SIZE * 0.5f)
        val halfH = (h * 0.5f).coerceAtLeast(MIN_CROP_SIZE * 0.5f)
        val shiftedCx = cx.coerceIn(halfW, 1f - halfW)
        val shiftedCy = cy.coerceIn(halfH, 1f - halfH)

        return clampRect(
            NormalizedCropRect(
                left = shiftedCx - halfW,
                top = shiftedCy - halfH,
                right = shiftedCx + halfW,
                bottom = shiftedCy + halfH
            )
        )
    }

    fun computePixelRect(
        crop: NormalizedCropRect,
        sourceWidth: Int,
        sourceHeight: Int
    ): Rect {
        val l = (crop.left.coerceIn(0f, 1f) * sourceWidth).roundToInt().coerceIn(0, sourceWidth - 1)
        val t = (crop.top.coerceIn(0f, 1f) * sourceHeight).roundToInt().coerceIn(0, sourceHeight - 1)
        val r = (crop.right.coerceIn(0f, 1f) * sourceWidth).roundToInt().coerceIn(l + 1, sourceWidth)
        val b = (crop.bottom.coerceIn(0f, 1f) * sourceHeight).roundToInt().coerceIn(t + 1, sourceHeight)
        return Rect(l, t, r, b)
    }

    fun clampZoomScale(scale: Float): Float = scale.coerceIn(1f, 6f)

    fun resolveDoubleTapTargetScale(currentScale: Float): Float =
        if (currentScale > 1.25f) 1f else 2.5f
}

object PhotoViewerMetadataExtractor {

    fun formatDateTimeLabel(timestampMs: Long): String {
        if (timestampMs <= 0L) return ""
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(timestampMs))
    }

    suspend fun extractExif(
        context: Context,
        localUriStr: String?,
        fallbackWidth: Int,
        fallbackHeight: Int,
        fallbackDateMs: Long
    ): PhotoExifInfo = withContext(Dispatchers.IO) {
        if (localUriStr.isNullOrBlank()) {
            return@withContext PhotoExifInfo(
                widthPx = fallbackWidth,
                heightPx = fallbackHeight,
                dateTakenFormatted = formatDateTimeLabel(fallbackDateMs).takeIf { it.isNotBlank() }
            )
        }
        val uri = runCatching { Uri.parse(localUriStr) }.getOrNull()
            ?: return@withContext PhotoExifInfo(widthPx = fallbackWidth, heightPx = fallbackHeight)

        var w = fallbackWidth
        var h = fallbackHeight
        var model: String? = null
        var exposure: String? = null
        var iso: String? = null
        var dateFormatted = formatDateTimeLabel(fallbackDateMs).takeIf { it.isNotBlank() }
        var orientDeg = 0

        runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (uri.scheme == "file") {
                uri.path?.let { BitmapFactory.decodeFile(it, boundsOpts) }
            } else {
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, boundsOpts)
                }
            }
            if (boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0) {
                w = boundsOpts.outWidth
                h = boundsOpts.outHeight
            }
        }

        runCatching {
            val exif = if (uri.scheme == "file") {
                uri.path?.let { ExifInterface(it) }
            } else {
                context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
            }
            if (exif != null) {
                val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
                val mod = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
                model = when {
                    mod.isNotBlank() && make.isNotBlank() && !mod.startsWith(make, true) -> "$make $mod"
                    mod.isNotBlank() -> mod
                    make.isNotBlank() -> make
                    else -> null
                }
                val fNum = exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { "f/$it" }
                val expTime = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()?.let { sec ->
                    if (sec > 0.0 && sec < 1.0) "1/${(1.0 / sec).roundToInt()}s" else "${sec}s"
                }
                val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
                    .takeIf { it > 0.0 }
                    ?.let { "${it.roundToInt()}mm" }
                exposure = listOfNotNull(focal, fNum, expTime).joinToString(" • ").takeIf { it.isNotBlank() }
                iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { "ISO $it" }

                orientDeg = when (
                    exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                ) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
                if (orientDeg == 90 || orientDeg == 270) {
                    val tmp = w
                    w = h
                    h = tmp
                }
            }
        }

        PhotoExifInfo(
            widthPx = w,
            heightPx = h,
            cameraModel = model,
            lensOrExposure = exposure,
            isoSpeed = iso,
            dateTakenFormatted = dateFormatted,
            orientationDegrees = orientDeg
        )
    }

    /**
     * Renders full-resolution cropped & rotated/straightened bitmap on [Dispatchers.IO] without OOM.
     * Uses [BitmapRegionDecoder] for unrotated axis-aligned fast crop when possible, or bounded
     * matrix transform otherwise.
     */
    suspend fun cropAndTransformBitmap(
        context: Context,
        localUriStr: String?,
        cropRect: NormalizedCropRect,
        rotation90Steps: Int,
        straightenDegrees: Float
    ): Bitmap? = withContext(Dispatchers.IO) {
        val uri = localUriStr?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return@withContext null

        val tempCopy = File(context.cacheDir, "crop_work_${System.currentTimeMillis()}.tmp")
        try {
            val copied = if (uri.scheme == "file") {
                val src = uri.path?.let(::File)
                if (src != null && src.exists()) {
                    src.copyTo(tempCopy, overwrite = true)
                    true
                } else false
            } else {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tempCopy.outputStream().use { out -> input.copyTo(out) }
                    true
                } ?: false
            }
            if (!copied || !tempCopy.exists() || tempCopy.length() <= 0L) return@withContext null

            val exifRot = runCatching {
                when (ExifInterface(tempCopy.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }.getOrDefault(0f)

            val totalRotateDeg = ((rotation90Steps * 90f) + straightenDegrees)

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tempCopy.absolutePath, boundsOpts)
            val rawW = boundsOpts.outWidth.coerceAtLeast(1)
            val rawH = boundsOpts.outHeight.coerceAtLeast(1)
            val maxDim = 4096
            var sampleSize = 1
            while (max(rawW / sampleSize, rawH / sampleSize) > maxDim) {
                sampleSize *= 2
            }

            // Fast path: axis-aligned crop with no straighten & no extra rotation & normal EXIF
            if (abs(totalRotateDeg) < 0.05f && abs(exifRot) < 0.05f) {
                val region = PhotoCropMath.computePixelRect(cropRect, rawW, rawH)
                val decoder = runCatching {
                    @Suppress("DEPRECATION")
                    BitmapRegionDecoder.newInstance(tempCopy.absolutePath, false)
                }.getOrNull()
                if (decoder != null) {
                    try {
                        var regSample = 1
                        while (max(region.width() / regSample, region.height() / regSample) > maxDim) {
                            regSample *= 2
                        }
                        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = regSample }
                        return@withContext decoder.decodeRegion(region, decodeOpts)
                    } finally {
                        decoder.recycle()
                    }
                }
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val rawBitmap = BitmapFactory.decodeFile(tempCopy.absolutePath, decodeOpts) ?: return@withContext null
            val orientMatrix = Matrix().apply {
                if (abs(exifRot + totalRotateDeg) > 0.05f) {
                    postRotate(exifRot + totalRotateDeg)
                }
            }
            val transformed = if (!orientMatrix.isIdentity) {
                Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, orientMatrix, true)
                    .also { if (it !== rawBitmap) rawBitmap.recycle() }
            } else {
                rawBitmap
            }

            val region = PhotoCropMath.computePixelRect(cropRect, transformed.width, transformed.height)
            val result = Bitmap.createBitmap(
                transformed,
                region.left,
                region.top,
                region.width(),
                region.height()
            )
            if (result !== transformed) transformed.recycle()
            result
        } finally {
            runCatching { if (tempCopy.exists()) tempCopy.delete() }
        }
    }

    fun formatFileSize(bytes: Long): String = HashUtils.formatBytes(bytes)
}
