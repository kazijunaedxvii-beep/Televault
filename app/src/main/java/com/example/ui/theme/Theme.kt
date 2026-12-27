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
    SYSTEM(
        displayName = "System",
        description = "Light Neumorphic or Midnight Dim"
    ),
    LIGHT(
        displayName = "Light Neumorphic",
        description = "Soft raised neumorphic look"
    ),
    SOFT_LIGHT(
        displayName = "Soft Light",
        description = "Clean flat white cards, soft shadow"
    ),
    MIDNIGHT_DIM(
        displayName = "Midnight Dim",
        description = "Dim slate cards, subtle shadow"
    ),
    PURE_BLACK(
        displayName = "Pure Black",
        description = "True black OLED, zero shadows"
    );

    fun resolve(systemIsDark: Boolean): ThemePreference = when (this) {
        SYSTEM -> if (systemIsDark) MIDNIGHT_DIM else LIGHT
        else -> this
    }

    fun isDarkResolvedNonCompose(systemIsDark: Boolean): Boolean = when (resolve(systemIsDark)) {
        MIDNIGHT_DIM, PURE_BLACK -> true
        LIGHT, SOFT_LIGHT, SYSTEM -> false
    }

    companion object {
        /**
         * Parses stored theme names and migrates legacy Dark Neumorphic ("DARK") users
         * seamlessly to [MIDNIGHT_DIM] without crashing.
         */
        fun fromStoredValue(raw: String?): ThemePreference = when (raw?.trim()?.uppercase()) {
            "DARK", "DARK_NEUMORPHIC", "GRAPHITE", "GRAPHITE_DARK", "MIDNIGHT_DIM" -> MIDNIGHT_DIM
            "PURE_BLACK", "BLACK", "AMOLED" -> PURE_BLACK
            "SOFT_LIGHT" -> SOFT_LIGHT
            "LIGHT", "LIGHT_NEUMORPHIC" -> LIGHT
            "SYSTEM", null, "" -> SYSTEM
            else -> SYSTEM
        }

        fun isLegacyDarkValue(raw: String?): Boolean = when (raw?.trim()?.uppercase()) {
            "DARK", "DARK_NEUMORPHIC", "GRAPHITE", "GRAPHITE_DARK" -> true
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
        ThemePreference.SOFT_LIGHT -> SoftLightVaultPalette
        ThemePreference.MIDNIGHT_DIM -> MidnightDimVaultPalette
        ThemePreference.LIGHT, ThemePreference.SYSTEM -> DayVaultPalette
    }

fun neumorphPaletteFor(theme: ThemePreference, systemIsDark: Boolean): NeumorphColors =
    when (theme.resolve(systemIsDark)) {
        ThemePreference.PURE_BLACK -> PureBlackNeumorphColors
        ThemePreference.SOFT_LIGHT -> SoftLightNeumorphColors
        ThemePreference.MIDNIGHT_DIM -> MidnightDimNeumorphColors
        ThemePreference.LIGHT, ThemePreference.SYSTEM -> LightNeumorphColors
    }

fun materialColorSchemeFor(theme: ThemePreference, systemIsDark: Boolean): ColorScheme =
    when (theme.resolve(systemIsDark)) {
        ThemePreference.PURE_BLACK -> PureBlackMaterialColorScheme
        ThemePreference.SOFT_LIGHT -> SoftLightMaterialColorScheme
        ThemePreference.MIDNIGHT_DIM -> MidnightDimMaterialColorScheme
        ThemePreference.LIGHT, ThemePreference.SYSTEM -> DayMaterialColorScheme
    }

val RobotoBoldFontFamily = FontFamily(
    Font(
        resId = R.font.roboto_bold,
        weight = FontWeight.Bold
    )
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
                tileColor = TeleVaultBrandColors.Background,
                darkShadowColor = TeleVaultBrandColors.ShadowDark,
                lightShadowColor = TeleVaultBrandColors.ShadowLight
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
                color = if (useFlatBadge || isDarkTheme) colors.text else TeleVaultBrandColors.Title,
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
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleLarge = TextStyle(
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodySmall = TextStyle(
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = RobotoBoldFontFamily,
        fontWeight = FontWeight.Bold,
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
 * - Light Neumorphic (kept unchanged)
 * - Soft Light (flat white cards, soft shadow)
 * - Midnight Dim (flat dim slate cards, subtle shadow)
 * - Pure Black (flat true black OLED, zero shadow)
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

    object Light {
        val Background: Color = NeumorphicColors.LightBackground
        val Surface: Color = NeumorphicColors.LightSurface
        val Text: Color = NeumorphicColors.LightText
        val MutedText: Color = NeumorphicColors.LightMutedText
        val Accent: Color = NeumorphicColors.LightAccent
        val OnAccent: Color = NeumorphicColors.LightOnAccent
        val ShadowDark: Color = NeumorphicColors.LightShadowDark
        val ShadowLight: Color = NeumorphicColors.LightShadowLight
        val VideosColor: Color = NeumorphicColors.LightVideosColor
        val DocsColor: Color = NeumorphicColors.LightDocsColor
        val OthersColor: Color = NeumorphicColors.LightOthersColor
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
        themePreference: ThemePreference = ThemePreference.SYSTEM,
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
    themePreference: ThemePreference = ThemePreference.SYSTEM,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) = TeleVaultTheme(
    themePreference = themePreference,
    dynamicColor = dynamicColor,
    content = content
)
