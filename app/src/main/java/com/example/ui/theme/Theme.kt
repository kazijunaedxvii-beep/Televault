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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R

enum class ThemePreference {
    SYSTEM,
    LIGHT,
    DARK
}

@Composable
fun ThemePreference.isDarkResolved(): Boolean = when (this) {
    ThemePreference.SYSTEM -> isSystemInDarkTheme()
    ThemePreference.LIGHT -> false
    ThemePreference.DARK -> true
}

val RobotoBoldFontFamily = FontFamily(
    Font(
        resId = R.font.roboto_bold,
        weight = FontWeight.Bold
    )
)

@Composable
fun TeleVaultBrandLogo(
    @Suppress("UNUSED_PARAMETER") isDarkTheme: Boolean,
    showTitle: Boolean = true,
    badgeSize: Dp = 38.dp,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(badgeSize)
                .neuRaised(
                    shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell),
                    fillColor = colors.accent,
                    shadowOffset = TeleVaultTheme.Shadows.TileOffset,
                    blurRadius = TeleVaultTheme.Shadows.TileBlur
                )
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_televault_notification),
                contentDescription = "TeleVault logo",
                tint = colors.onAccent,
                modifier = Modifier.size(badgeSize * 0.58f)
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
 * - Soft Neumorphic Light (#E6EBF2 / #EBEFF5) and Dark (#1B1F26 / #20252D) tokens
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

    object Dark {
        val Background: Color = NeumorphicColors.GraphiteBackground
        val Surface: Color = NeumorphicColors.GraphiteSurface
        val Text: Color = NeumorphicColors.GraphiteText
        val MutedText: Color = NeumorphicColors.GraphiteMutedText
        val Accent: Color = NeumorphicColors.GraphiteAccent
        val OnAccent: Color = NeumorphicColors.GraphiteOnAccent
        val ShadowDark: Color = NeumorphicColors.GraphiteShadowDark
        val ShadowLight: Color = NeumorphicColors.GraphiteShadowLight
        val VideosColor: Color = NeumorphicColors.GraphiteVideosColor
        val DocsColor: Color = NeumorphicColors.GraphiteDocsColor
        val OthersColor: Color = NeumorphicColors.GraphiteOthersColor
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
        val isDark = themePreference.isDarkResolved()
        val animationsEnabled = rememberSystemAnimationsEnabled()
        val targetPalette = if (isDark) NightVaultPalette else DayVaultPalette
        val targetNeumorph = if (isDark) DarkNeumorphColors else LightNeumorphColors
        val colorScheme = if (isDark) NightMaterialColorScheme else DayMaterialColorScheme

        val colorSpec = remember(animationsEnabled) {
            tween<Color>(
                durationMillis = if (animationsEnabled) TeleVaultMotion.ThemeSwitchMs else 0,
                easing = TeleVaultMotion.DefaultEasing
            )
        }
        val animatedBg by animateColorAsState(targetPalette.background, colorSpec, label = "tv_bg")
        val animatedSurface by animateColorAsState(targetPalette.surface, colorSpec, label = "tv_surface")
        val animatedText by animateColorAsState(targetPalette.text, colorSpec, label = "tv_text")
        val animatedMuted by animateColorAsState(targetPalette.mutedText, colorSpec, label = "tv_muted")
        val animatedAccent by animateColorAsState(targetPalette.accent, colorSpec, label = "tv_accent")
        val animatedShadowDark by animateColorAsState(targetPalette.shadowDark, colorSpec, label = "tv_sd")
        val animatedShadowLight by animateColorAsState(targetPalette.shadowLight, colorSpec, label = "tv_sl")

        val palette = if (animationsEnabled) {
            targetPalette.copy(
                background = animatedBg,
                surface = animatedSurface,
                text = animatedText,
                mutedText = animatedMuted,
                accent = animatedAccent,
                shadowDark = animatedShadowDark,
                shadowLight = animatedShadowLight
            )
        } else {
            targetPalette
        }
        val neumorphPalette = if (animationsEnabled) {
            targetNeumorph.copy(
                bg = animatedBg,
                surface = animatedSurface,
                text = animatedText,
                muted = animatedMuted,
                accent = animatedAccent,
                shadowDark = animatedShadowDark,
                shadowLight = animatedShadowLight
            )
        } else {
            targetNeumorph
        }
        val rippleConfig = remember {
            RippleConfiguration(color = TeleVaultMotion.RippleBlue)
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
 * Compatibility modifier: renders borderless soft neumorphic raised container.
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
    } else if (fillColor != null && fillColor != colors.surface && fillColor != colors.background) {
        fillColor
    } else {
        colors.surface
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
 * Compatibility modifier: renders borderless pressed-in neumorphic icon/thumbnail well.
 */
@Composable
fun Modifier.glassTile(
    @Suppress("UNUSED_PARAMETER") variantIndex: Int = 0,
    cornerRadius: Dp = VaultThemeTokens.TileRadius
): Modifier {
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    return this.neuPressed(
        shape = shape,
        fillColor = TeleVaultTheme.colors.surface,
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
