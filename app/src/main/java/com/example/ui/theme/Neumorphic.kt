package com.example.ui.theme

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File
import kotlin.math.roundToInt

private fun Outline.toAndroidPath(): AndroidPath {
    val path = AndroidPath()
    when (this) {
        is Outline.Rectangle -> {
            path.addRect(rect.left, rect.top, rect.right, rect.bottom, AndroidPath.Direction.CW)
        }
        is Outline.Rounded -> {
            val rr = roundRect
            val radii = floatArrayOf(
                rr.topLeftCornerRadius.x, rr.topLeftCornerRadius.y,
                rr.topRightCornerRadius.x, rr.topRightCornerRadius.y,
                rr.bottomRightCornerRadius.x, rr.bottomRightCornerRadius.y,
                rr.bottomLeftCornerRadius.x, rr.bottomLeftCornerRadius.y
            )
            path.addRoundRect(rr.left, rr.top, rr.right, rr.bottom, radii, AndroidPath.Direction.CW)
        }
        is Outline.Generic -> {
            path.set(this.path.asAndroidPath())
        }
    }
    return path
}

/**
 * Single shared outer soft neumorphic shadow modifier used across the entire app
 * (cards, buttons, bottom bar, mini player, and CoverThumb outer frames).
 *
 * Always draws ONLY behind the component: dark shadow (3, 3)dp and light highlight (-3, -3)dp
 * with 9dp blur, followed by the opaque fill. Content is always drawn strictly on top with
 * zero shadow, highlight, blur, or gradient layered above it.
 */
fun Modifier.neuShadow(
    shape: Shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
    fillColor: Color? = null,
    shadowOffset: Dp = TeleVaultTheme.Shadows.RaisedOffset,
    blurRadius: Dp = TeleVaultTheme.Shadows.RaisedBlur,
    lightShadowColor: Color? = null,
    darkShadowColor: Color? = null,
    allowWhenNested: Boolean = false
): Modifier = composed {
    val colors = TeleVaultTheme.colors
    val nestedInRaised = LocalInsideRaisedSurface.current && !allowWhenNested
    val resolvedFill = when {
        fillColor != null -> fillColor
        colors.isFlat -> if (nestedInRaised) colors.surfaceMuted else colors.cardColor
        nestedInRaised -> colors.background
        else -> colors.surface
    }
    val style = colors.shadowStyle
    val resolvedDark = darkShadowColor ?: colors.shadowDark
    val resolvedLight = lightShadowColor ?: colors.shadowLight
    this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = outline.toAndroidPath()
        val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).also { paint ->
            paint.color = resolvedFill.toArgb()
            paint.style = AndroidPaint.Style.FILL
        }

        val darkPaint: AndroidPaint?
        val lightPaint: AndroidPaint?
        val darkOffsetX: Float
        val darkOffsetY: Float
        val lightOffsetPx: Float

        when (style) {
            SurfaceShadowStyle.NEUMORPHIC -> {
                val offsetPx = shadowOffset.toPx()
                val blurPx = blurRadius.toPx().coerceAtLeast(0.5f)
                darkPaint = if (!nestedInRaised && resolvedDark.alpha > 0f) {
                    AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).also { paint ->
                        paint.color = resolvedDark.toArgb()
                        paint.style = AndroidPaint.Style.FILL
                        paint.maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                    }
                } else null
                lightPaint = if (!nestedInRaised && resolvedLight.alpha > 0f) {
                    AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).also { paint ->
                        paint.color = resolvedLight.toArgb()
                        paint.style = AndroidPaint.Style.FILL
                        paint.maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                    }
                } else null
                darkOffsetX = offsetPx
                darkOffsetY = offsetPx
                lightOffsetPx = offsetPx
            }
            SurfaceShadowStyle.SOFT, SurfaceShadowStyle.SUBTLE -> {
                val dropY = (if (style == SurfaceShadowStyle.SOFT) 3.dp else 2.dp).toPx()
                val dropBlur = (if (style == SurfaceShadowStyle.SOFT) 10.dp else 8.dp).toPx().coerceAtLeast(0.5f)
                darkPaint = if (!nestedInRaised && resolvedDark.alpha > 0f) {
                    AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).also { paint ->
                        paint.color = resolvedDark.toArgb()
                        paint.style = AndroidPaint.Style.FILL
                        paint.maskFilter = BlurMaskFilter(dropBlur, BlurMaskFilter.Blur.NORMAL)
                    }
                } else null
                lightPaint = null
                darkOffsetX = 0f
                darkOffsetY = dropY
                lightOffsetPx = 0f
            }
            SurfaceShadowStyle.NONE -> {
                darkPaint = null
                lightPaint = null
                darkOffsetX = 0f
                darkOffsetY = 0f
                lightOffsetPx = 0f
            }
        }

        onDrawWithContent {
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                if (darkPaint != null) {
                    nc.save()
                    nc.translate(darkOffsetX, darkOffsetY)
                    nc.drawPath(path, darkPaint)
                    nc.restore()
                }
                if (lightPaint != null) {
                    nc.save()
                    nc.translate(-lightOffsetPx, -lightOffsetPx)
                    nc.drawPath(path, lightPaint)
                    nc.restore()
                }
                if (resolvedFill.alpha > 0f) {
                    nc.drawPath(path, fillPaint)
                }
            }
            drawContent()
        }
    }
}

/**
 * Raised soft neumorphic surface: delegates directly to the shared [neuShadow] modifier.
 */
fun Modifier.neuRaised(
    shape: Shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
    fillColor: Color? = null,
    shadowOffset: Dp = TeleVaultTheme.Shadows.RaisedOffset,
    blurRadius: Dp = TeleVaultTheme.Shadows.RaisedBlur,
    lightShadowColor: Color? = null,
    darkShadowColor: Color? = null,
    allowWhenNested: Boolean = false
): Modifier = neuShadow(
    shape = shape,
    fillColor = fillColor,
    shadowOffset = shadowOffset,
    blurRadius = blurRadius,
    lightShadowColor = lightShadowColor,
    darkShadowColor = darkShadowColor,
    allowWhenNested = allowWhenNested
)

/**
 * Pressed-in soft neumorphic surface:
 * inner dark shadow (2, 2)dp and inner light shadow (-2, -2)dp with 6dp blur, borderless.
 */
fun Modifier.neuPressed(
    shape: Shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell),
    fillColor: Color? = null,
    shadowOffset: Dp = TeleVaultTheme.Shadows.PressedOffset,
    blurRadius: Dp = TeleVaultTheme.Shadows.PressedBlur,
    lightShadowColor: Color? = null,
    darkShadowColor: Color? = null
): Modifier = composed {
    val colors = TeleVaultTheme.colors
    if (colors.isFlat) {
        val flatFill = fillColor ?: colors.surfaceMuted
        return@composed this.drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val path = outline.toAndroidPath()
            val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = flatFill.toArgb()
                style = AndroidPaint.Style.FILL
            }
            onDrawWithContent {
                if (flatFill.alpha > 0f) {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawPath(path, fillPaint)
                    }
                }
                drawContent()
            }
        }
    }
    val resolvedFill = fillColor ?: colors.surface
    val resolvedDark = darkShadowColor ?: colors.shadowDark
    val resolvedLight = lightShadowColor ?: colors.shadowLight
    this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = outline.toAndroidPath()
        val offsetPx = shadowOffset.toPx()
        val blurPx = blurRadius.toPx().coerceAtLeast(0.5f)
        val pad = blurPx * 3f + offsetPx + 8f

        val outerWallPath = AndroidPath().apply {
            addRect(-pad, -pad, size.width + pad, size.height + pad, AndroidPath.Direction.CW)
        }
        val frameHolePath = AndroidPath()
        frameHolePath.op(outerWallPath, path, AndroidPath.Op.DIFFERENCE)

        val darkPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = resolvedDark.toArgb()
            style = AndroidPaint.Style.FILL
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        val lightPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = resolvedLight.toArgb()
            style = AndroidPaint.Style.FILL
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = resolvedFill.toArgb()
            style = AndroidPaint.Style.FILL
        }

        onDrawWithContent {
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                if (resolvedFill.alpha > 0f) {
                    nc.drawPath(path, fillPaint)
                }
            }
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                nc.save()
                nc.clipPath(path)
                drawContent()
                if (resolvedDark.alpha > 0f) {
                    nc.save()
                    nc.translate(offsetPx, offsetPx)
                    nc.drawPath(frameHolePath, darkPaint)
                    nc.restore()
                }
                if (resolvedLight.alpha > 0f) {
                    nc.save()
                    nc.translate(-offsetPx, -offsetPx)
                    nc.drawPath(frameHolePath, lightPaint)
                    nc.restore()
                }
                nc.restore()
            }
        }
    }
}

fun Modifier.neuInteractive(
    shape: Shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
    isPressed: Boolean = false,
    isSelected: Boolean = false,
    fillColor: Color? = null,
    pressedFillColor: Color? = null,
    raisedOffset: Dp = TeleVaultTheme.Shadows.RaisedOffset,
    raisedBlur: Dp = TeleVaultTheme.Shadows.RaisedBlur,
    pressedOffset: Dp = TeleVaultTheme.Shadows.PressedOffset,
    pressedBlur: Dp = TeleVaultTheme.Shadows.PressedBlur
): Modifier = if (isPressed || isSelected) {
    this.neuPressed(
        shape = shape,
        fillColor = pressedFillColor ?: fillColor,
        shadowOffset = pressedOffset,
        blurRadius = pressedBlur
    )
} else {
    this.neuRaised(
        shape = shape,
        fillColor = fillColor,
        shadowOffset = raisedOffset,
        blurRadius = raisedBlur
    )
}

@Composable
fun NeuSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
    pressed: Boolean = false,
    fillColor: Color? = null,
    clipContent: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val neuMod = if (pressed) {
        Modifier.neuPressed(shape = shape, fillColor = fillColor)
    } else {
        Modifier.neuRaised(shape = shape, fillColor = fillColor)
    }
    Box(
        modifier = modifier
            .then(neuMod)
            .then(if (clipContent && !pressed) Modifier.clip(shape) else Modifier)
    ) {
        CompositionLocalProvider(LocalInsideRaisedSurface provides !pressed) {
            content()
        }
    }
}

@Composable
fun NeuCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = TeleVaultTheme.Radii.Card,
    pressed: Boolean = false,
    onClick: (() -> Unit)? = null,
    fillColor: Color? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val interactionSource = remember { MutableInteractionSource() }
    val isTouched by interactionSource.collectIsPressedAsState()
    val animationsEnabled = LocalAnimationsEnabled.current
    val blueRipple = rememberTeleVaultRipple(bounded = true)
    val scale by animateFloatAsState(
        targetValue = if (onClick != null && isTouched && animationsEnabled) 0.985f else 1f,
        animationSpec = tween(if (animationsEnabled) 100 else 0, easing = TeleVaultMotion.DefaultEasing),
        label = "neu_card_scale"
    )
    val effectivePressed = pressed || (onClick != null && isTouched)

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .neuInteractive(
                shape = shape,
                isPressed = isTouched && onClick != null,
                isSelected = pressed,
                fillColor = fillColor
            )
            .clip(shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = blueRipple,
                        onClick = onClick
                    )
                } else Modifier
            )
            .padding(contentPadding)
    ) {
        CompositionLocalProvider(LocalInsideRaisedSurface provides !effectivePressed) {
            content()
        }
    }
}

@Composable
fun NeuIconWell(
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    cornerRadius: Dp = TeleVaultTheme.Radii.IconWell,
    fillColor: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = TeleVaultTheme.colors
    val nestedInCard = LocalInsideRaisedSurface.current
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val wellModifier = if (colors.isFlat) {
        val flatBg = when {
            fillColor != null -> fillColor
            nestedInCard -> Color.Transparent
            else -> colors.surfaceMuted
        }
        Modifier
            .size(size)
            .clip(shape)
            .background(flatBg)
    } else {
        Modifier
            .size(size)
            .neuPressed(
                shape = shape,
                fillColor = fillColor,
                shadowOffset = TeleVaultTheme.Shadows.TilePressedOffset,
                blurRadius = TeleVaultTheme.Shadows.TilePressedBlur
            )
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.then(wellModifier),
        content = content
    )
}

@Composable
fun NeuCircleButton(
    onClick: () -> Unit,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    isAccent: Boolean = false,
    isSelected: Boolean = false,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = TeleVaultTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isTouched by interactionSource.collectIsPressedAsState()
    val resolvedSize = if (size < 48.dp) 48.dp else size
    val visualSize = size
    val fill = when {
        isAccent && enabled -> colors.accent
        isAccent && !enabled -> colors.mutedText.copy(alpha = 0.35f)
        colors.isFlat && isSelected -> colors.accent.copy(alpha = 0.16f)
        colors.isFlat -> colors.cardColor
        else -> colors.surface
    }
    val darkInset = if (isAccent) colors.shadowDark.copy(alpha = if (colors.isDark) 0.72f else 0.45f) else colors.shadowDark
    val lightInset = if (isAccent) {
        if (colors.isDark) colors.shadowLight else colors.shadowLight.copy(alpha = 0.28f)
    } else {
        colors.shadowLight
    }
    val animationsEnabled = LocalAnimationsEnabled.current
    val blueRipple = rememberTeleVaultRipple(
        bounded = true,
        color = if (isAccent) colors.onAccent.copy(alpha = 0.35f) else colors.accent
    )
    val scale by animateFloatAsState(
        targetValue = if (enabled && isTouched && animationsEnabled) 0.96f else 1f,
        animationSpec = tween(if (animationsEnabled) 100 else 0, easing = TeleVaultMotion.DefaultEasing),
        label = "neu_circle_scale"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .sizeIn(minWidth = resolvedSize, minHeight = resolvedSize)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = blueRipple,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .semantics {
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                }
            }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(visualSize)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .then(
                    if ((isTouched && enabled) || isSelected) {
                        Modifier.neuPressed(
                            shape = CircleShape,
                            fillColor = fill,
                            darkShadowColor = darkInset,
                            lightShadowColor = lightInset
                        )
                    } else {
                        Modifier.neuRaised(
                            shape = CircleShape,
                            fillColor = fill
                        )
                    }
                ),
            content = content
        )
    }
}

@Composable
fun NeuPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isAccent: Boolean = false,
    isSelected: Boolean = false,
    enabled: Boolean = true,
    cornerRadius: Dp = TeleVaultTheme.Radii.Pill,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit
) {
    val colors = TeleVaultTheme.colors
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val interactionSource = remember { MutableInteractionSource() }
    val isTouched by interactionSource.collectIsPressedAsState()
    val fill = when {
        isAccent && enabled -> colors.accent
        isAccent && !enabled -> colors.mutedText.copy(alpha = 0.35f)
        else -> null
    }
    val darkInset = if (isAccent) colors.shadowDark.copy(alpha = if (colors.isDark) 0.72f else 0.45f) else colors.shadowDark
    val lightInset = if (isAccent) {
        if (colors.isDark) colors.shadowLight else colors.shadowLight.copy(alpha = 0.28f)
    } else {
        colors.shadowLight
    }
    val animationsEnabled = LocalAnimationsEnabled.current
    val blueRipple = rememberTeleVaultRipple(
        bounded = true,
        color = if (isAccent) colors.onAccent.copy(alpha = 0.35f) else TeleVaultMotion.RippleBlue
    )
    val scale by animateFloatAsState(
        targetValue = if (enabled && isTouched && animationsEnabled) 0.975f else 1f,
        animationSpec = tween(if (animationsEnabled) 100 else 0, easing = TeleVaultMotion.DefaultEasing),
        label = "neu_pill_scale"
    )

    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if ((enabled && isTouched) || isSelected) {
                    Modifier.neuPressed(
                        shape = shape,
                        fillColor = fill,
                        darkShadowColor = darkInset,
                        lightShadowColor = lightInset
                    )
                } else {
                    Modifier.neuRaised(
                        shape = shape,
                        fillColor = fill
                    )
                }
            )
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = blueRipple,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun NeuChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    leadingIconTint: Color? = null
) {
    val colors = TeleVaultTheme.colors
    val shape = RoundedCornerShape(16.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isTouched by interactionSource.collectIsPressedAsState()
    val animationsEnabled = LocalAnimationsEnabled.current
    val blueRipple = rememberTeleVaultRipple(bounded = true)
    val tintColor by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.text,
        animationSpec = tween(if (animationsEnabled) 200 else 0, easing = TeleVaultMotion.DefaultEasing),
        label = "neu_chip_text"
    )
    val iconColor by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.mutedText,
        animationSpec = tween(if (animationsEnabled) 200 else 0, easing = TeleVaultMotion.DefaultEasing),
        label = "neu_chip_icon"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .then(
                if (selected || isTouched) {
                    Modifier.neuPressed(
                        shape = shape,
                        shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
                        blurRadius = TeleVaultTheme.Shadows.PressedBlur
                    )
                } else {
                    Modifier.neuRaised(
                        shape = shape,
                        shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                        blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                    )
                }
            )
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = blueRipple,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = leadingIconTint ?: iconColor,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = label,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = tintColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun NeuSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String = "Toggle"
) {
    val colors = TeleVaultTheme.colors
    val animationsEnabled = LocalAnimationsEnabled.current
    val toggleMs = if (animationsEnabled) TeleVaultMotion.ToggleDurationMs else 0
    val thumbBias by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(durationMillis = toggleMs, easing = TeleVaultMotion.DefaultEasing),
        label = "neu_switch_thumb"
    )
    val trackFill by animateColorAsState(
        targetValue = when {
            checked -> if (colors.isFlat) colors.toggleTrackColor else colors.accent.copy(alpha = 0.22f)
            colors.isFlat -> colors.surfaceMuted
            else -> colors.surface
        },
        animationSpec = tween(durationMillis = toggleMs, easing = TeleVaultMotion.DefaultEasing),
        label = "neu_switch_track"
    )
    val thumbFill by animateColorAsState(
        targetValue = when {
            checked -> colors.accent
            colors.isFlat -> colors.mutedText
            else -> colors.surface
        },
        animationSpec = tween(durationMillis = toggleMs, easing = TeleVaultMotion.DefaultEasing),
        label = "neu_switch_thumb_color"
    )
    val trackWidth = 54.dp
    val trackHeight = 32.dp
    val thumbSize = 24.dp
    val blueRipple = rememberTeleVaultRipple(bounded = false, color = colors.accent)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .sizeIn(minWidth = 54.dp, minHeight = 48.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = blueRipple,
                enabled = enabled,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) }
            )
            .semantics {
                this.contentDescription = contentDescription
            }
    ) {
        val density = LocalDensity.current
        val travelPx = remember(density) { with(density) { (trackWidth - thumbSize - 8.dp).toPx() } }
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .size(width = trackWidth, height = trackHeight)
                .then(
                    if (colors.isFlat) {
                        Modifier
                            .clip(CircleShape)
                            .background(trackFill)
                    } else {
                        Modifier.neuPressed(
                            shape = CircleShape,
                            fillColor = trackFill,
                            shadowOffset = TeleVaultTheme.Shadows.TilePressedOffset,
                            blurRadius = TeleVaultTheme.Shadows.TilePressedBlur
                        )
                    }
                )
                .padding(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = travelPx * thumbBias
                    }
                    .size(thumbSize)
                    .then(
                        if (colors.isFlat) {
                            Modifier
                                .clip(CircleShape)
                                .background(thumbFill)
                        } else {
                            Modifier.neuRaised(
                                shape = CircleShape,
                                fillColor = thumbFill,
                                shadowOffset = TeleVaultTheme.Shadows.TileOffset,
                                blurRadius = TeleVaultTheme.Shadows.TileBlur,
                                allowWhenNested = true
                            )
                        }
                    )
            )
        }
    }
}

@Composable
fun NeuProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 10.dp,
    indicatorColor: Color? = null
) {
    val colors = TeleVaultTheme.colors
    val animationsEnabled = LocalAnimationsEnabled.current
    val clamped = progress.coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(
            durationMillis = if (animationsEnabled) TeleVaultMotion.ProgressDurationMs else 0,
            easing = TeleVaultMotion.DefaultEasing
        ),
        label = "neu_progress"
    )
    val barColor = indicatorColor ?: colors.accent
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .neuPressed(
                shape = CircleShape,
                shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
                blurRadius = TeleVaultTheme.Shadows.PressedBlur
            )
            .clip(CircleShape)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = animated
                    transformOrigin = TransformOrigin(0f, 0.5f)
                    alpha = if (animated > 0.005f) 1f else 0f
                }
                .clip(CircleShape)
                .background(barColor)
        )
    }
}

@Composable
fun NeuTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation =
        androidx.compose.ui.text.input.VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val colors = TeleVaultTheme.colors
    val shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .neuPressed(
                shape = shape,
                shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
                blurRadius = TeleVaultTheme.Shadows.PressedBlur
            )
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        if (leadingIcon != null) {
            leadingIcon()
            Spacer(Modifier.width(10.dp))
        }
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                textStyle = TextStyle(
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.text
                ),
                cursorBrush = SolidColor(colors.accent),
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (trailingIcon != null) {
            Spacer(Modifier.width(8.dp))
            trailingIcon()
        }
    }
}

@Composable
fun NeuDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = TeleVaultTheme.colors
    val dialogEntranceKey = remember { java.util.UUID.randomUUID().toString() }
    Dialog(onDismissRequest = onDismissRequest) {
        NeuCard(
            cornerRadius = TeleVaultTheme.Radii.Card,
            contentPadding = PaddingValues(20.dp),
            modifier = modifier
                .fillMaxWidth()
                .teleVaultEnter(
                    entranceKey = dialogEntranceKey,
                    startScale = TeleVaultMotion.DialogStartScale,
                    offsetY = 12.dp,
                    durationMs = TeleVaultMotion.DialogEnterMs
                )
        ) {
            Text(
                text = title,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                color = colors.text
            )
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
fun NeuProfileAvatar(
    photoPath: String?,
    initials: String,
    size: Dp,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 14.sp,
    contentDescription: String = "Profile photo"
) {
    val colors = TeleVaultTheme.colors
    val context = LocalContext.current
    val resolvedFile = remember(photoPath) {
        photoPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf {
            it.exists() && it.isFile && it.length() > 0L
        }
    }
    var photoFailed by remember(resolvedFile?.absolutePath, resolvedFile?.lastModified()) {
        mutableStateOf(false)
    }

    val avatarBg = if (colors.isFlat) NeumorphicColors.PeaceAvatarBackground else colors.accent
    val avatarFg = if (colors.isFlat) NeumorphicColors.PeaceAvatarText else colors.onAccent
    val avatarBorder = if (colors.isFlat && colors.borderSubtle.alpha > 0f) {
        Modifier.border(width = 1.dp, color = colors.borderSubtle, shape = CircleShape)
    } else {
        Modifier
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(avatarBg)
            .then(avatarBorder)
    ) {
        if (resolvedFile != null && !photoFailed) {
            val request = remember(resolvedFile.absolutePath, resolvedFile.lastModified()) {
                ImageRequest.Builder(context)
                    .data(resolvedFile)
                    .memoryCacheKey("profile_avatar_${resolvedFile.absolutePath}_${resolvedFile.lastModified()}")
                    .diskCacheKey("profile_avatar_${resolvedFile.absolutePath}_${resolvedFile.lastModified()}")
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onError = { photoFailed = true },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = initials.take(2).uppercase(),
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = fontSize,
                color = avatarFg,
                maxLines = 1
            )
        }
    }
}

@Composable
fun NeuHeader(
    title: String,
    modifier: Modifier = Modifier,
    isSubScreen: Boolean = false,
    showLogo: Boolean = false,
    onMenuOrBackClick: () -> Unit,
    onSearchClick: (() -> Unit)? = null,
    isSearchActive: Boolean = false,
    searchQuery: String = "",
    onSearchQueryChange: ((String) -> Unit)? = null,
    avatarInitials: String = "TV",
    avatarPhotoPath: String? = null,
    onAvatarClick: (() -> Unit)? = null,
    extraActions: @Composable RowScope.() -> Unit = {}
) {
    val colors = TeleVaultTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.background)
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuCircleButton(
                onClick = onMenuOrBackClick,
                contentDescription = if (isSubScreen) "Back" else "Menu",
                size = 48.dp,
                modifier = Modifier.testTag(if (isSubScreen) "header_back_button" else "header_menu_button")
            ) {
                Icon(
                    imageVector = if (isSubScreen) Icons.AutoMirrored.Rounded.ArrowBack else Icons.Rounded.Menu,
                    contentDescription = null,
                    tint = colors.text,
                    modifier = Modifier.size(22.dp)
                )
            }

            if (showLogo && !isSubScreen) {
                TeleVaultBrandLogo(
                    isDarkTheme = colors.isDark,
                    showTitle = false,
                    badgeSize = 34.dp
                )
            }

            if (title.isNotBlank()) {
                Text(
                    text = title,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 21.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }

            extraActions()

            if (onSearchClick != null) {
                NeuCircleButton(
                    onClick = onSearchClick,
                    contentDescription = if (isSearchActive) "Close search" else "Search",
                    isSelected = isSearchActive,
                    size = 48.dp,
                    modifier = Modifier.testTag("header_search_button")
                ) {
                    Icon(
                        imageVector = if (isSearchActive) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = null,
                        tint = if (isSearchActive) colors.accent else colors.text,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            if (onAvatarClick != null) {
                if (colors.isFlat) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(
                                role = Role.Button,
                                onClick = onAvatarClick
                            )
                            .semantics { this.contentDescription = "Account" }
                            .testTag("header_avatar_button")
                    ) {
                        NeuProfileAvatar(
                            photoPath = avatarPhotoPath,
                            initials = avatarInitials,
                            size = 48.dp,
                            fontSize = 14.sp,
                            contentDescription = "Account profile photo"
                        )
                    }
                } else {
                    NeuCircleButton(
                        onClick = onAvatarClick,
                        contentDescription = "Account",
                        isAccent = true,
                        size = 48.dp,
                        modifier = Modifier.testTag("header_avatar_button")
                    ) {
                        NeuProfileAvatar(
                            photoPath = avatarPhotoPath,
                            initials = avatarInitials,
                            size = 48.dp,
                            fontSize = 14.sp,
                            contentDescription = "Account profile photo"
                        )
                    }
                }
            }
        }

        val animationsEnabled = LocalAnimationsEnabled.current
        AnimatedVisibility(
            visible = isSearchActive && onSearchQueryChange != null,
            enter = if (animationsEnabled) {
                fadeIn(tween(TeleVaultMotion.ItemEnterMs, easing = TeleVaultMotion.DefaultEasing)) +
                    slideInVertically(tween(TeleVaultMotion.ItemEnterMs, easing = TeleVaultMotion.DefaultEasing)) { -it / 3 }
            } else {
                fadeIn(tween(0))
            },
            exit = if (animationsEnabled) {
                fadeOut(tween(TeleVaultMotion.MenuCloseMs, easing = TeleVaultMotion.DefaultEasing)) +
                    slideOutVertically(tween(TeleVaultMotion.MenuCloseMs, easing = TeleVaultMotion.DefaultEasing)) { -it / 3 }
            } else {
                fadeOut(tween(0))
            }
        ) {
            Column {
                Spacer(Modifier.height(12.dp))
                NeuTextField(
                    value = searchQuery,
                    onValueChange = { onSearchQueryChange?.invoke(it) },
                    placeholder = "Search TeleVault...",
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = colors.mutedText,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.testTag("header_search_input")
                )
            }
        }
    }
}

enum class NeuNavDestination(val label: String) {
    GALLERY("Gallery"),
    FILES("Files"),
    MUSIC("Music"),
    OVERVIEW("Overview")
}

enum class FilesNavTab(val label: String) {
    FOLDER("Folder"),
    DOCUMENT("Document"),
    ALL_FILES("All files"),
    RECENT("Recent")
}

@Composable
fun NeuBottomNavBar(
    selectedDestination: NeuNavDestination,
    onSelectDestination: (NeuNavDestination) -> Unit,
    onUploadClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val animationsEnabled = LocalAnimationsEnabled.current
    val barShape = CircleShape

    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("main_bottom_nav_bar")
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(74.dp)
                .neuRaised(
                    shape = barShape,
                    fillColor = colors.bottomNavColor,
                    shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                    blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                )
                .padding(horizontal = 6.dp)
        ) {
            val uploadSlotDp = 64.dp
            val tabWidthDp = ((maxWidth - uploadSlotDp) / 4f).coerceAtLeast(48.dp)
            val wellSizeDp = minOf(tabWidthDp, 62.dp)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxSize()
            ) {
                CompositionLocalProvider(LocalInsideRaisedSurface provides true) {
                    NeuBottomNavItem(
                        label = "Gallery",
                        selected = selectedDestination == NeuNavDestination.GALLERY,
                        icon = if (selectedDestination == NeuNavDestination.GALLERY) Icons.Filled.PhotoLibrary else Icons.Outlined.PhotoLibrary,
                        onClick = { onSelectDestination(NeuNavDestination.GALLERY) },
                        testTag = "bottom_nav_gallery",
                        wellSizeDp = wellSizeDp,
                        animationsEnabled = animationsEnabled,
                        modifier = Modifier.weight(1f)
                    )
                    NeuBottomNavItem(
                        label = "Files",
                        selected = selectedDestination == NeuNavDestination.FILES,
                        icon = if (selectedDestination == NeuNavDestination.FILES) Icons.Filled.Folder else Icons.Outlined.Folder,
                        onClick = { onSelectDestination(NeuNavDestination.FILES) },
                        testTag = "bottom_nav_files",
                        wellSizeDp = wellSizeDp,
                        animationsEnabled = animationsEnabled,
                        modifier = Modifier.weight(1f)
                    )

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .width(uploadSlotDp)
                            .fillMaxHeight()
                    ) {
                        NeuCircleButton(
                            onClick = onUploadClick,
                            contentDescription = "Upload",
                            isAccent = true,
                            size = 58.dp,
                            modifier = Modifier.testTag("bottom_nav_upload")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowUpward,
                                contentDescription = null,
                                tint = colors.onAccent,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    NeuBottomNavItem(
                        label = "Music",
                        selected = selectedDestination == NeuNavDestination.MUSIC,
                        icon = if (selectedDestination == NeuNavDestination.MUSIC) Icons.Filled.MusicNote else Icons.Outlined.MusicNote,
                        onClick = { onSelectDestination(NeuNavDestination.MUSIC) },
                        testTag = "bottom_nav_music",
                        wellSizeDp = wellSizeDp,
                        animationsEnabled = animationsEnabled,
                        modifier = Modifier.weight(1f)
                    )
                    NeuBottomNavItem(
                        label = "Overview",
                        selected = selectedDestination == NeuNavDestination.OVERVIEW,
                        icon = if (selectedDestination == NeuNavDestination.OVERVIEW) Icons.Filled.PieChart else Icons.Outlined.PieChart,
                        onClick = { onSelectDestination(NeuNavDestination.OVERVIEW) },
                        testTag = "bottom_nav_overview",
                        wellSizeDp = wellSizeDp,
                        animationsEnabled = animationsEnabled,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
fun FilesBottomNavBar(
    selectedTab: FilesNavTab,
    onSelectTab: (FilesNavTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val animationsEnabled = LocalAnimationsEnabled.current
    val barShape = CircleShape

    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("files_bottom_nav_bar")
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(74.dp)
                .neuRaised(
                    shape = barShape,
                    fillColor = colors.bottomNavColor,
                    shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                    blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                )
                .padding(horizontal = 8.dp)
        ) {
            val tabWidthDp = (maxWidth / 4f).coerceAtLeast(48.dp)
            val wellSizeDp = minOf(tabWidthDp, 62.dp)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxSize()
            ) {
                CompositionLocalProvider(LocalInsideRaisedSurface provides true) {
                    NeuBottomNavItem(
                        label = FilesNavTab.FOLDER.label,
                        selected = selectedTab == FilesNavTab.FOLDER,
                        icon = if (selectedTab == FilesNavTab.FOLDER) Icons.Filled.Folder else Icons.Outlined.Folder,
                        onClick = { onSelectTab(FilesNavTab.FOLDER) },
                        testTag = "files_nav_folder",
                        wellSizeDp = wellSizeDp,
                        animationsEnabled = animationsEnabled,
                        modifier = Modifier.weight(1f)
                    )
                    NeuBottomNavItem(
                        label = FilesNavTab.DOCUMENT.label,
                        selected = selectedTab == FilesNavTab.DOCUMENT,
                        icon = if (selectedTab == FilesNavTab.DOCUMENT) Icons.Filled.Description else Icons.Outlined.Description,
                        onClick = { onSelectTab(FilesNavTab.DOCUMENT) },
                        testTag = "files_nav_document",
                        wellSizeDp = wellSizeDp,
                        animationsEnabled = animationsEnabled,
                        modifier = Modifier.weight(1f)
                    )
                    NeuBottomNavItem(
                        label = FilesNavTab.ALL_FILES.label,
                        selected = selectedTab == FilesNavTab.ALL_FILES,
                        icon = if (selectedTab == FilesNavTab.ALL_FILES) Icons.Filled.Inventory2 else Icons.Outlined.Inventory2,
                        onClick = { onSelectTab(FilesNavTab.ALL_FILES) },
                        testTag = "files_nav_all_files",
                        wellSizeDp = wellSizeDp,
                        animationsEnabled = animationsEnabled,
                        modifier = Modifier.weight(1f)
                    )
                    NeuBottomNavItem(
                        label = FilesNavTab.RECENT.label,
                        selected = selectedTab == FilesNavTab.RECENT,
                        icon = if (selectedTab == FilesNavTab.RECENT) Icons.Filled.Schedule else Icons.Outlined.Schedule,
                        onClick = { onSelectTab(FilesNavTab.RECENT) },
                        testTag = "files_nav_recent",
                        wellSizeDp = wellSizeDp,
                        animationsEnabled = animationsEnabled,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun NeuBottomNavItem(
    label: String,
    selected: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
    testTag: String,
    wellSizeDp: androidx.compose.ui.unit.Dp = 62.dp,
    animationsEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val blueRipple = rememberTeleVaultRipple(bounded = true)
    val tintColor by animateColorAsState(
        targetValue = if (selected) {
            colors.activeNavColor
        } else if (colors.isFlat) {
            colors.mutedText
        } else {
            colors.text.copy(alpha = 0.85f)
        },
        animationSpec = tween(
            durationMillis = if (animationsEnabled) TeleVaultMotion.BottomNavPillMs else 0,
            easing = TeleVaultMotion.DefaultEasing
        ),
        label = "nav_item_tint"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxHeight()
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = blueRipple,
                role = Role.Tab,
                onClick = onClick
            )
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(wellSizeDp)
                .then(
                    if (selected && !colors.isFlat) {
                        Modifier.neuPressed(
                            shape = CircleShape,
                            fillColor = colors.surface,
                            shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
                            blurRadius = TeleVaultTheme.Shadows.PressedBlur
                        )
                    } else {
                        Modifier
                    }
                )
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 2.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = tintColor,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = label,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    fontSize = 10.5.sp,
                    color = tintColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

data class NeuMenuAction(
    val label: String,
    val icon: ImageVector? = null,
    val isDestructive: Boolean = false,
    val onClick: () -> Unit
)

@Composable
fun NeuListRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: @Composable BoxScope.() -> Unit,
    hasThumbnail: Boolean = false,
    menuActions: List<NeuMenuAction> = emptyList(),
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = TeleVaultTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        onClick = onClick,
        contentPadding = PaddingValues(16.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (hasThumbnail) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.Thumbnail)),
                    content = leading
                )
            } else {
                NeuIconWell(size = 48.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                    leading()
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = colors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (trailing != null) {
                Spacer(Modifier.width(6.dp))
                trailing()
            }
            if (menuActions.isNotEmpty()) {
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More options for $title",
                            tint = colors.mutedText
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = colors.cardColor
                    ) {
                        menuActions.forEach { action ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = action.label,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = if (action.isDestructive) colors.errorTint else colors.text
                                    )
                                },
                                leadingIcon = action.icon?.let { iconVec ->
                                    {
                                        Icon(
                                            imageVector = iconVec,
                                            contentDescription = null,
                                            tint = if (action.isDestructive) colors.errorTint else colors.accent
                                        )
                                    }
                                },
                                onClick = {
                                    menuExpanded = false
                                    action.onClick()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
