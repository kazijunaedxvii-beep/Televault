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
}
