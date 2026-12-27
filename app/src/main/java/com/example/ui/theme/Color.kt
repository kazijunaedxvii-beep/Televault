package com.example.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

enum class SurfaceShadowStyle {
    NEUMORPHIC,
    SOFT,
    SUBTLE,
    NONE
}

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
    // Semantic flat/clean theme tokens (defaulted so Light Neumorphic remains identical)
    val isFlat: Boolean = false,
    val shadowStyle: SurfaceShadowStyle = SurfaceShadowStyle.NEUMORPHIC,
    val cardColor: Color = surface,
    val bottomNavColor: Color = surface,
    val activeNavColor: Color = accent,
    val toggleTrackColor: Color = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
    val borderSubtle: Color = Color.Transparent,
    // Compatibility aliases so existing callers seamlessly map to active theme tokens
    val surfaceElevated: Color = cardColor,
    val surfaceMuted: Color = if (isDark) Color(0xFF282D38) else Color(0xFFD5DCE7),
    val accentDim: Color = accent,
    val accentFill: Color = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
    val accentBorder: Color = Color.Transparent,
    val goldFill: Color = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
    val goldBorder: Color = Color.Transparent,
    val textPrimary: Color = text,
    val textSecondary: Color = mutedText,
    val textTertiary: Color = mutedText.copy(alpha = 0.80f),
    val glassFill: Color = cardColor,
    val glassFillStrong: Color = cardColor,
    val glassFillFallback: Color = cardColor,
    val glassBorder: Color = Color.Transparent,
    val glassTopHighlight: Color = if (isFlat) Color.Transparent else shadowLight,
    val glassTopEdge: Color = Color.Transparent,
    val glassBottomEdge: Color = Color.Transparent,
    val tileBorder: Color = Color.Transparent,
    val circlePrimary: Color = shadowDark,
    val circleSecondary: Color = shadowLight,
    val smokePrimary: Color = shadowDark,
    val smokeSecondary: Color = shadowLight,
    val scrim60: Color = if (isDark) Color(0xCC0D0F14) else Color(0xB8C3CCD9),
    val successDot: Color = Color(0xFF2FA5A9),
    val shadowColor: Color = shadowDark,
    val errorTint: Color = if (isDark) Color(0xFFE86B6B) else Color(0xFFC93B3B),
    val errorContainer: Color = if (isDark) Color(0xFF2B1E22) else Color(0xFFF3DFE0),
    val tileA: List<Color> = listOf(cardColor, cardColor),
    val tileB: List<Color> = listOf(cardColor, cardColor),
    val tileC: List<Color> = listOf(cardColor, cardColor)
)

typealias SmokyPalette = VaultGlassColors

object NeumorphicColors {
    // Light Neumorphic (kept exact and unchanged)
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

    // Shared flat theme semantic accent & category colors
    val FlatAccent = Color(0xFF4E95E7)
    val FlatOnAccent = Color(0xFF0E141B)
    val FlatPhotosColor = Color(0xFFBE3C5E)
    val FlatVideosColor = Color(0xFF498CF5)
    val FlatDocsColor = Color(0xFFF4D031)
    val FlatOthersColor = Color(0xFFF59638)

    // Pure Black (flat, no shadows)
    val PureBlackBackground = Color(0xFF000000)
    val PureBlackCard = Color(0xFF111214)
    val PureBlackBottomNav = Color(0xFF141519)
    val PureBlackText = Color(0xFFF2F3F7)
    val PureBlackSecondaryText = Color(0xFFC9CCD4)
    val PureBlackActiveNav = Color(0xFF6AA9F0)
    val PureBlackToggleTrack = Color(0xFF2C4765)
    val PureBlackMutedSurface = Color(0xFF1A1C21)
    val PureBlackSubtleBorder = Color(0xFF2A2D34)

    // Soft Light (flat, soft drop shadows)
    val SoftLightBackground = Color(0xFFEEF1F6)
    val SoftLightCard = Color(0xFFFFFFFF)
    val SoftLightBottomNav = Color(0xFFFFFFFF)
    val SoftLightText = Color(0xFF1A1C20)
    val SoftLightSecondaryText = Color(0xFF44474F)
    val SoftLightActiveNav = Color(0xFF1565C0)
    val SoftLightToggleTrack = Color(0xFFBCD6F7)
    val SoftLightMutedSurface = Color(0xFFE3E7EE)
    val SoftLightShadow = Color(0x1C1A1C20)

    // Midnight Dim (flat, subtle drop shadows)
    val MidnightDimBackground = Color(0xFF1C1F26)
    val MidnightDimCard = Color(0xFF21252E)
    val MidnightDimBottomNav = Color(0xFF252934)
    val MidnightDimText = Color(0xFFF2F3F7)
    val MidnightDimSecondaryText = Color(0xFFC9CCD4)
    val MidnightDimActiveNav = Color(0xFF6AA9F0)
    val MidnightDimToggleTrack = Color(0xFF2C4765)
    val MidnightDimMutedSurface = Color(0xFF2B303C)
    val MidnightDimShadow = Color(0x3D090B0F)

    // PEACE avatar fixed brand colors for the flat themes
    val PeaceAvatarBackground = Color(0xFF000000)
    val PeaceAvatarText = FlatOthersColor

    val ViewerFullScreenBlack = Color(0xFF000000)
}

/**
 * Compatibility overlay tokens aligned to Light Neumorphic and Midnight Dim palettes.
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

    val NightBackground = NeumorphicColors.MidnightDimBackground
    val NightSurface = NeumorphicColors.MidnightDimCard
    val NightTextPrimary = NeumorphicColors.MidnightDimText
    val NightTextSecondary = NeumorphicColors.MidnightDimSecondaryText
    val NightAccent = NeumorphicColors.FlatAccent
    val NightGlassFill = NeumorphicColors.MidnightDimCard
    val NightGlassFillFallback = NeumorphicColors.MidnightDimCard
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
    viewerContentLight = NeumorphicColors.LightOnAccent,
    isFlat = false,
    shadowStyle = SurfaceShadowStyle.NEUMORPHIC,
    cardColor = NeumorphicColors.LightSurface,
    bottomNavColor = NeumorphicColors.LightSurface,
    activeNavColor = NeumorphicColors.LightAccent,
    toggleTrackColor = NeumorphicColors.LightAccent.copy(alpha = 0.22f)
)

val SoftLightVaultPalette = VaultGlassColors(
    isDark = false,
    background = NeumorphicColors.SoftLightBackground,
    surface = NeumorphicColors.SoftLightCard,
    text = NeumorphicColors.SoftLightText,
    mutedText = NeumorphicColors.SoftLightSecondaryText,
    accent = NeumorphicColors.FlatAccent,
    onAccent = NeumorphicColors.FlatOnAccent,
    shadowDark = NeumorphicColors.SoftLightShadow,
    shadowLight = Color.Transparent,
    videosColor = NeumorphicColors.FlatVideosColor,
    docsColor = NeumorphicColors.FlatDocsColor,
    othersColor = NeumorphicColors.FlatOthersColor,
    photosColor = NeumorphicColors.FlatPhotosColor,
    viewerBlack = NeumorphicColors.ViewerFullScreenBlack,
    viewerContentLight = Color(0xFFFFFFFF),
    isFlat = true,
    shadowStyle = SurfaceShadowStyle.SOFT,
    cardColor = NeumorphicColors.SoftLightCard,
    bottomNavColor = NeumorphicColors.SoftLightBottomNav,
    activeNavColor = NeumorphicColors.SoftLightActiveNav,
    toggleTrackColor = NeumorphicColors.SoftLightToggleTrack,
    borderSubtle = Color.Transparent,
    surfaceMuted = NeumorphicColors.SoftLightMutedSurface
)

val MidnightDimVaultPalette = VaultGlassColors(
    isDark = true,
    background = NeumorphicColors.MidnightDimBackground,
    surface = NeumorphicColors.MidnightDimCard,
    text = NeumorphicColors.MidnightDimText,
    mutedText = NeumorphicColors.MidnightDimSecondaryText,
    accent = NeumorphicColors.FlatAccent,
    onAccent = NeumorphicColors.FlatOnAccent,
    shadowDark = NeumorphicColors.MidnightDimShadow,
    shadowLight = Color.Transparent,
    videosColor = NeumorphicColors.FlatVideosColor,
    docsColor = NeumorphicColors.FlatDocsColor,
    othersColor = NeumorphicColors.FlatOthersColor,
    photosColor = NeumorphicColors.FlatPhotosColor,
    viewerBlack = NeumorphicColors.ViewerFullScreenBlack,
    viewerContentLight = NeumorphicColors.MidnightDimText,
    isFlat = true,
    shadowStyle = SurfaceShadowStyle.SUBTLE,
    cardColor = NeumorphicColors.MidnightDimCard,
    bottomNavColor = NeumorphicColors.MidnightDimBottomNav,
    activeNavColor = NeumorphicColors.MidnightDimActiveNav,
    toggleTrackColor = NeumorphicColors.MidnightDimToggleTrack,
    borderSubtle = Color.Transparent,
    surfaceMuted = NeumorphicColors.MidnightDimMutedSurface,
    scrim60 = Color(0xCC0D1016)
)

val PureBlackVaultPalette = VaultGlassColors(
    isDark = true,
    background = NeumorphicColors.PureBlackBackground,
    surface = NeumorphicColors.PureBlackCard,
    text = NeumorphicColors.PureBlackText,
    mutedText = NeumorphicColors.PureBlackSecondaryText,
    accent = NeumorphicColors.FlatAccent,
    onAccent = NeumorphicColors.FlatOnAccent,
    shadowDark = Color.Transparent,
    shadowLight = Color.Transparent,
    videosColor = NeumorphicColors.FlatVideosColor,
    docsColor = NeumorphicColors.FlatDocsColor,
    othersColor = NeumorphicColors.FlatOthersColor,
    photosColor = NeumorphicColors.FlatPhotosColor,
    viewerBlack = NeumorphicColors.ViewerFullScreenBlack,
    viewerContentLight = NeumorphicColors.PureBlackText,
    isFlat = true,
    shadowStyle = SurfaceShadowStyle.NONE,
    cardColor = NeumorphicColors.PureBlackCard,
    bottomNavColor = NeumorphicColors.PureBlackBottomNav,
    activeNavColor = NeumorphicColors.PureBlackActiveNav,
    toggleTrackColor = NeumorphicColors.PureBlackToggleTrack,
    borderSubtle = NeumorphicColors.PureBlackSubtleBorder,
    surfaceMuted = NeumorphicColors.PureBlackMutedSurface,
    scrim60 = Color(0xCC000000)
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

val SoftLightMaterialColorScheme = lightColorScheme(
    primary = NeumorphicColors.FlatAccent,
    onPrimary = NeumorphicColors.FlatOnAccent,
    primaryContainer = NeumorphicColors.SoftLightToggleTrack,
    onPrimaryContainer = NeumorphicColors.SoftLightActiveNav,
    secondary = NeumorphicColors.FlatVideosColor,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = NeumorphicColors.SoftLightCard,
    onSecondaryContainer = NeumorphicColors.SoftLightText,
    tertiary = NeumorphicColors.FlatDocsColor,
    onTertiary = NeumorphicColors.SoftLightText,
    tertiaryContainer = NeumorphicColors.SoftLightCard,
    onTertiaryContainer = NeumorphicColors.SoftLightText,
    background = NeumorphicColors.SoftLightBackground,
    onBackground = NeumorphicColors.SoftLightText,
    surface = NeumorphicColors.SoftLightCard,
    onSurface = NeumorphicColors.SoftLightText,
    surfaceVariant = NeumorphicColors.SoftLightMutedSurface,
    onSurfaceVariant = NeumorphicColors.SoftLightSecondaryText,
    surfaceContainerLowest = NeumorphicColors.SoftLightBackground,
    surfaceContainerLow = NeumorphicColors.SoftLightCard,
    surfaceContainer = NeumorphicColors.SoftLightCard,
    surfaceContainerHigh = NeumorphicColors.SoftLightBottomNav,
    surfaceContainerHighest = NeumorphicColors.SoftLightMutedSurface,
    outline = Color.Transparent,
    outlineVariant = Color(0xFFE0E5EE),
    error = SoftLightVaultPalette.errorTint,
    onError = Color(0xFFFFFFFF),
    errorContainer = SoftLightVaultPalette.errorContainer,
    onErrorContainer = SoftLightVaultPalette.errorTint
)

val MidnightDimMaterialColorScheme = darkColorScheme(
    primary = NeumorphicColors.FlatAccent,
    onPrimary = NeumorphicColors.FlatOnAccent,
    primaryContainer = NeumorphicColors.MidnightDimToggleTrack,
    onPrimaryContainer = NeumorphicColors.MidnightDimActiveNav,
    secondary = NeumorphicColors.FlatVideosColor,
    onSecondary = NeumorphicColors.FlatOnAccent,
    secondaryContainer = NeumorphicColors.MidnightDimCard,
    onSecondaryContainer = NeumorphicColors.MidnightDimText,
    tertiary = NeumorphicColors.FlatDocsColor,
    onTertiary = NeumorphicColors.FlatOnAccent,
    tertiaryContainer = NeumorphicColors.MidnightDimCard,
    onTertiaryContainer = NeumorphicColors.MidnightDimText,
    background = NeumorphicColors.MidnightDimBackground,
    onBackground = NeumorphicColors.MidnightDimText,
    surface = NeumorphicColors.MidnightDimCard,
    onSurface = NeumorphicColors.MidnightDimText,
    surfaceVariant = NeumorphicColors.MidnightDimMutedSurface,
    onSurfaceVariant = NeumorphicColors.MidnightDimSecondaryText,
    surfaceContainerLowest = NeumorphicColors.MidnightDimBackground,
    surfaceContainerLow = NeumorphicColors.MidnightDimCard,
    surfaceContainer = NeumorphicColors.MidnightDimCard,
    surfaceContainerHigh = NeumorphicColors.MidnightDimBottomNav,
    surfaceContainerHighest = NeumorphicColors.MidnightDimMutedSurface,
    outline = Color.Transparent,
    outlineVariant = Color(0xFF2D3340),
    error = MidnightDimVaultPalette.errorTint,
    onError = Color(0xFFFFFFFF),
    errorContainer = MidnightDimVaultPalette.errorContainer,
    onErrorContainer = MidnightDimVaultPalette.errorTint
)

val PureBlackMaterialColorScheme = darkColorScheme(
    primary = NeumorphicColors.FlatAccent,
    onPrimary = NeumorphicColors.FlatOnAccent,
    primaryContainer = NeumorphicColors.PureBlackToggleTrack,
    onPrimaryContainer = NeumorphicColors.PureBlackActiveNav,
    secondary = NeumorphicColors.FlatVideosColor,
    onSecondary = NeumorphicColors.FlatOnAccent,
    secondaryContainer = NeumorphicColors.PureBlackCard,
    onSecondaryContainer = NeumorphicColors.PureBlackText,
    tertiary = NeumorphicColors.FlatDocsColor,
    onTertiary = NeumorphicColors.FlatOnAccent,
    tertiaryContainer = NeumorphicColors.PureBlackCard,
    onTertiaryContainer = NeumorphicColors.PureBlackText,
    background = NeumorphicColors.PureBlackBackground,
    onBackground = NeumorphicColors.PureBlackText,
    surface = NeumorphicColors.PureBlackCard,
    onSurface = NeumorphicColors.PureBlackText,
    surfaceVariant = NeumorphicColors.PureBlackMutedSurface,
    onSurfaceVariant = NeumorphicColors.PureBlackSecondaryText,
    surfaceContainerLowest = NeumorphicColors.PureBlackBackground,
    surfaceContainerLow = NeumorphicColors.PureBlackCard,
    surfaceContainer = NeumorphicColors.PureBlackCard,
    surfaceContainerHigh = NeumorphicColors.PureBlackBottomNav,
    surfaceContainerHighest = NeumorphicColors.PureBlackMutedSurface,
    outline = Color.Transparent,
    outlineVariant = NeumorphicColors.PureBlackSubtleBorder,
    error = PureBlackVaultPalette.errorTint,
    onError = Color(0xFFFFFFFF),
    errorContainer = PureBlackVaultPalette.errorContainer,
    onErrorContainer = PureBlackVaultPalette.errorTint
)

val LocalVaultColors = staticCompositionLocalOf { DayVaultPalette }
val LocalSmokyPalette = LocalVaultColors
