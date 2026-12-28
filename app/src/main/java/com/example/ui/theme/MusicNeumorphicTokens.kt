package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared design tokens for the TeleVault Music Player.
 * Reuses TeleVault's unified Black, Midnight Dim, and Soft Light palettes.
 */
object MusicNeumorphicTokens {
    val RaisedOffset: Dp = 3.dp
    val RaisedBlur: Dp = 7.dp
    val PressedOffset: Dp = 3.dp
    val PressedBlur: Dp = 7.dp
    val CardRadius: Dp = 20.dp
    val ArtRadius: Dp = 20.dp
    val ThumbnailRadius: Dp = 12.dp

    val LightBase = NeumorphicColors.SoftLightBackground
    val LightSurface = NeumorphicColors.SoftLightCard
    val LightShadowDark = NeumorphicColors.SoftLightShadow
    val LightShadowLight = Color.Transparent
    val LightText = NeumorphicColors.SoftLightText
    val LightMutedText = NeumorphicColors.SoftLightSecondaryText
    val LightAccent = NeumorphicColors.FlatAccent
    val LightOnAccent = NeumorphicColors.FlatOnAccent
    val LightTrackInactive = NeumorphicColors.SoftLightToggleTrack
    val LightLavender = NeumorphicColors.FlatAccent

    val DarkBase = NeumorphicColors.MidnightDimBackground
    val DarkSurface = NeumorphicColors.MidnightDimCard
    val DarkShadowDark = NeumorphicColors.MidnightDimShadow
    val DarkShadowLight = Color.Transparent
    val DarkText = NeumorphicColors.MidnightDimText
    val DarkMutedText = NeumorphicColors.MidnightDimSecondaryText
    val DarkAccent = NeumorphicColors.FlatAccent
    val DarkOnAccent = NeumorphicColors.FlatOnAccent
    val DarkTrackInactive = NeumorphicColors.MidnightDimToggleTrack
    val DarkLavender = NeumorphicColors.FlatAccent

    val LightPalette = SoftLightVaultPalette
    val DarkPalette = MidnightDimVaultPalette

    // Curated tonal gradients for deterministic album placeholder covers
    val CoverGradients: List<Pair<Color, Color>> = listOf(
        Color(0xFF1C5EAA) to Color(0xFF4C95E6),
        Color(0xFF2E78C9) to Color(0xFF4C95E6),
        Color(0xFF2FA5A9) to Color(0xFF1C5EAA),
        Color(0xFF3B66B0) to Color(0xFF6B9DE0),
        Color(0xFF234D8A) to Color(0xFF4C95E6),
        Color(0xFF31425D) to Color(0xFF4C95E6)
    )

    val VinylSurface = Color(0xFF21252E)
    val VinylGrooveLight = Color(0xFF2C313C)
    val VinylGrooveDark = Color(0xFF14161C)
    val VinylSheen = Color(0x402C313C)

    fun colorScheme(isDark: Boolean): ColorScheme = if (isDark) {
        MidnightDimMaterialColorScheme
    } else {
        SoftLightMaterialColorScheme
    }
}
