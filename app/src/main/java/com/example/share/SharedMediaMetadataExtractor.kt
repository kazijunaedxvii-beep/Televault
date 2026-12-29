package com.example.share

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import com.example.search.ContentIndexer
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

data class ExtractedSharedMetadata(
    val captureTimestampMs: Long? = null,
    val width: Int = 0,
    val height: Int = 0,
    val durationSeconds: Int = 0,
    val exifSummary: String? = null,
    val extractedTextOrSummary: String? = null,
    val tags: String? = null,
    val thumbnailPath: String? = null
)

/**
 * Non-destructive metadata extractor for imported shared files.
 * Reads EXIF, GPS, camera details, video dimensions/duration, audio tags/artwork, and PDF/text info
 * strictly from the already-copied original file without modifying, stripping, or recompressing bytes.
 */
@Singleton
class SharedMediaMetadataExtractor @Inject constructor(
    private val contentIndexer: ContentIndexer
) {
    suspend fun extract(
        file: File,
        detected: DetectedFileType,
        originalFilename: String,
        thumbDir: File,
        internalId: String
    ): ExtractedSharedMetadata {
        return when (detected.category) {
            SharedFileCategory.PHOTO -> extractImageMetadata(file, detected, originalFilename)
            SharedFileCategory.VIDEO -> extractVideoMetadata(file, thumbDir, internalId)
            SharedFileCategory.AUDIO -> extractAudioMetadata(file, thumbDir, internalId)
            SharedFileCategory.DOCUMENT, SharedFileCategory.ARCHIVE, SharedFileCategory.OTHER -> {
                val doc = contentIndexer.extractOnDeviceMetadata(file, detected.mimeType, originalFilename)
                ExtractedSharedMetadata(
                    exifSummary = doc.exifSummary,
                    extractedTextOrSummary = doc.extractedTextOrSummary,
                    tags = doc.visualTags
                )
            }
        }
    }

    private suspend fun extractImageMetadata(
        file: File,
        detected: DetectedFileType,
        originalFilename: String
    ): ExtractedSharedMetadata {
        var width = 0
        var height = 0
        var captureMs: Long? = null
        val summaryParts = mutableListOf<String>()

        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            width = bounds.outWidth.coerceAtLeast(0)
            height = bounds.outHeight.coerceAtLeast(0)
        }

        runCatching {
            val exif = ExifInterface(file.absolutePath)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                orientation == ExifInterface.ORIENTATION_TRANSVERSE
            ) {
                val tmp = width
                width = height
                height = tmp
            }

            val dateRaw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            captureMs = parseExifTimestampMs(dateRaw)

            val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()
            val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()
            val camera = listOfNotNull(make, model).joinToString(" ").trim()
            if (camera.isNotBlank()) summaryParts.add("Camera: $camera")

            val fNum = exif.getAttribute(ExifInterface.TAG_F_NUMBER)
            if (!fNum.isNullOrBlank()) summaryParts.add("f/$fNum")

            val iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
            if (!iso.isNullOrBlank()) summaryParts.add("ISO $iso")

            val exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)
            if (!exposure.isNullOrBlank()) summaryParts.add("${exposure}s")

            if (!dateRaw.isNullOrBlank()) summaryParts.add("Captured: $dateRaw")

            exif.latLong?.let { coords ->
                if (coords.size == 2) {
                    summaryParts.add(String.format(Locale.US, "GPS: %.5f, %.5f", coords[0], coords[1]))
                }
            }
        }

        val doc = contentIndexer.extractOnDeviceMetadata(file, detected.mimeType, originalFilename)
        val mergedSummary = if (summaryParts.isNotEmpty()) summaryParts.joinToString(" • ") else doc.exifSummary
        return ExtractedSharedMetadata(
            captureTimestampMs = captureMs,
            width = width,
            height = height,
            exifSummary = mergedSummary,
            tags = doc.visualTags
        )
    }

    private fun extractVideoMetadata(
        file: File,
        thumbDir: File,
        internalId: String
    ): ExtractedSharedMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) {
                val tmp = w
                w = h
                h = tmp
            }
            val dateRaw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
            val captureMs = parseVideoDateMs(dateRaw)

            val thumbPath = runCatching {
                val rawFrame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.frameAtTime
                if (rawFrame != null) {
                    val frame = if (rot != 0) {
                        val matrix = Matrix().apply { postRotate(rot.toFloat()) }
                        val rotated = Bitmap.createBitmap(rawFrame, 0, 0, rawFrame.width, rawFrame.height, matrix, true)
                        if (rotated !== rawFrame) rawFrame.recycle()
                        rotated
                    } else {
                        rawFrame
                    }
                    saveScaledThumb(frame, File(thumbDir, "${internalId}_vid_thumb.jpg"), 320)
                        .also { frame.recycle() }
                } else null
            }.getOrNull()

            val summary = buildList {
                if (w > 0 && h > 0) add("${w}x${h}")
                if (rot != 0) add("rot:${rot}")
                if (!dateRaw.isNullOrBlank()) add("Captured: $dateRaw")
            }.takeIf { it.isNotEmpty() }?.joinToString(" • ")

            ExtractedSharedMetadata(
                captureTimestampMs = captureMs,
                width = w,
                height = h,
                durationSeconds = (durationMs / 1000L).toInt().coerceAtLeast(0),
                exifSummary = summary,
                thumbnailPath = thumbPath
            )
        } catch (_: Throwable) {
            ExtractedSharedMetadata()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractAudioMetadata(
        file: File,
        thumbDir: File,
        internalId: String
    ): ExtractedSharedMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim()
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()
            val albumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)?.trim()
            val track = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.trim()
            val genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)?.trim()
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L

            val artPath = runCatching {
                val pic = retriever.embeddedPicture
                if (pic != null && pic.isNotEmpty()) {
                    val bmp = BitmapFactory.decodeByteArray(pic, 0, pic.size)
                    if (bmp != null) {
                        saveScaledThumb(bmp, File(thumbDir, "${internalId}_art.jpg"), 480)
                            .also { bmp.recycle() }
                    } else null
                } else null
            }.getOrNull()

            val summaryParts = buildList {
                if (!title.isNullOrBlank()) add("Title: $title")
                if (!artist.isNullOrBlank()) add("Artist: $artist")
                if (!album.isNullOrBlank()) add("Album: $album")
                if (!albumArtist.isNullOrBlank() && albumArtist != artist) add("AlbumArtist: $albumArtist")
                if (!track.isNullOrBlank()) add("Track: $track")
                if (!genre.isNullOrBlank()) add("Genre: $genre")
            }
            val tags = listOfNotNull("audio", artist, album, genre)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")

            ExtractedSharedMetadata(
                durationSeconds = (durationMs / 1000L).toInt().coerceAtLeast(0),
                exifSummary = summaryParts.takeIf { it.isNotEmpty() }?.joinToString(" • "),
                tags = tags.ifBlank { null },
                thumbnailPath = artPath
            )
        } catch (_: Throwable) {
            ExtractedSharedMetadata()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun saveScaledThumb(src: Bitmap, outFile: File, maxDim: Int): String? {
        return runCatching {
            val scale = minOf(1f, maxDim.toFloat() / maxOf(src.width, src.height).coerceAtLeast(1))
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    src,
                    (src.width * scale).toInt().coerceAtLeast(1),
                    (src.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                src
            }
            try {
                FileOutputStream(outFile).use { fos ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                    fos.flush()
                }
            } finally {
                if (scaled !== src) scaled.recycle()
            }
            if (outFile.exists() && outFile.length() > 0L) outFile.absolutePath else null
        }.getOrNull()
    }

    private fun parseExifTimestampMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val fmt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
        return runCatching { fmt.parse(raw.trim())?.time }.getOrNull()?.takeIf { it > 0L }
    }

    private fun parseVideoDateMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val patterns = listOf("yyyyMMdd'T'HHmmss.SSS'Z'", "yyyyMMdd'T'HHmmss'Z'", "yyyy-MM-dd HH:mm:ss")
        for (p in patterns) {
            val fmt = SimpleDateFormat(p, Locale.US).apply {
                if (p.endsWith("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed = runCatching { fmt.parse(raw.trim())?.time }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return null
    }
}
