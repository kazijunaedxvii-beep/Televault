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
    val surface: Color = bg,
    val isFlat: Boolean = false,
    val shadowStyle: SurfaceShadowStyle = SurfaceShadowStyle.NEUMORPHIC,
    val mutedSurface: Color = if (isFlat) surface else bg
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
    error = Color(0xFFC93B3B),
    isFlat = false,
    shadowStyle = SurfaceShadowStyle.NEUMORPHIC
)

val SoftLightNeumorphColors = NeumorphColors(
    bg = NeumorphicColors.SoftLightBackground,
    surface = NeumorphicColors.SoftLightCard,
    text = NeumorphicColors.SoftLightText,
    muted = NeumorphicColors.SoftLightSecondaryText,
    shadowLight = Color.Transparent,
    shadowDark = NeumorphicColors.SoftLightShadow,
    accent = NeumorphicColors.FlatAccent,
    button = NeumorphicColors.FlatAccent,
    buttonText = NeumorphicColors.FlatOnAccent,
    error = Color(0xFFC93B3B),
    isFlat = true,
    shadowStyle = SurfaceShadowStyle.SOFT,
    mutedSurface = NeumorphicColors.SoftLightMutedSurface
)

val MidnightDimNeumorphColors = NeumorphColors(
    bg = NeumorphicColors.MidnightDimBackground,
    surface = NeumorphicColors.MidnightDimCard,
    text = NeumorphicColors.MidnightDimText,
    muted = NeumorphicColors.MidnightDimSecondaryText,
    shadowLight = Color.Transparent,
    shadowDark = NeumorphicColors.MidnightDimShadow,
    accent = NeumorphicColors.FlatAccent,
    button = NeumorphicColors.FlatAccent,
    buttonText = NeumorphicColors.FlatOnAccent,
    error = Color(0xFFE86B6B),
    isFlat = true,
    shadowStyle = SurfaceShadowStyle.SUBTLE,
    mutedSurface = NeumorphicColors.MidnightDimMutedSurface
)

val PureBlackNeumorphColors = NeumorphColors(
    bg = NeumorphicColors.PureBlackBackground,
    surface = NeumorphicColors.PureBlackCard,
    text = NeumorphicColors.PureBlackText,
    muted = NeumorphicColors.PureBlackSecondaryText,
    shadowLight = Color.Transparent,
    shadowDark = Color.Transparent,
    accent = NeumorphicColors.FlatAccent,
    button = NeumorphicColors.FlatAccent,
    buttonText = NeumorphicColors.FlatOnAccent,
    error = Color(0xFFE86B6B),
    isFlat = true,
    shadowStyle = SurfaceShadowStyle.NONE,
    mutedSurface = NeumorphicColors.PureBlackMutedSurface
)

val LocalNeumorphColors = staticCompositionLocalOf { LightNeumorphColors }

@Composable
fun TeleVaultNeumorphTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) MidnightDimNeumorphColors else LightNeumorphColors
    CompositionLocalProvider(LocalNeumorphColors provides palette, content = content)
}

/**
 * Raised container surface:
 * - Light Neumorphic: dual soft neumorphic shadow (unchanged).
 * - Soft Light / Midnight Dim: flat clean card with single soft/subtle bottom drop shadow.
 * - Pure Black: flat clean card with zero shadow.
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
    val style = colors.shadowStyle

    this.drawBehind {
        val radiusPx = if (isCircle) {
            minOf(size.width, size.height) / 2f
        } else {
            cornerRadius.toPx()
        }
        val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).also { paint ->
            paint.color = fillArgb
            paint.style = AndroidPaint.Style.FILL
        }

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            when (style) {
                SurfaceShadowStyle.NEUMORPHIC -> {
                    val offsetPx = shadowOffset.toPx()
                    val blurPx = blurRadius.toPx().coerceAtLeast(0.5f)
                    val darkPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).also { paint ->
                        paint.color = darkColor
                        paint.style = AndroidPaint.Style.FILL
                        paint.maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                    }
                    val lightPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).also { paint ->
                        paint.color = lightColor
                        paint.style = AndroidPaint.Style.FILL
                        paint.maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                    }
                    nc.save()
                    nc.translate(offsetPx, offsetPx)
                    nc.drawRoundRect(0f, 0f, size.width, size.height, radiusPx, radiusPx, darkPaint)
                    nc.restore()

                    nc.save()
                    nc.translate(-offsetPx, -offsetPx)
                    nc.drawRoundRect(0f, 0f, size.width, size.height, radiusPx, radiusPx, lightPaint)
                    nc.restore()
                }
                SurfaceShadowStyle.SOFT, SurfaceShadowStyle.SUBTLE -> {
                    if (colors.shadowDark.alpha > 0f) {
                        val dropY = (if (style == SurfaceShadowStyle.SOFT) 3.dp else 2.dp).toPx()
                        val dropBlur = (if (style == SurfaceShadowStyle.SOFT) 10.dp else 8.dp).toPx()
                        val dropPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).also { paint ->
                            paint.color = darkColor
                            paint.style = AndroidPaint.Style.FILL
                            paint.maskFilter = BlurMaskFilter(dropBlur, BlurMaskFilter.Blur.NORMAL)
                        }
                        nc.save()
                        nc.translate(0f, dropY)
                        nc.drawRoundRect(0f, 0f, size.width, size.height, radiusPx, radiusPx, dropPaint)
                        nc.restore()
                    }
                }
                SurfaceShadowStyle.NONE -> Unit
            }

            if (resolvedFill.alpha > 0f) {
                nc.drawRoundRect(0f, 0f, size.width, size.height, radiusPx, radiusPx, fillPaint)
            }
        }
    }
}

/**
 * Inset surface:
 * - Light Neumorphic: clipped inner dual shadows (unchanged).
 * - Flat themes (Soft Light / Midnight Dim / Pure Black): clean flat muted surface fill.
 */
fun Modifier.neumorphInset(
    cornerRadius: Dp = 20.dp,
    fillColor: Color? = null,
    shadowOffset: Dp = 3.dp,
    blurRadius: Dp = 7.dp,
    isCircle: Boolean = false
): Modifier = composed {
    val colors = LocalNeumorphColors.current
    if (colors.isFlat) {
        val resolvedFill = when {
            fillColor != null && fillColor != colors.bg -> fillColor
            else -> colors.surface
        }
        val fillArgb = resolvedFill.toArgb()
        return@composed this.drawWithCache {
            val radiusPx = if (isCircle) {
                minOf(size.width, size.height) / 2f
            } else {
                cornerRadius.toPx()
            }
            val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = fillArgb
                style = AndroidPaint.Style.FILL
            }
            onDrawWithContent {
                if (resolvedFill.alpha > 0f) {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawRoundRect(
                            0f, 0f, size.width, size.height, radiusPx, radiusPx, fillPaint
                        )
                    }
                }
                drawContent()
            }
        }
    }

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
