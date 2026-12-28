package com.example.audio

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.NeumorphicColors
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference

/**
 * Bundled Manrope family for the flat TeleVault Music Player.
 * Uses local resource `R.font.manrope` installed via `font-util`.
 */
val ManropeFontFamily: FontFamily = FontFamily(
    Font(resId = R.font.manrope, weight = FontWeight.Medium),
    Font(resId = R.font.manrope, weight = FontWeight.SemiBold),
    Font(resId = R.font.manrope, weight = FontWeight.Bold),
    Font(resId = R.font.manrope, weight = FontWeight.ExtraBold)
)

enum class MusicFlatThemeVariant {
    SOFT_LIGHT,
    MIDNIGHT_DIM,
    PURE_BLACK
}

/**
 * Exact flat, zero-shadow color tokens scoped strictly to the TeleVault Music Player.
 */
@Immutable
data class MusicFlatColors(
    val variant: MusicFlatThemeVariant,
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val divider: Color,
    val text: Color,
    val muted: Color,
    val accentText: Color,
    val accentFill: Color = Color(0xFF4F97E8),
    val onAccent: Color = Color(0xFF10151D),
    val dashedTrack: Color,
    val planePrimary: Color,
    val planeSecondary: Color,
    val danger: Color,
    val offlineGreen: Color,
    val activeRowTint: Color
)

object MusicFlatPalettes {
    val AccentFill = Color(0xFF4F97E8)
    val OnAccent = Color(0xFF10151D)

    val SoftLight = MusicFlatColors(
        variant = MusicFlatThemeVariant.SOFT_LIGHT,
        isDark = false,
        background = Color(0xFFEFF2F6),
        surface = Color(0xFFFFFFFF),
        divider = Color(0xFFDDE1E7),
        text = Color(0xFF1D1E22),
        muted = Color(0xFF55585F),
        accentText = Color(0xFF1565C0),
        accentFill = AccentFill,
        onAccent = OnAccent,
        dashedTrack = Color(0xFF8A8F99),
        planePrimary = Color(0xFF1D1E22),
        planeSecondary = Color(0xFF55585F),
        danger = Color(0xFFC62828),
        offlineGreen = Color(0xFF1E7E4E),
        activeRowTint = Color(0xFF4F97E8).copy(alpha = 0.12f)
    )

    val MidnightDim = MusicFlatColors(
        variant = MusicFlatThemeVariant.MIDNIGHT_DIM,
        isDark = true,
        background = Color(0xFF1C1F26),
        surface = Color(0xFF23262F),
        divider = Color(0xFF2D313B),
        text = Color(0xFFE9EDF3),
        muted = Color(0xFFA9B1BF),
        accentText = Color(0xFF6FB0FF),
        accentFill = AccentFill,
        onAccent = OnAccent,
        dashedTrack = Color(0xFF687084),
        planePrimary = Color(0xFFFFFFFF),
        planeSecondary = Color(0xFFB9D6FA),
        danger = Color(0xFFFF7B7B),
        offlineGreen = Color(0xFF4CC38A),
        activeRowTint = Color(0xFF4F97E8).copy(alpha = 0.16f)
    )

    val PureBlack = MusicFlatColors(
        variant = MusicFlatThemeVariant.PURE_BLACK,
        isDark = true,
        background = Color(0xFF000000),
        surface = Color(0xFF131416),
        divider = Color(0xFF222326),
        text = Color(0xFFE9EDF3),
        muted = Color(0xFFA9B1BF),
        accentText = Color(0xFF6FB0FF),
        accentFill = AccentFill,
        onAccent = OnAccent,
        dashedTrack = Color(0xFF687084),
        planePrimary = Color(0xFFFFFFFF),
        planeSecondary = Color(0xFFB9D6FA),
        danger = Color(0xFFFF7B7B),
        offlineGreen = Color(0xFF4CC38A),
        activeRowTint = Color(0xFF4F97E8).copy(alpha = 0.18f)
    )
}

fun musicFlatColorsFor(
    themePreference: ThemePreference,
    systemIsDark: Boolean
): MusicFlatColors = when (themePreference.resolve(systemIsDark)) {
    ThemePreference.PURE_BLACK -> MusicFlatPalettes.PureBlack
    ThemePreference.MIDNIGHT_DIM -> MusicFlatPalettes.MidnightDim
    ThemePreference.SOFT_LIGHT,
    ThemePreference.LIGHT,
    ThemePreference.SYSTEM -> MusicFlatPalettes.SoftLight
}

val LocalMusicFlatColors = staticCompositionLocalOf<MusicFlatColors?> { null }

/**
 * Resolves the active flat music palette either from an enclosing [MusicFlatTheme]
 * or automatically from the current [TeleVaultTheme.colors] (for tests / standalone calls).
 */
@Composable
fun currentMusicFlatColors(): MusicFlatColors {
    val provided = LocalMusicFlatColors.current
    if (provided != null) return provided
    val outer = TeleVaultTheme.colors
    return when {
        outer.background == NeumorphicColors.PureBlackBackground -> MusicFlatPalettes.PureBlack
        outer.isDark -> MusicFlatPalettes.MidnightDim
        else -> MusicFlatPalettes.SoftLight
    }
}

/**
 * Music-scoped theme wrapper that switches instantly between Soft Light,
 * Midnight Dim, and Pure Black without affecting unrelated app screens.
 */
@Composable
fun MusicFlatTheme(
    themePreference: ThemePreference? = null,
    content: @Composable () -> Unit
) {
    val systemIsDark = isSystemInDarkTheme()
    val outer = TeleVaultTheme.colors
    val target = remember(themePreference, systemIsDark, outer.background, outer.isDark) {
        if (themePreference != null) {
            musicFlatColorsFor(themePreference, systemIsDark)
        } else {
            when {
                outer.background == NeumorphicColors.PureBlackBackground -> MusicFlatPalettes.PureBlack
                outer.isDark -> MusicFlatPalettes.MidnightDim
                else -> MusicFlatPalettes.SoftLight
            }
        }
    }

    val animationsEnabled = LocalAnimationsEnabled.current
    val durationMs = if (animationsEnabled) 220 else 0
    val animSpec = remember(durationMs) { tween<Color>(durationMillis = durationMs) }

    // Instant switching requested by spec: use 0ms when animations disabled, crisp 220ms otherwise
    val bg by animateColorAsState(target.background, animSpec, label = "mf_bg")
    val surface by animateColorAsState(target.surface, animSpec, label = "mf_surface")
    val divider by animateColorAsState(target.divider, animSpec, label = "mf_divider")
    val text by animateColorAsState(target.text, animSpec, label = "mf_text")
    val muted by animateColorAsState(target.muted, animSpec, label = "mf_muted")
    val accentText by animateColorAsState(target.accentText, animSpec, label = "mf_accent_text")

    val resolved = if (animationsEnabled) {
        target.copy(
            background = bg,
            surface = surface,
            divider = divider,
            text = text,
            muted = muted,
            accentText = accentText
        )
    } else {
        target
    }

    CompositionLocalProvider(LocalMusicFlatColors provides resolved) {
        content()
    }
}

/**
 * Subtle flat press scale feedback (honors system reduced animation setting).
 */
fun Modifier.musicPressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.96f
): Modifier = composed {
    val animationsEnabled = LocalAnimationsEnabled.current
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && animationsEnabled) pressedScale else 1f,
        animationSpec = tween(durationMillis = if (animationsEnabled) 90 else 0),
        label = "music_press_scale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Zero-shadow 48dp minimum touch target circular icon button for the flat music UI.
 */
@Composable
fun MusicFlatIconButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isAccent: Boolean = false,
    visualSize: Dp = 40.dp,
    borderColor: Color? = null,
    containerColor: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val flat = currentMusicFlatColors()
    val interactionSource = remember { MutableInteractionSource() }
    val resolvedFill = when {
        containerColor != null -> containerColor
        isAccent -> flat.accentFill
        else -> Color.Transparent
    }
    val rippleColor = if (isAccent) flat.onAccent else flat.accentText

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = rippleColor),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .semantics { this.contentDescription = contentDescription }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(visualSize)
                .musicPressScale(interactionSource, pressedScale = 0.92f)
                .clip(CircleShape)
                .background(if (enabled) resolvedFill else resolvedFill.copy(alpha = 0.45f))
                .then(
                    if (borderColor != null) {
                        Modifier.border(1.dp, borderColor, CircleShape)
                    } else {
                        Modifier
                    }
                )
        ) {
            content()
        }
    }
}

/**
 * Zero-shadow flat pill button with crisp 1dp border and guaranteed 48dp touch target height.
 */
@Composable
fun MusicFlatPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isAccent: Boolean = false,
    isSelected: Boolean = false,
    borderColor: Color? = null,
    containerColor: Color? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    shape: Shape = RoundedCornerShape(999.dp),
    content: @Composable RowScope.() -> Unit
) {
    val flat = currentMusicFlatColors()
    val interactionSource = remember { MutableInteractionSource() }
    val resolvedFill = when {
        containerColor != null -> containerColor
        isAccent -> flat.accentFill
        isSelected -> flat.activeRowTint
        else -> flat.surface
    }
    val resolvedBorder = when {
        borderColor != null -> borderColor
        isAccent -> Color.Transparent
        isSelected -> flat.accentFill.copy(alpha = 0.55f)
        else -> flat.divider
    }
    val rippleColor = if (isAccent) flat.onAccent else flat.accentText

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .heightIn(min = 38.dp)
                .musicPressScale(interactionSource, pressedScale = 0.96f)
                .clip(shape)
                .background(if (enabled) resolvedFill else resolvedFill.copy(alpha = 0.5f))
                .then(
                    if (resolvedBorder != Color.Transparent) {
                        Modifier.border(1.dp, resolvedBorder, shape)
                    } else {
                        Modifier
                    }
                )
                .indication(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true, color = rippleColor)
                )
                .padding(contentPadding),
            content = content
        )
    }
}

/**
 * Zero-shadow flat dialog using active [MusicFlatColors] and Manrope typography.
 */
@Composable
fun MusicFlatDialog(
    onDismissRequest: () -> Unit,
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val flat = currentMusicFlatColors()
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = flat.surface,
            shape = RoundedCornerShape(22.dp),
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
            border = BorderStroke(1.dp, flat.divider),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .widthIn(max = 420.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = title,
                    fontFamily = ManropeFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp,
                    color = flat.text
                )
                Spacer(Modifier.height(10.dp))
                content()
            }
        }
    }
}
