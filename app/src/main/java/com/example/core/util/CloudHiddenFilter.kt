package com.example.core.util

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.database.PendingUploadEntity
import com.example.database.VirtualFolderEntity
import java.io.File

/**
 * Deterministic filter excluding dot-prefixed hidden files/folders and blank or zero-byte images
 * consistently across backup scanning, upload staging, search, galleries, recent files, and Drive.
 * Never deletes or modifies original files on device.
 */
object CloudHiddenFilter {

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "jpe", "png", "webp", "heic", "heif", "gif", "bmp", "avif", "tif", "tiff",
        "dng", "raw", "arw", "cr2", "nef"
    )

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mov", "mkv", "webm", "3gp", "3gpp", "avi", "wmv", "flv", "ts", "mts",
        "m2ts", "mpg", "mpeg"
    )

    private val DOCUMENT_EXTENSIONS = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf", "epub",
        "md", "markdown", "json", "xml", "log", "odt", "ods", "odp"
    )

    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "wav", "aac", "m4a", "flac", "ogg", "opus", "wma", "amr", "mid", "midi", "ape", "alac", "aiff", "m4b"
    )

    private val ARCHIVE_EXTENSIONS = setOf(
        "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst"
    )

    private val MUSIC_DIR_SEGMENTS = setOf(
        "music", "audio", "songs", "podcasts", "audiobooks", "ringtones", "notifications", "alarms",
        "recordings", "voice recorder", "voicenotes", "call recordings", "musicplayer"
    )

    private val ARTWORK_DIR_SEGMENTS = setOf(
        "albumthumbs", "album_thumbs", "albumart", "album_art", "albumcovers", "album_covers",
        "audio_meta", "audio_art", "audio_cache", "music_art", "music_thumbs", "music_covers",
        "song_art", "track_art", "media_thumbs", "vault_thumbs", ".thumbnails", "thumbnails",
        "coverart", "covers", "artwork"
    )

    private val USER_CAMERA_DIR_SEGMENTS = setOf(
        "dcim", "camera", "screenshots", "pictures"
    )

    private val GENERIC_ARTWORK_BASENAMES = setOf(
        "cover", "folder", "front", "back", "album", "albumart", "albumartsmall", "album_art",
        "artwork", "thumb", "thumbnail", "cd", "disc", "inlay"
    )

    fun isHiddenDotEntry(name: String?, relativePath: String? = null): Boolean {
        val trimmedName = name?.trim().orEmpty()
        if (trimmedName.startsWith(".")) return true
        if (!relativePath.isNullOrBlank()) {
            val segments = relativePath.split('/', '\\', ':')
            if (segments.any { seg -> seg.trim().startsWith(".") }) {
                return true
            }
        }
        return false
    }

    fun isImageMimeOrExtension(mimeType: String?, fileName: String?): Boolean {
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        // Never classify an audio, video, or document file as a photo even if it carries
        // an erroneous image/* MIME type (e.g. from embedded album artwork or doc preview).
        if (ext in AUDIO_EXTENSIONS || ext in VIDEO_EXTENSIONS || ext in DOCUMENT_EXTENSIONS || ext in ARCHIVE_EXTENSIONS) {
            return false
        }
        if (!mimeType.isNullOrBlank()) {
            if (mimeType.startsWith("audio/", ignoreCase = true) ||
                mimeType.startsWith("video/", ignoreCase = true)
            ) {
                return false
            }
            if (mimeType.startsWith("image/", ignoreCase = true)) {
                return true
            }
        }
        return ext in IMAGE_EXTENSIONS
    }

    fun isVideoMimeOrExtension(mimeType: String?, fileName: String?): Boolean {
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (ext in AUDIO_EXTENSIONS || ext in DOCUMENT_EXTENSIONS || ext in IMAGE_EXTENSIONS || ext in ARCHIVE_EXTENSIONS) {
            return false
        }
        if (!mimeType.isNullOrBlank()) {
            if (mimeType.startsWith("audio/", ignoreCase = true) ||
                mimeType.startsWith("image/", ignoreCase = true)
            ) {
                return false
            }
            if (mimeType.startsWith("video/", ignoreCase = true)) {
                return true
            }
        }
        return ext in VIDEO_EXTENSIONS
    }

    fun isAudioMimeOrExtension(mimeType: String?, fileName: String?): Boolean {
        if (!mimeType.isNullOrBlank() && mimeType.startsWith("audio/", ignoreCase = true)) {
            return true
        }
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return ext in AUDIO_EXTENSIONS
    }

    /**
     * Returns true when a file is likely music album artwork, an extracted embedded cover,
     * a video thumbnail cache file, or a document preview rather than a genuine user photo.
     * Preserves genuine user photos in DCIM/Camera/Pictures/Screenshots even if named e.g. `cover.jpg`.
     */
    fun isLikelyMusicArtworkOrPreview(
        fileName: String?,
        relativePath: String? = null,
        bucketName: String? = null
    ): Boolean {
        val rawName = fileName?.trim()?.lowercase().orEmpty()
        val baseName = rawName.substringBeforeLast('.', rawName)
        if (rawName.startsWith("albumart") ||
            rawName.startsWith("album_art") ||
            rawName.startsWith("track_art") ||
            rawName.endsWith("_art.jpg") ||
            rawName.endsWith("_art.png") ||
            rawName.endsWith("_art.webp") ||
            rawName.endsWith("_thumb.jpg") ||
            rawName.endsWith("_thumb.png") ||
            rawName.endsWith("_thumb.webp") ||
            rawName.contains("cover_art") ||
            rawName.contains("album_cover") ||
            rawName.contains("audio_thumb") ||
            rawName.contains("music_thumb") ||
            rawName.contains("embedded_art")
        ) {
            return true
        }

        val normalizedPath = relativePath?.replace('\\', '/')?.lowercase().orEmpty()
        val pathSegments = normalizedPath.split('/', ':').map { it.trim() }.filter { it.isNotEmpty() }
        val normalizedBucket = bucketName?.trim()?.lowercase().orEmpty()

        // Explicit artwork / thumbnail cache folders are never real photo albums
        if (pathSegments.any { it in ARTWORK_DIR_SEGMENTS } || normalizedBucket in ARTWORK_DIR_SEGMENTS) {
            return true
        }
        if (normalizedPath.contains("android/data/") ||
            normalizedPath.contains("android/obb/") ||
            normalizedPath.contains("televault/cache/") ||
            normalizedPath.contains("televault/artwork/")
        ) {
            return true
        }

        val isInUserCameraDir = pathSegments.any { it in USER_CAMERA_DIR_SEGMENTS } ||
            normalizedBucket in USER_CAMERA_DIR_SEGMENTS
        val isInMusicDir = pathSegments.any { it in MUSIC_DIR_SEGMENTS } ||
            normalizedBucket in MUSIC_DIR_SEGMENTS

        // Any cover/folder image inside music/audio directories is album artwork, not a photo
        if (isInMusicDir && !isInUserCameraDir) {
            if (baseName in GENERIC_ARTWORK_BASENAMES || rawName.contains("album") || rawName.contains("cover")) {
                return true
            }
            // Audio folders themselves should not contribute embedded art/previews to Photos
            return true
        }
        // Classic Windows/Android MediaPlayer hidden/system artwork files outside camera folders
        if (!isInUserCameraDir && (baseName == "albumartsmall" || baseName == "albumart" || baseName == "folder")) {
            return true
        }
        return false
    }

    /**
     * Single canonical gate deciding whether a media entry belongs in the Photos section.
     */
    fun isGenuinePhotoCandidate(
        mimeType: String?,
        fileName: String?,
        relativePath: String? = null,
        bucketName: String? = null
    ): Boolean {
        if (isHiddenDotEntry(fileName, relativePath)) return false
        if (isAudioMimeOrExtension(mimeType, fileName)) return false
        if (isVideoMimeOrExtension(mimeType, fileName)) return false
        if (!isImageMimeOrExtension(mimeType, fileName)) return false
        if (isLikelyMusicArtworkOrPreview(fileName, relativePath, bucketName)) return false
        return true
    }

    /**
     * Lightweight magic-byte signature validation confirming actual image file content
     * and rejecting misnamed audio containers (ID3, FLAC, OGG, WAV, ADTS/MP3, M4A).
     */
    fun isValidImageContentHeader(header: ByteArray): Boolean {
        if (header.size < 4) return false
        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF

        // Explicitly reject common audio magic signatures
        if (b0 == 'I'.code && b1 == 'D'.code && b2 == '3'.code) return false // MP3 ID3v2
        if (b0 == 'f'.code && b1 == 'L'.code && b2 == 'a'.code && b3 == 'C'.code) return false // FLAC
        if (b0 == 'O'.code && b1 == 'g'.code && b2 == 'g'.code && b3 == 'S'.code) return false // OGG/Opus
        if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) return false // Raw MP3 / AAC ADTS frame sync

        // JPEG: FF D8 FF
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return true
        // PNG: 89 50 4E 47
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return true
        // GIF: GIF87a / GIF89a
        if (header.size >= 6 &&
            b0 == 'G'.code && b1 == 'I'.code && b2 == 'F'.code &&
            b3 == '8'.code && (header[4].toInt() == '7'.code || header[4].toInt() == '9'.code) &&
            header[5].toInt() == 'a'.code
        ) return true
        // BMP: BM
        if (b0 == 'B'.code && b1 == 'M'.code) return true
        // TIFF (also covers DNG/CR2/NEF/ARW RAW): II* or MM*
        if ((b0 == 'I'.code && b1 == 'I'.code && b2 == 0x2A && b3 == 0x00) ||
            (b0 == 'M'.code && b1 == 'M'.code && b2 == 0x00 && b3 == 0x2A)
        ) return true
        // WebP: RIFF....WEBP (and explicitly reject RIFF....WAVE audio!)
        if (header.size >= 12 &&
            b0 == 'R'.code && b1 == 'I'.code && b2 == 'F'.code && b3 == 'F'.code
        ) {
            val tag = String(header, 8, 4, Charsets.US_ASCII)
            return tag == "WEBP"
        }
        // ISO BMFF (HEIC/HEIF/AVIF): bytes 4..7 == "ftyp", check major brand at 8..11
        if (header.size >= 12 &&
            String(header, 4, 4, Charsets.US_ASCII) == "ftyp"
        ) {
            val brand = String(header, 8, 4, Charsets.US_ASCII).lowercase()
            return brand == "heic" || brand == "heix" || brand == "hevc" || brand == "hevx" ||
                brand == "heim" || brand == "heis" || brand == "hevm" || brand == "hevs" ||
                brand == "mif1" || brand == "msf1" || brand == "avif" || brand == "avis"
        }
        return false
    }

    /**
     * Ensures a private cache/artwork directory contains a `.nomedia` marker so Android's
     * MediaStore never scans extracted album covers or internal thumbnails into Photos.
     */
    fun ensureNoMediaFile(dir: File) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val marker = File(dir, ".nomedia")
            if (!marker.exists()) marker.createNewFile()
        }
    }

    fun isArchiveMimeOrExtension(mimeType: String?, fileName: String?): Boolean {
        if (isImageMimeOrExtension(mimeType, fileName) ||
            isVideoMimeOrExtension(mimeType, fileName) ||
            isAudioMimeOrExtension(mimeType, fileName)
        ) {
            return false
        }
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        // OOXML / EPUB are ZIP containers but must stay categorized as Documents
        if (ext in DOCUMENT_EXTENSIONS) return false
        if (ext in ARCHIVE_EXTENSIONS) return true
        val mime = mimeType?.trim()?.lowercase().orEmpty()
        return mime == "application/zip" ||
            mime == "application/x-zip-compressed" ||
            mime == "application/x-rar-compressed" ||
            mime == "application/vnd.rar" ||
            mime == "application/x-7z-compressed" ||
            mime == "application/x-tar" ||
            mime == "application/gzip" ||
            mime == "application/x-gzip" ||
            mime == "application/x-bzip2" ||
            mime == "application/x-xz"
    }

    fun isDocumentMimeOrExtension(mimeType: String?, fileName: String?): Boolean {
        if (isImageMimeOrExtension(mimeType, fileName) ||
            isVideoMimeOrExtension(mimeType, fileName) ||
            isAudioMimeOrExtension(mimeType, fileName)
        ) {
            return false
        }
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (ext in ARCHIVE_EXTENSIONS) return false
        if (ext in DOCUMENT_EXTENSIONS) return true
        val mime = mimeType?.trim()?.lowercase().orEmpty()
        return mime.startsWith("text/") ||
            mime == "application/pdf" ||
            mime == "application/msword" ||
            mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ||
            mime == "application/vnd.ms-excel" ||
            mime == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" ||
            mime == "application/vnd.ms-powerpoint" ||
            mime == "application/vnd.openxmlformats-officedocument.presentationml.presentation" ||
            mime == "application/vnd.oasis.opendocument.text" ||
            mime == "application/vnd.oasis.opendocument.spreadsheet" ||
            mime == "application/vnd.oasis.opendocument.presentation" ||
            mime == "application/json" ||
            mime == "application/xml" ||
            mime == "application/rtf" ||
            mime == "application/epub+zip"
    }

    fun inferMimeType(mimeType: String?, fileName: String?): String {
        val cleaned = mimeType?.trim().orEmpty()
        if (cleaned.isNotBlank() && !cleaned.equals("application/octet-stream", ignoreCase = true)) {
            return cleaned
        }
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return when (ext) {
            "jpg", "jpeg", "jpe" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "avif" -> "image/avif"
            "tif", "tiff" -> "image/tiff"
            "dng" -> "image/x-adobe-dng"
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "3gp", "3gpp" -> "video/3gpp"
            "avi" -> "video/x-msvideo"
            "mpg", "mpeg" -> "video/mpeg"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "aac" -> "audio/aac"
            "m4a" -> "audio/mp4"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            "opus" -> "audio/opus"
            "wma" -> "audio/x-ms-wma"
            "pdf" -> "application/pdf"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "txt", "log", "md" -> "text/plain"
            "csv" -> "text/csv"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "rtf" -> "application/rtf"
            "epub" -> "application/epub+zip"
            "zip" -> "application/zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "tar" -> "application/x-tar"
            "gz", "tgz" -> "application/gzip"
            "bz2" -> "application/x-bzip2"
            "xz" -> "application/x-xz"
            else -> cleaned.ifBlank { "application/octet-stream" }
        }
    }

    fun isBlankImageMetadata(
        mimeType: String?,
        fileSize: Long,
        fileName: String? = null
    ): Boolean {
        return isImageMimeOrExtension(mimeType, fileName) && fileSize <= 0L
    }

    fun isHiddenOrBlankImage(file: CloudFileEntity): Boolean {
        if (isHiddenDotEntry(file.originalFilename, file.relativePath)) return true
        // Valid synced Telegram cloud messages can initially report size == 0 before file download;
        // never drop cloud media that carries an active message + file handle.
        val hasCloudHandle = file.telegramMessageId > 0L &&
            (file.telegramFileId != null || !file.telegramRemoteFileId.isNullOrBlank())
        if (hasCloudHandle) return false
        return isBlankImageMetadata(file.mimeType, file.fileSize, file.originalFilename)
    }

    fun isHiddenOrBlankPending(item: PendingUploadEntity): Boolean {
        return isHiddenDotEntry(item.originalFilename, item.relativePath) ||
            isBlankImageMetadata(item.mimeType, item.fileSize, item.originalFilename)
    }

    fun isHiddenOrBlankTracked(item: BackupTrackedFileEntity): Boolean {
        return isHiddenDotEntry(item.fileName, item.relativePath) ||
            isBlankImageMetadata(item.mimeType, item.fileSize, item.fileName)
    }

    fun isHiddenFolder(folder: VirtualFolderEntity): Boolean {
        return isHiddenDotEntry(folder.name, null)
    }

    /**
     * Evaluates sampled ARGB pixel values to detect completely blank images:
     * - Empty pixel buffer
     * - 100% transparent image (all pixels have alpha == 0)
     * - Completely uniform blank canvas (every sampled pixel has identical ARGB value)
     */
    fun isBlankBitmapPixels(pixels: IntArray): Boolean {
        if (pixels.isEmpty()) return true
        val first = pixels[0]
        var allTransparent = true
        var allIdentical = true
        for (px in pixels) {
            val alpha = (px ushr 24) and 0xFF
            if (alpha != 0) allTransparent = false
            if (px != first) allIdentical = false
            if (!allTransparent && !allIdentical) return false
        }
        return allTransparent || allIdentical
    }

    /**
     * Validates an image file on disk without loading full-resolution bitmaps into memory.
     * Returns true if the image is 0-byte, un-decodable/corrupt (0x0), or completely blank/empty.
     */
    fun isBlankImageFile(file: File, mimeType: String?, fileName: String?): Boolean {
        if (!isImageMimeOrExtension(mimeType, fileName)) return false
        if (!file.exists() || file.length() <= 0L) return true
        if (mimeType?.contains("raw", ignoreCase = true) == true ||
            mimeType?.contains("dng", ignoreCase = true) == true
        ) {
            return false
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return true
        }

        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        val sampleSize = (maxDim / 24).coerceAtLeast(1)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val sampled = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return true
        return try {
            val w = sampled.width
            val h = sampled.height
            if (w <= 0 || h <= 0) {
                true
            } else {
                val pixels = IntArray(w * h)
                sampled.getPixels(pixels, 0, w, 0, 0, w, h)
                isBlankBitmapPixels(pixels)
            }
        } finally {
            sampled.recycle()
        }
    }

    /**
     * Checks whether a SAF or Media content URI points to a 0-byte or blank/unreadable image
     * without decoding full-res pixel buffers or modifying the original URI.
     */
    fun isBlankImageUri(
        contentResolver: ContentResolver,
        uri: Uri,
        mimeType: String?,
        fileName: String?,
        fileSize: Long
    ): Boolean {
        if (!isImageMimeOrExtension(mimeType, fileName)) return false
        if (fileSize <= 0L) return true
        if (mimeType?.contains("raw", ignoreCase = true) == true ||
            mimeType?.contains("dng", ignoreCase = true) == true
        ) {
            return false
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsOk = runCatching {
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
        }.isSuccess
        if (!boundsOk || bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return true
        }

        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        val sampleSize = (maxDim / 24).coerceAtLeast(1)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val sampled = runCatching {
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        }.getOrNull() ?: return true

        return try {
            val w = sampled.width
            val h = sampled.height
            if (w <= 0 || h <= 0) {
                true
            } else {
                val pixels = IntArray(w * h)
                sampled.getPixels(pixels, 0, w, 0, 0, w, h)
                isBlankBitmapPixels(pixels)
            }
        } finally {
            sampled.recycle()
        }
    }
}
