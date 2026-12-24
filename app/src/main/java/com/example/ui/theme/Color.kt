package com.example.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class VaultGlassColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val text: Color,
    val mutedText: Color,
    val accent: Color,
    val onAccent: Color,
    val shadowDark: Color,
    val shadowLight: Color,
    val videosColor: Color,
    val docsColor: Color,
    val othersColor: Color,
    val photosColor: Color,
    val viewerBlack: Color,
    val viewerContentLight: Color,
    // Compatibility aliases so existing callers seamlessly map to Neumorphic tokens without hardcoded colors
    val surfaceElevated: Color = surface,
    val surfaceMuted: Color = if (isDark) Color(0xFF272D37) else Color(0xFFD5DCE7),
    val accentDim: Color = accent,
    val accentFill: Color = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
    val accentBorder: Color = Color.Transparent,
    val goldFill: Color = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
    val goldBorder: Color = Color.Transparent,
    val textPrimary: Color = text,
    val textSecondary: Color = mutedText,
    val textTertiary: Color = mutedText.copy(alpha = 0.80f),
    val glassFill: Color = surface,
    val glassFillStrong: Color = surface,
    val glassFillFallback: Color = surface,
    val glassBorder: Color = Color.Transparent,
    val glassTopHighlight: Color = shadowLight,
    val glassTopEdge: Color = Color.Transparent,
    val glassBottomEdge: Color = Color.Transparent,
    val tileBorder: Color = Color.Transparent,
    val circlePrimary: Color = shadowDark,
    val circleSecondary: Color = shadowLight,
    val smokePrimary: Color = shadowDark,
    val smokeSecondary: Color = shadowLight,
    val scrim60: Color = if (isDark) Color(0xCC12151A) else Color(0xB8C3CCD9),
    val successDot: Color = Color(0xFF2FA5A9),
    val shadowColor: Color = shadowDark,
    val errorTint: Color = if (isDark) Color(0xFFE86B6B) else Color(0xFFC93B3B),
    val errorContainer: Color = if (isDark) Color(0xFF2B1E22) else Color(0xFFF3DFE0),
    val tileA: List<Color> = listOf(surface, surface),
    val tileB: List<Color> = listOf(surface, surface),
    val tileC: List<Color> = listOf(surface, surface)
)

typealias SmokyPalette = VaultGlassColors

object NeumorphicColors {
    // Light Mode
    val LightBackground = Color(0xFFE6EAF2)
    val LightSurface = Color(0xFFECEFF5)
    val LightText = Color(0xFF14213D)
    val LightMutedText = Color(0xFF475571)
    val LightAccent = Color(0xFF1D5EAA)
    val LightOnAccent = Color(0xFFFFFFFF)
    val LightShadowDark = Color(0xFFC3CCD9)
    val LightShadowLight = Color(0xFFFFFFFF)
    val LightPhotosColor = Color(0xFF800020)
    val LightVideosColor = Color(0xFF1D5FD1)
    val LightDocsColor = Color(0xFFF5C400)
    val LightOthersColor = Color(0xFFF57C00)

    // Dark Mode
    val GraphiteBackground = Color(0xFF1B1F26)
    val GraphiteSurface = Color(0xFF20252D)
    val GraphiteText = Color(0xFFF1F4F8)
    val GraphiteMutedText = Color(0xFFAEB9CA)
    val GraphiteAccent = Color(0xFF4C95E6)
    val GraphiteOnAccent = Color(0xFF14181F)
    val GraphiteShadowDark = Color(0xFF12151A)
    val GraphiteShadowLight = Color(0xFF272D37)
    val GraphitePhotosColor = Color(0xFFC23B5A)
    val GraphiteVideosColor = Color(0xFF4B8BF5)
    val GraphiteDocsColor = Color(0xFFF7CE38)
    val GraphiteOthersColor = Color(0xFFFB9638)

    val ViewerFullScreenBlack = Color(0xFF1B1F26)
}

/**
 * Compatibility overlay tokens aligned to unified Light and Dark neumorphic palettes.
 */
object LiquidGlassColors {
    val DayBackground = NeumorphicColors.LightBackground
    val DaySurface = NeumorphicColors.LightSurface
    val DayTextPrimary = NeumorphicColors.LightText
    val DayTextSecondary = NeumorphicColors.LightMutedText
    val DayAccent = NeumorphicColors.LightAccent
    val DayGlassFill = NeumorphicColors.LightSurface
    val DayGlassFillFallback = NeumorphicColors.LightSurface
    val DayGlassBorder = Color.Transparent

    val NightBackground = NeumorphicColors.GraphiteBackground
    val NightSurface = NeumorphicColors.GraphiteSurface
    val NightTextPrimary = NeumorphicColors.GraphiteText
    val NightTextSecondary = NeumorphicColors.GraphiteMutedText
    val NightAccent = NeumorphicColors.GraphiteAccent
    val NightGlassFill = NeumorphicColors.GraphiteSurface
    val NightGlassFillFallback = NeumorphicColors.GraphiteSurface
    val NightGlassBorder = Color.Transparent
}

val DayVaultPalette = VaultGlassColors(
    isDark = false,
    background = NeumorphicColors.LightBackground,
    surface = NeumorphicColors.LightSurface,
    text = NeumorphicColors.LightText,
    mutedText = NeumorphicColors.LightMutedText,
    accent = NeumorphicColors.LightAccent,
    onAccent = NeumorphicColors.LightOnAccent,
    shadowDark = NeumorphicColors.LightShadowDark,
    shadowLight = NeumorphicColors.LightShadowLight,
    videosColor = NeumorphicColors.LightVideosColor,
    docsColor = NeumorphicColors.LightDocsColor,
    othersColor = NeumorphicColors.LightOthersColor,
    photosColor = NeumorphicColors.LightPhotosColor,
    viewerBlack = NeumorphicColors.ViewerFullScreenBlack,
    viewerContentLight = NeumorphicColors.LightOnAccent
)

val NightVaultPalette = VaultGlassColors(
    isDark = true,
    background = NeumorphicColors.GraphiteBackground,
    surface = NeumorphicColors.GraphiteSurface,
    text = NeumorphicColors.GraphiteText,
    mutedText = NeumorphicColors.GraphiteMutedText,
    accent = NeumorphicColors.GraphiteAccent,
    onAccent = NeumorphicColors.GraphiteOnAccent,
    shadowDark = NeumorphicColors.GraphiteShadowDark,
    shadowLight = NeumorphicColors.GraphiteShadowLight,
    videosColor = NeumorphicColors.GraphiteVideosColor,
    docsColor = NeumorphicColors.GraphiteDocsColor,
    othersColor = NeumorphicColors.GraphiteOthersColor,
    photosColor = NeumorphicColors.GraphitePhotosColor,
    viewerBlack = NeumorphicColors.ViewerFullScreenBlack,
    viewerContentLight = NeumorphicColors.GraphiteText
)

val DayMaterialColorScheme = lightColorScheme(
    primary = NeumorphicColors.LightAccent,
    onPrimary = NeumorphicColors.LightOnAccent,
    primaryContainer = NeumorphicColors.LightAccent.copy(alpha = 0.14f),
    onPrimaryContainer = NeumorphicColors.LightAccent,
    secondary = NeumorphicColors.LightVideosColor,
    onSecondary = NeumorphicColors.LightOnAccent,
    secondaryContainer = NeumorphicColors.LightSurface,
    onSecondaryContainer = NeumorphicColors.LightText,
    tertiary = NeumorphicColors.LightDocsColor,
    onTertiary = NeumorphicColors.LightOnAccent,
    tertiaryContainer = NeumorphicColors.LightSurface,
    onTertiaryContainer = NeumorphicColors.LightText,
    background = NeumorphicColors.LightBackground,
    onBackground = NeumorphicColors.LightText,
    surface = NeumorphicColors.LightSurface,
    onSurface = NeumorphicColors.LightText,
    surfaceVariant = Color(0xFFD5DCE7),
    onSurfaceVariant = NeumorphicColors.LightMutedText,
    surfaceContainerLowest = NeumorphicColors.LightBackground,
    surfaceContainerLow = NeumorphicColors.LightSurface,
    surfaceContainer = NeumorphicColors.LightSurface,
    surfaceContainerHigh = NeumorphicColors.LightSurface,
    surfaceContainerHighest = Color(0xFFD5DCE7),
    outline = Color.Transparent,
    outlineVariant = Color.Transparent,
    error = DayVaultPalette.errorTint,
    onError = NeumorphicColors.LightOnAccent,
    errorContainer = DayVaultPalette.errorContainer,
    onErrorContainer = DayVaultPalette.errorTint
)

val NightMaterialColorScheme = darkColorScheme(
    primary = NeumorphicColors.GraphiteAccent,
    onPrimary = NeumorphicColors.GraphiteOnAccent,
    primaryContainer = NeumorphicColors.GraphiteAccent.copy(alpha = 0.18f),
    onPrimaryContainer = NeumorphicColors.GraphiteAccent,
    secondary = NeumorphicColors.GraphiteVideosColor,
    onSecondary = NeumorphicColors.GraphiteOnAccent,
    secondaryContainer = NeumorphicColors.GraphiteSurface,
    onSecondaryContainer = NeumorphicColors.GraphiteText,
    tertiary = NeumorphicColors.GraphiteDocsColor,
    onTertiary = NeumorphicColors.GraphiteOnAccent,
    tertiaryContainer = NeumorphicColors.GraphiteSurface,
    onTertiaryContainer = NeumorphicColors.GraphiteText,
    background = NeumorphicColors.GraphiteBackground,
    onBackground = NeumorphicColors.GraphiteText,
    surface = NeumorphicColors.GraphiteSurface,
    onSurface = NeumorphicColors.GraphiteText,
    surfaceVariant = Color(0xFF272D37),
    onSurfaceVariant = NeumorphicColors.GraphiteMutedText,
    surfaceContainerLowest = NeumorphicColors.GraphiteBackground,
    surfaceContainerLow = NeumorphicColors.GraphiteSurface,
    surfaceContainer = NeumorphicColors.GraphiteSurface,
    surfaceContainerHigh = NeumorphicColors.GraphiteSurface,
    surfaceContainerHighest = Color(0xFF272D37),
    outline = Color.Transparent,
    outlineVariant = Color.Transparent,
    error = NightVaultPalette.errorTint,
    onError = NightVaultPalette.onAccent,
    errorContainer = NightVaultPalette.errorContainer,
    onErrorContainer = NightVaultPalette.errorTint
)

val LocalVaultColors = staticCompositionLocalOf { DayVaultPalette }
val LocalSmokyPalette = LocalVaultColors
