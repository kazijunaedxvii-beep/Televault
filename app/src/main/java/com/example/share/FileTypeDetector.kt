package com.example.share

import com.example.core.util.CloudHiddenFilter

enum class SharedFileCategory {
    PHOTO,
    VIDEO,
    AUDIO,
    DOCUMENT,
    ARCHIVE,
    OTHER
}

data class DetectedFileType(
    val category: SharedFileCategory,
    val mimeType: String,
    val suggestedExtension: String?
)

/**
 * Classifies incoming shared files accurately using magic-byte header signatures first,
 * then declared MIME type, then filename extension fallback so extensionless or misnamed
 * files from external apps route into the exact right TeleVault category.
 */
object FileTypeDetector {

    fun detect(
        header: ByteArray,
        declaredMime: String?,
        fileName: String?
    ): DetectedFileType {
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        detectByMagicBytes(header, ext)?.let { return it }

        val inferredMime = CloudHiddenFilter.inferMimeType(declaredMime, fileName).lowercase()

        return when {
            CloudHiddenFilter.isAudioMimeOrExtension(inferredMime, fileName) -> DetectedFileType(
                category = SharedFileCategory.AUDIO,
                mimeType = if (inferredMime.startsWith("audio/")) inferredMime else "audio/mpeg",
                suggestedExtension = ext.ifBlank { extensionForMime(inferredMime) ?: "mp3" }
            )
            CloudHiddenFilter.isVideoMimeOrExtension(inferredMime, fileName) -> DetectedFileType(
                category = SharedFileCategory.VIDEO,
                mimeType = if (inferredMime.startsWith("video/")) inferredMime else "video/mp4",
                suggestedExtension = ext.ifBlank { extensionForMime(inferredMime) ?: "mp4" }
            )
            CloudHiddenFilter.isImageMimeOrExtension(inferredMime, fileName) -> DetectedFileType(
                category = SharedFileCategory.PHOTO,
                mimeType = if (inferredMime.startsWith("image/")) inferredMime else "image/jpeg",
                suggestedExtension = ext.ifBlank { extensionForMime(inferredMime) ?: "jpg" }
            )
            CloudHiddenFilter.isDocumentMimeOrExtension(inferredMime, fileName) -> DetectedFileType(
                category = SharedFileCategory.DOCUMENT,
                mimeType = inferredMime,
                suggestedExtension = ext.ifBlank { extensionForMime(inferredMime) }
            )
            CloudHiddenFilter.isArchiveMimeOrExtension(inferredMime, fileName) -> DetectedFileType(
                category = SharedFileCategory.ARCHIVE,
                mimeType = inferredMime.ifBlank { "application/zip" },
                suggestedExtension = ext.ifBlank { extensionForMime(inferredMime) ?: "zip" }
            )
            inferredMime.startsWith("text/") || ext in setOf("txt", "md", "csv", "log", "json", "xml", "rtf") -> DetectedFileType(
                category = SharedFileCategory.DOCUMENT,
                mimeType = if (inferredMime.startsWith("text/")) inferredMime else "text/plain",
                suggestedExtension = ext.ifBlank { "txt" }
            )
            else -> DetectedFileType(
                category = SharedFileCategory.OTHER,
                mimeType = inferredMime.ifBlank { "application/octet-stream" },
                suggestedExtension = ext.ifBlank { extensionForMime(inferredMime) }
            )
        }
    }

    internal fun detectByMagicBytes(header: ByteArray, fileExtension: String = ""): DetectedFileType? {
        if (header.size < 3) return null
        fun b(i: Int): Int = header[i].toInt() and 0xFF
        fun ascii(offset: Int, len: Int): String {
            if (header.size < offset + len) return ""
            return String(header, offset, len, Charsets.US_ASCII)
        }

        // JPEG: FF D8 FF
        if (b(0) == 0xFF && b(1) == 0xD8 && b(2) == 0xFF) {
            return DetectedFileType(SharedFileCategory.PHOTO, "image/jpeg", "jpg")
        }
        // PNG: 89 50 4E 47
        if (header.size >= 4 && b(0) == 0x89 && b(1) == 0x50 && b(2) == 0x4E && b(3) == 0x47) {
            return DetectedFileType(SharedFileCategory.PHOTO, "image/png", "png")
        }
        // GIF87a / GIF89a
        if (header.size >= 6 && ascii(0, 4) == "GIF8" && (header[4].toInt() == '7'.code || header[4].toInt() == '9'.code) && header[5].toInt() == 'a'.code) {
            return DetectedFileType(SharedFileCategory.PHOTO, "image/gif", "gif")
        }
        // BMP: BM
        if (b(0) == 'B'.code && b(1) == 'M'.code) {
            return DetectedFileType(SharedFileCategory.PHOTO, "image/bmp", "bmp")
        }
        // TIFF / DNG
        if (header.size >= 4 &&
            ((b(0) == 'I'.code && b(1) == 'I'.code && b(2) == 0x2A && b(3) == 0x00) ||
                (b(0) == 'M'.code && b(1) == 'M'.code && b(2) == 0x00 && b(3) == 0x2A))
        ) {
            return DetectedFileType(SharedFileCategory.PHOTO, "image/tiff", "tiff")
        }
        // RIFF containers: WebP (photo), WAVE (audio), AVI (video)
        if (header.size >= 12 && ascii(0, 4) == "RIFF") {
            return when (ascii(8, 4)) {
                "WEBP" -> DetectedFileType(SharedFileCategory.PHOTO, "image/webp", "webp")
                "WAVE" -> DetectedFileType(SharedFileCategory.AUDIO, "audio/wav", "wav")
                "AVI " -> DetectedFileType(SharedFileCategory.VIDEO, "video/x-msvideo", "avi")
                else -> null
            }
        }
        // ISO BMFF (ftyp): HEIC/HEIF/AVIF vs M4A audio vs MP4/MOV/3GP video
        if (header.size >= 12 && ascii(4, 4) == "ftyp") {
            val brand = ascii(8, 4).lowercase()
            return when {
                brand in setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs", "mif1", "msf1") ->
                    DetectedFileType(SharedFileCategory.PHOTO, "image/heic", "heic")
                brand in setOf("avif", "avis") ->
                    DetectedFileType(SharedFileCategory.PHOTO, "image/avif", "avif")
                brand in setOf("m4a ", "m4b ", "m4p ") ->
                    DetectedFileType(SharedFileCategory.AUDIO, "audio/mp4", "m4a")
                brand == "qt  " ->
                    DetectedFileType(SharedFileCategory.VIDEO, "video/quicktime", "mov")
                brand.startsWith("3g") ->
                    DetectedFileType(SharedFileCategory.VIDEO, "video/3gpp", "3gp")
                else ->
                    DetectedFileType(SharedFileCategory.VIDEO, "video/mp4", "mp4")
            }
        }
        // Matroska / WebM: 1A 45 DF A3
        if (header.size >= 4 && b(0) == 0x1A && b(1) == 0x45 && b(2) == 0xDF && b(3) == 0xA3) {
            val headerStr = String(header, 0, minOf(header.size, 64), Charsets.ISO_8859_1).lowercase()
            return if (headerStr.contains("webm")) {
                DetectedFileType(SharedFileCategory.VIDEO, "video/webm", "webm")
            } else {
                DetectedFileType(SharedFileCategory.VIDEO, "video/x-matroska", "mkv")
            }
        }
        // FLV
        if (header.size >= 4 && ascii(0, 3) == "FLV" && b(3) == 0x01) {
            return DetectedFileType(SharedFileCategory.VIDEO, "video/x-flv", "flv")
        }
        // MP3 ID3v2
        if (ascii(0, 3) == "ID3") {
            return DetectedFileType(SharedFileCategory.AUDIO, "audio/mpeg", "mp3")
        }
        // FLAC
        if (header.size >= 4 && ascii(0, 4) == "fLaC") {
            return DetectedFileType(SharedFileCategory.AUDIO, "audio/flac", "flac")
        }
        // OGG / Opus
        if (header.size >= 4 && ascii(0, 4) == "OggS") {
            val headerStr = String(header, 0, minOf(header.size, 64), Charsets.ISO_8859_1)
            return if (headerStr.contains("OpusHead")) {
                DetectedFileType(SharedFileCategory.AUDIO, "audio/opus", "opus")
            } else {
                DetectedFileType(SharedFileCategory.AUDIO, "audio/ogg", "ogg")
            }
        }
        // Raw MP3 / AAC ADTS frame sync
        if (b(0) == 0xFF && (b(1) and 0xE0) == 0xE0) {
            val layer = (b(1) shr 1) and 0x03
            return if (layer == 0) {
                DetectedFileType(SharedFileCategory.AUDIO, "audio/aac", "aac")
            } else {
                DetectedFileType(SharedFileCategory.AUDIO, "audio/mpeg", "mp3")
            }
        }
        // PDF: %PDF-
        if (header.size >= 5 && ascii(0, 5) == "%PDF-") {
            return DetectedFileType(SharedFileCategory.DOCUMENT, "application/pdf", "pdf")
        }
        // RTF: {\rtf
        if (header.size >= 5 && ascii(0, 5) == "{\\rtf") {
            return DetectedFileType(SharedFileCategory.DOCUMENT, "application/rtf", "rtf")
        }
        // Legacy OLE2 Office (DOC/XLS/PPT)
        if (header.size >= 8 &&
            b(0) == 0xD0 && b(1) == 0xCF && b(2) == 0x11 && b(3) == 0xE0 &&
            b(4) == 0xA1 && b(5) == 0xB1 && b(6) == 0x1A && b(7) == 0xE1
        ) {
            return when (fileExtension.lowercase()) {
                "xls" -> DetectedFileType(SharedFileCategory.DOCUMENT, "application/vnd.ms-excel", "xls")
                "ppt" -> DetectedFileType(SharedFileCategory.DOCUMENT, "application/vnd.ms-powerpoint", "ppt")
                else -> DetectedFileType(SharedFileCategory.DOCUMENT, "application/msword", "doc")
            }
        }
        // ZIP container: distinguish OOXML / EPUB documents from general ZIP archives
        if (header.size >= 4 && b(0) == 0x50 && b(1) == 0x4B && (b(2) == 0x03 || b(2) == 0x05 || b(2) == 0x07)) {
            return when (fileExtension.lowercase()) {
                "docx" -> DetectedFileType(
                    SharedFileCategory.DOCUMENT,
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "docx"
                )
                "xlsx" -> DetectedFileType(
                    SharedFileCategory.DOCUMENT,
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "xlsx"
                )
                "pptx" -> DetectedFileType(
                    SharedFileCategory.DOCUMENT,
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    "pptx"
                )
                "epub" -> DetectedFileType(
                    SharedFileCategory.DOCUMENT,
                    "application/epub+zip",
                    "epub"
                )
                else -> DetectedFileType(SharedFileCategory.ARCHIVE, "application/zip", "zip")
            }
        }
        // RAR (v4 & v5): 52 61 72 21 1A 07
        if (header.size >= 6 &&
            b(0) == 0x52 && b(1) == 0x61 && b(2) == 0x72 && b(3) == 0x21 && b(4) == 0x1A && b(5) == 0x07
        ) {
            return DetectedFileType(SharedFileCategory.ARCHIVE, "application/vnd.rar", "rar")
        }
        // 7-Zip: 37 7A BC AF 27 1C
        if (header.size >= 6 &&
            b(0) == 0x37 && b(1) == 0x7A && b(2) == 0xBC && b(3) == 0xAF && b(4) == 0x27 && b(5) == 0x1C
        ) {
            return DetectedFileType(SharedFileCategory.ARCHIVE, "application/x-7z-compressed", "7z")
        }
        // GZIP: 1F 8B
        if (header.size >= 3 && b(0) == 0x1F && b(1) == 0x8B) {
            return DetectedFileType(SharedFileCategory.ARCHIVE, "application/gzip", if (fileExtension == "tgz") "tgz" else "gz")
        }
        // BZIP2: BZh
        if (header.size >= 3 && ascii(0, 3) == "BZh") {
            return DetectedFileType(SharedFileCategory.ARCHIVE, "application/x-bzip2", "bz2")
        }
        // XZ: FD 37 7A 58 5A 00
        if (header.size >= 6 &&
            b(0) == 0xFD && b(1) == 0x37 && b(2) == 0x7A && b(3) == 0x58 && b(4) == 0x5A && b(5) == 0x00
        ) {
            return DetectedFileType(SharedFileCategory.ARCHIVE, "application/x-xz", "xz")
        }
        // POSIX TAR: "ustar" at offset 257 (only if caller read >=262 bytes)
        if (header.size >= 262 && ascii(257, 5) == "ustar") {
            return DetectedFileType(SharedFileCategory.ARCHIVE, "application/x-tar", "tar")
        }
        return null
    }

    private fun extensionForMime(mime: String): String? = when (mime.lowercase()) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        "image/gif" -> "gif"
        "image/bmp" -> "bmp"
        "image/avif" -> "avif"
        "video/mp4" -> "mp4"
        "video/quicktime" -> "mov"
        "video/x-matroska" -> "mkv"
        "video/webm" -> "webm"
        "video/3gpp" -> "3gp"
        "video/x-msvideo" -> "avi"
        "audio/mpeg" -> "mp3"
        "audio/mp4" -> "m4a"
        "audio/flac" -> "flac"
        "audio/wav" -> "wav"
        "audio/ogg" -> "ogg"
        "audio/opus" -> "opus"
        "audio/aac" -> "aac"
        "application/pdf" -> "pdf"
        "application/msword" -> "doc"
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
        "application/vnd.ms-excel" -> "xls"
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
        "application/vnd.ms-powerpoint" -> "ppt"
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
        "application/rtf", "text/rtf" -> "rtf"
        "text/plain" -> "txt"
        "text/csv" -> "csv"
        "application/zip", "application/x-zip-compressed" -> "zip"
        "application/vnd.rar", "application/x-rar-compressed" -> "rar"
        "application/x-7z-compressed" -> "7z"
        "application/x-tar" -> "tar"
        "application/gzip", "application/x-gzip" -> "gz"
        "application/x-bzip2" -> "bz2"
        "application/x-xz" -> "xz"
        else -> null
    }
}
