package com.example

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.audio.AudioPlaybackState
import com.example.audio.FlightPathGeometry
import com.example.audio.MusicArtworkColorExtractor
import com.example.audio.MusicFlatPalettes
import com.example.audio.MusicFlatThemeVariant
import com.example.audio.MusicSourceType
import com.example.audio.MusicTrack
import com.example.audio.QueueSheetMath
import com.example.audio.musicFlatColorsFor
import com.example.ui.theme.ThemePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicFlatPlayerLogicTest {

    private fun sampleTrack(id: String, title: String = "Track $id"): MusicTrack = MusicTrack(
        id = id,
        sourceType = MusicSourceType.DEVICE_URI,
        title = title,
        filename = "$id.mp3",
        mimeType = "audio/mpeg",
        formatLabel = "MP3",
        fileSizeBytes = 1024L,
        durationMs = 180_000L
    )

    @Test
    fun musicFlatPalettes_matchSpecTokens() {
        assertEquals(0xFF4F97E8.toInt(), MusicFlatPalettes.AccentFill.toArgb())
        assertEquals(0xFF10151D.toInt(), MusicFlatPalettes.OnAccent.toArgb())

        val light = MusicFlatPalettes.SoftLight
        assertEquals(MusicFlatThemeVariant.SOFT_LIGHT, light.variant)
        assertFalse(light.isDark)
        assertEquals(0xFFEFF2F6.toInt(), light.background.toArgb())
        assertEquals(0xFFFFFFFF.toInt(), light.surface.toArgb())
        assertEquals(0xFFDDE1E7.toInt(), light.divider.toArgb())
        assertEquals(0xFF1D1E22.toInt(), light.text.toArgb())
        assertEquals(0xFF55585F.toInt(), light.muted.toArgb())
        assertEquals(0xFF1565C0.toInt(), light.accentText.toArgb())
        assertEquals(0xFF8A8F99.toInt(), light.dashedTrack.toArgb())
        assertEquals(0xFFC62828.toInt(), light.danger.toArgb())
        assertEquals(0xFF1E7E4E.toInt(), light.offlineGreen.toArgb())

        val dim = MusicFlatPalettes.MidnightDim
        assertEquals(MusicFlatThemeVariant.MIDNIGHT_DIM, dim.variant)
        assertTrue(dim.isDark)
        assertEquals(0xFF1C1F26.toInt(), dim.background.toArgb())
        assertEquals(0xFF23262F.toInt(), dim.surface.toArgb())
        assertEquals(0xFF2D313B.toInt(), dim.divider.toArgb())
        assertEquals(0xFFE9EDF3.toInt(), dim.text.toArgb())
        assertEquals(0xFFA9B1BF.toInt(), dim.muted.toArgb())
        assertEquals(0xFF6FB0FF.toInt(), dim.accentText.toArgb())
        assertEquals(0xFF687084.toInt(), dim.dashedTrack.toArgb())
        assertEquals(0xFFFF7B7B.toInt(), dim.danger.toArgb())
        assertEquals(0xFF4CC38A.toInt(), dim.offlineGreen.toArgb())

        val black = MusicFlatPalettes.PureBlack
        assertEquals(MusicFlatThemeVariant.PURE_BLACK, black.variant)
        assertTrue(black.isDark)
        assertEquals(0xFF000000.toInt(), black.background.toArgb())
        assertEquals(0xFF131416.toInt(), black.surface.toArgb())
        assertEquals(0xFF222326.toInt(), black.divider.toArgb())
    }

    @Test
    fun musicFlatColorsFor_resolvesThemePreferences() {
        assertEquals(MusicFlatPalettes.SoftLight, musicFlatColorsFor(ThemePreference.SOFT_LIGHT, systemIsDark = true))
        assertEquals(MusicFlatPalettes.SoftLight, musicFlatColorsFor(ThemePreference.LIGHT, systemIsDark = true))
        assertEquals(MusicFlatPalettes.MidnightDim, musicFlatColorsFor(ThemePreference.MIDNIGHT_DIM, systemIsDark = false))
        assertEquals(MusicFlatPalettes.PureBlack, musicFlatColorsFor(ThemePreference.PURE_BLACK, systemIsDark = false))
    }

    @Test
    fun artworkColorExtractor_contrastAndFallbacks() {
        assertEquals(1f, MusicArtworkColorExtractor.contrastRatio(Color.Black, Color.Black), 0.01f)
        assertEquals(21f, MusicArtworkColorExtractor.contrastRatio(Color.White, Color.Black), 0.05f)

        val darkBg = MusicFlatPalettes.MidnightDim.background
        val missing = MusicArtworkColorExtractor.resolveAccessibleColors(
            vibrantArgb = null,
            lightVibrantArgb = null,
            background = darkBg,
            isLightTheme = false
        )
        assertEquals(MusicArtworkColorExtractor.FallbackPrimary.toArgb(), missing.primary.toArgb())
        assertEquals(MusicArtworkColorExtractor.FallbackSecondary.toArgb(), missing.secondary.toArgb())

        val tooDark = MusicArtworkColorExtractor.resolveAccessibleColors(
            vibrantArgb = 0xFF1E2028.toInt(),
            lightVibrantArgb = 0xFF20222A.toInt(),
            background = darkBg,
            isLightTheme = false
        )
        assertEquals(MusicArtworkColorExtractor.FallbackPrimary.toArgb(), tooDark.primary.toArgb())
        assertEquals(MusicArtworkColorExtractor.FallbackSecondary.toArgb(), tooDark.secondary.toArgb())

        val goodSwatch = 0xFF5CE1E6.toInt()
        val preserved = MusicArtworkColorExtractor.resolveAccessibleColors(
            vibrantArgb = goodSwatch,
            lightVibrantArgb = null,
            background = darkBg,
            isLightTheme = false
        )
        assertEquals(goodSwatch, preserved.primary.toArgb())
        assertEquals(MusicArtworkColorExtractor.FallbackSecondary.toArgb(), preserved.secondary.toArgb())

        val lightBg = MusicFlatPalettes.SoftLight.background
        val lightFallback = MusicArtworkColorExtractor.fallbackColors(lightBg, isLightTheme = true)
        assertTrue(
            MusicArtworkColorExtractor.contrastRatio(lightFallback.primary, lightBg) >=
                MusicArtworkColorExtractor.MIN_CONTRAST_RATIO
        )
        assertTrue(
            MusicArtworkColorExtractor.contrastRatio(lightFallback.secondary, lightBg) >=
                MusicArtworkColorExtractor.MIN_CONTRAST_RATIO
        )
    }

    @Test
    fun flightPathGeometry_positionFractionClamps() {
        assertEquals(0f, FlightPathGeometry.positionFraction(10_000L, 0L), 0.0001f)
        assertEquals(0f, FlightPathGeometry.positionFraction(-500L, 100_000L), 0.0001f)
        assertEquals(0.5f, FlightPathGeometry.positionFraction(50_000L, 100_000L), 0.0001f)
        assertEquals(1f, FlightPathGeometry.positionFraction(250_000L, 100_000L), 0.0001f)
    }

    @Test
    fun flightPathGeometry_fractionFromTouchXAlignsWithScale() {
        // Exact 350x72 aspect ratio
        assertEquals(0f, FlightPathGeometry.fractionFromTouchX(22f, 350f, 72f), 0.001f)
        assertEquals(1f, FlightPathGeometry.fractionFromTouchX(318f, 350f, 72f), 0.001f)
        assertEquals(0.5f, FlightPathGeometry.fractionFromTouchX(170f, 350f, 72f), 0.001f)
        assertEquals(0f, FlightPathGeometry.fractionFromTouchX(-50f, 350f, 72f), 0.001f)
        assertEquals(1f, FlightPathGeometry.fractionFromTouchX(500f, 350f, 72f), 0.001f)

        // Wide letterboxed canvas (700x72 -> uniformScale=1, offsetX=175)
        assertEquals(0f, FlightPathGeometry.fractionFromTouchX(197f, 700f, 72f), 0.001f)
        assertEquals(0.5f, FlightPathGeometry.fractionFromTouchX(345f, 700f, 72f), 0.001f)
        assertEquals(1f, FlightPathGeometry.fractionFromTouchX(493f, 700f, 72f), 0.001f)

        // Invalid dimensions
        assertEquals(0f, FlightPathGeometry.fractionFromTouchX(100f, 0f, 72f), 0.001f)
        assertEquals(0f, FlightPathGeometry.fractionFromTouchX(100f, 350f, 0f), 0.001f)
    }

    @Test
    fun queueSheetMath_splitCurrentAndUpcoming() {
        val a = sampleTrack("a")
        val b = sampleTrack("b")
        val c = sampleTrack("c")

        val empty = QueueSheetMath.splitCurrentAndUpcoming(emptyList(), "a")
        assertNull(empty.first)
        assertTrue(empty.second.isEmpty())

        val start = QueueSheetMath.splitCurrentAndUpcoming(listOf(a, b, c), "a")
        assertEquals("a", start.first?.id)
        assertEquals(listOf("b", "c"), start.second.map { it.id })

        val mid = QueueSheetMath.splitCurrentAndUpcoming(listOf(a, b, c), "b")
        assertEquals("b", mid.first?.id)
        assertEquals(listOf("c"), mid.second.map { it.id })

        val end = QueueSheetMath.splitCurrentAndUpcoming(listOf(a, b, c), "c")
        assertEquals("c", end.first?.id)
        assertTrue(end.second.isEmpty())

        val missing = QueueSheetMath.splitCurrentAndUpcoming(listOf(a, b, c), "z")
        assertNull(missing.first)
        assertEquals(listOf("a", "b", "c"), missing.second.map { it.id })
    }

    @Test
    fun queueSheetMath_moveIndexForDelta() {
        assertNull(QueueSheetMath.moveIndexForDelta(1, 20f, 64f, 4))
        assertEquals(2, QueueSheetMath.moveIndexForDelta(1, 50f, 64f, 4))
        assertEquals(0, QueueSheetMath.moveIndexForDelta(1, -50f, 64f, 4))
        assertNull(QueueSheetMath.moveIndexForDelta(0, -50f, 64f, 4))
        assertNull(QueueSheetMath.moveIndexForDelta(3, 50f, 64f, 4))
        assertNull(QueueSheetMath.moveIndexForDelta(0, 100f, 64f, 1))
        assertNull(QueueSheetMath.moveIndexForDelta(0, 100f, 0f, 4))
    }

    @Test
    fun audioPlaybackState_effectiveQueueAndSkipFlags() {
        val a = sampleTrack("a")
        val b = sampleTrack("b")
        val c = sampleTrack("c")
        val base = AudioPlaybackState(
            activeMusicTrack = a,
            musicQueue = listOf(a, b, c),
            activeIndex = 0
        )
        assertEquals(listOf("a", "b", "c"), base.effectiveQueue.map { it.id })
        assertTrue(base.canSkipNext)

        val cleared = base.copy(clearedUpcomingIds = setOf("a", "b", "c"))
        assertEquals(listOf("a"), cleared.effectiveQueue.map { it.id })
        assertFalse(cleared.canSkipNext)
        assertTrue(cleared.canSkipPrevious)
    }
}
