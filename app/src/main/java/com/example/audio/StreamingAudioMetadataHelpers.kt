package com.example.audio

import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Provenance of resolved audio metadata in strict priority order:
 * 1. [EMBEDDED_TAG] - Parsed from container headers or Media3 stream metadata.
 * 2. [TELEGRAM_EXPLICIT] - Explicit Telegram `MessageAudio` fields (`title`, `performer`).
 * 3. [FILENAME_FALLBACK] - Cleaned filename last resort.
 */
enum class AudioMetadataSource {
    EMBEDDED_TAG,
    TELEGRAM_EXPLICIT,
    FILENAME_FALLBACK
}

data class ResolvedBitrate(
    val kbps: Int,
    val isEstimated: Boolean
) {
    val isValid: Boolean get() = kbps > 0
}

data class ResolvedTrackMetadata(
    val title: String,
    val artist: String?,
    val albumArtist: String?,
    val album: String?,
    val titleSource: AudioMetadataSource,
    val artistSource: AudioMetadataSource?
)

/**
 * Enforces strict metadata priority without ever swapping title and artist or
 * emitting ugly "Unknown" clutter when tags are missing.
 */
object AudioMetadataPriorityResolver {

    /**
     * Resolves canonical title and artist:
     * a) Embedded audio tags (FLAC VORBIS_COMMENT, ID3v2 TIT2/TPE1, MP4 atoms, Media3 metadata)
     * b) Telegram explicit audio fields (`title` -> song title, `performer` -> artist; never swapped)
     * c) Filename fallback (extension stripped cleanly; only splits `"Artist - Title"` when unambiguous)
     */
    fun resolve(
        embeddedTitle: String? = null,
        embeddedArtist: String? = null,
        embeddedAlbumArtist: String? = null,
        embeddedAlbum: String? = null,
        telegramTitle: String? = null,
        telegramPerformer: String? = null,
        filename: String? = null
    ): ResolvedTrackMetadata {
        val cleanEmbeddedTitle = sanitizeTag(embeddedTitle)
        val cleanEmbeddedArtist = sanitizeTag(embeddedArtist)
        val cleanEmbeddedAlbumArtist = sanitizeTag(embeddedAlbumArtist)
        val cleanEmbeddedAlbum = sanitizeTag(embeddedAlbum)

        val cleanTelegramTitle = sanitizeTag(telegramTitle)
        val cleanTelegramPerformer = sanitizeTag(telegramPerformer)

        val (fnArtist, fnTitle) = parseUnambiguousFilename(filename)

        val (resolvedTitle, titleSource) = when {
            cleanEmbeddedTitle != null -> cleanEmbeddedTitle to AudioMetadataSource.EMBEDDED_TAG
            cleanTelegramTitle != null -> cleanTelegramTitle to AudioMetadataSource.TELEGRAM_EXPLICIT
            fnTitle != null -> fnTitle to AudioMetadataSource.FILENAME_FALLBACK
            else -> AudioMetadataNormalizer.DEFAULT_TRACK_TITLE to AudioMetadataSource.FILENAME_FALLBACK
        }

        val (resolvedArtist, artistSource) = when {
            cleanEmbeddedArtist != null -> cleanEmbeddedArtist to AudioMetadataSource.EMBEDDED_TAG
            cleanEmbeddedAlbumArtist != null -> cleanEmbeddedAlbumArtist to AudioMetadataSource.EMBEDDED_TAG
            cleanTelegramPerformer != null -> cleanTelegramPerformer to AudioMetadataSource.TELEGRAM_EXPLICIT
            fnArtist != null && titleSource == AudioMetadataSource.FILENAME_FALLBACK ->
                fnArtist to AudioMetadataSource.FILENAME_FALLBACK
            else -> null to null
        }

        return ResolvedTrackMetadata(
            title = resolvedTitle,
            artist = resolvedArtist,
            albumArtist = cleanEmbeddedAlbumArtist,
            album = cleanEmbeddedAlbum,
            titleSource = titleSource,
            artistSource = artistSource
        )
    }

    /**
     * Cleans a filename for fallback display. Splits `"Artist - Title"` strictly when:
     * - A single unambiguous spaced dash separator (`" - "`, `" – "`, or `" — "`) exists,
     * - Both left (artist) and right (title) parts are non-blank and non-technical.
     *
     * Never swaps left and right: left is always artist, right is always title.
     * If ambiguous (e.g. multiple separators) or lacking a separator, returns `null to cleanedBase`.
     */
    fun parseUnambiguousFilename(filename: String?): Pair<String?, String?> {
        val rawFile = filename?.replace("\uFEFF", "")?.trim().orEmpty()
        if (rawFile.isBlank()) return null to null
        val rawBase = rawFile.substringAfterLast('/').substringAfterLast('\\')
        if (AudioMetadataNormalizer.isInternalOrTechnicalCode(rawBase)) return null to null

        val cleaned = AudioMetadataNormalizer.cleanFilenameBase(rawBase)
        if (cleaned.isBlank() || AudioMetadataNormalizer.isInternalOrTechnicalCode(cleaned)) {
            return null to null
        }

        val separator = findSingleUnambiguousSeparator(cleaned) ?: return null to cleaned
        val idx = cleaned.indexOf(separator)
        val left = cleaned.substring(0, idx).trim()
        val right = cleaned.substring(idx + separator.length).trim()
        if (left.isBlank() || right.isBlank()) return null to cleaned
        if (AudioMetadataNormalizer.isInternalOrTechnicalCode(left) ||
            AudioMetadataNormalizer.isInternalOrTechnicalCode(right)
        ) {
            return null to cleaned
        }
        return left to right
    }

    private fun findSingleUnambiguousSeparator(text: String): String? {
        val candidates = arrayOf(" - ", " – ", " — ")
        var totalOccurrences = 0
        var matched: String? = null
        for (sep in candidates) {
            var searchFrom = 0
            while (true) {
                val found = text.indexOf(sep, searchFrom)
                if (found < 0) break
                totalOccurrences++
                matched = sep
                searchFrom = found + sep.length
                if (totalOccurrences > 1) return null
            }
        }
        return if (totalOccurrences == 1) matched else null
    }

    private fun sanitizeTag(raw: String?): String? {
        val cleaned = raw?.replace("\uFEFF", "")?.replace(MULTI_SPACE_REGEX, " ")?.trim()
            ?: return null
        if (cleaned.isBlank()) return null
        if (AudioMetadataNormalizer.isInternalOrTechnicalCode(cleaned)) return null
        if (cleaned.equals(AudioMetadataNormalizer.DEFAULT_TRACK_TITLE, ignoreCase = true)) return null
        return cleaned
    }

    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")
}

/**
 * Computes accurate bitrate (kbps) in strict priority order:
 * 1. Local/container header exact bitrate
 * 2. Media3 `Format.bitrate` / `Format.averageBitrate`
 * 3. Safe fallback estimate: `(fileSizeBytes - embeddedArtworkBytes) * 8 / (durationSeconds * 1000)`
 */
object AudioBitrateEstimator {

    const val MIN_VALID_KBPS = 8
    const val MAX_VALID_KBPS = 12_000
    private const val MEDIA3_NO_VALUE = -1

    fun resolveBitrate(
        headerBitrateKbps: Int = 0,
        media3BitrateBps: Int = MEDIA3_NO_VALUE,
        media3AverageBitrateBps: Int = MEDIA3_NO_VALUE,
        fileSizeBytes: Long? = null,
        embeddedArtworkBytes: Long = 0L,
        durationMs: Long = 0L
    ): ResolvedBitrate? {
        if (headerBitrateKbps in MIN_VALID_KBPS..MAX_VALID_KBPS) {
            return ResolvedBitrate(headerBitrateKbps, isEstimated = false)
        }
        val media3Bps = when {
            media3BitrateBps > 0 && media3BitrateBps != MEDIA3_NO_VALUE -> media3BitrateBps
            media3AverageBitrateBps > 0 && media3AverageBitrateBps != MEDIA3_NO_VALUE -> media3AverageBitrateBps
            else -> 0
        }
        if (media3Bps > 0) {
            val kbps = (media3Bps / 1000.0).roundToInt()
            if (kbps in MIN_VALID_KBPS..MAX_VALID_KBPS) {
                return ResolvedBitrate(kbps, isEstimated = false)
            }
        }
        val estimated = estimateKbps(
            fileSizeBytes = fileSizeBytes,
            embeddedArtworkBytes = embeddedArtworkBytes,
            durationMs = durationMs
        )
        return estimated?.let { ResolvedBitrate(it, isEstimated = true) }
    }

    fun estimateKbps(
        fileSizeBytes: Long?,
        embeddedArtworkBytes: Long = 0L,
        durationMs: Long
    ): Int? {
        if (fileSizeBytes == null || fileSizeBytes <= 0L) return null
        if (durationMs <= 0L) return null
        val safeArtBytes = embeddedArtworkBytes.coerceAtLeast(0L)
        val audioBytes = fileSizeBytes - safeArtBytes
        if (audioBytes <= 0L) return null
        val durationSeconds = durationMs.toDouble() / 1000.0
        if (durationSeconds <= 0.0 || !durationSeconds.isFinite()) return null
        val kbpsDouble = (audioBytes.toDouble() * 8.0) / (durationSeconds * 1000.0)
        if (!kbpsDouble.isFinite() || kbpsDouble <= 0.0) return null
        val kbps = kbpsDouble.roundToInt()
        return kbps.takeIf { it in MIN_VALID_KBPS..MAX_VALID_KBPS }
    }

    fun formatKbps(bitrateKbps: Int, isEstimated: Boolean = false): String {
        val prefix = if (isEstimated) "~" else ""
        return "$prefix$bitrateKbps kbps"
    }
}

/**
 * Pure container header sizing utilities for bounded streaming metadata/artwork reads.
 * Dynamically inspects FLAC block lengths, ID3v2 synchsafe sizes, and MP4 atom lengths
 * so covers >64 KB are not truncated while strictly capping network bytes read.
 */
object StreamingHeaderProbe {

    const val INITIAL_PROBE_BYTES = 64 * 1024
    const val DEFAULT_MAX_HEADER_BYTES = 6 * 1024 * 1024
    const val HARD_MAX_HEADER_BYTES = 8 * 1024 * 1024

    /**
     * Decodes a 24-bit big-endian FLAC metadata block payload length (bytes 1..3 of block header).
     */
    fun decodeFlacBlockLength(blockHeader: ByteArray, offset: Int = 0): Int {
        if (offset < 0 || offset + 4 > blockHeader.size) return -1
        return ((blockHeader[offset + 1].toInt() and 0xFF) shl 16) or
            ((blockHeader[offset + 2].toInt() and 0xFF) shl 8) or
            (blockHeader[offset + 3].toInt() and 0xFF)
    }

    /**
     * Decodes an ID3v2 28-bit synchsafe integer (4 bytes with MSB cleared).
     */
    fun decodeId3v2SynchsafeSize(header: ByteArray, offset: Int = 6): Int {
        if (offset < 0 || offset + 4 > header.size) return -1
        val b0 = header[offset].toInt()
        val b1 = header[offset + 1].toInt()
        val b2 = header[offset + 2].toInt()
        val b3 = header[offset + 3].toInt()
        // Reject invalid synchsafe bytes where MSB is set.
        if ((b0 and 0x80) != 0 || (b1 and 0x80) != 0 || (b2 and 0x80) != 0 || (b3 and 0x80) != 0) {
            return -1
        }
        return ((b0 and 0x7F) shl 21) or
            ((b1 and 0x7F) shl 14) or
            ((b2 and 0x7F) shl 7) or
            (b3 and 0x7F)
    }

    /**
     * Given the bytes currently loaded from offset 0 of an audio stream, returns the target
     * total byte count needed to capture the full metadata + embedded cover header, or `null`
     * if the loaded prefix already covers the complete header (or no safe prefix expansion applies).
     */
    fun nextRequiredPrefixBytes(
        loaded: ByteArray,
        loadedLength: Int = loaded.size,
        maxCapBytes: Int = DEFAULT_MAX_HEADER_BYTES
    ): Int? {
        val safeCap = maxCapBytes.coerceIn(INITIAL_PROBE_BYTES, HARD_MAX_HEADER_BYTES)
        if (loadedLength < 12 || loadedLength >= safeCap) return null

        // ID3v2 header (MP3 / ID3-prefixed FLAC)
        if (loaded[0] == 'I'.code.toByte() &&
            loaded[1] == 'D'.code.toByte() &&
            loaded[2] == '3'.code.toByte()
        ) {
            val major = loaded[3].toInt() and 0xFF
            if (major !in 2..4) return null
            val tagSize = decodeId3v2SynchsafeSize(loaded, 6)
            if (tagSize <= 0) return null
            val totalNeededLong = 10L + tagSize.toLong()
            // Include extra 64 KB if a rare FLAC header follows ID3v2
            val clampedTarget = min(totalNeededLong, safeCap.toLong()).toInt()
            if (loadedLength < clampedTarget) {
                return clampedTarget
            }
            val afterId3 = 10 + tagSize
            if (afterId3 + 4 <= loadedLength &&
                loaded[afterId3] == 'f'.code.toByte() &&
                loaded[afterId3 + 1] == 'L'.code.toByte() &&
                loaded[afterId3 + 2] == 'a'.code.toByte() &&
                loaded[afterId3 + 3] == 'C'.code.toByte()
            ) {
                return probeFlacFromOffset(loaded, loadedLength, afterId3 + 4, safeCap)
            }
            return null
        }

        // FLAC native header
        if (loaded[0] == 'f'.code.toByte() &&
            loaded[1] == 'L'.code.toByte() &&
            loaded[2] == 'a'.code.toByte() &&
            loaded[3] == 'C'.code.toByte()
        ) {
            return probeFlacFromOffset(loaded, loadedLength, 4, safeCap)
        }

        // MP4 / M4A (only expand if `moov` appears before `mdat` and fits within cap)
        if (loaded[4] == 'f'.code.toByte() &&
            loaded[5] == 't'.code.toByte() &&
            loaded[6] == 'y'.code.toByte() &&
            loaded[7] == 'p'.code.toByte()
        ) {
            return probeMp4MoovTarget(loaded, loadedLength, safeCap)
        }

        // WAV RIFF (metadata chunks occasionally sit at the head before `data`)
        if (loaded[0] == 'R'.code.toByte() &&
            loaded[1] == 'I'.code.toByte() &&
            loaded[2] == 'F'.code.toByte() &&
            loaded[3] == 'F'.code.toByte() &&
            loaded[8] == 'W'.code.toByte() &&
            loaded[9] == 'A'.code.toByte() &&
            loaded[10] == 'V'.code.toByte() &&
            loaded[11] == 'E'.code.toByte()
        ) {
            return probeWavHeaderTarget(loaded, loadedLength, safeCap)
        }

        // Ogg Vorbis / Opus (cover art can span multiple 64 KB pages)
        if (loaded[0] == 'O'.code.toByte() &&
            loaded[1] == 'g'.code.toByte() &&
            loaded[2] == 'g'.code.toByte() &&
            loaded[3] == 'S'.code.toByte()
        ) {
            val target = min(loadedLength * 2, min(2 * 1024 * 1024, safeCap))
            return target.takeIf { it > loadedLength }
        }

        return null
    }

    private fun probeFlacFromOffset(
        loaded: ByteArray,
        loadedLength: Int,
        startOffset: Int,
        safeCap: Int
    ): Int? {
        var pos = startOffset
        var blocks = 0
        while (blocks < 128) {
            blocks++
            if (pos + 4 > loadedLength) {
                return min(pos + 64 * 1024, safeCap).takeIf { it > loadedLength }
            }
            val headerByte = loaded[pos].toInt() and 0xFF
            val isLast = (headerByte and 0x80) != 0
            val blockLength = decodeFlacBlockLength(loaded, pos)
            if (blockLength < 0) return null
            val blockEndLong = pos.toLong() + 4L + blockLength.toLong()
            if (blockEndLong > loadedLength.toLong()) {
                val target = min(blockEndLong, safeCap.toLong()).toInt()
                return target.takeIf { it > loadedLength }
            }
            if (isLast) return null
            pos = blockEndLong.toInt()
        }
        return null
    }

    private fun probeMp4MoovTarget(
        loaded: ByteArray,
        loadedLength: Int,
        safeCap: Int
    ): Int? {
        var pos = 0
        var boxCount = 0
        while (pos + 8 <= loadedLength && boxCount < 32) {
            boxCount++
            val size32 = ((loaded[pos].toLong() and 0xFFL) shl 24) or
                ((loaded[pos + 1].toLong() and 0xFFL) shl 16) or
                ((loaded[pos + 2].toLong() and 0xFFL) shl 8) or
                (loaded[pos + 3].toLong() and 0xFFL)
            val boxType = String(loaded, pos + 4, 4, StandardCharsets.ISO_8859_1)
            val boxSize: Long = when (size32) {
                0L -> return null
                1L -> {
                    if (pos + 16 > loadedLength) {
                        return min(loadedLength + 4096, safeCap).takeIf { it > loadedLength }
                    }
                    var v = 0L
                    for (i in 0 until 8) {
                        v = (v shl 8) or (loaded[pos + 8 + i].toLong() and 0xFFL)
                    }
                    v
                }
                else -> size32
            }
            if (boxSize < 8L) return null
            val boxEndLong = pos.toLong() + boxSize
            when (boxType) {
                "moov" -> {
                    return if (boxEndLong > loadedLength.toLong()) {
                        min(boxEndLong, safeCap.toLong()).toInt().takeIf { it > loadedLength }
                    } else {
                        null
                    }
                }
                "mdat" -> {
                    // Non-faststart file where audio payload precedes `moov` — do not download whole track!
                    return null
                }
                else -> {
                    if (boxEndLong > safeCap.toLong()) return null
                    if (boxEndLong > loadedLength.toLong()) {
                        return min(boxEndLong + 4096L, safeCap.toLong()).toInt().takeIf { it > loadedLength }
                    }
                    pos = boxEndLong.toInt()
                }
            }
        }
        return null
    }

    private fun probeWavHeaderTarget(
        loaded: ByteArray,
        loadedLength: Int,
        safeCap: Int
    ): Int? {
        var pos = 12
        var chunks = 0
        while (pos + 8 <= loadedLength && chunks < 64) {
            chunks++
            val chunkId = String(loaded, pos, 4, StandardCharsets.ISO_8859_1)
            val chunkSize = (loaded[pos + 4].toLong() and 0xFFL) or
                ((loaded[pos + 5].toLong() and 0xFFL) shl 8) or
                ((loaded[pos + 6].toLong() and 0xFFL) shl 16) or
                ((loaded[pos + 7].toLong() and 0xFFL) shl 24)
            if (chunkSize < 0L || chunkSize > Int.MAX_VALUE.toLong()) return null
            val padded = chunkSize + (if ((chunkSize and 1L) != 0L) 1L else 0L)
            val endLong = pos.toLong() + 8L + padded
            if (endLong <= pos.toLong() || endLong > Int.MAX_VALUE.toLong()) return null
            if (chunkId.equals("data", ignoreCase = true)) {
                // Only expand past `data` when the entire audio payload fits comfortably inside safeCap
                // (so post-data LIST/INFO or id3 chunks on small WAVs are still captured without
                // ever downloading large lossless WAV files).
                if (endLong > safeCap.toLong()) {
                    return null
                }
                if (endLong > loadedLength.toLong()) {
                    return min(endLong + 4096L, safeCap.toLong()).toInt().takeIf { it > loadedLength }
                }
                pos = endLong.toInt()
                continue
            }
            if (endLong > loadedLength.toLong()) {
                return min(endLong, safeCap.toLong()).toInt().takeIf { it > loadedLength }
            }
            pos = endLong.toInt()
        }
        return null
    }
}

/**
 * Formats an audio quality metadata line such as:
 * - `"FLAC • 920 kbps"` or `"FLAC • ~920 kbps"`
 * - `"FLAC • 44.1 kHz / 16-bit • 920 kbps"`
 * - `"MP3 • 320 kbps"`
 */
internal fun formatQualityLineWithBitrate(
    formatLabel: String,
    sampleRateHz: Int = 0,
    bitDepth: Int = 0,
    bitrateKbps: Int = 0,
    isEstimatedBitrate: Boolean = false
): String {
    val parts = mutableListOf<String>()
    val cleanFormat = formatLabel.trim().uppercase(Locale.US).ifBlank { "AUDIO" }
    parts += cleanFormat
    if (sampleRateHz > 0) {
        val khz = sampleRateHz / 1000.0
        val khzLabel = if (sampleRateHz % 1000 == 0) {
            "${sampleRateHz / 1000} kHz"
        } else {
            String.format(Locale.US, "%.1f kHz", khz)
        }
        if (bitDepth > 0) {
            parts += "$khzLabel / $bitDepth-bit"
        } else {
            parts += khzLabel
        }
    }
    if (bitrateKbps > 0) {
        parts += AudioBitrateEstimator.formatKbps(bitrateKbps, isEstimatedBitrate)
    }
    return parts.joinToString(" • ")
}
