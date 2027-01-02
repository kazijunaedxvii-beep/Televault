package com.example.takeout

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Restores dates, GPS coordinates, and descriptions strictly onto TeleVault's imported copy
 * (never modifying source ZIPs or folders). ExifInterface writes are restricted strictly to
 * JPEG, PNG, and WebP containers (HEIC/HEIF/RAW/DNG/video safely skip EXIF writes while still
 * updating file modification timestamps).
 */
object TakeoutMetadataWriter {

    val WRITABLE_EXIF_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")

    fun applyMetadata(
        importedCopy: File,
        originalFileName: String,
        sidecar: TakeoutSidecarMetadata?
    ) {
        if (!importedCopy.exists() || !importedCopy.isFile || sidecar == null) return

        val takenMs = sidecar.takenTimestampMs
        if (takenMs != null && takenMs > 0L) {
            runCatching { importedCopy.setLastModified(takenMs) }
        }

        val ext = originalFileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext !in WRITABLE_EXIF_EXTENSIONS) return

        runCatching {
            val exif = ExifInterface(importedCopy.absolutePath)
            var modified = false

            if (takenMs != null && takenMs > 0L) {
                val exifDate = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
                    timeZone = TimeZone.getDefault()
                }.format(Date(takenMs))
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, exifDate)
                exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, exifDate)
                exif.setAttribute(ExifInterface.TAG_DATETIME, exifDate)
                modified = true
            }

            if (sidecar.hasGps && sidecar.latitude != null && sidecar.longitude != null) {
                exif.setLatLong(sidecar.latitude, sidecar.longitude)
                sidecar.altitude?.let { alt ->
                    if (!alt.isNaN() && alt.isFinite()) {
                        exif.setAltitude(alt)
                    }
                }
                modified = true
            }

            val desc = sidecar.description?.trim()
            if (!desc.isNullOrEmpty()) {
                exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, desc.take(512))
                exif.setAttribute(ExifInterface.TAG_USER_COMMENT, desc.take(512))
                modified = true
            }

            if (modified) {
                exif.saveAttributes()
            }
        }
    }

    fun readImageDimensions(file: File, mimeType: String): Pair<Int, Int> {
        if (!mimeType.startsWith("image/")) return 0 to 0
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            opts.outWidth.coerceAtLeast(0) to opts.outHeight.coerceAtLeast(0)
        }.getOrDefault(0 to 0)
    }

    fun readExistingExifTimestampMs(file: File, mimeType: String): Long? {
        if (!mimeType.startsWith("image/")) return null
        return runCatching {
            val exif = ExifInterface(file.absolutePath)
            val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
                ?: return@runCatching null
            val fmt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getDefault()
            }
            fmt.parse(raw)?.time?.takeIf { it > 0L }
        }.getOrNull()
    }

    /**
     * Reads video width, height, and duration (in seconds) using MediaMetadataRetriever.
     */
    fun readVideoMetadata(file: File, mimeType: String): Triple<Int, Int, Int> {
        if (!mimeType.startsWith("video/") || !file.exists()) return Triple(0, 0, 0)
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            Triple(w.coerceAtLeast(0), h.coerceAtLeast(0), (durationMs / 1000L).toInt().coerceAtLeast(0))
        } catch (_: Throwable) {
            Triple(0, 0, 0)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Reads video creation timestamp from MediaMetadataRetriever.METADATA_KEY_DATE.
     */
    fun readVideoTimestampMs(file: File, mimeType: String): Long? {
        if (!mimeType.startsWith("video/") || !file.exists()) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val raw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)?.trim()
                ?: return null
            val formats = listOf("yyyyMMdd'T'HHmmss.SSS'Z'", "yyyyMMdd'T'HHmmss'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd HH:mm:ss")
            for (pattern in formats) {
                val parsed = runCatching {
                    SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }.parse(raw)?.time
                }.getOrNull()
                if (parsed != null && parsed > 0L) return parsed
            }
            null
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
