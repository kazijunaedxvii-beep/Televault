package com.example.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

val LocalHazeState = compositionLocalOf<HazeState?> { null }

/**
 * Compatibility surface container upgraded to Soft Neumorphism (borderless raised surface).
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
    @Suppress("UNUSED_PARAMETER") hazeState: HazeState? = LocalHazeState.current,
    @Suppress("UNUSED_PARAMETER") blurRadius: Dp = 14.dp,
    @Suppress("UNUSED_PARAMETER") useBackdropBlur: Boolean = false,
    fillColor: Color? = null,
    @Suppress("UNUSED_PARAMETER") borderColor: Color? = null,
    @Suppress("UNUSED_PARAMETER") borderWidth: Dp = 0.dp,
    elevation: Dp = 6.dp,
    pressed: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = TeleVaultTheme.colors
    val nestedInRaised = LocalInsideRaisedSurface.current
    val resolvedFill = when {
        fillColor != null && fillColor.alpha >= 0.85f -> fillColor.copy(alpha = 1f)
        colors.isFlat -> if (nestedInRaised) colors.surfaceMuted else colors.cardColor
        nestedInRaised -> colors.background
        else -> colors.surface
    }
    val surfaceModifier = when {
        pressed -> Modifier.neuPressed(
            shape = shape,
            fillColor = resolvedFill,
            shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
            blurRadius = TeleVaultTheme.Shadows.PressedBlur
        )
        else -> Modifier.neuRaised(
            shape = shape,
            fillColor = resolvedFill,
            shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
            blurRadius = TeleVaultTheme.Shadows.RaisedBlur
        )
    }
    Box(
        modifier = modifier
            .then(surfaceModifier)
            .then(if (!pressed) Modifier.clip(shape) else Modifier)
    ) {
        CompositionLocalProvider(LocalInsideRaisedSurface provides !pressed) {
            content()
        }
    }
}

/**
 * Clean solid neumorphic canvas background (#E6EBF2 Light / #1B1F26 Dark).
 */
@Composable
fun LiquidGlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = TeleVaultTheme.colors
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        CompositionLocalProvider(LocalHazeState provides null) {
            content()
        }
    }
}
