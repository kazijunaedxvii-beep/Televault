package com.example.ui.theme

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R

enum class ThemePreference(
    val displayName: String,
    val description: String
) {
    PURE_BLACK(
        displayName = "Black",
        description = "True black OLED, zero shadows"
    ),
    MIDNIGHT_DIM(
        displayName = "Midnight Dim",
        description = "Dim slate cards, subtle shadow"
    ),
    SOFT_LIGHT(
        displayName = "Soft Light",
        description = "Clean flat white cards, soft shadow"
    );

    fun resolve(@Suppress("UNUSED_PARAMETER") systemIsDark: Boolean): ThemePreference = this

    fun isDarkResolvedNonCompose(@Suppress("UNUSED_PARAMETER") systemIsDark: Boolean): Boolean = when (this) {
        PURE_BLACK, MIDNIGHT_DIM -> true
        SOFT_LIGHT -> false
    }

    companion object {
        /**
         * Parses stored theme names and migrates removed themes ("LIGHT", "LIGHT_NEUMORPHIC",
         * "SYSTEM") safely to [PURE_BLACK] and legacy Dark Neumorphic ("DARK") to [MIDNIGHT_DIM].
         */
        fun fromStoredValue(raw: String?): ThemePreference = when (raw?.trim()?.uppercase()) {
            "PURE_BLACK", "BLACK", "AMOLED" -> PURE_BLACK
            "DARK", "DARK_NEUMORPHIC", "GRAPHITE", "GRAPHITE_DARK", "MIDNIGHT_DIM" -> MIDNIGHT_DIM
            "SOFT_LIGHT" -> SOFT_LIGHT
            "LIGHT", "LIGHT_NEUMORPHIC", "SYSTEM", null, "" -> PURE_BLACK
            else -> PURE_BLACK
        }

        fun isLegacyDarkValue(raw: String?): Boolean = when (raw?.trim()?.uppercase()) {
            "DARK", "DARK_NEUMORPHIC", "GRAPHITE", "GRAPHITE_DARK" -> true
            else -> false
        }

        fun isLegacyLightOrSystemValue(raw: String?): Boolean = when (raw?.trim()?.uppercase()) {
            "LIGHT", "LIGHT_NEUMORPHIC", "SYSTEM" -> true
            else -> false
        }
    }
}

@Composable
fun ThemePreference.isDarkResolved(): Boolean =
    isDarkResolvedNonCompose(isSystemInDarkTheme())

@Composable
fun ThemePreference.resolveCurrent(): ThemePreference =
    resolve(isSystemInDarkTheme())

fun vaultPaletteFor(theme: ThemePreference, systemIsDark: Boolean): VaultGlassColors =
    when (theme.resolve(systemIsDark)) {
        ThemePreference.PURE_BLACK -> PureBlackVaultPalette
        ThemePreference.MIDNIGHT_DIM -> MidnightDimVaultPalette
        ThemePreference.SOFT_LIGHT -> SoftLightVaultPalette
    }

fun neumorphPaletteFor(theme: ThemePreference, systemIsDark: Boolean): NeumorphColors =
    when (theme.resolve(systemIsDark)) {
        ThemePreference.PURE_BLACK -> PureBlackNeumorphColors
        ThemePreference.MIDNIGHT_DIM -> MidnightDimNeumorphColors
        ThemePreference.SOFT_LIGHT -> SoftLightNeumorphColors
    }

fun materialColorSchemeFor(theme: ThemePreference, systemIsDark: Boolean): ColorScheme =
    when (theme.resolve(systemIsDark)) {
        ThemePreference.PURE_BLACK -> PureBlackMaterialColorScheme
        ThemePreference.MIDNIGHT_DIM -> MidnightDimMaterialColorScheme
        ThemePreference.SOFT_LIGHT -> SoftLightMaterialColorScheme
    }

/**
 * Unified app-wide Roboto font family backed by explicit static TTF resources
 * in `res/font/` so OEM system font skins never alter TeleVault typography.
 */
val RobotoFontFamily = FontFamily(
    Font(resId = R.font.roboto_light, weight = FontWeight.Thin),
    Font(resId = R.font.roboto_light, weight = FontWeight.ExtraLight),
    Font(resId = R.font.roboto_light, weight = FontWeight.Light),
    Font(resId = R.font.roboto_regular, weight = FontWeight.Normal),
    Font(resId = R.font.roboto_medium, weight = FontWeight.Medium),
    Font(resId = R.font.roboto_bold, weight = FontWeight.SemiBold),
    Font(resId = R.font.roboto_bold, weight = FontWeight.Bold),
    Font(resId = R.font.roboto_bold, weight = FontWeight.ExtraBold),
    Font(resId = R.font.roboto_bold, weight = FontWeight.Black)
)

/**
 * Bold-pinned Roboto family using the exact same static `roboto_bold.ttf`
 * so existing callers that omit an explicit `fontWeight` stay Roboto Bold
 * with zero synthetic bolding.
 */
val RobotoBoldFontFamily = FontFamily(
    Font(resId = R.font.roboto_bold, weight = FontWeight.Normal),
    Font(resId = R.font.roboto_bold, weight = FontWeight.Medium),
    Font(resId = R.font.roboto_bold, weight = FontWeight.SemiBold),
    Font(resId = R.font.roboto_bold, weight = FontWeight.Bold),
    Font(resId = R.font.roboto_bold, weight = FontWeight.ExtraBold),
    Font(resId = R.font.roboto_bold, weight = FontWeight.Black)
)

val RobotoLightFontFamily = FontFamily(
    Font(resId = R.font.roboto_light, weight = FontWeight.Thin),
    Font(resId = R.font.roboto_light, weight = FontWeight.ExtraLight),
    Font(resId = R.font.roboto_light, weight = FontWeight.Light),
    Font(resId = R.font.roboto_light, weight = FontWeight.Normal)
)

@Composable
fun TeleVaultBrandLogo(
    isDarkTheme: Boolean,
    showTitle: Boolean = true,
    badgeSize: Dp = 38.dp,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val useFlatBadge = colors.isFlat
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
    ) {
        if (useFlatBadge) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(badgeSize)
                    .clip(RoundedCornerShape(badgeSize * 0.30f))
                    .background(colors.accent)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowUpward,
                    contentDescription = "TeleVault logo",
                    tint = colors.onAccent,
                    modifier = Modifier.size(badgeSize * 0.56f)
                )
            }
        } else {
            TeleVaultLogoMark(
                size = badgeSize,
                showShadow = !isDarkTheme,
                tileColor = colors.background,
                darkShadowColor = colors.shadowDark,
                lightShadowColor = colors.shadowLight
            )
        }
        if (showTitle) {
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "TeleVault",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                letterSpacing = (-0.4).sp,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

val LocalInsideRaisedSurface = compositionLocalOf { false }

object VaultThemeTokens {
    val TileRadius = 12.dp
    val CardRadius = 20.dp
    val ChipRadius = 999.dp
    val NavPillRadius = 28.dp
}

val VaultTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp
    ),
    displayMedium = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.4).sp
    ),
    displaySmall = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.3).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleLarge = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodySmall = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = RobotoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.1.sp
    )
)

val VaultShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(VaultThemeTokens.TileRadius),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(VaultThemeTokens.CardRadius),
    extraLarge = RoundedCornerShape(VaultThemeTokens.NavPillRadius)
)

/**
 * Single source of truth for TeleVault design tokens:
 * - Black (default flat true black OLED, zero shadow)
 * - Midnight Dim (flat dim slate cards, subtle shadow)
 * - Soft Light (flat white cards, soft shadow)
 */
object TeleVaultTheme {
    object Radii {
        val Card: Dp = 20.dp
        val IconWell: Dp = 12.dp
        val Thumbnail: Dp = 12.dp
        val NavBar: Dp = 28.dp
        val Pill: Dp = 999.dp
        val PieSegmentCorner: Dp = 16.dp
    }

    object Spacing {
        val ScreenSide: Dp = 20.dp
        val SectionGap: Dp = 14.dp
        val CardPadding: Dp = 16.dp
    }

    object Shadows {
        val RaisedOffset: Dp = 3.dp
        val RaisedBlur: Dp = 7.dp
        val TileOffset: Dp = 2.dp
        val TileBlur: Dp = 4.dp
        val PressedOffset: Dp = 3.dp
        val PressedBlur: Dp = 7.dp
        val TilePressedOffset: Dp = 2.dp
        val TilePressedBlur: Dp = 4.dp
        val PieOuterOffset: Dp = 3.dp
        val PieOuterBlur: Dp = 7.dp
        val PieTrackOffset: Dp = 3.dp
        val PieTrackBlur: Dp = 7.dp
        val PieCentreOffset: Dp = 2.dp
        val PieCentreBlur: Dp = 4.dp
    }

    object SoftLight {
        val Background: Color = NeumorphicColors.SoftLightBackground
        val Card: Color = NeumorphicColors.SoftLightCard
        val BottomNav: Color = NeumorphicColors.SoftLightBottomNav
        val Text: Color = NeumorphicColors.SoftLightText
        val SecondaryText: Color = NeumorphicColors.SoftLightSecondaryText
        val ActiveNav: Color = NeumorphicColors.SoftLightActiveNav
        val ToggleTrack: Color = NeumorphicColors.SoftLightToggleTrack
        val Accent: Color = NeumorphicColors.FlatAccent
    }

    object MidnightDim {
        val Background: Color = NeumorphicColors.MidnightDimBackground
        val Card: Color = NeumorphicColors.MidnightDimCard
        val BottomNav: Color = NeumorphicColors.MidnightDimBottomNav
        val Text: Color = NeumorphicColors.MidnightDimText
        val SecondaryText: Color = NeumorphicColors.MidnightDimSecondaryText
        val ActiveNav: Color = NeumorphicColors.MidnightDimActiveNav
        val ToggleTrack: Color = NeumorphicColors.MidnightDimToggleTrack
        val Accent: Color = NeumorphicColors.FlatAccent
    }

    object PureBlack {
        val Background: Color = NeumorphicColors.PureBlackBackground
        val Card: Color = NeumorphicColors.PureBlackCard
        val BottomNav: Color = NeumorphicColors.PureBlackBottomNav
        val Text: Color = NeumorphicColors.PureBlackText
        val SecondaryText: Color = NeumorphicColors.PureBlackSecondaryText
        val ActiveNav: Color = NeumorphicColors.PureBlackActiveNav
        val ToggleTrack: Color = NeumorphicColors.PureBlackToggleTrack
        val Accent: Color = NeumorphicColors.FlatAccent
    }

    // Viewer/Player chrome overlay tokens
    object Night {
        val Canvas: Color = LiquidGlassColors.NightBackground
        val GlassFill: Color = LiquidGlassColors.NightGlassFill
        val GlassFillFallback: Color = LiquidGlassColors.NightGlassFillFallback
        val GlassBorder: Color = LiquidGlassColors.NightGlassBorder
        val Content: Color = LiquidGlassColors.NightTextPrimary
        val ContentSecondary: Color = LiquidGlassColors.NightTextSecondary
        val Accent: Color = LiquidGlassColors.NightAccent
    }

    object Day {
        val Canvas: Color = LiquidGlassColors.DayBackground
        val GlassFill: Color = LiquidGlassColors.DayGlassFill
        val GlassFillFallback: Color = LiquidGlassColors.DayGlassFillFallback
        val GlassBorder: Color = LiquidGlassColors.DayGlassBorder
        val Content: Color = LiquidGlassColors.DayTextPrimary
        val ContentSecondary: Color = LiquidGlassColors.DayTextSecondary
        val Accent: Color = LiquidGlassColors.DayAccent
    }

    // Dedicated paper plane transfer animation tokens (does not alter existing palettes)
    object PaperPlaneTransfer {
        val Accent: Color = Color(0xFF4A93E6)
        val Success: Color = Color(0xFF5ADC8C)

        val DarkSurface: Color = Color(0xFF0E1115)
        val DarkBorder: Color = Color(0xFF2D3642)
        val DarkText: Color = Color(0xFFFFFFFF)
        val DarkWingTop: Color = Color(0xFFE1EEFF)
        val DarkWingBottom: Color = Color(0xFF96C3F8)

        val LightSurface: Color = Color(0xFFFFFFFF)
        val LightBorder: Color = Color(0xFFD0D8E4)
        val LightText: Color = Color(0xFF181E28)
        val LightWingTop: Color = Color(0xFF4A93E6)
        val LightWingBottom: Color = Color(0xFF82B6F0)
    }

    data class PaperPlaneColors(
        val accent: Color,
        val success: Color,
        val error: Color,
        val surface: Color,
        val border: Color,
        val text: Color,
        val wingTop: Color,
        val wingBottom: Color,
        val fold: Color
    )

    fun paperPlaneColorsFor(
        colors: VaultGlassColors,
        themePreference: ThemePreference? = null
    ): PaperPlaneColors = when {
        themePreference == ThemePreference.PURE_BLACK || themePreference == ThemePreference.MIDNIGHT_DIM -> {
            PaperPlaneColors(
                accent = PaperPlaneTransfer.Accent,
                success = PaperPlaneTransfer.Success,
                error = colors.errorTint,
                surface = PaperPlaneTransfer.DarkSurface,
                border = PaperPlaneTransfer.DarkBorder,
                text = PaperPlaneTransfer.DarkText,
                wingTop = PaperPlaneTransfer.DarkWingTop,
                wingBottom = PaperPlaneTransfer.DarkWingBottom,
                fold = PaperPlaneTransfer.Accent
            )
        }
        themePreference == ThemePreference.SOFT_LIGHT -> {
            PaperPlaneColors(
                accent = PaperPlaneTransfer.Accent,
                success = PaperPlaneTransfer.Success,
                error = colors.errorTint,
                surface = PaperPlaneTransfer.LightSurface,
                border = PaperPlaneTransfer.LightBorder,
                text = PaperPlaneTransfer.LightText,
                wingTop = PaperPlaneTransfer.LightWingTop,
                wingBottom = PaperPlaneTransfer.LightWingBottom,
                fold = PaperPlaneTransfer.Accent
            )
        }
        colors.isDark -> PaperPlaneColors(
            accent = PaperPlaneTransfer.Accent,
            success = PaperPlaneTransfer.Success,
            error = colors.errorTint,
            surface = PaperPlaneTransfer.DarkSurface,
            border = if (colors.borderSubtle.alpha > 0.05f) colors.borderSubtle else PaperPlaneTransfer.DarkBorder,
            text = PaperPlaneTransfer.DarkText,
            wingTop = PaperPlaneTransfer.DarkWingTop,
            wingBottom = PaperPlaneTransfer.DarkWingBottom,
            fold = PaperPlaneTransfer.Accent
        )
        else -> PaperPlaneColors(
            accent = PaperPlaneTransfer.Accent,
            success = PaperPlaneTransfer.Success,
            error = colors.errorTint,
            surface = PaperPlaneTransfer.LightSurface,
            border = if (colors.borderSubtle.alpha > 0.05f) colors.borderSubtle else PaperPlaneTransfer.LightBorder,
            text = PaperPlaneTransfer.LightText,
            wingTop = PaperPlaneTransfer.LightWingTop,
            wingBottom = PaperPlaneTransfer.LightWingBottom,
            fold = PaperPlaneTransfer.Accent
        )
    }

    val GlassBorderWidth: Dp = 0.dp
    val PillCornerRadius: Dp = 999.dp
    val SheetCornerRadius: Dp = 20.dp
    val ChipCornerRadius: Dp = 16.dp
    const val FadeDurationMs: Int = 200
    val ActionLabelSize = 11.sp
    val ActionLabelStyle: TextStyle = VaultTypography.labelSmall
    val ChromeAutoHideDelayMs: Long = 3_000L

    val colors: VaultGlassColors
        @Composable
        get() = LocalVaultColors.current

    val neumorphColors: NeumorphColors
        @Composable
        get() = LocalNeumorphColors.current

    fun supportsNativeBlur(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    operator fun invoke(
        themePreference: ThemePreference = ThemePreference.PURE_BLACK,
        @Suppress("UNUSED_PARAMETER") dynamicColor: Boolean = false,
        content: @Composable () -> Unit
    ) {
        val systemIsDark = isSystemInDarkTheme()
        val animationsEnabled = rememberSystemAnimationsEnabled()
        val targetPalette = vaultPaletteFor(themePreference, systemIsDark)
        val targetNeumorph = neumorphPaletteFor(themePreference, systemIsDark)
        val colorScheme = materialColorSchemeFor(themePreference, systemIsDark)

        val colorSpec = remember(animationsEnabled) {
            tween<Color>(
                durationMillis = if (animationsEnabled) TeleVaultMotion.ThemeSwitchMs else 0,
                easing = TeleVaultMotion.DefaultEasing
            )
        }
        val animatedBg by animateColorAsState(targetPalette.background, colorSpec, label = "tv_bg")
        val animatedSurface by animateColorAsState(targetPalette.surface, colorSpec, label = "tv_surface")
        val animatedCard by animateColorAsState(targetPalette.cardColor, colorSpec, label = "tv_card")
        val animatedBottomNav by animateColorAsState(targetPalette.bottomNavColor, colorSpec, label = "tv_nav")
        val animatedText by animateColorAsState(targetPalette.text, colorSpec, label = "tv_text")
        val animatedMuted by animateColorAsState(targetPalette.mutedText, colorSpec, label = "tv_muted")
        val animatedAccent by animateColorAsState(targetPalette.accent, colorSpec, label = "tv_accent")
        val animatedOnAccent by animateColorAsState(targetPalette.onAccent, colorSpec, label = "tv_on_accent")
        val animatedActiveNav by animateColorAsState(targetPalette.activeNavColor, colorSpec, label = "tv_active_nav")
        val animatedToggleTrack by animateColorAsState(targetPalette.toggleTrackColor, colorSpec, label = "tv_toggle_track")
        val animatedShadowDark by animateColorAsState(targetPalette.shadowDark, colorSpec, label = "tv_sd")
        val animatedShadowLight by animateColorAsState(targetPalette.shadowLight, colorSpec, label = "tv_sl")
        val animatedMutedSurface by animateColorAsState(targetPalette.surfaceMuted, colorSpec, label = "tv_muted_surf")
        val animatedBorderSubtle by animateColorAsState(targetPalette.borderSubtle, colorSpec, label = "tv_border")

        val palette = if (animationsEnabled) {
            targetPalette.copy(
                background = animatedBg,
                surface = animatedSurface,
                cardColor = animatedCard,
                surfaceElevated = animatedCard,
                bottomNavColor = animatedBottomNav,
                text = animatedText,
                textPrimary = animatedText,
                mutedText = animatedMuted,
                textSecondary = animatedMuted,
                textTertiary = animatedMuted.copy(alpha = 0.80f),
                accent = animatedAccent,
                accentDim = animatedAccent,
                onAccent = animatedOnAccent,
                activeNavColor = animatedActiveNav,
                toggleTrackColor = animatedToggleTrack,
                shadowDark = animatedShadowDark,
                shadowLight = animatedShadowLight,
                surfaceMuted = animatedMutedSurface,
                borderSubtle = animatedBorderSubtle,
                glassFill = animatedCard,
                glassFillStrong = animatedCard,
                glassFillFallback = animatedCard,
                tileA = listOf(animatedCard, animatedCard),
                tileB = listOf(animatedCard, animatedCard),
                tileC = listOf(animatedCard, animatedCard)
            )
        } else {
            targetPalette
        }
        val neumorphPalette = if (animationsEnabled) {
            targetNeumorph.copy(
                bg = animatedBg,
                surface = animatedCard,
                text = animatedText,
                muted = animatedMuted,
                accent = animatedAccent,
                button = animatedAccent,
                buttonText = animatedOnAccent,
                shadowDark = animatedShadowDark,
                shadowLight = animatedShadowLight,
                mutedSurface = animatedMutedSurface
            )
        } else {
            targetNeumorph
        }
        val rippleConfig = remember(targetPalette.accent) {
            RippleConfiguration(color = targetPalette.accent)
        }

        CompositionLocalProvider(
            LocalAnimationsEnabled provides animationsEnabled,
            LocalVaultColors provides palette,
            LocalNeumorphColors provides neumorphPalette,
            LocalRippleConfiguration provides rippleConfig
        ) {
            MaterialTheme(
                colorScheme = colorScheme,
                typography = VaultTypography,
                shapes = VaultShapes
            ) {
                CompositionLocalProvider(
                    LocalTextStyle provides VaultTypography.bodyMedium,
                    content = content
                )
            }
        }
    }
}

/**
 * Compatibility modifier: renders raised container respecting active theme shadow style.
 */
@Composable
fun Modifier.glass(
    cornerRadius: Dp = VaultThemeTokens.CardRadius,
    fillColor: Color? = null,
    @Suppress("UNUSED_PARAMETER") elevation: Dp = 0.dp
): Modifier {
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val colors = TeleVaultTheme.colors
    val resolvedFill = if (fillColor != null && fillColor.alpha >= 0.9f) {
        Color(fillColor.red, fillColor.green, fillColor.blue, 1f)
    } else if (fillColor != null && fillColor != colors.surface && fillColor != colors.cardColor && fillColor != colors.background) {
        fillColor
    } else {
        colors.cardColor
    }
    return this
        .neuRaised(
            shape = shape,
            fillColor = resolvedFill,
            shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
            blurRadius = TeleVaultTheme.Shadows.RaisedBlur
        )
        .clip(shape)
}

/**
 * Compatibility modifier: renders inset/well container respecting active theme style.
 */
@Composable
fun Modifier.glassTile(
    @Suppress("UNUSED_PARAMETER") variantIndex: Int = 0,
    cornerRadius: Dp = VaultThemeTokens.TileRadius
): Modifier {
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val colors = TeleVaultTheme.colors
    return this.neuPressed(
        shape = shape,
        fillColor = if (colors.isFlat) colors.surfaceMuted else colors.surface,
        shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
        blurRadius = TeleVaultTheme.Shadows.PressedBlur
    )
}

@Composable
fun GlassChip(
    text: String,
    modifier: Modifier = Modifier,
    dotColor: Color? = null
) {
    val colors = TeleVaultTheme.colors
    NeuSurface(
        shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
        pressed = false,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = colors.text
            )
        }
    }
}

@Composable
fun VaultDial(
    size: Dp = 28.dp,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Canvas(modifier = modifier.size(size)) {
        val outerRadius = this.size.minDimension / 2f
        val outerStrokePx = 1.4.dp.toPx()
        val tickStrokePx = 1.4.dp.toPx()
        val dashOn = 1.8.dp.toPx()
        val dashOff = 2.6.dp.toPx()

        drawCircle(
            color = colors.accent,
            radius = (outerRadius - outerStrokePx / 2f).coerceAtLeast(1f),
            style = Stroke(width = outerStrokePx)
        )
        drawCircle(
            color = colors.accent.copy(alpha = 0.72f),
            radius = (outerRadius * 0.68f).coerceAtLeast(1f),
            style = Stroke(
                width = tickStrokePx,
                cap = StrokeCap.Butt,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashOn, dashOff), 0f)
            )
        )
        drawCircle(
            color = colors.accent,
            radius = (outerRadius * 0.16f).coerceAtLeast(1.8.dp.toPx())
        )
    }
}

@Composable
fun DialButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Upload"
) {
    val colors = TeleVaultTheme.colors
    NeuCircleButton(
        onClick = onClick,
        contentDescription = contentDescription,
        isAccent = true,
        size = 62.dp,
        modifier = modifier
    ) {
        Icon(
            imageVector = Icons.Rounded.ArrowUpward,
            contentDescription = null,
            tint = colors.onAccent,
            modifier = Modifier.size(26.dp)
        )
    }
}

@Composable
fun VaultBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) = LiquidGlassBackdrop(modifier = modifier, content = content)

@Composable
fun SmokyBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) = LiquidGlassBackdrop(modifier = modifier, content = content)

@Composable
fun SmokyGlassTheme(
    themePreference: ThemePreference = ThemePreference.PURE_BLACK,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) = TeleVaultTheme(
    themePreference = themePreference,
    dynamicColor = dynamicColor,
    content = content
)
