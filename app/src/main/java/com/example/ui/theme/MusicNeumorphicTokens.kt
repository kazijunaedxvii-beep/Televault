package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Soft neumorphic design tokens for the TeleVault Music Player.
 * Reuses TeleVault's unified Light (#E6EBF2 / #EBEFF5 / #1C5EAA) and Dark (#1B1F26 / #20252D / #4C95E6) palettes.
 */
object MusicNeumorphicTokens {
    val RaisedOffset: Dp = 3.dp
    val RaisedBlur: Dp = 7.dp
    val PressedOffset: Dp = 3.dp
    val PressedBlur: Dp = 7.dp
    val CardRadius: Dp = 20.dp
    val ArtRadius: Dp = 20.dp
    val ThumbnailRadius: Dp = 12.dp

    val LightBase = NeumorphicColors.LightBackground
    val LightSurface = NeumorphicColors.LightSurface
    val LightShadowDark = NeumorphicColors.LightShadowDark
    val LightShadowLight = NeumorphicColors.LightShadowLight
    val LightText = NeumorphicColors.LightText
    val LightMutedText = NeumorphicColors.LightMutedText
    val LightAccent = NeumorphicColors.LightAccent
    val LightOnAccent = NeumorphicColors.LightOnAccent
    val LightTrackInactive = Color(0xFFC3CCD9)
    val LightLavender = Color(0xFF2E78C9)

    val DarkBase = NeumorphicColors.GraphiteBackground
    val DarkSurface = NeumorphicColors.GraphiteSurface
    val DarkShadowDark = NeumorphicColors.GraphiteShadowDark
    val DarkShadowLight = NeumorphicColors.GraphiteShadowLight
    val DarkText = NeumorphicColors.GraphiteText
    val DarkMutedText = NeumorphicColors.GraphiteMutedText
    val DarkAccent = NeumorphicColors.GraphiteAccent
    val DarkOnAccent = NeumorphicColors.GraphiteOnAccent
    val DarkTrackInactive = Color(0xFF272D37)
    val DarkLavender = Color(0xFF3F84D1)

    val LightPalette = DayVaultPalette
    val DarkPalette = NightVaultPalette

    // Curated tonal gradients for deterministic album placeholder covers
    val CoverGradients: List<Pair<Color, Color>> = listOf(
        Color(0xFF1C5EAA) to Color(0xFF4C95E6),
        Color(0xFF2E78C9) to Color(0xFF4C95E6),
        Color(0xFF2FA5A9) to Color(0xFF1C5EAA),
        Color(0xFF3B66B0) to Color(0xFF6B9DE0),
        Color(0xFF234D8A) to Color(0xFF4C95E6),
        Color(0xFF31425D) to Color(0xFF4C95E6)
    )

    val VinylSurface = Color(0xFF20252D)
    val VinylGrooveLight = Color(0xFF272D37)
    val VinylGrooveDark = Color(0xFF12151A)
    val VinylSheen = Color(0x40272D37)

    fun colorScheme(isDark: Boolean): ColorScheme = if (isDark) {
        NightMaterialColorScheme
    } else {
        DayMaterialColorScheme
    }
}
