package com.example.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.decode.DataSource

/**
 * Single reusable cover/thumbnail frame for the entire TeleVault app
 * (Home, Photos, Videos, Music/Others, Albums, Files, Backup, and Mini/Full Players).
 *
 * Layering guarantee:
 * 1. Outer container draws the ONE shared [Modifier.neuShadow] behind an opaque surface.
 * 2. A small padding gap (`gap`, default 2.dp) separates the shadow/frame from the artwork
 *    so neumorphic shadow/highlight edges never touch or fade the image.
 * 3. Inner layer clips strictly to `innerRadius = (outerRadius - gap).coerceAtLeast(0.dp)`
 *    and draws the image with [ContentScale.Crop] and ZERO inner shadow, blur, gradient,
 *    or haze layered on top.
 */
@Composable
fun CoverThumb(
    model: Any?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    outerRadius: Dp = TeleVaultTheme.Radii.Thumbnail,
    gap: Dp = 2.dp,
    showShadow: Boolean = true,
    surfaceColor: Color? = null,
    placeholderColor: Color? = null,
    shadowOffset: Dp = TeleVaultTheme.Shadows.TileOffset,
    blurRadius: Dp = TeleVaultTheme.Shadows.TileBlur,
    cacheKey: Any? = null,
    contentScale: ContentScale = ContentScale.Crop,
    smoothReveal: Boolean = false,
    externalAlphaProvider: (() -> Float)? = null,
    onSuccess: ((AsyncImagePainter.State.Success) -> Unit)? = null,
    onError: (() -> Unit)? = null,
    placeholder: (@Composable BoxScope.() -> Unit)? = null,
    badge: (@Composable BoxScope.() -> Unit)? = null
) {
    val colors = TeleVaultTheme.colors
    val nestedInRaised = LocalInsideRaisedSurface.current
    val effectiveShadow = showShadow && !nestedInRaised
    val resolvedSurface = surfaceColor ?: if (nestedInRaised) colors.background else colors.surface
    val resolvedPlaceholderBg = placeholderColor ?: resolvedSurface
    val innerRadius = (outerRadius - gap).coerceAtLeast(0.dp)
    val outerShape = remember(outerRadius) {
        if (outerRadius <= 0.dp) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(outerRadius)
    }
    val innerShape = remember(innerRadius) {
        if (innerRadius <= 0.dp) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(innerRadius)
    }

    var loadFailed by remember(cacheKey, model) { mutableStateOf(false) }
    var imageLoaded by remember(cacheKey, model) { mutableStateOf(!smoothReveal) }
    var skipRevealAnim by remember(cacheKey, model) { mutableStateOf(false) }
    val revealAlpha = if (smoothReveal) {
        val animated by androidx.compose.animation.core.animateFloatAsState(
            targetValue = if (imageLoaded) 1f else 0f,
            animationSpec = if (skipRevealAnim) {
                androidx.compose.animation.core.snap()
            } else {
                androidx.compose.animation.core.tween(
                    durationMillis = 150,
                    easing = androidx.compose.animation.core.FastOutSlowInEasing
                )
            },
            label = "thumb_reveal_alpha"
        )
        animated
    } else {
        1f
    }

    val keepOpaqueBackdrop = resolvedPlaceholderBg != Color.Transparent
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .then(
                if (effectiveShadow) {
                    Modifier.neuShadow(
                        shape = outerShape,
                        fillColor = resolvedSurface,
                        shadowOffset = shadowOffset,
                        blurRadius = blurRadius
                    )
                } else {
                    Modifier
                        .clip(outerShape)
                        .background(resolvedSurface)
                }
            )
            .padding(gap)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clip(innerShape)
                .background(
                    if (model != null && !loadFailed && imageLoaded && (!smoothReveal || revealAlpha >= 0.999f) && !keepOpaqueBackdrop) {
                        Color.Transparent
                    } else {
                        resolvedPlaceholderBg
                    }
                )
        ) {
            if ((model == null || loadFailed || (smoothReveal && !imageLoaded)) && placeholder != null) {
                placeholder()
            }
            if (model != null && !loadFailed) {
                key(cacheKey ?: model) {
                    AsyncImage(
                        model = model,
                        contentDescription = contentDescription,
                        contentScale = contentScale,
                        onSuccess = { state ->
                            if (smoothReveal) {
                                if (state.result.dataSource == DataSource.MEMORY_CACHE) {
                                    skipRevealAnim = true
                                }
                                imageLoaded = true
                            }
                            onSuccess?.invoke(state)
                        },
                        onError = {
                            loadFailed = true
                            onError?.invoke()
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                when {
                                    externalAlphaProvider != null -> Modifier.graphicsLayer {
                                        val a = externalAlphaProvider()
                                        alpha = if (a.isFinite()) a.coerceIn(0f, 1f) else 1f
                                    }
                                    smoothReveal && revealAlpha < 0.999f -> Modifier.graphicsLayer {
                                        alpha = revealAlpha.coerceIn(0f, 1f)
                                    }
                                    else -> Modifier
                                }
                            )
                    )
                }
            }
        }
        if (badge != null) {
            badge()
        }
    }
}
