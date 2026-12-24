package com.example.ui.theme

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R

@OptIn(ExperimentalTextApi::class)
val InterFontFamily = FontFamily(
    Font(
        resId = R.font.inter,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    ),
    Font(
        resId = R.font.inter,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))
    ),
    Font(
        resId = R.font.inter,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))
    )
)

@Immutable
data class NeumorphColors(
    val bg: Color,
    val text: Color,
    val muted: Color,
    val shadowLight: Color,
    val shadowDark: Color,
    val accent: Color,
    val button: Color,
    val buttonText: Color = Color(0xFFFFFFFF),
    val error: Color = Color(0xFFC93B3B),
    val surface: Color = bg
)

val DarkNeumorphColors = NeumorphColors(
    bg = NeumorphicColors.GraphiteBackground,
    surface = NeumorphicColors.GraphiteSurface,
    text = NeumorphicColors.GraphiteText,
    muted = NeumorphicColors.GraphiteMutedText,
    shadowLight = NeumorphicColors.GraphiteShadowLight,
    shadowDark = NeumorphicColors.GraphiteShadowDark,
    accent = NeumorphicColors.GraphiteAccent,
    button = NeumorphicColors.GraphiteAccent,
    buttonText = NeumorphicColors.GraphiteOnAccent,
    error = Color(0xFFE86B6B)
)

val LightNeumorphColors = NeumorphColors(
    bg = NeumorphicColors.LightBackground,
    surface = NeumorphicColors.LightSurface,
    text = NeumorphicColors.LightText,
    muted = NeumorphicColors.LightMutedText,
    shadowLight = NeumorphicColors.LightShadowLight,
    shadowDark = NeumorphicColors.LightShadowDark,
    accent = NeumorphicColors.LightAccent,
    button = NeumorphicColors.LightAccent,
    buttonText = NeumorphicColors.LightOnAccent,
    error = Color(0xFFC93B3B)
)

val LocalNeumorphColors = staticCompositionLocalOf { LightNeumorphColors }

@Composable
fun TeleVaultNeumorphTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkNeumorphColors else LightNeumorphColors
    CompositionLocalProvider(LocalNeumorphColors provides palette, content = content)
}

/**
 * Raised soft neumorphic shadow rendered via drawBehind + BlurMaskFilter (no Material elevation).
 * Dark shadow offset (+offset, +offset), light shadow offset (-offset, -offset), followed by fill.
 */
fun Modifier.neumorphRaised(
    cornerRadius: Dp = 20.dp,
    fillColor: Color? = null,
    shadowOffset: Dp = 3.dp,
    blurRadius: Dp = 7.dp,
    isCircle: Boolean = false
): Modifier = composed {
    val colors = LocalNeumorphColors.current
    val resolvedFill = fillColor ?: colors.surface
    val darkColor = colors.shadowDark.toArgb()
    val lightColor = colors.shadowLight.toArgb()
    val fillArgb = resolvedFill.toArgb()

    this.drawBehind {
        val offsetPx = shadowOffset.toPx()
        val blurPx = blurRadius.toPx().coerceAtLeast(0.5f)
        val radiusPx = if (isCircle) {
            minOf(size.width, size.height) / 2f
        } else {
            cornerRadius.toPx()
        }

        val darkPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = darkColor
            style = AndroidPaint.Style.FILL
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        val lightPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = lightColor
            style = AndroidPaint.Style.FILL
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = fillArgb
            style = AndroidPaint.Style.FILL
        }

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.save()
            nc.translate(offsetPx, offsetPx)
            nc.drawRoundRect(0f, 0f, size.width, size.height, radiusPx, radiusPx, darkPaint)
            nc.restore()

            nc.save()
            nc.translate(-offsetPx, -offsetPx)
            nc.drawRoundRect(0f, 0f, size.width, size.height, radiusPx, radiusPx, lightPaint)
            nc.restore()

            if (resolvedFill.alpha > 0f) {
                nc.drawRoundRect(0f, 0f, size.width, size.height, radiusPx, radiusPx, fillPaint)
            }
        }
    }
}

/**
 * Inset soft neumorphic surface using clipped inner shadows (default 5dp offset, 10dp blur).
 * Drawn with a difference frame-hole path and BlurMaskFilter inside the clipped rounded rect.
 */
fun Modifier.neumorphInset(
    cornerRadius: Dp = 20.dp,
    fillColor: Color? = null,
    shadowOffset: Dp = 3.dp,
    blurRadius: Dp = 7.dp,
    isCircle: Boolean = false
): Modifier = composed {
    val colors = LocalNeumorphColors.current
    val resolvedFill = fillColor ?: colors.surface
    val darkColor = colors.shadowDark.toArgb()
    val lightColor = colors.shadowLight.toArgb()
    val fillArgb = resolvedFill.toArgb()

    this.drawWithCache {
        val offsetPx = shadowOffset.toPx()
        val blurPx = blurRadius.toPx().coerceAtLeast(0.5f)
        val radiusPx = if (isCircle) {
            minOf(size.width, size.height) / 2f
        } else {
            cornerRadius.toPx()
        }

        val shapePath = AndroidPath().apply {
            val rr = RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = size.height,
                cornerRadius = CornerRadius(radiusPx, radiusPx)
            )
            val radii = floatArrayOf(
                rr.topLeftCornerRadius.x, rr.topLeftCornerRadius.y,
                rr.topRightCornerRadius.x, rr.topRightCornerRadius.y,
                rr.bottomRightCornerRadius.x, rr.bottomRightCornerRadius.y,
                rr.bottomLeftCornerRadius.x, rr.bottomLeftCornerRadius.y
            )
            addRoundRect(rr.left, rr.top, rr.right, rr.bottom, radii, AndroidPath.Direction.CW)
        }

        val pad = blurPx * 3f + offsetPx + 8f
        val outerWall = AndroidPath().apply {
            addRect(-pad, -pad, size.width + pad, size.height + pad, AndroidPath.Direction.CW)
        }
        val frameHole = AndroidPath().apply {
            op(outerWall, shapePath, AndroidPath.Op.DIFFERENCE)
        }

        val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = fillArgb
            style = AndroidPaint.Style.FILL
        }
        val darkPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = darkColor
            style = AndroidPaint.Style.FILL
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        val lightPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = lightColor
            style = AndroidPaint.Style.FILL
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }

        onDrawWithContent {
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                if (resolvedFill.alpha > 0f) {
                    nc.drawPath(shapePath, fillPaint)
                }
                nc.save()
                nc.clipPath(shapePath)
                nc.save()
                nc.translate(offsetPx, offsetPx)
                nc.drawPath(frameHole, darkPaint)
                nc.restore()
                nc.save()
                nc.translate(-offsetPx, -offsetPx)
                nc.drawPath(frameHole, lightPaint)
                nc.restore()
                nc.restore()
            }
            drawContent()
        }
    }
}
