package com.example.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Size as CoilSize
import com.example.ui.theme.LocalVaultColors
import com.example.ui.theme.MusicNeumorphicTokens
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import java.io.File
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Compatibility backdrop retained for the integrated document/audio viewer.
 */
@Composable
fun MusicCoverGlowBackdrop(
    backgroundColor: Color,
    primaryGlow: Color,
    secondaryGlow: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val alphaPrimary = if (isDark) 0.16f else 0.12f
    val alphaSecondary = if (isDark) 0.12f else 0.08f
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(color = backgroundColor)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primaryGlow.copy(alpha = alphaPrimary), Color.Transparent),
                center = Offset(size.width * 0.25f, size.height * 0.22f),
                radius = size.maxDimension * 0.55f
            ),
            radius = size.maxDimension * 0.55f,
            center = Offset(size.width * 0.25f, size.height * 0.22f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(secondaryGlow.copy(alpha = alphaSecondary), Color.Transparent),
                center = Offset(size.width * 0.80f, size.height * 0.72f),
                radius = size.maxDimension * 0.50f
            ),
            radius = size.maxDimension * 0.50f,
            center = Offset(size.width * 0.80f, size.height * 0.72f)
        )
    }
}

/**
 * Compatibility circular vinyl disc with radial seek ring retained for UniversalDocumentViewers.
 */
@Composable
fun VinylCircularSeekDisc(
    trackId: String,
    artworkPath: String?,
    progress: Float,
    isSpinning: Boolean,
    canSeek: Boolean,
    onScrubFraction: (Float) -> Unit,
    onSeekCommitFraction: (Float) -> Unit,
    ringSize: Dp = 236.dp,
    discSize: Dp = 174.dp,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val context = LocalContext.current
    var rotationDeg by remember(trackId) { mutableFloatStateOf(0f) }
    val artFile = remember(artworkPath) {
        artworkPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf {
            AudioMetadataNormalizer.isValidImageFile(it)
        }
    }
    val artCacheKey = remember(trackId, artFile?.absolutePath, artFile?.lastModified(), artFile?.length()) {
        artFile?.let { "vinyl_${trackId}_${it.absolutePath}_${it.lastModified()}_${it.length()}" }
    }
    val artRequest = remember(artCacheKey, context) {
        artFile?.let {
            ImageRequest.Builder(context)
                .data(it)
                .size(CoilSize.ORIGINAL)
                .allowRgb565(false)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .memoryCacheKey(artCacheKey)
                .crossfade(false)
                .build()
        }
    }

    LaunchedEffect(isSpinning) {
        if (!isSpinning) return@LaunchedEffect
        var lastNs = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastNs != 0L) {
                    val deltaSec = ((now - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    rotationDeg = (rotationDeg + deltaSec * 28f) % 360f
                }
                lastNs = now
            }
        }
    }

    val clampedProgress = progress.coerceIn(0f, 1f)
    val trackBg = if (palette.isDark) MusicNeumorphicTokens.DarkTrackInactive else MusicNeumorphicTokens.LightTrackInactive

    fun offsetToFraction(pos: Offset, sizePx: Float): Float {
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val angleRad = atan2(pos.y - cy, pos.x - cx)
        var degrees = Math.toDegrees(angleRad.toDouble()).toFloat() + 90f
        if (degrees < 0f) degrees += 360f
        return (degrees / 360f).coerceIn(0f, 1f)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(ringSize)
            .neuRaised(
                shape = CircleShape,
                shadowOffset = MusicNeumorphicTokens.RaisedOffset,
                blurRadius = MusicNeumorphicTokens.RaisedBlur
            )
            .pointerInput(canSeek) {
                if (!canSeek) return@pointerInput
                detectTapGestures { offset ->
                    val frac = offsetToFraction(offset, size.width.toFloat())
                    onSeekCommitFraction(frac)
                }
            }
            .pointerInput(canSeek) {
                if (!canSeek) return@pointerInput
                var lastFrac = clampedProgress
                detectDragGestures(
                    onDragStart = { offset ->
                        lastFrac = offsetToFraction(offset, size.width.toFloat())
                        onScrubFraction(lastFrac)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        lastFrac = offsetToFraction(change.position, size.width.toFloat())
                        onScrubFraction(lastFrac)
                    },
                    onDragEnd = { onSeekCommitFraction(lastFrac) },
                    onDragCancel = { onSeekCommitFraction(lastFrac) }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(12.dp)) {
            val strokePx = 6.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            drawArc(
                color = trackBg,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            if (clampedProgress > 0f) {
                drawArc(
                    color = palette.accent,
                    startAngle = -90f,
                    sweepAngle = clampedProgress * 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
            val angleRad = ((clampedProgress * 360f) - 90f) * PI.toFloat() / 180f
            val radius = (size.width - strokePx) / 2f
            val knobCenter = Offset(
                x = size.width / 2f + radius * cos(angleRad),
                y = size.height / 2f + radius * sin(angleRad)
            )
            drawCircle(color = palette.accent, radius = 6.dp.toPx(), center = knobCenter)
            drawCircle(color = palette.onAccent, radius = 2.5.dp.toPx(), center = knobCenter)
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(discSize)
                .graphicsLayer { rotationZ = rotationDeg }
                .clip(CircleShape)
                .background(MusicNeumorphicTokens.VinylSurface)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                for (i in 1..6) {
                    val gr = r * (0.52f + i * 0.07f)
                    drawCircle(
                        color = if (i % 2 == 0) MusicNeumorphicTokens.VinylGrooveLight else MusicNeumorphicTokens.VinylGrooveDark,
                        radius = gr,
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
            }
            val labelSize = discSize * 0.44f
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(labelSize)
                    .clip(CircleShape)
                    .background(palette.videosColor)
            ) {
                if (artRequest != null) {
                    AsyncImage(
                        model = artRequest,
                        contentDescription = "Album artwork",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = palette.onAccent,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(palette.background)
                )
            }
        }
    }
}

/**
 * Compatibility soft-neumorphic transport button retained for UniversalDocumentViewers.
 */
@Composable
fun MusicControlIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean = false,
    enabled: Boolean = true,
    iconSize: Dp = 22.dp,
    onClick: () -> Unit,
    testTag: String? = null
) {
    val palette = LocalVaultColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val tint = when {
        !enabled -> palette.mutedText.copy(alpha = 0.45f)
        active -> palette.accent
        else -> palette.text
    }

    val shapeModifier = if (pressed || active) {
        Modifier.neuPressed(
            shape = CircleShape,
            shadowOffset = MusicNeumorphicTokens.PressedOffset,
            blurRadius = MusicNeumorphicTokens.PressedBlur
        )
    } else {
        Modifier.neuRaised(
            shape = CircleShape,
            shadowOffset = MusicNeumorphicTokens.RaisedOffset,
            blurRadius = MusicNeumorphicTokens.RaisedBlur
        )
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .then(shapeModifier)
            .clip(CircleShape)
            .semantics { this.contentDescription = contentDescription }
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Compatibility primary play/pause circle button retained for UniversalDocumentViewers.
 */
@Composable
fun GlossyPlayPauseButton(
    isPlaying: Boolean,
    isLoading: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val containerModifier = if (pressed) {
        Modifier.neuPressed(
            shape = CircleShape,
            shadowOffset = MusicNeumorphicTokens.PressedOffset,
            blurRadius = MusicNeumorphicTokens.PressedBlur
        )
    } else {
        Modifier.neuRaised(
            shape = CircleShape,
            shadowOffset = MusicNeumorphicTokens.RaisedOffset,
            blurRadius = MusicNeumorphicTokens.RaisedBlur
        )
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(68.dp)
            .then(containerModifier)
            .clip(CircleShape)
            .background(if (enabled) palette.accent else palette.accent.copy(alpha = 0.5f))
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                color = palette.onAccent,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(26.dp)
            )
        } else {
            Icon(
                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = palette.onAccent,
                modifier = Modifier.size(34.dp)
            )
        }
    }
}

/**
 * Compatibility quick playback chip row retained for UniversalDocumentViewers.
 */
@Composable
fun MusicPlaybackChipsRow(
    enabled: Boolean,
    playbackSpeed: Float,
    sleepTimerOption: SleepTimerOption,
    sleepTimerRemainingMs: Long,
    onSeekBackward: () -> Unit,
    onSeekForward: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectSleepTimer: (SleepTimerOption) -> Unit,
    modifier: Modifier = Modifier
) {
    val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
    val speedLabel = if (playbackSpeed % 1f == 0f) {
        "${playbackSpeed.toInt()}x"
    } else {
        "${playbackSpeed}x"
    }
    val sleepLabel = if (sleepTimerOption != SleepTimerOption.OFF && sleepTimerRemainingMs > 0L) {
        val mins = ((sleepTimerRemainingMs + 59_999L) / 60_000L).toInt()
        "${mins}m"
    } else {
        sleepTimerOption.label
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        modifier = modifier.fillMaxWidth()
    ) {
        LegacyMiniChip(
            label = "-10s",
            icon = Icons.Rounded.Replay10,
            active = false,
            enabled = enabled,
            onClick = onSeekBackward
        )
        LegacyMiniChip(
            label = speedLabel,
            icon = null,
            active = playbackSpeed != 1f,
            enabled = enabled,
            onClick = {
                val idx = speeds.indexOfFirst { kotlin.math.abs(it - playbackSpeed) < 0.05f }
                onSelectSpeed(speeds[(idx + 1) % speeds.size])
            }
        )
        LegacyMiniChip(
            label = sleepLabel,
            icon = null,
            active = sleepTimerOption != SleepTimerOption.OFF,
            enabled = enabled,
            onClick = { onSelectSleepTimer(sleepTimerOption.next()) }
        )
        LegacyMiniChip(
            label = "+10s",
            icon = Icons.Rounded.Forward10,
            active = false,
            enabled = enabled,
            onClick = onSeekForward
        )
    }
}

@Composable
private fun LegacyMiniChip(
    label: String,
    icon: ImageVector?,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalVaultColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shape = RoundedCornerShape(16.dp)
    val depth = if (pressed || active) {
        Modifier.neuPressed(
            shape = shape,
            shadowOffset = MusicNeumorphicTokens.PressedOffset,
            blurRadius = MusicNeumorphicTokens.PressedBlur
        )
    } else {
        Modifier.neuRaised(
            shape = shape,
            shadowOffset = MusicNeumorphicTokens.RaisedOffset,
            blurRadius = MusicNeumorphicTokens.RaisedBlur
        )
    }
    val tint = when {
        !enabled -> palette.mutedText.copy(alpha = 0.45f)
        active -> palette.accent
        else -> palette.text
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .then(depth)
            .clip(shape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = tint
        )
    }
}
