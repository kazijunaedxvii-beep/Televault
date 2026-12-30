package com.example.cast

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale

sealed interface ByteRangeRequest {
    data object Full : ByteRangeRequest
    data class Partial(val start: Long, val endInclusive: Long) : ByteRangeRequest
    data object Unsatisfiable : ByteRangeRequest
}

data class CastCompatibilityReport(
    val isSupported: Boolean,
    val needsHeicConversion: Boolean,
    val effectiveMimeType: String,
    val warningMessage: String? = null
)

/**
 * Pure helpers for Chromecast Default Media Receiver compatibility, HEIC -> JPEG conversion,
 * HTTP Range header parsing, session token security, and local LAN IPv4 discovery.
 */
object CastMediaCompatibility {

    private val HEIC_EXTENSIONS = setOf("heic", "heif")
    private val SUPPORTED_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")
    private val SUPPORTED_VIDEO_EXTENSIONS = setOf("mp4", "m4v", "webm")
    private val SUPPORTED_AUDIO_EXTENSIONS = setOf("mp3", "m4a", "wav", "flac", "aac", "ogg", "opus")
    private val UNSUPPORTED_OR_LIMITED_VIDEO_EXTENSIONS = setOf(
        "avi", "wmv", "flv", "mkv", "mov", "3gp", "vob", "mts", "m2ts", "rmvb", "asf", "divx"
    )

    private val secureRandom = SecureRandom()

    fun generateSessionToken(): String {
        val bytes = ByteArray(24)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun isValidToken(expected: String, provided: String): Boolean {
        if (expected.isBlank() || provided.isBlank()) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8)
        )
    }

    fun buildMediaUrl(hostIp: String, port: Int, token: String, mediaId: String): String {
        val safeId = mediaId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return "http://$hostIp:$port/media/$token/$safeId"
    }

    /**
     * Parses a single HTTP/1.1 `Range` header (`bytes=start-end`, `bytes=start-`, or `bytes=-suffix`).
     */
    fun parseByteRangeHeader(rangeHeader: String?, contentLength: Long): ByteRangeRequest {
        if (rangeHeader.isNullOrBlank()) return ByteRangeRequest.Full
        if (contentLength <= 0L) return ByteRangeRequest.Unsatisfiable
        val trimmed = rangeHeader.trim()
        if (!trimmed.startsWith("bytes=", ignoreCase = true)) return ByteRangeRequest.Full
        val spec = trimmed.substring(6).trim()
        // Reject multi-range requests cleanly as full/first-range or unsatisfiable
        if (spec.isEmpty() || spec.contains(',')) return ByteRangeRequest.Full
        val dashIdx = spec.indexOf('-')
        if (dashIdx < 0) return ByteRangeRequest.Unsatisfiable

        val startStr = spec.substring(0, dashIdx).trim()
        val endStr = spec.substring(dashIdx + 1).trim()
        return try {
            if (startStr.isEmpty()) {
                // Suffix range: last N bytes
                val suffix = endStr.toLong()
                if (suffix <= 0L) return ByteRangeRequest.Unsatisfiable
                val start = (contentLength - suffix).coerceAtLeast(0L)
                ByteRangeRequest.Partial(start, contentLength - 1L)
            } else {
                val start = startStr.toLong()
                if (start < 0L || start >= contentLength) return ByteRangeRequest.Unsatisfiable
                val end = if (endStr.isEmpty()) {
                    contentLength - 1L
                } else {
                    val parsedEnd = endStr.toLong()
                    if (parsedEnd < start) return ByteRangeRequest.Unsatisfiable
                    parsedEnd.coerceAtMost(contentLength - 1L)
                }
                ByteRangeRequest.Partial(start, end)
            }
        } catch (_: NumberFormatException) {
            ByteRangeRequest.Unsatisfiable
        }
    }

    fun assessCompatibility(fileName: String, mimeType: String): CastCompatibilityReport {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mimeLower = mimeType.lowercase(Locale.ROOT)

        if (ext in HEIC_EXTENSIONS || mimeLower == "image/heic" || mimeLower == "image/heif") {
            return CastCompatibilityReport(
                isSupported = true,
                needsHeicConversion = true,
                effectiveMimeType = "image/jpeg",
                warningMessage = "HEIC/HEIF photo will be converted to JPEG automatically for your TV."
            )
        }

        if (ext in SUPPORTED_IMAGE_EXTENSIONS || (mimeLower.startsWith("image/") && ext !in HEIC_EXTENSIONS)) {
            val resolvedMime = when (ext) {
                "png" -> "image/png"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "bmp" -> "image/bmp"
                else -> "image/jpeg"
            }
            return CastCompatibilityReport(
                isSupported = true,
                needsHeicConversion = false,
                effectiveMimeType = resolvedMime
            )
        }

        if (ext in SUPPORTED_VIDEO_EXTENSIONS || mimeLower == "video/mp4" || mimeLower == "video/webm") {
            val resolvedMime = if (ext == "webm" || mimeLower == "video/webm") "video/webm" else "video/mp4"
            return CastCompatibilityReport(
                isSupported = true,
                needsHeicConversion = false,
                effectiveMimeType = resolvedMime
            )
        }

        if (ext in UNSUPPORTED_OR_LIMITED_VIDEO_EXTENSIONS || mimeLower.startsWith("video/")) {
            val label = ext.uppercase(Locale.ROOT).ifBlank { "This" }
            val isLikelyUnsupported = ext !in setOf("mov", "mkv")
            return CastCompatibilityReport(
                isSupported = !isLikelyUnsupported,
                needsHeicConversion = false,
                effectiveMimeType = mimeLower.ifBlank { "video/mp4" },
                warningMessage = if (ext == "mkv" || ext == "mov") {
                    "$label videos may not play on Chromecast's Default Receiver if they use HEVC/H.265, ProRes, or DTS audio. If playback fails, play on phone or convert to MP4 (H.264/AAC)."
                } else {
                    "$label video format is not supported by Chromecast's Default Receiver. Play on phone or convert to MP4 (H.264/AAC)."
                }
            )
        }

        if (ext in SUPPORTED_AUDIO_EXTENSIONS || mimeLower.startsWith("audio/")) {
            return CastCompatibilityReport(
                isSupported = true,
                needsHeicConversion = false,
                effectiveMimeType = mimeLower.ifBlank { "audio/mpeg" }
            )
        }

        return CastCompatibilityReport(
            isSupported = false,
            needsHeicConversion = false,
            effectiveMimeType = mimeLower.ifBlank { "application/octet-stream" },
            warningMessage = "This file type cannot be cast to Chromecast's Default Receiver."
        )
    }

    /**
     * Converts a HEIC/HEIF image into a TV-friendly JPEG (max 2560px) inside app cache.
     */
    fun convertHeicToJpeg(
        sourceFile: File,
        targetFile: File,
        maxDimensionPx: Int = 2560,
        jpegQuality: Int = 88
    ): Boolean {
        if (!sourceFile.exists() || !sourceFile.isFile || sourceFile.length() <= 0L) return false
        targetFile.parentFile?.mkdirs()
        return runCatching {
            val bitmap: Bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(sourceFile)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val maxSide = maxOf(w, h)
                    if (maxSide > maxDimensionPx) {
                        val scale = maxDimensionPx.toFloat() / maxSide.toFloat()
                        decoder.setTargetSize(
                            (w * scale).toInt().coerceAtLeast(1),
                            (h * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
                var sample = 1
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                while ((maxSide / sample) > maxDimensionPx * 1.5f) sample *= 2
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample.coerceAtLeast(1)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val raw = BitmapFactory.decodeFile(sourceFile.absolutePath, opts)
                    ?: return@runCatching false
                rotateIfNeeded(raw, sourceFile)
            }
            try {
                FileOutputStream(targetFile).use { out ->
                    val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(50, 98), out)
                    out.flush()
                    ok
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }.getOrDefault(false)
    }

    private fun rotateIfNeeded(bitmap: Bitmap, sourceFile: File): Bitmap {
        val orientation = runCatching {
            ExifInterface(sourceFile.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return bitmap
        val matrix = android.graphics.Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap && !bitmap.isRecycled) bitmap.recycle()
        return rotated
    }

    /**
     * Finds the device's active non-loopback LAN IPv4 address (preferring Wi-Fi `wlan*` interfaces).
     */
    fun findLocalLanIpv4Address(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
            var fallback: String? = null
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase(Locale.ROOT)
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("eth")) {
                            return@runCatching ip
                        }
                        if (fallback == null) fallback = ip
                    }
                }
            }
            fallback
        }.getOrNull()
    }
}
