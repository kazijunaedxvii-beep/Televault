package com.example.audio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Size
import com.example.core.util.HashUtils
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.LocalInsideRaisedSurface
import com.example.ui.theme.MusicNeumorphicTokens
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuSwitch
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@Composable
fun MusicNeuCircleButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    visualSize: Dp = size,
    isAccent: Boolean = false,
    isSelected: Boolean = false,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = TeleVaultTheme.colors
    val nestedInRaised = LocalInsideRaisedSurface.current
    val interactionSource = remember { MutableInteractionSource() }
    val isTouched by interactionSource.collectIsPressedAsState()
    val minTouch = if (size < 48.dp) 48.dp else size
    val fill = when {
        isAccent && enabled -> colors.accent
        isAccent && !enabled -> colors.mutedText.copy(alpha = 0.35f)
        nestedInRaised -> colors.background
        else -> colors.surface
    }
    val darkInset = if (isAccent) colors.shadowDark.copy(alpha = if (colors.isDark) 0.72f else 0.45f) else colors.shadowDark
    val lightInset = if (isAccent) {
        if (colors.isDark) colors.shadowLight else colors.shadowLight.copy(alpha = 0.28f)
    } else {
        colors.shadowLight
    }
    val scale by animateFloatAsState(
        targetValue = if (enabled && isTouched) 0.95f else 1f,
        animationSpec = tween(100),
        label = "music_neu_circle_scale"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .sizeIn(minWidth = minTouch, minHeight = minTouch)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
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
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .then(
                    when {
                        (enabled && isTouched) || isSelected -> Modifier.neuPressed(
                            shape = CircleShape,
                            fillColor = fill,
                            shadowOffset = MusicNeumorphicTokens.PressedOffset,
                            blurRadius = MusicNeumorphicTokens.PressedBlur,
                            darkShadowColor = darkInset,
                            lightShadowColor = lightInset
                        )
                        nestedInRaised -> Modifier
                            .clip(CircleShape)
                            .background(fill, CircleShape)
                        else -> Modifier.neuRaised(
                            shape = CircleShape,
                            fillColor = fill,
                            shadowOffset = MusicNeumorphicTokens.RaisedOffset,
                            blurRadius = MusicNeumorphicTokens.RaisedBlur
                        )
                    }
                ),
            content = content
        )
    }
}

@Composable
fun MusicNeuPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isAccent: Boolean = false,
    isSelected: Boolean = false,
    enabled: Boolean = true,
    cornerRadius: Dp = 999.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit
) {
    val colors = TeleVaultTheme.colors
    val nestedInRaised = LocalInsideRaisedSurface.current
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val interactionSource = remember { MutableInteractionSource() }
    val isTouched by interactionSource.collectIsPressedAsState()
    val fill = when {
        isAccent && enabled -> colors.accent
        isAccent && !enabled -> colors.mutedText.copy(alpha = 0.35f)
        nestedInRaised -> colors.background
        else -> colors.surface
    }
    val darkInset = if (isAccent) colors.shadowDark.copy(alpha = if (colors.isDark) 0.72f else 0.45f) else colors.shadowDark
    val lightInset = if (isAccent) {
        if (colors.isDark) colors.shadowLight else colors.shadowLight.copy(alpha = 0.28f)
    } else {
        colors.shadowLight
    }
    val scale by animateFloatAsState(
        targetValue = if (enabled && isTouched) 0.97f else 1f,
        animationSpec = tween(100),
        label = "music_neu_pill_scale"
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
                when {
                    (enabled && isTouched) || isSelected -> Modifier.neuPressed(
                        shape = shape,
                        fillColor = fill,
                        shadowOffset = MusicNeumorphicTokens.PressedOffset,
                        blurRadius = MusicNeumorphicTokens.PressedBlur,
                        darkShadowColor = darkInset,
                        lightShadowColor = lightInset
                    )
                    nestedInRaised -> Modifier
                        .clip(shape)
                        .background(fill, shape)
                    else -> Modifier.neuRaised(
                        shape = shape,
                        fillColor = fill,
                        shadowOffset = MusicNeumorphicTokens.RaisedOffset,
                        blurRadius = MusicNeumorphicTokens.RaisedBlur
                    )
                }
            )
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .padding(contentPadding),
        content = content
    )
}

fun coverGradientForTrack(trackId: String): Pair<Color, Color> {
    val list = MusicNeumorphicTokens.CoverGradients
    val idx = abs(trackId.hashCode()) % list.size
    return list[idx]
}

@Composable
fun MusicCoverArtwork(
    trackId: String?,
    artworkPath: String?,
    contentDescription: String,
    cornerRadius: Dp,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    gap: Dp = 2.dp,
    showShadow: Boolean = true,
    surfaceColor: Color? = null,
    decodeMaxPx: Int? = 512,
    contentScale: ContentScale = ContentScale.Crop,
    enableCrossfade: Boolean = false,
    useDiskCacheKey: Boolean = false,
    storageSource: String = "AUDIO"
) {
    val context = LocalContext.current
    val artFile = remember(artworkPath) {
        artworkPath?.takeIf {
            com.example.storage.ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(it)
        }?.let(::File)?.takeIf {
            AudioMetadataNormalizer.isValidImageFile(it)
        }
    }
    val gradientColors = remember(trackId) {
        coverGradientForTrack(trackId ?: "televault_music")
    }
    val sizeBucket = decodeMaxPx ?: 0
    val resolvedCacheKey = remember(storageSource, trackId, artFile?.absolutePath, artFile?.lastModified(), artFile?.length(), sizeBucket) {
        artFile?.let {
            com.example.storage.ThumbnailCacheKeyBuilder.buildAudioArtKeyV2(
                storageSource = storageSource,
                stableUniqueIdOrHash = "${trackId ?: it.name}_${it.length()}_${it.lastModified()}",
                sizeBucketPx = sizeBucket
            )
        } ?: trackId
    }
    val stableDiskKey = resolvedCacheKey
    val request = remember(resolvedCacheKey, stableDiskKey, context, enableCrossfade, useDiskCacheKey) {
        artFile?.let {
            ImageRequest.Builder(context)
                .data(it)
                .apply {
                    if (decodeMaxPx != null) {
                        size(decodeMaxPx, decodeMaxPx)
                    } else {
                        size(Size.ORIGINAL)
                    }
                    if (useDiskCacheKey && !stableDiskKey.isNullOrBlank()) {
                        diskCachePolicy(CachePolicy.ENABLED)
                        diskCacheKey(stableDiskKey)
                    } else {
                        diskCachePolicy(CachePolicy.DISABLED)
                    }
                }
                .allowRgb565(false)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .memoryCacheKey(resolvedCacheKey)
                .crossfade(enableCrossfade)
                .build()
        }
    }

    CoverThumb(
        model = request,
        cacheKey = resolvedCacheKey,
        contentDescription = contentDescription,
        outerRadius = cornerRadius,
        gap = gap,
        showShadow = showShadow,
        surfaceColor = surfaceColor,
        contentScale = contentScale,
        smoothReveal = enableCrossfade,
        shadowOffset = MusicNeumorphicTokens.RaisedOffset,
        blurRadius = MusicNeumorphicTokens.RaisedBlur,
        modifier = modifier,
        placeholder = {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(gradientColors.first, gradientColors.second)
                        )
                    )
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = contentDescription,
                    tint = Color(0xFFF1F4F8),
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    )
}

/**
 * 206dp rounded album art with a circular vinyl disc peeking behind it.
 * The vinyl disc slides smoothly out slightly and spins at 60fps via graphicsLayer
 * strictly while playing; stops immediately when paused.
 */
@Composable
fun MusicAlbumVinylShowcase(
    trackId: String?,
    artworkPath: String?,
    title: String,
    isSpinning: Boolean,
    modifier: Modifier = Modifier,
    artSize: Dp = 206.dp
) {
    val colors = TeleVaultTheme.colors
    val animationsEnabled = LocalAnimationsEnabled.current
    val effectiveSpinning = isSpinning && animationsEnabled
    var vinylRotation by remember(trackId) { mutableFloatStateOf(0f) }

    LaunchedEffect(effectiveSpinning) {
        if (!effectiveSpinning) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val deltaSec = (frameNanos - lastNanos) / 1_000_000_000f
                    vinylRotation = (vinylRotation + deltaSec * 32f) % 360f
                }
                lastNanos = frameNanos
            }
        }
    }

    val vinylPeekOffset by animateDpAsState(
        targetValue = if (isSpinning) 56.dp else 34.dp,
        animationSpec = tween(durationMillis = if (animationsEnabled) 360 else 0),
        label = "vinyl_peek_offset"
    )
    val artShiftLeft by animateDpAsState(
        targetValue = if (isSpinning) (-26).dp else (-16).dp,
        animationSpec = tween(durationMillis = if (animationsEnabled) 360 else 0),
        label = "art_shift_offset"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .height(artSize + 24.dp)
            .testTag("music_album_vinyl_showcase")
    ) {
        // Rotating vinyl disc tucked behind the 206dp rounded album art
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .offset(x = vinylPeekOffset)
                .size(artSize - 10.dp)
                .graphicsLayer { rotationZ = vinylRotation }
                .neuRaised(
                    shape = CircleShape,
                    fillColor = MusicNeumorphicTokens.VinylSurface,
                    shadowOffset = MusicNeumorphicTokens.RaisedOffset,
                    blurRadius = MusicNeumorphicTokens.RaisedBlur
                )
                .testTag("music_vinyl_disc")
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxR = size.minDimension / 2f

                val grooveRatios = floatArrayOf(0.92f, 0.85f, 0.78f, 0.71f, 0.64f, 0.57f, 0.50f)
                grooveRatios.forEachIndexed { idx, ratio ->
                    drawCircle(
                        color = if (idx % 2 == 0) MusicNeumorphicTokens.VinylGrooveLight else MusicNeumorphicTokens.VinylGrooveDark,
                        radius = maxR * ratio,
                        center = center,
                        style = Stroke(width = 1.2.dp.toPx())
                    )
                }

                // Subtle rotating sheen wedges so rotation is unmistakable at 60fps
                val sheenSweep = 34f
                drawArc(
                    color = MusicNeumorphicTokens.VinylSheen,
                    startAngle = -35f,
                    sweepAngle = sheenSweep,
                    useCenter = true
                )
                drawArc(
                    color = MusicNeumorphicTokens.VinylSheen,
                    startAngle = 145f,
                    sweepAngle = sheenSweep,
                    useCenter = true
                )

                // Soft lavender center label
                drawCircle(
                    color = colors.videosColor,
                    radius = maxR * 0.34f,
                    center = center
                )
                drawCircle(
                    color = colors.accent.copy(alpha = 0.25f),
                    radius = maxR * 0.26f,
                    center = center,
                    style = Stroke(width = 1.2.dp.toPx())
                )
                // Spindle hole
                drawCircle(
                    color = colors.background,
                    radius = maxR * 0.08f,
                    center = center
                )
            }
        }

        // Foreground 206dp rounded album art with single outer neumorphic shadow and 3dp gap,
        // decoded at original resolution and preserving original aspect ratio.
        MusicCoverArtwork(
            trackId = trackId,
            artworkPath = artworkPath,
            contentDescription = "Album art for $title",
            cornerRadius = MusicNeumorphicTokens.ArtRadius,
            gap = 3.dp,
            showShadow = true,
            iconSize = 68.dp,
            decodeMaxPx = null,
            contentScale = ContentScale.Fit,
            enableCrossfade = true,
            useDiskCacheKey = true,
            modifier = Modifier
                .offset(x = artShiftLeft)
                .size(artSize)
                .testTag("music_album_art")
        )
    }
}

/**
 * Custom-drawn quadratic Bézier curved progress line with indigo played segment,
 * grey remaining segment, draggable knob, and current/total timestamps underneath.
 */
@Composable
fun CurvedProgressSeekBar(
    progress: Float,
    positionMs: Long,
    durationMs: Long,
    canSeek: Boolean,
    isBuffering: Boolean,
    onSeekToMs: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val displayFraction = (dragFraction ?: progress).coerceIn(0f, 1f)
    val displayPositionMs = if (dragFraction != null && durationMs > 0L) {
        (displayFraction * durationMs).toLong()
    } else {
        positionMs.coerceAtLeast(0L)
    }

    val pulseTransition = rememberInfiniteTransition(label = "buffer_pulse")
    val bufferAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = LinearEasing),
            repeatMode = AnimRepeatMode.Reverse
        ),
        label = "buffer_alpha"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("music_curved_seek_bar")
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .pointerInput(canSeek, durationMs) {
                    if (!canSeek || durationMs <= 0L) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val padX = 16.dp.toPx()
                        val startPt = Offset(padX, size.height * 0.28f)
                        val ctrlPt = Offset(size.width / 2f, size.height * 0.96f)
                        val endPt = Offset(size.width - padX, size.height * 0.28f)

                        var latest = closestBezierParameter(down.position, startPt, ctrlPt, endPt)
                        dragFraction = latest
                        drag(down.id) { change ->
                            change.consume()
                            latest = closestBezierParameter(change.position, startPt, ctrlPt, endPt)
                            dragFraction = latest
                        }
                        dragFraction = null
                        onSeekToMs((latest * durationMs).toLong())
                    }
                }
        ) {
            val padX = 16.dp.toPx()
            val p0 = Offset(padX, size.height * 0.28f)
            val p1 = Offset(size.width / 2f, size.height * 0.96f)
            val p2 = Offset(size.width - padX, size.height * 0.28f)

            val trackStroke = 5.5.dp.toPx()

            // Full grey inactive curve
            val fullPath = Path().apply {
                moveTo(p0.x, p0.y)
                quadraticTo(p1.x, p1.y, p2.x, p2.y)
            }
            drawPath(
                path = fullPath,
                color = colors.shadowDark.copy(alpha = if (colors.isDark) 0.55f else 0.72f),
                style = Stroke(width = trackStroke + 2.dp.toPx(), cap = StrokeCap.Round)
            )
            drawPath(
                path = fullPath,
                color = colors.othersColor,
                style = Stroke(width = trackStroke, cap = StrokeCap.Round)
            )

            // Active indigo played sub-curve using De Casteljau subdivision
            if (displayFraction > 0.002f) {
                val t = displayFraction
                val q0 = Offset(
                    p0.x + (p1.x - p0.x) * t,
                    p0.y + (p1.y - p0.y) * t
                )
                val q1 = Offset(
                    p1.x + (p2.x - p1.x) * t,
                    p1.y + (p2.y - p1.y) * t
                )
                val activeEnd = Offset(
                    q0.x + (q1.x - q0.x) * t,
                    q0.y + (q1.y - q0.y) * t
                )
                val activePath = Path().apply {
                    moveTo(p0.x, p0.y)
                    quadraticTo(q0.x, q0.y, activeEnd.x, activeEnd.y)
                }
                drawPath(
                    path = activePath,
                    color = colors.accent.copy(alpha = if (isBuffering) bufferAlpha else 1f),
                    style = Stroke(width = trackStroke + 0.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Draggable knob positioned on the quadratic Bézier curve
            val knobPos = evalQuadraticBezier(p0, p1, p2, displayFraction)
            val knobRadius = if (dragFraction != null) 12.dp.toPx() else 9.5.dp.toPx()

            drawCircle(
                color = colors.shadowDark.copy(alpha = 0.55f),
                radius = knobRadius + 2.dp.toPx(),
                center = knobPos + Offset(2.dp.toPx(), 2.5.dp.toPx())
            )
            drawCircle(
                color = colors.shadowLight.copy(alpha = if (colors.isDark) 0.25f else 0.9f),
                radius = knobRadius + 1.dp.toPx(),
                center = knobPos - Offset(1.dp.toPx(), 1.dp.toPx())
            )
            drawCircle(
                color = colors.surface,
                radius = knobRadius,
                center = knobPos
            )
            drawCircle(
                color = colors.accent,
                radius = knobRadius * 0.52f,
                center = knobPos
            )
        }

        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = HashUtils.formatDuration((displayPositionMs / 1000L).toInt()),
                fontFamily = RobotoBoldFontFamily,
                fontSize = 12.sp,
                color = colors.mutedText,
                modifier = Modifier.testTag("music_time_current")
            )
            if (isBuffering) {
                Text(
                    text = "Buffering...",
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 11.sp,
                    color = colors.accent
                )
            }
            Text(
                text = HashUtils.formatDuration((durationMs / 1000L).toInt()),
                fontFamily = RobotoBoldFontFamily,
                fontSize = 12.sp,
                color = colors.mutedText,
                modifier = Modifier.testTag("music_time_total")
            )
        }
    }
}

private fun evalQuadraticBezier(p0: Offset, p1: Offset, p2: Offset, t: Float): Offset {
    val inv = 1f - t
    val x = inv * inv * p0.x + 2f * inv * t * p1.x + t * t * p2.x
    val y = inv * inv * p0.y + 2f * inv * t * p1.y + t * t * p2.y
    return Offset(x, y)
}

private fun closestBezierParameter(touch: Offset, p0: Offset, p1: Offset, p2: Offset): Float {
    val steps = 48
    var bestT = 0f
    var bestDist = Float.MAX_VALUE
    for (i in 0..steps) {
        val t = i.toFloat() / steps.toFloat()
        val pt = evalQuadraticBezier(p0, p1, p2, t)
        val dist = hypot(touch.x - pt.x, touch.y - pt.y)
        if (dist < bestDist) {
            bestDist = dist
            bestT = t
        }
    }
    return bestT.coerceIn(0f, 1f)
}

@Composable
fun MusicAiPickButton(
    isPicking: Boolean,
    aiReason: String?,
    enabled: Boolean,
    usedOnlineMode: Boolean,
    onPick: () -> Unit,
    onDismissReason: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val infinite = rememberInfiniteTransition(label = "ai_sparkle")
    val spinAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing)
        ),
        label = "ai_sparkle_spin"
    )
    val pulseScale by infinite.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.03f,
        animationSpec = infiniteRepeatable(
            animation = tween(700),
            repeatMode = AnimRepeatMode.Reverse
        ),
        label = "ai_pulse_scale"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth()
    ) {
        AnimatedVisibility(
            visible = !aiReason.isNullOrBlank() && !isPicking,
            enter = fadeIn(tween(220)) + slideInVertically { it / 2 },
            exit = fadeOut(tween(150)) + slideOutVertically { it / 2 }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .padding(bottom = 10.dp)
                    .minimumInteractiveComponentSize()
                    .heightIn(min = 48.dp)
                    .neuPressed(
                        shape = RoundedCornerShape(999.dp),
                        fillColor = colors.surface,
                        shadowOffset = MusicNeumorphicTokens.PressedOffset,
                        blurRadius = MusicNeumorphicTokens.PressedBlur
                    )
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onDismissReason)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("music_ai_reason_badge")
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = aiReason.orEmpty(),
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 12.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        MusicNeuPillButton(
            onClick = onPick,
            isSelected = isPicking,
            enabled = enabled && !isPicking,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .graphicsLayer {
                    if (isPicking) {
                        scaleX = pulseScale
                        scaleY = pulseScale
                    }
                }
                .testTag("music_ai_pick_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer {
                        if (isPicking) rotationZ = spinAngle
                    }
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = when {
                    isPicking -> "Picking for you..."
                    usedOnlineMode -> "AI Pick For Me (Cloud)"
                    else -> "AI Pick For Me"
                },
                fontFamily = RobotoBoldFontFamily,
                fontSize = 15.sp,
                color = if (enabled) colors.accent else colors.mutedText
            )
            if (isPicking) {
                Spacer(Modifier.width(10.dp))
                CircularProgressIndicator(
                    color = colors.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
fun MusicEqualizerDialog(
    state: EqualizerState,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPreset: (String) -> Unit,
    onBandLevelChange: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    NeuDialog(
        onDismissRequest = onDismiss,
        title = "Equalizer"
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.testTag("music_equalizer_dialog")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (state.isHardwareSupported) "Audio FX Active" else "Preset Profile Ready",
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 13.sp,
                    color = colors.mutedText,
                    modifier = Modifier.weight(1f)
                )
                NeuSwitch(
                    checked = state.enabled,
                    onCheckedChange = onToggleEnabled,
                    contentDescription = "Enable equalizer",
                    modifier = Modifier.testTag("eq_enable_switch")
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 4.dp)
            ) {
                state.presets.forEach { preset ->
                    val selected = state.presetName.equals(preset, ignoreCase = true)
                    MusicNeuPillButton(
                        onClick = { onSelectPreset(preset) },
                        isSelected = selected,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("eq_preset_${preset.lowercase().replace(' ', '_')}")
                    ) {
                        Text(
                            text = preset,
                            fontFamily = RobotoBoldFontFamily,
                            fontSize = 12.sp,
                            color = if (selected) colors.accent else colors.text,
                            maxLines = 1
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                state.bandLevelsMb.forEachIndexed { idx, levelMb ->
                    val freqHz = state.bandFrequenciesHz.getOrNull(idx) ?: 1000
                    val freqLabel = if (freqHz >= 1000) "${freqHz / 1000}kHz" else "${freqHz}Hz"
                    val dbLabel = "${if (levelMb > 0) "+" else ""}${levelMb / 100}dB"

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = freqLabel,
                            fontFamily = RobotoBoldFontFamily,
                            fontSize = 12.sp,
                            color = colors.mutedText,
                            modifier = Modifier.width(50.dp)
                        )
                        Slider(
                            value = levelMb.toFloat(),
                            onValueChange = { onBandLevelChange(idx, it.toInt()) },
                            valueRange = state.minLevelMb.toFloat()..state.maxLevelMb.toFloat(),
                            enabled = state.enabled,
                            colors = SliderDefaults.colors(
                                thumbColor = colors.accent,
                                activeTrackColor = colors.accent,
                                inactiveTrackColor = colors.othersColor
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = dbLabel,
                            fontFamily = RobotoBoldFontFamily,
                            fontSize = 12.sp,
                            color = colors.text,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(46.dp)
                        )
                    }
                }
            }

            MusicNeuPillButton(
                onClick = onDismiss,
                isAccent = true,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Done",
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 14.sp,
                    color = colors.onAccent
                )
            }
        }
    }
}
