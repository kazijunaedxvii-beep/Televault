package com.example.audio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.palette.graphics.Palette
import com.example.ui.theme.LocalAnimationsEnabled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * Validated pair of dynamic artwork accent colors for the flight-path scrubber.
 * - [primary]: vibrant swatch (cloud fill, trail start, plane glow)
 * - [secondary]: light vibrant swatch (trail end, end-marker ring)
 */
@Immutable
data class ArtworkAccentColors(
    val primary: Color,
    val secondary: Color
)

object MusicArtworkColorExtractor {
    val FallbackPrimary = Color(0xFF4F97E8)
    val FallbackSecondary = Color(0xFFF59A3C)
    const val MIN_CONTRAST_RATIO: Float = 3.0f

    private const val MAX_SAMPLE_DIM_PX = 160
    private val cache = ConcurrentHashMap<String, RawSwatchPair>()

    private data class RawSwatchPair(
        val vibrantArgb: Int?,
        val lightVibrantArgb: Int?
    )

    /**
     * WCAG 2.1 contrast ratio between two opaque colors (1.0 .. 21.0).
     */
    fun contrastRatio(foreground: Color, background: Color): Float {
        val l1 = foreground.luminance()
        val l2 = background.luminance()
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    /**
     * Darkens [color] proportionally until contrast against [background] reaches [minRatio]
     * (used in Soft Light theme when vibrant swatches or fallback orange are too bright).
     */
    fun darkenUntilContrast(
        color: Color,
        background: Color,
        minRatio: Float = MIN_CONTRAST_RATIO
    ): Color {
        if (contrastRatio(color, background) >= minRatio) return color
        var r = color.red
        var g = color.green
        var b = color.blue
        repeat(18) {
            r *= 0.88f
            g *= 0.88f
            b *= 0.88f
            val candidate = Color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), 1f)
            if (contrastRatio(candidate, background) >= minRatio) {
                return candidate
            }
        }
        return Color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), 1f)
    }

    /**
     * Selects usable vibrant & light-vibrant colors against [background], falling back to
     * `#4F97E8` and `#F59A3C` when missing or below 3:1 contrast (darkened in light theme if needed).
     */
    fun resolveAccessibleColors(
        vibrantArgb: Int?,
        lightVibrantArgb: Int?,
        background: Color,
        isLightTheme: Boolean
    ): ArtworkAccentColors {
        val safeFallbackPrimary = if (isLightTheme) {
            darkenUntilContrast(FallbackPrimary, background, MIN_CONTRAST_RATIO)
        } else {
            FallbackPrimary
        }
        val safeFallbackSecondary = if (isLightTheme) {
            darkenUntilContrast(FallbackSecondary, background, MIN_CONTRAST_RATIO)
        } else {
            FallbackSecondary
        }

        val primary = vibrantArgb?.let { Color(it).copy(alpha = 1f) }?.let { raw ->
            if (contrastRatio(raw, background) >= MIN_CONTRAST_RATIO) {
                raw
            } else {
                safeFallbackPrimary
            }
        } ?: safeFallbackPrimary

        val secondary = lightVibrantArgb?.let { Color(it).copy(alpha = 1f) }?.let { raw ->
            if (contrastRatio(raw, background) >= MIN_CONTRAST_RATIO) {
                raw
            } else {
                safeFallbackSecondary
            }
        } ?: safeFallbackSecondary

        return ArtworkAccentColors(primary = primary, secondary = secondary)
    }

    fun fallbackColors(background: Color, isLightTheme: Boolean): ArtworkAccentColors =
        resolveAccessibleColors(
            vibrantArgb = null,
            lightVibrantArgb = null,
            background = background,
            isLightTheme = isLightTheme
        )

    suspend fun extractForTrack(
        trackId: String?,
        artworkPath: String?,
        background: Color,
        isLightTheme: Boolean
    ): ArtworkAccentColors {
        if (trackId.isNullOrBlank() || artworkPath.isNullOrBlank()) {
            return fallbackColors(background, isLightTheme)
        }
        val file = File(artworkPath)
        if (!file.exists() || file.length() <= 0L) {
            return fallbackColors(background, isLightTheme)
        }
        val cacheKey = "${trackId}|${file.absolutePath}|${file.lastModified()}|${file.length()}"
        val cached = cache[cacheKey]
        if (cached != null) {
            return resolveAccessibleColors(
                vibrantArgb = cached.vibrantArgb,
                lightVibrantArgb = cached.lightVibrantArgb,
                background = background,
                isLightTheme = isLightTheme
            )
        }

        val rawPair: RawSwatchPair = withContext(Dispatchers.Default) {
            decodeAndExtractRaw(file)
        }
        cache[cacheKey] = rawPair
        return resolveAccessibleColors(
            vibrantArgb = rawPair.vibrantArgb,
            lightVibrantArgb = rawPair.lightVibrantArgb,
            background = background,
            isLightTheme = isLightTheme
        )
    }

    private fun decodeAndExtractRaw(file: File): RawSwatchPair {
        var bitmap: Bitmap? = null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return RawSwatchPair(null, null)
            }
            var sampleSize = 1
            while (
                bounds.outWidth / sampleSize > MAX_SAMPLE_DIM_PX * 2 ||
                bounds.outHeight / sampleSize > MAX_SAMPLE_DIM_PX * 2
            ) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            bitmap = BitmapFactory.decodeFile(file.absolutePath, opts)
            if (bitmap == null) {
                return RawSwatchPair(null, null)
            }
            val palette = Palette.from(bitmap)
                .maximumColorCount(16)
                .clearFilters()
                .generate()
            RawSwatchPair(
                vibrantArgb = palette.vibrantSwatch?.rgb,
                lightVibrantArgb = palette.lightVibrantSwatch?.rgb
            )
        } catch (_: Exception) {
            RawSwatchPair(null, null)
        } finally {
            bitmap?.let {
                if (!it.isRecycled) it.recycle()
            }
        }
    }
}

/**
 * Off-main-thread cached Palette accent resolver with 300ms smooth color animation
 * (collapses to 0ms when system reduced animations are enabled).
 */
@Composable
fun rememberArtworkAccentColors(
    trackId: String?,
    artworkPath: String?,
    background: Color,
    isLightTheme: Boolean
): ArtworkAccentColors {
    val fallback = remember(background, isLightTheme) {
        MusicArtworkColorExtractor.fallbackColors(background, isLightTheme)
    }
    var targetColors by remember(background, isLightTheme) {
        mutableStateOf(fallback)
    }

    LaunchedEffect(trackId, artworkPath, background.toArgb(), isLightTheme) {
        targetColors = MusicArtworkColorExtractor.extractForTrack(
            trackId = trackId,
            artworkPath = artworkPath,
            background = background,
            isLightTheme = isLightTheme
        )
    }

    val animationsEnabled = LocalAnimationsEnabled.current
    val durationMs = if (animationsEnabled) 300 else 0
    val animSpec = remember(durationMs) { tween<Color>(durationMillis = durationMs) }

    val animatedPrimary by animateColorAsState(
        targetValue = targetColors.primary,
        animationSpec = animSpec,
        label = "art_accent_primary"
    )
    val animatedSecondary by animateColorAsState(
        targetValue = targetColors.secondary,
        animationSpec = animSpec,
        label = "art_accent_secondary"
    )

    return if (animationsEnabled) {
        ArtworkAccentColors(primary = animatedPrimary, secondary = animatedSecondary)
    } else {
        targetColors
    }
}
