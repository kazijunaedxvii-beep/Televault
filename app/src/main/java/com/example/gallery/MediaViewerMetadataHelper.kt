package com.example.gallery

import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.example.database.CloudFileEntity
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ViewerScope {
    MEDIA,
    PHOTOS,
    FAVORITES,
    SCREENSHOTS,
    RECENT,
    ALBUM,
    FOLDER,
    VIDEOS,
    DRIVE,
    VAULT
}

val DefaultMediaComparator: Comparator<CloudFileEntity> = compareByDescending<CloudFileEntity> { it.uploadTimestamp }
    .thenByDescending { it.telegramMessageId }
    .thenBy { it.internalId }

object MediaViewerMetadataHelper {

    fun resolveFormatLabel(mimeType: String, fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").trim().uppercase(Locale.US)
        val mimeSub = mimeType.substringAfter('/', "").substringBefore(';').trim().uppercase(Locale.US)
        return when {
            mimeSub == "JPEG" || ext == "JPG" || ext == "JPEG" -> "JPEG"
            mimeSub == "PNG" || ext == "PNG" -> "PNG"
            mimeSub == "WEBP" || ext == "WEBP" -> "WEBP"
            mimeSub == "HEIC" || mimeSub == "HEIF" || ext == "HEIC" || ext == "HEIF" -> "HEIC"
            mimeSub == "GIF" || ext == "GIF" -> "GIF"
            mimeSub == "BMP" || ext == "BMP" -> "BMP"
            mimeSub == "MP4" || ext == "MP4" || ext == "M4V" -> "MP4"
            mimeSub == "QUICKTIME" || ext == "MOV" -> "MOV"
            mimeSub == "X-MATROSKA" || ext == "MKV" -> "MKV"
            mimeSub == "WEBM" || ext == "WEBM" -> "WEBM"
            ext.isNotBlank() -> ext
            mimeSub.isNotBlank() && mimeSub != "*" && mimeSub != "OCTET-STREAM" -> mimeSub
            else -> "File"
        }
    }

    /**
     * Computes the rendered width and height of an image fitted with [ContentScale.Fit]
     * inside `(containerWidth, containerHeight)`.
     */
    fun computeFitImageSize(
        imageWidth: Float,
        imageHeight: Float,
        containerWidth: Float,
        containerHeight: Float
    ): Pair<Float, Float> {
        if (containerWidth <= 0f || containerHeight <= 0f) return 0f to 0f
        if (imageWidth <= 0f || imageHeight <= 0f) return containerWidth to containerHeight
        val fitScale = kotlin.math.min(containerWidth / imageWidth, containerHeight / imageHeight)
        return (imageWidth * fitScale).coerceAtLeast(1f) to (imageHeight * fitScale).coerceAtLeast(1f)
    }

    /**
     * Clamps pan offsets against the actual zoomed [ContentScale.Fit] image bounds so the image
     * never drifts away from the viewport edges into blank space.
     */
    fun clampPanOffset(
        offsetX: Float,
        offsetY: Float,
        scale: Float,
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Float = 0f,
        imageHeight: Float = 0f
    ): Pair<Float, Float> {
        if (scale <= 1.01f || containerWidth <= 0f || containerHeight <= 0f) {
            return 0f to 0f
        }
        val (renderedW, renderedH) = computeFitImageSize(
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            containerWidth = containerWidth,
            containerHeight = containerHeight
        )
        val maxX = ((renderedW * scale - containerWidth) * 0.5f).coerceAtLeast(0f)
        val maxY = ((renderedH * scale - containerHeight) * 0.5f).coerceAtLeast(0f)
        return offsetX.coerceIn(-maxX, maxX) to offsetY.coerceIn(-maxY, maxY)
    }

    /**
     * Exact focal-point pinch-to-zoom math for center-origin graphicsLayer transform
     * (`scaleX/Y = scale`, `translationX/Y = offset`). Keeps the image point directly
     * between the user's fingers anchored as scale changes while adding finger pan.
     */
    fun computeFocalPinchTransform(
        oldScale: Float,
        oldOffsetX: Float,
        oldOffsetY: Float,
        zoomChange: Float,
        panChangeX: Float,
        panChangeY: Float,
        centroidX: Float,
        centroidY: Float,
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Float = 0f,
        imageHeight: Float = 0f,
        minScale: Float = 1f,
        maxScale: Float = 6f
    ): Triple<Float, Float, Float> {
        if (oldScale <= 0f || containerWidth <= 0f || containerHeight <= 0f) {
            return Triple(1f, 0f, 0f)
        }
        val safeZoom = if (zoomChange.isFinite() && zoomChange > 0f) zoomChange else 1f
        val newScale = (oldScale * safeZoom).coerceIn(minScale, maxScale)
        if (newScale <= 1.01f) {
            return Triple(1f, 0f, 0f)
        }
        val ratio = newScale / oldScale
        val c0x = if (centroidX.isFinite()) centroidX - containerWidth * 0.5f else 0f
        val c0y = if (centroidY.isFinite()) centroidY - containerHeight * 0.5f else 0f
        val safePanX = if (panChangeX.isFinite()) panChangeX else 0f
        val safePanY = if (panChangeY.isFinite()) panChangeY else 0f

        val rawX = (oldOffsetX - c0x) * ratio + c0x + safePanX
        val rawY = (oldOffsetY - c0y) * ratio + c0y + safePanY
        val (clampedX, clampedY) = clampPanOffset(
            offsetX = rawX,
            offsetY = rawY,
            scale = newScale,
            containerWidth = containerWidth,
            containerHeight = containerHeight,
            imageWidth = imageWidth,
            imageHeight = imageHeight
        )
        return Triple(newScale, clampedX, clampedY)
    }

    /**
     * Exact double-tap focal-point offset targeting `(tapX, tapY)` when zooming in from 1x.
     */
    fun computeDoubleTapTargetOffset(
        tapX: Float,
        tapY: Float,
        targetScale: Float,
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Float = 0f,
        imageHeight: Float = 0f
    ): Pair<Float, Float> {
        if (targetScale <= 1.01f || containerWidth <= 0f || containerHeight <= 0f) {
            return 0f to 0f
        }
        val c0x = tapX - containerWidth * 0.5f
        val c0y = tapY - containerHeight * 0.5f
        return clampPanOffset(
            offsetX = -c0x * (targetScale - 1f),
            offsetY = -c0y * (targetScale - 1f),
            scale = targetScale,
            containerWidth = containerWidth,
            containerHeight = containerHeight,
            imageWidth = imageWidth,
            imageHeight = imageHeight
        )
    }

    fun parseExifDateMillis(exifDateRaw: String?): Long? {
        val cleaned = exifDateRaw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val patterns = listOf(
            "yyyy:MM:dd HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy:MM:dd HH:mm",
            "yyyy-MM-dd'T'HH:mm:ss"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(cleaned)
            }.getOrNull()
            if (parsed != null && parsed.time > 0L) {
                return parsed.time
            }
        }
        return null
    }

    fun formatCapturedTimestampForSummary(timestampMs: Long): String {
        val formatter = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
        return "Captured: ${formatter.format(Date(timestampMs))}"
    }

    fun extractCapturedTimestampMs(exifSummary: String?): Long? {
        val summary = exifSummary ?: return null
        val capturedToken = summary.split("•")
            .map { it.trim() }
            .firstOrNull { it.startsWith("Captured:", ignoreCase = true) }
            ?: return null
        val raw = capturedToken.substringAfter("Captured:", "").trim()
        return parseExifDateMillis(raw)
    }

    fun appendCapturedTimestampIfMissing(exifSummary: String?, timestampMs: Long): String? {
        if (timestampMs <= 0L) return exifSummary
        if (extractCapturedTimestampMs(exifSummary) != null) return exifSummary
        val capturedTag = formatCapturedTimestampForSummary(timestampMs)
        val existing = exifSummary?.trim().orEmpty()
        return if (existing.isBlank()) capturedTag else "$capturedTag • $existing"
    }

    fun formatExifDateDisplay(exifDateRaw: String?): String? {
        val millis = parseExifDateMillis(exifDateRaw) ?: return exifDateRaw?.trim()?.takeIf { it.isNotBlank() }
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))
    }

    fun extractCapturedDateFromSummary(exifSummary: String?): String? {
        val summary = exifSummary ?: return null
        val capturedToken = summary.split("•")
            .map { it.trim() }
            .firstOrNull { it.startsWith("Captured:", ignoreCase = true) }
            ?: return null
        val raw = capturedToken.substringAfter("Captured:", "").trim()
        return formatExifDateDisplay(raw)
    }

    fun extractCapturedDateDisplay(localFile: File?, exifSummary: String?): String? {
        if (localFile != null && localFile.exists() && localFile.length() > 0L) {
            val rawExif = runCatching {
                val exif = ExifInterface(localFile.absolutePath)
                exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            }.getOrNull()
            val formatted = formatExifDateDisplay(rawExif)
            if (!formatted.isNullOrBlank()) {
                return formatted
            }
        }
        return extractCapturedDateFromSummary(exifSummary)
    }

    fun resolveExactResolution(localFile: File?, file: CloudFileEntity): Pair<Int, Int> {
        if (file.mediaWidth > 0 && file.mediaHeight > 0) {
            return file.mediaWidth to file.mediaHeight
        }
        if (file.isImage && localFile != null && localFile.exists() && localFile.length() > 0L) {
            val decoded = runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(localFile.absolutePath, opts)
                val w = opts.outWidth
                val h = opts.outHeight
                if (w > 0 && h > 0) w to h else null
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return 0 to 0
    }

    fun buildStorageLocationLabel(
        file: CloudFileEntity,
        channelTitle: String?,
        channelId: Long,
        folderName: String?
    ): String {
        val channelPart = if (!channelTitle.isNullOrBlank()) {
            "$channelTitle ($channelId)"
        } else {
            "Telegram Channel $channelId"
        }
        val pathPart = file.relativePath?.substringBeforeLast('/', "")
            ?.takeIf { it.isNotBlank() }
            ?: folderName?.takeIf { it.isNotBlank() }
            ?: if (file.isVaultLocked) "Private Vault" else "Cloud Root"
        return "$channelPart • $pathPart • Msg #${file.telegramMessageId}"
    }
}
