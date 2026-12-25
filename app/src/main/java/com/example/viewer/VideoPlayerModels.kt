package com.example.viewer

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.roundToInt

val VIDEO_SPEED_OPTIONS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

@Immutable
data class VideoQualityOption(
    val id: String,
    val label: String,
    val width: Int = 0,
    val height: Int = 0,
    val bitrate: Int = 0,
    val groupIndex: Int = -1,
    val trackIndex: Int = -1,
    val isAuto: Boolean = false
)

@Immutable
data class SubtitleTrackOption(
    val id: String,
    val label: String,
    val language: String? = null,
    val groupIndex: Int = -1,
    val trackIndex: Int = -1,
    val externalUri: String? = null,
    val isOff: Boolean = false
)

@Immutable
data class VideoTechnicalMetadata(
    val width: Int = 0,
    val height: Int = 0,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val videoBitrateBps: Int = 0,
    val sampleRateHz: Int = 0,
    val frameRate: Float = 0f,
    val durationMs: Long = 0L
)

@Immutable
sealed interface VideoGestureHudState {
    data object None : VideoGestureHudState

    data class SeekPreview(
        val targetPositionMs: Long,
        val durationMs: Long,
        val deltaMs: Long
    ) : VideoGestureHudState

    data class DoubleTapJump(
        val accumulatedDeltaSeconds: Int,
        val isForward: Boolean
    ) : VideoGestureHudState

    data class BrightnessHud(
        val percent: Int
    ) : VideoGestureHudState

    data class VolumeHud(
        val percent: Int
    ) : VideoGestureHudState

    data object SpeedHoldHud : VideoGestureHudState
}

object VideoPlayerMath {

    fun formatTimestamp(ms: Long): String {
        val safeSec = (ms.coerceAtLeast(0L) / 1000L)
        val hours = safeSec / 3600L
        val minutes = (safeSec % 3600L) / 60L
        val seconds = safeSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    /**
     * Formats the remaining playback time with a leading minus sign (e.g. "-0:52").
     */
    fun formatRemainingTimestamp(positionMs: Long, durationMs: Long): String {
        val safeDuration = durationMs.coerceAtLeast(0L)
        val remainingMs = (safeDuration - positionMs.coerceIn(0L, safeDuration)).coerceAtLeast(0L)
        return "-${formatTimestamp(remainingMs)}"
    }

    fun formatSpeedLabel(speed: Float): String {
        return when {
            speed == 1.0f -> "1x"
            speed == 2.0f -> "2x"
            else -> "${speed}x"
        }
    }

    /**
     * Adjusts normalized screen brightness [0.01f..1.0f] given vertical drag delta in pixels
     * (negative [dragDeltaY] = drag upward = brighter) across [containerHeightPx].
     */
    fun computeBrightnessAfterDrag(
        currentBrightness: Float,
        dragDeltaY: Float,
        containerHeightPx: Float
    ): Float {
        val height = containerHeightPx.coerceAtLeast(1f)
        val normalizedBase = if (currentBrightness < 0f) 0.5f else currentBrightness.coerceIn(0.01f, 1.0f)
        val change = (-dragDeltaY / (height * 0.7f))
        return (normalizedBase + change).coerceIn(0.01f, 1.0f)
    }

    /**
     * Computes new fractional volume [0f..1f] and discrete stream volume step for AudioManager.
     */
    fun computeVolumeFractionAfterDrag(
        currentFraction: Float,
        dragDeltaY: Float,
        containerHeightPx: Float
    ): Float {
        val height = containerHeightPx.coerceAtLeast(1f)
        val change = (-dragDeltaY / (height * 0.7f))
        return (currentFraction.coerceIn(0f, 1f) + change).coerceIn(0f, 1f)
    }

    fun fractionToStreamStep(fraction: Float, maxVolume: Int): Int {
        if (maxVolume <= 0) return 0
        return (fraction.coerceIn(0f, 1f) * maxVolume).roundToInt().coerceIn(0, maxVolume)
    }

    /**
     * Maps horizontal drag pixels to a target timeline position in ms across full [containerWidthPx]
     * representing up to `90s` (or full video duration if shorter) for responsive scrubbing.
     */
    fun computeHorizontalScrubTarget(
        startPositionMs: Long,
        cumulativeDragX: Float,
        containerWidthPx: Float,
        durationMs: Long
    ): Long {
        if (durationMs <= 0L) return 0L
        val width = containerWidthPx.coerceAtLeast(1f)
        val fullSweepSpanMs = minOf(durationMs, 120_000L).coerceAtLeast(10_000L)
        val deltaMs = ((cumulativeDragX / width) * fullSweepSpanMs).toLong()
        return (startPositionMs + deltaMs).coerceIn(0L, durationMs)
    }

    /**
     * Accumulates rapid consecutive double-tap seeks on the same side (`-10s` or `+10s`).
     */
    fun accumulateDoubleTapDeltaSeconds(
        previousDeltaSeconds: Int,
        previousIsForward: Boolean,
        previousTapTimestampMs: Long,
        nowMs: Long,
        isForward: Boolean,
        comboWindowMs: Long = 1_100L
    ): Int {
        val step = if (isForward) 10 else -10
        return if (previousIsForward == isForward && (nowMs - previousTapTimestampMs) <= comboWindowMs && previousDeltaSeconds != 0) {
            previousDeltaSeconds + step
        } else {
            step
        }
    }

    fun clampSpeed(speed: Float): Float = speed.coerceIn(0.25f, 3.0f)

    fun inferSubtitleMimeType(uriString: String?, displayName: String? = null): String {
        val candidate = (displayName ?: uriString).orEmpty().lowercase(Locale.US)
        return when {
            candidate.endsWith(".vtt") -> "text/vtt"
            candidate.endsWith(".ass") || candidate.endsWith(".ssa") -> "text/x-ssa"
            else -> "application/x-subrip"
        }
    }

    /**
     * Resolves a concrete container MIME type for Media3 `MediaItem.setMimeType(...)`,
     * returning `null` for generic/unknown types (wildcard video MIME or `application/octet-stream`)
     * so ExoPlayer inspects the actual container header instead of forcing the wrong extractor.
     */
    fun resolveVideoMimeType(
        mimeTypeHint: String?,
        fileName: String? = null,
        uriString: String? = null
    ): String? {
        val cleaned = mimeTypeHint?.trim()?.lowercase(Locale.US).orEmpty()
        val isConcreteVideo = cleaned.startsWith("video/") &&
            cleaned != "video/*" &&
            cleaned != "video/unknown" &&
            cleaned != "video/octet-stream"
        if (isConcreteVideo) {
            return when (cleaned) {
                "video/mkv", "video/matroska" -> "video/x-matroska"
                "video/m4v", "video/mp4v-es" -> "video/mp4"
                "video/mov" -> "video/quicktime"
                "video/avi", "video/msvideo" -> "video/x-msvideo"
                else -> cleaned
            }
        }
        return inferVideoMimeFromPath(fileName) ?: inferVideoMimeFromPath(uriString)
    }

    private fun inferVideoMimeFromPath(raw: String?): String? {
        val candidate = raw.orEmpty()
            .trim()
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('/')
            .lowercase(Locale.US)
        if (candidate.isEmpty() || !candidate.contains('.')) return null
        val ext = candidate.substringAfterLast('.', "")
        return when (ext) {
            "mp4", "m4v", "f4v" -> "video/mp4"
            "mov", "qt" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "3gp", "3gpp", "3g2" -> "video/3gpp"
            "avi" -> "video/x-msvideo"
            "mpg", "mpeg", "mpe" -> "video/mpeg"
            "ts", "m2ts", "mts" -> "video/mp2t"
            "flv" -> "video/x-flv"
            else -> null
        }
    }

    /**
     * Sniffs common video container signatures from the first bytes of a file/stream.
     */
    fun sniffVideoMimeFromHeader(header: ByteArray, length: Int): String? {
        val n = minOf(header.size, length)
        if (n < 4) return null
        fun u(i: Int): Int = header[i].toInt() and 0xFF

        // EBML (Matroska / WebM): 1A 45 DF A3
        if (u(0) == 0x1A && u(1) == 0x45 && u(2) == 0xDF && u(3) == 0xA3) {
            val probeText = String(header, 0, minOf(n, 64), Charsets.ISO_8859_1).lowercase(Locale.US)
            return if (probeText.contains("webm")) "video/webm" else "video/x-matroska"
        }
        // FLV
        if (u(0) == 0x46 && u(1) == 0x4C && u(2) == 0x56) {
            return "video/x-flv"
        }
        // ISO BMFF (MP4 / MOV / 3GP): "ftyp" at offset 4
        if (n >= 12 &&
            u(4) == 0x66 && u(5) == 0x74 && u(6) == 0x79 && u(7) == 0x70
        ) {
            val brand = String(header, 8, 4, Charsets.ISO_8859_1).lowercase(Locale.US)
            return when {
                brand.startsWith("qt") -> "video/quicktime"
                brand.startsWith("3g") -> "video/3gpp"
                else -> "video/mp4"
            }
        }
        // AVI: "RIFF....AVI "
        if (n >= 12 &&
            u(0) == 0x52 && u(1) == 0x49 && u(2) == 0x46 && u(3) == 0x46 &&
            u(8) == 0x41 && u(9) == 0x56 && u(10) == 0x49 && u(11) == 0x20
        ) {
            return "video/x-msvideo"
        }
        // MPEG-TS sync byte 0x47 repeating every 188 bytes
        if (n >= 377 && u(0) == 0x47 && u(188) == 0x47 && u(376) == 0x47) {
            return "video/mp2t"
        }
        return null
    }

    const val ERROR_CODE_IO_UNSPECIFIED = 2000
    const val ERROR_CODE_IO_NETWORK_CONNECTION_FAILED = 2001
    const val ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT = 2002
    const val ERROR_CODE_IO_BAD_HTTP_STATUS = 2004
    const val ERROR_CODE_IO_FILE_NOT_FOUND = 2005
    const val ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE = 2008
    const val ERROR_CODE_DECODER_INIT_FAILED = 4001
    const val ERROR_CODE_DECODING_FAILED = 4003
    const val ERROR_CODE_DECODING_FORMAT_UNSUPPORTED = 4005
    const val ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED = 7001

    const val MAX_AUTO_RETRIES = 2

    fun isCodecOrRenderErrorCode(errorCode: Int): Boolean =
        errorCode == ERROR_CODE_DECODER_INIT_FAILED ||
            errorCode == ERROR_CODE_DECODING_FAILED ||
            errorCode == ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
            errorCode == ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED

    fun computeRetryBackoffMs(attempt: Int): Long = when {
        attempt <= 0 -> 800L
        else -> 2_000L
    }

    fun classifyVideoPlaybackError(
        errorCode: Int,
        httpStatusCode: Int?,
        message: String?,
        retryAttempt: Int,
        maxRetries: Int = MAX_AUTO_RETRIES
    ): VideoErrorDecision {
        val isCodec = isCodecOrRenderErrorCode(errorCode)
        val lowerMsg = message.orEmpty().lowercase(Locale.US)
        val isStaleOrMissing = httpStatusCode == 403 ||
            httpStatusCode == 404 ||
            httpStatusCode == 410 ||
            errorCode == ERROR_CODE_IO_FILE_NOT_FOUND ||
            lowerMsg.contains("file_reference") ||
            lowerMsg.contains("file not found") ||
            lowerMsg.contains("expired") ||
            lowerMsg.contains("not found") ||
            lowerMsg.contains("invalid file") ||
            lowerMsg.contains("stalled") ||
            lowerMsg.contains("timed out")
        val isIoOrNetwork = errorCode in ERROR_CODE_IO_UNSPECIFIED..2099 ||
            lowerMsg.contains("timeout") ||
            lowerMsg.contains("network") ||
            lowerMsg.contains("connection") ||
            lowerMsg.contains("stalled")
        val canRetry = !isCodec &&
            errorCode != ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE &&
            retryAttempt < maxRetries &&
            (isStaleOrMissing || isIoOrNetwork)
        val shouldRefresh = canRetry && (isStaleOrMissing || retryAttempt >= 1)
        val userMessage = formatVideoErrorMessage(
            isCodecError = isCodec,
            isNetworkOrIoError = isIoOrNetwork,
            isStaleOrMissing = isStaleOrMissing,
            httpStatusCode = httpStatusCode
        )
        return VideoErrorDecision(
            isCodecError = isCodec,
            shouldRetry = canRetry,
            shouldRefreshSource = shouldRefresh,
            backoffMs = computeRetryBackoffMs(retryAttempt),
            userMessage = userMessage
        )
    }

    fun formatVideoErrorMessage(
        isCodecError: Boolean,
        isNetworkOrIoError: Boolean,
        isStaleOrMissing: Boolean,
        httpStatusCode: Int?
    ): String = when {
        isCodecError -> "This video format isn't supported by the device decoder."
        httpStatusCode == 404 || httpStatusCode == 410 || (isStaleOrMissing && !isNetworkOrIoError) ->
            "Video file is temporarily unavailable. Tap Retry to refresh."
        isNetworkOrIoError -> "Connection interrupted while streaming video. Tap Retry to continue."
        else -> "Unable to play this video. Tap Retry to try again."
    }
}

data class VideoErrorDecision(
    val isCodecError: Boolean,
    val shouldRetry: Boolean,
    val shouldRefreshSource: Boolean,
    val backoffMs: Long,
    val userMessage: String
)
